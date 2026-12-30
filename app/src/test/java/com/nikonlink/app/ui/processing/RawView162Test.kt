package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.ExportFrame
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], manifest=Config.NONE, application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawView162Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val uri=Uri.parse("content://media/external/file/139")
    private val bytes=ByteArray(32123){(it*19).toByte()}
    private val sha=FinishJson.sha256(bytes)
    private val ppm get()=File(ctx.cacheDir,"p6-162.ppm")
    private val box=EditorRegionGeometry.Box(5,3,22,23)
    private val recipe=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=.5f))),
        export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private val input get()=FinishIo.Decoded(Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888),
        FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","camera.NEF"),"",1f,"",1280,
        rawPreview=NikonRaw.Preview(6,7,FloatArray(126)),sourceUri=uri,sourceWidth=51,sourceHeight=41,
        editorSourceSha=sha,editorRawInfo=FinishIo.EditorRawInfo(14,3,DoubleArray(4),null))
    private var version:String?="first"
    private var opens=0
    private var full=0
    private fun reader(camera:CameraReference?=null)=EditorRawReader138.bind(ctx,uri,sha,51,41,3,{},version={version},
        verify={full++},stream={opens++;bytes.inputStream()},extract={
            assertArrayEquals(bytes,it.readBytes())
            ppm.writeBytes("P6\n51 41\n65535\n".encodeToByteArray()+ByteArray(51*41*6){(it*7).toByte()})
            val p=RawSpool09.verify(ppm,51,41,100000000L)
            NikonRaw.EditorOriginal(ppm,RandomAccessFile(ppm,"r"),51,41,p.payload,null,camera,3)
        })
    private var fullChecks=0
    private var currentSha=sha
    private fun view(i:FinishIo.Decoded) = RawView162(i, { u,d,r,orig,check ->
        EditorRawSession139.open(u,d,r,orig,check){reader(i.rawPreview?.camera)}
    }) { _,_ -> fullChecks++;currentSha }

    @Test fun sameSessionBeforeAfterOriginalAndSocialKeepsSettings() {
        val i=input
        val social=recipe.copy(export=ExportLayer(sizeMode=SizeMode.SOCIAL,jpegQuality=73))
        val adjusted=checkNotNull(rawColor162(i,social))
        assertEquals(social.copy(export=social.export.copy(sizeMode=SizeMode.SOURCE)),adjusted)
        assertEquals(SizeMode.SOCIAL,social.export.sizeMode)
        val all=EditorRegionGeometry.Box(0,0,51,41)
        try {
            view(i).use { holder ->
                val first=holder.attach(i,adjusted,false){}
                first.read(box){}.use { tone ->
                    assertTrue(first.current())
                    val original=holder.attach(i,FinishRecipe(),true){}
                    assertFalse(first.current())
                    assertThrows(CancellationException::class.java){first.read(box){}}
                    original.read(box){}.use { assertFalse(tone.bitmap.sameAs(it.bitmap)) }
                    first.close() // A late close must not invalidate original mode.
                    original.verify{}
                    val second=holder.attach(i,recipe,false){}
                    assertFalse(original.current())
                    second.read(all){}.use { whole ->
                        val area=tone.plan.uprightHalo
                        for(y in area.t until area.b) for(x in area.l until area.r)
                            assertEquals(whole.bitmap.getPixel(x,y),tone.bitmap.getPixel(x-area.l,y-area.t))
                    }
                    repeat(4) { dx -> second.read(box.copy(l=box.l+dx)){}.close(); second.verify{} }
                    assertEquals(1,opens)
                    assertEquals(3,full)
                    assertEquals(2,fullChecks)
                    second.close()
                    assertFalse(second.current())
                }
            }
            assertFalse(ppm.exists())
            assertFalse(i.bitmap.isRecycled)
        } finally { i.bitmap.recycle() }
    }

    @Test fun commitRawRequiresExactCurrentReleaseAndOwner() {
        val i=input
        val image=StudioImage()
        image.input=i
        image.recipe=recipe
        image.previewEpoch=5
        val req=EditorPreviewRequest(recipe,false,true,111L,5L)
        val output=Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888)
        try {
            image.previewRequest=req
            for(stale in listOf(req.copy(epoch=4L),req.copy(clock=110L),req.copy(fit=false),
                req.copy(dragging=true),req.copy(recipe=FinishRecipe())))
                assertFalse(image.commitRawFrame162(i,stale,output,false))
            assertFalse(image.commitRawFrame162(i.copy(),req,output,false))
            assertNull(image.output)
            for(fit in listOf(true,false)) {
                val latest=req.copy(fit=fit)
                image.previewRequest=latest
                assertTrue(image.commitRawFrame162(i,latest,output,false))
                assertSame(output,image.output)
                assertEquals(recipe,image.cpuOutputRecipe)
                assertTrue(latest.canOpenColorDetail(image.settledColorRequest,false))
                assertFalse(latest.canOpenColorDetail(image.settledColorRequest,true))
                assertTrue(image.commitRawFrame162(i,latest,output,true))
                assertNull(image.settledColorRequest)
                val drag=latest.copy(dragging=true)
                image.previewRequest=drag
                assertTrue(image.commitRawFrame162(i,drag,output,false))
                assertNull(image.settledColorRequest)
            }
        } finally { output.recycle();i.bitmap.recycle() }
    }

    @Test fun canceledCoveredChecksCanRetryButInvalidReadersNeverRevive() {
        val i=input
        try {
            view(i).use { holder ->
                val pane=holder.attach(i,recipe,false){}
                pane.read(box){}.close()
                var calls=0
                assertThrows(CancellationException::class.java) {
                    pane.verify{ if(++calls==3) throw CancellationException() }
                }
                assertFalse(pane.current())
                pane.verify{}
                assertTrue(pane.current())
                assertEquals(1,opens)
                assertEquals(1,full)
                version=null
                assertThrows(EditorRawStage.SourceChanged::class.java){pane.verify{}}
                assertThrows(CancellationException::class.java){pane.verify{}}
                assertFalse(pane.current())
                assertFalse(ppm.exists())
            }
        } finally { i.bitmap.recycle() }
    }

    @Test fun sameMetadataDifferentBytesOnReentryCannotPublish() {
        val i=input
        try {
            view(i).use { holder ->
                val pane=holder.attach(i,recipe,false){}
                pane.read(box){}.close()
                val compare=holder.attach(i,FinishRecipe(),true){}
                currentSha=FinishJson.sha256(bytes.clone().also{it[17]++})
                assertThrows(EditorRawStage.SourceChanged::class.java){compare.read(box){}}
                assertFalse(compare.current())
                assertFalse(pane.current())
                assertEquals(1,fullChecks)
                assertEquals(1,opens)
            }
            assertFalse(ppm.exists())
        } finally { i.bitmap.recycle() }
    }

    @Test fun changedGrantOrOwnerAndCanceledReadsNeverPublish() {
        val i=input
        try {
            view(i).use { holder ->
                val pane=holder.attach(i,recipe,false){}
                var calls=0
                assertThrows(CancellationException::class.java){
                    pane.read(box){ if(++calls==10)throw CancellationException() }
                }
                assertFalse(pane.current())
                pane.read(box){}.close()
                assertTrue(pane.current())
                version="replaced"
                assertThrows(EditorRawStage.SourceChanged::class.java){pane.verify{}}
                assertFalse(pane.current())
                assertFalse(ppm.exists())
                assertThrows(IllegalStateException::class.java){holder.attach(i.copy(),recipe,true){}}
            }
            assertEquals(1,opens)
        } finally { i.bitmap.recycle() }
    }

    @Test fun unsupportedEditsAndUnprovenFileCannotSilentlyOpenNeutral() {
        val i=input
        try {
            val unsupported=recipe.copy(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(highlights=20f))))
            for(r in listOf(unsupported,recipe.copy(export=ExportLayer(ultraHdr=true)),
                recipe.copy(color=ColorLayer(source=ColorSource.NP3)), FinishRecipe())) {
                assertNull(rawColor162(i,r))
                view(i).use { holder ->
                    assertThrows(IllegalArgumentException::class.java){holder.attach(i,r,false){}}
                }
            }
            assertNull(rawColor162(i.copy(editorOffline=true),recipe))
            assertNull(rawColor162(i.copy(editorSourceSha=null),recipe))
            assertEquals(0,opens)
            val arbitrary=File(ctx.cacheDir,"not-a-receipt.nef").apply{writeBytes(bytes)}
            val f=i.copy(sourceUri=Uri.fromFile(arbitrary))
            RawView162(f,FinishIo(ctx)::openEditorRaw139){_,_ -> error("private path")}.use { holder ->
                for(original in listOf(false,true))
                    assertThrows(IllegalArgumentException::class.java){holder.attach(f,recipe,original){}}
            }
            assertTrue(arbitrary.exists())
        } finally { i.bitmap.recycle() }
    }

    @Test fun rawRenderKeepsVisibleAreaWithoutOverallocating128Grid() {
        val w=8280
        val h=5520
        for(outer in listOf(IntSize(2200,1550),IntSize(2370,1550),IntSize(2560,1600),IntSize(3040,1904))) {
            val display=if(outer.width*2>outer.height*3)IntSize((outer.height*1.5f).roundToInt(),outer.height)
                else IntSize(outer.width,(outer.width/1.5f).roundToInt())
            val zoom=GalleryZoom()
            val scale=maxOf(w.toFloat()/display.width,h.toFloat()/display.height,1f)
            zoom.configureOriginalRange(scale,true)
            val center=Offset(display.width*.5f,display.height*.5f)
            fun move(factor:Float,by:Offset) =
                zoom.transform(factor,by,center,display.width.toFloat(),display.height.toFloat())
            move(scale,Offset.Zero)
            var accepted=0
            var tight=0
            repeat(257) {
                move(1f,Offset(1f,1.5f))
                val shift=zoom.translation(1f,1f)
                val region=originalViewport(w,h,display,outer,zoom.scale,shift.x,shift.y)
                val tile=rawViewport162(w,h,region)
                if(tile!=null) {
                    accepted++
                    assertTrue(tile.l<=region.l && tile.t<=region.t && tile.r>=region.r && tile.b>=region.b)
                    assertTrue(tile.width.toLong()*tile.height<=3_900_000L)
                    val area=EditorRegionGeometry.plan(w,h,1,tile,8).uprightHalo
                    assertTrue(area.width.toLong()*area.height<=4L*1024*1024)
                    if(tile==region)tight++
                }
            }
            println("NEF viewport $outer accepted=$accepted exact=$tight")
            if(outer.width<=2370){assertEquals(257,accepted);assertTrue(tight>0)}
            else assertEquals(0,accepted)
        }
        // Valid 3.9 MP lands exactly on the core cap, larger or out-of-source requests fail.
        val exact=EditorRegionGeometry.Box(1,1,2601,1501)
        assertNotNull(rawViewport162(w,h,exact))
        assertNull(rawViewport162(w,h,exact.copy(r=2602)))
        assertNull(rawViewport162(w,h,exact.copy(r=w+1)))
        // Very wide 3.9 MP core remains under the core cap while halo alone exceeds 4 Mi px.
        assertNull(rawViewport162(22000,500,EditorRegionGeometry.Box(100,10,20100,205)))
        assertNull(rawViewport162(65535,65535,EditorRegionGeometry.Box(0,0,65535,65535)))
    }

    @Test fun originalUsesCameraReferenceWithoutEnablingLinearColor() {
        val neutral=input
        val camera=CameraReference.restoreEditorProxy(FloatArray(65537){(it / 32768f).coerceAtMost(1f)},1f,"fixture")
        val i=neutral.copy(rawPreview=requireNotNull(neutral.rawPreview).copy(camera=camera))
        val reference=recipe.copy(color=recipe.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
        try {
            assertNull(rawColor162(i,reference))
            assertNull(rawColor162(i,recipe))
            val linear=view(neutral).use { h ->
                h.attach(neutral,FinishRecipe(),true){}.read(box){}.use{it.bitmap.getPixel(1,1)}
            }
            val expected=reader(camera).use { raw ->
                raw.read(box,8){}.use{it.bitmap.getPixel(1,1)}
            }
            assertNotEquals(linear,expected)
            view(i).use { h ->
                assertThrows(IllegalArgumentException::class.java){h.attach(i,reference,false){}}
                assertThrows(IllegalArgumentException::class.java){h.attach(i,recipe,false){}}
                val pane=h.attach(i,FinishRecipe(),true){}
                pane.read(box){}.use { assertEquals(expected,it.bitmap.getPixel(1,1)) }
                assertThrows(IllegalArgumentException::class.java){h.attach(i,recipe,false){}}
                assertFalse(pane.current())
            }
            assertFalse(ppm.exists())
        } finally { neutral.bitmap.recycle() }
    }
}
