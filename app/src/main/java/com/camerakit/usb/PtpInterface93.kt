package com.camerakit.usb

import android.hardware.usb.UsbInterface

/** Never infer a PTP transport from these two known non-PTP interfaces.
 * Match the interface, not the camera VID/PID. Composite devices may still
 * offer an independent standard still-image/PTP function. */
internal fun UsbInterface.excludedFromPtp93(): Boolean =
    interfaceClass == 0xff && (
        (interfaceSubclass == 0xf0 && interfaceProtocol == 0x00) ||  // stock iPhone mode
        (interfaceSubclass == 0x41 && interfaceProtocol == 0x03)     // dedicated N-Link stream
    )
