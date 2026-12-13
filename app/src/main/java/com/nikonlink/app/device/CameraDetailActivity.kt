package com.nikonlink.app.device

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.MainActivity
import com.nikonlink.app.camera.location.CameraLocationStatus
import com.nikonlink.app.camera.location.CameraLocationSyncManager
import com.nikonlink.app.camera.params.CameraInfo
import com.nikonlink.app.camera.params.CameraParameterManager
import com.nikonlink.app.camera.params.ShutterCountState
import com.nikonlink.app.device.ap.ApConnectionService
import com.nikonlink.app.device.connect.ConnectionManager
import com.nikonlink.app.device.model.CameraModelCatalog
import com.nikonlink.app.device.model.ConnectionMetrics
import com.nikonlink.app.device.model.ConnectionState
import com.nikonlink.app.device.model.FirmwareCatalog
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.detail.CameraDetailScreen
import com.nikonlink.app.ui.detail.CameraDetailUiState
import com.nikonlink.app.ui.detail.CapabilityItemUi
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * 相机详情页（P2-2b Compose 迁移：setContent 承载 CameraDetailScreen）。
 */
@AndroidEntryPoint
class CameraDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var params: CameraParameterManager

    @Inject
    lateinit var connectionManager: ConnectionManager

    @Inject
    lateinit var locationSync: CameraLocationSyncManager

    @Inject
    lateinit var ptpSession: PtpSessionManager

    @Inject
    lateinit var usbPtpManager: UsbPtpManager

    @Inject
    lateinit var apConnection: ApConnectionService

    @Inject
    lateinit var settings: AppSettings

    private val uiState = MutableStateFlow(CameraDetailUiState())
    private var info = CameraInfo()
    private var metrics = ConnectionMetrics()
    private var connectionState = ConnectionState.DISCONNECTED
    private var locationStatus: CameraLocationStatus = CameraLocationStatus.Off

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NLinkTheme {
                val state by uiState.collectAsStateWithLifecycle()
                CameraDetailScreen(
                    state = state,
                    onBack = { finish() },
                    onRefresh = { refreshInfo() },
                    onCheckFirmware = { checkFirmware() },
                    onOpenOfficialFirmware = { openOfficialDownloadCenter() },
                    onSyncLocation = { syncLocationNow() },
                    onCopyInfo = { copyCameraInfo() },
                )
            }
        }
        render()
        observe()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun observe() {
        lifecycleScope.launch {
            params.cameraInfo.collect {
                info = it
                render()
            }
        }
        lifecycleScope.launch {
            connectionManager.connectionMetrics.collect {
                metrics = it
                render()
            }
        }
        lifecycleScope.launch {
            connectionManager.connectionState.collect {
                connectionState = it
                render()
            }
        }
        lifecycleScope.launch {
            locationSync.status.collect {
                locationStatus = it
                render()
            }
        }
    }

    private fun render() {
        val connected = isCameraConnected()
        val statusText = when {
            usbPtpManager.isConnected() -> "已连接 · USB 有线"
            apConnection.isConnected() -> "已连接 · Wi-Fi 直连"
            ptpSession.isConnected() && ptpSession.isStaSession -> "已连接 · Wi-Fi STA"
            ptpSession.isConnected() -> "已连接 · Wi-Fi"
            connectionState == ConnectionState.FULLY_CONNECTED -> "已连接"
            connectionState == ConnectionState.CONNECTING ||
                connectionState == ConnectionState.WIFI_UPGRADING -> "正在连接"
            connectionState == ConnectionState.BLE_CONNECTED -> "蓝牙已连接，Wi-Fi 未建立"
            connectionState == ConnectionState.ERROR_WAITING_RETRY -> "连接异常，等待重试"
            else -> "未连接"
        }
        val transport = when {
            usbPtpManager.isConnected() -> "USB 有线"
            apConnection.isConnected() -> "Wi-Fi 直连（相机热点）"
            ptpSession.isConnected() && ptpSession.isStaSession -> "Wi-Fi（相机连路由器）"
            ptpSession.isConnected() -> "Wi-Fi（PTP/IP）"
            metrics.activeChannels.isNotEmpty() -> metrics.activeChannels.joinToString(" + ") {
                when (it.name) {
                    "WIFI" -> "Wi-Fi"
                    "BLE" -> "蓝牙"
                    "USB" -> "USB"
                    else -> it.name
                }
            }
            else -> "—"
        }
        val frequency = if (metrics.wifiFrequencyMhz > 0) {
            "${bandLabel(metrics.wifiFrequencyMhz)} · ${metrics.wifiFrequencyMhz} MHz"
        } else "—"
        val ble = if (metrics.bleRssi != 0) "${metrics.bleRssi} dBm" else "—"
        val firmware = info.firmwareVersion
        val firmwareNote = buildString {
            append(if (firmware.isBlank()) "未读到相机固件版本。" else "当前固件：$firmware")
            append('\n')
            append(FirmwareCatalog.NOTE)
        }
        val ops = ptpSession.lastSupportedOperations.takeIf { ptpSession.isConnected() }
        val capabilities = listOf(
            "实时取景" to listOf(0x9201, 0x9203),
            "触控对焦" to listOf(0x9205, 0x90C1),
            "位置写入" to listOf(PtpConstants.OP_NIKON_UPDATE_LOCATION),
            "短片录制" to listOf(0x920A, 0x920B),
            "主机注册" to listOf(0x952B, 0x935A),
            "存储访问" to listOf(0x1004, 0x1007),
        ).map { (label, required) ->
            CapabilityItemUi(
                label = label,
                supported = ops?.let { set -> required.all { it in set } },
            )
        }
        val capabilityNote = if (ops == null) {
            "当前连接没有读到 Wi-Fi 能力表（USB / AP 连接可能如此），能力显示为未知。"
        } else {
            "能力表来自本次 Wi-Fi 会话的 GetDeviceInfo。"
        }

        uiState.update { current ->
            current.copy(
                displayName = displayName(),
                statusText = statusText,
                isConnected = connected,
                model = info.modelName.ifBlank { connectionManager.sessionCameraModel() ?: "—" },
                firmware = firmware.ifBlank { "—" },
                serial = maskSerial(info.serialNumber),
                lens = info.lensName.ifBlank { "—" },
                shutter = shutterText(),
                battery = if (info.batteryLevel >= 0) "${info.batteryLevel}%" else "—",
                storage = storageText(),
                transport = transport,
                frequency = frequency,
                ble = ble,
                duration = formatDuration(metrics.connectionDuration),
                reconnectCount = "${metrics.reconnectCount} 次",
                firmwareNote = firmwareNote,
                locationStatusText = formatLocationStatus(),
                showSyncLocationButton = settings.cameraLocationEnabled,
                capabilities = capabilities,
                capabilityNote = capabilityNote,
            )
        }
    }

    private fun formatLocationStatus(): String {
        if (!settings.cameraLocationEnabled && locationStatus == CameraLocationStatus.Off) {
            return "未开启。可在「设置 → 位置与隐私」中开启。"
        }
        return when (val status = locationStatus) {
            CameraLocationStatus.Off -> "当前未开启"
            CameraLocationStatus.PermissionMissing -> "缺少定位权限"
            CameraLocationStatus.LocationServiceDisabled -> "系统定位未开启"
            CameraLocationStatus.PausedInBackground -> "仅在 App 使用期间同步"
            CameraLocationStatus.WaitingForCamera -> "等待相机连接"
            CameraLocationStatus.WaitingForIdle -> "USB 正忙，请暂停监看并等待下载完成"
            CameraLocationStatus.ClearPending -> "已停止定位，等待暂停监看和下载完成后清除原机身位置"
            CameraLocationStatus.ClearUnconfirmed -> "旧位置是否清除未知，请检查原机身设置"
            CameraLocationStatus.Locating -> "正在获取位置…"
            is CameraLocationStatus.Synced -> buildString {
                append("最近写入：")
                append(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.atMillis)))
                if (status.accuracyMeters > 0) {
                    append(" · 精度约 ±${status.accuracyMeters.toInt()} m")
                }
            }
            is CameraLocationStatus.Failed ->
                "写入失败（${if (status.code == -1) "无响应" else String.format("0x%04X", status.code)}）"
            CameraLocationStatus.Unsupported -> "当前相机/连接方式不支持位置写入"
        }
    }

    private fun refreshInfo() {
        uiState.update { it.copy(refreshing = true) }
        lifecycleScope.launch {
            runCatching { params.refreshCameraInfoNow() }
                .onFailure { NlFeedback.show(this@CameraDetailActivity, "刷新失败：${it.message ?: "未知原因"}") }
            uiState.update { it.copy(refreshing = false) }
            render()
        }
    }

    private fun checkFirmware() {
        val model = info.modelName.ifBlank { connectionManager.sessionCameraModel() ?: "" }
        val result = FirmwareCatalog.check(model, info.firmwareVersion)
        val body = when (result) {
            is FirmwareCatalog.Result.UpdateAvailable ->
                "相机当前固件：${result.currentVersion}\n" +
                    "内置清单记录：${result.entry.latestVersion}（${result.entry.releasedOn}）\n\n" +
                    "清单显示有更新的版本。请到尼康官方下载中心核对更新说明与升级步骤。"
            is FirmwareCatalog.Result.NotOlderThanCatalog ->
                "相机当前固件：${result.currentVersion}\n" +
                    "内置清单记录：${result.entry.latestVersion}（${result.entry.releasedOn}）\n\n" +
                    "当前版本不早于清单记录。清单可能滞后，仍建议以官网为准。"
            is FirmwareCatalog.Result.UnknownModel ->
                "内置清单未收录该机型（${model.ifBlank { "未知" }}）。\n" +
                    "请到尼康官方下载中心按机型核对最新固件。"
            is FirmwareCatalog.Result.NoVersion ->
                "没有读到相机固件版本，无法比对。\n请先点右上角刷新，或直接到官方下载中心核对。"
        }
        NlGlass.dialog(this)
            .setTitle("检查固件更新")
            .setMessage("$body\n\n${FirmwareCatalog.NOTE}\n\nN-Link 不下载、不刷写固件。")
            .setPositiveButton("打开下载中心") { _, _ -> openOfficialDownloadCenter() }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openOfficialDownloadCenter() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FirmwareCatalog.OFFICIAL_URL)))
        }.onFailure {
            NlFeedback.show(this, "没有可打开网页的应用")
        }
    }

    private fun syncLocationNow() {
        if (!settings.cameraLocationEnabled) {
            NlGlass.dialog(this)
                .setTitle("位置同步未开启")
                .setMessage("请先在「设置 → 位置与隐私」中开启「向相机发送位置信息」。")
                .setPositiveButton("去设置") { _, _ -> openSettingsTab() }
                .setNegativeButton("关闭", null)
                .show()
            return
        }
        uiState.update { it.copy(syncingLocation = true) }
        lifecycleScope.launch {
            val result = locationSync.syncNow()
            uiState.update { it.copy(syncingLocation = false) }
            render()
            when (result) {
                is CameraLocationStatus.Synced -> NlFeedback.show(this@CameraDetailActivity, "已把当前位置写入相机")
                CameraLocationStatus.WaitingForCamera ->
                    NlFeedback.show(this@CameraDetailActivity, "相机未连接，无法写入位置")
                CameraLocationStatus.WaitingForIdle ->
                    NlFeedback.show(this@CameraDetailActivity, "本次未写入，请暂停监看并等下载完成后重试")
                CameraLocationStatus.PermissionMissing -> showPermissionDialog()
                CameraLocationStatus.LocationServiceDisabled -> showLocationServiceDialog()
                CameraLocationStatus.Unsupported ->
                    NlFeedback.show(this@CameraDetailActivity, "当前相机/连接方式不支持位置写入", long = true)
                is CameraLocationStatus.Failed ->
                    NlFeedback.show(this@CameraDetailActivity, "写入失败（${result.code}）", long = true)
                else -> Unit
            }
        }
    }

    private fun copyCameraInfo() {
        val st = uiState.value
        val text = buildString {
            appendLine("N-Link 相机信息")
            appendLine("型号：${st.model}")
            appendLine("固件：${st.firmware}")
            appendLine("序列号：${st.serial}")
            appendLine("连接：${st.transport}")
            appendLine("频段：${st.frequency}")
            appendLine("蓝牙：${st.ble}")
            appendLine("本次时长：${st.duration}")
            appendLine("重连：${st.reconnectCount}")
            appendLine("电池：${st.battery}")
            appendLine("存储：${st.storage}")
            appendLine("镜头：${st.lens}")
            appendLine("快门：${st.shutter}")
            appendLine("位置同步：${st.locationStatusText.replace('\n', ' ')}")
        }.trimEnd()
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("N-Link 相机信息", text))
        NlFeedback.show(this, "已复制相机信息（不含 IP / MAC）")
    }

    private fun showPermissionDialog() {
        NlGlass.dialog(this)
            .setTitle("缺少定位权限")
            .setMessage("位置写入需要定位权限。请到系统设置中授予权限后再试。")
            .setPositiveButton("去设置") { _, _ ->
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null),
                    )
                )
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showLocationServiceDialog() {
        NlGlass.dialog(this)
            .setTitle("系统定位未开启")
            .setMessage("请先在系统设置中打开定位服务。")
            .setPositiveButton("去设置") { _, _ ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openSettingsTab() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
    }

    private fun isCameraConnected(): Boolean =
        usbPtpManager.isConnected() || apConnection.isConnected() || ptpSession.isConnected() ||
            connectionState == ConnectionState.FULLY_CONNECTED ||
            metrics.activeChannels.isNotEmpty()

    private fun displayName(): String =
        CameraModelCatalog.official(info.modelName)
            ?: CameraModelCatalog.official(connectionManager.sessionCameraModel())
            ?: "Nikon"

    private fun shutterText(): String = when (info.shutterQueryState) {
        ShutterCountState.SUCCESS -> {
            val main = info.shutterCountRange
                ?.let { "${it.first}–${it.last}" }
                ?: info.shutterCount.toString()
            val verified = if (info.shutterVerified) "已验证" else "未验证"
            val mechanical = if (info.shutterMechanicalCount in 0 until info.shutterCount) {
                " · 机械 ${info.shutterMechanicalCount}"
            } else ""
            "$main（$verified$mechanical）"
        }
        ShutterCountState.QUERYING -> "查询中…"
        ShutterCountState.FAILED -> "未读到"
        ShutterCountState.NONE -> "—"
    }

    private fun storageText(): String {
        if (info.storageTotalMb <= 0) return "—"
        val free = formatMb(info.storageFreeMb)
        val total = formatMb(info.storageTotalMb)
        val card = info.storageDescription.takeIf { it.isNotBlank() }
        return buildString {
            append("$free 可用 / $total")
            if (card != null) append(" · $card")
        }
    }

    private fun formatMb(mb: Long): String =
        if (mb >= 1024) String.format(Locale.US, "%.1f GB", mb / 1024.0) else "$mb MB"

    private fun formatDuration(ms: Long): String {
        if (ms <= 0) return "—"
        val totalSeconds = ms / 1000
        if (totalSeconds < 60) return "$totalSeconds 秒"
        val minutes = totalSeconds / 60
        if (minutes < 60) return "$minutes 分 ${totalSeconds % 60} 秒"
        return "${minutes / 60} 小时 ${minutes % 60} 分"
    }

    private fun maskSerial(serial: String): String {
        if (serial.isBlank()) return "—"
        return if (serial.length <= 4) "****" else "****${serial.takeLast(4)}"
    }

    private fun bandLabel(freqMhz: Int): String = if (freqMhz >= 5000) "5 GHz" else "2.4 GHz"
}
