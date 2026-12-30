package com.nikonlink.app.camera.liveview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Live View ViewModel
 * PRD 2.3: 实时画面、触摸对焦、构图辅助、画面放大
 */
@HiltViewModel
class LiveViewViewModel @Inject constructor(
    private val liveViewManager: LiveViewManager
) : ViewModel() {

    val liveViewState: StateFlow<LiveViewState> = liveViewManager.liveViewState
    val latestFrame: SharedFlow<LiveViewFrame> = liveViewManager.latestFrame
    val fps: StateFlow<Int> = liveViewManager.fps
    val latency: StateFlow<Long> = liveViewManager.latency
    val gridOverlay: StateFlow<GridOverlay> = liveViewManager.gridOverlay
    val zoomLevel: StateFlow<Float> = liveViewManager.zoomLevel
    val errorMessage: StateFlow<String?> = liveViewManager.errorMessage
    val cameraAfArea: StateFlow<CameraAfArea?> = liveViewManager.cameraAfArea

    /**
     * 本 VM 在监看会话里的宿主标识（A5/S1）。
     *
     * 旧实现在 `init` 里直接 `manager.start(viewModelScope)`，两页各建一个本 VM 时
     * 后建的把先建的 scope 顶掉；现在改为显式登记宿主，宿主身份可追溯、可交接。
     */
    private var hostId: String? = null
    private var delayedRelease: Job? = null
    private var backgroundRelease: Job? = null

    /** A quick trip to another app may reuse only a running USB tab session.
     * Suspend reads; never open a connection here, nor extend the original tab timeout. */
    fun setAppBackground(background: Boolean) {
        backgroundRelease?.cancel()
        backgroundRelease = null
        if (delayedRelease == null) return
        if (!background) {
            liveViewManager.parkUsbTab(false)
        } else if (liveViewManager.parkUsbTab(true)) {
            backgroundRelease = viewModelScope.launch {
                delay(8_000L)
                endTabGracePeriod()
            }
        } else endTabGracePeriod()
    }

    fun keepWarmForTabSwitch() {
        if (hostId == null || liveViewState.value != LiveViewState.RUNNING) return
        delayedRelease?.cancel()
        liveViewManager.setTabIdle(true)
        delayedRelease = viewModelScope.launch {
            delay(30_000L)
            detachFromHost()
        }
    }

    fun endTabGracePeriod() {
        if (delayedRelease != null) detachFromHost()
    }

    fun onHostViewDestroyed() {
        if (delayedRelease == null) detachFromHost()
    }

    private fun cancelDelayedRelease() {
        backgroundRelease?.cancel()
        backgroundRelease = null
        delayedRelease?.cancel()
        delayedRelease = null
        liveViewManager.setTabIdle(false)
    }

    /**
     * 以 [id] 身份登记为监看宿主。页面每次 `onViewCreated` 都调，幂等：
     * 旋屏重建时 VM 是同一个实例，重复调用不会重复登记，也不会误判成「接管」。
     */
    fun attachAsHost(id: String) {
        cancelDelayedRelease()
        if (hostId == id) return
        hostId = id
        liveViewManager.attachHost(id)
    }

    var pausedByUser = false
    var monitoringUsb = false
    private var pendingStart: Job? = null
    private var requestedGeneration: Int? = null
    fun startLiveView(usbGeneration: Int? = null) {
        if (pendingStart?.isActive == true &&
            (usbGeneration == null || requestedGeneration == usbGeneration)) return
        requestedGeneration = usbGeneration
        // A generation change while a stale start is draining needs a new start.
        // LiveViewManager serializes both attempts on the existing start mutex.
        pendingStart = viewModelScope.launch { liveViewManager.startLiveView() }
    }

    fun detachFromHost() {
        cancelDelayedRelease()
        pendingStart?.cancel()
        pendingStart = null
        hostId?.let { liveViewManager.detachHost(it) }
        hostId = null
    }

    /**
     * 页面重新回到前台：把「本该在跑、实际已死」的会话拉回来。
     *
     * 修的是真机缺陷「退出全屏页后拍摄页取景不再恢复」：退出全屏时内嵌页并没有停流，
     * 但会话若死在 ERROR，就没有任何一处再驱动取流。判定口径见 `LvResumePolicy`。
     */
    fun resumeIfNeeded() {
        viewModelScope.launch { liveViewManager.resumeAfterHostReturn() }
    }

    /** 用户主动点停：`byUser=true` 会让本次会话不再被自动恢复路径拉起。 */
    suspend fun stopForHandoff(): Boolean {
        stopLiveView()
        return liveViewManager.awaitStop()
    }

    fun stopLiveView() {
        cancelDelayedRelease()
        liveViewManager.stopLiveView(byUser = true)
    }

    /**
     * VM 被回收才是「这个页面真的走了」（旋屏不回收 VM，所以旋屏不会走到这里）。
     * 放这里而不是 `onDestroyView`：后者在旋屏时也会触发，在那里停流正是 X1
     * 「旋屏黑屏 1-2s」的根因。
     */
    override fun onCleared() {
        detachFromHost()
        super.onCleared()
    }

    suspend fun touchFocus(x: Float, y: Float): Boolean = liveViewManager.touchFocus(x, y)
    internal suspend fun focus(intent:FocusIntent,x:Float=.5f,y:Float=.5f)=liveViewManager.focus(intent,x,y)
    internal fun cancelFocusRequests()=liveViewManager.cancelFocusRequests()

    /** MF 相对驱动（0x9204）：跟焦轮旋转换算成 direction + speed */
    internal fun focusStepAvailable()=liveViewManager.focusStepLease()!=null
    internal suspend fun requestFocusStep(step:FocusStep,held:Boolean=false)=liveViewManager.requestFocusStep(step,held)
    internal fun stopFocusStep()=liveViewManager.stopFocusStep()

    fun autoFocus() {
        viewModelScope.launch { liveViewManager.touchFocus(0.5f, 0.5f) }
    }

    fun cycleGrid() {
        liveViewManager.cycleGridOverlay()
    }

    fun zoomIn() = liveViewManager.zoomIn()
    fun zoomOut() = liveViewManager.zoomOut()
    fun resetZoom() = liveViewManager.resetZoom()
}
