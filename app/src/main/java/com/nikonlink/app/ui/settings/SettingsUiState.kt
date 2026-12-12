package com.nikonlink.app.ui.settings

import androidx.compose.runtime.Immutable

@Immutable
data class SettingsUiState(
    val showRawPair: Boolean = false,
    val rawPairMode: String = "",
    /** 取景帧率档位文案（15 帧（省电）/ 30 帧（流畅）），与 [com.nikonlink.app.shared.common.AppSettings.liveViewFps] 同源 */
    val startOnShooting: Boolean = false,
    val usbChunkMiB: Int = 4,
    val usbOpenShooting: Boolean = true,
    val liveViewFpsLabel: String = "",
    val markAutoDownload: Boolean = false,
    val cameraLocationEnabled: Boolean = false,
    val cameraLocationStatusText: String? = null,
    val shareKeepGps: Boolean = false,
    val connectionPreference: String = "",
    val standbyTimeout: String = "",
    val preferWifi5GHz: Boolean = false,
    val conn22Enabled: Boolean = true,
    val glassEnabled: Boolean = false,
    val reduceTransparency: Boolean = false,
    val showLabs: Boolean = false,
    val backgroundRunAllowed: Boolean = false,
    val themeLabel: String = "跟随系统",
    val cacheSizeText: String = "0 MB",
    val updateValueText: String = "",
    val updateHighlight: Boolean = false,
    val updateChecking: Boolean = false,
    val dockBottomPaddingPx: Int = 0,
)

@Immutable
data class SettingsCallbacks(
    val onClickRawPair: () -> Unit,
    val onToggleStartShooting: (Boolean) -> Unit,
    val onClickUsbChunk: () -> Unit,
    val onToggleUsbShooting: (Boolean) -> Unit,
    val onClickLiveViewFps: () -> Unit,
    val onToggleMarkAutoDownload: (Boolean) -> Unit,
    val onToggleCameraLocation: (Boolean) -> Unit,
    val onClickCameraLocationStatus: () -> Unit,
    val onToggleShareKeepGps: (Boolean) -> Unit,
    val onClickGpsExplainer: () -> Unit,
    val onClickConnPref: () -> Unit,
    val onClickStandbyTimeout: () -> Unit,
    val onToggleWifi5G: (Boolean) -> Unit,
    val onToggleConn22: (Boolean) -> Unit,
    val onToggleGlass: (Boolean) -> Unit,
    val onToggleReduceTransparency: (Boolean) -> Unit,
    val onClickConnDiag: () -> Unit,
    val onClickLabs: () -> Unit,
    val onToggleBackgroundRun: (Boolean) -> Unit,
    val onClickTheme: () -> Unit,
    val onClickClearCache: () -> Unit,
    val onClickExportLog: () -> Unit,
    val onClickCheckUpdate: () -> Unit,
    val onClickAbout: () -> Unit,
    val onClickTutorial: () -> Unit,
    val onClickFaq: () -> Unit,
    val onClickFeedback: () -> Unit,
)
