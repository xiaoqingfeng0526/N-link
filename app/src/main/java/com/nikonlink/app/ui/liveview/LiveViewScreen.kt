package com.nikonlink.app.ui.liveview

import com.nikonlink.app.MainActivity
import com.nikonlink.app.shared.common.HistogramCorner
import com.nikonlink.app.shared.common.HistogramPosition
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.offset
import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import com.nikonlink.app.camera.liveview.LvViewport
import com.nikonlink.app.camera.liveview.LvPoint
import com.nikonlink.app.camera.liveview.GridGeometry
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nikonlink.app.R
import com.nikonlink.app.camera.liveview.GuideGrid
import com.nikonlink.app.camera.liveview.GuideOpacity
import com.nikonlink.app.ui.component.NLinkBadge
import com.nikonlink.app.ui.component.NLinkBadgeVariant
import com.nikonlink.app.ui.component.NLinkHistogramCanvas
import com.nikonlink.app.ui.component.NLinkPrimaryButton
import com.nikonlink.app.ui.theme.NLinkMotion
import com.nikonlink.app.ui.theme.NLinkSpacing
import kotlin.math.min

private val LvPanelBg = Color(0xF5141416)
private val LvCardBg = Color(0xF21B1B1D)
private val LvChipBg = Color(0xF2252527)
private val LvOutline = Color(0x26FFFFFF)
private val LvAccent = Color(0xFFFFE100)
private val LvScrim = Color(0x8C000000)

/** 侧边栏宽度下限：黑边算出来窄于它，就改走覆盖式，不硬把面板压到画面上。 */
private val LvSidePanelMinWidth = 120.dp

/** 覆盖式（黑边不够宽时）面板的宽度。 */
private val LvSidePanelOverlayWidth = 280.dp

private val HistogramWidth = 128.dp
private val HistogramHeight = 56.dp
private val HistogramTop = 64.dp

/** Safe travel for the chart's leading/top corner. Coordinates are logical
 * (also works in RTL). Projection out of the diagnostics/lock cut-out chooses
 * the nearest free edge instead of reserving the full width of both rows. */
internal data class ChartBounds(
    val left: Int, val top: Int, val right: Int, val bottom: Int,
    val cutX: Int, val cutY: Int,
) {
    val fits get() = left <= right && top <= bottom && (cutX >= left || cutY <= bottom)

    fun project(point: IntOffset): IntOffset {
        if (!fits) return IntOffset.Zero
        val x = point.x.coerceIn(left, right)
        val y = point.y.coerceIn(top, bottom)
        if (x <= cutX || y >= cutY) return IntOffset(x, y)
        return if (cutX >= left && (cutY > bottom || x - cutX < cutY - y))
            IntOffset(cutX, y) else IntOffset(x, cutY)
    }

    fun restore(value: HistogramPosition?, preset: HistogramCorner): IntOffset =
        if (value == null) project(IntOffset(if (preset.end) right else left,
            if (preset.lower) bottom else if (preset.end) maxOf(top, cutY) else top))
        else project(IntOffset(left + ((right - left) * value.x).roundToInt(),
            top + ((bottom - top) * value.y).roundToInt()))

    fun normalize(offset: IntOffset): HistogramPosition {
        val safe = project(offset)
        return HistogramPosition((safe.x - left).toFloat() / maxOf(1, right - left),
            (safe.y - top).toFloat() / maxOf(1, bottom - top))
    }
}


@Immutable
data class LiveViewParamSheetUi(
    val title: String,
    val currentValue: String,
    val options: List<String>,
    val selectedIndex: Int,
) {
    val supportsManualInput: Boolean get() = title == "快门" || title == "光圈" || title == "ISO"
}

@Immutable
data class LiveViewUiState(
    val lvRunning: Boolean = false,
    val lvStarting: Boolean = false,
    val lvError: Boolean = false,
    val lvStateLabel: String = "未监看",
    val usbRecovery: String? = null,
    val usbPending: Boolean = false,
    val perfText: String = "",
    val modeLabel: String = "模式 -- ▾",
    val shutterEnabled: Boolean = false,
    val apertureEnabled: Boolean = false,
    val modeEnabled: Boolean = false,
    val afModeLabel: String = "AF-S",
    val shutterValue: String = "--",
    val apertureValue: String = "--",
    val isoValue: String = "--",
    val evValue: String = "--",
    val wbValue: String = "--",
    val controlsVisible: Boolean = true,
    val cameraOsd: Boolean = false,
    val cameraOsdStatus: String = "已关闭",
    val appOsd: Boolean = true,
    val grid: GuideGrid = GuideGrid.THIRDS,
    val gridOpacity: GuideOpacity = GuideOpacity.NORMAL,
    val safeAreaVisible: Boolean = false,
    val histogramVisible: Boolean = false,
    val histogramRgb: Boolean = true,
    val histogramCorner: HistogramCorner = HistogramCorner.TOP_START,
    val chartLandscape: HistogramPosition? = null,
    val chartPortrait: HistogramPosition? = null,
    val lookName: String? = null,
    val gridWidth: Int = 2,
    val zoom: Float = 1f,
    val zoomLabel: String = "1×",
    val previewTurns:Int=0,
    val fillPreview:Boolean=false,
    val zebraIre:Int?=null,
    val flashActive: Boolean = false,
    val focalLabel: String = "— mm",
    val videoMode: Boolean = false,
    val recording: Boolean = false,
    val movieCommandLabel: String? = null,
    val movieCommandBusy: Boolean = false,
    val bulbExposing: Boolean = false,
    val shootingStatus: String? = null,
    val focusNormalized: Pair<Float, Float>? = null,
    val focusReadback:Boolean=false,
    val activeSheet: LiveViewParamSheetUi? = null,
    val monitorLook96:Boolean=true,
    val monitorHistogram96:Boolean=true,
    val monitorOptions96:Boolean=true,
) {
    val histogramLabel get() = if (histogramRgb) "RGB 直方图" else "亮度直方图"
    val showHistogram get() = appOsd && histogramVisible && controlsVisible
}

internal fun LiveViewUiState.closeTarget(dismiss: () -> Unit, leave: () -> Unit) =
    if (activeSheet != null) dismiss else leave

@Composable
fun LiveViewScreen(
    state: LiveViewUiState,
    isLandscape: Boolean,
    locked: Boolean,
    onLock: () -> Unit,
    onVideo: () -> Unit,
    frameProvider: () -> ImageBitmap?,
    onFrameDrawn: () -> Unit,
    osdProvider: () -> ImageBitmap?,
    onToggleCameraOsd: () -> Unit,
    onToggleAppOsd: () -> Unit,
    histogramProvider: () -> FloatArray,
    onViewportSizeChanged: (Int, Int) -> Unit,
    onTapFocus: (Float, Float) -> Unit,
    onViewportZoom:(Float)->Unit={},
    zebraProvider:()->ImageBitmap?={null},
    onFocusActions: () -> Unit = {},
    onClose: () -> Unit,
    onClickMode: () -> Unit,
    onClickAfMode: () -> Unit,
    onToggleLiveView: () -> Unit,
    onReport: () -> Unit,
    onSaveUsbDiagnostics: () -> Unit,
    onClickRotate: () -> Unit,
    onClickParam: (String) -> Unit,
    onSelectSheetOption: (Int) -> Unit,
    onManualParamInput: () -> Unit,
    onDismissSheet: () -> Unit,
    onToggleGrid: () -> Unit,
    onGridOptions: () -> Unit,
    onFps: () -> Unit,
    onLook: () -> Unit,
    onToggleSafeArea: () -> Unit,
    onToggleHistogram: () -> Unit,
    onCycleHistogram: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleControls: () -> Unit,
    onClickShootingOptions: () -> Unit,
    onClickShutter: () -> Unit,
    onMoveHistogram: (Boolean, HistogramPosition) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    connectionLabel: String = "已连接",
    onNavigate: (Int) -> Unit = {},
    videoSize: IntSize? = null,
    sourceWaveform: ImageBitmap? = null,
    autoEnabled60: Boolean? = null,
    onLink60: (() -> Unit)? = null,
    videoOnly60: Boolean = false,
    videoLayer: (@Composable (com.nikonlink.app.camera.liveview.video.MonitorPlacement) -> Unit)? = null,
) {
    val badge = MonitorBadge60.from(connectionLabel, state.usbRecovery, state.lvRunning, state.lvStarting, state.lvError)
    val needsCamera = !videoOnly60 && badge.openConnection
    val monitorError = state.lvError && !needsCamera && state.usbRecovery == null
    val activation: () -> Unit = if (needsCamera) ({ onNavigate(MainActivity.TAB_HOME) }) else onToggleLiveView
    val allowMonitor = videoOnly60 || (!state.usbPending && !state.lvStarting)
    val badgeLabel = if (videoOnly60 || badge == MonitorBadge60.LIVE) state.lvStateLabel else badge.title
    val badgeTone = when {
        badge.danger -> NLinkBadgeVariant.Danger
        badge == MonitorBadge60.LIVE -> NLinkBadgeVariant.Success
        else -> NLinkBadgeVariant.Neutral
    }
    val showRate = if (videoOnly60) state.perfText.isNotBlank() else badge.showRate(state.perfText)
    val allowShutter = badge != MonitorBadge60.DETACHED || state.bulbExposing || state.recording
    val flashAlpha by animateFloatAsState(
        targetValue = if (state.flashActive) 0.7f else 0f,
        label = "lv_shutter_flash",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { sz ->
                if (sz.width > 0 && sz.height > 0) onViewportSizeChanged(sz.width, sz.height)
            },
    ) {
        val density = LocalDensity.current

        // 每次转入横屏都从收起状态开始。
        var sidePanelOpen by remember(isLandscape) { mutableStateOf(false) }

        // 画面宽高比：从取景帧尺寸算，跟随相机画幅（3:2 / 4:3 / 16:9 …）。
        // 读的是帧 state，但 derivedStateOf 只在"比例变了"时才让下游重组，
        // 所以 30fps 换帧不会带来这块的布局计算；取景帧路径本身一行没动。
        val frameProviderRef = rememberUpdatedState(frameProvider)
        val frameSize by remember(videoSize) {
            derivedStateOf {
                val bmp = frameProviderRef.value()
                videoSize ?: (if (bmp == null) IntSize.Zero else IntSize(bmp.width, bmp.height))
            }
        }
        val frameAspect = if (frameSize.height > 0) frameSize.width.toFloat() / frameSize.height
            else LvFrameAspectFallback

        val sidePanelMetrics = remember(maxWidth, maxHeight, frameAspect, density) {
            with(density) {
                lvLandscapePanelMetrics(
                    screenWidthPx = maxWidth.toPx(),
                    screenHeightPx = maxHeight.toPx(),
                    frameAspect = frameAspect,
                    minPanelWidthPx = LvSidePanelMinWidth.toPx(),
                    overlayWidthPx = LvSidePanelOverlayWidth.toPx(),
                )
            }
        }
        val sidePanelWidth: Dp = with(density) { sidePanelMetrics.panelPx.toDp() }

        // 1. Dynamic frame, safe area and focus box.
        //    (spec §6.1: lambda read inside draw scope avoids screen-level recomposition)
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        // Drawing, touch and TalkBack share a single rectangle. The upper-right
        // option clears the diagnostic/lock controls; lower ones clear the measured
        // shutter panel (including a large font scale or an active sheet).
        var bottomControls by remember(isLandscape) { mutableStateOf(0) }
        var topRow by remember(isLandscape) { mutableStateOf(IntSize.Zero) }
        var diagnostic by remember(isLandscape) { mutableStateOf(IntSize.Zero) }
        val bounds = with(density) {
            val gap = NLinkSpacing.rowGap.roundToPx()
            val inset = if (!isLandscape) 0 else if (sidePanelOpen) sidePanelWidth.roundToPx()
                else NLinkSpacing.space24.roundToPx()
            val row = if (state.activeSheet == null) topRow else IntSize.Zero
            ChartBounds(
                left = gap + inset,
                top = if (isLandscape) gap else HistogramTop.roundToPx(),
                right = constraints.maxWidth - HistogramWidth.roundToPx() - gap,
                bottom = constraints.maxHeight - bottomControls - HistogramHeight.roundToPx() - gap,
                cutX = constraints.maxWidth - maxOf(row.width, diagnostic.width) - HistogramWidth.roundToPx() - gap,
                cutY = maxOf(row.height, diagnostic.height) + 8.dp.roundToPx(),
            )
        }
        val chartVisible = state.showHistogram && bounds.fits
        val position = if (isLandscape) state.chartLandscape else state.chartPortrait
        var dragging by remember(bounds, isLandscape, chartVisible) { mutableStateOf<IntOffset?>(null) }
        val chartOffset = dragging ?: bounds.restore(position, state.histogramCorner)
        val chartOrigin by rememberUpdatedState(chartOffset)
        val onDrop by rememberUpdatedState(onMoveHistogram)
        val onHold by rememberUpdatedState(onCycleHistogram)
        var center by remember(state.previewTurns) { mutableStateOf(LvPoint(.5f,.5f)) }
        val movingState by rememberUpdatedState(state)
        val movingZoom by rememberUpdatedState(onViewportZoom)
        fun map(w:Float,h:Float,frame:IntSize,s:LiveViewUiState)=
            LvViewport(w,h,frame.width.toFloat(),frame.height.toFloat(),s.previewTurns,s.fillPreview,s.zoom,
                if(s.zoom<=1f)LvPoint(.5f,.5f) else center)
        val imageTransforms=Modifier.pointerInput(frameSize) {
            detectTransformGestures { _,pan,change,_ ->
                val current=movingState
                val im=frameSize
                if(im==IntSize.Zero)return@detectTransformGestures
                if(size.width<=0||size.height<=0||!current.lvRunning)return@detectTransformGestures
                val next=(current.zoom*change).coerceIn(1f,5f)
                center=if(next==1f)LvPoint(.5f,.5f) else LvViewport(size.width.toFloat(),size.height.toFloat(),
                    im.width.toFloat(),im.height.toFloat(),current.previewTurns,current.fillPreview,next,center).pan(pan.x,pan.y)
                if(next!=current.zoom)movingZoom(next)
            }
        }
        val focusInput = Modifier
                .fillMaxSize()
                .then(imageTransforms)
                .pointerInput(state.lvRunning, state.zoom, state.previewTurns, state.fillPreview, chartVisible, layoutDirection, bounds, isLandscape) {
                    val timeout = viewConfiguration.longPressTimeoutMillis
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val origin = chartOrigin
                        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                        val x = if (rtl) size.width - down.position.x else down.position.x
                        val chart = chartVisible && x in origin.x.toFloat()..(origin.x + HistogramWidth.toPx()) &&
                            down.position.y in origin.y.toFloat()..(origin.y + HistogramHeight.toPx())
                        var offset = down.position
                        if (chart) {
                            // Decide stationary hold only on release. Even a slow hold-then-drag
                            // must not change histogram mode, focus, or commit a cancelled move.
                            var moved = false
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.singleOrNull()
                                        ?: return@awaitEachGesture
                                    if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                                    val delta = change.position - down.position
                                    if (delta.getDistance() >= slop) moved = true
                                    change.consume()
                                    if (moved) dragging = bounds.project(IntOffset(
                                        origin.x + (if (rtl) -delta.x else delta.x).roundToInt(),
                                        origin.y + delta.y.roundToInt(),
                                    ))
                                    if (!change.pressed) {
                                        if (moved) {
                                            onDrop(isLandscape, bounds.normalize(requireNotNull(dragging)))
                                            return@awaitEachGesture
                                        }
                                        if (change.uptimeMillis - down.uptimeMillis >= timeout) {
                                            onHold()
                                            return@awaitEachGesture
                                        }
                                        offset = change.position
                                        break
                                    }
                                }
                            } finally { dragging = null }
                        } else {
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            up.consume()
                            offset = up.position
                        }
                        if (!state.lvRunning) return@awaitEachGesture
                        if(frameSize==IntSize.Zero)return@awaitEachGesture
                        if(size.width>0&&size.height>0)map(size.width.toFloat(),size.height.toFloat(),frameSize,state)
                            .fromScreen(LvPoint(offset.x,offset.y))?.let{onTapFocus(it.x,it.y)}
                    }
                }
        if(videoLayer!=null)videoLayer(com.nikonlink.app.camera.liveview.video.MonitorPlacement(
            state.previewTurns,state.fillPreview,state.zoom,center.x,center.y))
        Canvas(modifier=Modifier.fillMaxSize()) {
            val bmp=frameProvider()
            if(frameSize==IntSize.Zero||size.width<=0||size.height<=0)return@Canvas
            val layout=map(size.width,size.height,frameSize,state)
            if(bmp!=null)drawMonitorRaster(bmp,layout)
            if(state.appOsd&&state.zebraIre!=null)zebraProvider()?.let { drawMonitorRaster(it,layout) }
            if(bmp!=null)onFrameDrawn()
            val bounds=layout.visible
            clipRect(bounds.l,bounds.t,bounds.r,bounds.b) {
                if(state.appOsd&&state.safeAreaVisible) {
                    val c=layout.content
                    drawRect(Color(0x88FFFFFF), Offset(c.l+c.w*.05f,c.t+c.h*.05f),
                        Size(c.w*.90f,c.h*.90f),style=Stroke(1.dp.toPx()))
                }
                val f=state.focusNormalized
                if(state.appOsd&&f!=null) {
                    val p=layout.toScreen(LvPoint(f.first,f.second))
                    if(bounds.contains(p)) {
                        val side=56.dp.toPx()
                        drawRect(if(state.focusReadback) Color(0xFF60D5EA) else LvAccent,
                            Offset(p.x-side/2,p.y-side/2),Size(side,side),style=Stroke(2.dp.toPx()))
                    }
                }
            }
        }
        if(state.cameraOsd&&state.lvRunning&&frameSize!=IntSize.Zero) Canvas(Modifier.fillMaxSize()) {
            val frame=frameProviderRef.value()?:return@Canvas
            val layer=osdProvider()?:return@Canvas
            if(size.width>0&&size.height>0)drawMonitorRaster(layer,map(size.width,size.height,IntSize(frame.width,frame.height),state))
        }
        if(state.appOsd&&state.grid!=GuideGrid.OFF&&frameSize!=IntSize.Zero) {
            if(state.previewTurns==0&&!state.fillPreview) AndroidView(factory=::GuideGridView,Modifier.fillMaxSize(),
                update={it.update(frameSize,state.grid,state.gridOpacity,state.gridWidth)})
            else Canvas(Modifier.fillMaxSize()) {
                if(size.width<=0||size.height<=0)return@Canvas
                val layout=LvViewport(size.width,size.height,frameSize.width.toFloat(),frameSize.height.toFloat(),
                    state.previewTurns,state.fillPreview)
                val c=layout.content;val v=layout.visible
                val lines=GridGeometry.fit(c.w.roundToInt(),c.h.roundToInt(),c.w.roundToInt(),c.h.roundToInt(),state.grid)
                    ?:return@Canvas
                val ink=Color.White.copy(alpha=state.gridOpacity.alpha/255f)
                clipRect(v.l,v.t,v.r,v.b) {
                    lines.vertical.forEach{drawLine(ink,Offset(c.l+it,c.t),Offset(c.l+it,c.b),state.gridWidth.toFloat())}
                    lines.horizontal.forEach{drawLine(ink,Offset(c.l,c.t+it),Offset(c.r,c.t+it),state.gridWidth.toFloat())}
                }
            }
        }

        if(sourceWaveform!=null&&state.controlsVisible) Canvas(
            Modifier.align(Alignment.BottomStart).padding(start=12.dp,bottom=112.dp).size(128.dp,60.dp)
        ){
            drawRect(Color.Black.copy(alpha=.72f))
            drawImage(sourceWaveform,dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()),
                filterQuality=FilterQuality.Low)
        }

        // Keep tap-to-focus above the native grid view, below all shooting controls.
        Box(modifier = focusInput)

        // Shutter flash overlay
        if (flashAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = flashAlpha)),
            )
        }

        if (!isLandscape && state.controlsVisible) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(LvPanelBg)
                    .height(56.dp)
                    .padding(horizontal = NLinkSpacing.space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                ) {
                    IconButton(
                            onClick = state.closeTarget(onDismissSheet) { onNavigate(MainActivity.TAB_SETTINGS) },
                        modifier = Modifier.size(NLinkSpacing.space40),
                    ) {
                        Icon(
                            painter = painterResource(if (state.activeSheet == null) R.drawable.ic_nav_settings else R.drawable.ic_close),
                            contentDescription = if (state.activeSheet != null) "关闭参数面板" else "设置",
                            tint = Color.White,
                            modifier = Modifier.size(NLinkSpacing.space20),
                        )
                    }
                    LvChip(
                        text = state.modeLabel,
                        enabled = state.modeEnabled,
                        onClick = onClickMode,
                    )
                }

                // 右组固定贴右：perfText 是诊断信息，宽度不够时让它省略号让位，
                // 「监看徽标」必须完整可见，右边缘因此始终留得下 8dp 页边距。
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap, Alignment.End),
                ) {
                    LvChip(text = state.afModeLabel, onClick = onClickAfMode,onLongClick=onFocusActions)
                    if (showRate) {
                        Text(
                            text = state.perfText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).clickable(onClick = onFps).padding(vertical = NLinkSpacing.rowGap),
                        )
                    }
                    Box(modifier = Modifier.clickable(enabled = allowMonitor, onClick = activation)) {
                        NLinkBadge(
                            text = badgeLabel,
                            variant = badgeTone,
                        )
                    }
                }
            }
        } else if (!isLandscape) {
            // Minimal DISP restore button in clean viewfinder mode
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(NLinkSpacing.rowGap),
            ) {
                LvChip(text = "DISP", onClick = onToggleControls)
            }
        }

        // 3. Floating histogram, positioned independently of its mode and visibility.
        if (chartVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { chartOffset }
                    .size(width = HistogramWidth, height = HistogramHeight)
                    .semantics {
                        contentDescription = state.histogramLabel + "，拖动可移动，长按切换显示"
                        onLongClick("切换亮度 / RGB") { onCycleHistogram(); true }
                    },
            ) {
                NLinkHistogramCanvas(binsProvider = histogramProvider)
            }
        }

        // 4. Center State Card when not running
        //    （横屏同样保留：横屏没开监看时画面是黑的，这张卡是唯一的「开始监看」入口，不是常驻控件。）
            if (state.usbRecovery != null ||
                (!state.lvRunning && (monitorError || (state.activeSheet == null && (isLandscape || state.controlsVisible))))) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(MaterialTheme.shapes.medium)
                    .background(LvCardBg)
                    .border(1.dp, LvOutline, MaterialTheme.shapes.medium)
                    .padding(NLinkSpacing.space24),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = when {
                        state.usbRecovery == "重试取景会话" || state.usbRecovery == "正在重建取景会话" -> "相机已连接，取景中断"
                        state.usbRecovery != null -> "等待 USB 相机"
                        state.lvStarting -> "启动中…"
                        monitorError -> "监看异常"
                        badge == MonitorBadge60.CHECKING -> "正在确认连接"
                        needsCamera -> "等待相机"
                        else -> "未开始监看"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                Text(
                    text = when {
                            state.usbRecovery == "授权并恢复监看" -> "系统尚未授权本次 USB 连接"
                            state.usbRecovery == "等待系统授权" -> "请按系统提示操作"
                            state.usbRecovery == "重试取景会话" || state.usbRecovery == "正在重建取景会话" ->
                                "USB 已授权，正在尝试恢复相机会话"
                            state.usbRecovery != null -> "保持数据线连接，开机后将自动恢复"
                        state.lvStarting -> "正在与相机建立监看会话"
                        monitorError -> "会话中断，可重试"
                        needsCamera -> "连接后可实时取景和遥控拍摄"
                        else -> "开始后可用触摸对焦、缩放与参数回读"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.7f),
                )
                Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))
                    if (monitorError) {
                    NLinkActionButton(onClick = onReport) {
                        Text("上报异常 · 含取景截图", color = LvAccent)
                    }
                }
                NLinkPrimaryButton(
                    onClick = activation,
                        enabled = !state.usbPending && !state.lvStarting,
                ) {
                    Text(
                        text = when {
                                state.usbRecovery != null -> state.usbRecovery
                            state.lvStarting -> "启动中"
                            monitorError -> "重试监看"
                            needsCamera -> "连接相机"
                            else -> "开始监看"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // 5. Bottom Cluster: Active Param Sheet OR (Param Strip + Tool Row) + Shutter Row
        //    横屏一律不画底簇（参数条 5 / 工具行 5 / 快门行 3 全部搬进侧边栏，规格 §9.3）。
        if (state.controlsVisible && !isLandscape) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { bottomControls = it.height }
                    .background(LvPanelBg)
                    .padding(horizontal = NLinkSpacing.rowGap, vertical = NLinkSpacing.inlineGap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val sheet = state.activeSheet
                if (sheet != null) {
                    // Inline Parameter Picker Sheet
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${sheet.title} · 当前 ${sheet.currentValue}",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                            if (sheet.supportsManualInput) LvChip(text = "输入", onClick = onManualParamInput)
                            LvChip(text = "完成", onClick = onDismissSheet)
                        }
                    }
                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                    ) {
                        sheet.options.forEachIndexed { idx, opt ->
                            val sel = idx == sheet.selectedIndex
                            Box(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .background(if (sel) LvAccent else LvChipBg)
                                    .border(1.dp, if (sel) LvAccent else LvOutline, MaterialTheme.shapes.small)
                                    .clickable { onSelectSheetOption(idx) }
                                    .padding(horizontal = NLinkSpacing.space12, vertical = NLinkSpacing.space8),
                            ) {
                                Text(
                                    text = opt,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (sel) Color(0xFF17181A) else Color.White,
                                )
                            }
                        }
                    }
                } else {
                    // Quick Exposure Param Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                    ) {
                        LvParamCell("快门", state.shutterValue, Modifier.weight(1f), state.shutterEnabled) { onClickParam("快门") }
                        LvParamCell("光圈", state.apertureValue, Modifier.weight(1f), state.apertureEnabled) { onClickParam("光圈") }
                        LvParamCell("ISO", state.isoValue, Modifier.weight(1f)) { onClickParam("ISO") }
                        LvParamCell("EV", state.evValue, Modifier.weight(1f)) { onClickParam("EV") }
                        LvParamCell("WB", state.wbValue, Modifier.weight(1f)) { onClickParam("WB") }
                    }

                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))

                    // Tool Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                    ) {
                        LvToolChip(R.drawable.ic_lv_zoom_in, state.zoomLabel, state.zoomLabel != "1×", onCycleZoom)
                        if(state.monitorLook96)LvToolChip(R.drawable.ic_studio_filter, state.lookName ?: "滤镜", state.lookName != null, onLook)
                        LvToolChip(R.drawable.ic_grid_toggle, "网格", state.appOsd && state.grid != GuideGrid.OFF, onToggleGrid, onGridOptions)
                        LvToolChip(R.drawable.ic_lv_disp, "App OSD", state.appOsd, onToggleAppOsd)
                        if(state.monitorHistogram96)LvToolChip(R.drawable.ic_histogram, state.histogramLabel, state.histogramVisible,
                            onToggleHistogram, onCycleHistogram)
                        LvToolChip(R.drawable.ic_safe_area, "安全框", state.safeAreaVisible, onToggleSafeArea)
                        LvToolChip(R.drawable.ic_lv_disp, "纯净", false, onToggleControls)
                    }
                }

                Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                state.shootingStatus?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = Color.White)
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(Modifier.align(Alignment.CenterStart)) {
                        if(state.monitorOptions96)ShootingOptionsButton(onClickShootingOptions)
                        IconButton(onClick = onClickRotate, modifier = Modifier.size(NLinkSpacing.space40)) {
                            Icon(painterResource(R.drawable.ic_rotate_lv), "旋转屏幕", tint = Color.White)
                        }
                    }
                    LvShutterButton(state, NLinkSpacing.space64, NLinkSpacing.space48, allowShutter, onClickShutter)
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        LvChip(text = connectionLabel, onClick = { onNavigate(MainActivity.TAB_HOME) })
                    }
                }
            }
        }

        if (state.controlsVisible && state.activeSheet == null) {
            Row(
                Modifier.align(Alignment.TopEnd).onSizeChanged { topRow = it }.padding(top = if (isLandscape) 6.dp else 60.dp, end = 8.dp)
                    .background(Color.Black.copy(alpha = 0.58f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onLink60 != null) {
                    Text("联机方式", color = Color.White, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable(onClick = onLink60).padding(10.dp))
                }
                Text(state.focalLabel, color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp))
                Text(if (state.videoMode) "视频" else "照片",
                    color = if (state.recording || state.videoMode) Color(0xFFFF8A80) else Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = onVideo).padding(10.dp))
                Text(if (locked) "已锁定" else "锁方向", color = if (locked) Color(0xFFFFD54F) else Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable(onClick = onLock).padding(10.dp))
            }
        }

        // 6. 横屏：纯画面 + 左侧可开合侧边栏（规格 §3 / §9.3）
        //    画面层（取景帧 / 相机推来的原厂 OSD / 网格 / 安全框 / 对焦框）在上面已经照常画完，
        //    这一段只管控件层，不给画面层加任何动画、也不参与取景绘制。
        if (isLandscape) {
            if (sidePanelMetrics.overlay && sidePanelOpen) {
                // 黑边窄于下限 → 覆盖式：压暗遮罩，点遮罩收起
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(LvScrim)
                        .clickable { sidePanelOpen = false },
                )
            }

            if (state.controlsVisible) {
                if (!sidePanelOpen) {
                    IconButton(onClick = { onNavigate(MainActivity.TAB_SETTINGS) },
                        modifier = Modifier.align(Alignment.TopStart)) {
                        Icon(painterResource(R.drawable.ic_nav_settings), "设置", tint = Color.White)
                    }
                }
                Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp, top = 76.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
                    LvChip(text = deliveryLabel60(autoEnabled60), onClick = { onNavigate(MainActivity.TAB_PROCESSING) })
                    if (!sidePanelOpen) {
                        LvChip(text = connectionLabel, onClick = { onNavigate(MainActivity.TAB_HOME) })
                        LvChip(text = "图库", onClick = { onNavigate(MainActivity.TAB_ALBUM) })
                    }
                }
            }
            if (!sidePanelOpen) {
                // 收起状态只留把手，落在黑边上
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    LvSidePanelHandle(onClick = { sidePanelOpen = true })
                }
            }

            AnimatedVisibility(
                visible = sidePanelOpen,
                modifier = Modifier.align(Alignment.CenterStart),
                enter = slideInHorizontally(
                    animationSpec = tween(NLinkMotion.DURATION_FAST, easing = FastOutSlowInEasing),
                    initialOffsetX = { -it },
                ) + fadeIn(tween(NLinkMotion.DURATION_FAST, easing = FastOutSlowInEasing)),
                exit = slideOutHorizontally(
                    animationSpec = tween(NLinkMotion.DURATION_INSTANT, easing = FastOutSlowInEasing),
                    targetOffsetX = { -it },
                ) + fadeOut(tween(NLinkMotion.DURATION_INSTANT, easing = FastOutSlowInEasing)),
            ) {
                LvSidePanel(
                    width = sidePanelWidth,
                    state = state,
                    onCollapse = { onDismissSheet(); sidePanelOpen = false },
                    onClose = { onNavigate(MainActivity.TAB_SETTINGS) },
                    onClickMode = onClickMode,
                    onClickAfMode = onClickAfMode, onFocusActions=onFocusActions,
                    onToggleLiveView = activation,
                    badgeLabel = badgeLabel, badgeTone = badgeTone,
                    allowMonitor = allowMonitor, showRate = showRate, allowShutter = allowShutter,
                    onClickRotate = onClickRotate,
                    onClickParam = onClickParam,
                    onSelectSheetOption = onSelectSheetOption,
                    onManualParamInput = onManualParamInput,
                    onDismissSheet = onDismissSheet,
                    onToggleGrid = onToggleGrid,
                    onGridOptions = onGridOptions,
                    onFps = onFps,
                    onLook = onLook,
                    onToggleCameraOsd = onToggleCameraOsd,
                    onToggleAppOsd = onToggleAppOsd,
                    onToggleHistogram = onToggleHistogram,
                    onCycleHistogram = onCycleHistogram,
                    onToggleSafeArea = onToggleSafeArea,
                    onCycleZoom = onCycleZoom,
                    onClickShootingOptions = onClickShootingOptions,
                    onClickShutter = onClickShutter,
                )
            }
        }

        // Last layer: a frozen preview, pending permission or an open panel must not
        // intercept the click. The separate black standby Activity has the same action.
        // No dependency on a live frame or on the old screenshot-sharing workflow.
        Box(
            modifier = Modifier.align(Alignment.TopEnd).onSizeChanged { diagnostic = it }
                .padding(top = if (isLandscape) 56.dp else 110.dp, end = 8.dp)
                .clip(MaterialTheme.shapes.small)
                .background(LvPanelBg)
                .border(1.dp, LvOutline, MaterialTheme.shapes.small)
                .clickable(onClick = onSaveUsbDiagnostics)
                .height(48.dp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("保存最近30秒诊断", color = LvAccent,
                style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/**
 * 横屏侧边栏内容：底簇 13 个 + 顶栏 5 个的入口都在这里，并含「关闭 / 退出」。
 *
 * 宽度由调用方按黑边算好传进来（[lvLandscapePanelMetrics]），这里不写死。
 * 窄（≈120dp）时用「标签 + 当前值」的竖排行，比横排 5 格塞得下。
 */
@Composable
private fun LvSidePanel(
    badgeLabel: String, badgeTone: NLinkBadgeVariant,
    allowMonitor: Boolean, showRate: Boolean, allowShutter: Boolean,
    width: Dp,
    state: LiveViewUiState,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
    onClickMode: () -> Unit,
    onClickAfMode: () -> Unit,
    onFocusActions: () -> Unit,
    onToggleLiveView: () -> Unit,
    onClickRotate: () -> Unit,
    onClickParam: (String) -> Unit,
    onSelectSheetOption: (Int) -> Unit,
    onManualParamInput: () -> Unit,
    onDismissSheet: () -> Unit,
    onToggleGrid: () -> Unit,
    onGridOptions: () -> Unit,
    onFps: () -> Unit,
    onLook: () -> Unit,
    onToggleCameraOsd: () -> Unit,
    onToggleAppOsd: () -> Unit,
    onToggleHistogram: () -> Unit,
    onCycleHistogram: () -> Unit,
    onToggleSafeArea: () -> Unit,
    onCycleZoom: () -> Unit,
    onClickShootingOptions: () -> Unit,
    onClickShutter: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(LvPanelBg)
            .border(1.dp, LvOutline)
            .padding(horizontal = NLinkSpacing.space8, vertical = NLinkSpacing.inlineGap),
        verticalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.size(NLinkSpacing.space40),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = "收起侧边栏",
                    tint = Color.White,
                    modifier = Modifier.size(NLinkSpacing.space20),
                )
            }
            IconButton(
                        onClick = state.closeTarget(onDismissSheet, onClose),
                modifier = Modifier.size(NLinkSpacing.space40),
            ) {
                Icon(
                    painter = painterResource(if (state.activeSheet == null) R.drawable.ic_nav_settings else R.drawable.ic_close),
                    contentDescription = if (state.activeSheet != null) "关闭参数面板" else "设置",
                    tint = Color.White,
                    modifier = Modifier.size(NLinkSpacing.space20),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = allowMonitor, onClick = onToggleLiveView),
            contentAlignment = Alignment.CenterStart,
        ) {
            NLinkBadge(
                text = badgeLabel,
                variant = badgeTone,
            )
        }
        if (showRate) {
            Text(
                text = state.perfText,
                modifier = Modifier.clickable(onClick = onFps).padding(vertical = NLinkSpacing.inlineGap),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap),
        ) {
            val sheet = state.activeSheet
            if (sheet != null) {
                Text(
                    text = "${sheet.title} · ${sheet.currentValue}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                    maxLines = 2,
                )
                sheet.options.forEachIndexed { idx, option ->
                    LvPanelRow(
                        text = option,
                        active = idx == sheet.selectedIndex,
                        onClick = { onSelectSheetOption(idx) },
                    )
                }
                if (sheet.supportsManualInput) LvPanelRow(text = "手动输入", onClick = onManualParamInput)
                LvPanelRow(text = "完成", onClick = onDismissSheet)
            } else {
                LvPanelRow(
                    text = "模式",
                    value = state.modeLabel,
                    enabled = state.modeEnabled,
                    onClick = onClickMode,
                )
                LvPanelRow(text = "AF", value = state.afModeLabel, onClick = onClickAfMode,onLongClick=onFocusActions)
                LvParamCellInPanel("快门", state.shutterValue, state.shutterEnabled) { onClickParam("快门") }
                LvParamCellInPanel("光圈", state.apertureValue, state.apertureEnabled) { onClickParam("光圈") }
                LvParamCellInPanel("ISO", state.isoValue) { onClickParam("ISO") }
                LvParamCellInPanel("EV", state.evValue) { onClickParam("EV") }
                LvParamCellInPanel("WB", state.wbValue) { onClickParam("WB") }
                if(state.monitorLook96)LvPanelRow(text = "滤镜", value = state.lookName ?: "未套滤镜", active = state.lookName != null, onClick = onLook)
                LvPanelRow(text = "App OSD", active = state.appOsd,
                    iconRes = R.drawable.ic_lv_disp, onClick = onToggleAppOsd)
                LvPanelRow(
                    text = "网格",
                    iconRes = R.drawable.ic_grid_toggle,
                    active = state.appOsd && state.grid != GuideGrid.OFF,
                    onClick = onToggleGrid, onLongClick = onGridOptions,
                )
                if(state.monitorHistogram96)LvPanelRow(
                    text = state.histogramLabel,
                    iconRes = R.drawable.ic_histogram,
                    active = state.histogramVisible,
                    onClick = onToggleHistogram,
                    onLongClick = onCycleHistogram,
                )
                LvPanelRow(
                    text = "安全框",
                    iconRes = R.drawable.ic_safe_area,
                    active = state.safeAreaVisible,
                    onClick = onToggleSafeArea,
                )
                LvPanelRow(
                    text = "缩放",
                    value = state.zoomLabel,
                    iconRes = R.drawable.ic_lv_zoom_in,
                    active = state.zoomLabel != "1×",
                    onClick = onCycleZoom,
                )
                if(state.monitorOptions96)LvPanelRow(text = "拍摄选项", iconRes = R.drawable.ic_lv_more, onClick = onClickShootingOptions)
            }
        }

        state.shootingStatus?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = Color.White)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LvShutterButton(state, NLinkSpacing.space48, NLinkSpacing.space32, allowShutter, onClickShutter)
            IconButton(
                onClick = onClickRotate,
                modifier = Modifier.size(NLinkSpacing.space40),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_rotate_lv),
                    contentDescription = "旋转屏幕",
                    tint = Color.White,
                    modifier = Modifier.size(NLinkSpacing.space20),
                )
            }
        }
    }
}

@Composable
private fun ShootingOptionsButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(NLinkSpacing.space40)) {
        Icon(
            painter = painterResource(R.drawable.ic_lv_more),
            contentDescription = "拍摄选项",
            tint = Color.White,
            modifier = Modifier.size(NLinkSpacing.space20),
        )
    }
}

@Composable
private fun LvShutterButton(state: LiveViewUiState, size: Dp, ringSize: Dp, allowShutter: Boolean, onClick: () -> Unit) {
    val label = when {
        state.bulbExposing -> "结束曝光"
        state.movieCommandLabel != null -> state.movieCommandLabel
        state.recording -> "向机身请求停止录像"
        state.videoMode -> "向机身请求开始录像"
        else -> "快门"
    }
    val fill = if (!allowShutter) Color.Gray else if (state.videoMode || state.recording) MaterialTheme.colorScheme.error else Color.White
    Surface(
        onClick = onClick,
        enabled = allowShutter && !state.movieCommandBusy,
        shape = CircleShape,
        color = fill,
        modifier = Modifier
            .size(size)
            .border(NLinkSpacing.space4, Color.White.copy(alpha = 0.4f), CircleShape)
            .semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(ringSize).border(NLinkSpacing.space2, Color.Black, CircleShape))
        }
    }
}

/** 侧边栏收起时的把手：24dp 宽，落在黑边上，点开侧边栏。 */
@Composable
private fun LvSidePanelHandle(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .width(NLinkSpacing.space24)
            .height(NLinkSpacing.space64)
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = "展开控制侧边栏",
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(NLinkSpacing.space20),
        )
    }
}

/** 侧边栏里的一行：可选图标 + 标签 + 当前值。窄面板下比横排芯片好塞。 */
@Composable
private fun LvPanelRow(
    text: String,
    onClick: () -> Unit,
    value: String? = null,
    iconRes: Int? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (active) LvAccent.copy(alpha = 0.2f) else LvChipBg)
            .border(1.dp, if (active) LvAccent else LvOutline, MaterialTheme.shapes.small)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = NLinkSpacing.space8, vertical = NLinkSpacing.space4),
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = text,
                tint = if (active) LvAccent else Color.White,
                modifier = Modifier.size(NLinkSpacing.space16),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) LvAccent else Color.White.copy(alpha = 0.7f),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) LvAccent else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun parameterLines(label: String, value: String, enabled: Boolean): Pair<String, String> {
    if (label != "ISO") return (if (enabled) label else "$label · 锁") to value
    if (value.startsWith("AUTO")) return "ISO AUTO" to "实值未读"
    val auto = value.endsWith(" AUTO")
    return (if (auto) "ISO AUTO" else "ISO") to value.removePrefix("ISO ").removeSuffix(" AUTO")
}

/** 侧边栏里的曝光格：上行标签、下行数值，点击打开参数选择。 */
@Composable
private fun LvParamCellInPanel(
    label: String,
    value: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val lines = parameterLines(label, value, enabled)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .alpha(if (enabled) 1f else 0.52f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = NLinkSpacing.space8, vertical = NLinkSpacing.space2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = lines.first,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.65f),
            maxLines = 1,
        )
        Text(
            text = lines.second,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LvChip(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    onLongClick:(()->Unit)?=null,
) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .combinedClickable(enabled = enabled, onClick = onClick,onLongClick=onLongClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = NLinkSpacing.space12, vertical = NLinkSpacing.space8),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun LvParamCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val lines = parameterLines(label, value, enabled)
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .alpha(if (enabled) 1f else 0.52f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = NLinkSpacing.space8, horizontal = NLinkSpacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = lines.first,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.65f),
            maxLines = 1,
        )
        Text(
            text = lines.second,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LvToolChip(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) LvAccent.copy(alpha = 0.2f) else LvChipBg)
            .border(1.dp, if (active) LvAccent else LvOutline, CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = NLinkSpacing.space12, vertical = NLinkSpacing.space8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = if (active) LvAccent else Color.White,
            modifier = Modifier.size(NLinkSpacing.space16),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) LvAccent else Color.White,
        )
    }
}


private fun DrawScope.drawMonitorRaster(image:ImageBitmap,v:LvViewport) {
    val x=(v.crop.l*image.width).roundToInt().coerceIn(0,image.width-1)
    val y=(v.crop.t*image.height).roundToInt().coerceIn(0,image.height-1)
    val w=(image.width*v.crop.w).roundToInt().coerceIn(1,image.width-x)
    val h=(image.height*v.crop.h).roundToInt().coerceIn(1,image.height-y)
    val c=v.content
    val dw=if(v.turns%2==0)c.w else c.h
    val dh=if(v.turns%2==0)c.h else c.w
    val cx=(c.l+c.r)*.5f;val cy=(c.t+c.b)*.5f
    clipRect(v.visible.l,v.visible.t,v.visible.r,v.visible.b) {
        rotate(v.turns*90f,Offset(cx,cy)) {
            drawImage(image,srcOffset=IntOffset(x,y),srcSize=IntSize(w,h),
                dstOffset=IntOffset((cx-dw/2).roundToInt(),(cy-dh/2).roundToInt()),
                dstSize=IntSize(dw.roundToInt().coerceAtLeast(1),dh.roundToInt().coerceAtLeast(1)),filterQuality=FilterQuality.Low)
        }
    }
}

internal fun zoomToSource(value: Float, factor: Float) = .5f + (value - .5f) / factor
internal fun sourceToZoom(value: Float, factor: Float) = .5f + (value - .5f) * factor
