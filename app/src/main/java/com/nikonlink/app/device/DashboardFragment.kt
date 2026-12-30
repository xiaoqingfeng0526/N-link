package com.nikonlink.app.device

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.MainActivity
import com.nikonlink.app.R
import com.nikonlink.app.camera.params.CameraInfo
import com.nikonlink.app.camera.params.CameraParamsViewModel
import com.nikonlink.app.camera.params.ShutterCountSource
import com.nikonlink.app.camera.params.ShutterCountState
import com.nikonlink.app.camera.params.ShutterFailReason
import com.nikonlink.app.device.connect.ConnectionHintKind
import com.nikonlink.app.device.ftp.FtpPushServer
import com.nikonlink.app.device.model.CameraModelCatalog
import com.nikonlink.app.device.model.ConnectionState
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.wifi.WifiEndpoint
import com.nikonlink.app.device.wifi_sta.WifiCameraCandidate
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.PairedDevice
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.dashboard.DashboardCallbacks
import com.nikonlink.app.ui.dashboard.DashboardMode
import com.nikonlink.app.ui.dashboard.DashboardScreen
import com.nikonlink.app.ui.dashboard.DashboardUiState
import com.nikonlink.app.ui.dashboard.FtpLogUi
import com.nikonlink.app.ui.dashboard.FtpUiState
import com.nikonlink.app.ui.dashboard.ParamTilesState
import com.nikonlink.app.ui.dashboard.RecentDeviceUi
import com.nikonlink.app.ui.dashboard.WifiCandidateUi
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Tab1 设备首页（P1 增量迁移：ComposeView 承载 DashboardScreen，ViewModel 与连接状态机零改动）。
 */
@AndroidEntryPoint
class DashboardFragment : Fragment() {
    @javax.inject.Inject lateinit var intakeSwitch: com.nikonlink.app.camera.liveview.UsbIntakeControl

    private val viewModel: DashboardViewModel by viewModels()
    private val paramsViewModel: CameraParamsViewModel by viewModels()

    private val uiState = MutableStateFlow(DashboardUiState())

    private var wifiDevices: List<WifiCameraCandidate> = emptyList()
    private var recentDeviceList: List<PairedDevice> = emptyList()
    private var staAutoConnectArmed = false
    private var pairingDialog: AlertDialog? = null
    private var apWifiDialog: AlertDialog? = null
    private var apWifiPollJob: Job? = null
    private var cameraInfoRequested = false
    private var apUiActive = false
    private var apStatusText = ""
    private var currentMode = DashboardMode.USB
    private var cancelFeedbackUntil = 0L
    private var staArch = AppSettings.STA_ARCH_PTP
    private var usbActive = false
    private var usbDetails: Job? = null

    // Attach may immediately switch to shooting. Do not race it with the full
    // settings, lens, card and EXIF refresh of an offscreen dashboard.
    private fun refreshVisibleUsb() {
        if (viewModel.settings.usbIntakeOnly || !usbActive || !isResumed || isHidden ||
            cameraInfoRequested || usbDetails?.isActive == true) return
        usbDetails = viewLifecycleOwner.lifecycleScope.launch {
            delay(550)
            if (!viewModel.settings.usbIntakeOnly && isResumed && !isHidden && usbActive && !cameraInfoRequested) {
                // Keep the read under this visibility job; a detached VM launch
                // would continue through storage and EXIF after entering shooting.
                paramsViewModel.readWhileVisible()
                if (!viewModel.settings.usbIntakeOnly && isResumed && !isHidden && usbActive) cameraInfoRequested = true
            }
        }
    }
    private var pendingStaAction: (() -> Unit)? = null
    private var latestCameraInfo: CameraInfo = CameraInfo()

    private val staPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val action = pendingStaAction
        pendingStaAction = null
        if (granted.values.all { it }) {
            action?.invoke()
        } else {
            val msg = "缺少「定位 / 附近设备」权限：Android 12 起系统要求该权限才允许搜索 WiFi 相机"
            NlFeedback.show(requireContext(), msg, long = true)
            renderStatusLine()
            Timber.tag("Dashboard").w("STA permissions denied: " + granted.filterValues { !it }.keys)
        }
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val callbacks = buildCallbacks()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme {
                    val state by uiState.collectAsStateWithLifecycle()
                    val host = activity as? MainActivity
                    if (host != null && host.connectionSheet.value) {
                        androidx.compose.material3.ModalBottomSheet(
                            onDismissRequest = host::dismissConnection,
                            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        ) {
                            val viewport = LocalConfiguration.current.screenHeightDp.dp
                            val fraction = if (viewport < 500.dp) .84f else if (viewport < 680.dp) .64f else .54f
                            val intakeOnly by intakeSwitch.enabled.collectAsStateWithLifecycle()
                            DashboardScreen(state = state, callbacks = callbacks,
                                intakeOnly = intakeOnly, onIntake = { enabled ->
                                    intakeSwitch.setEnabled(enabled)?.let { NlFeedback.show(requireContext(), it) }
                                },
                                modifier = Modifier.heightIn(max = viewport * fraction), onDismiss = host::dismissConnection)
                        }
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        staArch = viewModel.settings.staArchitecture
        val isPhoneHotspot = viewModel.settings.staSubMode == AppSettings.STA_MODE_PHONE_HOTSPOT
        val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
        uiState.update {
            it.copy(
                mode = currentMode,
                staIsFtpArch = staArch == AppSettings.STA_ARCH_FTP,
                staIsPhoneHotspot = isPhoneHotspot,
                dockBottomPaddingPx = dockSpace,
            )
        }
        applyActionRowVisibility()
        renderApWifiState()
        renderFtpUi()
        setupObservers()
        if (!viewModel.settings.usbIntakeOnly && !isHidden && viewModel.usbState.value != UsbConnectionState.CONNECTED) paramsViewModel.readAll()
    }

    private fun buildCallbacks(): DashboardCallbacks = DashboardCallbacks(
        onOpenSettings = {
            (activity as? MainActivity)?.switchToTab(MainActivity.TAB_SETTINGS)
        },
        onSelectMode = { selectMode(it) },
        onClickDeviceCard = {
            if (viewModel.connectionState.value == ConnectionState.DISCONNECTED && !hasConnectedCamera()) {
                connectForCurrentMode()
            }
        },
        onClickDisconnect = {
            viewModel.disconnect()
            viewModel.disconnectUsb()
            viewModel.disconnectAp()
        },
        onClickCameraDetail = {
            startActivity(Intent(requireContext(), CameraDetailActivity::class.java))
        },
        onClickApWifiConnect = { showApWifiDialog() },
        onClickStaManualIp = { showManualIpDialog() },
        onClickConnect = { connectForCurrentMode() },
        onClickCancelConnect = { handleCancelConnect() },
        onSelectStaArch = { isFtp ->
            selectStaArch(if (isFtp) AppSettings.STA_ARCH_FTP else AppSettings.STA_ARCH_PTP)
        },
        onSelectStaSubMode = { isHotspot ->
            viewModel.settings.staSubMode = if (isHotspot) {
                AppSettings.STA_MODE_PHONE_HOTSPOT
            } else {
                AppSettings.STA_MODE_SAME_WIFI
            }
            uiState.update { it.copy(staIsPhoneHotspot = isHotspot) }
        },
        onClickStaHostRegister = { showStaHostRegisterDialog() },
        onClickClearHostReg = { viewModel.clearHostReg() },
        onClickFtpToggle = {
            if (viewModel.ftpState.value is FtpPushServer.State.Listening) {
                viewModel.stopFtpServer()
            } else {
                viewModel.startFtpServer()
            }
        },
        onClickClearFtpHistory = { viewModel.clearFtpHistory() },
        onToggleRecentExpanded = {
            uiState.update { it.copy(recentExpanded = !it.recentExpanded) }
        },
        onClickRecentDevice = { id ->
            recentDeviceList.firstOrNull { it.address == id }?.let { connectRecentDevice(it) }
        },
        onClickWifiCandidate = { key ->
            wifiDevices.firstOrNull { "${it.ipAddress}:${it.port}" == key }?.let { connectWifiCandidate(it) }
        },
        onClickShutterTile = {
            if (latestCameraInfo.shutterFailReason == ShutterFailReason.CONSENT_REQUIRED) {
                askShutterCloudConsent()
            } else {
                paramsViewModel.retryShutterCountQuery()
            }
        },
        onRefresh = { paramsViewModel.readAll(manual = true) },
    )

    private fun missingStaPermissions(): List<String> {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.NEARBY_WIFI_DEVICES,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        return missing
    }

    private fun ensureStaPermissions(then: () -> Unit) {
        val missing = missingStaPermissions()
        if (missing.isEmpty()) {
            then()
            return
        }
        pendingStaAction = then
        staPermissionLauncher.launch(missing.toTypedArray())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun setupObservers() {
        var intake = viewModel.settings.usbIntakeOnly
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.usbIntakeOnlyFlow.collect { only ->
                if (intake == only) return@collect
                intake = only
                usbDetails?.cancel()
                cameraInfoRequested = false
                if (!only) {
                    if (viewModel.usbState.value == UsbConnectionState.CONNECTED) {
                        refreshVisibleUsb()
                    } else if (viewModel.connectionState.value == ConnectionState.FULLY_CONNECTED ||
                        viewModel.apState.value is com.camerakit.api.CameraState.Connected) {
                        cameraInfoRequested = true
                        paramsViewModel.readAll()
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.connectionState, viewModel.usbState, viewModel.apState) { link, usb, ap ->
                when {
                    hasConnectedCamera() -> false
                    link == ConnectionState.DISCONNECTED &&
                        usb == UsbConnectionState.DISCONNECTED &&
                        ap is com.camerakit.api.CameraState.Disconnected -> true
                    else -> null
                }
            }.collectLatest { offline ->
                val host = activity as? MainActivity ?: return@collectLatest
                // USB permission and AP discovery can supersede the initial idle state.
                if (offline == true) delay(550)
                host.onConnectionStatus(offline, when (offline) {
                    false -> "已连接"
                    true -> "连接设备"
                    null -> if (uiState.value.isLoading) "连接中" else "连接状态"
                })
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.connectionState.collect { state ->
                val (badgeText, loading) = when (state) {
                    ConnectionState.FULLY_CONNECTED -> "已连接" to false
                    ConnectionState.WIFI_UPGRADING -> "建立高速通道" to true
                    ConnectionState.BLE_CONNECTED ->
                        (if (viewModel.isBleConnected()) "BLE 已连接" else "连接中断") to false
                    ConnectionState.CONNECTING -> "连接中" to true
                    ConnectionState.ERROR_WAITING_RETRY -> "等待重连" to false
                    ConnectionState.DISCONNECTED -> "未连接" to false
                }
                if (!apUiActive && !usbActive) {
                    val connected = state == ConnectionState.FULLY_CONNECTED ||
                        state == ConnectionState.BLE_CONNECTED
                    uiState.update {
                        it.copy(
                            connectionBadgeText = badgeText,
                            isConnected = connected,
                            isLoading = loading,
                        )
                    }
                }
                if (!viewModel.settings.usbIntakeOnly && state == ConnectionState.FULLY_CONNECTED && !cameraInfoRequested) {
                    cameraInfoRequested = true
                    paramsViewModel.readAll()
                } else if (state != ConnectionState.FULLY_CONNECTED) {
                    cameraInfoRequested = false
                }
                renderCameraName()
                renderStatusLine()
                updateCancelConnectVisibility()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.statusMessage.collect { renderStatusLine() }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.hostReg.collect { state ->
                when (state) {
                    null -> {
                        uiState.update { it.copy(staHostRegRunning = false) }
                        updateHostRegHint(
                            viewModel.staRegisterNeeded.value,
                            viewModel.staHostRegistered.value,
                        )
                    }
                    is HostRegUiState.Running -> {
                        uiState.update {
                            it.copy(
                                staHostRegRunning = true,
                                staHostRegStatusText = state.progress,
                            )
                        }
                    }
                    is HostRegUiState.Success -> {
                        uiState.update {
                            it.copy(
                                staHostRegRunning = false,
                                staHostRegStatusText = state.message,
                            )
                        }
                    }
                    is HostRegUiState.Failure -> {
                        uiState.update {
                            it.copy(
                                staHostRegRunning = false,
                                staHostRegStatusText = state.message,
                            )
                        }
                    }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.staRegisterNeeded, viewModel.staHostRegistered) { needed, registered ->
                needed to registered
            }.collect { (needed, registered) ->
                uiState.update { it.copy(staHostRegNeeded = needed) }
                updateHostRegHint(needed, registered)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            paramsViewModel.cameraInfo.collect { info ->
                latestCameraInfo = info
                renderParamTiles(info)
                if (info.modelName.isNotBlank()) renderCameraName()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.wifiDeviceList.collect { devices ->
                wifiDevices = devices
                renderWifiCandidates(devices)
                if (devices.isNotEmpty()) {
                    setStatusMessage("发现 ${devices.size} 个 WiFi 相机")
                }
                if (staAutoConnectArmed && devices.isNotEmpty()) {
                    staAutoConnectArmed = false
                    devices.firstOrNull()?.let { connectWifiCandidate(it) }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isWifiScanning.collect { scanning ->
                uiState.update { it.copy(isWifiScanning = scanning) }
                if (!scanning && wifiDevices.isEmpty() && !staAutoConnectArmed &&
                    System.currentTimeMillis() >= cancelFeedbackUntil
                ) {
                    setStatusMessage("未发现 WiFi 相机")
                }
                renderWifiCandidates(wifiDevices)
                updateCancelConnectVisibility()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.wifiScanError.collect { renderWifiCandidates(wifiDevices) }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.recentDevices.collect { devices ->
                recentDeviceList = devices
                uiState.update { st ->
                    st.copy(
                        recentDevices = devices.map { d ->
                            RecentDeviceUi(
                                id = d.address,
                                name = d.deviceName.ifBlank { d.cameraModel.ifBlank { "Nikon 相机" } },
                                address = d.address,
                                timeLabel = formatRecentTime(d.lastConnected),
                            )
                        }
                    )
                }
                renderCameraName()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.connectionHint.collect { hint ->
                if (hint != null) {
                    val builder = NlGlass.dialog(requireContext())
                        .setTitle(
                            if (hint.kind == ConnectionHintKind.PAIRING_COMPLETE) "配对完成"
                            else "连接向导"
                        )
                        .setMessage(hint.message)
                        .setCancelable(false)
                    if (hint.kind == ConnectionHintKind.PAIRING_COMPLETE) {
                        builder.setPositiveButton("确定") { _, _ -> viewModel.confirmPairingComplete() }
                    } else {
                        builder.setNegativeButton("取消") { _, _ -> viewModel.cancelPairing() }
                    }
                    pairingDialog?.dismiss()
                    pairingDialog = builder.show()
                } else {
                    pairingDialog?.dismiss()
                    pairingDialog = null
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.usbState.collect { usbState ->
                when (usbState) {
                    UsbConnectionState.CONNECTED -> {
                        usbActive = true
                        uiState.update {
                            it.copy(
                                isConnected = true,
                                isLoading = false,
                                connectionBadgeText = "USB 已连接",
                                usbStatusText = "USB 传输已连接，进入拍摄页后检测取景",
                                usbErrorText = null,
                            )
                        }
                        refreshVisibleUsb()
                    }
                    UsbConnectionState.ERROR -> {
                        uiState.update {
                            it.copy(
                                usbStatusText = "USB 连接失败",
                                usbErrorText = viewModel.usbErrorMessage.value ?: "USB 连接失败，正在重试…",
                            )
                        }
                    }
                    UsbConnectionState.PERMISSION_DENIED -> {
                        uiState.update {
                            it.copy(
                                usbStatusText = "USB 待授权",
                                usbErrorText = viewModel.usbErrorMessage.value ?: "请在系统弹窗允许访问 USB 设备",
                            )
                        }
                    }
                    UsbConnectionState.REQUESTING_PERMISSION -> {
                        uiState.update {
                            it.copy(usbStatusText = "正在请求 USB 访问权限…", usbErrorText = null)
                        }
                    }
                    UsbConnectionState.CONNECTING -> {
                        cameraInfoRequested = false
                        usbDetails?.cancel()
                        uiState.update {
                            it.copy(usbStatusText = "正在建立 USB 连接…", usbErrorText = null)
                        }
                    }
                    UsbConnectionState.DISCONNECTED -> {
                        if (usbActive) {
                            usbActive = false
                            cameraInfoRequested = false
                            usbDetails?.cancel()
                        }
                        uiState.update {
                            it.copy(
                                usbStatusText = viewModel.usbErrorMessage.value ?: "未检测到 USB 相机",
                                usbErrorText = null,
                            )
                        }
                        if (!apUiActive && viewModel.connectionState.value == ConnectionState.DISCONNECTED) {
                            uiState.update {
                                it.copy(isConnected = false, isLoading = false, connectionBadgeText = "未连接")
                            }
                        }
                    }
                }
                renderStatusLine()
                updateCancelConnectVisibility()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.usbDeviceInfo.collect { info ->
                if (info != null) {
                    renderCameraName()
                    val display = CameraModelCatalog.official(info.cameraModel) ?: info.cameraModel
                    uiState.update { it.copy(usbStatusText = "$display · 已连接 USB") }
                }
                renderStatusLine()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.usbErrorMessage.collect { message ->
                if (isUsbMode()) {
                    when (viewModel.usbState.value) {
                        UsbConnectionState.ERROR, UsbConnectionState.PERMISSION_DENIED ->
                            uiState.update { it.copy(usbErrorText = message) }
                        UsbConnectionState.DISCONNECTED ->
                            uiState.update { it.copy(usbStatusText = message ?: "未检测到 USB 相机") }
                        else -> Unit
                    }
                }
                renderStatusLine()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.apState.collect { state ->
                if (state is com.camerakit.api.CameraState.Disconnected) {
                    if (apUiActive) {
                        apUiActive = false
                        apStatusText = ""
                        cameraInfoRequested = false
                        if (!usbActive && viewModel.connectionState.value == ConnectionState.DISCONNECTED) {
                            uiState.update {
                                it.copy(
                                    connectionBadgeText = "未连接",
                                    isConnected = false,
                                    isLoading = false,
                                )
                            }
                        }
                        renderStatusLine()
                    }
                    updateCancelConnectVisibility()
                    return@collect
                }
                apUiActive = true
                val cardText: String
                val statusText: String
                val loading: Boolean
                val connected: Boolean
                when (state) {
                    is com.camerakit.api.CameraState.Discovering -> {
                        cardText = "正在连接"; statusText = "正在搜索相机…"; loading = true; connected = false
                    }
                    is com.camerakit.api.CameraState.Connecting -> {
                        cardText = "正在连接"; statusText = "正在连接相机…"; loading = true; connected = false
                    }
                    is com.camerakit.api.CameraState.AwaitingHostConfirm -> {
                        cardText = "等待相机确认"
                        statusText = "请在相机的主机确认界面上按 OK 确认本机"
                        loading = true; connected = false
                    }
                    is com.camerakit.api.CameraState.Connected -> {
                        val model = CameraModelCatalog.official(state.deviceInfo.model) ?: state.deviceInfo.model
                        cardText = "已连接"
                        statusText = if (model.isBlank()) "已连接（AP）" else "已连接（AP）：$model"
                        loading = false; connected = true
                    }
                    is com.camerakit.api.CameraState.Recovering -> {
                        cardText = "自动恢复中"; statusText = "连接波动，正在自动恢复…"; loading = true; connected = false
                    }
                    is com.camerakit.api.CameraState.Failed -> {
                        cardText = "连接失败"; statusText = state.error.message ?: "连接失败"; loading = false; connected = false
                    }
                    else -> {
                        cardText = "未连接"; statusText = "未连接"; loading = false; connected = false
                    }
                }
                apStatusText = statusText
                uiState.update {
                    it.copy(
                        connectionBadgeText = cardText,
                        isConnected = connected,
                        isLoading = loading,
                    )
                }
                if (connected) {
                    if (!viewModel.settings.usbIntakeOnly && !cameraInfoRequested) {
                        cameraInfoRequested = true
                        paramsViewModel.readAll()
                    }
                    renderCameraName()
                }
                renderStatusLine()
                updateCancelConnectVisibility()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.apEvents.collect { ev ->
                if (!apUiActive) return@collect
                apStatusText = when (ev) {
                    is com.camerakit.api.CameraEvent.PairingProgress -> ev.text
                    is com.camerakit.api.CameraEvent.KeepaliveFailed -> "连接不稳定，正在保活…"
                    is com.camerakit.api.CameraEvent.TransportLost -> "连接中断，正在自动恢复…"
                    is com.camerakit.api.CameraEvent.SessionRecovered -> "连接已恢复"
                    is com.camerakit.api.CameraEvent.SessionTokenChanged -> "相机会话已更新…"
                    is com.camerakit.api.CameraEvent.WirelessDisconnected -> "AP 连接已断开"
                }
                renderStatusLine()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.ftpState, viewModel.ftpReceived, viewModel.ftpClients) { _, _, _ -> Unit }
                .collect { renderFtpUi() }
        }
    }

    private fun isUsbMode(): Boolean = currentMode == DashboardMode.USB || usbActive

    private fun setStatusMessage(msg: String) {
        uiState.update { it.copy(statusMessage = msg.ifBlank { "未连接" }) }
    }

    private fun selectMode(mode: DashboardMode) {
        if (currentMode == mode) return
        currentMode = mode
        uiState.update { it.copy(mode = mode) }
        applyActionRowVisibility()
        renderStatusLine()
    }

    private fun selectStaArch(arch: String) {
        if (staArch == arch) return
        staArch = arch
        viewModel.settings.staArchitecture = arch
        if (arch != AppSettings.STA_ARCH_FTP && viewModel.ftpState.value is FtpPushServer.State.Listening) {
            viewModel.stopFtpServer()
        }
        uiState.update { it.copy(staIsFtpArch = arch == AppSettings.STA_ARCH_FTP) }
        applyActionRowVisibility()
        renderFtpUi()
    }

    private fun applyActionRowVisibility() {
        val hideAction = currentMode == DashboardMode.WIFI_STA && staArch == AppSettings.STA_ARCH_FTP
        val staPtp = currentMode == DashboardMode.WIFI_STA && staArch != AppSettings.STA_ARCH_FTP
        uiState.update {
            it.copy(
                showActionRow = !hideAction,
                showApWifiButton = currentMode == DashboardMode.WIFI_AP,
                showStaManualIpButton = staPtp,
                showStaLists = staPtp,
            )
        }
        updateCancelConnectVisibility()
    }

    private fun updateCancelConnectVisibility() {
        val ftp = currentMode == DashboardMode.WIFI_STA && staArch == AppSettings.STA_ARCH_FTP
        val state = viewModel.connectionState.value
        val ap = viewModel.apState.value
        val usb = viewModel.usbState.value
        val active = viewModel.isWifiScanning.value ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.ERROR_WAITING_RETRY ||
            ap is com.camerakit.api.CameraState.Discovering ||
            ap is com.camerakit.api.CameraState.Connecting ||
            ap is com.camerakit.api.CameraState.AwaitingHostConfirm ||
            ap is com.camerakit.api.CameraState.Recovering ||
            usb == UsbConnectionState.CONNECTING ||
            usb == UsbConnectionState.REQUESTING_PERMISSION
        uiState.update { it.copy(showCancelConnectButton = !ftp && active) }
    }

    private fun handleCancelConnect() {
        staAutoConnectArmed = false
        apWifiPollJob?.cancel()
        apWifiPollJob = null
        pairingDialog?.dismiss()
        pairingDialog = null
        viewModel.cancelConnect()
        cancelFeedbackUntil = System.currentTimeMillis() + 3_000L
        uiState.update { it.copy(showCancelConnectButton = false, statusMessage = "已取消连接") }
        NlFeedback.show(requireContext(), "已取消连接，可重新点击「连接相机」")
        viewLifecycleOwner.lifecycleScope.launch {
            delay(3_200)
            if (isAdded) renderStatusLine()
        }
    }

    private fun connectForCurrentMode() {
        when (currentMode) {
            DashboardMode.WIFI_AP -> ensureStaPermissions {
                setStatusMessage("正在连接相机（AP）…")
                viewModel.connectAp()
            }
            DashboardMode.WIFI_STA -> ensureStaPermissions {
                val target = wifiDevices.firstOrNull()
                if (target != null) {
                    connectWifiCandidate(target)
                } else {
                    staAutoConnectArmed = true
                    setStatusMessage("正在搜索相机（约 8 秒）…")
                    viewModel.scanWifi()
                }
            }
            DashboardMode.USB -> {
                setStatusMessage("正在建立 USB 通道...")
                viewModel.connectUsb()
                viewLifecycleOwner.lifecycleScope.launch {
                    delay(1500)
                    if (isAdded) renderStatusLine()
                }
            }
        }
    }

    private fun connectWifiCandidate(candidate: WifiCameraCandidate) {
        if (currentMode == DashboardMode.WIFI_STA && staArch == AppSettings.STA_ARCH_FTP) {
            setStatusMessage("FTP 推送架构：手机只接收，不直连。请启动下方 FTP 服务器并在相机里填同一地址")
            return
        }
        setStatusMessage("连接: ${candidate.name} (${candidate.ipAddress})")
        if (currentMode == DashboardMode.WIFI_AP) {
            viewModel.connectAp(candidate.ipAddress, candidate.port)
        } else {
            viewModel.connectToWifiCamera(candidate)
        }
    }

    private fun connectRecentDevice(device: PairedDevice) {
        if (currentMode == DashboardMode.WIFI_STA && staArch == AppSettings.STA_ARCH_FTP) {
            setStatusMessage("FTP 推送架构不发起直连，请启动下方 FTP 服务器")
            return
        }
        setStatusMessage("重连: ${device.deviceName.ifBlank { device.address }}")
        viewModel.connectToRecentDevice(device)
    }

    private fun renderWifiCandidates(devices: List<WifiCameraCandidate>) {
        val candidates = devices.map { c ->
            WifiCandidateUi(
                key = "${c.ipAddress}:${c.port}",
                name = c.name.ifBlank { "Nikon 相机" },
                ipAddress = c.ipAddress,
                port = c.port,
                sourceLabel = c.source.ifBlank { "WiFi" },
            )
        }
        val emptyHint = when {
            candidates.isNotEmpty() -> null
            viewModel.isWifiScanning.value -> "正在搜索同一网络下的相机…"
            !viewModel.wifiScanError.value.isNullOrBlank() -> viewModel.wifiScanError.value
            else -> "点击「连接相机」自动搜索；扫不到时可点「手动输入相机 IP」。"
        }
        uiState.update { it.copy(wifiCandidates = candidates, wifiEmptyHint = emptyHint) }
    }

    private fun updateHostRegHint(needed: Boolean, registered: Boolean) {
        if (viewModel.hostReg.value != null) return
        val text = when {
            !needed -> null
            !registered ->
                "相机没有记住本机 —— 需要先做一次主机注册（全程只需一次）：\n" +
                    "相机菜单进入「Wi-Fi连接（STA mode）」创建配置文件，停在「正在等待连接」画面；\n" +
                    "手机与相机同网后，点上方「STA 主机注册」，相机屏幕按 OK。"
            else ->
                "相机未接受本次连接：注册已经通过，多半是相机还没停在 STA 等待画面。\n" +
                    "请在相机菜单进入「WiFi 连接（STA mode）」，连上网络后停在等待画面，" +
                    "再点「连接相机」自动搜索，或点同一行的「手动输入相机 IP」。"
        }
        uiState.update { it.copy(staHostRegStatusText = text) }
    }

    private fun renderCameraName() {
        val usbModel = viewModel.usbDeviceInfo.value?.cameraModel
            ?.takeIf { viewModel.usbState.value == UsbConnectionState.CONNECTED }
        val name = CameraModelCatalog.official(paramsViewModel.cameraInfo.value.modelName)
            ?: CameraModelCatalog.official(viewModel.apCameraModel())
            ?: CameraModelCatalog.official(viewModel.sessionCameraModel())
            ?: CameraModelCatalog.official(usbModel)
            ?: viewModel.discoveredCameraName()
            ?: viewModel.pairedCameraName()
            ?: "Nikon"
        uiState.update { it.copy(cameraName = name) }
    }

    private fun renderStatusLine() {
        val usb = viewModel.usbState.value
        val model = CameraModelCatalog.official(viewModel.usbDeviceInfo.value?.cameraModel)
            ?: viewModel.usbDeviceInfo.value?.cameraModel
        val text = when {
            usb == UsbConnectionState.CONNECTED ->
                if (model.isNullOrBlank()) "已连接（USB）" else "已连接（USB）：$model"
            isUsbMode() -> when (usb) {
                UsbConnectionState.REQUESTING_PERMISSION -> "正在请求 USB 权限…"
                UsbConnectionState.CONNECTING -> "正在建立 USB 通道…"
                UsbConnectionState.PERMISSION_DENIED -> "USB 待授权"
                UsbConnectionState.ERROR -> "USB 连接失败"
                UsbConnectionState.DISCONNECTED -> "未检测到 USB 相机"
                UsbConnectionState.CONNECTED -> "已连接（USB）"
            }
            apUiActive -> apStatusText
            System.currentTimeMillis() < cancelFeedbackUntil -> "已取消连接"
            else -> viewModel.statusMessage.value
        }
        uiState.update {
            it.copy(
                statusMessage = text.ifBlank { "未连接" },
                showCameraDetailButton = hasConnectedCamera(),
            )
        }
        renderApWifiState()
    }

    private fun hasConnectedCamera(): Boolean =
        viewModel.usbState.value == UsbConnectionState.CONNECTED ||
            viewModel.connectionState.value == ConnectionState.FULLY_CONNECTED ||
            viewModel.connectionState.value == ConnectionState.BLE_CONNECTED ||
            viewModel.apState.value is com.camerakit.api.CameraState.Connected

    private fun renderApWifiState() {
        if (!isAdded) return
        val text = if (viewModel.onCameraAp()) {
            val ssid = viewModel.connectedSsid()
            if (ssid.isNullOrBlank()) {
                getString(R.string.tv_ap_wifi_state_on_ap)
            } else {
                getString(R.string.tv_ap_wifi_state_on_ap_ssid, ssid)
            }
        } else {
            getString(R.string.tv_ap_wifi_state_not_on_ap)
        }
        uiState.update { it.copy(apWifiStateText = text) }
    }

    private fun renderFtpUi() {
        val clients = viewModel.ftpClients.value
        val state = viewModel.ftpState.value
        val stateText: String
        val endpointText: String
        val buttonLabel: String
        val hintText: String?
        val listening: Boolean
        when (state) {
            is FtpPushServer.State.Listening -> {
                listening = true
                stateText = if (clients > 0) "正在接收：$clients 个连接" else "正在监听，等待相机连上来"
                endpointText = "${state.host} : ${state.port}"
                buttonLabel = "停止 FTP 服务器"
                hintText = "把上面的地址和端口填进相机的 FTP 配置，登录方式选「被动（PASV）」。"
            }
            is FtpPushServer.State.Failed -> {
                listening = false
                stateText = "启动失败：${state.message}"
                endpointText = "—"
                buttonLabel = "重试启动"
                hintText = "端口被占用时重启应用再试；也确认没有别的 FTP 服务占着 ${FtpPushServer.DEFAULT_PORT}。"
            }
            FtpPushServer.State.Stopped -> {
                listening = false
                stateText = "未启动"
                val ips = viewModel.ftpCandidateAddresses()
                endpointText = if (ips.isEmpty()) {
                    "未获取到局域网地址（手机先连上 WiFi 或开热点）"
                } else {
                    "相机侧填：${ips.first()} : ${FtpPushServer.DEFAULT_PORT}"
                }
                buttonLabel = "启动 FTP 服务器"
                hintText = null
            }
        }
        val list = viewModel.ftpReceived.value
        val statsText = if (list.isEmpty()) {
            null
        } else {
            "已接收 ${list.size} 个文件 · ${viewModel.formatFtpBytes(list.sumOf { it.bytes })}"
        }
        val logs = list.take(6).map { item ->
            val ok = item.savedPath != null
            FtpLogUi(
                text = buildString {
                    append(viewModel.formatFtpTime(item.at)).append("  ")
                    append(item.name).append("  ")
                    append(viewModel.formatFtpBytes(item.bytes))
                    if (!ok) append("（保存失败）")
                },
                savedOk = ok,
            )
        }
        uiState.update {
            it.copy(
                ftp = FtpUiState(
                    user = FtpPushServer.USER,
                    password = viewModel.ftpPassword,
                    stateText = stateText,
                    endpointText = endpointText,
                    buttonLabel = buttonLabel,
                    isListening = listening,
                    hintText = hintText,
                    statsText = statsText,
                    logs = logs,
                )
            )
        }
    }

    private fun renderParamTiles(info: CameraInfo) {
        if (!isAdded) return
        val placeholder = getString(R.string.tv_tile_placeholder_text)
        val shutterValue = when (info.shutterQueryState) {
            ShutterCountState.SUCCESS -> info.shutterCountRange
                ?.let { "${it.first}–${it.last}" }
                ?: info.shutterCount.toString()
            ShutterCountState.QUERYING -> getString(R.string.shutter_count_querying)
            else -> placeholder
        }
        val shutterSourceNote = when {
            info.shutterCountSource == ShutterCountSource.CLOUD ->
                getString(R.string.shutter_count_source_cloud)
            info.shutterVerified -> getString(R.string.shutter_count_source_local)
            else -> getString(R.string.shutter_count_source_local_unverified)
        }
        val mechanical = if (info.shutterMechanicalCount in 0 until info.shutterCount) {
            getString(R.string.shutter_count_mechanical, info.shutterMechanicalCount)
        } else ""
        val shutterSub = when (info.shutterQueryState) {
            ShutterCountState.SUCCESS -> shutterSourceNote + mechanical
            ShutterCountState.QUERYING -> null
            ShutterCountState.FAILED -> getString(
                when (info.shutterFailReason) {
                    ShutterFailReason.NO_MEDIA -> R.string.shutter_count_failed_no_media
                    ShutterFailReason.PARSE_FAILED -> R.string.shutter_count_failed_parse
                    ShutterFailReason.CONSENT_REQUIRED -> R.string.shutter_count_failed_consent
                    else -> R.string.shutter_count_failed_read
                }
            )
            ShutterCountState.NONE -> getString(R.string.shutter_count_idle)
        }

        val lensValue = info.lensName.ifBlank { placeholder }
        val lensSpec = if (info.lensFocalMaxMm > 0) {
            val focal = if (info.lensFocalMinMm == info.lensFocalMaxMm) {
                fmtMm(info.lensFocalMinMm)
            } else {
                "${fmtMm(info.lensFocalMinMm)}-${fmtMm(info.lensFocalMaxMm)}"
            }
            val ap = if (info.lensMaxApAtMinFocalX100 == info.lensMaxApAtMaxFocalX100) {
                fmtAp(info.lensMaxApAtMinFocalX100)
            } else {
                "${fmtAp(info.lensMaxApAtMinFocalX100)}-${fmtAp(info.lensMaxApAtMaxFocalX100)}"
            }
            listOf(focal.takeIf { info.lensFocalMinMm > 0 }, ap.takeIf { ap.isNotBlank() })
                .filterNotNull()
                .joinToString(" · ")
        } else ""

        val batteryValue = if (info.batteryLevel >= 0) "${info.batteryLevel}%" else placeholder

        val storageValue: String
        val storageProgress: Float?
        val storageSub: String?
        if (info.storageTotalMb > 0) {
            storageValue = "${formatMb(info.storageFreeMb)} 可用"
            storageProgress = ((info.storageTotalMb - info.storageFreeMb).toFloat() / info.storageTotalMb.toFloat())
                .coerceIn(0f, 1f)
            val shots = (info.storageFreeMb / 25).toInt()
            val card = info.storageDescription.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            storageSub = "约 $shots 张 · 共 ${formatMb(info.storageTotalMb)}$card"
        } else {
            storageValue = placeholder
            storageProgress = null
            storageSub = null
        }

        uiState.update {
            it.copy(
                params = ParamTilesState(
                    shutterValue = shutterValue,
                    shutterSub = shutterSub,
                    shutterClickable = info.shutterQueryState != ShutterCountState.QUERYING,
                    lensValue = lensValue,
                    lensSub = lensSpec.takeIf { info.lensName.isNotBlank() && it.isNotBlank() },
                    batteryValue = batteryValue,
                    storageValue = storageValue,
                    storageProgress = storageProgress,
                    storageSub = storageSub,
                )
            )
        }
    }

    private fun showStaHostRegisterDialog() {
        NlGlass.dialog(requireContext())
            .setTitle("STA 主机注册")
            .setMessage(
                "作用：把本机登记进相机的「信任主机」列表。\n" +
                    "尼康相机在 STA 模式下只接受已注册的主机，没注册过的连接会被相机直接拒绝。\n\n" +
                    "操作（全程只需一次）：\n" +
                    " ① 让相机连上本机热点（或与手机同一路由器），停在「正在等待连接」向导画面；\n" +
                    " ② 点「开始注册」，相机屏幕出现确认提示时按 OK，约 10 秒完成；\n" +
                    " ③ 注册成功后，日常用 STA 连接不需要再做这一步。"
            )
            .setPositiveButton("开始注册") { _, _ -> viewModel.registerStaHost() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun askShutterCloudConsent() {
        NlGlass.dialog(requireContext())
            .setTitle(R.string.shutter_cloud_consent_title)
            .setMessage(R.string.shutter_cloud_consent_message)
            .setNegativeButton(R.string.shutter_cloud_consent_reject, null)
            .setPositiveButton(R.string.shutter_cloud_consent_accept) { _, _ ->
                paramsViewModel.grantShutterCloudConsentAndRetry()
            }
            .show()
    }

    private fun showApWifiDialog() {
        if (apWifiDialog?.isShowing == true) {
            refreshApWifiDialog()
            return
        }
        val builder = NlGlass.dialog(requireContext())
            .setTitle(R.string.dialog_ap_wifi_title)
            .setMessage(R.string.dialog_ap_wifi_message_not_on_ap)
            .setPositiveButton(R.string.dialog_ap_wifi_open_panel) { _, _ ->
                openApWifiPanelFromDialog()
            }
            .setNeutralButton(R.string.dialog_ap_wifi_continue) { _, _ ->
                dismissApWifiDialog()
                setStatusMessage("正在连接相机…")
                viewModel.connectAp()
            }
            .setOnDismissListener { apWifiPollJob?.cancel() }
        apWifiDialog = builder.create()
        apWifiDialog?.show()
        refreshApWifiDialog()
        startApWifiPolling()
    }

    private fun refreshApWifiDialog() {
        val dialog = apWifiDialog ?: return
        val onAp = viewModel.onCameraAp()
        dialog.setMessage(
            if (onAp) getString(R.string.dialog_ap_wifi_message_on_ap)
            else getString(R.string.dialog_ap_wifi_message_not_on_ap)
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            text = if (onAp) "连接相机" else getString(R.string.dialog_ap_wifi_open_panel)
            setOnClickListener {
                if (onAp) {
                    dismissApWifiDialog()
                    setStatusMessage("正在连接相机…")
                    viewModel.connectAp()
                } else {
                    openApWifiPanelFromDialog()
                }
            }
        }
    }

    private fun openApWifiPanelFromDialog() {
        launchApWifiPanel()
        NlFeedback.show(requireContext(), getString(R.string.ap_wifi_panel_opened))
        refreshApWifiDialog()
        if (apWifiPollJob?.isActive != true) startApWifiPolling()
    }

    private fun launchApWifiPanel() {
        val path = launchWifiPanel()
        if (path == "none") {
            val hint = getString(R.string.ap_wifi_panel_unavailable)
            NlFeedback.show(requireContext(), hint)
            setStatusMessage(hint)
            return
        }
        Timber.tag("Dashboard").i("Wi-Fi 入口命中：$path")
        setStatusMessage("请在弹出面板里点相机热点（NIKON_…），连上后会自动开始连接")
    }

    private fun launchWifiPanel(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panelOk = runCatching {
                startActivity(
                    Intent("android.settings.panel.action.WIFI")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
            if (panelOk) return "panel"
        }
        val settingsOk = runCatching {
            startActivity(
                Intent(Settings.ACTION_WIFI_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        return if (settingsOk) "settings" else "none"
    }

    private fun startApWifiPolling() {
        apWifiPollJob?.cancel()
        apWifiPollJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                if (!isAdded || apWifiDialog?.isShowing != true) break
                if (viewModel.onCameraAp()) {
                    NlFeedback.show(requireContext(), "已连接相机热点，正在连接相机…")
                    dismissApWifiDialog()
                    viewModel.connectAp()
                    break
                }
                refreshApWifiDialog()
            }
        }
    }

    private fun dismissApWifiDialog() {
        apWifiPollJob?.cancel()
        apWifiDialog?.setOnDismissListener(null)
        apWifiDialog?.dismiss()
        apWifiDialog = null
    }

    private fun showManualIpDialog() {
        val input = EditText(requireContext()).apply {
            hint = "192.168.1.1 或 192.168.1.1:15740"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val container = LinearLayout(requireContext()).apply {
            setPadding(56, 28, 56, 8)
            addView(input)
        }
        NlGlass.dialog(requireContext())
            .setTitle("手动输入相机 IP")
            .setMessage(
                "STA 模式下请输入相机在同一局域网中的 IP 地址\n" +
                    "（相机机身菜单「网络设置」可查看当前 IP，端口默认 15740 可省略）"
            )
            .setView(container)
            .setPositiveButton("连接") { _, _ ->
                val endpoint = WifiEndpoint.parse(input.text?.toString())
                if (endpoint == null) {
                    setStatusMessage("IP 地址无效，请填写形如 192.168.1.1 的 IPv4 地址")
                    return@setPositiveButton
                }
                setStatusMessage("连接 ${endpoint.display}")
                viewModel.connectToWifiCamera(
                    WifiCameraCandidate(endpoint.host, endpoint.port, "手动相机", "manual")
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) usbDetails?.cancel()
        else if (view != null) refreshVisibleUsb()
    }

    override fun onPause() {
        usbDetails?.cancel()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        refreshVisibleUsb()
        renderApWifiState()
        if (apWifiDialog?.isShowing == true) {
            if (viewModel.onCameraAp()) {
                NlFeedback.show(requireContext(), "已连接相机热点，正在连接相机…")
                dismissApWifiDialog()
                viewModel.connectAp()
            } else {
                refreshApWifiDialog()
            }
        }
    }


    override fun onDestroyView() {
        apWifiPollJob?.cancel()
        apWifiPollJob = null
        dismissApWifiDialog()
        pairingDialog?.dismiss()
        pairingDialog = null
        super.onDestroyView()
    }

    private fun formatRecentTime(time: Long): String {
        if (time <= 0) return "很久前"
        val diff = System.currentTimeMillis() - time
        return when {
            diff < 60_000 -> "刚刚"
            diff < 60 * 60_000 -> "${diff / 60_000} 分钟前"
            diff < 24 * 60 * 60_000 -> "${diff / (60 * 60_000)} 小时前"
            else -> "${diff / (24 * 60 * 60_000)} 天前"
        }
    }

    private fun fmtMm(mm: Double): String =
        if (mm % 1.0 == 0.0) "${mm.toInt()}mm" else String.format("%.1fmm", mm)

    private fun fmtAp(x100: Int): String =
        if (x100 <= 0) "" else "f/" + (
            if (x100 % 100 == 0) (x100 / 100).toString()
            else String.format("%.1f", x100 / 100.0)
        )

    private fun formatMb(mb: Long): String =
        if (mb >= 1024) String.format("%.1f GB", mb / 1024f) else "$mb MB"
}
