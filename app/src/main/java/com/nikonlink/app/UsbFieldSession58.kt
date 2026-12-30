package com.nikonlink.app

import com.nikonlink.app.camera.gallery.TransferTask
import com.nikonlink.app.device.usb.UsbConnectionState

/** A USB attach may connect in the background even when its navigation request has expired. */
internal data class UsbEntry58(val tab: Int, val modeEpoch: Long) {
    fun allowed(current: Int, epoch: Long, intakeOnly: Boolean, enabled: Boolean, handedOff: Boolean): Boolean =
        !intakeOnly && enabled && !handedOff && modeEpoch == epoch && tab == current &&
            (tab == StudioRoute.CAMERA.id || tab == StudioRoute.SETTINGS.id)
}

/** Only the intake summary is scoped. Never mutate the transfer queue or discard retry history. */
internal fun currentUsbIntake58(
    all: List<TransferTask>, link: UsbConnectionState, session: Int?,
): List<TransferTask> {
    if (link != UsbConnectionState.CONNECTED || session == null) return emptyList()
    return all.filter { task ->
        val plan = task.automatic
        plan != null && !plan.manualCopy && plan.usbSession45 == session
    }
}
