package com.nikonlink.app.camera.liveview

import com.nikonlink.app.shared.ui.glass.optionButtons
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import com.nikonlink.app.camera.liveview.video.ShootingVideoInput
import com.nikonlink.app.camera.liveview.video.ShootingVideoSource
import com.nikonlink.app.camera.liveview.video.VideoFrameStats
import com.nikonlink.app.camera.liveview.video.VideoAux
import com.nikonlink.app.camera.liveview.video.MonitorLut47
import com.nikonlink.app.camera.liveview.video.MonitorChoice96
import com.nikonlink.app.camera.liveview.video.MonitorControls96
import com.nikonlink.app.camera.liveview.video.VideoOutputPolicy
import com.nikonlink.app.camera.liveview.video.VideoSurfaceHost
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.systemGesturesPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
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
import com.nikonlink.app.ui.liveview.MonitorPanel
import com.nikonlink.app.ui.liveview.MonitorDrawerBody
import com.nikonlink.app.ui.liveview.monitorShootingPanel
import com.nikonlink.app.ui.liveview.monitorLookPanel62
import com.nikonlink.app.ui.liveview.monitorVideoPanel62
import com.nikonlink.app.ui.liveview.IMPORT_LOOK62
import com.nikonlink.app.ui.liveview.VIDEO_SOURCE62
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
    private var lookRevision48=0L
    @Inject lateinit var connectionManager: ConnectionManager
    @Inject lateinit var usbPtpManager: UsbPtpManager
    @Inject lateinit var movieWifi47: com.nikonlink.app.device.ptp.PtpSessionManager
    @Inject lateinit var movieAp47: com.nikonlink.app.device.ap.ApConnectionService
    @Inject lateinit var cameraStandby: CameraStandbyController
    @Inject lateinit var eventLogger: AppEventLogger
    @Inject lateinit var intakeControl: UsbIntakeControl
    private val diagnostics = LvDiagnostics()
    private var lastOverlay: ImageBitmap? = null
    private var reportJob: Job? = null

    private val uiState = MutableStateFlow(LiveViewUiState())
    private var boundRoute95 by mutableStateOf(ShootingVideoInput.route.value)
    private var videoSource:ShootingVideoSource? by mutableStateOf(null)
    private var tabRate by mutableStateOf(0)
    private var lastVideoHost:VideoSurfaceHost?=null
    private var legacyJob:Job?=null
    private val legacyScope get()=kotlinx.coroutines.CoroutineScope(viewLifecycleOwner.lifecycleScope.coroutineContext + checkNotNull(legacyJob))
    private var customPicker:MonitorFilePicker?=null
    private var videoVisible by mutableStateOf(false)
    private var videoActive by mutableStateOf(true)
    private var videoVariant by mutableStateOf("AUTO")
    private var videoStatus by mutableStateOf<VideoFrameStats?>(null)
    private var videoIssue by mutableStateOf<String?>(null)
    private var videoZebra by mutableStateOf(false)
    private var videoWave by mutableStateOf(false)
    private var videoPeak by mutableStateOf(false)
    private var videoLook by mutableStateOf(false)
    // Successful installs and explicit resets each define a distinct frame/error lifetime.
    private var lookEpoch94 by mutableStateOf(0L)
    private var videoLut47 by mutableStateOf<MonitorLut47?>(null)
    private var monitorJpeg47:((android.graphics.Bitmap)->android.graphics.Bitmap)?=null
    private var replayDecoder47:LvFrameDecoder?=null
    private var videoWaveFilm by mutableStateOf<ImageBitmap?>(null)
    private var previousJpegDraw:ImageBitmap?=null
    private var jpegArrival=0L
    private var jpegMetrics:com.nikonlink.app.camera.liveview.video.VideoMetrics?=null
    internal fun testVideoStats()=videoStatus
    internal fun testVideoIssue()=videoIssue
    internal fun testSetMonitor(active:Boolean){videoStatus=null;videoIssue=null;videoActive=active}
    internal fun testDisplayPolicy(choice:String){videoVariant=choice}
    internal fun testGpuLook(active:Boolean){lookEpoch94++;videoLook=active}
    internal fun testVideoSource()=videoSource
    internal fun testVideoTab(){prepareForTabSwitch()}
    internal fun testVideoAuxReady()=videoWaveFilm!=null&&histogramBinsState.value.size==64&&zebraBitmap.value!=null
    internal fun testVideoAux(on:Boolean){
        uiState.update{it.copy(histogramVisible=on)}
        videoZebra=on;videoWave=on;videoPeak=on
    }
    private val latestFrameState = mutableStateOf<ImageBitmap?>(null)
    private val cameraOverlay = mutableStateOf<ImageBitmap?>(null)
    private var missingOsdSession: Int? = null
    private val requestOsd = MutableStateFlow(false)
    private val histogramBinsState = mutableStateOf(FloatArray(0))
    private val zebraBitmap = mutableStateOf<ImageBitmap?>(null)
    private var manualOsdSession: Int? = null
    private var histogramJob: Job? = null
    private var nextHistogramMs = 0L

    private var frameDecoder: LvFrameDecoder? = null
    private var focusClearJob: Job? = null
    private var tapNumber = 0
    private var focusIntent=FocusIntent.MOVE_AND_DRIVE
    private var focusActionJob:Job?=null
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

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(requireContext().packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
            customPicker=MonitorFilePicker(this, ::pickerSession62)
    }
    private var choice60 by mutableStateOf<ShootingChoice60?>(null)
    private var panel62 by mutableStateOf<MonitorRequest62?>(null)

    // File selection resumes through ActivityResult; only the in-app drawer requires RESUMED.
    private fun pickerSession62() =
        if (settings.usbIntakeOnly || covered59) null else PickerSession62(
            settings.usbIntakeEpoch45.value, usbPtpManager.sessionGeneration, movieChannel47()
        )

    private fun panelOrigin62(): MonitorOrigin62? {
        if (!isResumed || isHidden || !isAdded || choice60 != null) return null
        val route = ShootingVideoInput.route.value
        if (route !== boundRoute95 || route.source !== videoSource) return null
        return MonitorOrigin62(view ?: return null, route, pickerSession62() ?: return null)
    }

    private fun showPanel62(panel: MonitorPanel, action: (Int) -> Unit) {
        if (panel62 != null) return
        panel62 = MonitorRequest62(panel, panelOrigin62() ?: return, action)
    }

    private fun finishPanel62(entry: MonitorRequest62, id: Int?) {
        if (entry !== panel62) return
        panel62 = null
        entry.finish(if (id == null) null else panelOrigin62(), id)
    }

    private fun cameraBusy62(): Boolean {
        val movie = shootingViewModel.moviePresentation.value
        return shootingViewModel.hasActiveSchedule || shootingViewModel.shootingState.value != ShootingState.IDLE ||
            movie.busy || movie.offersStop || movie.actualRecording
    }


    private fun captureChoice60(): ShootingChoice60? {
        if (!isResumed || isHidden || covered59) return null
        val owner = viewLifecycleOwnerLiveData.value ?: return null
        val route = ShootingVideoInput.route.value
        if (!settings.usbIntakeOnly && (boundRoute95 !== route || videoSource != null)) return null
        return ShootingChoice60(settings.usbIntakeOnly, settings.usbIntakeEpoch45.value,
            usbPtpManager.sessionGeneration, movieChannel47(), owner, route)
    }

    private fun showChoice60() {
        if (choice60 == null) choice60 = captureChoice60()
    }

    private fun commitChoice60(request: ShootingChoice60, target: Boolean) {
        if (choice60 !== request) return
        choice60 = null
        if (!request.accepts(captureChoice60(), target)) {
            if (isResumed && !isHidden && !covered59)
                NlFeedback.show(requireContext(), "连接或联机方式已变化，请重新选择")
            return
        }
        intakeControl.setEnabled(target)?.let { NlFeedback.show(requireContext(), it) }
    }

    private fun navigate60(tab: Int) {
        val host = activity
        when {
            host is MainActivity && tab == MainActivity.TAB_HOME -> host.showConnection()
            host is MainActivity -> host.switchToTab(tab)
            host is LiveViewActivity -> host.selectTab(tab)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        boundRoute95=ShootingVideoInput.route.value
        videoSource=boundRoute95.source
        videoActive=true;videoStatus=null;videoIssue=null;previousJpegDraw=null;jpegMetrics=null
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme(darkTheme = true) {
                    val state by uiState.collectAsStateWithLifecycle()
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isLandscape = maxWidth > maxHeight
                        val layout=Modifier.fillMaxSize().then(
                            if (isLandscape || activity !is MainActivity) Modifier.displayCutoutPadding().systemGesturesPadding() else Modifier)
                        val source=videoSource
                        val intake by settings.usbIntakeOnlyFlow.collectAsStateWithLifecycle()
                        if(intake) {
                            val status by transfers.usbIntakeStatus.collectAsStateWithLifecycle()
                            val notice by transfers.usbIntakeNotice.collectAsStateWithLifecycle()
                            val uncertainStop by usbPtpManager.unconfirmedStop.collectAsStateWithLifecycle()
                            val task by transfers.transferState.collectAsStateWithLifecycle()
                            val queue by transfers.queue.collectAsStateWithLifecycle()
                            val link58 by usbPtpManager.usbState.collectAsStateWithLifecycle()
                            val usbSession58 = transfers.albumUsbGeneration()
                            val sessionQueue58 = androidx.compose.runtime.remember(queue, link58, usbSession58) {
                                com.nikonlink.app.currentUsbIntake58(queue, link58, usbSession58)
                            }
                            val config by studio.autoStudio.collectAsStateWithLifecycle()
                            val finish by studio.status.collectAsStateWithLifecycle()
                            val previous by androidx.compose.runtime.remember(studio) { studio.latestAutomatic }
                                .collectAsStateWithLifecycle(initialValue=null)
                            com.nikonlink.app.ui.liveview.UsbIntakeScreen(
                                layout, status, notice, uncertainStop==usbPtpManager.sessionGeneration &&
                                    usbPtpManager.isConnected(), task, sessionQueue58, config, finish,
                                com.nikonlink.app.camera.gallery.AutoOutput.mode(settings.captureFormat),previous!=null,
                                onFull = { studio.configureAuto(config.copy(
                                    delivery=com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.FULL)) },
                                onAuto = { studio.configureAuto(config.copy(enabled=it)) },
                                onReturn = ::showChoice60,
                                onNavigate = ::navigate60
                            )
                        } else if(source!=null)androidx.compose.runtime.key(boundRoute95){
                            VideoShootingView(state,source,isLandscape,layout)
                        } else ShootingView(state,isLandscape,layout)
                        if (!intake) panel62?.let { entry ->
                            androidx.compose.runtime.key(entry) {
                                val cancel = { finishPanel62(entry, null) }
                                com.nikonlink.app.ui.component.FieldSettingsDrawer(
                                    onDismissRequest = cancel, maxWidth = 560.dp, scrollContent = false
                                ) { finish ->
                                    MonitorDrawerBody(entry.panel, finish, cancel) { finishPanel62(entry, it) }
                                }
                            }
                        }
                        choice60?.let { request ->
                            androidx.compose.runtime.key(request) {
                                com.nikonlink.app.ui.liveview.ShootingChoiceSheet60(
                                    intake = request.intake,
                                    close = { if (choice60 === request) choice60 = null },
                                    submit = { commitChoice60(request, it) }
                                )
                            }
                        }
                        if(!intake)com.nikonlink.app.ui.processing.CaptureBadge47(
                            Modifier.align(androidx.compose.ui.Alignment.TopCenter).displayCutoutPadding()
                                .statusBarsPadding().padding(top=46.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun ShootingView(state: LiveViewUiState, isLandscape: Boolean, modifier: Modifier) {
        val delivery by studio.autoStudio.collectAsStateWithLifecycle()
        LiveViewScreen(
            state = state,
            autoEnabled60 = delivery.enabled,
            onLink60 = ::showChoice60,
            isLandscape = isLandscape,
            locked = (activity as? MainActivity)?.shootingLocked?.value ?: false,
            onLock = { (activity as? MainActivity)?.toggleShootingLock() },
            onVideo = ::toggleVideoMode,
            frameProvider = { latestFrameState.value },
            onFrameDrawn = {
                if (isResumed && isVisible && usbPtpManager.previewActive) {
                    com.nikonlink.app.camera.gallery.studio.finish.ExportPressure.monitorDrawn()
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
            zebraProvider={zebraBitmap.value},
            onViewportZoom={z->
                uiState.update{it.copy(zoom=z,zoomLabel=String.format(java.util.Locale.ROOT,"%.1f×",z))}
                updateDecodeTargetSize()
            },
            onViewportSizeChanged = { w, h ->
                viewportW = w
                viewportH = h
                updateDecodeTargetSize()
            },
            onTapFocus = { nx,ny -> runFocus(focusIntent,nx,ny) },
            onFocusActions = ::chooseFocusAction,
            onClose = { closeParameterSheet() },
            connectionLabel = (activity as? MainActivity)?.connectionLabel?.value
                ?: if (movieChannel47() != null) "已连接" else "连接设备",
            onNavigate = ::navigate60,
            onClickMode = ::showModePicker,
            onClickAfMode = { showVerifiedChoice(com.nikonlink.app.camera.params.MonitorCameraChoice.FOCUS) },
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

    internal fun coverMonitorPicker62() {
        panel62 = null
        customPicker?.covered62()
        cancelLookRequest94()
    }

    override fun onHiddenChanged(hidden:Boolean){
        super.onHiddenChanged(hidden)
        if(hidden) { coverMonitorPicker62(); choice60 = null }
        if(videoSource!=null){if(!hidden)tabRate=0;videoVisible=!settings.usbIntakeOnly&&!hidden&&isResumed}
    }

    @Composable
    private fun VideoShootingView(state:LiveViewUiState,src:ShootingVideoSource,landscape:Boolean,modifier:Modifier) {
        val view=LocalView.current
        val capabilities=view.display?.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
        val route95=boundRoute95
        fun current95()=route95===boundRoute95&&route95===ShootingVideoInput.route.value&&
            videoSource===src&&videoVisible&&videoActive&&!settings.usbIntakeOnly&&isResumed&&!isHidden
        val hlg=capabilities.any{it==android.view.Display.HdrCapabilities.HDR_TYPE_HLG}
        val pq=capabilities.any{it==android.view.Display.HdrCapabilities.HDR_TYPE_HDR10||
            it==android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS}
        fun options96()=videoStatus.let { current ->
            MonitorControls96.resolve(src,videoVariant,hlg,pq,current?.output,current?.backend,
                current?.framesRendered?:0L)
        }
        val controls=options96()
        val hdr=controls.hdr
        val oldJpeg=src is ShootingVideoSource.JpegCycle
        val assist=controls.assist
        val canLook=controls.lut
        if(src is ShootingVideoSource.JpegCycle)LaunchedEffect(src,videoVisible,videoActive){
            if(!videoVisible||!videoActive)return@LaunchedEffect
            replayExistingJpeg(src)
        }
        val delivery by studio.autoStudio.collectAsStateWithLifecycle()
        val stats=videoStatus
        val problem=videoIssue
        val unavailable={NlFeedback.show(requireContext(),"仅监看：未协商相机控制")}
        val title=if(!videoActive)"未监看" else if(problem!=null)problem else if((stats?.framesRendered?:0)>0)"监看中" else "视频连接中"
        LiveViewScreen(state=state.copy(lvRunning=videoActive&&problem==null,lvStarting=videoActive&&stats==null&&problem==null,
            lvError=videoActive&&problem!=null,lvStateLabel=title,usbRecovery=null,usbPending=false,
            lookName=state.lookName?.takeIf{oldJpeg||canLook&&videoLook},
            monitorLook96=oldJpeg||canLook,
            monitorHistogram96=oldJpeg||assist,
            monitorOptions96=controls.choices.isNotEmpty()||customPicker!=null,
            perfText=if(stats==null)src.description else
                src.description+" · "+stats.backend+" · "+if(stats.hardware)"硬件" else "非硬件/未知",
            histogramVisible=(oldJpeg||assist)&&state.histogramVisible,histogramRgb=oldJpeg,
            zebraIre=if(assist&&(videoZebra||videoPeak))90 else null,cameraOsd=false),
            isLandscape=landscape,locked=false,onLock={},onVideo=unavailable,
            frameProvider={if(oldJpeg)latestFrameState.value else null},onFrameDrawn={
                if(oldJpeg&&current95()){
                    val im=latestFrameState.value
                    if(im!=null&&im!==previousJpegDraw){
                        previousJpegDraw=im
                        jpegMetrics?.presented(jpegArrival,System.nanoTime())
                        com.nikonlink.app.camera.gallery.studio.finish.ExportPressure.monitorDrawn()
                    }
                }
            },osdProvider={null},
            onToggleCameraOsd=unavailable,onToggleAppOsd={uiState.update{it.copy(appOsd=!it.appOsd)}},
            histogramProvider={histogramBinsState.value},onViewportSizeChanged={_,_->},onTapFocus={_,_->unavailable()},
            zebraProvider={if(assist&&(videoZebra||videoPeak))zebraBitmap.value else null},
            onViewportZoom={z->uiState.update{it.copy(zoom=z,zoomLabel=z.toString()+"×")}},
            onClose={activity?.finish()},onClickMode=unavailable,onClickAfMode=unavailable,
            onToggleLiveView={cancelLookRequest94();if(videoIssue!=null){videoActive=false;videoIssue=null;view.post{
                if(route95===boundRoute95&&route95===ShootingVideoInput.route.value&&!settings.usbIntakeOnly)videoActive=true
            }}
                else {videoActive=!videoActive;videoIssue=null}},
            onReport={NlFeedback.show(requireContext(),stats?.let { it.source+" / "+it.output+" / "+it.framesRendered+" 帧 / 丢 "+(it.rejected+it.missing) } ?: title)},
            onSaveUsbDiagnostics={NlFeedback.show(requireContext(),"视频输入与原厂 USB 控制分开")},
            onClickRotate={uiState.update{it.copy(previewTurns=(it.previewTurns+1)%4)}},
            onClickParam={unavailable()},onSelectSheetOption={},onManualParamInput={},onDismissSheet={},
            onToggleGrid={uiState.update{it.copy(grid=if(it.grid==GuideGrid.OFF)
                GuideGrid.THIRDS else GuideGrid.OFF)}},
            onGridOptions={uiState.update{it.copy(grid=GuideGrid.THIRDS)}},
            onFps={NlFeedback.show(requireContext(),"帧率由源描述符确定，离页停止取流")},
            onLook={if(oldJpeg||canLook)chooseLook() else NlFeedback.show(requireContext(),"监看 LUT 仅支持 JPEG 和已确认 SDR 的解码视频，直出或未知信号不套用")},
            onToggleSafeArea={uiState.update{it.copy(safeAreaVisible=!it.safeAreaVisible)}},
            onToggleHistogram={if(oldJpeg||assist)uiState.update{it.copy(histogramVisible=!it.histogramVisible)} else NlFeedback.show(requireContext(),"视频直出不读取整图")},
            onCycleHistogram={},onCycleZoom={uiState.update{
                val z=if(it.zoom>=4.5f)1f else if(it.zoom<1.5f)2f else 5f; it.copy(zoom=z,zoomLabel=z.toString()+"×")
            }},
            onToggleControls={uiState.update{it.copy(controlsVisible=!it.controlsVisible)}},
            onClickShootingOptions={
                val choices=controls.choices
                fun validMenu96()=route95===boundRoute95&&route95===ShootingVideoInput.route.value&&
                    isResumed&&!isHidden&&!settings.usbIntakeOnly
                if(validMenu96()){
                    if (choices.isEmpty()) customPicker?.menu()
                    else showPanel62(monitorVideoPanel62(choices.map { it.label }, customPicker != null)) { id ->
                        if (!validMenu96()) return@showPanel62
                        if (id == VIDEO_SOURCE62) {
                            customPicker?.menu()
                            return@showPanel62
                        }
                        val option = choices.getOrNull(id) ?: return@showPanel62
                        if (option !in options96().choices) return@showPanel62
                        when(option){
                            MonitorChoice96.AUTO,MonitorChoice96.SDR->videoVariant=option.name
                            MonitorChoice96.SOURCE_WAVE,MonitorChoice96.VIDEO_WAVE->videoWave=!videoWave
                            MonitorChoice96.ZEBRA->videoZebra=!videoZebra
                            MonitorChoice96.PEAK->videoPeak=!videoPeak
                            MonitorChoice96.LUT->chooseLook()
                        }
                    }
                }
            },
            onClickShutter=unavailable, modifier=modifier, connectionLabel="仅视频 · 无相机控制",
            onNavigate = ::navigate60, autoEnabled60 = delivery.enabled, videoOnly60 = true,
            videoSize=if(oldJpeg)null else IntSize(src.size.first,src.size.second),
            sourceWaveform=if(assist&&videoWave)videoWaveFilm else null,
            videoLayer=if(oldJpeg)null else {placement->
                AndroidView(factory={ctx->VideoSurfaceHost(ctx).also{host->
                    host.acceptsLook95={epoch->current95()&&epoch==lookEpoch94}
                }},modifier=Modifier.fillMaxSize(),update={host->
                    lastVideoHost=host
                    host.update(src,videoVisible&&videoActive,VideoOutputPolicy(hdr),placement,
                        if(assist)VideoAux(state.histogramVisible,videoWave,if(videoZebra)90 else null,videoPeak,videoLook&&canLook,videoLut47?.takeIf { canLook&&videoLook },lookEpoch94)else VideoAux(lookEpoch94=lookEpoch94),tabRate,
                        auxResult@{ data ->
                            if(!current95())return@auxResult
                            data.bins?.let{ histogramBinsState.value=it }
                            zebraBitmap.value=data.overlay?.let{ android.graphics.Bitmap.createBitmap(
                                it,data.width,data.height,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
                            videoWaveFilm=data.waveform?.let{android.graphics.Bitmap.createBitmap(
                                it,data.width,64,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()}
                        }){m,issue->
                        if(current95()){
                            applyVideoStatus94(m)
                            if(issue!=null)videoIssue=issue
                        }
                    }
                })
            },
        )
    }

    private suspend fun replayExistingJpeg(src:ShootingVideoSource.JpegCycle)=kotlinx.coroutines.coroutineScope {
        val route95=boundRoute95
        val metrics=com.nikonlink.app.camera.liveview.video.VideoMetrics(src.description)
        fun current95()=jpegMetrics===metrics&&route95===boundRoute95&&route95===ShootingVideoInput.route.value&&
            videoSource===src&&videoVisible&&videoActive&&!settings.usbIntakeOnly
        metrics.backend="LvFrameDecoder · Bitmap · Canvas";metrics.output="SDR"
        jpegMetrics=metrics
        try{
            val frames=withContext(Dispatchers.IO){
                check(src.path.length() in 4..(128L*1024*1024)){"Invalid JPEG replay file size"}
                java.io.DataInputStream(src.path.inputStream().buffered()).use { input ->
                    var consumed=0L
                    val res=ArrayList<ByteArray>()
                    while(consumed<src.path.length()){
                        val n=input.readInt()
                        check(n in 4..(2*1024*1024)&&res.size<600){"JPEG replay sample exceeds budget"}
                        val b=ByteArray(n);input.readFully(b)
                        check(b[0]==0xff.toByte()&&b[1]==0xd8.toByte()){"Bad JPEG sample"}
                        res+=b;consumed+=4+n
                    }
                    res
                }
            }
            check(frames.isNotEmpty())
            val sampler=FrameSampler(96)
            var lastSample=0L
            val d=LvFrameDecoder(this){b->
                if(!current95())return@LvFrameDecoder
                val epoch=lookEpoch94
                latestFrameState.value=b.asImageBitmap()
                val now=android.os.SystemClock.elapsedRealtime()
                if(uiState.value.showHistogram&&now-lastSample>=300){
                    lastSample=now
                    launch(Dispatchers.Default) {
                        val pixels=sampler.sample(b) ?: return@launch
                        val bins=HistogramSampler.sample(pixels,sampler.sampledWidth*sampler.sampledHeight,true)
                        withContext(Dispatchers.Main){if(current95()&&epoch==lookEpoch94)histogramBinsState.value=bins}
                    }
                }
            }
            replayDecoder47=d
            d.transform=monitorJpeg47
            d.onTimedDelivery={if(current95())jpegArrival=it}
            d.start()
            var i=0;var next=System.nanoTime();var reportAt=0L
            try{
                while(isActive&&current95()){
                    val f=frames[i%frames.size];i++
                    metrics.bytes.addAndGet(f.size.toLong());metrics.offered.incrementAndGet();d.enqueue(f,System.nanoTime())
                    val now=System.nanoTime()
                    if(now-reportAt>=300_000_000){
                        reportAt=now
                        metrics.decoded.set(d.diagnosticDelivered().toLong())
                        metrics.phase="jpeg-canvas"
                        metrics.rejected.set((metrics.offered.get()-d.diagnosticDelivered()-2).coerceAtLeast(0))
                        videoStatus=metrics.read()
                    }
                    next+=1_000_000_000L/src.fps
                    if(now-next>250_000_000L)next=now
                    delay(maxOf(1L,(next-System.nanoTime())/1_000_000L))
                }
            }finally{if(replayDecoder47===d)replayDecoder47=null;d.stop()}
        }catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;if(current95())videoIssue=e.message}
        finally{if(jpegMetrics===metrics){
            jpegMetrics=null
            if(videoSource===src){latestFrameState.value=null;previousJpegDraw=null}
        }}
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Keep the USB event collector outside the monitor lifecycle. A cold launch
        // in intake mode must not even briefly send StartLiveView or request OSD.
        if(!settings.usbIntakeOnly && videoSource==null)startLegacy()
        viewLifecycleOwner.lifecycleScope.launch {
            var receiving = settings.usbIntakeOnly
            combine(ShootingVideoInput.route,settings.usbIntakeOnlyFlow) { route, intake ->
                route to intake
            }.collect { (route, intake) ->
                if(route!==ShootingVideoInput.route.value||intake!=settings.usbIntakeOnly)return@collect
                val selected=route.source
                if(intake) {
                    panel62 = null
                    receiving=true
                    clearMonitorLook47()
                    resumeAfterHandoff=false
                    videoVisible=false
                    if(legacyJob!=null)stopLegacy()
                    viewModel.endTabGracePeriod()
                    requestOsd.value=false
                    return@collect
                }
                if(!receiving && boundRoute95===route && videoSource===selected &&
                    (selected!=null || legacyJob!=null))return@collect
                if(receiving)pausedByUser=false
                panel62 = null
                clearMonitorLook47()
                receiving=false
                if(legacyJob!=null)stopLegacy()
                videoStatus=null;videoIssue=null;videoActive=true
                latestFrameState.value=null;previousJpegDraw=null;jpegMetrics=null
                histogramBinsState.value=FloatArray(0);zebraBitmap.value=null;videoWaveFilm=null
                boundRoute95=route
                videoSource=selected
                if(selected==null){
                    startLegacy()
                    if(isResumed)resumeLegacy()
                }else videoVisible=isResumed&&!isHidden
            }
        }
    }

    // Keep an already active stream visible behind Settings, but do not start a new one
    // until the user is back on the camera page. Avoid replaying a stale USB generation.
    private val covered59 get() = (activity as? MainActivity)?.settingsVisible == true
    private var deferredStart59 = false
    private var deferredResume59 = false

    internal fun onSettingsClosed59() {
        if (!isResumed || isHidden || covered59 || videoSource != null || settings.usbIntakeOnly) return
        if (legacyJob == null) {
            startLegacy()
            resumeLegacy()
        } else if (deferredResume59) {
            resumeLegacy()
        } else if (deferredStart59) {
            deferredStart59 = false
            if (!pausedByUser && !usbPtpManager.handedOff && usbPtpManager.isConnected()) {
                viewModel.startLiveView(usbPtpManager.sessionGeneration)
            }
        }
    }

    private fun startLegacy(){
        if(covered59 || settings.usbIntakeOnly || legacyJob!=null)return
        deferredStart59 = false
        legacyJob=kotlinx.coroutines.SupervisorJob(viewLifecycleOwner.lifecycleScope.coroutineContext[Job])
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
        legacyScope.launch {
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
                if (covered59) {
                    deferredStart59 = online
                    return@collectLatest
                }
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
        if(settings.usbIntakeOnly)return
        if(videoSource!=null){tabRate=0;videoVisible=!isHidden;return}
        if (covered59) { deferredResume59 = true; return }
        if (legacyJob == null) startLegacy()
        resumeLegacy()
    }
    private fun resumeLegacy(){
        if(covered59 || settings.usbIntakeOnly || legacyJob==null)return
        deferredStart59 = false
        deferredResume59 = false
        cameraStandby.setMonitorVisible(!pausedByUser && !usbPtpManager.handedOff)
        if (resumeAfterHandoff && usbPtpManager.isConnected() && !usbPtpManager.handedOff) {
            resumeAfterHandoff = false
            pausedByUser = false
            cameraStandby.setMonitorVisible(true)
            viewModel.startLiveView(usbPtpManager.sessionGeneration)
        }
        updatePerf()
        shootingViewModel.refreshMoviePresentation()
        if (viewModel.liveViewState.value == LiveViewState.RUNNING) paramsViewModel.startModeWatch()
        // 回到本页（含从待机/其它页面返回）：会话死在 ERROR 时自动恢复取景。
        if (!pausedByUser && !usbPtpManager.handedOff) viewModel.resumeIfNeeded()
        focalJob?.cancel()
        focalJob = legacyScope.launch {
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
        panel62 = null
        choice60 = null
        cancelLookRequest94()
        if(videoSource!=null){videoVisible=false;super.onPause();return}
        focusActionJob?.cancel();viewModel.cancelFocusRequests();viewModel.stopFocusStep();tapNumber++
        focalJob?.cancel()
        cameraStandby.setMonitorVisible(false)
        paramsViewModel.stopModeWatch()
        super.onPause()
    }

    fun prepareForTabSwitch() {
        if(settings.usbIntakeOnly)return
        if(videoSource!=null){
            tabRate=if(settings.liveViewFps==15)3 else 5
            lastVideoHost?.prepareForTab(tabRate)
            videoVisible=false;return
        }
        viewModel.stopFocusStep()
        if (!pausedByUser) viewModel.keepWarmForTabSwitch()
    }

    fun setAppBackground(background: Boolean) {
        if(videoSource!=null){if(background)tabRate=0;videoVisible=!background&&isResumed&&!isHidden;return}
        if (isAdded && isHidden) viewModel.setAppBackground(background)
    }

    override fun onDestroyView() {
        coverMonitorPicker62()
        choice60 = null
        clearMonitorLook47()
        videoVisible=false;lastVideoHost=null
        if(legacyJob!=null)stopLegacy()
        super.onDestroyView()
    }

    private fun stopLegacy(){
        deferredResume59 = false
        deferredStart59 = false
        legacyJob?.cancel();legacyJob=null
        focalJob?.cancel();focusActionJob?.cancel();paramsViewModel.stopModeWatch()
        cameraStandby.setMonitorVisible(false)
        viewModel.cancelFocusRequests();viewModel.stopFocusStep()
        viewModel.endTabGracePeriod()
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
    }

    /**
     * 相机断电待机（任务 3）：本页在用户眼前时，进入待机就把纯黑待机页盖上来；
     * 待机结束（相机回来 / 用户点屏）立刻恢复取景。
     */
    private fun observeStandby() {
        var lastPhase = CameraStandbyController.Phase.IDLE
        legacyScope.launch {
            cameraStandby.state.collect { st ->
                val prev = lastPhase
                lastPhase = st.phase
                if (st.phase == CameraStandbyController.Phase.IDLE) {
                    if (!pausedByUser && prev != CameraStandbyController.Phase.IDLE && usbPtpManager.isConnected()) {
                        if (covered59) deferredStart59 = true else viewModel.startLiveView()
                    }
                } else if (isResumed && !covered59) {
                    StandbyActivity.showFor(requireActivity())
                }
            }
        }
        legacyScope.launch {
            cameraStandby.recovered.collect {
                if (!pausedByUser && usbPtpManager.isConnected()) {
                    if (covered59) deferredStart59 = true else viewModel.startLiveView()
                }
            }
        }
    }

    private fun observeCameraOsd() {
        legacyScope.launch {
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

    private fun applyVideoStatus94(m:VideoFrameStats){
        val failure=m.failedLook94
        videoStatus=if(failure==null)m else m.copy(
            output=m.output.substringBefore("; GPU 效果不可用"),failedLook94=null)
        if(videoLook&&failure==lookEpoch94){
            // A new choice may be loading while the previously displayed one fails.
            releaseAppliedLook94()
            NlFeedback.show(requireContext(),"GPU 效果不可用，已关闭监看滤镜")
        }
    }

    private fun cancelLookRequest94(){
        lookRevision48++
        filterJob?.cancel()
        filterJob=null
    }

    private fun clearMonitorLook47(){
        cancelLookRequest94()
        releaseAppliedLook94()
    }

    private fun releaseAppliedLook94(){
        lookEpoch94++
        videoLut47=null
        videoLook=false
        monitorJpeg47=null
        frameDecoder?.transform=null
        replayDecoder47?.transform=null
        uiState.update { it.copy(lookName=null) }
    }

    private fun chooseLook() {
        val origin62 = panelOrigin62() ?: return
        val source47=videoSource
        val route95=boundRoute95
        val usb95=if(source47==null)usbPtpManager.sessionGeneration else null
        val prompt=lookRevision48
        fun current(token:Long)=token==lookRevision48&&origin62.matches(panelOrigin62())&&source47===videoSource&&
            route95===boundRoute95&&route95===ShootingVideoInput.route.value&&
            (usb95==null||usb95==usbPtpManager.sessionGeneration)&&
            source47===ShootingVideoInput.source()&&!settings.usbIntakeOnly&&isResumed&&!isHidden
        val encoded=source47!=null&&source47 !is ShootingVideoSource.JpegCycle
        val choices=MonitorLooks47.available(studio,encoded)
        showPanel62(monitorLookPanel62(encoded, choices.map { it.name })) { index ->
                if (!current(prompt)) return@showPanel62
                if (index == IMPORT_LOOK62) {
                    navigate60(MainActivity.TAB_PROCESSING)
                    return@showPanel62
                }
                if (index == 0) { clearMonitorLook47(); return@showPanel62 }
                val selection=++lookRevision48
                val entry=choices.getOrNull(index-1)
                filterJob?.cancel()
                filterJob=viewLifecycleOwner.lifecycleScope.launch {
                    try{
                        val gpu=if(encoded&&entry!=null)withContext(Dispatchers.IO){MonitorLooks47.cube(entry.color)}else null
                        val jpeg=if(!encoded&&entry!=null)withContext(Dispatchers.IO){MonitorLooks47.jpeg(entry.color)}else null
                        if(!isActive||!current(selection))return@launch
                        if(entry!=null&&entry !in MonitorLooks47.available(studio,encoded)){
                            NlFeedback.show(requireContext(),"滤镜已更改，请重新选择")
                            return@launch
                        }
                        if(encoded){
                            val measured=videoStatus
                            if(!MonitorLut47.allowed(measured?.output,measured?.framesRendered?:0,false,false)){
                                NlFeedback.show(requireContext(),"当前信号不支持 SDR 监看 LUT")
                                return@launch
                            }
                            lookEpoch94++
                            videoLut47=gpu
                            videoLook=true
                        }else{
                            lookEpoch94++
                            monitorJpeg47=jpeg
                            frameDecoder?.transform=jpeg
                            replayDecoder47?.transform=jpeg
                        }
                        val name=entry?.name?.substringBefore('\n')?:"暖调示例"
                        uiState.update{it.copy(lookName=name)}
                        NlFeedback.show(requireContext(),MonitorLooks47.notice95(studio,entry?.color),true)
                    }catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch(_:OutOfMemoryError){if(isActive&&current(selection))NlFeedback.show(requireContext(),"内存不足，监看滤镜未切换")}
                    catch(e:Exception){if(isActive&&current(selection))NlFeedback.show(requireContext(),e.message?:"无法载入监看滤镜")}
                }
        }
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
        val zoom = uiState.value.zoom.coerceAtLeast(1f)
        frameDecoder?.setTargetSize((viewportW * zoom).toInt(), (viewportH * zoom).toInt())
    }

    private fun triggerShutter() {
        if(settings.usbIntakeOnly)return
        val movie=shootingViewModel.moviePresentation.value
        if (!movie.offersStop && shootingViewModel.hasActiveSchedule &&
            shootingViewModel.shootingState.value != ShootingState.BULB_EXPOSING) {
            NlFeedback.show(requireContext(), "请先结束定时或间隔拍摄")
            return
        }
        if(videoMode||movie.offersStop||movie.actualRecording){
            if(!movie.busy)confirmMovieAction(stop=movie.offersStop)
            else NlFeedback.show(requireContext(),movie.status())
            return
        }
        when (shootingViewModel.shootingState.value) {
            ShootingState.BULB_EXPOSING -> return shootingViewModel.bulbStop()
            ShootingState.VIDEO_RECORDING -> return
            ShootingState.IDLE -> Unit
            else -> return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            uiState.update { it.copy(flashActive = true) }
            delay(100)
            uiState.update { it.copy(flashActive = false) }
        }
        shootingViewModel.capture()
    }

    private fun movieChannel47(): MovieConfirm47? {
        // AP reuses its engine across reconnects. Only the Connected instance is per connection.
        val state = movieAp47.client.state.value as? com.camerakit.api.CameraState.Connected
        return MovieConfirm47.capture(
            usb = usbPtpManager.sessionGeneration.toLong().takeIf { usbPtpManager.isConnected() },
            apConnected = state != null,
            ap = state?.takeIf { movieAp47.session() != null },
            wifi = movieWifi47.connectGeneration.toLong().takeIf { movieWifi47.isConnected() }
        )
    }

    private fun confirmMovieAction(stop:Boolean) {
        val owner = viewLifecycleOwner
        val channel = movieChannel47() ?: return
        val before=shootingViewModel.shootingState.value
        val movieBefore=shootingViewModel.moviePresentation.value
        NlGlass.dialog(requireContext()).setTitle(if(stop)"停止机身内录？" else "开始机身内录？")
            .setMessage("当前通道未提供可靠的机身录制回读，请先看机身状态。手机不会接收内录文件。")
            .setNegativeButton("取消",null)
            .setPositiveButton(if(stop)"停止录像" else "开始录像") { _,_ ->
                if (settings.usbIntakeOnly || !isResumed || viewLifecycleOwnerLiveData.value !== owner ||
                    (!stop && shootingViewModel.hasActiveSchedule) ||
                    !channel.matches(movieChannel47()) || before != shootingViewModel.shootingState.value ||
                    movieBefore != shootingViewModel.moviePresentation.value) return@setPositiveButton
                if(stop)shootingViewModel.stopVideo() else shootingViewModel.startVideo()
            }.show()
    }

    private fun toggleVideoMode() {
        if (shootingViewModel.hasActiveSchedule) {
            NlFeedback.show(requireContext(), "请先结束定时或间隔拍摄")
            return
        }
        if(shootingViewModel.shootingState.value!=ShootingState.IDLE) {
            NlFeedback.show(requireContext(),"切换界面不会停止机身内录。请使用显式停录操作或机身按键。")
            return
        }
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
                    fun busy() = transfers.hasPendingTransfers() || shootingViewModel.hasActiveSchedule ||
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

    private fun shootingPanel62() = monitorShootingPanel(
        videoMode, settings.chartPlacementLabel, customPicker != null,
        connected = movieChannel47() != null,
        busy = cameraBusy62(),
        activeId = when {
            shootingViewModel.monitorInterval != null -> 2
            shootingViewModel.monitorTimer != null -> 1
            shootingViewModel.shootingState.value == ShootingState.BULB_EXPOSING -> 3
            else -> null
        },
        usb = usbPtpManager.isConnected()
    )

    private fun showShootingOptions() {
        val timer = shootingViewModel.monitorTimer
        val interval = shootingViewModel.monitorInterval
        val prior = shootingViewModel.shootingState.value
        val priorVideo = videoMode
        showPanel62(shootingPanel62()) { which ->
            if (timer !== shootingViewModel.monitorTimer || interval !== shootingViewModel.monitorInterval ||
                priorVideo != videoMode || (prior != shootingViewModel.shootingState.value && !(which == 2 && interval != null)) ||
                !shootingPanel62().allows(which)) {
                NlFeedback.show(requireContext(), "拍摄状态已变化，请重新选择")
                return@showPanel62
            }
            when (which) {
                0 -> toggleVideoMode()
                1 -> if (timer != null) shootingViewModel.cancelTimer() else showTimerOptions()
                2 -> if (interval != null) shootingViewModel.cancelInterval() else showIntervalOptions()
                3 -> showBulbOptions()
                4 -> showDisplayModeOptions()
                5 -> {
                    paramsViewModel.readAll()
                    NlFeedback.show(requireContext(), "正在重新读取机身参数")
                }
                6 -> handOffCamera()
                7 -> showHistogramPosition()
                8 -> showExposureReadback()
                9 -> showRecordingInfo()
                10 -> showViewportTools()
                11 -> showFocusSteps()
                12 -> showChoice60()
                13 -> customPicker?.menu()
            }
        }
    }

    private fun showFocusSteps() {
        val actions=FocusStep.entries
        val dlg=NlGlass.dialog(requireContext()).setTitle("对焦微调")
        if(!viewModel.focusStepAvailable()){
            dlg.setMessage(actions.joinToString("、"){it.title}+
                "暂不可用。当前通道还没有经核实的方向、步幅、镜头/模式和完成回执，没有发送命令。")
        } else {
            dlg.setItems(actions.map{it.title}.toTypedArray()){_,index->
                viewLifecycleOwner.lifecycleScope.launch {
                    if(!isResumed)return@launch
                    val result=viewModel.requestFocusStep(actions[index])
                    if(isResumed) NlFeedback.show(requireContext(),when(result){
                        FocusStepReply.COMPLETED -> "机身确认步进完成"
                        FocusStepReply.ACKNOWLEDGED -> "请求已接受，镜头移动未确认"
                        FocusStepReply.TIMED_OUT -> "未确认步进，未重发"
                        else -> "未完成步进"
                    })
                }
            }
        }
        dlg.setNegativeButton("关闭",null).show()
    }

    private fun showExposureReadback() {
        val s=uiState.value
        NlGlass.dialog(requireContext()).setTitle("机身参数与当前能力")
            .setMessage("当前 ISO："+s.isoValue+"\n自动 ISO 上限与 M 档 Auto ISO：无独立回读\n"+
                "视频独立白平衡 / A0–A2 / 色温 / G–M：无可靠数据\n优化校准、D-Lighting、减震与录音：未接入机身能力")
            .setPositiveButton("机身白平衡"){_,_->showVerifiedChoice(com.nikonlink.app.camera.params.MonitorCameraChoice.WHITE_BALANCE)}
            .setNeutralButton("机身测光"){_,_->showVerifiedChoice(com.nikonlink.app.camera.params.MonitorCameraChoice.METER)}
            .setNegativeButton("关闭",null).show()
    }
    private fun showVerifiedChoice(kind:com.nikonlink.app.camera.params.MonitorCameraChoice) {
        viewLifecycleOwner.lifecycleScope.launch {
            val choices=paramsViewModel.monitorChoices(kind)
            if(!isResumed)return@launch
            val entries=choices.selectable.entries.toList()
            val current=kind.title+" · "+choices.current
            val dialog=NlGlass.dialog(requireContext()).setTitle(current)
            if(entries.isEmpty())dialog.setMessage("当前通道未提供可写枚举。没有发送命令。")
            else dialog.setItems(entries.map{it.value}.toTypedArray()){_,i->
                if(!isResumed)return@setItems
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok=paramsViewModel.applyMonitorChoice(choices,entries[i].key)
                    if(isResumed) NlFeedback.show(requireContext(),if(ok)"机身已回读确认" else "设置未确认，按机身实际值显示")
                }
            }
            dialog.setNegativeButton("关闭",null).show()
        }
    }
    private fun showViewportTools() {
        val s=uiState.value
        val rows=arrayOf(if(s.fillPreview)"适应窗口" else "填充窗口",
            "将预览顺时针转 90°","全图 1× / 原方向","亮部斑马纹（监看帧、不是 RAW 过曝）","机身水平：无姿态数据")
        NlGlass.dialog(requireContext()).setTitle("监看画面").setItems(rows){_,i->
            when(i){
                0->uiState.update{it.copy(fillPreview=!it.fillPreview)}
                1->uiState.update{it.copy(previewTurns=(it.previewTurns+1)%4)}
                2->{zoomIndex=0;uiState.update{it.copy(zoom=1f,zoomLabel="1×",previewTurns=0,fillPreview=false)};updateDecodeTargetSize()}
                3->{val labels=arrayOf("关闭","70%","80%","90%","95%","100%")
                    NlGlass.dialog(requireContext()).setTitle("预览亮度阈值 · 当前监看外观后")
                        .setItems(labels){_,n->
                            zebraBitmap.value=null
                            uiState.update{it.copy(zebraIre=listOf(null,70,80,90,95,100)[n])}
                        }.setNegativeButton("取消",null).show()
                }
                4->NlFeedback.show(requireContext(),"没有机身姿态；中心十字线仅用于构图。")
            }
        }.setNegativeButton("关闭",null).show()
    }
    private fun showRecordingInfo() {
        val frame=latestFrameState.value
        NlGlass.dialog(requireContext()).setTitle("内录与监看")
            .setMessage("机身内录格式 / 速率 / 写卡状态：未知\n监看解码尺寸："+(frame?.let{it.width.toString()+" × "+it.height}?:"暂无帧")+
                "\n手机显示窗口："+viewportW+" × "+viewportH+"\n手机不会自动接收或录制机身视频。")
            .setPositiveButton("关闭",null).show()
    }

    private fun showHistogramPosition() {
        val choices = HistogramCorner.entries
        NlGlass.dialog(requireContext())
            .setTitle("直方图 · 当前监看外观后 · 横竖屏分别记忆")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray() + "恢复默认位置",
                choices.indexOfFirst { it.label == settings.chartPlacementLabel }) { dialog, i ->
                val selected = choices.getOrNull(i) ?: HistogramCorner.TOP_START
                settings.histogramCorner = selected
                uiState.update { it.copy(histogramCorner = selected, chartPortrait = null, chartLandscape = null) }
                dialog.dismiss()
            }.show()
    }

    private fun showTimerOptions() {
        val timer = shootingViewModel.monitorTimer
        val seconds = listOf(2, 5, 10)
        val labels = seconds.map { "$it 秒" } + "关闭定时"
        NlGlass.dialog(requireContext())
            .setTitle("定时拍摄")
            .optionButtons(labels.toTypedArray()) { _, index ->
                if (timer !== shootingViewModel.monitorTimer) return@optionButtons
                if (shootingViewModel.monitorInterval != null && index in seconds.indices)
                    return@optionButtons NlFeedback.show(requireContext(), "请先停止间隔拍摄")
                val delaySeconds = seconds.getOrNull(index)
                if (delaySeconds == null) shootingViewModel.cancelTimer()
                else shootingViewModel.startTimerCapture(delaySeconds)
            }
            .show()
    }

    private fun showIntervalOptions() {
        val interval = shootingViewModel.monitorInterval
        val presets = listOf(3 to 30, 5 to 50, 10 to 100)
        val labels = presets.map { (seconds, shots) -> "每 $seconds 秒 × $shots 张" } + "停止间隔拍摄"
        NlGlass.dialog(requireContext())
            .setTitle("间隔拍摄")
            .optionButtons(labels.toTypedArray()) { _, index ->
                if (interval !== shootingViewModel.monitorInterval) return@optionButtons
                if (shootingViewModel.monitorTimer != null && index in presets.indices)
                    return@optionButtons NlFeedback.show(requireContext(), "请先结束定时拍摄")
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
                if (shootingViewModel.hasActiveSchedule)
                    return@optionButtons NlFeedback.show(requireContext(), "请先结束定时或间隔拍摄")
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

    private fun chooseFocusAction() {
        android.app.AlertDialog.Builder(requireContext()).setTitle("对焦操作")
            .setItems(arrayOf("触摸移点并对焦","触摸只移动对焦点","当前焦点只触发一次 AF")) { _,i ->
                when(i) {
                    0 -> {focusIntent=FocusIntent.MOVE_AND_DRIVE;NlFeedback.show(requireContext(),"已启用触摸移点并对焦")}
                    1 -> {focusIntent=FocusIntent.MOVE_ONLY;NlFeedback.show(requireContext(),"已启用仅移动对焦点")}
                    2 -> runFocus(FocusIntent.DRIVE_ONLY,.5f,.5f)
                }
            }.setNegativeButton("取消",null).show()
    }
    private fun runFocus(intent:FocusIntent,nx:Float,ny:Float) {
        if(!isResumed||!uiState.value.lvRunning)return
        val tap=++tapNumber
        focusActionJob?.cancel()
        if(intent.move)showFocusPoint(nx,ny,holdMs=1700L,readback=false)
        focusActionJob=viewLifecycleOwner.lifecycleScope.launch {
            val result=viewModel.focus(intent,nx,ny)
            if(tap!=tapNumber||!isResumed||result.stale)return@launch
            val message=when {
                result.timedOut -> "等待机身对焦响应超时，未重发"
                !result.accepted(intent)&&result.area?.isOk==true -> "已接受移点，机身未接受 AF 驱动"
                !result.accepted(intent) -> "机身未接受此对焦操作"
                intent==FocusIntent.DRIVE_ONLY -> "机身已接受 AF 请求；不等于已合焦"
                else -> null
            }
            if(message!=null)NlFeedback.show(requireContext(),message)
        }
    }
    private fun showFocusPoint(nx: Float, ny: Float, holdMs: Long,readback:Boolean=true) {
        focusClearJob?.cancel()
        uiState.update { it.copy(focusNormalized = nx to ny,focusReadback=readback) }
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
        legacyScope.launch {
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

        legacyScope.launch {
            viewModel.errorMessage.collect { msg ->
                if (!msg.isNullOrBlank()) NlFeedback.show(requireContext(), msg)
            }
        }

        legacyScope.launch {
            viewModel.latestFrame.collect { frame ->
                recordMonitor("frame", bytes = frame.data.size)
                frameDecoder?.submit(frame.data)
            }
        }

        legacyScope.launch {
            viewModel.cameraAfArea.collect { area ->
                if (area != null) showFocusPoint(area.centerX, area.centerY, holdMs = 1_200L)
            }
        }

        val sampler = FrameSampler(96)
        val legacyRoute95=boundRoute95
        frameDecoder = LvFrameDecoder(viewLifecycleOwner.lifecycleScope) { bitmap ->
            if (viewModel.liveViewState.value != LiveViewState.RUNNING||legacyRoute95!==ShootingVideoInput.route.value||
                settings.usbIntakeOnly) return@LvFrameDecoder
            diagnostics.width = bitmap.width
            diagnostics.height = bitmap.height
            latestFrameState.value = bitmap.asImageBitmap()
            usbPtpManager.decodedFrame(isResumed && isVisible)
            val now = android.os.SystemClock.elapsedRealtime()
            val screen = uiState.value
            if ((screen.showHistogram || screen.appOsd&&screen.zebraIre!=null) && isResumed && isVisible &&
                now >= nextHistogramMs && histogramJob?.isActive != true) {
                nextHistogramMs = now + HistogramSampler.INTERVAL_MS
                val generation = usbPtpManager.sessionGeneration
                val epoch = lookEpoch94
                histogramJob = legacyScope.launch {
                    val analysis=withContext(Dispatchers.Default) {
                        val px=sampler.sample(bitmap)?:return@withContext null
                        val w=sampler.sampledWidth;val h=sampler.sampledHeight
                        val bins=if(screen.showHistogram)HistogramSampler.sample(px,w*h,screen.histogramRgb) else null
                        val zebra=screen.zebraIre?.let { value ->
                            android.graphics.Bitmap.createBitmap(ZebraMask.overlay(px,w,h,value),w,h,
                                android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                        }
                        bins to zebra
                    }?:return@launch
                    val current=uiState.value
                    if(epoch==lookEpoch94&&legacyRoute95===ShootingVideoInput.route.value&&
                        generation==usbPtpManager.sessionGeneration&&isVisible&&isResumed&&viewModel.liveViewState.value==LiveViewState.RUNNING){
                        if(current.showHistogram&&current.histogramRgb==screen.histogramRgb)analysis.first?.let{histogramBinsState.value=it}
                        if(current.appOsd&&current.zebraIre==screen.zebraIre)zebraBitmap.value=analysis.second
                    }
                }
            }
        }
        frameDecoder?.transform=monitorJpeg47
        frameDecoder?.start()

        legacyScope.launch {
            viewModel.fps.collect { updatePerf() }
        }

        legacyScope.launch {
            paramsViewModel.shutterSpeed.collect { p ->
                uiState.update { it.copy(shutterValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        legacyScope.launch {
            paramsViewModel.aperture.collect { p ->
                uiState.update { it.copy(apertureValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        legacyScope.launch {
            paramsViewModel.iso.collect { p ->
                uiState.update { it.copy(isoValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        legacyScope.launch {
            paramsViewModel.evCompensation.collect { p ->
                uiState.update { it.copy(evValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        legacyScope.launch {
            paramsViewModel.whiteBalance.collect { p ->
                uiState.update { it.copy(wbValue = p.currentValue.ifBlank { "--" }) }
            }
        }
        legacyScope.launch {
            paramsViewModel.focusMode.collect { p ->
                uiState.update { it.copy(afModeLabel = compactFocus(p.currentValue)) }
            }
        }
        legacyScope.launch {
            combine(paramsViewModel.exposureProgram, paramsViewModel.exposureAccess,
                paramsViewModel.paramsLocked) { _, _, _ -> Unit }.collect { updateModeEntryState() }
        }
    }

    private fun observeShootingState() {
        legacyScope.launch {
            shootingViewModel.shootingMessage.collect { message ->
                if (!message.isNullOrBlank()) {
                    NlFeedback.show(requireContext(), message, long = true)
                    shootingViewModel.consumeMessage()
                }
            }
        }
        legacyScope.launch {
            combine(
                shootingViewModel.shootingState,
                shootingViewModel.timerCountdown,
                shootingViewModel.intervalProgress,
                shootingViewModel.bulbExposureTime,
                shootingViewModel.moviePresentation,
            ) { state, countdown, progress, exposureMs, movie ->
                val status = when (state) {
                    ShootingState.IDLE -> movie.takeIf { videoMode||it.acknowledged!=null||it.needsReadback||it.actualRecording }?.status()
                    ShootingState.CAPTURING -> "拍摄中"
                    ShootingState.TIMER_COUNTDOWN -> "倒计时 $countdown 秒"
                    ShootingState.INTERVAL_SHOOTING -> "间隔拍摄 ${progress.completedShots}/${progress.totalShots}"
                    ShootingState.BULB_EXPOSING -> "B 门曝光 ${exposureMs / 1_000} 秒"
                    ShootingState.VIDEO_PREPARING -> movie.status()
                    ShootingState.VIDEO_RECORDING -> movie.status()
                }
                Triple(state,status,movie)
            }.collect { (state, status, movie) ->
                uiState.update {
                    it.copy(
                        shootingStatus = status,
                        recording = movie.actualRecording,
                        movieCommandLabel = if (videoMode || movie.offersStop) movie.actionText() else null,
                        movieCommandBusy = movie.busy,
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
