package com.nikonlink.app.camera.liveview

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.nikonlink.app.shared.common.HistogramCorner
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.ViewRootForTest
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
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class Touch60Test {
    @Test fun portraitOfflineChoice() = exercise(false, false)
    @Test @Config(qualifiers = "w850dp-h420dp-land-mdpi")
    fun landscapeDirectDelivery() = exercise(true, false)
    @Test @Config(qualifiers = "w850dp-h420dp-land-mdpi")
    fun videoDirectDelivery() = exercise(true, true)
    private fun exercise(landscape:Boolean, video:Boolean){
        val nav = arrayListOf<Int>()
        var open = 0
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val settings = AppSettings(activity)
        val screen = mutableStateOf(if (!video) LiveViewUiState(lvError = true, perfText = "0/30 帧", lvStateLabel="重试", grid = GuideGrid.OFF)
            else LiveViewUiState(lvRunning = true, lvStateLabel="监看中", grid = GuideGrid.OFF))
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
                    connectionLabel = if (video) "仅视频 · 无相机控制" else "连接设备",
                    onNavigate = { nav.add(it) }, onLink60 = if (video) null else ({ open++ }),
                    autoEnabled60 = true, videoOnly60 = video,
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

        fun find(v:View):ViewRootForTest? {
            if (v is ViewRootForTest) return v
            if(v is android.view.ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        fun labels():Map<String, List<SemanticsNode>> {
            val r=requireNotNull(find(decor))
            fun all(n:SemanticsNode):List<SemanticsNode> = listOf(n) + n.children.flatMap { all(it) }
            val ls=all(r.semanticsOwner.unmergedRootSemanticsNode)
            val tagged=ls.flatMap { n->
                val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                (texts + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).map { it to n }
            }
            return tagged.groupBy({it.first},{it.second})
        }
        fun hit(name:String, last:Boolean=false){
            val nodes=labels()
            val ns=checkNotNull(nodes[name]){"missing "+name+" available "+nodes.keys}
            val b=(if(last) ns.last() else ns.first()).boundsInWindow
            println("touch " + name + " " + b)
            assertTrue(b.width > 0 && b.height > 0)
            press(b.center.x-origin.x,b.center.y-origin.y,65)
        }
        if(!video){
            assertFalse(labels().keys.any{ it in listOf("重试","重试监看","0/30 帧","监看异常") })
            hit("联机方式")
            assertEquals(1,open)
            hit("连接相机")
            assertEquals(listOf(com.nikonlink.app.MainActivity.TAB_HOME),nav)
            nav.clear()
        }
        if(landscape){
            hit("自动出片 · 开")
            assertEquals(listOf(com.nikonlink.app.MainActivity.TAB_PROCESSING),nav)
            press(12f,210f,65)
            assertTrue("side panel absent "+labels().keys,labels().containsKey("收起侧边栏"))
            hit("自动出片 · 开")
            assertEquals(listOf(3,3),nav)
            screen.value=screen.value.copy(controlsVisible=false)
            settle()
            assertFalse(labels().containsKey("自动出片 · 开"))
        }
        assertEquals(0,retries)
        assertEquals(0,focus)
        host.pause().stop().destroy()
    }
}
