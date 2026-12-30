@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app.ui.transfer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.gallery.AlbumSource
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.PhotoFilter
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.flow.MutableSharedFlow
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest=Config.NONE, sdk=[34], qualifiers="w420dp-h850dp-mdpi", application=android.app.Application::class)
class PendingTouch92Test {
    @Test fun unlistedSourceUsesReadOnlyCallbackAndRealRowsKeepTheirOriginalHandle() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val decor = activity.window.decorView
        val main = Shadows.shadowOf(Looper.getMainLooper())
        val frame = Bitmap.createBitmap(420,850,Bitmap.Config.ARGB_8888)
        val work = File(activity.noBackupFilesDir,"capture-source-v11/"+"1".repeat(64))
        assertTrue(work.mkdirs())
        val original = File(work, "origin.jpg")
        val marker = File(work, "source-v1")
        marker.writeText("mock receipt")
        frame.eraseColor(0xff469188.toInt())
        original.outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.JPEG,90,it)) }
        val source = Uri.fromFile(original).toString()
        val request = FinishPending47("fixture92",source,"IMG_92.JPG",true)
        val pending = mutableListOf<String>()
        val clicked = mutableListOf<Pair<Int,Int>>()
        val arrivals = MutableSharedFlow<Int>()
        var state by mutableStateOf(TransferUiState(activeAlbum=AlbumSource.LOCAL))
        var aliases by mutableStateOf(emptyMap<String,String>())
        lateinit var root:RootForTest
        val meter = FinishProgress47.begin(request)
        try {
            activity.setContent(parent=engine) {
                root = LocalView.current as RootForTest
                NLinkTheme {
                    TransferScreen(state,{null},arrivals,{_,_,_->},{},{},{},{},{},{},{},
                        {file,pos-> clicked += file.handle to pos },{},{},{},{},{},{},{},onClickDelete={},
                        onPending92={ pending += it }, activeAliases92=aliases)
                }
            }
            fun step(n:Int=6) {
                repeat(n) {
                    Snapshot.sendApplyNotifications()
                    main.idleFor(Duration.ofMillis(36))
                    frames.sendFrame(SystemClock.uptimeMillis()*1_000_000L)
                    decor.measure(View.MeasureSpec.makeMeasureSpec(420,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(850,View.MeasureSpec.EXACTLY))
                    decor.layout(0,0,420,850)
                    decor.draw(Canvas(frame))
                }
            }
            fun find(label:String):SemanticsNode? {
                fun search(n:SemanticsNode):SemanticsNode? {
                    if(n.config.getOrNull(SemanticsProperties.TestTag)==label ||
                        label in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())return n
                    for(child in n.children) search(child)?.let{return it}
                    return null
                }
                return search(root.semanticsOwner.unmergedRootSemanticsNode)
            }
            fun tap(label:String) {
                val r=checkNotNull(find(label)){"Missing $label"}.boundsInWindow
                assertTrue(r.width>0 && r.height>0)
                val start=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)){
                    val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,r.center.x,r.center.y,0)
                    e.source=InputDevice.SOURCE_TOUCHSCREEN
                    try {activity.dispatchTouchEvent(e)} finally {e.recycle()}
                    main.idleFor(Duration.ofMillis(28))
                }
                step()
            }
            step()
            assertNotNull(find("pending-spinner92"))
            tap("pending-photo92")
            assertEquals(listOf(source),pending)
            assertTrue(clicked.isEmpty())
            val file=CameraFile(-19,"IMG_92.JPG",200,0,1,CameraFileFormat.JPEG)
            state=state.copy(photos=listOf(file),multiSelectMode=true)
            step()
            assertNull(find("pending-row92"))
            tap(file.fileName)
            assertEquals(listOf(-19 to 0),clicked)
            assertEquals(1,pending.size)
            state=state.copy(multiSelectMode=false,photoFilter=PhotoFilter.RAW)
            step()
            assertNull(find("pending-row92"))
            state=state.copy(photoFilter=PhotoFilter.ALL,activeAlbum=AlbumSource.CAMERA)
            step()
            assertNull(find("pending-row92"))
            state=state.copy(activeAlbum=AlbumSource.LOCAL)
            aliases=mapOf("content://media/external/file/19" to source)
            step()
            assertNull(find("pending-row92"))
            assertNotNull(find("pending-spinner92"))
            tap(file.fileName)
            assertEquals(listOf(-19 to 0,-19 to 0),clicked)
            assertEquals(1,pending.size)
            meter.saved()
            step()
            assertNull(find("pending-spinner92"))
        } finally {
            meter.cancel()
            engine.cancel()
            host.pause().stop().destroy()
            frame.recycle()
            original.delete()
            marker.delete()
            work.delete()
        }
    }
}
