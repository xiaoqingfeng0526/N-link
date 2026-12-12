package com.nikonlink.app.ui.dashboard

import androidx.compose.runtime.Immutable

enum class DashboardMode(val label: String) {
    WIFI_AP("WiFi AP"),
    WIFI_STA("WiFi STA"),
    USB("USB"),
}

@Immutable
data class RecentDeviceUi(
    val id: String,
    val name: String,
    val address: String,
    val timeLabel: String,
)

@Immutable
data class WifiCandidateUi(
    val key: String,
    val name: String,
    val ipAddress: String,
    val port: Int,
    val sourceLabel: String,
)

@Immutable
data class FtpLogUi(
    val text: String,
    val savedOk: Boolean,
)

@Immutable
data class FtpUiState(
    val user: String = "nlink",
    val password: String = "",
    val stateText: String = "未启动",
    val endpointText: String = "—",
    val buttonLabel: String = "启动 FTP 服务器",
    val isListening: Boolean = false,
    val hintText: String? = null,
    val statsText: String? = null,
    val logs: List<FtpLogUi> = emptyList(),
)

@Immutable
data class ParamTilesState(
    val shutterValue: String = "—",
    val shutterSub: String? = null,
    val shutterClickable: Boolean = true,
    val lensValue: String = "—",
    val lensSub: String? = null,
    val batteryValue: String = "—",
    val storageValue: String = "—",
    val storageProgress: Float? = null,
    val storageSub: String? = null,
)

@Immutable
data class DashboardUiState(
    val mode: DashboardMode = DashboardMode.WIFI_AP,
    val isConnected: Boolean = false,
    val isLoading: Boolean = false,
    val connectionBadgeText: String = "未连接",
    val cameraName: String = "Nikon",
    val statusMessage: String = "未连接",
    val showCameraDetailButton: Boolean = false,
    val showActionRow: Boolean = true,
    val showApWifiButton: Boolean = true,
    val showStaManualIpButton: Boolean = false,
    val showCancelConnectButton: Boolean = false,
    val apWifiStateText: String = "",
    val usbStatusText: String = "未检测到 USB 相机",
    val usbErrorText: String? = null,
    val staIsFtpArch: Boolean = false,
    val staIsPhoneHotspot: Boolean = false,
    val staHostRegNeeded: Boolean = false,
    val staHostRegStatusText: String? = null,
    val staHostRegRunning: Boolean = false,
    val ftp: FtpUiState = FtpUiState(),
    val showStaLists: Boolean = false,
    val recentExpanded: Boolean = true,
    val recentDevices: List<RecentDeviceUi> = emptyList(),
    val isWifiScanning: Boolean = false,
    val wifiCandidates: List<WifiCandidateUi> = emptyList(),
    val wifiEmptyHint: String? = null,
    val params: ParamTilesState = ParamTilesState(),
    val dockBottomPaddingPx: Int = 0,
)

@Immutable
data class DashboardCallbacks(
    val onOpenSettings: () -> Unit,
    val onSelectMode: (DashboardMode) -> Unit,
    val onClickDeviceCard: () -> Unit,
    val onClickDisconnect: () -> Unit,
    val onClickCameraDetail: () -> Unit,
    val onClickApWifiConnect: () -> Unit,
    val onClickStaManualIp: () -> Unit,
    val onClickConnect: () -> Unit,
    val onClickCancelConnect: () -> Unit,
    val onSelectStaArch: (isFtp: Boolean) -> Unit,
    val onSelectStaSubMode: (isPhoneHotspot: Boolean) -> Unit,
    val onClickStaHostRegister: () -> Unit,
    val onClickClearHostReg: () -> Unit,
    val onClickFtpToggle: () -> Unit,
    val onClickClearFtpHistory: () -> Unit,
    val onToggleRecentExpanded: () -> Unit,
    val onClickRecentDevice: (id: String) -> Unit,
    val onClickWifiCandidate: (key: String) -> Unit,
    val onClickShutterTile: () -> Unit,
    val onRefresh: () -> Unit,
)
