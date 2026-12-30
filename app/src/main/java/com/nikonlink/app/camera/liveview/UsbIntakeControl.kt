package com.nikonlink.app.camera.liveview

import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.shared.common.AppSettings
import javax.inject.Inject
import javax.inject.Singleton

/** Both entry points share one persisted switch. Do not close PTP or change download/recipe preferences. */
@Singleton
class UsbIntakeControl @Inject constructor(
    private val settings: AppSettings,
    private val monitor: LiveViewManager,
    private val shooting: RemoteShootingManager
) {
    val enabled get() = settings.usbIntakeOnlyFlow

    fun setEnabled(enabled: Boolean): String? = synchronized(shooting) {
        if (settings.usbIntakeOnly == enabled) return null
        if (enabled && shooting.hasActiveSchedule) return "请先结束定时或间隔拍摄，再切换为仅收片"
        val movie=shooting.moviePresentation.value
        if (enabled && (shooting.commandPending178 || shooting.shootingState.value != ShootingState.IDLE ||
                movie.busy || movie.offersStop || movie.actualRecording))
            return "请先结束遥控拍摄或录像"
        settings.usbIntakeOnly = enabled
        // The shoot fragment can have no view while a 30-second warm monitor still owns USB.
        if(enabled) monitor.stopLiveView(byUser = true)
        return null
    }
}
