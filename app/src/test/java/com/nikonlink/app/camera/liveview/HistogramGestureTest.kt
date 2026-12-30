package com.nikonlink.app.camera.liveview

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.nikonlink.app.shared.common.HistogramCorner
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.ui.liveview.LiveViewScreen
import com.nikonlink.app.ui.liveview.LiveViewUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "w420dp-h850dp-mdpi", application = android.app.Application::class)
class HistogramGestureTest {
    @Test fun heldChartSwitchesOnceAndDoesNotFocusOrToggleVisibility() = exerciseLiveView(false)
    @Test fun saveIsIndependentOfFrozenFrameRecoveryAndControls() = exerciseLiveView(true)

    @Test @Config(qualifiers = "w850dp-h420dp-land-mdpi")
    fun landscapeErrorCanSaveWithoutSharingOrRetrying() = exerciseLiveView(true, landscape = true)

    @Test @Config(qualifiers = "w850dp-h420dp-land-mdpi")
    fun landscapeCornerHitBoxTracksTheChart() = exerciseLiveView(false, landscape = true)

    @Test fun dragSurvivesDelayedHoldAndDoesNotFocus() = exerciseLiveView(false, drag = true)

    @Test @Config(qualifiers = "w850dp-h420dp-land-mdpi")
    fun dragLandscapeRemembersSeparatePosition() = exerciseLiveView(false, landscape = true, drag = true)

    @Test fun freePositionConstrainedAroundControlsAndRestoredAfterResize() {
        val bounds = com.nikonlink.app.ui.liveview.ChartBounds(16, 64, 268, 560, 103, 166)
        for (x in -50..500 step 15) for (y in -50..750 step 20) {
            val offset = bounds.project(androidx.compose.ui.unit.IntOffset(x, y))
            assertTrue(offset.x in 16..268 && offset.y in 64..560)
            assertTrue(offset.x <= 103 || offset.y >= 166)
            val fractions = bounds.normalize(offset)
            assertEquals(offset, bounds.restore(fractions, HistogramCorner.TOP_START))
            val resized = bounds.copy(right = 480, bottom = 700).restore(fractions, HistogramCorner.BOTTOM_END)
            assertTrue(resized.x in 16..480 && resized.y in 64..700)
            assertTrue(resized.x <= 103 || resized.y >= 166)
        }
        assertFalse(bounds.copy(bottom = 63).fits)
        assertFalse(bounds.copy(left = 276).fits)
    }

    private fun exerciseLiveView(testSave: Boolean, landscape: Boolean = false, drag: Boolean = false) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val settings = AppSettings(activity)
        val screen = mutableStateOf(if (landscape && testSave) LiveViewUiState(lvError = true, grid = GuideGrid.OFF)
            else LiveViewUiState(lvRunning = true, histogramVisible = true, grid = GuideGrid.OFF))
        var origin = Offset.Zero
        val bitmap = if (landscape) ImageBitmap(850, 420) else ImageBitmap(420, 850)
        var focus = 0
        var saves = 0
        var retries = 0
        var oldReports = 0
        val width = if (landscape) 850 else 420
        val height = if (landscape) 420 else 850
        var toggles = 0
        var switches = 0
        var renderedCorner: HistogramCorner? = null
        // A class-wide Robolectric sandbox can retain the previous Activity's
        // AndroidUiDispatcher. Give this window its own controllable frame clock.
        val frames = BroadcastFrameClock()
        val recomposer = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { recomposer.runRecomposeAndApplyChanges() }
        activity.setContent(parent = recomposer) {
            val corner = screen.value.histogramCorner
            androidx.compose.runtime.SideEffect { renderedCorner = corner }
            NLinkTheme {
                LiveViewScreen(
                    modifier = Modifier.onGloballyPositioned { origin = it.positionInWindow() },
                    state = screen.value, isLandscape = landscape, locked = false,
                    onLock = {}, onVideo = {}, frameProvider = { bitmap }, onFrameDrawn = {},
                    osdProvider = { null }, onToggleCameraOsd = {}, onToggleAppOsd = {},
                    histogramProvider = { FloatArray(64) }, onViewportSizeChanged = { _, _ -> },
                    onTapFocus = { _, _ -> focus++ }, onClose = {}, onClickMode = {}, onClickAfMode = {},
                    onToggleLiveView = { retries++ }, onReport = { oldReports++ }, onClickRotate = {}, onClickParam = {},
                    onSaveUsbDiagnostics = { saves++ },
                    onSelectSheetOption = {}, onManualParamInput = {}, onDismissSheet = {},
                    onToggleGrid = {}, onGridOptions = {}, onFps = {}, onLook = {}, onToggleSafeArea = {},
                    onToggleHistogram = { toggles++ },
                    onMoveHistogram = { wide, pos ->
                        settings.moveChart(wide, pos)
                        screen.value = if (wide) screen.value.copy(chartLandscape = pos)
                            else screen.value.copy(chartPortrait = pos)
                    },
                    onCycleHistogram = {
                        switches++
                        settings.histogramRgb = !screen.value.histogramRgb
                        screen.value = screen.value.copy(histogramRgb = settings.histogramRgb)
                    },
                    onCycleZoom = {}, onToggleControls = {}, onClickShootingOptions = {}, onClickShutter = {},
                )
            }
        }
        val decor = activity.window.decorView
        fun waitMs(ms: Long) = Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        fun settle() {
            repeat(5) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                waitMs(60)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, width, height)
            }
        }
        fun press(x: Float, y: Float, ms: Long) {
            val t = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x + origin.x, y + origin.y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                activity.dispatchTouchEvent(event)
                event.recycle()
                waitMs(if (action == MotionEvent.ACTION_DOWN) ms else 50)
            }
            settle()
        }
        settle()
        if (drag) {
            val from = if (landscape) Offset(100f, 38f) else Offset(78f, 92f)
            val target = if (landscape) Offset(408f, 198f) else Offset(190f, 312f)
            val other = com.nikonlink.app.shared.common.HistogramPosition(.27f, .65f)
            settings.moveChart(!landscape, other)
            fun dragTo(a: Offset, b: Offset, cancel: Boolean = false) {
                val t = SystemClock.uptimeMillis()
                fun send(action: Int, point: Offset) {
                    val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, point.x + origin.x, point.y + origin.y, 0)
                    e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    activity.dispatchTouchEvent(e)
                    e.recycle()
                }
                send(MotionEvent.ACTION_DOWN, a)
                waitMs(740)
                send(MotionEvent.ACTION_MOVE, b)
                settle()
                send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, b)
                settle()
            }
            dragTo(from, target, cancel = true)
            assertNull(settings.chartPosition(landscape))
            dragTo(from, target)
            val position = AppSettings(activity).chartPosition(landscape)
            assertNotNull(position)
            assertTrue(position!!.x in 0.1f..0.9f && position.y in 0.1f..0.9f)
            assertEquals(other, AppSettings(activity).chartPosition(!landscape))
            assertEquals(0, switches)
            assertEquals(0, focus)
            assertEquals(0, saves)
            press(target.x, target.y, 740)
            assertEquals(1, switches)
            press(target.x, target.y, 70)
            assertEquals(1, focus)
            assertEquals(0, toggles)
            settings.histogramCorner = HistogramCorner.TOP_START
            assertNull(settings.chartPosition(true))
            assertNull(settings.chartPosition(false))
            host.pause().stop().destroy()
            return
        }
        if (landscape && testSave) {
            press(795f, 80f, 60)
            assertEquals("origin=$origin", 1, saves)
            assertEquals(0, retries)
            assertEquals(0, oldReports)
            host.pause().stop().destroy()
            return
        }
        if (testSave) {
            // A stale image, then a cold reconnect, a permission overlay, and an LV error.
            press(365f, 135f, 60)
            assertEquals(1, saves)
            screen.value = LiveViewUiState(usbRecovery = "重新检测 USB", grid = GuideGrid.OFF)
            settle()
            press(365f, 135f, 60)
            assertEquals(2, saves)
            screen.value = screen.value.copy(controlsVisible = false, usbRecovery = "等待系统授权", usbPending = true)
            settle()
            press(365f, 135f, 60)
            assertEquals(3, saves)
            assertEquals(0, retries)
            assertEquals(0, oldReports)
            assertEquals(0, focus)
            host.pause().stop().destroy()
            return
        }
        if (landscape) {
            settings.histogramCorner = HistogramCorner.BOTTOM_END
            screen.value = screen.value.copy(histogramCorner = AppSettings(activity).histogramCorner)
            settle()
            press(772f, 380f, 750)
            assertEquals(1, switches)
            press(772f, 380f, 60)
            assertEquals(1, focus)
            assertEquals(0, saves)
            assertEquals(0, toggles)
            host.pause().stop().destroy()
            return
        }
        assertTrue(settings.histogramRgb)
        press(78f, 92f, 750)
        assertEquals("origin=$origin, focus=$focus", 1, switches)
        assertFalse(AppSettings(activity).histogramRgb)
        assertEquals(0, focus)
        press(78f, 92f, 60)
        assertEquals(1, focus)
        press(78f, 92f, 750)
        assertEquals(2, switches)
        assertTrue(AppSettings(activity).histogramRgb)
        assertEquals(0, toggles)
        assertEquals(1, focus)
        settings.histogramCorner = HistogramCorner.TOP_END
        screen.value = screen.value.copy(histogramCorner = AppSettings(activity).histogramCorner)
        assertEquals(HistogramCorner.TOP_END, screen.value.histogramCorner)
        settle()
        assertEquals(HistogramCorner.TOP_END, renderedCorner)
        press(345f, 195f, 750)
        assertEquals("origin=$origin focus=$focus saves=$saves", 3, switches)
        press(345f, 195f, 60)
        assertEquals(2, focus)
        press(345f, 135f, 60)
        assertEquals(1, saves)
        assertEquals(0, toggles)
        host.pause().stop().destroy()
    }
}
