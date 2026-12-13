package com.nikonlink.app.camera.location

import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.liveview.LiveViewManager
import com.nikonlink.app.camera.liveview.LiveViewState
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.shared.common.UsbDiagnostics.Action as UsbAction
import com.nikonlink.app.shared.common.UsbDiagnostics.Source as UsbSource
import dagger.Lazy
import com.nikonlink.app.device.ap.ApConnectionService
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppEventLogger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 0x9523 的发送通道：USB > AP 直连 > PTP/IP（STA/普通 WiFi）依次尝试。
 *
 * 45 版在三个故障窗口里分别看到 0x9523 持 USB 唯一命令锁 5040/5033/5021ms。
 * 这是停帧的直接阻塞点，不代表已证明 USB 重枚举的物理原因。只在空闲时准入。
 */
@Singleton
class CameraLocationChannel @Inject constructor(
    private val ptpSession: PtpSessionManager,
    private val usbPtpManager: UsbPtpManager,
    private val apConnection: ApConnectionService,
    private val eventLogger: AppEventLogger,
    private val live: Lazy<LiveViewManager>,
    private val shooting: Lazy<RemoteShootingManager>,
    private val transfers: Lazy<TransferManager>,
) {

    internal sealed interface Target {
        data class Usb(val session: Int) : Target
        data class Ap(val bridge: com.camerakit.ap.ApEngineBridge) : Target
        data class Wifi(val generation: Int) : Target
    }

    internal fun target(): Target? = when {
        usbPtpManager.isConnected() -> Target.Usb(usbPtpManager.sessionGeneration)
        apConnection.isConnected() -> apConnection.bridge()?.let { Target.Ap(it) }
        ptpSession.isConnected() -> Target.Wifi(ptpSession.connectGeneration)
        else -> null
    }

    // Never poll the camera for admission. Only read local state; check once more
    // inside commandMutex in case a higher-priority use started during the wait.
    internal fun busy(target: Target): Boolean = target is Target.Usb && (
        usbPtpManager.previewActive || usbPtpManager.warmingUp || usbPtpManager.isFocusing ||
            usbPtpManager.handedOff || live.get().liveViewState.value != LiveViewState.STOPPED ||
            shooting.get().shootingState.value != ShootingState.IDLE || transfers.get().hasPendingTransfers()
        )

    internal fun deferred(source: UsbSource) {
        usbPtpManager.trace(UsbAction.DEFERRED, source)
    }

    data class SendResult(
        val ok: Boolean,
        val code: Int,
        val transport: String
    ) {
        val deferred: Boolean get() = code == UsbPtpManager.NOT_SUBMITTED
        val unsupported: Boolean
            get() = code == PtpConstants.RESPONSE_OPERATION_NOT_SUPPORTED
    }

    fun isAvailable(): Boolean =
        usbPtpManager.isConnected() || apConnection.isConnected() || ptpSession.isConnected()

    /** PTP/IP 会话已明确声明不支持 0x9523 时提前拦下，避免每个周期都白发一包。 */
    fun knownUnsupported(): Boolean {
        if (usbPtpManager.isConnected() || apConnection.isConnected()) return false
        val ops = ptpSession.lastSupportedOperations ?: return false
        return PtpConstants.OP_NIKON_UPDATE_LOCATION !in ops
    }

    internal suspend fun send(
        payload: ByteArray, destination: Target, source: UsbSource, allowed: () -> Boolean,
    ): SendResult {
        // A pending USB update or clear must never fall through to another connected body.
        if (!allowed() || target() != destination)
            return SendResult(false, UsbPtpManager.NOT_SUBMITTED, "none")
        val result = when (destination) {
            is Target.Usb -> {
                if (busy(destination)) {
                    deferred(source)
                    return SendResult(false, UsbPtpManager.NOT_SUBMITTED, "usb")
                }
                val code = usbPtpManager.sendCommandDataOut(
                    PtpConstants.OP_NIKON_UPDATE_LOCATION, emptyList(), payload, destination.session,
                    canBegin = { allowed() && !busy(destination) },
                )
                usbPtpManager.trace(if (code == UsbPtpManager.NOT_SUBMITTED) UsbAction.DEFERRED
                    else UsbAction.SUBMITTED, source)
                SendResult(code == PtpConstants.RESPONSE_OK, code, "usb")
            }

            is Target.Ap -> {
                val raw = destination.bridge.rawTransact(
                    PtpConstants.OP_NIKON_UPDATE_LOCATION,
                    emptyList(),
                    payload
                )
                SendResult(raw?.isOk == true, raw?.code ?: -1, "ap")
            }

            is Target.Wifi -> {
                val response = ptpSession.sendCommandWithDataOut(
                    PtpConstants.OP_NIKON_UPDATE_LOCATION,
                    emptyList(),
                    payload
                )
                SendResult(response.isOk, response.responseCode, "ptp")
            }
        }
        eventLogger.event(
            "gps_camera_send",
            "ok" to result.ok,
            "code" to "0x${result.code.toString(16)}",
            "transport" to result.transport
        )
        return result
    }
}
