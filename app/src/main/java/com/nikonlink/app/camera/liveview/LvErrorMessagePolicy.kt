package com.nikonlink.app.camera.liveview

/**
 * 监看错误提示「什么时候该收起」的判定（纯函数，可单测）。
 *
 * 真机缺陷：`实时取景启动失败，请检查相机模式（P/A/S/M）并重试` 这句在后来取景恢复正常后
 * 依然留在拍摄页状态行上 —— 因为错误文案只是被写进 `statusText`，而 `statusText` 只在
 * 拍摄状态**变化**时才被覆盖；失败之后状态一直停在 IDLE，就再也没有人改它。
 *
 * 口径：
 * 1. **恢复了就立刻收**（拿到帧、状态回 RUNNING 即视为恢复）；
 * 2. 没恢复则给一个可见窗口（[VISIBLE_WINDOW_MS]，8–10s 档），到点收起显眼文案；
 * 3. 收起不等于没信息 —— 「监看异常」仍留在监看徽标（`lvConnLabel`）上，那是常驻且不刺眼的指示。
 */
internal object LvErrorMessagePolicy {

    /** 显眼错误文案的可见窗口：够读完一句话，又不至于一直挂在屏幕上。 */
    const val VISIBLE_WINDOW_MS = 9_000L

    fun shouldAutoHide(shownAtMs: Long, nowMs: Long, recovered: Boolean): Boolean =
        recovered || nowMs - shownAtMs >= VISIBLE_WINDOW_MS
}
