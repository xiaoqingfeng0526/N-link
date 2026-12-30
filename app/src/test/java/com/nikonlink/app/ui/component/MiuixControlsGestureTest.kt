package com.nikonlink.app.ui.component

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
import top.yukonga.miuix.kmp.basic.Text
import java.time.Duration

/** Real window touches on Miuix controls. No direct invocation of semantics or action lambdas. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "w390dp-h854dp-port-mdpi",
    application = android.app.Application::class)
class MiuixControlsGestureTest {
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

    private fun touch(id: String, yFraction: Float = .5f, cancel: Boolean = false) {
        val hit = bounds.getValue(id)
        assertFalse("$id missing from the viewport", hit.isEmpty)
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                hit.center.x, hit.top + hit.height * yFraction, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            try { activity.dispatchTouchEvent(e) } finally { e.recycle() }
            frame(32)
        }
        send(MotionEvent.ACTION_DOWN)
        send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP)
        settle()
    }

    @Test fun switchTrackIsCenteredAndEdgesAreSingleTapTargets() {
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        val events = mutableListOf<Boolean>()
        render({
            FieldSwitch(checked, { checked = it; events += it }, target("switch"), enabled)
        }) {
            val hit = bounds.getValue("switch")
            assertEquals(50f, hit.width, .5f)
            assertEquals(48f, hit.height, .5f)
            touch("switch", cancel = true)
            assertTrue(events.isEmpty())
            touch("switch", yFraction = .08f)
            assertEquals(listOf(true), events)

            // Measure the rendered blue track independently of the transparent hit target.
            val rows = mutableSetOf<Int>()
            val cols = mutableSetOf<Int>()
            for (y in hit.top.toInt() until hit.bottom.toInt()) {
                for (x in hit.left.toInt() until hit.right.toInt()) {
                    val c = bitmap.getPixel(x, y)
                    if (Color.blue(c) - Color.red(c) > 60) {
                        rows.add(y)
                        cols.add(x)
                    }
                }
            }
            assertTrue("Switch track height: ${rows.size}", rows.size in 27..31)
            assertTrue("Switch track width: ${cols.size}", cols.size in 48..50)
            assertEquals(hit.center.y, (rows.first() + rows.last() + 1) / 2f, 1.5f)
            val thumb = bitmap.getPixel((hit.right - 14).toInt(), hit.center.y.toInt())
            assertTrue("Thumb must move to the right", Color.red(thumb) > 235)
            touch("switch", yFraction = .92f)
            assertEquals(listOf(true, false), events)
            enabled = false
            settle()
            touch("switch")
            assertEquals(listOf(true, false), events)
        }
    }

    @Test fun primaryButtonCancelDisabledAndCallbackReplacement() {
        var enabled by mutableStateOf(true)
        var revision by mutableIntStateOf(1)
        val actions = mutableListOf<Int>()
        render({
            val current = revision
            NLinkPrimaryButton({ actions += current }, target("apply"), enabled) { Text("应用") }
        }) {
            assertTrue(bounds.getValue("apply").height >= 48f)
            touch("apply", cancel = true)
            assertTrue(actions.isEmpty())
            touch("apply")
            assertEquals(listOf(1), actions)
            enabled = false
            settle()
            touch("apply")
            assertEquals(listOf(1), actions)
            revision = 2
            enabled = true
            settle()
            touch("apply")
            assertEquals(listOf(1, 2), actions)
        }
    }

    @Test fun settingsNavigationAndPlainActionStaySeparate() {
        val routes = mutableListOf<String>()
        var enabled by mutableStateOf(true)
        render({
            NLinkListRow("取景与拍摄", target("navigation"), value = "标准", enabled = enabled,
                onClick = { routes += "monitor" })
            NLinkListDivider()
            NLinkListRow("检查资源", target("plain"), showChevron = false,
                onClick = { routes += "resources" })
        }) {
            val above = bounds.getValue("navigation")
            val below = bounds.getValue("plain")
            assertTrue(above.height >= 48f && below.height >= 48f && above.bottom <= below.top)
            touch("navigation", cancel = true)
            assertTrue(routes.isEmpty())
            touch("navigation")
            assertEquals(listOf("monitor"), routes)
            enabled = false
            settle()
            touch("navigation")
            touch("plain")
            assertEquals(listOf("monitor", "resources"), routes)
        }
    }
}
