package com.nikonlink.app.camera.monitor

import com.nikonlink.app.camera.liveview.LiveViewManager
import com.nikonlink.app.camera.liveview.LiveViewState
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.UsbDiagnostics.Source as UsbSource
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 相机断电 → 手机侧待机 → 相机回来 → 自动恢复取景。
 *
 * 状态只有三段：[Phase.IDLE]（正常）、[Phase.WAITING]（等相机，屏幕全黑）、
 * [Phase.GAVE_UP]（等到超时上限，停止轮询，等用户点一下）。UI（`StandbyActivity`）只读状态。
 *
 * **进待机的判定（两条，主备）**
 * 1. 主：`UsbPtpManager.usbState` 从「连着」掉到 `DISCONNECTED` / `ERROR`。广播是主路径，
 *    但 `USB_GRACE` 宽限窗内状态是 `CONNECTING`，所以要等宽限窗走完才会落到这里 ——
 *    正好把「相机短暂休眠又立刻回来」挡在待机之外。
 * 2. 备：取流连续失败。阈值 [FRAME_FAILURE_LIMIT] 次，且两次之间至少隔
 *    [FRAME_FAILURE_MIN_GAP_MS]，并且此时 USB 明确不在线 —— 「连着但相机忙」不出帧
 *    是正常现象（弱光慢快门、写卡），绝不能因此把屏幕熄成黑的。
 *
 * **恢复**：`USB_DEVICE_ATTACHED` 广播照旧由 `UsbPtpManager` 收（零轮询成本）；
 * 另加 5s 一次的轻探测兜底（防 MIUI 拦广播）：只枚举 USB 总线，有相机才走完整连接，
 * 不会每 5 秒起一次取流。
 */
@Singleton
class CameraStandbyController @Inject constructor(
    private val usbPtpManager: UsbPtpManager,
    private val liveViewManager: LiveViewManager,
    private val settings: AppSettings,
    private val eventLogger: AppEventLogger,
) {

    companion object {
        private const val TAG = "CameraStandby"

        /** 掉线后先等这么久：相机休眠唤醒、宽限窗尾巴都在这个量级内，避免闪黑。 */
        private const val ENTER_DEBOUNCE_MS = 1_200L

        /** 兜底轮询间隔：只用来看总线上有没有尼康相机（不取流）。 */
        private const val PROBE_INTERVAL_MS = 5_000L

        /** 取流连续失败多少次算掉线（兜底阈值）。 */
        private const val FRAME_FAILURE_LIMIT = 3

        /** 两次失败之间至少隔这么久才累计，避免一次抖动刷满阈值。 */
        private const val FRAME_FAILURE_MIN_GAP_MS = 2_000L
    }

    enum class Phase { IDLE, WAITING, GAVE_UP }

    data class StandbyState(
        val phase: Phase = Phase.IDLE,
        /** 本次等待的起点（epoch ms），UI 用它算「已等待多久」 */
        val sinceMs: Long = 0L,
        /** 本次等待的上限（ms）；0 = 不超时 */
        val timeoutMs: Long = 0L,
        /** 进入待机的原因（诊断用） */
        val reason: String = "",
    )

    private val _state = MutableStateFlow(StandbyState())
    val state: StateFlow<StandbyState> = _state.asStateFlow()

    /**
     * 相机回来了一次（广播、5s 兜底探测、或用户点屏后那次立即重连）。
     *
     * 为什么状态之外还要事件：用户「点屏 → 退出待机」时相机还没回来，页面已经在
     * 前台了、不会再有 `onResume`；等 15s 兜底探测内相机上线时，只有事件能通知页面
     * 「现在可以开始取景了」。
     */
    private val _recovered = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val recovered: SharedFlow<Unit> = _recovered.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 拍摄页/全屏页是否就在用户眼前（真值由页面在 onResume/onHiddenChanged/onPause 维护）。 */
    @Volatile
    private var monitorVisible = false

    /** 当前这条 USB 会话是否连上过 —— 从没连上过的 ERROR（相机不在 PTP 档）不该待机。 */
    @Volatile
    private var wasConnected = false

    private var enterJob: Job? = null
    private var pollJob: Job? = null
    private var frameFailureCount = 0
    private var lastFrameFailureAt = 0L

    init {
        observeUsb()
        observeLiveView()
        scope.launch {
            settings.usbIntakeOnlyFlow.collect { intake ->
                if (intake) {
                    frameFailureCount = 0
                    exitStandby(reason = "usb_intake", probeNow = false)
                }
            }
        }
    }

    /** 页面可见性（拍摄页 / 全屏监看页共用；两页都不可见时置 false）。 */
    fun setMonitorVisible(visible: Boolean) {
        monitorVisible = visible
        if (!visible) enterJob?.cancel()
    }

    /**
     * 点屏幕任意位置。
     *
     * - WAITING：立刻退出待机，并马上尝试重连一次（不等下一个 5s 轮询点）。
     * - GAVE_UP：重新开始等待（重启轮询与计时）。
     * - IDLE：无事可做。
     */
    fun onUserTap() {
        if (settings.usbIntakeOnly) return
        when (_state.value.phase) {
            Phase.WAITING -> {
                exitStandby(reason = "user_tap", probeNow = true)
            }
            Phase.GAVE_UP -> restartWaiting()
            Phase.IDLE -> Unit
        }
    }

    /** 页面拿状态时顺便算一下「已等待秒数」，避免 UI 自己记住起点。 */
    fun elapsedSeconds(nowMs: Long = System.currentTimeMillis()): Long {
        val s = _state.value
        if (s.phase == Phase.IDLE) return 0L
        return ((nowMs - s.sinceMs) / 1000L).coerceAtLeast(0L)
    }

    // ==================== 进入 / 退出 ====================

    private fun observeUsb() {
        scope.launch {
            usbPtpManager.usbState.collect { usb ->
                when (usb) {
                    UsbConnectionState.CONNECTED -> {
                        wasConnected = true
                        frameFailureCount = 0
                        if (_state.value.phase != Phase.IDLE) {
                            exitStandby(reason = "reconnected", probeNow = false)
                            notifyRecovered()
                        }
                    }
                    UsbConnectionState.PERMISSION_DENIED, UsbConnectionState.REQUESTING_PERMISSION -> {
                        // A black standby overlay must never hide the in-monitor permission action.
                        exitStandby(reason = "permission", probeNow = false)
                    }
                    UsbConnectionState.DISCONNECTED,
                    UsbConnectionState.ERROR -> {
                        if (usbPtpManager.handedOff || liveViewManager.explicitlyStopped) wasConnected = false
                        if (wasConnected) scheduleStandby(reason = "usb_${usb.name.lowercase()}")
                    }
                    else -> enterJob?.cancel()
                }
            }
        }
    }

    private fun observeLiveView() {
        scope.launch {
            liveViewManager.liveViewState.collect { lv ->
                if (settings.usbIntakeOnly) return@collect
                if (lv != LiveViewState.ERROR) {
                    if (lv == LiveViewState.RUNNING) frameFailureCount = 0
                    return@collect
                }
                // 兜底：取流连续失败。USB 仍被判为在线时不算 —— 那是相机忙（写卡/慢门），
                // 不是掉线；真掉线会先由上面的 usbState 主路径收口。
                if (usbPtpManager.isConnected()) return@collect
                val now = System.currentTimeMillis()
                if (now - lastFrameFailureAt < FRAME_FAILURE_MIN_GAP_MS) return@collect
                lastFrameFailureAt = now
                frameFailureCount++
                Timber.tag(TAG).d("Live view failure $frameFailureCount/$FRAME_FAILURE_LIMIT")
                if (frameFailureCount >= FRAME_FAILURE_LIMIT && wasConnected) {
                    scheduleStandby(reason = "lv_failures")
                }
            }
        }
    }

    private fun scheduleStandby(reason: String) {
        if (settings.usbIntakeOnly) return
        if (_state.value.phase != Phase.IDLE) return
        if (!monitorVisible || usbPtpManager.handedOff || liveViewManager.explicitlyStopped) return
        enterJob?.cancel()
        enterJob = scope.launch {
            delay(ENTER_DEBOUNCE_MS)
            // 去抖：这 1.2s 里相机可能又回来了（休眠唤醒 / 宽限窗内复活）
            if (usbPtpManager.isConnected() || !monitorVisible || _state.value.phase != Phase.IDLE ||
                liveViewManager.explicitlyStopped || usbPtpManager.handedOff ||
                usbPtpManager.usbState.value == UsbConnectionState.PERMISSION_DENIED) {
                Timber.tag(TAG).i("Standby skipped: camera back or page hidden")
                return@launch
            }
            enterStandby(reason)
        }
    }

    private fun enterStandby(reason: String) {
        if (settings.usbIntakeOnly) return
        wasConnected = false
        frameFailureCount = 0
        val timeoutMs = settings.standbyTimeoutSeconds.coerceAtLeast(0) * 1000L
        _state.value = StandbyState(
            phase = Phase.WAITING,
            sinceMs = System.currentTimeMillis(),
            timeoutMs = timeoutMs,
            reason = reason,
        )
        eventLogger.event(
            "standby_enter",
            "reason" to reason,
            "timeout_s" to settings.standbyTimeoutSeconds,
        )
        Timber.tag(TAG).i("Enter standby: reason=$reason timeout=${timeoutMs}ms")
        startPolling()
    }

    private fun restartWaiting() {
        val now = System.currentTimeMillis()
        _state.value = _state.value.copy(phase = Phase.WAITING, sinceMs = now)
        eventLogger.event("standby_resume_wait")
        startPolling()
    }

    private fun exitStandby(reason: String, probeNow: Boolean) {
        enterJob?.cancel()
        enterJob = null
        pollJob?.cancel()
        pollJob = null
        if (_state.value.phase != Phase.IDLE) {
            _state.value = StandbyState(phase = Phase.IDLE)
            eventLogger.event("standby_exit", "reason" to reason)
            Timber.tag(TAG).i("Exit standby: $reason")
        }
        if (probeNow && !settings.usbIntakeOnly) {
            // 用户点了屏幕：别等下一个轮询点，立刻试一次
            usbPtpManager.checkExistingDevice(source = UsbSource.STANDBY)
            startPolling(untilConnectedOnly = true)
        }
    }

    /** 相机回来了一次 → 通知页面「现在可以开始取景了」。 */
    private fun notifyRecovered() {
        val epoch = settings.usbIntakeEpoch45.value
        scope.launch {
            if (!settings.usbIntakeOnly && settings.usbIntakeEpoch45.value == epoch) _recovered.emit(Unit)
        }
    }

    // ==================== 兜底轮询 ====================

    /**
     * @param untilConnectedOnly true = 只在「点了屏幕但还没连上」时继续探测一小段，
     *   待机已退出、屏幕已亮，不长期空转。
     */
    private fun startPolling(untilConnectedOnly: Boolean = false) {
        if (settings.usbIntakeOnly) return
        pollJob?.cancel()
        val waiting = !untilConnectedOnly
        if (!waiting && _state.value.phase != Phase.IDLE) return
        val epoch = settings.usbIntakeEpoch45.value
        pollJob = scope.launch {
            var idleRounds = 0
            while (isActive && !settings.usbIntakeOnly && settings.usbIntakeEpoch45.value == epoch) {
                if (waiting) {
                    val s = _state.value
                    if (s.phase != Phase.WAITING) return@launch
                    if (s.timeoutMs > 0 && System.currentTimeMillis() - s.sinceMs >= s.timeoutMs) {
                        // 到点：停止轮询，留一行「已停止等待，点击恢复」
                        _state.value = s.copy(phase = Phase.GAVE_UP)
                        eventLogger.event("standby_timeout", "waited_s" to ((s.timeoutMs) / 1000))
                        Timber.tag(TAG).i("Standby timed out, polling stopped")
                        return@launch
                    }
                }
                // 轻探测：只枚举 USB 总线（MIUI 可能拦 ATTACHED 广播）；有相机才走完整连接
                usbPtpManager.checkExistingDevice(source = UsbSource.STANDBY)
                if (usbPtpManager.isConnected()) {
                    exitStandby(reason = if (waiting) "probe_connected" else "tap_connected", probeNow = false)
                    notifyRecovered()
                    return@launch
                }
                idleRounds++
                if (!waiting && idleRounds >= 3) return@launch
                // During a quick power cycle the system attach broadcast may be delayed.
                // Only enumerate for a short window; never issue permission prompts here.
                delay(if (idleRounds <= 10) 500L else PROBE_INTERVAL_MS)
            }
        }
    }
}
