package com.nikonlink.app.camera.liveview

import com.nikonlink.app.shared.ui.glass.optionButtons
import android.os.Bundle
import android.content.ClipData
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.UsbDiagnosticFiles
import com.nikonlink.app.shared.common.HistogramCorner
import com.nikonlink.app.shared.common.UsbDiagnostics.Source as UsbSource
import kotlinx.coroutines.withContext
import java.io.File
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nikonlink.app.camera.liveview.osd.CameraOsd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import com.nikonlink.app.MainActivity
import com.nikonlink.app.R
import com.nikonlink.app.camera.params.CameraParamsViewModel
import com.nikonlink.app.camera.params.ParamApplyResult
import com.nikonlink.app.camera.params.IsoCatalog
import com.nikonlink.app.camera.monitor.CameraStandbyController
import com.nikonlink.app.camera.monitor.StandbyActivity
import com.nikonlink.app.capture.IntervalConfig
import com.nikonlink.app.capture.RemoteShootingViewModel
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.connect.ConnectionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.component.HistogramSampler
import com.nikonlink.app.ui.liveview.LiveViewParamSheetUi
import com.nikonlink.app.ui.liveview.LiveViewScreen
import com.nikonlink.app.ui.liveview.LiveViewUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 全屏实时取景器（P2-3 Compose 迁移：30fps Canvas draw-scope lambda + Compose HUD）。
 */
@AndroidEntryPoint
class LiveViewFragment : Fragment() {

    private val viewModel: LiveViewViewModel by viewModels()
    private val paramsViewModel: CameraParamsViewModel by viewModels()
    private val shootingViewModel: RemoteShootingViewModel by viewModels()

    @Inject lateinit var settings: AppSettings
    @Inject lateinit var studio: com.nikonlink.app.camera.gallery.studio.finish.FinishStore
    private var filterJob: Job? = null
    @Inject lateinit var connectionManager: ConnectionManager
    @Inject lateinit var usbPtpManager: UsbPtpManager
    @Inject lateinit var cameraStandby: CameraStandbyController
    @Inject lateinit var eventLogger: AppEventLogger
    private val diagnostics = LvDiagnostics()
    private var lastOverlay: ImageBitmap? = null
    private var reportJob: Job? = null

    private val uiState = MutableStateFlow(LiveViewUiState())
    private val latestFrameState = mutableStateOf<ImageBitmap?>(null)
    private val cameraOverlay = mutableStateOf<ImageBitmap?>(null)
    private var missingOsdSession: Int? = null
    private val requestOsd = MutableStateFlow(false)
    private val histogramBinsState = mutableStateOf(FloatArray(0))
    private var manualOsdSession: Int? = null
    private var histogramJob: Job? = null
    private var nextHistogramMs = 0L

    private var frameDecoder: LvFrameDecoder? = null
    private var focusClearJob: Job? = null
    private var tapNumber = 0
    private var modeSwitching = false
    private var activeParamKey: String? = null
    private var activeRawValues: List<Int> = emptyList()
    private var viewportW = 0
    private var viewportH = 0
    private val zoomSteps = listOf(1f, 2f, 5f)
    private var zoomIndex = 0
    @Inject lateinit var transfers: com.nikonlink.app.camera.gallery.TransferManager
    private var focalJob: Job? = null
    private var videoMode = false
    private var resumeAfterHandoff = false
    private var pausedByUser: Boolean
        get() = viewModel.pausedByUser
        set(value) { viewModel.pausedByUser = value }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme(darkTheme = true) {
                    val state by uiState.collectAsStateWithLifecycle()
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isLandscape = maxWidth > maxHeight
                        ShootingView(state, isLandscape, Modifier.fillMaxSize().then(
                            if (isLandscape || activity !is MainActivity) Modifier.displayCutoutPadding() else Modifier))
                    }
                }
            }
        }
    }

    @Composable
    private fun ShootingView(state: LiveViewUiState, isLandscape: Boolean, modifier: Modifier) {
        LiveViewScreen(
            state = state,
            isLandscape = isLandscape,
            locked = (activity as? MainActivity)?.shootingLocked?.value ?: false,
            onLock = { (activity as? MainActivity)?.toggleShootingLock() },
            onVideo = ::toggleVideoMode,
            frameProvider = { latestFrameState.value },
            onFrameDrawn = {
                if (isResumed && isVisible && usbPtpManager.previewActive) {
                    usbPtpManager.frameBudget.drawn(android.os.SystemClock.elapsedRealtime())
                    eventLogger.usbDiagnostics.drawn(usbPtpManager.sessionGeneration)
                }
            },
            osdProvider = { cameraOverlay.value },
            onToggleCameraOsd = {
                val enabled = !requestOsd.value && usbPtpManager.isConnected()
                if (!enabled && !requestOsd.value) NlFeedback.show(requireContext(), "请先连接 USB 相机")
                if (enabled) missingOsdSession = null
                manualOsdSession = usbPtpManager.sessionGeneration.takeIf { enabled }
                requestOsd.value = enabled
                if (!enabled) cameraOverlay.value = null
                uiState.update { it.copy(cameraOsd = enabled) }
            },
            onToggleAppOsd = {
                settings.appOsdEnabled = !settings.appOsdEnabled
                uiState.update { it.copy(appOsd = settings.appOsdEnabled) }
            },
            histogramProvider = { histogramBinsState.value },
            onViewportSizeChanged = { w, h ->
                viewportW = w
                viewportH = h
                updateDecodeTargetSize()
            },
            onTapFocus = { nx, ny ->
                val tap = ++tapNumber
                viewLifecycleOwner.lifecycleScope.launch {
                    val accepted = viewModel.touchFocus(nx, ny)
                    if (tap == tapNumber && isResumed) {
                        if (!accepted) {
                            NlFeedback.show(requireContext(), "机身未接受对焦，请检查镜头 AF 开关和对焦区域模式")
                            return@launch
                        }
                        // Prefer the point the camera actually selected. A successful PTP
                        // response by itself does not mean the lens acquired focus.
                        delay(350L)
                        if (tap != tapNumber || !isResumed) return@launch
                        val area = viewModel.cameraAfArea.value
                        if (area == null) showFocusPoint(nx, ny, holdMs = 600L)
                        else if (kotlin.math.abs(area.centerX - nx) > maxOf(.08f, area.width / 2) ||
                            kotlin.math.abs(area.centerY - ny) > maxOf(.08f, area.height / 2)) {
                            NlFeedback.show(requireContext(), "机身选择了其他位置，请检查对焦区域模式")
                        }
                    }
                }
            },
            onClose = {
                if (!closeParameterSheet()) (activity as? MainActivity)?.closeShooting() ?: requireActivity().finish()
            },
            onClickMode = ::showModePicker,
            onClickAfMode = paramsViewModel::cycleFocusMode,
            onToggleLiveView = ::toggleLiveView,
            onReport = ::shareMonitorReport,
            onSaveUsbDiagnostics = { UsbDiagnosticFiles.save(requireContext(), eventLogger, usbPtpManager) },
            onClickRotate = ::toggleOrientation,
            onClickParam = ::openParamSheet,
            onSelectSheetOption = ::applySheetSelection,
            onManualParamInput = ::showManualParamInput,
            onDismissSheet = ::dismissSheet,
            onToggleGrid = {
                val current = settings.guideGrid
                if (current != GuideGrid.OFF) settings.lastGrid = current
                settings.guideGrid = if (current == GuideGrid.OFF) settings.lastGrid else GuideGrid.OFF
                uiState.update { it.copy(grid = settings.guideGrid, appOsd = true) }
                settings.appOsdEnabled = true
            },
            onGridOptions = ::showGridOptions,
            onFps = ::showFpsOptions,
            onLook = ::chooseLook,
            onToggleSafeArea = {
                val on = !settings.safeAreaEnabled
                settings.safeAreaEnabled = on
                if (on) settings.appOsdEnabled = true
                uiState.update { it.copy(safeAreaVisible = on, appOsd = settings.appOsdEnabled) }
            },
            onToggleHistogram = {
                val on = !settings.histogramEnabled
                settings.histogramEnabled = on
                if (on) settings.appOsdEnabled = true
                if (!on) histogramBinsState.value = FloatArray(0)
                uiState.update { it.copy(histogramVisible = on, appOsd = settings.appOsdEnabled) }
            },
            onCycleHistogram = {
                val rgb = !settings.histogramRgb
                settings.histogramRgb = rgb
                nextHistogramMs = 0
                histogramBinsState.value = FloatArray(0)
                uiState.update { it.copy(histogramRgb = rgb) }
            },
            onMoveHistogram = { wide, position ->
                settings.moveChart(wide, position)
                uiState.update { if (wide) it.copy(chartLandscape = position) else it.copy(chartPortrait = position) }
            },
            onCycleZoom = ::cycleZoom,
            onToggleControls = {
                uiState.update { it.copy(controlsVisible = !it.controlsVisible) }
            },
            onClickShootingOptions = ::showShootingOptions,
            onClickShutter = ::triggerShutter,
            modifier = modifier,
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!pausedByUser && !usbPtpManager.handedOff) usbPtpManager.monitorEntered()
        viewModel.attachAsHost(LiveViewHostRegistry.HOST_FULLSCREEN)

        uiState.update {
            it.copy(
                perfText = "0/${settings.liveViewFps} 帧",
                histogramVisible = settings.histogramEnabled,
                histogramCorner = settings.histogramCorner,
                chartPortrait = settings.chartPosition(false),
                chartLandscape = settings.chartPosition(true),
                histogramRgb = settings.histogramRgb,
                safeAreaVisible = settings.safeAreaEnabled,
                grid = settings.guideGrid,
                gridOpacity = settings.guideOpacity,
                gridWidth = settings.guideWidth,
                cameraOsd = false,
                appOsd = settings.appOsdEnabled,
            )
        }

        manualOsdSession = null
        requestOsd.value = false
        observeDiagnostics()
        observeCameraOsd()
        observeState()
        observeStandby()
        updateModeEntryState()
        // USB coming online and a standby recovery can coincide. The VM coalesces them.
        viewLifecycleOwner.lifecycleScope.launch {
            var first = true
            usbPtpManager.usbState.collectLatest { usb ->
                val initial = first
                first = false
                val online = usb == UsbConnectionState.CONNECTED
                if (!online || manualOsdSession != usbPtpManager.sessionGeneration) {
                    requestOsd.value = false
                    manualOsdSession = null
                    uiState.update { it.copy(cameraOsd = false) }
                }
                if (online) {
                    viewModel.monitoringUsb = true
                    if (resumeAfterHandoff && !usbPtpManager.handedOff) {
                        resumeAfterHandoff = false
                        pausedByUser = false
                    }
                }
                val recovery = if (pausedByUser || usbPtpManager.handedOff) null
                    else when (usb) {
                        UsbConnectionState.PERMISSION_DENIED -> "授权并恢复监看"
                        UsbConnectionState.REQUESTING_PERMISSION -> "等待系统授权"
                        UsbConnectionState.CONNECTING -> if (usbPtpManager.recoveringMonitor) "正在重建取景会话" else "正在连接相机"
                        UsbConnectionState.ERROR -> when {
                            usbPtpManager.recoveringMonitor -> "重试取景会话"
                            viewModel.monitoringUsb -> "重新检测 USB"
                            else -> null
                        }
                        UsbConnectionState.DISCONNECTED ->
                            if (viewModel.monitoringUsb) "重新检测 USB" else null
                        else -> null
                    }
                uiState.update { it.copy(usbRecovery = recovery,
                    usbPending = usb == UsbConnectionState.CONNECTING || usb == UsbConnectionState.REQUESTING_PERMISSION) }
                if (pausedByUser || usbPtpManager.handedOff) return@collectLatest
                if (online) viewModel.startLiveView(usbPtpManager.sessionGeneration)
                else if (initial && recovery == null) viewModel.startLiveView()
                // Android can grant the selected handler after the short grant probe, without
                // another attach broadcast. Poll enumeration only, never request permission here.
                if (usb == UsbConnectionState.PERMISSION_DENIED ||
                    (viewModel.monitoringUsb && usb in listOf(UsbConnectionState.DISCONNECTED, UsbConnectionState.ERROR))) {
                    while (isActive && !pausedByUser && !usbPtpManager.handedOff) {
                        delay(2500)
                        if (isResumed && cameraStandby.state.value.phase == CameraStandbyController.Phase.IDLE)
                            usbPtpManager.checkExistingDevice(source = UsbSource.MONITOR)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        cameraStandby.setMonitorVisible(!pausedByUser && !usbPtpManager.handedOff)
        if (resumeAfterHandoff && usbPtpManager.isConnected() && !usbPtpManager.handedOff) {
            resumeAfterHandoff = false
            pausedByUser = false
            cameraStandby.setMonitorVisible(true)
            viewModel.startLiveView(usbPtpManager.sessionGeneration)
        }
        updatePerf()
        if (viewModel.liveViewState.value == LiveViewState.RUNNING) paramsViewModel.startModeWatch()
        // 回到本页（含从待机/其它页面返回）：会话死在 ERROR 时自动恢复取景。
        if (!pausedByUser && !usbPtpManager.handedOff) viewModel.resumeIfNeeded()
        focalJob?.cancel()
        focalJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(800)
            while (isActive) {
                var waitMs = 1200L
                if (viewModel.liveViewState.value == LiveViewState.RUNNING &&
                    shootingViewModel.shootingState.value == ShootingState.IDLE &&
                    !transfers.hasPendingTransfers() && !usbPtpManager.warmingUp && !usbPtpManager.isFocusing) {
                    val mm = paramsViewModel.currentFocalMm()
                    val info = paramsViewModel.cameraInfo.value
                    val label = focalLabel(mm, info.lensFocalMinMm, info.lensFocalMaxMm)
                    uiState.update { it.copy(focalLabel = label) }
                    if (mm == null) waitMs = 5000L
                }
                delay(waitMs)
            }
        }
    }

    override fun onPause() {
        focalJob?.cancel()
        cameraStandby.setMonitorVisible(false)
        paramsViewModel.stopModeWatch()
        super.onPause()
    }

    fun prepareForTabSwitch() {
        if (!pausedByUser) viewModel.keepWarmForTabSwitch()
    }

    fun setAppBackground(background: Boolean) {
        if (isAdded && isHidden) viewModel.setAppBackground(background)
    }

    override fun onDestroyView() {
        viewModel.onHostViewDestroyed()
        uiState.update { it.copy(lookName = null) }
        cameraOverlay.value = null
        histogramJob?.cancel()
        histogramJob = null
        histogramBinsState.value = FloatArray(0)
        frameDecoder?.stop()
        frameDecoder = null
        latestFrameState.value = null
        lastOverlay = null
        focusClearJob?.cancel()
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroyView()
    }

    /**
     * 相机断电待机（任务 3）：本页在用户眼前时，进入待机就把纯黑待机页盖上来；
     * 待机结束（相机回来 / 用户点屏）立刻恢复取景。
     */
    private fun observeStandby() {
        var lastPhase = CameraStandbyController.Phase.IDLE
        viewLifecycleOwner.lifecycleScope.launch {
            cameraStandby.state.collect { st ->
                val prev = lastPhase
                lastPhase = st.phase
                if (st.phase == CameraStandbyController.Phase.IDLE) {
                    if (!pausedByUser && prev != CameraStandbyController.Phase.IDLE && usbPtpManager.isConnected()) {
                        viewModel.startLiveView()
                    }
                } else if (isResumed) {
                    StandbyActivity.showFor(requireActivity())
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            cameraStandby.recovered.collect {
                if (!pausedByUser && usbPtpManager.isConnected()) viewModel.startLiveView()
            }
        }
    }

    private fun observeCameraOsd() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(requestOsd, usbPtpManager.usbState, viewModel.liveViewState) { enabled, usb, lv ->
                    when {
                        !enabled -> "已关闭"
                        usb != UsbConnectionState.CONNECTED -> "需 USB"
                        lv != LiveViewState.RUNNING -> "等待取景"
                        else -> "检测中"
                    }
                }.distinctUntilChanged().collectLatest { status ->
                    cameraOverlay.value = null
                    uiState.update { it.copy(cameraOsdStatus = status) }
                    if (status != "检测中") return@collectLatest
                    val session = usbPtpManager.sessionGeneration
                    if (manualOsdSession != session) return@collectLatest
                    while (usbPtpManager.warmingUp && session == usbPtpManager.sessionGeneration) delay(60)
                    if (manualOsdSession != session || session != usbPtpManager.sessionGeneration) return@collectLatest
                    if (missingOsdSession == session) {
                        uiState.update { it.copy(cameraOsdStatus = "不可用") }
                        return@collectLatest
                    }
                    try {
                        CameraOsd(usbPtpManager) {
                            usbPtpManager.isFocusing || usbPtpManager.warmingUp || transfers.hasPendingTransfers() ||
                                shootingViewModel.shootingState.value != ShootingState.IDLE
                        }.layers().flowOn(Dispatchers.IO).collect { layer ->
                            cameraOverlay.value = layer.image?.asImageBitmap()
                            lastOverlay = cameraOverlay.value
                            if (uiState.value.cameraOsdStatus != layer.status) recordMonitor("osd/${layer.status}")
                            uiState.update { it.copy(cameraOsdStatus = layer.status) }
                            if (layer.status == "不可用") missingOsdSession = session
                        }
                    } finally { cameraOverlay.value = null }
                }
            }
        }
    }

    private fun showGridOptions() {
        val styles = GuideGrid.entries
        NlGlass.dialog(requireContext())
            .setTitle("构图网格")
            .setSingleChoiceItems(styles.map { it.label }.toTypedArray(), settings.guideGrid.ordinal) { dialog, index ->
                val selected = styles[index]
                settings.guideGrid = selected
                if (selected != GuideGrid.OFF) {
                    settings.lastGrid = selected
                    settings.appOsdEnabled = true
                }
                uiState.update { it.copy(grid = selected, appOsd = settings.appOsdEnabled) }
                dialog.dismiss()
            }
            .setNeutralButton("线条亮度") { _, _ -> showGridOpacity() }
            .setPositiveButton("线条粗细") { _, _ ->
                val widths = (1..8).map { "$it px" }.toTypedArray()
                NlGlass.dialog(requireContext()).setTitle("网格线宽")
                    .setSingleChoiceItems(widths, settings.guideWidth - 1) { dialog, index ->
                        settings.guideWidth = index + 1
                        uiState.update { it.copy(gridWidth = settings.guideWidth) }
                        dialog.dismiss()
                    }.show()
            }
            .show()
    }

    private fun chooseLook() {
        val choices = studio.looks.value.toMutableList()
        val current = studio.recipe.value.color.copy(adjust = com.nikonlink.app.camera.gallery.studio.finish.Adjust())
        if (current.source != com.nikonlink.app.camera.gallery.studio.finish.ColorSource.NONE && choices.none { it.color == current }) {
            choices.add(0, com.nikonlink.app.camera.gallery.studio.finish.StudioLook("当前滤镜", current))
        }
        NlGlass.dialog(requireContext()).setTitle("仅监看预览 · 不影响原片")
            .optionButtons((listOf("原色") + choices.map { it.name }).toTypedArray()) { _, index ->
                filterJob?.cancel()
                filterJob = viewLifecycleOwner.lifecycleScope.launch {
                    val entry = choices.getOrNull(index - 1)
                    val transform = if (entry == null) null else try {
                        withContext(Dispatchers.IO) {
                            com.nikonlink.app.camera.gallery.studio.finish.ColorPipeline.monitorTransform(entry.color)
                        }
                    } catch (e: Exception) {
                        if (e !is kotlinx.coroutines.CancellationException)
                            NlFeedback.show(requireContext(), e.message ?: "滤镜加载失败")
                        return@launch
                    }
                    frameDecoder?.transform = transform
                    uiState.update { it.copy(lookName = entry?.name) }
                }
            }.setNeutralButton("去处理页导入") { _, _ ->
                (activity as? MainActivity)?.switchToTab(MainActivity.TAB_PROCESSING)
            }.show()
    }

    private fun showFpsOptions() {
        val options = listOf(AppSettings.LIVE_VIEW_FPS_15, AppSettings.LIVE_VIEW_FPS_30)
        NlGlass.dialog(requireContext()).setTitle("取景帧率 · USB 提速")
            .setSingleChoiceItems(options.map { AppSettings.liveViewFpsLabelOf(it) }.toTypedArray(),
                options.indexOf(settings.liveViewFps)) { dialog, index ->
                settings.liveViewFps = options[index]
                updatePerf()
                dialog.dismiss()
            }.show()
    }

    private fun updatePerf() {
        uiState.update { it.copy(perfText = "${viewModel.fps.value}/${settings.liveViewFps} 帧") }
    }

    private fun showGridOpacity() {
        val choices = GuideOpacity.entries
        NlGlass.dialog(requireContext())
            .setTitle("线条亮度")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray(), settings.guideOpacity.ordinal) { dialog, index ->
                val selected = choices[index]
                settings.guideOpacity = selected
                uiState.update { it.copy(gridOpacity = selected) }
                dialog.dismiss()
            }
            .show()
    }

    fun closeParameterSheet(): Boolean {
        if (uiState.value.activeSheet == null && activeParamKey == null) return false
        dismissSheet()
        return true
    }

    private fun toggleLiveView() {
        if (uiState.value.usbPending) return
        if (!usbPtpManager.isConnected() &&
            (uiState.value.usbRecovery != null || usbPtpManager.handedOff ||
                usbPtpManager.usbState.value == UsbConnectionState.PERMISSION_DENIED)) {
            pausedByUser = false
            cameraStandby.setMonitorVisible(true)
            usbPtpManager.checkExistingDevice(notifyWhenAbsent = true, source = UsbSource.SHOOTING_BUTTON)
            return
        }
        if (viewModel.liveViewState.value == LiveViewState.STARTING) return
        pausedByUser = viewModel.liveViewState.value == LiveViewState.RUNNING
        cameraStandby.setMonitorVisible(!pausedByUser)
        if (pausedByUser) {
            viewModel.stopLiveView()
        } else {
            viewModel.startLiveView()
        }
    }

    /**
     * 页内「旋屏」按钮：竖 ⇄ 横双向切换。决策本身在 [LvOrientationToggle] 里（纯函数，有单测），
     * 这里只负责把结果写到 Activity 上。
     *
     * 两个要点（P3 修复，见 liveview-landscape-spec.md §8 / §9.5）：
     * 1. 目标方向用 **SENSOR_LANDSCAPE / SENSOR_PORTRAIT**，不是固定 90° 的
     *    `SCREEN_ORIENTATION_LANDSCAPE`。固定常量只认左横，反向横持手机不跟随。
     * 2. 取反依据用**自己上一次写下的 `requestedOrientation`**，不用
     *    `resources.configuration.orientation`。configuration 反映的是显示方向，切换过程中会滞后，
     *    按它取反会让一次点击读到过期档位、连点时就出现来回翻转（真机曾观察到 8 次连续交替）。
     *    未定向（`SENSOR` / `UNSPECIFIED`）时才退回按当前显示方向判断，只影响第一次点击。
     */
    private fun toggleOrientation() {
        val activity = requireActivity()
        if (activity is MainActivity) return activity.rotateShooting()
        activity.requestedOrientation = LvOrientationToggle.next(
            currentRequestedOrientation = activity.requestedOrientation,
            configurationOrientation = resources.configuration.orientation,
        )
    }

    private fun cycleZoom() {
        zoomIndex = (zoomIndex + 1) % zoomSteps.size
        val z = zoomSteps[zoomIndex]
        uiState.update { it.copy(zoom = z, zoomLabel = "${z.toInt()}×") }
        updateDecodeTargetSize()
    }

    private fun updateDecodeTargetSize() {
        if (viewportW <= 0 || viewportH <= 0) return
        val zoom = zoomSteps[zoomIndex].coerceAtLeast(1f)
        frameDecoder?.setTargetSize((viewportW * zoom).toInt(), (viewportH * zoom).toInt())
    }

    private fun triggerShutter() {
        when (shootingViewModel.shootingState.value) {
            ShootingState.BULB_EXPOSING -> return shootingViewModel.bulbStop()
            ShootingState.VIDEO_RECORDING -> return shootingViewModel.stopVideo()
            ShootingState.IDLE -> Unit
            else -> return
        }
        if (videoMode) return shootingViewModel.startVideo()
        viewLifecycleOwner.lifecycleScope.launch {
            uiState.update { it.copy(flashActive = true) }
            delay(100)
            uiState.update { it.copy(flashActive = false) }
        }
        shootingViewModel.capture()
    }

    private fun toggleVideoMode() {
        if (shootingViewModel.shootingState.value == ShootingState.VIDEO_RECORDING)
            return shootingViewModel.stopVideo()
        if (shootingViewModel.shootingState.value != ShootingState.IDLE) return
        videoMode = !videoMode
        uiState.update { it.copy(videoMode = videoMode) }
        if (videoMode) NlFeedback.show(requireContext(), "将机身拨至视频档，再点红色快门录像", long = true)
    }

    private fun handOffCamera() {
        if (!usbPtpManager.isConnected()) return NlFeedback.show(requireContext(), "当前未连接 USB")
        val session = usbPtpManager.sessionGeneration
        NlGlass.dialog(requireContext())
            .setTitle("交还机身控制")
            .setMessage("停止监看并断开 USB 会话，方便在机身回放或录像。需要恢复时请主动连接 USB。")
            .setNegativeButton("取消", null)
            .setPositiveButton("交还") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    fun busy() = transfers.hasPendingTransfers() ||
                        shootingViewModel.shootingState.value != ShootingState.IDLE
                    if (busy()) {
                        NlFeedback.show(requireContext(), "请先结束拍摄、录像和下载")
                        return@launch
                    }
                    pausedByUser = true
                    val stopped = kotlinx.coroutines.withTimeoutOrNull(5000) {
                        viewModel.stopForHandoff()
                    }
                    if (stopped != true || busy() || usbPtpManager.sessionGeneration != session) {
                        NlFeedback.show(requireContext(), "相机忙或连接已变化，请稍后再试")
                        return@launch
                    }
                    if (settings.remoteDisplayMode == AppSettings.DISPLAY_MODE_REMOTE) {
                        if (shootingViewModel.restoreBodyControl())
                            settings.remoteDisplayMode = AppSettings.DISPLAY_MODE_LINKED
                    }
                    if (busy()) return@launch
                    val confirmed = usbPtpManager.releaseToBody(session)
                    resumeAfterHandoff = true
                    NlFeedback.show(requireContext(), if (confirmed) "USB 会话已结束，请试机身回放或录像"
                        else "机身未确认断开，请检查连接", long = true)
                    (activity as? MainActivity)?.switchToTab(MainActivity.TAB_HOME)
                }
            }.show()
    }

    private fun showShootingOptions() {
        val options = arrayOf(
            if (videoMode) "切换到照片" else "切换到视频",
            "定时拍摄", "间隔拍摄", "B 门长曝光", "画面模式", "重新读取机身参数", "交还机身控制 · USB",
            "直方图位置 · ${settings.chartPlacementLabel}（可拖动）",
        )
        NlGlass.dialog(requireContext())
            .setTitle("拍摄选项")
            .optionButtons(options) { _, which ->
                when (which) {
                    0 -> toggleVideoMode()
                    6 -> handOffCamera()
                    7 -> showHistogramPosition()
                    1 -> showTimerOptions()
                    2 -> showIntervalOptions()
                    3 -> showBulbOptions()
                    4 -> showDisplayModeOptions()
                    5 -> {
                        paramsViewModel.readAll()
                        NlFeedback.show(requireContext(), "正在重新读取机身参数")
                    }
                }
            }
            .show()
    }

    private fun showHistogramPosition() {
        val choices = HistogramCorner.entries
        NlGlass.dialog(requireContext())
            .setTitle("直方图可直接拖动 · 横竖屏分别记忆")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray() + "恢复默认位置",
                choices.indexOfFirst { it.label == settings.chartPlacementLabel }) { dialog, i ->
                val selected = choices.getOrNull(i) ?: HistogramCorner.TOP_START
                settings.histogramCorner = selected
                uiState.update { it.copy(histogramCorner = selected, chartPortrait = null, chartLandscape = null) }
                dialog.dismiss()
            }.show()
    }

    private fun showTimerOptions() {
        val seconds = listOf(2, 5, 10)
        val labels = seconds.map { "$it 秒" } + "关闭定时"
        NlGlass.dialog(requireContext())
            .setTitle("定时拍摄")
            .optionButtons(labels.toTypedArray()) { _, index ->
                val delaySeconds = seconds.getOrNull(index)
                if (delaySeconds == null) shootingViewModel.cancelTimer()
                else shootingViewModel.startTimerCapture(delaySeconds)
            }
            .show()
    }

    private fun showIntervalOptions() {
        val presets = listOf(3 to 30, 5 to 50, 10 to 100)
        val labels = presets.map { (seconds, shots) -> "每 $seconds 秒 × $shots 张" } + "停止间隔拍摄"
        NlGlass.dialog(requireContext())
            .setTitle("间隔拍摄")
            .optionButtons(labels.toTypedArray()) { _, index ->
                val preset = presets.getOrNull(index)
                if (preset == null) shootingViewModel.cancelInterval()
                else shootingViewModel.startInterval(IntervalConfig(preset.first * 1_000L, preset.second))
            }
            .show()
    }

    private fun showBulbOptions() {
        if (shootingViewModel.shootingState.value == ShootingState.BULB_EXPOSING) {
            shootingViewModel.bulbStop()
            return
        }
        val seconds = listOf(15, 30, 60, 120, 300)
        val labels = listOf("切换机身快门到 B 门", "手动开始曝光") + seconds.map { "$it 秒后自动结束" }
        NlGlass.dialog(requireContext())
            .setTitle("B 门长曝光（上次 ${settings.bulbDurationSeconds} 秒）")
            .optionButtons(labels.toTypedArray()) { _, index ->
                when (index) {
                    0 -> viewLifecycleOwner.lifecycleScope.launch {
                        val applied = paramsViewModel.setShutterBulb()
                        NlFeedback.show(requireContext(), if (applied) "已切到 B 门档" else "切换 B 门被拒，请确认机身在 M 档且快门可调")
                    }
                    1 -> shootingViewModel.bulbStart()
                    else -> {
                        val duration = seconds[index - 2]
                        settings.bulbDurationSeconds = duration
                        shootingViewModel.bulbStartTimed(duration)
                    }
                }
            }
            .show()
    }

    private fun showDisplayModeOptions() {
        val remote = settings.remoteDisplayMode == AppSettings.DISPLAY_MODE_REMOTE
        val labels = arrayOf("联动画面（相机屏与手机同显）", "遥控画面（相机屏显示已连接）")
        NlGlass.dialog(requireContext())
            .setTitle("画面模式")
            .setSingleChoiceItems(labels, if (remote) 1 else 0) { dialog, which ->
                dialog.dismiss()
                val selectedRemote = which == 1
                if (selectedRemote != remote) {
                    settings.remoteDisplayMode = if (selectedRemote) AppSettings.DISPLAY_MODE_REMOTE else AppSettings.DISPLAY_MODE_LINKED
                    shootingViewModel.setCameraDisplayMode(selectedRemote)
                }
            }
            .show()
    }

    private fun showManualParamInput() {
        val (hint, apply) = when (activeParamKey) {
            "快门" -> R.string.param_input_hint_shutter to paramsViewModel::applyShutterInput
            "光圈" -> R.string.param_input_hint_aperture to paramsViewModel::applyApertureInput
            "ISO" -> R.string.param_input_hint_iso to paramsViewModel::applyIsoInput
            else -> return
        }
        val input = EditText(requireContext()).apply {
            setSingleLine(true)
            setHint(hint)
        }
        NlGlass.dialog(requireContext())
            .setTitle("输入${activeParamKey}")
            .setView(input)
            .setPositiveButton("应用") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result: ParamApplyResult = apply(input.text.toString())
                    NlFeedback.show(requireContext(), result.message)
                    if (result.ok) dismissSheet()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showFocusPoint(nx: Float, ny: Float, holdMs: Long) {
        focusClearJob?.cancel()
        uiState.update { it.copy(focusNormalized = nx to ny) }
        focusClearJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(holdMs)
            uiState.update { it.copy(focusNormalized = null) }
        }
    }

    private fun canAdjust(key: String?): Boolean = when (key) {
        "快门" -> uiState.value.shutterEnabled
        "光圈" -> uiState.value.apertureEnabled
        else -> true
    }

    private fun openParamSheet(key: String) {
        if (!canAdjust(key)) return
        if (activeParamKey == key) {
            dismissSheet()
            return
        }
        activeParamKey = key
        when (key) {
            "快门" -> {
                val raws = paramsViewModel.commonShutterSpeeds
                activeRawValues = raws
                val current = paramsViewModel.shutterSpeed.value
                val labels = raws.map { paramsViewModel.formatShutter(it) }
                val idx = raws.indexOfFirst { it == current.rawValue }.coerceAtLeast(0)
                uiState.update {
                    it.copy(
                        activeSheet = LiveViewParamSheetUi("快门", current.currentValue.ifBlank { "--" }, labels, idx)
                    )
                }
            }
            "光圈" -> {
                viewLifecycleOwner.lifecycleScope.launch {
                    paramsViewModel.refreshApertureOptions()
                    if (!isAdded || activeParamKey != key || !canAdjust(key)) return@launch
                    val raws = paramsViewModel.apertureOptions.value
                    activeRawValues = raws
                    val current = paramsViewModel.aperture.value
                    val labels = raws.map { paramsViewModel.formatAperture(it) }
                    val idx = raws.indexOfFirst { it == current.rawValue }.coerceAtLeast(0)
                    uiState.update {
                        it.copy(
                            activeSheet = LiveViewParamSheetUi("光圈", current.currentValue.ifBlank { "--" }, labels, idx)
                        )
                    }
                }
            }
            "ISO" -> {
                val raws = listOf(IsoCatalog.AUTO_ISO_RAW) + paramsViewModel.commonIsoValues
                activeRawValues = raws
                val current = paramsViewModel.iso.value
                val labels = raws.map { if (it == IsoCatalog.AUTO_ISO_RAW) "自动" else it.toString() }
                val idx = raws.indexOfFirst { it == current.rawValue }.coerceAtLeast(0)
                uiState.update {
                    it.copy(
                        activeSheet = LiveViewParamSheetUi("ISO", current.currentValue.ifBlank { "--" }, labels, idx)
                    )
                }
            }
            "EV" -> {
                NlFeedback.show(requireContext(), "曝光补偿请通过机身拨盘调整")
                dismissSheet()
            }
            "WB" -> {
                val presets = paramsViewModel.whiteBalancePresets
                activeRawValues = presets.map { it.first }
                val current = paramsViewModel.whiteBalance.value
                val labels = presets.map { it.second }
                val idx = presets.indexOfFirst { it.first == current.rawValue }.coerceAtLeast(0)
                uiState.update {
                    it.copy(
                        activeSheet = LiveViewParamSheetUi("白平衡", current.currentValue.ifBlank { "--" }, labels, idx)
                    )
                }
            }
        }
    }

    private fun applySheetSelection(index: Int) {
        if (!canAdjust(activeParamKey)) return dismissSheet()
        val raw = activeRawValues.getOrNull(index) ?: return
        when (activeParamKey) {
            "快门" -> paramsViewModel.setShutterByValue(raw)
            "光圈" -> paramsViewModel.setApertureByValue(raw)
            "ISO" -> {
                dismissSheet()
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = paramsViewModel.applyIsoInput(if (raw == IsoCatalog.AUTO_ISO_RAW) "auto" else "$raw")
                    NlFeedback.show(requireContext(), result.message)
                }
                return
            }
            "WB" -> paramsViewModel.setWhiteBalance(raw)
        }
        uiState.update { st ->
            st.copy(activeSheet = st.activeSheet?.copy(selectedIndex = index))
        }
    }

    private fun dismissSheet() {
        activeParamKey = null
        activeRawValues = emptyList()
        uiState.update { it.copy(activeSheet = null) }
    }

    private fun showModePicker() {
        if (modeSwitching) return
        if (paramsViewModel.modeSwitchUnsupported.value) {
            NlFeedback.show(requireContext(), "该机型不支持从 App 切换拍摄模式，请用机身拨盘", long = true)
            return
        }
        val modes = paramsViewModel.exposureProgramModes
        if (modes.isEmpty()) return
        val current = paramsViewModel.exposureProgram.value
        val checkedIndex = modes.indexOfFirst { it.first == current.rawValue }
        val labels = modes.map { it.second }.toTypedArray()
        NlGlass.dialog(requireContext())
            .setTitle("拍摄模式（远程切换）")
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                dialog.dismiss()
                applyExposureProgram(modes[which].first, modes[which].second)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyExposureProgram(target: Int, label: String) {
        modeSwitching = true
        updateModeEntryState()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val ok = paramsViewModel.setExposureProgramResult(target)
                if (!ok) {
                    if (isAdded) NlFeedback.show(requireContext(), "相机拒绝切换，请用机身拨盘调整", long = true)
                    return@launch
                }
                val actual = paramsViewModel.confirmExposureProgram(target)
                if (!isAdded) return@launch
                when {
                    actual == target -> NlFeedback.show(requireContext(), "已切换到 $label")
                    actual != null -> {
                        paramsViewModel.markModeSwitchUnsupported()
                        NlFeedback.show(requireContext(), "该机型不支持从 App 切换拍摄模式，请用机身拨盘", long = true)
                    }
                    else -> NlFeedback.show(requireContext(), "无法读取相机当前模式", long = true)
                }
            } finally {
                modeSwitching = false
                updateModeEntryState()
            }
        }
    }

    private fun updateModeEntryState() {
        val current = paramsViewModel.exposureProgram.value.currentValue.ifBlank { "--" }
        val connected = usbPtpManager.isConnected() || connectionManager.getPtpSession().isConnected()
        val enabled = connected && viewModel.liveViewState.value == LiveViewState.RUNNING &&
            !modeSwitching && paramsViewModel.exposureProgramModes.isNotEmpty()
        val access = paramsViewModel.exposureAccess.value
        val editable = viewModel.liveViewState.value == LiveViewState.RUNNING &&
            !modeSwitching && !paramsViewModel.paramsLocked.value
        uiState.update {
            it.copy(
                modeLabel = "模式 $current ▾",
                modeEnabled = enabled,
                shutterEnabled = editable && access.shutter,
                apertureEnabled = editable && access.aperture,
            )
        }
        if (!canAdjust(activeParamKey)) dismissSheet()
    }

    private fun recordMonitor(
        kind: String, code: Int? = null, bytes: Int = 0, time: Long = System.currentTimeMillis(),
    ) {
        diagnostics.record(kind, viewModel.liveViewState.value.name, usbPtpManager.usbState.value.name,
            viewModel.fps.value, viewModel.latency.value, bytes, code, time)
    }

    private fun observeDiagnostics() {
        val scope = viewLifecycleOwner.lifecycleScope
        scope.launch {
            eventLogger.monitorEvents.collect { recordMonitor(it.kind, it.code, time = it.timestamp) }
        }
        scope.launch {
            paramsViewModel.cameraInfo.collect { info ->
                if (info.modelName.isNotBlank()) diagnostics.camera = info.modelName
                if (info.firmwareVersion.isNotBlank()) diagnostics.firmware = info.firmwareVersion
            }
        }
        scope.launch {
            usbPtpManager.usbState.collect {
                usbPtpManager.deviceInfo.value?.let { device -> diagnostics.camera = device.cameraModel }
                recordMonitor("usb/${it.name}")
            }
        }
    }

    private fun shareMonitorReport() {
        if (reportJob?.isActive == true || viewModel.liveViewState.value != LiveViewState.ERROR) return
        val ctx = requireContext()
        val snapshot = diagnostics.snapshot(
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            uiState.value.cameraOsdStatus, frameDecoder?.stats().orEmpty(),
        )
        val frame = latestFrameState.value?.asAndroidBitmap()
        val overlay = if (requestOsd.value) lastOverlay?.asAndroidBitmap() else null
        reportJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    snapshot.write(File(ctx.cacheDir, "share/monitor"), frame, overlay)
                }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newUri(ctx.contentResolver, "监看异常报告", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "分享监看诊断报告"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                NlFeedback.show(ctx, "诊断报告分享失败 · ${e.message ?: "无法打开分享面板"}")
            }
        }
    }

    private fun observeState() {
        observeShootingState()
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.liveViewState.collect { state ->
                recordMonitor("session/${state.name}")
                if (state == LiveViewState.RUNNING) {
                    paramsViewModel.refreshMonitorControls()
                    if (!usbPtpManager.isConnected()) shootingViewModel.refreshStatus()
                    if (isResumed) paramsViewModel.startModeWatch()
                } else {
                    paramsViewModel.stopModeWatch()
                    cameraOverlay.value = null
                }
                if (state != LiveViewState.RUNNING) {
                    latestFrameState.value = null
                    lastOverlay = null
                }
                uiState.update {
                    it.copy(
                        focalLabel = if (state == LiveViewState.RUNNING) it.focalLabel else "— mm",
                        lvRunning = state == LiveViewState.RUNNING,
                        lvStarting = state == LiveViewState.STARTING,
                        lvError = state == LiveViewState.ERROR,
                        lvStateLabel = when (state) {
                            LiveViewState.RUNNING -> "监看中"
                            LiveViewState.STARTING -> "启动中"
                            LiveViewState.ERROR -> "重试"
                            LiveViewState.STOPPED -> "未监看"
                        },
                    )
                }
                updateModeEntryState()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.errorMessage.collect { msg ->
                if (!msg.isNullOrBlank()) NlFeedback.show(requireContext(), msg)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.latestFrame.collect { frame ->
                recordMonitor("frame", bytes = frame.data.size)
                frameDecoder?.submit(frame.data)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.cameraAfArea.collect { area ->
                if (area != null) showFocusPoint(area.centerX, area.centerY, holdMs = 1_200L)
            }
        }

        val sampler = FrameSampler(96)
        frameDecoder = LvFrameDecoder(viewLifecycleOwner.lifecycleScope) { bitmap ->
            if (viewModel.liveViewState.value != LiveViewState.RUNNING) return@LvFrameDecoder
            diagnostics.width = bitmap.width
            diagnostics.height = bitmap.height
            latestFrameState.value = bitmap.asImageBitmap()
            usbPtpManager.decodedFrame(isResumed && isVisible)
            val now = android.os.SystemClock.elapsedRealtime()
            val screen = uiState.value
            if (screen.showHistogram && isResumed && isVisible &&
                now >= nextHistogramMs && histogramJob?.isActive != true) {
                nextHistogramMs = now + HistogramSampler.INTERVAL_MS
                val generation = usbPtpManager.sessionGeneration
                histogramJob = viewLifecycleOwner.lifecycleScope.launch {
                    val bins = withContext(Dispatchers.Default) {
                        val px = sampler.sample(bitmap) ?: return@withContext null
                        HistogramSampler.sample(px, sampler.sampledWidth * sampler.sampledHeight, screen.histogramRgb)
                    } ?: return@launch
                    val current = uiState.value
                    if (generation == usbPtpManager.sessionGeneration && isVisible && isResumed &&
                        current.showHistogram && current.histogramRgb == screen.histogramRgb &&
                        viewModel.liveViewState.value == LiveViewState.RUNNING) histogramBinsState.value = bins
                }
            }
        }
        frameDecoder?.start()

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.fps.collect { updatePerf() }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.shutterSpeed.collect { p ->
                uiState.update { it.copy(shutterValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.aperture.collect { p ->
                uiState.update { it.copy(apertureValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.iso.collect { p ->
                uiState.update { it.copy(isoValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.evCompensation.collect { p ->
                uiState.update { it.copy(evValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.whiteBalance.collect { p ->
                uiState.update { it.copy(wbValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.focusMode.collect { p ->
                uiState.update { it.copy(afModeLabel = compactFocus(p.currentValue)) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(paramsViewModel.exposureProgram, paramsViewModel.exposureAccess,
                paramsViewModel.paramsLocked) { _, _, _ -> Unit }.collect { updateModeEntryState() }
        }
    }

    private fun observeShootingState() {
        viewLifecycleOwner.lifecycleScope.launch {
            shootingViewModel.shootingMessage.collect { message ->
                if (!message.isNullOrBlank()) {
                    NlFeedback.show(requireContext(), message, long = true)
                    shootingViewModel.consumeMessage()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                shootingViewModel.shootingState,
                shootingViewModel.timerCountdown,
                shootingViewModel.intervalProgress,
                shootingViewModel.bulbExposureTime,
            ) { state, countdown, progress, exposureMs ->
                val status = when (state) {
                    ShootingState.IDLE -> null
                    ShootingState.CAPTURING -> "拍摄中"
                    ShootingState.TIMER_COUNTDOWN -> "倒计时 $countdown 秒"
                    ShootingState.INTERVAL_SHOOTING -> "间隔拍摄 ${progress.completedShots}/${progress.totalShots}"
                    ShootingState.BULB_EXPOSING -> "B 门曝光 ${exposureMs / 1_000} 秒"
                    ShootingState.VIDEO_PREPARING -> "准备录制"
                    ShootingState.VIDEO_RECORDING -> "录制中"
                }
                state to status
            }.collect { (state, status) ->
                uiState.update {
                    it.copy(
                        shootingStatus = status,
                        recording = state == ShootingState.VIDEO_RECORDING,
                        bulbExposing = state == ShootingState.BULB_EXPOSING,
                    )
                }
            }
        }
    }

    private fun compactFocus(full: String): String = when {
        full.contains("AF-C") -> "AF-C"
        full.contains("AF-S") -> "AF-S"
        full.contains("MF") -> "MF"
        else -> full.ifBlank { "AF-S" }
    }
}
