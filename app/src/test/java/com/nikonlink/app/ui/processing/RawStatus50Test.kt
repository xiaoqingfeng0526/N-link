package com.nikonlink.app.ui.processing

import com.nikonlink.app.device.usb.UsbConnectionState
import org.junit.Assert.*
import org.junit.Test

class RawStatus50Test {
    @Test fun waitingAndDeniedDoNotAppearDisconnected() {
        val states = UsbConnectionState.values()
        assertEquals(states.size, states.map { it.rawStatus50() }.toSet().size)
        assertEquals("USB 连接中", UsbConnectionState.CONNECTING.rawStatus50())
        assertEquals("USB 等待授权", UsbConnectionState.REQUESTING_PERMISSION.rawStatus50())
        assertEquals("USB 未获授权", UsbConnectionState.PERMISSION_DENIED.rawStatus50())
    }
    @Test fun existingRawCanBeEditedOfflineAndNoActionStartsTwice() {
        for (state in UsbConnectionState.values()) {
            assertTrue(state.canOpenRaw50(local=true,active=false))
            assertEquals(state==UsbConnectionState.CONNECTED,state.canOpenRaw50(local=false,active=false))
            for (local in listOf(true,false)) assertFalse(state.canOpenRaw50(local,active=true))
        }
    }
}
