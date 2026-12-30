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
import java.nio.file.Files
import java.nio.file.attribute.FileTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawCube139Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val source=ByteArray(113777){(it*13+7).toByte()}
    private val w=133
    private val h=119
    private val box=EditorRegionGeometry.Box(11,5,129,91)
    private val uri=Uri.parse("content://media/external/file/1139")
    private val digest=FinishJson.sha256(source)
    private val root get()=File(ctx.filesDir,"finish-assets").apply { mkdirs() }
    private var decodes=0
    private fun open()=EditorRawReader138.bind(ctx,uri,digest,w,h,6,{},
        version={"v"},verify={probe->probe()},stream={source.inputStream()},extract={fd->
            assertArrayEquals(source,fd.readBytes())
            decodes++
            val f=File.createTempFile("raw139",".ppm",ctx.cacheDir)
            f.writeBytes("P6\n133 119\n65535\n".encodeToByteArray()+ByteArray(w*h*6){(it*91+it/63).toByte()})
            val p=RawSpool09.verify(f,w,h,10000000L)
            NikonRaw.EditorOriginal(f,RandomAccessFile(f,"r"),w,h,p.payload,null,null,6)
        })
    private fun recipe(alternate:Boolean=false):FinishRecipe {
        val data=buildString {
            appendLine("LUT_3D_SIZE 2")
            for(b in 0..1)for(g in 0..1)for(r in 0..1)
                appendLine(if(alternate)"$g $r $b" else "$b $g $r")
        }.encodeToByteArray()
        val sha=FinishJson.sha256(data)
        val f=File(root,"$sha.cube")
        if(!f.exists()||!f.readBytes().contentEquals(data))f.writeBytes(data)
        val c=ColorLayer(source=ColorSource.CUBE,cubePath=f.path,cubeSha256=sha,
            adjust=Adjust(brightness=.11f,basic=BasicAdjust(exposure=.35f,temperature=22f,tint=-12f,vibrance=13f)))
        return FinishRecipe(color=c,export=ExportLayer(sizeMode=SizeMode.SOURCE))
    }
    @Test fun oneDecodeNoRereadNeutralAndSwitch(){
        val a=recipe()
        val b=recipe(true)
        open().use{r->
            assertEquals(uri,r.source139);assertEquals(digest,r.sha139)
            val table=r.cube139.resolve(a.color){}
            assertSame(table,r.cube139.resolve(a.color){})
            ColorPipeline.trimVerifiedCubeCache()
            for(p in listOf(a,a,b,a)){
                val q=RawWindow138(r,p,box,3)
                r.read(box,3){}.use{neutral->
                    val v=checkNotNull(r.readAdjusted138(q,{q}){})
                    v.use{
                        assertFalse(neutral.bitmap.sameAs(it.bitmap))
                        val sensor=p.color.adjust.basic.copy(vibrance=0f)
                        r.readLinear138(box,3,sensor){}.use{gamma->
                            val expect=ColorPipeline.baseTransformAt(p.color.afterRawExposureAndBalance())(
                                gamma.bitmap,8,2,w,h)
                            try {assertTrue(expect.sameAs(it.bitmap))} finally {expect.recycle()}
                        }
                    }
                    r.read(box,3){}.use{assertTrue(neutral.bitmap.sameAs(it.bitmap))}
                }
                r.checkCube139(p){}
                r.recheckCube139(p){}
            }
            assertEquals(1,decodes)
            val retained=r.cube139.resolve(a.color){}
            ColorPipeline.trimVerifiedCubeCache()
            repeat(4){i->
                val q=RawWindow138(r,a,EditorRegionGeometry.Box(i,i,40+i,h-3),0)
                checkNotNull(r.readAdjusted138(q,{q}){}).close()
                assertSame(retained,r.cube139.resolve(a.color){})
            }
        }
    }
    @Test fun staleSourceAndOtherRecipesNotSilentlyGraded(){
        val a=recipe();val c=a.color;val b=c.adjust.basic
        val bad=listOf(c.copy(cubePath=""),c.copy(cubeSha256=""),c.copy(cubeSha256="0".repeat(64)),
            c.copy(source=ColorSource.NONE),c.copy(aes=AesLook("flux2_dev")),
            c.copy(filter=BuiltinFilter.COOL_CYAN),c.copy(filterIntensity=.3f),c.copy(crossModel=true),
            c.copy(adjust=c.adjust.copy(basic=b.copy(shadows=.00001f))),
            c.copy(adjust=c.adjust.copy(basic=b.copy(highlights=.00001f))),
            c.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE),c.copy(detail=DevelopDetail(texture=.3f)))
        for(x in bad)assertFalse(RawPoint138.accepts(a.copy(color=x)))
        open().use{r->
            val q=RawWindow138(r,a,box,0)
            val outside=c.copy(cubePath=File(ctx.cacheDir,c.cubeSha256+".cube").path)
            assertThrows(IllegalArgumentException::class.java){r.cube139.resolve(outside){}}
            assertThrows(CancellationException::class.java){r.readAdjusted138(q,{RawWindow138(r,a,box,0)}){}}
            r.checkCube139(FinishRecipe()){}
            r.recheckCube139(FinishRecipe()){}
        }
    }
    @Test fun replacementDuringTransformAndAfterCorrection(){
        val a=recipe();val c=a.color;val f=File(c.cubePath!!)
        val b=recipe(true)
        val swapped=File(b.color.cubePath!!).readBytes()
        assertEquals(f.length(),swapped.size.toLong())
        open().use{r->
            val q=RawWindow138(r,a,box,0)
            val point=checkNotNull(RawPoint138.prepare(a,w,h,6,r.cube139))
            val tile=point.render(box,0,{}){basic->r.readLinear138(box,0,basic){}}
            val time=Files.getLastModifiedTime(f.toPath())
            f.writeBytes(swapped)
            Files.setLastModifiedTime(f.toPath(),FileTime.fromMillis(time.toMillis()+2500))
            assertThrows(IllegalArgumentException::class.java){q.handoff(tile,{q}){}}
            assertTrue(tile.bitmap.isRecycled)
            assertThrows(IllegalArgumentException::class.java){r.readAdjusted138(q,{q}){}}
            r.read(box,0){}.close()
        }
        open().use{r->
            assertThrows(IllegalArgumentException::class.java){r.cube139.resolve(c){}}
        }
    }
    @Test fun sameLengthPreservedTimeStrongRecheckAndCancel(){
        val a=recipe();val c=a.color;val f=File(c.cubePath!!)
        val other=recipe(true)
        val r=open()
        val lut=r.cube139
        r.use{
            val point=checkNotNull(RawPoint138.prepare(a,w,h,6,lut))
            var calls=0
            var saved:EditorJpegOriginal.Tile?=null
            assertThrows(CancellationException::class.java){
                point.render(box,0,{if(++calls==8)throw CancellationException()}){basic->
                    r.readLinear138(box,0,basic){}.also{saved=it}
                }
            }
            assertTrue(checkNotNull(saved).bitmap.isRecycled)
            val t=Files.getLastModifiedTime(f.toPath())
            f.writeBytes(File(other.color.cubePath!!).readBytes())
            Files.setLastModifiedTime(f.toPath(),t)
            val problem=runCatching{r.recheckCube139(a){}}.exceptionOrNull()
            assertTrue(problem is IllegalArgumentException||problem is IllegalStateException)
        }
        assertThrows(IllegalStateException::class.java){lut.resolve(c){}}
    }

    @Test fun cancellationDuringStrongReadCannotRetireTheNewWindow(){
        val p=recipe()
        open().use{r->
            r.cube139.resolve(p.color){}
            var i=0
            assertThrows(CancellationException::class.java){
                r.recheck{if(++i==2)throw CancellationException("superseded during NEF check")}
            }
            i=0
            assertThrows(CancellationException::class.java){
                r.recheckCube139(p){if(++i==2)throw CancellationException("superseded during LUT check")}
            }
            r.recheck{}
            r.recheckCube139(p){}
            val q=RawWindow138(r,p,box,0)
            checkNotNull(r.readAdjusted138(q,{q}){}).close()
            assertEquals(1,decodes)
        }
    }

    @Test fun replacementKeepsAllTimestampsButCannotPassHandoff(){
        val a=recipe()
        val f=File(a.color.cubePath!!)
        val replacement=File(recipe(true).color.cubePath!!)
        open().use{r->
            val q=RawWindow138(r,a,box,0)
            val ready=checkNotNull(RawPoint138.prepare(a,w,h,6,r.cube139))
            val tile=ready.render(box,0,{}){r.readLinear138(box,0,it){}}
            val original=Files.readAttributes(f.toPath(),java.nio.file.attribute.BasicFileAttributes::class.java)
            val swap=File.createTempFile("pending139",".swap",root)
            try{
                swap.writeBytes(replacement.readBytes())
                val attributes=Files.getFileAttributeView(swap.toPath(),java.nio.file.attribute.BasicFileAttributeView::class.java)
                attributes.setTimes(original.lastModifiedTime(),null,original.creationTime())
                Files.move(swap.toPath(),f.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                assertEquals(original.size(),f.length())
                assertEquals(original.lastModifiedTime(),Files.getLastModifiedTime(f.toPath()))
                assertThrows(IllegalArgumentException::class.java){q.handoff(tile,{q}){}}
                assertTrue(tile.bitmap.isRecycled)
                assertThrows(IllegalArgumentException::class.java){r.readAdjusted138(q,{q}){}}
            }finally{swap.delete()}
        }
    }
}
