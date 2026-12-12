package com.nikonlink.app.ui.liveview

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
import androidx.compose.foundation.gestures.detectTapGestures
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
    val perfText: String = "",
    val modeLabel: String = "模式 -- ▾",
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
    val lookName: String? = null,
    val gridWidth: Int = 2,
    val zoom: Float = 1f,
    val zoomLabel: String = "1×",
    val flashActive: Boolean = false,
    val videoMode: Boolean = false,
    val recording: Boolean = false,
    val bulbExposing: Boolean = false,
    val shootingStatus: String? = null,
    val focusNormalized: Pair<Float, Float>? = null,
    val activeSheet: LiveViewParamSheetUi? = null,
)

@Composable
fun LiveViewScreen(
    state: LiveViewUiState,
    isLandscape: Boolean,
    frameProvider: () -> ImageBitmap?,
    osdProvider: () -> ImageBitmap?,
    onToggleCameraOsd: () -> Unit,
    onToggleAppOsd: () -> Unit,
    histogramProvider: () -> FloatArray,
    onViewportSizeChanged: (Int, Int) -> Unit,
    onTapFocus: (Float, Float) -> Unit,
    onClose: () -> Unit,
    onClickMode: () -> Unit,
    onClickAfMode: () -> Unit,
    onToggleLiveView: () -> Unit,
    onReport: () -> Unit,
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
    onCycleZoom: () -> Unit,
    onToggleControls: () -> Unit,
    onClickShootingOptions: () -> Unit,
    onClickShutter: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
        val frameSize by remember {
            derivedStateOf {
                val bmp = frameProviderRef.value()
                if (bmp == null) IntSize.Zero else IntSize(bmp.width, bmp.height)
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
        val focusInput = Modifier
                .fillMaxSize()
                .pointerInput(state.lvRunning, state.zoom) {
                    detectTapGestures { offset ->
                        if (!state.lvRunning) return@detectTapGestures
                        val bmp = frameProvider() ?: return@detectTapGestures
                        val scale = min(size.width.toFloat() / bmp.width, size.height.toFloat() / bmp.height)
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        val left = (size.width - drawW) / 2f
                        val top = (size.height - drawH) / 2f
                        if (offset.x in left..(left + drawW) && offset.y in top..(top + drawH)) {
                            val nx = ((offset.x - left) / drawW).coerceIn(0f, 1f)
                            val ny = ((offset.y - top) / drawH).coerceIn(0f, 1f)
                            onTapFocus(zoomToSource(nx, state.zoom), zoomToSource(ny, state.zoom))
                        }
                    }
                }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val bmp = frameProvider()
            var drawLeft = 0f
            var drawTop = 0f
            var drawW = size.width
            var drawH = size.height
            if (bmp != null) {
                val scale = min(size.width / bmp.width, size.height / bmp.height)
                drawW = bmp.width * scale
                drawH = bmp.height * scale
                drawLeft = (size.width - drawW) / 2f
                drawTop = (size.height - drawH) / 2f
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset((bmp.width - (bmp.width / state.zoom).toInt()) / 2,
                        (bmp.height - (bmp.height / state.zoom).toInt()) / 2),
                    srcSize = IntSize((bmp.width / state.zoom).toInt().coerceAtLeast(1),
                        (bmp.height / state.zoom).toInt().coerceAtLeast(1)),
                    dstOffset = IntOffset(drawLeft.toInt(), drawTop.toInt()),
                    dstSize = IntSize(drawW.toInt(), drawH.toInt()),
                    filterQuality = FilterQuality.Low,
                )
            }

            if (state.appOsd && state.safeAreaVisible) {
                val insetX = drawW * 0.05f
                val insetY = drawH * 0.05f
                drawRect(
                    color = Color(0x88FFFFFF),
                    topLeft = Offset(drawLeft + insetX, drawTop + insetY),
                    size = Size(drawW - insetX * 2f, drawH - insetY * 2f),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            val focus = state.focusNormalized
            if (state.appOsd && focus != null) {
                val boxSize = 56.dp.toPx()
                val cx = drawLeft + sourceToZoom(focus.first, state.zoom) * drawW
                val cy = drawTop + sourceToZoom(focus.second, state.zoom) * drawH
                if (cx !in drawLeft..(drawLeft + drawW) || cy !in drawTop..(drawTop + drawH)) return@Canvas
                drawRect(
                    color = LvAccent,
                    topLeft = Offset(cx - boxSize / 2f, cy - boxSize / 2f),
                    size = Size(boxSize, boxSize),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        if (state.cameraOsd && state.lvRunning && frameSize != IntSize.Zero) {
            Canvas(Modifier.fillMaxSize()) {
                val layer = osdProvider() ?: return@Canvas
                val scale = min(size.width / frameSize.width, size.height / frameSize.height)
                val w = frameSize.width * scale
                val h = frameSize.height * scale
                drawImage(layer,
                    dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                    dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
            }
        }

        if (state.appOsd && state.grid != GuideGrid.OFF && frameSize != IntSize.Zero) {
            AndroidView(
                factory = ::GuideGridView,
                modifier = Modifier.fillMaxSize(),
                update = { it.update(frameSize, state.grid, state.gridOpacity, state.gridWidth) },
            )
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

        // 2. Top Status Bar
        //    横屏一律不画顶栏：入口全部搬进侧边栏（规格 §9.3）。
        //    竖屏顶栏只保留 4 项（关闭 / 模式 / AF / 监看徽标）：左组已占到约 251dp，
        //    右组再加 40dp 的旋屏按钮会超出行宽 —— 竖屏实测旋屏按钮被右侧屏宽裁掉、
        //    只剩 89px 落在屏内，无障碍树里也因此被剪枝，点了没反应。
        //    旋屏入口搬到下方快门行（见「Shutter Row」），回到拇指位置，也不跟顶栏抢宽度。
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
                        onClick = onClose,
                        modifier = Modifier.size(NLinkSpacing.space40),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = "退出拍摄",
                            tint = Color.White,
                            modifier = Modifier.size(NLinkSpacing.space20),
                        )
                    }
                    LvChip(
                        text = state.modeLabel,
                        enabled = state.modeEnabled,
                        onClick = onClickMode,
                    )
                    LvChip(
                        text = state.afModeLabel,
                        onClick = onClickAfMode,
                    )
                }

                // 右组固定贴右：perfText 是诊断信息，宽度不够时让它省略号让位，
                // 「监看徽标」必须完整可见，右边缘因此始终留得下 8dp 页边距。
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap, Alignment.End),
                ) {
                    if (state.perfText.isNotBlank()) {
                        Text(
                            text = state.perfText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).clickable(onClick = onFps).padding(vertical = NLinkSpacing.rowGap),
                        )
                    }
                    Box(modifier = Modifier.clickable(onClick = onToggleLiveView)) {
                        NLinkBadge(
                            text = state.lvStateLabel,
                            variant = if (state.lvRunning) NLinkBadgeVariant.Success else NLinkBadgeVariant.Danger,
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

        // 3. Floating Histogram Card (top-left below top bar)
        if (state.appOsd && state.histogramVisible && state.controlsVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 64.dp, start = NLinkSpacing.rowGap)
                    .size(width = 128.dp, height = 56.dp),
            ) {
                NLinkHistogramCanvas(binsProvider = histogramProvider)
            }
        }

        // 4. Center State Card when not running
        //    （横屏同样保留：横屏没开监看时画面是黑的，这张卡是唯一的「开始监看」入口，不是常驻控件。）
        if (!state.lvRunning && (state.lvError || (state.activeSheet == null && (isLandscape || state.controlsVisible)))) {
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
                        state.lvStarting -> "启动中…"
                        state.lvError -> "监看异常"
                        else -> "未开始监看"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                Text(
                    text = when {
                        state.lvStarting -> "正在与相机建立监看会话"
                        state.lvError -> "会话中断，可重试"
                        else -> "开始后可用触摸对焦、缩放与参数回读"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.7f),
                )
                Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))
                if (state.lvError) {
                    androidx.compose.material3.TextButton(onClick = onReport) {
                        Text("上报异常 · 含取景截图", color = LvAccent)
                    }
                }
                NLinkPrimaryButton(
                    onClick = onToggleLiveView,
                    enabled = !state.lvStarting,
                ) {
                    Text(
                        text = when {
                            state.lvStarting -> "启动中"
                            state.lvError -> "重试监看"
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
                        LvParamCell("快门", state.shutterValue, Modifier.weight(1f)) { onClickParam("快门") }
                        LvParamCell("光圈", state.apertureValue, Modifier.weight(1f)) { onClickParam("光圈") }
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
                        LvToolChip(R.drawable.ic_studio_filter, state.lookName ?: "滤镜", state.lookName != null, onLook)
                        LvToolChip(R.drawable.ic_grid_toggle, "网格", state.appOsd && state.grid != GuideGrid.OFF, onToggleGrid, onGridOptions)
                        LvToolChip(R.drawable.ic_lv_disp, if (state.cameraOsd) "原厂 · ${state.cameraOsdStatus}"
                            else "原厂 OSD", state.cameraOsd, onToggleCameraOsd)
                        LvToolChip(R.drawable.ic_lv_disp, "App OSD", state.appOsd, onToggleAppOsd)
                        LvToolChip(R.drawable.ic_histogram, "直方图", state.histogramVisible, onToggleHistogram)
                        LvToolChip(R.drawable.ic_safe_area, "安全框", state.safeAreaVisible, onToggleSafeArea)
                        LvToolChip(R.drawable.ic_lv_disp, "纯净", false, onToggleControls)
                    }
                }

                Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                state.shootingStatus?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = Color.White)
                }

                // Shutter Row —— 快门 + 旋屏（P1 时代的 btnRotate 位置：快门右侧拇指位）。
                // 左右各一个 40dp 槽位，快门仍居屏幕正中；旋屏完全落在屏内，可点、可被无障碍树收录。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShootingOptionsButton(onClickShootingOptions)
                    LvShutterButton(state, NLinkSpacing.space64, NLinkSpacing.space48, onClickShutter)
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
                    onCollapse = { sidePanelOpen = false },
                    onClose = onClose,
                    onClickMode = onClickMode,
                    onClickAfMode = onClickAfMode,
                    onToggleLiveView = onToggleLiveView,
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
                    onToggleSafeArea = onToggleSafeArea,
                    onCycleZoom = onCycleZoom,
                    onClickShootingOptions = onClickShootingOptions,
                    onClickShutter = onClickShutter,
                )
            }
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
    width: Dp,
    state: LiveViewUiState,
    onCollapse: () -> Unit,
    onClose: () -> Unit,
    onClickMode: () -> Unit,
    onClickAfMode: () -> Unit,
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
                onClick = onClose,
                modifier = Modifier.size(NLinkSpacing.space40),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "退出拍摄",
                    tint = Color.White,
                    modifier = Modifier.size(NLinkSpacing.space20),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleLiveView),
            contentAlignment = Alignment.CenterStart,
        ) {
            NLinkBadge(
                text = state.lvStateLabel,
                variant = if (state.lvRunning) NLinkBadgeVariant.Success else NLinkBadgeVariant.Danger,
            )
        }
        if (state.perfText.isNotBlank()) {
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
                LvPanelRow(text = "AF", value = state.afModeLabel, onClick = onClickAfMode)
                LvParamCellInPanel("快门", state.shutterValue) { onClickParam("快门") }
                LvParamCellInPanel("光圈", state.apertureValue) { onClickParam("光圈") }
                LvParamCellInPanel("ISO", state.isoValue) { onClickParam("ISO") }
                LvParamCellInPanel("EV", state.evValue) { onClickParam("EV") }
                LvParamCellInPanel("WB", state.wbValue) { onClickParam("WB") }
                LvPanelRow(text = "滤镜", value = state.lookName ?: "原色", active = state.lookName != null, onClick = onLook)
                LvPanelRow(text = "原厂 OSD", value = state.cameraOsdStatus, active = state.cameraOsd,
                    iconRes = R.drawable.ic_lv_disp, onClick = onToggleCameraOsd)
                LvPanelRow(text = "App OSD", active = state.appOsd,
                    iconRes = R.drawable.ic_lv_disp, onClick = onToggleAppOsd)
                LvPanelRow(
                    text = "网格",
                    iconRes = R.drawable.ic_grid_toggle,
                    active = state.appOsd && state.grid != GuideGrid.OFF,
                    onClick = onToggleGrid, onLongClick = onGridOptions,
                )
                LvPanelRow(
                    text = "直方图",
                    iconRes = R.drawable.ic_histogram,
                    active = state.histogramVisible,
                    onClick = onToggleHistogram,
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
                LvPanelRow(text = "拍摄选项", iconRes = R.drawable.ic_lv_more, onClick = onClickShootingOptions)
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
            LvShutterButton(state, NLinkSpacing.space48, NLinkSpacing.space32, onClickShutter)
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
private fun LvShutterButton(state: LiveViewUiState, size: Dp, ringSize: Dp, onClick: () -> Unit) {
    val label = when {
        state.bulbExposing -> "结束曝光"
        state.recording -> "结束录制"
        state.videoMode -> "开始录制"
        else -> "快门"
    }
    val fill = if (state.videoMode || state.recording) MaterialTheme.colorScheme.error else Color.White
    Surface(
        onClick = onClick,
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

/** 侧边栏里的曝光格：上行标签、下行数值，点击打开参数选择。 */
@Composable
private fun LvParamCellInPanel(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = NLinkSpacing.space8, vertical = NLinkSpacing.space2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.65f),
            maxLines = 1,
        )
        Text(
            text = value,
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
) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onClick)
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
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(LvChipBg)
            .border(1.dp, LvOutline, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = NLinkSpacing.space8, horizontal = NLinkSpacing.space4),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.65f),
            maxLines = 1,
        )
        Text(
            text = value,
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


internal fun zoomToSource(value: Float, factor: Float) = .5f + (value - .5f) / factor
internal fun sourceToZoom(value: Float, factor: Float) = .5f + (value - .5f) * factor
