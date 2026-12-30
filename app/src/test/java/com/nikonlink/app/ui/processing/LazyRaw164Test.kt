package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], manifest=Config.NONE, application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LazyRaw164Test {
    private val host=Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity=host.get()
    private val frames=BroadcastFrameClock()
    private val engine=Recomposer(activity.lifecycleScope.coroutineContext+frames)
    private val main=Shadows.shadowOf(Looper.getMainLooper())
    private val calls=CopyOnWriteArrayList<String>()
    private val states=mutableListOf<String>()
    private val panes=mutableListOf<RawView162>()
    private val previews=mutableListOf<Bitmap>()
    private val temp=mutableListOf<File>()
    private val data=ByteArray(1739){it.toByte()}
    private val sha=FinishJson.sha256(data)
    private var base by mutableStateOf(IntSize(2539,1904))
    private var clip by mutableStateOf(IntSize(3040,1904))
    private val zoom=GalleryZoom().apply{
        configureOriginalRange(4096f/2539f,true)
        transform(4096f/2539f,Offset.Zero,Offset(1269.5f,952f),2539f,1904f)
    }
    private var layer by mutableStateOf<FinishRecipe?>(FinishRecipe(color=ColorLayer(
        adjust=Adjust(basic=BasicAdjust(exposure=.5f))),export=ExportLayer(sizeMode=SizeMode.SOURCE)))
    private var started by mutableStateOf(true)
    private var source by mutableStateOf(make(1))
    private var holder by mutableStateOf(owner(source))
    private fun make(index:Int,w:Int=4096):FinishIo.Decoded {
        val bitmap=Bitmap.createBitmap(8,6,Bitmap.Config.ARGB_8888).also(previews::add)
        return FinishIo.Decoded(bitmap,FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),
            "","source.NEF"),"",1f,"",1280,rawPreview=NikonRaw.Preview(8,6,FloatArray(144)),
            sourceUri=Uri.parse("content://media/external/file/$index"),sourceWidth=w,sourceHeight=3072,
            editorSourceSha=sha,editorRawInfo=FinishIo.EditorRawInfo(14,3,DoubleArray(4),null))
    }
    private fun owner(d:FinishIo.Decoded):RawView162 {
        val ppm=File(activity.cacheDir,"synthetic164-"+panes.size+".ppm").also(temp::add)
        return RawView162(d,{uri,i,r,original,check ->
            calls.add(uri.lastPathSegment+":"+original)
            EditorRawSession139.open(uri,i,r,original,check) {
                EditorRawReader138.bind(activity,uri,sha,4096,3072,3,check,version={"one"},verify={},
                    stream={data.inputStream()},extract={
                        val header="P6\n4096 3072\n65535\n".encodeToByteArray()
                        RandomAccessFile(ppm,"rw").use{f-> f.write(header);f.setLength(header.size+4096L*3072*6)}
                        val p=RawSpool09.verify(ppm,4096,3072,100000000L)
                        NikonRaw.EditorOriginal(ppm,RandomAccessFile(ppm,"r"),4096,3072,p.payload,null,null,3)
                    })
            }
        },{_,_->sha}).also(panes::add)
    }
    private fun step(n:Int=6) {
        repeat(n) {
            Snapshot.sendApplyNotifications()
            main.idleFor(Duration.ofMillis(36))
            frames.sendFrame(SystemClock.uptimeMillis()*1000000L)
            Thread.sleep(4)
        }
    }
    private fun until(ok:()->Boolean){
        repeat(300){if(ok())return;step(2)}
        fail("calls=$calls status=$states")
    }
    private fun exercise(body:()->Unit) {
        activity.lifecycleScope.launch(frames){engine.runRecomposeAndApplyChanges()}
        try {
            activity.setContent(parent=engine) {
                if(started)OriginalPixelsOverlay(true,source,clip,base,zoom,null,androidx.compose.ui.Modifier,
                    rawView162=holder,rawGrade162=layer){ states+=it }
            }
            step()
            body()
        } finally {
            started=false
            step()
            panes.forEach { it.close() }
            engine.cancel()
            host.pause().stop().destroy()
            previews.forEach { it.recycle() }
            assertTrue(temp.none{it.exists()})
        }
    }
    @Test fun oversizedUntilRotationAndPanUseOneP6()=exercise {
        repeat(4) {
            zoom.transform(1f,Offset(1f,1f),Offset.Zero,2539f,1904f)
            step()
        }
        assertEquals("oversized first view opened",0,calls.size)
        assertEquals(listOf("放大以读取原图细节"),states)
        // Rotation into a small window. Empty geometry is not a legal opening.
        base=IntSize.Zero;clip=IntSize.Zero
        step()
        assertTrue(calls.isEmpty())
        base=IntSize(400,300);clip=IntSize(400,640)
        zoom.configureOriginalRange(4096f/400f,true)
        zoom.transform(4096f/400f/zoom.scale,Offset.Zero,Offset(200f,150f),400f,300f)
        until { states.lastOrNull()=="原像素 · RAW 已调色" }
        assertEquals(listOf("1:false"),calls)
        assertTrue(temp.single().exists())
        repeat(2) {
            val count=states.size
            zoom.transform(1f,Offset(176f,1f),Offset.Zero,400f,300f)
            until {states.size>count && states.last()=="原像素 · RAW 已调色"}
        }
        zoom.transform(0.2f,Offset.Zero,Offset(200f,150f),400f,300f)
        until {states.last()=="放大以读取原图细节"}
        zoom.transform(5f,Offset.Zero,Offset(200f,150f),400f,300f)
        until {states.last()=="原像素 · RAW 已调色"}
        assertEquals(listOf("1:false"),calls)
        println("rotation pan and oversized re-entry calls=$calls statuses=$states")
    }
    @Test fun backgroundPhotoAndRecipeReplacementCannotResumeOldWait()=exercise {
        assertTrue(calls.isEmpty())
        started=false
        step()
        clip=IntSize(400,300)
        step()
        assertTrue(calls.isEmpty())
        clip=IntSize(3040,1904)
        started=true
        step()
        layer=null
        step()
        source=make(2)
        holder=owner(source)
        step()
        assertTrue(calls.isEmpty())
        zoom.transform(3f,Offset.Zero,Offset(1269.5f,952f),2539f,1904f)
        until {states.lastOrNull()=="原像素 · 未套用配方"}
        assertEquals(listOf("2:true"),calls)
        println("old owner canceled calls=$calls statuses=$states")
    }
    @Test fun preflightDoesNotAuthorizeDifferentRaster()=exercise {
        source=make(3,4095)
        holder=owner(source)
        clip=IntSize(400,300)
        until {states.any{it.contains("重新打开")||it.contains("变化")}}
        assertEquals(listOf("3:false"),calls)
        assertFalse(states.any{it.startsWith("原像素 · ")})
        assertFalse(temp.last().exists())
        println("wrong size calls=$calls statuses=$states")
    }
}
