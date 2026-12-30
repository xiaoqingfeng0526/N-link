package com.nikonlink.app.device.usb

/** Android grants access through its attach chooser. Background discovery must never
 * start a second chooser, especially when a device has just re-enumerated. */
internal enum class UsbPermissionPolicy {
    OPEN, WAIT_FOR_SYSTEM, REQUEST, IGNORE;

    companion object {
        fun decide(granted: Boolean, explicit: Boolean, pending: Boolean, handedOff: Boolean) = when {
            handedOff && !explicit -> IGNORE
            granted -> OPEN
            pending -> IGNORE
            explicit -> REQUEST
            else -> WAIT_FOR_SYSTEM
        }
    }
}
