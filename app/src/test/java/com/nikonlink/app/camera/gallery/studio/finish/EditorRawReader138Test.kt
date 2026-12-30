package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], manifest=Config.NONE, application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorRawReader138Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val src=ByteArray(280001){(it*31).toByte()}
    private val sha=MessageDigest.getInstance("SHA-256").digest(src).joinToString(""){"%02x".format(it.toInt() and 255)}
    private var offered=src
    private var opens=0
    private var decoded=0
    private var checks=0
    private var version:String?="v1"
    private var verify=true
    private val a=EditorRegionGeometry.Box(11,7,29,24)
    private val b=EditorRegionGeometry.Box(17,9,34,29)
    private val raw get()=File(ctx.cacheDir,"editor138.ppm")
    private fun clean(){
        assertFalse(raw.exists())
        assertFalse(ctx.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")})
    }
    private fun open(flip:Int=5,w:Int=67,check:()->Unit={},afterDecode:()->Unit={}) =
        EditorRawReader138.bind(ctx,Uri.parse("content://media/external/file/138"),sha,w,51,flip,check,
            version={version},verify={checks++; if(!verify)throw EditorRawStage.SourceChanged()},
            stream={opens++;offered.inputStream()},extract={fd->
                decoded++
                assertArrayEquals(src,fd.readBytes())
                val header="P6\n67 51\n65535\n".encodeToByteArray()
                val data=ByteArray(67*51*6){(it*7+1).toByte()}
                raw.writeBytes(header+data)
                val layout=RawSpool09.verify(raw,67,51,100000000L)
                afterDecode()
                NikonRaw.EditorOriginal(raw,RandomAccessFile(raw,"r"),67,51,layout.payload,null,null,5)
            })
    @Test fun overlapAndNoSourceRescan() {
        open().use{r->
            assertEquals(5,r.nativeFlip138)
            r.read(a,0){}.use{x->
                r.read(b,0){}.use{y->
                    for(j in b.t until a.b)for(i in b.l until a.r)
                        assertEquals(x.bitmap.getPixel(i-a.l,j-a.t),y.bitmap.getPixel(i-b.l,j-b.t))
                }
                r.readLinear138(a,0,BasicAdjust(exposure=.5f)){}.use{ev->
                    assertNotEquals(x.bitmap.getPixel(0,0),ev.bitmap.getPixel(0,0))
                }
            }
            repeat(18){r.read(if(it%2==0)a else b,8){}.close()}
            assertEquals(1,opens);assertEquals(1,decoded);assertEquals(1,checks)
            r.recheck{}
            assertEquals(2,checks)
            assertThrows(IllegalArgumentException::class.java){r.readLinear138(a,0,BasicAdjust(highlights=.5f)){}}
        }
        clean()
    }
    @Test fun rejectStaleStageAndStaleProvider() {
        offered=src.copyOf().also{it[0]++}
        assertThrows(EditorRawStage.SourceChanged::class.java){open()}
        clean()
        assertEquals(0,decoded)
        offered=src
        var replaced=false
        assertThrows(EditorRawStage.SourceChanged::class.java){open(check={
            // Alter the staged bytes after the copy closes, while the provider itself is unchanged.
            val tmp=ctx.cacheDir.listFiles().orEmpty().firstOrNull{it.name.startsWith("nlink-raw-original-")}
            if(!replaced&&tmp!=null&&tmp.length()==src.size.toLong()){
                tmp.writeBytes(src.copyOf().also{it[314]++})
                replaced=true
            }
        })}
        assertTrue(replaced);assertEquals(0,decoded)
        clean()
        assertThrows(EditorRawStage.SourceChanged::class.java){open(afterDecode={version="v2"})}
        clean()
        verify=false
        assertThrows(EditorRawStage.SourceChanged::class.java){open()}
        clean()
    }
    @Test fun unknownAndMismatchedGeometryNeverPublish(){
        version=null
        assertThrows(IllegalArgumentException::class.java){open()}
        assertEquals(0,opens)
        version="v1"
        assertThrows(EditorRawStage.SourceChanged::class.java){open(w=68)}
        clean()
        assertThrows(EditorRawStage.SourceChanged::class.java){open(flip=6)}
        clean()
    }
    @Test fun cancellationAndLostGrantDoNotLeak() {
        var n=0
        assertThrows(CancellationException::class.java){open(check={if(++n==4)throw CancellationException()})}
        clean()
        var cancel=false
        assertThrows(CancellationException::class.java){open(check={if(cancel)throw CancellationException()},afterDecode={cancel=true})}
        clean()
        open().use{r->
            n=0
            assertThrows(CancellationException::class.java){r.read(a,0){if(++n==4)throw CancellationException()}}
            r.read(b,0){}.close()
            r.close();r.close()
            assertThrows(IllegalStateException::class.java){r.read(a,0){}}
        }
        clean()
        open().use{r->
            n=0
            assertThrows(EditorRawStage.SourceChanged::class.java){r.read(b,0){if(++n==4)version=null}}
            version="v1"
            assertThrows(IllegalStateException::class.java){r.read(b,0){}}
        }
        clean()
    }

    private val adjusted=FinishRecipe(
        export=ExportLayer(sizeMode=SizeMode.SOURCE),
        color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,filterIntensity=.82f,
            adjust=Adjust(brightness=.04f,basic=BasicAdjust(temperature=9f,tint=-5f,exposure=.5f,contrast=12f))))

    @Test fun joint138GradedWindowsMatchWholeRasterAndCompareRemainsNeutral() {
        open().use{r->
            val rgb=FloatArray(67*51*3){i->
                val first=(i*14+1) and 255
                val second=(i*14+8) and 255
                ((first*256+second)/65535.0).toFloat()
            }
            val basic=adjusted.color.adjust.basic
            val whole=NikonRaw.Preview(67,51,rgb).render(basic)
            val expected=ColorPipeline.baseTransformAt(adjusted.color.afterRawExposureAndBalance())(whole,0,0,67,51)
            var changed=0
            var checked=0
            try{
                for((box,halo) in listOf(a to 0,b to 3,EditorRegionGeometry.Box(55,45,67,51) to 6,a to 8)){
                    val q=RawWindow138(r,adjusted,box,halo)
                    r.read(box,halo){}.use{neutral->
                        checkNotNull(r.readAdjusted138(q,{q}){}).use{graded->
                            val p=graded.plan.uprightHalo
                            for(y in p.t until p.b)for(x in p.l until p.r){
                                val pixel=graded.bitmap.getPixel(x-p.l,y-p.t)
                                assertEquals(expected.getPixel(x,y),pixel)
                                if(neutral.bitmap.getPixel(x-p.l,y-p.t)!=pixel)changed++
                                checked++
                            }
                        }
                        r.read(box,halo){}.use{again->assertTrue(again.bitmap.sameAs(neutral.bitmap))}
                    }
                }
                println("joint138 pixels="+checked+" changed="+changed+" opens="+opens+" decodes="+decoded+" wholeChecks="+checks)
                assertTrue(changed>0)
                assertEquals(1,opens);assertEquals(1,decoded);assertEquals(1,checks)
            }finally{ if(expected!==whole)expected.recycle();whole.recycle() }
        }
        clean()
    }

    @Test fun joint138StaleRequestsAndIncompatibleRecipeAreRejected() {
        open().use{r->
            val old=RawWindow138(r,adjusted,a,0)
            val next=RawWindow138(r,adjusted,b,0)
            val back=RawWindow138(r,adjusted,a,0)
            assertThrows(CancellationException::class.java){r.readAdjusted138(old,{back}){}}
            var current:RawWindow138?=old
            var n=0
            assertThrows(CancellationException::class.java){
                r.readAdjusted138(old,{current}){if(++n==8)current=next}
            }
            assertNull(r.readAdjusted138(RawWindow138(r,adjusted.copy(export=ExportLayer()),a,0).also{current=it},{current}){})
            val stale=r.read(a,0){}
            assertThrows(CancellationException::class.java){old.handoff(stale,{back}){}}
            assertTrue(stale.bitmap.isRecycled)
            val cancelled=r.read(a,0){}
            assertThrows(CancellationException::class.java){back.handoff(cancelled,{back}){throw CancellationException()}}
            assertTrue(cancelled.bitmap.isRecycled)
            checkNotNull(r.readAdjusted138(back,{back}){}).close()
            val revoked=r.read(a,0){}
            version="v2"
            assertThrows(EditorRawStage.SourceChanged::class.java){back.handoff(revoked,{back}){}}
            assertTrue(revoked.bitmap.isRecycled)
            assertThrows(IllegalStateException::class.java){r.read(a,0){}}
        }
        clean()
    }

    @Test fun joint138FinalHandoffRereadsRequestAndRejectsAnotherSession(){
        val previous=open()
        val old=RawWindow138(previous,adjusted,a,0)
        previous.close()
        open().use{r->
            assertThrows(IllegalArgumentException::class.java){r.readAdjusted138(old,{old}){}}
            val q=RawWindow138(r,adjusted,a,0)
            val tile=r.read(a,0){}
            var queries=0
            assertThrows(CancellationException::class.java) {
                q.handoff(tile,{if(++queries==1)q else null}){}
            }
            assertTrue(tile.bitmap.isRecycled)
            assertEquals(2,queries)
            checkNotNull(r.readAdjusted138(q,{q}){}).close()
        }
        clean()
    }
}
