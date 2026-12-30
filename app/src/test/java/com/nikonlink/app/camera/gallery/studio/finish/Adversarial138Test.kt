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
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Adversarial138Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val src=ByteArray(131073){(it*7+3).toByte()}
    private val digest=MessageDigest.getInstance("SHA-256").digest(src).joinToString(""){"%02x".format(it.toInt() and 255)}
    private val w=127;private val h=73
    private val matrix=floatArrayOf(1.22f,-.13f,-.09f,-.02f,1.07f,-.05f,-.17f,-.19f,1.36f)
    private val uri=Uri.parse("content://media/external/file/91137")
    private val raster get()=File(ctx.cacheDir,"odds138.ppm")
    private var version:String?="G1"
    private var decode=0
    private val adjusted=FinishRecipe(
        export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG),
        color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.COOL_CYAN,filterIntensity=.319f,
            adjust=Adjust(-.14f,.13f,.19f,BasicAdjust(exposure=-.37f,temperature=-9f,tint=3f,
                 whites=51f,blacks=-57f,saturation=29f,vibrance=8f))))
    private val whole=EditorRegionGeometry.Box(0,0,w,h)
    private fun open(bytes:ByteArray=src)=EditorRawReader138.bind(ctx,uri,digest,w,h,6,{},
        version={version},verify={},stream={bytes.inputStream()},extract={fd->
            assertArrayEquals(src,fd.readBytes());decode++
            raster.writeBytes("P6\n127 73\n65535\n".encodeToByteArray()+ByteArray(w*h*6){(it*93+(it shr 7)).toByte()})
            val layout=RawSpool09.verify(raster,w,h,100000000L)
            NikonRaw.EditorOriginal(raster,RandomAccessFile(raster,"r"),w,h,layout.payload,matrix,null,6)
        })
    private fun clean(){
        assertFalse(raster.exists())
        assertFalse(ctx.cacheDir.listFiles().orEmpty().any{it.name.startsWith("nlink-raw-original-")})
    }
    @Test fun edgeSamplingWithNegativeMatrixAndRepeatedOnePixelTiles(){
        open().use{r->
            val q=RawWindow138(r,adjusted,whole,0)
            checkNotNull(r.readAdjusted138(q,{q}){}).use{all->
                var n=0
                for(halo in listOf(0,1,512,0))for(x in listOf(0,63,w-1))for(y in listOf(0,h/2,h-1)){
                    val req=RawWindow138(r,adjusted,EditorRegionGeometry.Box(x,y,x+1,y+1),halo)
                    checkNotNull(r.readAdjusted138(req,{req}){}).use{v->
                        val p=v.plan.uprightHalo
                        for(j in p.t until p.b)for(i in p.l until p.r){
                            assertEquals(all.bitmap.getPixel(i,j),v.bitmap.getPixel(i-p.l,j-p.t));n++
                        }
                    }
                }
                println("odd edge + repeated = $n positions; decoder calls=$decode")
            }
        }
        clean()
    }
    @Test fun sameUriEqualLengthDifferentContentWithUnchangedStampOnOpen(){
        val swapped=src.clone().also{it[it.lastIndex]=17}
        assertThrows(EditorRawStage.SourceChanged::class.java){open(swapped)}
        assertEquals(0,decode)
        clean()
    }
    @Test fun staleRequestChangeDuringReadAndGrantRevocationAtPublication(){
        open().use{r->
            val q=RawWindow138(r,adjusted,whole,0)
            var i=0
            val newer=RawWindow138(r,adjusted.copy(meta=RecipeMeta("changed")),whole,0)
            assertThrows(CancellationException::class.java){
                r.readAdjusted138(q,{if(++i>21)newer else q}){}
            }
            var c=0
            checkNotNull(r.readAdjusted138(newer,{newer}){c++}).close()
            var g=0
            assertThrows(EditorRawStage.SourceChanged::class.java){
                r.readAdjusted138(newer,{newer}){if(++g==c-1)version=null}
            }
            assertFalse(raster.exists())
            println("granted checks=$c revoked at=$g")
        }
        clean()
    }
    @Test fun rejectHiddenNonPointUpdates(){
        open().use{r->
            for (x in listOf(Float.MIN_VALUE,-Float.MIN_VALUE,Float.NaN,Float.POSITIVE_INFINITY)){
                for (b in listOf(BasicAdjust(highlights=x),BasicAdjust(shadows=x))){
                    val c=adjusted.color.copy(adjust=adjusted.color.adjust.copy(basic=b))
                    val q=RawWindow138(r,adjusted.copy(color=c),whole,0)
                    assertNull(r.readAdjusted138(q,{q}){})
                }
            }
        }
        clean()
    }
    @Test fun delayedListMutationAfterEligibilityMustNotPublishPartialRecipe(){
        open().use{r->
            val queued=mutableListOf<LocalMask>()
            val frozen=adjusted.copy(photoLocal=PhotoLocal(masks=queued))
            val q=RawWindow138(r,frozen,whole,0)
            var calls=0
            val result=runCatching{
                r.readAdjusted138(q,{q}){if(++calls==14)queued.add(LocalMask(LocalMaskKind.RADIAL,exposure=.54f))}
            }
            val tile=result.getOrNull()
            try{
                assertFalse(RawPoint138.accepts(frozen))
                println("late mask: accepted now="+RawPoint138.accepts(frozen)+" tile="+(tile!=null)+" error="+result.exceptionOrNull())
                assertTrue(result.isSuccess || result.exceptionOrNull() is CancellationException)
                assertNull(tile)
            }finally{tile?.close()}
        }
        clean()
    }
}
