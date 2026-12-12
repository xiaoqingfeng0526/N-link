package com.nikonlink.app.camera.liveview

import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.metrics.BaselineMetrics

/**
 * 取景取帧节奏（帧间隔 / 去重 / 统计口径）的**纯函数**决策点。
 *
 * 抽出来的理由只有一个：这套判断要能被纯 JVM 单测钉住 —— 用户新增了「取景帧率 15/30」
 * 这个可切换档位，回退档（15 帧）必须与改动前**逐位一致**，30 帧档必须真的走连续拉取。
 * 取流循环（[LiveViewManager]）只负责「读当前设置 → 问这里要间隔 → delay」，
 * 不再自己内联 if/else，避免两处口径漂移。
 *
 * ## 两档语义
 * - [FPS_POWER_SAVE]（15 帧，回退档）：所有非 AP 通道一律 [POWER_SAVE_INTERVAL_MS]（66ms）。
 *   这就是本改动之前 USB / STA 的**唯一**取帧节奏，数值与
 *   [BaselineMetrics.LV_TARGET_INTERVAL_MS] 同源；AP 通道不受本档影响（见下）。
 * - [FPS_SMOOTH]（30 帧，默认）：USB 走连续拉取 —— 拿到帧 [FRAME_GAP_MS]（8ms），
 *   没拿到帧退到 [EMPTY_FRAME_INTERVAL_MS]（100ms，沿用既有空帧退避），
 *   同时打开 [dedupeFrames]（连续拉取会把同一帧反复取回，不去重就白解一遍码）。
 *
 * ## 为什么 AP 不跟档位走
 * AP 通道的连续拉取由既有的闸门 [com.nikonlink.app.device.connect.ConnFlags.AP_LV_CONTINUOUS_PULL]
 * 控制（2026-10-19 落地，已在真机验过省电抖动问题），USB 才是此前被漏在 66ms 档的那条链路
 * （见 `ConnFlags` 里那条闸门注释自己写的「STA/USB 一直是 66ms，不受本闸门影响」）。
 * 本档位只动 USB 与「其它（STA）」通道，AP 保持原样 —— 这样 15 帧档才能宣称
 * 「与改动前逐位一致」，而不是顺手把 AP 也改掉。
 */
object LiveViewFramePacing {

    /** 15 帧档（省电）：沿用 66ms 节流。 */
    const val FPS_POWER_SAVE = AppSettings.LIVE_VIEW_FPS_15

    /** 30 帧档（流畅，默认）：USB 走连续拉取。 */
    const val FPS_SMOOTH = AppSettings.LIVE_VIEW_FPS_30

    const val DEFAULT_FPS = AppSettings.LIVE_VIEW_FPS_DEFAULT

    /**
     * 15 帧档的名义帧间隔（66ms ≈ 15.15fps）。
     *
     * 与 [BaselineMetrics.LV_TARGET_INTERVAL_MS] 同源（那一条是「15 帧档的名义间隔」，
     * 统计口径文档 §3 按它写的，不许在别处另抄一个 66）。
     */
    const val POWER_SAVE_INTERVAL_MS = BaselineMetrics.LV_TARGET_INTERVAL_MS

    /**
     * 连续拉取拿到帧后的空档（AP / USB 同值）。
     *
     * 对齐参考实现的 `delay(frame == null ? 100 : 10)`，并按 AP 侧 2026-10-19 的真机结论取 8ms：
     * 2026-10-19 真机日志（Z50II + vivo V2509A，v3.3.2）的硬数据是 AP 监看 80 轮 / 22.8s ≈ 3.5fps，
     * 但「单轮取帧 ≥66ms」只占 61% —— 带宽不够会是「每轮都慢」，不会一半快一半慢；这种抖动是
     * 手机 Wi-Fi 省电（PS-Poll）的典型形态：每取一帧就空等 66ms，空口一闲驱动就进省电，
     * 下一帧的请求要等下一个 DTIM 才发出去，白吃 100~300ms。把空档压到 8ms，链路持续有流量，
     * 射频不进省电，帧率就回到相机实际出帧能力上；相机回重复帧时由 [LiveViewManager] 的
     * `isSameFrame` 挡掉，不会因为拉得快而多做解码。
     *
     * USB 侧同理 —— 单帧只有 640×424 量级的 JPEG（实测中位 58.7 KB），30fps 也只要约 1.7 MB/s，
     * 而实测链路能跑 28 MB/s，66ms 的空等属于纯浪费，相机实际出帧率才是上限。
     */
    const val FRAME_GAP_MS = 8L

    /**
     * 连续拉取**没拿到帧**时的退避档。
     *
     * 2026-10-19 那轮只落地了「拿到帧 8ms」，没落地「拿不到退到 100ms」，于是相机忙碌
     * （0x2019 DeviceBusy / 0xA004）或本轮无新帧时按 8ms 猛敲 0x9203：每敲一次就占一格
     * 命令串行锁，把真正出帧的那一轮往后挤，表现就是画面持续顿挫。
     */
    const val EMPTY_FRAME_INTERVAL_MS = 100L

    /**
     * 30 帧档的统计口径：一轮取帧耗时超过**一个 30fps 帧周期**（33ms）才算「超轮」。
     *
     * 15 帧档用 [POWER_SAVE_INTERVAL_MS]（66ms）。不跟着档位走就会出现「选了 30 帧，
     * 统计却一直按 66ms 判」的误报，超轮率失去意义。
     */
    const val SMOOTH_TARGET_INTERVAL_MS = 33L

    /** 帧循环看到的链路归属：决定走哪套节奏。 */
    enum class Channel { AP, USB, OTHER }

    /**
     * 设置值归一化：只认 15 / 30，其它（0、负数、20、脏数据）一律回退到默认 30。
     *
     * 归一化的唯一实现在 [AppSettings.normalizeLiveViewFps]（档位属于设置域，[AppSettings]
     * 是它的主人），这里只是转发 —— 不在两个地方各写一遍「15/30/默认」。
     *
     * 之所以在**读取侧**归一化：SharedPreferences 里可能残留旧版本或手改的值，
     * 帧循环每轮现读就必须每轮现归一化，不然一次脏数据能钉死整个监看会话。
     */
    fun normalizeFps(raw: Int): Int = AppSettings.normalizeLiveViewFps(raw)

    /**
     * 本轮取帧之后的等待间隔。
     *
     * - AP：[apContinuousPull] 为真（闸门 + AP 链路）→ 有帧 [FRAME_GAP_MS] / 无帧 [EMPTY_FRAME_INTERVAL_MS]；
     *   否则 [POWER_SAVE_INTERVAL_MS]。与改动前 `apFrameIntervalMs()` 完全同形。
     * - 15 帧档：非 AP 通道一律 [POWER_SAVE_INTERVAL_MS]（= 改动前的行为）。
     * - 30 帧档：USB 有帧 [FRAME_GAP_MS] / 无帧 [EMPTY_FRAME_INTERVAL_MS]；STA（OTHER）仍是 66ms
     *   （Wi-Fi 侧带宽与省电口径没验过，不跟着放开）。
     */
    fun frameIntervalMs(
        fps: Int,
        channel: Channel,
        apContinuousPull: Boolean,
        frameArrived: Boolean,
    ): Long {
        if (channel == Channel.AP) {
            if (!apContinuousPull) return POWER_SAVE_INTERVAL_MS
            return if (frameArrived) FRAME_GAP_MS else EMPTY_FRAME_INTERVAL_MS
        }
        if (normalizeFps(fps) == FPS_POWER_SAVE) return POWER_SAVE_INTERVAL_MS
        if (channel == Channel.USB) {
            return if (frameArrived) FRAME_GAP_MS else EMPTY_FRAME_INTERVAL_MS
        }
        return POWER_SAVE_INTERVAL_MS
    }

    /**
     * 是否做重复帧去重。
     *
     * 连续拉取下相机会把**同一帧**反复回给我们（0x9203 是「取最新一帧」，不是队列），
     * 不去重就等于每轮都多解一次码、多刷一次全屏。AP 本来就在连续拉取（与档位无关，
     * 保持改动前行为）；USB 只在本档位为 30 帧时开启 —— 15 帧档必须和改动前一样
     * 不碰指纹状态。
     */
    fun dedupeFrames(fps: Int, channel: Channel): Boolean =
        channel == Channel.AP ||
            (channel == Channel.USB && normalizeFps(fps) == FPS_SMOOTH)

    /** 当前档位的统计口径间隔（ms），供 `BaselineMetrics` 判「超轮」。 */
    fun targetIntervalMs(fps: Int): Long =
        if (normalizeFps(fps) == FPS_POWER_SAVE) {
            POWER_SAVE_INTERVAL_MS
        } else {
            SMOOTH_TARGET_INTERVAL_MS
        }
}
