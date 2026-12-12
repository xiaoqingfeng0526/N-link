package com.nikonlink.app.camera.liveview

/**
 * 「页面回到前台时要不要自动把画面拉回来」的判定（纯函数，可单测）。
 *
 * 真机缺陷：从拍摄页进全屏监看页 → 按 BACK 退出 → 拍摄页停在最后一帧、
 * 提示「实时取景启动失败，请检查相机模式（P/A/S/M）并重试」，必须手动点重试。
 * 结论是**没有人再驱动一次取流**：会话死在 ERROR 之后，页面的生命周期回调里
 * 没有任何一处会重新启动它。
 *
 * 判定口径（三条都不满足就不动，避免把「用户自己停的」或「相机没连」也当成故障）：
 * 1. 用户主动点过「停止监看」→ 不自动拉起（他就是要停）；
 * 2. 任何通道都不在线 → 不启动（否则只是把「相机尚未连接」刷到屏幕上）；
 * 3. 只有 [LiveViewState.ERROR] 才抢救 —— 「被请求过、然后死了」才是要修的场景；
 *    [LiveViewState.STOPPED] 是「本来就没开」（冷启动进页面），不能替用户开；
 *    RUNNING / STARTING 无事可做。
 */
internal object LvResumePolicy {

    fun shouldResume(
        state: LiveViewState,
        userStopped: Boolean,
        channelConnected: Boolean,
    ): Boolean = when {
        userStopped -> false
        !channelConnected -> false
        state == LiveViewState.ERROR -> true
        else -> false
    }
}
