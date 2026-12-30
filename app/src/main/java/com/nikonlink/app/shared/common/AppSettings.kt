package com.nikonlink.app.shared.common

import android.content.Context
import com.nikonlink.app.camera.liveview.GuideGrid
import com.nikonlink.app.camera.liveview.GuideOpacity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class HistogramCorner(val label: String, val end: Boolean, val lower: Boolean) {
    TOP_START("左上", false, false), TOP_END("右上", true, false),
    BOTTOM_START("左下", false, true), BOTTOM_END("右下", true, true)
}

data class HistogramPosition(val x: Float, val y: Float)

/**
 * 应用设置统一入口（SharedPreferences 封装）。
 *
 * 原实现中设置页只写不读（下载画质/保存路径/连接偏好等均不生效），
 * 现收敛到单一入口供 SettingsFragment 与各业务层共同读写。
 */
@Singleton
class AppSettings @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val PREFS_NAME = "nl_settings"

        const val QUALITY_ORIGINAL = "原图"
        const val QUALITY_COMPRESSED = "压缩"

        const val SAVE_PATH_DCIM = "系统相册"
        const val SAVE_PATH_DOWNLOAD = "Download 目录"

        const val CONN_PREF_USB = "USB 优先"
        const val CONN_PREF_WIFI = "WiFi 优先"

        /** RAW+JPEG 成对下载的三种方式（v2.5 FR-17） */
        const val RAW_PAIR_MODE_BOTH = "成对下载"
        const val RAW_PAIR_MODE_RAW = "只下 RAW"
        const val RAW_PAIR_MODE_JPEG = "只下 JPG"

        /** 「更多动作」按钮的动作模式（模块 3）：间隔拍摄 / B 门长曝光 */
        const val ACTION_INTERVAL = "interval"
        const val ACTION_BULB = "bulb"

        /** 画面模式：联动（相机屏与手机同时显示） */
        const val DISPLAY_MODE_LINKED = "linked"

        /** 画面模式：遥控（手机监看，相机屏熄并显示「已连接到智能设备」） */
        const val DISPLAY_MODE_REMOTE = "remote"

        /** WiFi STA 子模式：相机与手机连接同一 WiFi（默认） */
        const val STA_MODE_SAME_WIFI = "same_wifi"

        /** WiFi STA 子模式：相机连接手机热点（PHONE_HOTSPOT 模式） */
        const val STA_MODE_PHONE_HOTSPOT = "phone_hotspot"

        /** STA 架构 A：PTP/IP 直连（原实现，需要一次性 STA 主机注册） */
        const val STA_ARCH_PTP = "ptp"

        /** STA 架构 B：FTP 推送收图（PRD §4.5 备选；相机主动推给本机，无需注册） */
        const val STA_ARCH_FTP = "ftp"

        // ── 取景帧率档位（USB 提速）────────────────────────────────────────
        // 取景取帧的节奏从「只有 66ms 一档」变成用户可选两档，见 LiveViewFramePacing。
        // 这里只存**档位**（15 / 30），具体多少毫秒由 LiveViewFramePacing 单一真源给出。

        /** 15 帧档（省电）：沿用 66ms 节流，与改动前行为逐位一致，是回退档。 */
        const val LIVE_VIEW_FPS_15 = 15

        /** 30 帧档（流畅）：USB 走连续拉取（有帧 8ms / 无帧沿用 100ms 退避）。默认。 */
        const val LIVE_VIEW_FPS_30 = 30

        const val LIVE_VIEW_FPS_DEFAULT = LIVE_VIEW_FPS_30

        const val LIVE_VIEW_FPS_15_LABEL = "15 帧（省电）"
        const val LIVE_VIEW_FPS_30_LABEL = "30 帧（流畅）"

        /** 档位 → 设置页显示文案；非法值按默认档显示，与实际生效的节奏一致。 */
        fun liveViewFpsLabelOf(fps: Int): String =
            if (normalizeLiveViewFps(fps) == LIVE_VIEW_FPS_15) {
                LIVE_VIEW_FPS_15_LABEL
            } else {
                LIVE_VIEW_FPS_30_LABEL
            }

        /** 只认 15 / 30，其它值（0、负数、20、旧版本残留）一律回退默认 30。 */
        fun normalizeLiveViewFps(raw: Int): Int =
            if (raw == LIVE_VIEW_FPS_15 || raw == LIVE_VIEW_FPS_30) raw else LIVE_VIEW_FPS_DEFAULT
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var appOsdEnabled: Boolean
        get() = prefs.getBoolean("app_osd", true)
        set(value) = prefs.edit().putBoolean("app_osd", value).apply()

    /** 下载画质：原图 / 压缩（仅对 JPG 重编码，RAW 原样） */
    var downloadQuality: String
        get() = prefs.getString("quality", QUALITY_ORIGINAL) ?: QUALITY_ORIGINAL
        set(value) = prefs.edit().putString("quality", value).apply()

    /** 默认保存路径：系统相册（DCIM/N-Link）或 Download 目录（Download/N-Link） */
    private val downloadPathState by lazy { kotlinx.coroutines.flow.MutableStateFlow(savePath) }
    internal val savePathFlow: kotlinx.coroutines.flow.StateFlow<String> get() = downloadPathState

    internal val savePathGeneration62: Long get() = prefs.getLong("save_path_generation62", 0L)

    var savePath: String
        get() = prefs.getString("save_path", SAVE_PATH_DCIM) ?: SAVE_PATH_DCIM
        set(value) {
            if (value != SAVE_PATH_DCIM && value != SAVE_PATH_DOWNLOAD) return
            synchronized(prefs) {
                if (value != savePath) {
                    prefs.edit().putString("save_path", value)
                        .putLong("save_path_generation62", savePathGeneration62 + 1L).apply()
                }
                downloadPathState.value = value
            }
        }

    // Re-check at the end of the exit animation. Concurrent hosts must not replay an old draft.
    internal fun commitSavePath(expected: String, selected: String, generation62: Long? = null): Boolean = synchronized(prefs) {
        if (expected != SAVE_PATH_DCIM && expected != SAVE_PATH_DOWNLOAD) return@synchronized false
        if (selected != SAVE_PATH_DCIM && selected != SAVE_PATH_DOWNLOAD) return@synchronized false
        val current = savePath
        if (current != expected || selected == current || (generation62 != null && generation62 != savePathGeneration62)) {
            downloadPathState.value = current
            return@synchronized false
        }
        savePath = selected
        true
    }

    /** 连接偏好：USB 优先（默认，性能最稳）/ WiFi 优先 */
    var connectionPreference: String
        get() = prefs.getString("conn_pref", CONN_PREF_USB) ?: CONN_PREF_USB
        set(value) = prefs.edit().putString("conn_pref", value).apply()

    /** 5GHz 优先：相机 AP 双频时优先连接 5GHz，失败自动回退 2.4GHz（API ≥ 30 生效） */
    var preferWifi5GHz: Boolean
        get() = prefs.getBoolean("wifi_band_5g_prefer", false)
        set(value) = prefs.edit().putBoolean("wifi_band_5g_prefer", value).apply()

    /**
     * 首次启动的后台运行授权弹窗是否已经问过。
     *
     * 只要弹过一次就置 true（无论用户点「允许」还是「暂不」）：拒绝后不再每次
     * 启动都拦一次，后续入口放在「设置 → 通用设置 → 后台运行」。
     */
    var backgroundRunPromptShown: Boolean
        get() = prefs.getBoolean("background_run_prompt_shown", false)
        set(value) = prefs.edit().putBoolean("background_run_prompt_shown", value).apply()

    /**
     * 直方图开关（优化项 4）：遥控拍摄界面是否显示实时直方图。
     * 默认关闭——直方图是进阶工具，默认铺开会遮挡取景画面。
     */
    var histogramEnabled: Boolean
        get() = prefs.getBoolean("histogram_enabled", false)
        set(value) = prefs.edit().putBoolean("histogram_enabled", value).apply()

    // Preserve RGB for upgrades from preview 43; changing mode must never toggle visibility.
    var histogramRgb: Boolean
        get() = prefs.getBoolean("histogram_rgb", true)
        set(value) = prefs.edit().putBoolean("histogram_rgb", value).apply()

    // Fractions of the available travel, not absolute pixels or a screen centre.
    // Choosing any preset deliberately clears both independent manual positions.
    private fun chartKey(landscape: Boolean) = if (landscape) "histogram_land" else "histogram_port"
    fun chartPosition(landscape: Boolean): HistogramPosition? {
        val key = chartKey(landscape)
        val x = prefs.getFloat("${key}_x", -1f)
        val y = prefs.getFloat("${key}_y", -1f)
        return if (x in 0f..1f && y in 0f..1f) HistogramPosition(x, y) else null
    }

    fun moveChart(landscape: Boolean, point: HistogramPosition) {
        if (point.x !in 0f..1f || point.y !in 0f..1f) return
        val key = chartKey(landscape)
        prefs.edit().putFloat("${key}_x", point.x).putFloat("${key}_y", point.y).apply()
    }

    val chartPlacementLabel: String get() =
        if (chartPosition(false) != null || chartPosition(true) != null) "自由拖动" else histogramCorner.label

    var histogramCorner: HistogramCorner
        get() = HistogramCorner.entries.find { it.name == prefs.getString("histogram_corner", null) }
            ?: HistogramCorner.TOP_START
        set(value) {
            val change = prefs.edit().putString("histogram_corner", value.name)
            for (landscape in listOf(false, true)) {
                val key = chartKey(landscape)
                change.remove("${key}_x").remove("${key}_y")
            }
            change.apply()
        }

    var startOnShooting: Boolean
        get() = prefs.getBoolean("start_on_shooting", false)
        set(value) = prefs.edit().putBoolean("start_on_shooting", value).apply()

    var usbChunkMiB: Int
        get() = prefs.getInt("usb_chunk_mib", 4).takeIf { it in listOf(1, 4, 8) } ?: 4
        set(value) = prefs.edit().putInt("usb_chunk_mib", value).apply()

    var usbOpenShooting: Boolean
        get() = prefs.getBoolean("usb_open_shooting", true)
        set(value) = prefs.edit().putBoolean("usb_open_shooting", value).apply()

    var guideWidth: Int
        get() = prefs.getInt("guide_width", 2).coerceIn(1, 8)
        set(value) = prefs.edit().putInt("guide_width", value.coerceIn(1, 8)).apply()

    var lastGrid: GuideGrid
        get() = GuideGrid.entries.firstOrNull { it.name == prefs.getString("last_grid", "") && it != GuideGrid.OFF }
            ?: GuideGrid.THIRDS
        set(value) = prefs.edit().putString("last_grid", value.name).apply()

    var guideGrid: GuideGrid
        get() {
            val name = prefs.getString("guide_grid", null)
            return GuideGrid.entries.find { it.name == name } ?: GuideGrid.THIRDS
        }
        set(value) = prefs.edit().putString("guide_grid", value.name).apply()

    var guideOpacity: GuideOpacity
        get() {
            val name = prefs.getString("guide_opacity", null)
            return GuideOpacity.entries.find { it.name == name } ?: GuideOpacity.NORMAL
        }
        set(value) = prefs.edit().putString("guide_opacity", value.name).apply()

    /**
     * 伪彩色开关（v2.5 FR-13）：取景画面上按亮度分档上色。
     *
     * 默认关，同 [histogramEnabled]：进阶工具，默认铺开会挡取景。
     * 但**只有全屏监看页有这个开关**——遥控页没有取景叠加层（网格线也只在那一页），
     * 而伪彩是"盖在画面上的一层"，没有叠加层就没地方画，所以不跟着做成两页。
     * 用户开关存在这里，能不能看见这个开关另由 `UiFlags.TONE_TOOLS` 决定。
     */
    var pseudoColorEnabled: Boolean
        get() = prefs.getBoolean("pseudo_color_enabled", false)
        set(value) = prefs.edit().putBoolean("pseudo_color_enabled", value).apply()

    /**
     * RGB 分量波形开关（v2.5 FR-13 第二件工具）。
     *
     * 与 [pseudoColorEnabled] 同一条闸门（`UiFlags.TONE_TOOLS`）管，默认关。
     * 分开存而不是"影调工具一个开关全管"：波形要多算一次三通道累加，
     * 有人只要伪彩、有人只要波形，绑在一起等于替他们做决定。
     */
    var waveformEnabled: Boolean
        get() = prefs.getBoolean("waveform_enabled", false)
        set(value) = prefs.edit().putBoolean("waveform_enabled", value).apply()

    /**
     * 斑马纹（Zebra）开关（C1）：把亮度超过阈值的区域画成黑白斜纹。
     *
     * 默认关，同 [histogramEnabled]：进阶工具，默认铺开会挡取景。
     * 与波形/伪彩**不共用** `UiFlags.TONE_TOOLS` 闸门——那一条管的是"影调"类
     * （给画面染色、看分布），斑马纹与安全区是**曝光/构图**类，绑在一起会让
     * "只想开安全区"的用户被迫打开影调工具那一整套。
     */
    var zebraEnabled: Boolean
        get() = prefs.getBoolean("zebra_enabled", false)
        set(value) = prefs.edit().putBoolean("zebra_enabled", value).apply()

    /** 峰值对焦（Peaking）开关（C1）：把梯度最大的像素描边，用于手动对焦。默认关，理由同上。 */
    var peakingEnabled: Boolean
        get() = prefs.getBoolean("peaking_enabled", false)
        set(value) = prefs.edit().putBoolean("peaking_enabled", value).apply()

    /** 安全区双框（Safe Area）开关（C1）：动作安全 93% + 字幕安全 90%。默认关，理由同上。 */
    var safeAreaEnabled: Boolean
        get() = prefs.getBoolean("safe_area_enabled", false)
        set(value) = prefs.edit().putBoolean("safe_area_enabled", value).apply()

    /**
     * 成对下载的默认方式（v2.5 FR-17）。常量在类顶部的 companion 里。
     *
     * 默认「成对」：合并显示的意义就是"这一格代表这一次拍摄"，
     * 如果默认只下其中一张，合并就成了偷偷少下东西。
     * 这一项只在 `UiFlags.RAW_PAIR` 打开时出现在设置页——闸门关着时根本不合并不显示，
     * 留一个不生效的模式选择只会让人以为它有用。
     */
    var rawPairDownloadMode: String
        get() = prefs.getString("raw_pair_mode", RAW_PAIR_MODE_BOTH) ?: RAW_PAIR_MODE_BOTH
        set(value) = prefs.edit().putString("raw_pair_mode", value).apply()

    // Independent from the legacy card backfill preference. Each change also
    // invalidates work issued under the previous selection, even after on/off/on.
    private val intakeOnly45 = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("usb_intake_only", false))
    private val intakeEpoch45 = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val usbIntakeOnlyFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = intakeOnly45
    internal val usbIntakeEpoch45: kotlinx.coroutines.flow.StateFlow<Long> = intakeEpoch45
    var usbIntakeOnly: Boolean
        get() = intakeOnly45.value
        @Synchronized set(value) {
            if (intakeOnly45.value == value) return
            prefs.edit().putBoolean("usb_intake_only", value).apply()
            intakeOnly45.value = value
            intakeEpoch45.value += 1L
        }

    /** 自动下载：相机拍摄新照片后自动同步到手机（需连接就绪） */
    var autoDownload: Boolean
        get() = prefs.getBoolean("auto_download", false)
        set(value) = prefs.edit().putBoolean("auto_download", value).apply()

    /** Only applies to new automatic transfers. Manual gallery downloads keep their own policy. */
    var captureFormat: String
        get() = prefs.getString("capture_format", "JPEG") ?: "JPEG"
        set(value) = prefs.edit().putString("capture_format", value).apply()

    var captureUseRecipe: Boolean
        get() = prefs.getBoolean("capture_recipe", true)
        set(value) = prefs.edit().putBoolean("capture_recipe", value).apply()

    /**
     * 相册排序维度（存 AlbumSortDimension 的枚举名）。
     *
     * 以字符串而非枚举存储，是为了让 shared 层不反向依赖 feature 层的排序模型；
     * 读写转换由相册 ViewModel 负责，取到非法值时回退到默认规则
     * （默认「拍摄时间倒序」，即新拍的排最前）。
     */
    var albumSortDimension: String?
        get() = prefs.getString("album_sort_dimension", null)
        set(value) = prefs.edit().putString("album_sort_dimension", value).apply()

    /** 相册排序方向（存 AlbumSortDirection 的枚举名），取值约定同上 */
    var albumSortDirection: String?
        get() = prefs.getString("album_sort_direction", null)
        set(value) = prefs.edit().putString("album_sort_direction", value).apply()

    /**
     * 标记后自动入队下载原图（F1 可选增强，默认关）。
     * 关闭时标记只做「清单」，进「已标记」栏手动批量收片。
     */
    var markAutoDownload: Boolean
        get() = prefs.getBoolean("mark_auto_download", false)
        set(value) = prefs.edit().putBoolean("mark_auto_download", value).apply()

    /**
     * 分享预览副本保留 GPS（F4，默认关）。
     * 默认剥离 GPS 只保留拍摄参数，避免发图暴露位置；开启后按原样保留全部 EXIF。
     */
    var shareKeepGps: Boolean
        get() = prefs.getBoolean("share_keep_gps", false)
        set(value) = prefs.edit().putBoolean("share_keep_gps", value).apply()

    /**
     * 分享出片样式（FR-50）：`NONE` / `PARAM_BAR` / `WHITE_BORDER`。
     * 只影响预览副本，原图始终按原始文件分享；记住上次选择。
     */
    var exportStyle: String
        get() = prefs.getString("export_style", "NONE") ?: "NONE"
        set(value) = prefs.edit().putString("export_style", value).apply()

    /** 已导入 LUT 的显示名（缓存固定为 `filesDir/luts/active.cube`）；null = 未导入 */
    var exportLutName: String?
        get() = prefs.getString("export_lut_name", null)
        set(value) = prefs.edit().putString("export_lut_name", value).apply()

    // ── 出片流水线（处理页）────────────────────────────────────────────
    var autoFinishEnabled: Boolean
        get() = prefs.getBoolean("auto_finish", false)
        set(value) = prefs.edit().putBoolean("auto_finish", value).apply()

    var includeNef: Boolean
        get() = prefs.getBoolean("finish_nef", false)
        set(value) = prefs.edit().putBoolean("finish_nef", value).apply()

    /** 流水线第 2 段：下载完成后自动套用当前 LUT（默认关） */
    var autoApplyLut: Boolean
        get() = prefs.getBoolean("auto_apply_lut", false)
        set(value) = prefs.edit().putBoolean("auto_apply_lut", value).apply()

    /** 流水线第 3 段：自动套用当前版式（默认关）。版式值见 [exportStyle] */
    var autoApplyStyle: Boolean
        get() = prefs.getBoolean("auto_apply_style", false)
        set(value) = prefs.edit().putBoolean("auto_apply_style", value).apply()

    /**
     * 输出规格·尺寸上限（长边像素）。`0` = 原图不缩放（默认）。
     *
     * 只写规格不写缩放实现：真正重编码仍由 [com.nikonlink.app.camera.gallery.PreviewShareExporter]
     * 的固定档（长边 2048）负责，两者合并留给执行链落地时处理。
     */
    var processingMaxLongEdge: Int
        get() = prefs.getInt("processing_max_long_edge", 0)
        set(value) = prefs.edit().putInt("processing_max_long_edge", value).apply()

    /**
     * 上次处理批次的成功张数；尚未出片时读出 null。
     *
     * 处理页据此显示「上次处理了几张」，null 就是空状态——不编造 0，也不显示假时间。
     */
    var lastProcessedCount: Int?
        get() = prefs.getInt("last_processed_count", -1).takeIf { it >= 0 }
        set(value) = prefs.edit().putInt("last_processed_count", value ?: -1).apply()

    /** 上次处理批次的时间戳（毫秒）；无人写入时读出 null，理由同 [lastProcessedCount] */
    var lastProcessedAt: Long?
        get() = prefs.getLong("last_processed_at", -1L).takeIf { it > 0L }
        set(value) = prefs.edit().putLong("last_processed_at", value ?: -1L).apply()

    /**
     * 向相机发送手机位置（默认关）。
     *
     * 与 [shareKeepGps] 是两条互不相干的链路：
     * - 本项经 PTP 0x9523 写进**相机**，影响相机此后拍摄的照片；
     * - [shareKeepGps] 只决定 App 生成**分享副本**时是否复制原图 GPS。
     * 开关本项不会读取/改写手机里任何照片的 EXIF，也不会改变分享行为。
     */
    var cameraLocationEnabled: Boolean
        get() = prefs.getBoolean("camera_location_enabled", false)
        set(value) = prefs.edit().putBoolean("camera_location_enabled", value).apply()

    /**
     * 拍摄页「更多动作」按钮的当前动作（模块 3）。
     * 单击按钮弹出模式下拉切换并执行；记住用户上次选择，默认间隔拍摄。
     */
    var remoteActionMode: String
        get() = prefs.getString("remote_action_mode", ACTION_INTERVAL) ?: ACTION_INTERVAL
        set(value) = prefs.edit().putString("remote_action_mode", value).apply()

    /** B 门默认曝光时长（秒），定时模式使用；记住上次选择 */
    var bulbDurationSeconds: Int
        get() = prefs.getInt("bulb_duration_seconds", 30)
        set(value) = prefs.edit().putInt("bulb_duration_seconds", value).apply()

    /**
     * 相机断电后「等待相机」的上限（秒，默认 10 分钟；0 = 不超时）。
     *
     * 到点后待机黑屏停止轮询，只留一行「已停止等待，点击恢复」，
     * 免得相机整晚不开时手机整夜 5s 一次敲 USB 总线。
     */
    var standbyTimeoutSeconds: Int
        get() = prefs.getInt("standby_timeout_seconds", 600)
        set(value) = prefs.edit().putInt("standby_timeout_seconds", value).apply()

    /** 已登记数据交接的授权现状，供诊断导出与设置页读（v2.5 FR-08c/d） */
    fun dataHandoffs(): List<Pair<com.nikonlink.app.shared.privacy.DataHandoff, Boolean>> =
        com.nikonlink.app.shared.privacy.HandoffConsent.snapshot(
            prefs, com.nikonlink.app.shared.privacy.KnownHandoffs.all
        )

    /**
     * 快门次数「云端解析」授权（PRD v2.4 §L4，默认关）。
     *
     * v2.5 FR-08c 起，这条交接的**事实**（给谁、传什么、键名）登记在
     * [com.nikonlink.app.shared.privacy.KnownHandoffs.ShutterCloudAnalysis]，
     * 这里只是它的读写门面。键名沿用 `shutter_cloud_consent` 不变 ——
     * 已经同意过的用户不该因为重构被再问一遍。
     */
    var shutterCloudConsent: Boolean
        get() = com.nikonlink.app.shared.privacy.HandoffConsent.isGranted(
            prefs, com.nikonlink.app.shared.privacy.KnownHandoffs.ShutterCloudAnalysis
        )
        set(value) {
            val handoff = com.nikonlink.app.shared.privacy.KnownHandoffs.ShutterCloudAnalysis
            if (value) {
                com.nikonlink.app.shared.privacy.HandoffConsent.grant(prefs, handoff)
            } else {
                com.nikonlink.app.shared.privacy.HandoffConsent.revoke(prefs, handoff)
            }
        }

    /**
     * 画面模式（连接策略，v1.0.2 用户提议的两档化）。
     * 联动为默认；遥控模式 = 0x90C2(1) 机身控制模式，B 门等远程操作的推荐模式。
     */
    var remoteDisplayMode: String
        get() = prefs.getString("remote_display_mode", DISPLAY_MODE_LINKED) ?: DISPLAY_MODE_LINKED
        set(value) = prefs.edit().putString("remote_display_mode", value).apply()

    /** WiFi STA 子模式（v1.0.2 拆分：两种模式的发现/路由策略不同） */
    var staSubMode: String
        get() = prefs.getString("sta_sub_mode", STA_MODE_SAME_WIFI) ?: STA_MODE_SAME_WIFI
        set(value) = prefs.edit().putString("sta_sub_mode", value).apply()

    /**
     * WiFi STA 的**连接架构**选择（v2.6.3）。
     *
     * 两种架构共用同一个 STA 页面，靠顶部药丸分段控件切换 —— 不新增页面、不新增路由：
     *  · [STA_ARCH_PTP]：PTP/IP 直连，走主机注册；能看相册、遥控、监看，功能全
     *  · [STA_ARCH_FTP]：手机起 FTP 服务器，相机把照片推过来；**无需注册**，
     *    但只有"收图"这一件事（拿不到相册浏览/遥控）
     *
     * 选择持久化：用户上次用哪个架构，下次进来还是哪个。
     * 注意它**只影响 STA 分支**，AP / USB 两条链路完全不读这个值。
     */
    var staArchitecture: String
        get() = prefs.getString("sta_arch", STA_ARCH_PTP) ?: STA_ARCH_PTP
        set(value) = prefs.edit().putString("sta_arch", value).apply()

    /**
     * 取景帧率档位（USB 提速）：[LIVE_VIEW_FPS_15] 省电 / [LIVE_VIEW_FPS_30] 流畅，默认 30。
     *
     * 只存档位不存毫秒：具体节奏由 [com.nikonlink.app.camera.liveview.LiveViewFramePacing]
     * 单一真源给出。**读写两侧都归一化** —— 存量装机里没有这个键（默认 30）、
     * 也可能有人手改 prefs 写进 20 或负数，读到的脏值直接当默认处理。
     *
     * 帧循环每轮现读本属性（SharedPreferences 是内存缓存，不产生 IO），
     * 所以用户切档后下一轮就生效，不需要杀进程重进监看。
     */
    var liveViewFps: Int
        get() = normalizeLiveViewFps(prefs.getInt("live_view_fps", LIVE_VIEW_FPS_DEFAULT))
        set(value) = prefs.edit().putInt("live_view_fps", normalizeLiveViewFps(value)).apply()

    /** 当前档位对应的设置页文案 */
    val liveViewFpsLabel: String
        get() = liveViewFpsLabelOf(liveViewFps)
}
