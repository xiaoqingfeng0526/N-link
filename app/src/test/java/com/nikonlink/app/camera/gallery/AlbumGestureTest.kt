package com.nikonlink.app.camera.gallery

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.nikonlink.app.ui.theme.NLinkTheme
import com.nikonlink.app.ui.transfer.TransferScreen
import com.nikonlink.app.ui.transfer.TransferUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "w420dp-h850dp-mdpi", application = android.app.Application::class)
class AlbumGestureTest {
    @Test fun pinchChangesVisibleGridWithoutSelectingOrOpeningPhotos() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val screen = host.get()
        val arrivals = MutableSharedFlow<Int>()
        var visible = emptyList<Int>()
        var actions = 0
        var opens = 0
        var columns = 3
        val state = mutableStateOf(TransferUiState(loading = true, objectCount = 420))
        screen.setContent {
            NLinkTheme {
                TransferScreen(state.value, { null }, arrivals, { items, _, cols -> visible = items; columns = cols },
                    {}, {}, {}, {}, {}, {}, {}, { _, _ -> opens++; actions++ }, { selected ->
                        actions++
                        state.value = state.value.copy(selectedHandles = selected, multiSelectMode = true)
                    },
                    {}, {}, {}, {}, {}, {}, {})
            }
        }
        fun settle() {
            val decor = screen.window.decorView
            repeat(5) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80))
                decor.measure(android.view.View.MeasureSpec.makeMeasureSpec(420, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(850, android.view.View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, 420, 850)
            }
            val pic = android.graphics.Bitmap.createBitmap(420,850,android.graphics.Bitmap.Config.ARGB_8888)
            decor.draw(android.graphics.Canvas(pic))
            pic.recycle()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        }
        settle()
        assertTrue(visible.isEmpty())
        val first = (420 downTo 361).map {
            CameraFile(it, "IMG_" + it + ".JPG", 200, 0, 1, CameraFileFormat.JPEG)
        }
        state.value = state.value.copy(photos = first, loadedCount = first.size)
        settle()
        val before = visible.size
        assertEquals(420, visible.firstOrNull())
        assertTrue(before in 3..30)
        fun gesture(from: Float, to: Float) {
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, span: Float, count: Int) {
                val props = Array(count) { i -> MotionEvent.PointerProperties().apply {
                    id = i
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                    x = if (i == 0) 210f - span else 210f + span
                    y = 460f
                    pressure = 1f
                    size = 1f
                } }
                val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, count, props, coords,
                    0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                screen.dispatchTouchEvent(e)
                e.recycle()
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            }
            send(MotionEvent.ACTION_DOWN, from, 1)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), from, 2)
            send(MotionEvent.ACTION_MOVE, to, 2)
            send(MotionEvent.ACTION_POINTER_UP or (1 shl 8), to, 2)
            send(MotionEvent.ACTION_UP, to, 1)
            settle()
        }
        gesture(70f, 88f)
        assertEquals(2, columns)
        assertTrue("spread " + visible.size + " vs " + before, visible.size in 1 until before)
        val enlarged = visible.size
        gesture(88f, 70f)
        assertEquals(3, columns)
        assertTrue("pinch " + visible.size + " vs " + enlarged, visible.size > enlarged)
        assertEquals(0, actions)
        // The same live grid must distinguish pinch, tap and a held drag. Up must
        // not leak to the photo below; returning to the anchor restores its baseline.
        val pressed = SystemClock.uptimeMillis()
        fun finger(action: Int, x: Float, y: Float, wait: Long = 60) {
            val e = MotionEvent.obtain(pressed, SystemClock.uptimeMillis(), action, x, y, 0)
            e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            screen.dispatchTouchEvent(e)
            e.recycle()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(wait))
        }
        finger(MotionEvent.ACTION_DOWN, 60f, 460f, 700)
        val anchor = state.value.selectedHandles
        assertEquals(1, anchor.size)
        finger(MotionEvent.ACTION_MOVE, 350f, 460f)
        assertTrue(state.value.selectedHandles.size >= 3)
        finger(MotionEvent.ACTION_MOVE, 60f, 460f)
        assertEquals(anchor, state.value.selectedHandles)
        finger(MotionEvent.ACTION_MOVE, 60f, 824f, 800)
        val swept = state.value.selectedHandles
        assertTrue("edge motion must reach beyond the visible rows", swept.size > 9)
        finger(MotionEvent.ACTION_UP, 60f, 824f)
        settle()
        assertEquals(0, opens)
        assertEquals(swept, state.value.selectedHandles)
        host.pause().stop().destroy()
    }
}
