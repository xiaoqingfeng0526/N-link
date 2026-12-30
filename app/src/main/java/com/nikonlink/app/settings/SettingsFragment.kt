package com.nikonlink.app.settings

import com.nikonlink.app.shared.common.HistogramCorner
import com.nikonlink.app.shared.ui.glass.optionButtons
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.BuildConfig
import com.nikonlink.app.MainActivity
import com.nikonlink.app.R
import com.nikonlink.app.camera.location.CameraLocationStatus
import com.nikonlink.app.camera.location.CameraLocationSyncManager
import com.nikonlink.app.device.connect.ConnFlags
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.shared.ui.glass.UiFlags
import com.nikonlink.app.shared.update.UpdateChecker
import com.nikonlink.app.shared.update.UpdatePrompt
import com.nikonlink.app.shared.update.UpdateResult
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.component.FieldSettingsDrawer
import com.nikonlink.app.ui.settings.SettingsCallbacks
import com.nikonlink.app.ui.settings.SettingsScreen
import com.nikonlink.app.ui.settings.SettingsUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

/**
 * Tab4 设置与更多（P1 增量迁移：ComposeView 承载 SettingsScreen，业务逻辑与弹窗完全保留）。
 */
@AndroidEntryPoint
class SettingsFragment : Fragment() {

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var eventLogger: AppEventLogger

    @Inject
    lateinit var updateChecker: UpdateChecker

    @Inject
    lateinit var cameraLocationSync: CameraLocationSyncManager

    @Inject
    lateinit var connFlags: ConnFlags

    @Inject
    lateinit var preflight: com.nikonlink.app.device.connect.PreflightGate

    @Inject
    lateinit var connFunnel: com.nikonlink.app.device.connect.ConnFunnel

    @Inject
    lateinit var baselineMetrics: com.nikonlink.app.shared.metrics.BaselineMetrics

    private val uiState = MutableStateFlow(SettingsUiState())

    /** 检查更新防抖时间戳：1.5s 内重复点击忽略（PRD S3 / AC-5） */
    private var lastUpdateClickAt = 0L

    /** 请求进行中：避免防抖窗口过后又叠加请求 */
    private var checkingUpdate = false

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            settings.cameraLocationEnabled = true
            cameraLocationSync.onSettingChanged()
            if (!hasFineLocationPermission()) {
                NlFeedback.show(requireContext(), getString(R.string.camera_location_coarse_only), long = true)
            }
        } else {
            settings.cameraLocationEnabled = false
            cameraLocationSync.onSettingChanged()
            NlGlass.dialog(requireContext())
                .setTitle(R.string.camera_location_permission_title)
                .setMessage(R.string.camera_location_permission_denied)
                .setPositiveButton(R.string.camera_location_open_settings) { _, _ ->
                    openAppSettingsPage()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        refreshCameraLocationUi(cameraLocationSync.status.value)
    }

    private val logExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val packed = eventLogger.packLogsForExport() ?: return@registerForActivityResult
            val diagnostic = runCatching {
                com.nikonlink.app.shared.metrics.DiagnosticSummary.summarize(packed.readText())
            }.getOrElse {
                "===== 诊断摘要（本地规则，不上传）=====\n摘要生成失败：${it.javaClass.simpleName}\n"
            }
            requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                out.write(
                    com.nikonlink.app.shared.privacy.DiagnosticsDisclosure
                        .text(settings.dataHandoffs()).toByteArray()
                )
                out.write(baselineMetrics.render().toByteArray())
                out.write(diagnostic.toByteArray())
                packed.inputStream().use { it.copyTo(out) }
            }
            NlGlass.dialog(requireContext())
                .setTitle("导出成功")
                .setMessage("导出内容说明、指标基线与日志已保存；文件开头写明了这份东西里有哪些字段。")
                .setPositiveButton("确定", null)
                .show()
        }.onFailure { e ->
            Timber.w(e, "Export log failed")
            NlGlass.dialog(requireContext())
                .setTitle("导出失败")
                .setMessage("日志导出失败：${e.message}")
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private val location62 = androidx.compose.runtime.mutableStateOf<Any?>(null)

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
                    val path62 by settings.savePathFlow.collectAsStateWithLifecycle()
                    val diagnostics = eventLogger.usbDiagnostics
                    val detailed by diagnostics.detailed.collectAsStateWithLifecycle()
                    androidx.compose.runtime.LaunchedEffect(detailed) {
                        while (detailed && diagnostics.detailActive()) kotlinx.coroutines.delay(1_000)
                    }
                    val host = this@SettingsFragment.activity as? MainActivity
                    if (host != null && host.settingsVisible) {
                        FieldSettingsDrawer(
                            onDismissRequest = host::returnFromSettings,
                            maxWidth = 920.dp, scrollContent = false,
                        ) { finish ->
                            SettingsScreen(
                                state = state.copy(detailedUsb = detailed, dockBottomPaddingPx = 0, savePath = path62),
                                callbacks = callbacks,
                                onClose = { finish { host.returnFromSettings() } },
                            )
                        }
                        location62.value?.let { request ->
                            androidx.compose.runtime.key(request) {
                                com.nikonlink.app.ui.settings.DownloadPathPreference(
                                    path62, settings, eventLogger,
                                    isCurrent = { location62.value === request && !isHidden && host.settingsVisible },
                                    dismiss = { if (location62.value === request) location62.value = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        restoreState()
        refreshThumbs47()
        viewLifecycleOwner.lifecycleScope.launch {
            cameraLocationSync.status.collect { refreshCameraLocationUi(it) }
        }
    }

    private fun restoreState() {
        val ctx = context ?: return
        val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
        uiState.value = SettingsUiState(
            showRawPair = UiFlags.rawPairEnabled(ctx),
            rawPairMode = settings.rawPairDownloadMode,
            startOnShooting = settings.startOnShooting,
            usbChunkMiB = settings.usbChunkMiB,
            usbOpenShooting = settings.usbOpenShooting,
            liveViewFpsLabel = settings.liveViewFpsLabel,
            histogramCorner = settings.chartPlacementLabel,
            markAutoDownload = settings.markAutoDownload,
            cameraLocationEnabled = settings.cameraLocationEnabled,
            cameraLocationStatusText = formatCameraLocationStatus(cameraLocationSync.status.value),
            shareKeepGps = settings.shareKeepGps,
            connectionPreference = settings.connectionPreference,
            standbyTimeout = standbyTimeoutLabel(settings.standbyTimeoutSeconds),
            preferWifi5GHz = settings.preferWifi5GHz,
            conn22Enabled = connFlags.masterEnabled(),
            glassEnabled = UiFlags.glassEnabled(ctx),
            reduceTransparency = UiFlags.reduceTransparency(ctx),
            showLabs = BuildConfig.DEBUG,
            backgroundRunAllowed = isBackgroundRunAllowed(),
            themeLabel = currentThemeLabel(),
            cacheSizeText = "统计中…",
            updateValueText = BuildConfig.VERSION_NAME,
            updateHighlight = false,
            updateChecking = checkingUpdate,
            dockBottomPaddingPx = dockSpace,
        )
    }

    private fun buildCallbacks(): SettingsCallbacks = SettingsCallbacks(
        onClickDownloadPath = {
            if (!isHidden && (activity as? MainActivity)?.settingsVisible == true) location62.value = Any()
        },
        onClickRawPair = {
            singleChoice(
                "RAW+JPEG 下载方式",
                arrayOf(
                    AppSettings.RAW_PAIR_MODE_BOTH,
                    AppSettings.RAW_PAIR_MODE_RAW,
                    AppSettings.RAW_PAIR_MODE_JPEG,
                ),
                settings.rawPairDownloadMode,
            ) { picked ->
                settings.rawPairDownloadMode = picked
                uiState.update { it.copy(rawPairMode = picked) }
                eventLogger.event("setting", "key" to "raw_pair_mode", "value" to picked)
            }
        },
        onToggleStartShooting = { enabled ->
            settings.startOnShooting = enabled
            uiState.update { it.copy(startOnShooting = enabled) }
        },
        onClickHistogramCorner = {
            val choices = HistogramCorner.entries
            singleChoice("选择预设将重置横竖屏拖动位置", choices.map { it.label }.toTypedArray() + "恢复默认位置",
                settings.chartPlacementLabel) { selected ->
                settings.histogramCorner = choices.firstOrNull { it.label == selected } ?: HistogramCorner.TOP_START
                uiState.update { it.copy(histogramCorner = settings.chartPlacementLabel) }
            }
        },
        onClickUsbChunk = {
            val sizes = listOf(1, 4, 8)
            NlGlass.dialog(requireContext()).setTitle("USB 下载分块")
                .setSingleChoiceItems(arrayOf("1 MiB · 兼容", "4 MiB · 默认", "8 MiB · 减少往返"),
                    sizes.indexOf(settings.usbChunkMiB)) { dialog, index ->
                    settings.usbChunkMiB = sizes[index]
                    uiState.update { it.copy(usbChunkMiB = sizes[index]) }
                    dialog.dismiss()
                }.show()
        },
        onToggleUsbShooting = { enabled ->
            settings.usbOpenShooting = enabled
            uiState.update { it.copy(usbOpenShooting = enabled) }
        },
        onClickLiveViewFps = {
            // 取景帧率两档：15 省电（66ms，旧行为）/ 30 流畅（USB 连续拉取）。
            // 写进 AppSettings 即刻生效 —— 取流循环每轮现读该值，不用重进监看。
            singleChoice(
                "取景帧率",
                arrayOf(AppSettings.LIVE_VIEW_FPS_15_LABEL, AppSettings.LIVE_VIEW_FPS_30_LABEL),
                settings.liveViewFpsLabel,
            ) { picked ->
                settings.liveViewFps = if (picked == AppSettings.LIVE_VIEW_FPS_15_LABEL) {
                    AppSettings.LIVE_VIEW_FPS_15
                } else {
                    AppSettings.LIVE_VIEW_FPS_30
                }
                val applied = AppSettings.liveViewFpsLabelOf(settings.liveViewFps)
                uiState.update { it.copy(liveViewFpsLabel = applied) }
                eventLogger.event("setting", "key" to "live_view_fps", "value" to applied)
            }
        },
        onToggleMarkAutoDownload = { checked ->
            settings.markAutoDownload = checked
            uiState.update { it.copy(markAutoDownload = checked) }
            eventLogger.event("setting", "key" to "mark_auto_download", "value" to checked)
        },
        onToggleCameraLocation = { checked ->
            if (checked) {
                enableCameraLocation()
            } else {
                settings.cameraLocationEnabled = false
                cameraLocationSync.onSettingChanged()
                refreshCameraLocationUi(cameraLocationSync.status.value)
                eventLogger.event("setting", "key" to "camera_location", "value" to false)
            }
        },
        onClickCameraLocationStatus = { handleCameraLocationStatusClick() },
        onToggleShareKeepGps = { checked ->
            settings.shareKeepGps = checked
            uiState.update { it.copy(shareKeepGps = checked) }
            eventLogger.event("setting", "key" to "share_keep_gps", "value" to checked)
        },
        onClickGpsExplainer = { showGpsExplainer() },
        onClickConnPref = {
            singleChoice(
                "连接偏好",
                arrayOf(AppSettings.CONN_PREF_USB, AppSettings.CONN_PREF_WIFI),
                settings.connectionPreference,
            ) { picked ->
                settings.connectionPreference = picked
                uiState.update { it.copy(connectionPreference = picked) }
            }
        },
        onClickStandbyTimeout = {
            val options = STANDBY_TIMEOUT_OPTIONS.map { standbyTimeoutLabel(it) }.toTypedArray()
            singleChoice(
                getString(R.string.txt_相机待机等待),
                options,
                standbyTimeoutLabel(settings.standbyTimeoutSeconds),
            ) { picked ->
                val seconds = STANDBY_TIMEOUT_OPTIONS[options.indexOf(picked).coerceAtLeast(0)]
                settings.standbyTimeoutSeconds = seconds
                uiState.update { it.copy(standbyTimeout = standbyTimeoutLabel(seconds)) }
                eventLogger.event("setting", "key" to "standby_timeout", "value" to seconds)
            }
        },
        onToggleWifi5G = { checked ->
            settings.preferWifi5GHz = checked
            uiState.update { it.copy(preferWifi5GHz = checked) }
            eventLogger.event("setting", "key" to "wifi_band_5g_prefer", "value" to checked)
        },
        onToggleConn22 = { checked ->
            connFlags.setMasterEnabled(checked)
            uiState.update { it.copy(conn22Enabled = checked) }
            eventLogger.event("setting", "key" to "conn22_enabled", "value" to checked)
            NlFeedback.show(
                requireContext(),
                if (checked) "已启用 v2.2 连接改进"
                else "已回退到 v2.1.1 连接行为（热点网络部分需重进 App 生效）",
                long = true,
            )
        },
        onToggleGlass = { checked ->
            UiFlags.set(requireContext(), UiFlags.CLASSIC, !checked)
            uiState.update { it.copy(glassEnabled = checked) }
            eventLogger.event("setting", "key" to "glass_enabled", "value" to checked)
            NlFeedback.show(
                requireContext(),
                if (checked) "已启用液态玻璃视觉" else "已回到经典外观（v2.2 视觉）",
            )
        },
        onToggleReduceTransparency = { checked ->
            UiFlags.set(requireContext(), UiFlags.REDUCE_TRANSPARENCY, checked)
            uiState.update { it.copy(reduceTransparency = checked) }
            eventLogger.event("setting", "key" to "glass_reduce_transparency", "value" to checked)
        },
        onClickConnDiag = { showConnDiagDialog() },
        onToggleDetailedUsb = { eventLogger.usbDiagnostics.setDetail(it) },
        onClickLabs = { showLabFlagsDialog() },
        onToggleBackgroundRun = { checked ->
            eventLogger.event("setting", "key" to "background_run", "value" to checked)
            if (checked) {
                if (!isBackgroundRunAllowed()) requestBackgroundRun()
            } else {
                showDisableBackgroundRunDialog()
            }
            uiState.update { it.copy(backgroundRunAllowed = isBackgroundRunAllowed()) }
        },
        onClickTheme = {
            val options = arrayOf("跟随系统", "浅色", "深色")
            NlGlass.dialog(requireContext())
                .setTitle("深浅色模式")
                .optionButtons(options) { _, which ->
                    AppCompatDelegate.setDefaultNightMode(
                        when (which) {
                            1 -> AppCompatDelegate.MODE_NIGHT_NO
                            2 -> AppCompatDelegate.MODE_NIGHT_YES
                            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        }
                    )
                    uiState.update { it.copy(themeLabel = options[which]) }
                }
                .show()
        },
        onClickClearCache = {
            NlGlass.dialog(requireContext())
                .setTitle("清除缓存")
                .setMessage("只清除至少 24 小时未访问或更新的相册缩略图。下载、模型、出片任务与原片都会保留。")
                .setPositiveButton("清除") { _, _ ->
                    refreshThumbs47(clear = true)
                }
                .setNegativeButton("取消", null)
                .show()
        },
        onClickExportLog = {
            eventLogger.event("setting", "key" to "export_log")
            logExportLauncher.launch("n-link_logs_${System.currentTimeMillis()}.txt")
        },
        onClickCheckUpdate = { checkUpdate() },
        onClickAbout = { showAboutDialog() },
        onClickTutorial = { showTutorialDialog() },
        onClickFaq = { showFaqDialog() },
        onClickFeedback = { showFeedbackDialog() },
    )

    /**
     * 相机待机等待上限的可选项（秒；0 = 不超时）。默认 10 分钟。
     * 排序按「由短到长」，最后才是「不超时」——那是最省心也最费电的一档。
     */
    private val STANDBY_TIMEOUT_OPTIONS = intArrayOf(180, 300, 600, 1800, 0)

    private fun standbyTimeoutLabel(seconds: Int): String =
        if (seconds <= 0) {
            getString(R.string.standby_timeout_off)
        } else {
            getString(R.string.standby_timeout_minutes, seconds / 60)
        }

    private fun currentThemeLabel(): String = when (AppCompatDelegate.getDefaultNightMode()) {
        AppCompatDelegate.MODE_NIGHT_NO -> "浅色"
        AppCompatDelegate.MODE_NIGHT_YES -> "深色"
        else -> "跟随系统"
    }

    private fun showConnDiagDialog() {
        val body = buildString {
            appendLine("【环境检查】（✗ 会直接阻断连接，! 为提醒）")
            preflight.checkAll(com.nikonlink.app.device.connect.PreflightGate.CHANNEL_WIFI)
                .forEach { item ->
                    val mark = when {
                        item.ok -> "✓"
                        item.blocking -> "✗"
                        else -> "!"
                    }
                    appendLine("$mark ${item.label}")
                }
            appendLine()
            appendLine("【最近连接尝试】（每台设备保留 12 次，仅存内存）")
            appendLine(connFunnel.render())
        }
        val text = android.widget.TextView(requireContext()).apply {
            this.text = body
            setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_PX,
                resources.getDimensionPixelSize(R.dimen.font_nav).toFloat(),
            )
            setPadding(48, 24, 48, 24)
            setTextIsSelectable(true)
        }
        NlGlass.dialog(requireContext())
            .setTitle("连接诊断")
            .setView(android.widget.ScrollView(requireContext()).apply { addView(text) })
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun showAboutDialog() {
        val header = "为尼康 Z 系列微单打造的第三方连接应用：" +
            "永不断联的双通道连接、高速传输、遥控拍摄与实时监看。\n\n"
        val dialog = NlGlass.dialog(requireContext())
            .setTitle("关于 N-Link")
            .setMessage(header + "正在读取本机安装包…")
            .setPositiveButton("确定", null)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val text = header + withContext(Dispatchers.Default) { packageSelfCheckText() }
            runCatching { if (dialog.isShowing) dialog.setMessage(text) }
        }
    }

    private fun showTutorialDialog() {
        NlGlass.dialog(requireContext()).setTitle("使用教程")
            .setMessage(
                "【设备】连接相机\n" +
                    " · WiFi AP：相机开启热点 → 点同一行的「连接相机 Wi-Fi」连上相机热点" +
                    "（拉系统 Wi-Fi 面板，密码见相机屏幕）→ 点「连接相机」，" +
                    "在相机配对画面按 OK；已经在热点上时直接点「连接相机」即可，不必先扫描\n" +
                    " · WiFi STA：相机连上路由器或手机热点 → 点「连接相机」自动搜索并接续；" +
                    "扫不到时用同一行的「手动输入相机 IP」直接填地址\n" +
                    "   选「连接手机热点」时，手机不用连着任何 WiFi —— 手机自己就是热点，" +
                    "让相机加进来即可\n" +
                    "   首次使用要先做一次「STA 主机注册」（按钮就在 WiFi STA 页签里，" +
                    "详见设备页的 STA 连接教程）\n" +
                    " · USB：用支持数据的 C to C 线连接，相机 USB 模式设为 MTP/PTP，" +
                    "在系统弹窗里允许访问\n" +
                    " · 设备页下方四格是机身读数：快门次数 / 镜头 / 电池电量 / 存储卡" +
                    "（含剩余可拍张数），连上后自动填\n\n" +
                    "【相册】浏览与下载\n" +
                    " · 底部标签切换 相机照片 / 已标记 / 本地照片\n" +
                    " · 长按照片进入多选，可批量下载 / 标记 / 分享 / 删除\n" +
                    " · 下载画质、保存路径在「设置 → 传输设置」里改\n\n" +
                    "【拍摄】遥控与监看\n" +
                    " · 点「开始监看」进入实时取景，可调光圈 / 快门 / ISO / 白平衡\n" +
                    " · B 门长曝光与间隔拍摄在「更多动作」里\n\n" +
                    "连接遇到问题时，设备页每个连接模式卡片里都有对应的排查提示。"
            )
            .setPositiveButton("确定", null)
            .show()
    }

    private fun showFaqDialog() {
        NlGlass.dialog(requireContext()).setTitle("常见问题")
            .setMessage(
                "Q: WiFi 搜不到相机？\n" +
                    "A: ① 相机是否停在 WiFi 等待画面（AP 是热点已开启，STA 是「正在等待连接」）；\n" +
                    "   ② 手机和相机是否在同一网络（AP 连相机热点，STA 连同一路由器或同一热点）；\n" +
                    "   ③ 手机是否开了 VPN、路由器是否开了 AP 隔离 —— 两者都会挡掉设备发现；\n" +
                    "   ④ 都确认过还是搜不到，点「手动输入相机 IP」按机身「网络设置」里的地址直连。\n\n" +
                    "Q: 用「连接手机热点」时，手机 WiFi 是关着的，能连吗？\n" +
                    "A: 能。那种接法下手机自己就是热点，不需要连着任何 WiFi —— " +
                    "让相机加入手机热点、停在等待画面，回设备页点「连接相机」即可。\n\n" +
                    "Q: STA 连接被相机拒绝（提示「相机未接受本次连接」）？\n" +
                    "A: 相机只接受已注册的主机。在设备页「WiFi STA」标签点「STA 主机注册」" +
                    "完成一次注册（相机屏幕按 OK，约 10 秒，全程只需一次），再回 STA 连接。\n" +
                    "   机身只开自己热点、连不上路由器时，可先在「WiFi AP」标签连上相机热点再回来注册。\n\n" +
                    "Q: 连接成功但相机没反应 / 操作不生效？\n" +
                    "A: AP 直连要在相机配对画面按 OK 确认；USB 要在系统弹窗里允许访问。" +
                    "遥控拍摄需要相机处于联机状态，回放或熄屏时操作不会生效。\n\n" +
                    "Q: USB 连接失败 / 完全没反应？\n" +
                    "A: ① 相机 USB 模式设为 MTP / PTP；\n" +
                    "   ② 换一根确认能传数据的 C to C 线（很多充电线不传数据）；\n" +
                    "   ③ 系统弹窗里允许 N-Link 访问 USB 设备。\n\n" +
                    "Q: 下载的照片保存在哪？\n" +
                    "A: 看「设置 → 传输设置 → 默认保存路径」：系统相册（DCIM/N-Link）" +
                    "或 Download 目录（Download/N-Link）。\n\n" +
                    "Q: NEF（RAW）照片打不开？\n" +
                    "A: 手机自带相册对 NEF 的支持有限。需要 RAW 时可在" +
                    "「设置 → 传输设置 → RAW+JPEG 下载方式」选择成对下载：" +
                    "JPEG 用来看，NEF 用来存。"
            )
            .setPositiveButton("确定", null)
            .show()
    }

    private class LabFlag(
        val key: String,
        val label: String,
        val read: () -> Boolean,
        val write: (Boolean) -> Unit,
    )

    private fun labFlags(): List<LabFlag> {
        val c = requireContext()
        return listOf(
            LabFlag(
                ConnFlags.EVENT_SILENCE_HOLD, "传输期间容忍 event 静默（FR-04，默认关）",
                { connFlags.isEnabled(ConnFlags.EVENT_SILENCE_HOLD) },
                { connFlags.setEnabled(ConnFlags.EVENT_SILENCE_HOLD, it) },
            ),
            LabFlag(
                ConnFlags.GIVEUP_FLOOR, "放弃前先等够 120s（FR-22；关=连续 3 次不可达立即判死）",
                { connFlags.isEnabled(ConnFlags.GIVEUP_FLOOR) },
                { connFlags.setEnabled(ConnFlags.GIVEUP_FLOOR, it) },
            ),
            LabFlag(
                ConnFlags.FUNNEL_CLOSE_ON_IGNORE, "C-N1 拦下的自动重连也收口漏斗（关=回到留下 59s 幽灵轮次）",
                { connFlags.isEnabled(ConnFlags.FUNNEL_CLOSE_ON_IGNORE) },
                { connFlags.setEnabled(ConnFlags.FUNNEL_CLOSE_ON_IGNORE, it) },
            ),
            LabFlag(
                ConnFlags.TOPO_FAIL_NO_COOLDOWN, "C-N2 掉线/DHCP 类失败不记兜底地址冷却（关=自动重连被 180s 拦死）",
                { connFlags.isEnabled(ConnFlags.TOPO_FAIL_NO_COOLDOWN) },
                { connFlags.setEnabled(ConnFlags.TOPO_FAIL_NO_COOLDOWN, it) },
            ),
            LabFlag(
                ConnFlags.AP_REDISCOVER_SAME_HOST, "C-N3 相机热点上允许接续同一地址（关=扫到同址相机当没发现）",
                { connFlags.isEnabled(ConnFlags.AP_REDISCOVER_SAME_HOST) },
                { connFlags.setEnabled(ConnFlags.AP_REDISCOVER_SAME_HOST, it) },
            ),
            LabFlag(
                ConnFlags.AP_ENONET_FAST_CLOSE, "C-N4 ENONET 即刻收口（关=掉线后仍烧满 28~32s 才报）",
                { connFlags.isEnabled(ConnFlags.AP_ENONET_FAST_CLOSE) },
                { connFlags.setEnabled(ConnFlags.AP_ENONET_FAST_CLOSE, it) },
            ),
            LabFlag(
                ConnFlags.AP_REDISCOVER_REARM, "C-N5 用户点一次就重新武装自动重发现（关=一辈子只跑一次）",
                { connFlags.isEnabled(ConnFlags.AP_REDISCOVER_REARM) },
                { connFlags.setEnabled(ConnFlags.AP_REDISCOVER_REARM, it) },
            ),
            LabFlag(
                ConnFlags.AP_LV_PROFILE_ALIGN,
                "AP 监看不写 0xD1AC 档位（对齐参考实现；关=回到开播前硬写 3）",
                { connFlags.isEnabled(ConnFlags.AP_LV_PROFILE_ALIGN) },
                { connFlags.setEnabled(ConnFlags.AP_LV_PROFILE_ALIGN, it) },
            ),
            LabFlag(
                UiFlags.PROTECT_SELECT, "「已保护 / 已筛选」筛选（FR-16，默认开）",
                { UiFlags.protectSelectEnabled(c) },
                { UiFlags.set(c, UiFlags.PROTECT_SELECT, it) },
            ),
            LabFlag(
                UiFlags.TONE_TOOLS, "影调工具·伪彩/波形（FR-13，默认开）",
                { UiFlags.toneToolsEnabled(c) },
                { UiFlags.set(c, UiFlags.TONE_TOOLS, it) },
            ),
            LabFlag(
                UiFlags.RAW_PAIR, "RAW+JPEG 合成一条（FR-17，默认关）",
                { UiFlags.rawPairEnabled(c) },
                {
                    UiFlags.set(c, UiFlags.RAW_PAIR, it)
                    uiState.update { st -> st.copy(showRawPair = it) }
                },
            ),
        )
    }

    private fun showLabFlagsDialog() {
        val column = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 8, 48, 8)
        }
        labFlags().forEach { flag ->
            column.addView(android.widget.CheckBox(requireContext()).apply {
                text = flag.label
                textSize = 14f
                setPadding(0, 12, 0, 12)
                isChecked = flag.read()
                setOnCheckedChangeListener { _, checked ->
                    flag.write(checked)
                    eventLogger.event("lab_flag", "key" to flag.key, "value" to checked)
                }
            })
        }
        NlGlass.dialog(requireContext())
            .setTitle("开发选项（仅调试包）")
            .setMessage(
                "关掉即回到该功能之前的行为，用于真机 A/B 对照。" +
                    "连接类还要设置页的「v2.2 连接改进」总闸开着才生效；" +
                    "相册标签与快门类改动要重进对应页面或重连一次才看得出来。"
            )
            .setView(android.widget.ScrollView(requireContext()).apply { addView(column) })
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun packageSelfCheckText(): String {
        val ctx = requireContext()
        val apk = java.io.File(ctx.applicationInfo.sourceDir)
        val info = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        return com.nikonlink.app.shared.metrics.PackageSelfCheck.describe(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            debuggable = BuildConfig.DEBUG,
            apkBytes = if (apk.isFile) apk.length() else 0L,
            apkDigest = com.nikonlink.app.shared.metrics.PackageSelfCheck.sha256(apk),
            installedAtMillis = info?.lastUpdateTime ?: 0L,
        )
    }

    private fun showFeedbackDialog() {
        val groupNumber = getString(R.string.feedback_qq_group_number)
        NlGlass.dialog(requireContext())
            .setTitle(R.string.feedback_qq_group_title)
            .setMessage(getString(R.string.feedback_qq_group_message, groupNumber))
            .setPositiveButton("加入 QQ 群") { _, _ -> joinQqGroup(groupNumber) }
            .setNeutralButton(R.string.feedback_copy_group_number) { _, _ -> copyQqGroupNumber(groupNumber) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun copyQqGroupNumber(groupNumber: String) {
        val ok = runCatching {
            val manager = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("QQ 群号", groupNumber))
        }.isSuccess
        if (!ok || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            toast(if (ok) getString(R.string.feedback_copied) else getString(R.string.feedback_copy_failed))
        }
    }

    private fun joinQqGroup(groupNumber: String) {
        eventLogger.event("setting", "key" to "feedback_join_qq")
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("mqqwpa://im/chat?chat_type=group&uin=$groupNumber&version=1"),
        )
        val hasQq = runCatching {
            requireContext().packageManager.queryIntentActivities(intent, 0)
        }.getOrDefault(emptyList()).isNotEmpty()

        if (hasQq && runCatching { startActivity(intent) }.isSuccess) return
        Timber.w("Launch QQ group failed or QQ not installed, fallback to manual hint")
        showQqNotInstalledDialog(groupNumber)
    }

    private fun showQqNotInstalledDialog(groupNumber: String) {
        NlGlass.dialog(requireContext())
            .setTitle(R.string.feedback_qq_not_installed)
            .setMessage(getString(R.string.feedback_qq_not_installed_message, groupNumber))
            .setPositiveButton(R.string.feedback_copy_group_number) { _, _ -> copyQqGroupNumber(groupNumber) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun checkUpdate() {
        val now = System.currentTimeMillis()
        if (checkingUpdate || now - lastUpdateClickAt < UPDATE_CHECK_DEBOUNCE_MS) return
        lastUpdateClickAt = now
        checkingUpdate = true

        uiState.update { it.copy(updateValueText = "检查中…", updateChecking = true, updateHighlight = false) }
        eventLogger.event("setting", "key" to "check_update")

        viewLifecycleOwner.lifecycleScope.launch {
            val result = updateChecker.check(BuildConfig.VERSION_NAME)
            checkingUpdate = false
            if (!isAdded) return@launch
            when (result) {
                UpdateResult.UpToDate -> {
                    uiState.update {
                        it.copy(
                            updateValueText = "已是最新",
                            updateHighlight = false,
                            updateChecking = false,
                        )
                    }
                    toast("已是最新版本")
                }

                is UpdateResult.Available -> {
                    uiState.update {
                        it.copy(
                            updateValueText = "发现 ${result.versionLabel}",
                            updateHighlight = true,
                            updateChecking = false,
                        )
                    }
                    showUpdateDialog(result)
                }

                is UpdateResult.Failed -> {
                    uiState.update {
                        it.copy(
                            updateValueText = BuildConfig.VERSION_NAME,
                            updateHighlight = false,
                            updateChecking = false,
                        )
                    }
                    toast(result.reason.message)
                    if (result.reason.offerReleasePage) showReleasePageDialog()
                }
            }
        }
    }

    private fun showUpdateDialog(result: UpdateResult.Available) {
        UpdatePrompt.showIfNotShowing(requireContext(), eventLogger, result)
    }

    private fun showReleasePageDialog() {
        NlGlass.dialog(requireContext())
            .setTitle("检查更新")
            .setMessage("可前往 GitHub 发布页手动查看最新版本。")
            .setPositiveButton("前往发布页") { _, _ -> openUrl(UpdateChecker.RELEASES_PAGE_URL) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openUrl(url: String) {
        UpdatePrompt.openUrl(requireContext(), eventLogger, url)
    }

    private fun toast(text: String) {
        NlFeedback.show(requireContext(), text)
    }

    // ==================== 位置与隐私 ====================

    private fun enableCameraLocation() {
        if (!hasLocationPermission()) {
            uiState.update { it.copy(cameraLocationEnabled = true) }
            locationPermissionLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        settings.cameraLocationEnabled = true
        cameraLocationSync.onSettingChanged()
        refreshCameraLocationUi(cameraLocationSync.status.value)
        eventLogger.event("setting", "key" to "camera_location", "value" to true)
        if (!hasFineLocationPermission()) {
            NlFeedback.show(requireContext(), getString(R.string.camera_location_coarse_only), long = true)
        }
        if (!isLocationServiceEnabled()) {
            NlGlass.dialog(requireContext())
                .setTitle(R.string.camera_location_service_title)
                .setMessage(R.string.camera_location_service_message)
                .setPositiveButton(R.string.camera_location_open_settings) { _, _ ->
                    openLocationSettingsPage()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun refreshCameraLocationUi(status: CameraLocationStatus) {
        if (!isAdded) return
        uiState.update {
            it.copy(
                cameraLocationEnabled = settings.cameraLocationEnabled,
                cameraLocationStatusText = formatCameraLocationStatus(status),
            )
        }
    }

    private fun formatCameraLocationStatus(status: CameraLocationStatus): String? {
        if (!settings.cameraLocationEnabled && status is CameraLocationStatus.Off) {
            return null
        }
        return when (status) {
            CameraLocationStatus.Off -> getString(R.string.camera_location_status_off)
            CameraLocationStatus.PermissionMissing ->
                getString(R.string.camera_location_status_permission_missing)
            CameraLocationStatus.LocationServiceDisabled ->
                getString(R.string.camera_location_status_service_disabled)
            CameraLocationStatus.PausedInBackground ->
                getString(R.string.camera_location_status_paused)
            CameraLocationStatus.WaitingForCamera ->
                getString(R.string.camera_location_status_waiting_camera)
            CameraLocationStatus.WaitingForIdle -> "USB 正忙，暂停监看并等下载完成后自动同步"
            CameraLocationStatus.ClearPending -> "已停止定位，等待暂停监看和下载完成后清除原机身位置"
            CameraLocationStatus.ClearUnconfirmed -> "未确认清除旧位置，请检查原机身设置"
            CameraLocationStatus.Locating -> getString(R.string.camera_location_status_locating)
            is CameraLocationStatus.Synced -> getString(
                R.string.camera_location_status_synced,
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.atMillis)),
            )
            is CameraLocationStatus.Failed -> getString(
                R.string.camera_location_status_failed,
                if (status.code == -1) "无响应" else String.format("0x%04X", status.code),
            )
            CameraLocationStatus.Unsupported ->
                getString(R.string.camera_location_status_unsupported)
        }
    }

    private fun handleCameraLocationStatusClick() {
        when (cameraLocationSync.status.value) {
            CameraLocationStatus.PermissionMissing -> {
                if (hasLocationPermission()) {
                    cameraLocationSync.onSettingChanged()
                } else {
                    locationPermissionLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }
            CameraLocationStatus.LocationServiceDisabled -> openLocationSettingsPage()
            else -> Unit
        }
    }

    private fun showGpsExplainer() {
        NlGlass.dialog(requireContext())
            .setTitle(R.string.gps_explainer_title)
            .setMessage(R.string.gps_explainer_body)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            requireContext(),
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                requireContext(),
                android.Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            requireContext(),
            android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    private fun isLocationServiceEnabled(): Boolean {
        val lm = requireContext().getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return runCatching { lm.isLocationEnabled }.getOrDefault(false)
    }

    private fun openLocationSettingsPage() {
        runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            .onFailure { toast("无法打开系统定位设置") }
    }

    private fun openAppSettingsPage() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().packageName, null),
                )
            )
        }.onFailure { toast("无法打开应用设置") }
    }

    private fun singleChoice(
        title: String,
        options: Array<String>,
        current: String,
        onPick: (String) -> Unit,
    ) {
        val checkedIdx = options.indexOf(current).coerceAtLeast(0)
        var selection = checkedIdx
        NlGlass.dialog(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(options, checkedIdx) { _, which -> selection = which }
            .setPositiveButton("确定") { _, _ -> onPick(options[selection]) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun isBackgroundRunAllowed(): Boolean {
        val ctx = context ?: return false
        return ctx.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    }

    private fun requestBackgroundRun() {
        val ctx = requireContext()
        val packageUri = Uri.parse("package:${ctx.packageName}")
        val opened = runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri))
        }.isSuccess
        if (!opened) {
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
            }.onFailure { NlFeedback.show(ctx, "无法打开系统设置，请手动在电池设置中允许后台运行") }
        }
    }

    private fun showDisableBackgroundRunDialog() {
        NlGlass.dialog(requireContext())
            .setTitle("关闭后台运行")
            .setMessage("系统不允许应用自行撤销后台运行权限。请在系统电池设置中把 N-Link 移出「不优化 / 无限制」列表。")
            .setPositiveButton("去设置") { _, _ ->
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure { NlFeedback.show(requireContext(), "无法打开系统设置") }
            }
            .setNegativeButton("取消", null)
            .setOnDismissListener {
                uiState.update { it.copy(backgroundRunAllowed = isBackgroundRunAllowed()) }
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        uiState.update {
            it.copy(
                backgroundRunAllowed = isBackgroundRunAllowed(),
                cameraLocationEnabled = settings.cameraLocationEnabled,
                cameraLocationStatusText = formatCameraLocationStatus(cameraLocationSync.status.value),
            )
        }
    }

    private var thumbJob47: kotlinx.coroutines.Job? = null

    private fun refreshThumbs47(clear: Boolean = false) {
        val app = context?.applicationContext ?: return
        if (view == null || thumbJob47?.isActive == true && !clear) return
        thumbJob47?.cancel()
        thumbJob47 = viewLifecycleOwner.lifecycleScope.launch {
            uiState.update { it.copy(cacheSizeText = if (clear) "正在清理…" else "统计中…") }
            val result = try {
                withContext(Dispatchers.IO) {
                    IdleThumbs47.inspect(app.cacheDir, clear) { coroutineContext.ensureActive() }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            uiState.update { it.copy(cacheSizeText = result?.let { r -> formatThumbs47(r.remaining) } ?: "暂不可用") }
            if (clear) {
                eventLogger.event("setting", "key" to "clear_idle_thumbnails", "removed" to (result?.removed ?: -1L))
                NlFeedback.show(requireContext(), result?.let {
                    "已清除 " + formatThumbs47(it.removed) + "，剩余可清理 " + formatThumbs47(it.remaining)
                } ?: "无法核对缩略图缓存，请稍后重试")
            }
        }
    }

    private fun formatThumbs47(size: Long): String = when {
        size >= 1024 * 1024 -> (size / 1024 / 1024).toString() + " MB"
        size >= 1024 -> (size / 1024).toString() + " KB"
        else -> size.toString() + " B"
    }

    override fun onDestroyView() {
        UiFlags.unobserve(this)
        location62.value = null
        super.onDestroyView()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) location62.value = null
        if (!hidden) {
            refreshThumbs47()
            val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
            uiState.update { it.copy(dockBottomPaddingPx = dockSpace, histogramCorner = settings.chartPlacementLabel) }
        }
    }

    companion object {
        /** 检查更新防抖窗口：1.5s 内重复点击只发 1 次请求（PRD S3 / AC-5） */
        private const val UPDATE_CHECK_DEBOUNCE_MS = 1_500L
    }
}
