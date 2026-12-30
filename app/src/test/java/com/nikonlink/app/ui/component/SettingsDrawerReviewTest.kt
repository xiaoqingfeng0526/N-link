@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app.ui.component

import android.graphics.Bitmap
import android.graphics.Canvas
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.ui.settings.*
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
import java.io.File
import java.time.Duration

/** Only the Dialog's system window is replaced by the activity window. The drawer, settings
 * content, animated exit, back dispatcher and hit testing are the production implementations. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class SettingsDrawerReviewTest {
    @Test @Config(qualifiers="w384dp-h853dp-port-mdpi") fun phone() = review(384,853)
    @Test @Config(qualifiers="w853dp-h384dp-land-mdpi") fun wide() = review(853,384)
    @Test @Config(qualifiers="w667dp-h1067dp-port-mdpi") fun tall() = review(667,1067)
    @Test @Config(qualifiers="w1067dp-h667dp-land-mdpi") fun pad() = review(1067,667)

    private fun review(width: Int, height: Int) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            lateinit var root: RootForTest
            val main = Shadows.shadowOf(Looper.getMainLooper())
            val view = activity.window.decorView
            var mounted by mutableStateOf(true)
            var cancellations = 0
            var closes = 0
            activity.setContent(parent = engine) {
                root = LocalView.current as RootForTest
                NLinkTheme(darkTheme = false) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF363636))) {
                        if (mounted) FieldSettingsDrawer(
                            onDismissRequest = { cancellations++; mounted = false },
                            maxWidth = 920.dp, scrollContent = false,
                            window = { _, body -> body() },
                        ) { finish ->
                            SettingsScreen(
                                state = SettingsUiState(liveViewFpsLabel = "30 帧"),
                                callbacks = SettingsCallbacks({},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{}),
                                onClose = { finish { closes++; mounted = false } },
                            )
                        }
                    }
                }
            }
            fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
            fun settle() {
                repeat(15) {
                    Snapshot.sendApplyNotifications()
                    main.idleFor(Duration.ofMillis(40))
                    frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    view.measure(exact(width), exact(height))
                    view.layout(0,0,width,height)
                    view.draw(Canvas(bmp))
                }
            }
            fun find(label: String): SemanticsNode? {
                fun visit(n: SemanticsNode): SemanticsNode? {
                    if (n.config.getOrNull(SemanticsProperties.TestTag) == label ||
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label })
                        return n
                    for (child in n.children) visit(child)?.let { return it }
                    return null
                }
                return visit(root.semanticsOwner.unmergedRootSemanticsNode)
            }
            fun touch(x: Float, y: Float) {
                val down = SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
                    main.idleFor(Duration.ofMillis(24))
                }
            }
            settle()
            val tag = "settings-drawer"
            val rect = requireNotNull(find(tag)).boundsInWindow
            val viewport = root.semanticsOwner.unmergedRootSemanticsNode.boundsInWindow
            assertTrue("Expected a partial-height sheet: $rect in $viewport",
                rect.height in viewport.height*.45f..viewport.height*.83f)
            assertTrue("Tablet width limit: $rect",rect.width in 320f..minOf(width,920).toFloat())
            assertEquals(viewport.bottom,rect.bottom,1.5f)
            assertEquals(viewport.center.x,rect.center.x,1.5f)
            val folder = File("build/drawerReview").apply { mkdirs() }
            File(folder,"${width}x${height}-settings.png").outputStream().use {
                assertTrue(bmp.compress(Bitmap.CompressFormat.PNG,100,it))
            }
            if (width == 384) {
                val target = requireNotNull(find("取景与拍摄")).boundsInWindow.center
                touch(target.x, target.y)
                settle()
                assertNull("Subpage must replace the index", find("设置"))
                activity.onBackPressedDispatcher.onBackPressed()
                settle()
                assertNotNull("First back returns to settings",find("设置"))
                assertEquals(0,closes+cancellations)
            }
            repeat(2) { activity.onBackPressedDispatcher.onBackPressed() }
            assertEquals("Do not unmount before the exit animation",0,closes+cancellations)
            settle()
            assertNull(find(tag))
            assertEquals(1,closes)
            assertEquals(0,cancellations)
            mounted = true
            settle()
            val scrimY = (viewport.top + requireNotNull(find(tag)).boundsInWindow.top) / 2
            touch(width / 2f,scrimY)
            settle()
            assertNull(find(tag))
            assertEquals(1,closes)
            assertEquals(1,cancellations)
        } finally {
            engine.cancel()
            host.pause().stop().destroy()
            bmp.recycle()
        }
    }
}
