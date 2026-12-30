package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

import java.time.Duration

/** Tests physical touch events in a Robolectric window, not HDR display hardware. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "w390dp-h854dp-port-mdpi",
    application = android.app.Application::class)
class HdrHold60Test {
    private lateinit var activity: ComponentActivity
    private lateinit var frames: BroadcastFrameClock
    private lateinit var bitmap: Bitmap
    private val bounds = mutableMapOf<String, Rect>()
    private val main get() = Shadows.shadowOf(Looper.getMainLooper())

    private fun target(id: String) = Modifier.onGloballyPositioned { bounds[id] = it.boundsInWindow() }

    private fun render(content: @Composable () -> Unit, verify: () -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity = host.get()
        val cfg = activity.resources.configuration
        bitmap = Bitmap.createBitmap(cfg.screenWidthDp, cfg.screenHeightDp, Bitmap.Config.ARGB_8888)
        frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        try {
            activity.setContent(parent = engine) {
                NLinkTheme(darkTheme = false) {
                    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White)
                        .padding(20.dp)) { content() }
                }
            }
            settle()
            verify()
        } finally {
            engine.cancel()
            host.pause().stop().destroy()
            bitmap.recycle()
        }
    }

    private fun frame(ms: Long) {
        Snapshot.sendApplyNotifications()
        main.idleFor(Duration.ofMillis(ms))
        frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
    }

    private fun settle() {
        val decor = activity.window.decorView
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        repeat(10) {
            frame(60)
            decor.measure(exact(bitmap.width), exact(bitmap.height))
            decor.layout(0, 0, bitmap.width, bitmap.height)
            decor.draw(Canvas(bitmap))
        }
    }


    @Test fun revealThenReturnAndCancelOnSourceOrCapabilityChange() {
        var owner by mutableStateOf(Any())
        var supported by mutableStateOf(true)
        var comparing by mutableStateOf(false)
        val events = mutableListOf<Boolean>()
        var at = 0L
        fun send(action: Int) {
            if (action == MotionEvent.ACTION_DOWN) at = SystemClock.uptimeMillis()
            val e = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, 136f, 214f, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            try { activity.dispatchTouchEvent(e) } finally { e.recycle() }
            frame(24)
        }
        render({
            Box(Modifier.fillMaxSize().hdrHold60(owner, supported) {
                comparing = it
                events.add(it)
            }) {
                if (comparing) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Red))
                else Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Blue))
            }
        }) {
            send(MotionEvent.ACTION_DOWN)
            send(MotionEvent.ACTION_UP)
            assertTrue(events.isEmpty())
            for (case in 0..3) {
                send(MotionEvent.ACTION_DOWN)
                frame(720)
                settle()
                assertTrue(comparing)
                when (case) {
                    0 -> send(MotionEvent.ACTION_UP)
                    1 -> send(MotionEvent.ACTION_CANCEL)
                    2 -> owner = Any()
                    else -> supported = false
                }
                settle()
                assertFalse(comparing)
                if (case >= 2) send(MotionEvent.ACTION_UP)
            }
            send(MotionEvent.ACTION_DOWN)
            frame(750)
            send(MotionEvent.ACTION_UP)
            assertEquals(List(8) { it % 2 == 0 }, events)
        }
    }
}
