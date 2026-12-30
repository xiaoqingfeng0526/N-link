package com.nikonlink.app

import com.nikonlink.app.camera.gallery.AutoOutput
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.TransferTask
import com.nikonlink.app.camera.gallery.TransferTaskStatus
import com.nikonlink.app.device.usb.UsbConnectionState
import org.junit.Assert.*
import org.junit.Test

class UsbFieldSession58Test {
    @Test fun editAndDeliverySurfacesKeepTheirFocus() {
        for (route in StudioRoute.entries) {
            val gate = UsbEntry58(route.id, 9L)
            val monitoring = route == StudioRoute.CAMERA || route == StudioRoute.SETTINGS
            assertEquals(route.name, monitoring, gate.allowed(route.id, 9, false, true, false))
            assertFalse(gate.allowed(route.id, 9, true, true, false))
            assertFalse(gate.allowed(route.id, 9, false, false, false))
        }
    }

    @Test fun awaitingPermissionDoesNotSurviveChangingDestinationOrIntakeMode() {
        val tab = StudioRoute.SETTINGS.id
        val gate = UsbEntry58(tab, 8)
        assertTrue(gate.allowed(tab, 8, false, true, false))
        assertFalse(gate.allowed(StudioRoute.EDITOR.id, 8, false, true, false))
        assertFalse(gate.allowed(tab, 9, true, true, false))
        assertFalse(gate.allowed(tab, 10, false, true, false))
        assertFalse(gate.allowed(tab, 8, false, true, true))
    }

    private fun task(session: Int?, manual: Boolean = false) = TransferTask(
        CameraFile(1, "DSC_001.JPG", 500L, 0x3801, 1), TransferTaskStatus.FAILED,
        automatic = AutoOutput(true, false, null, manualCopy = manual, usbSession45 = session),
    )

    @Test fun sameHandleOnAnotherCameraDoesNotLeakFailureOrEraseHistory() {
        val old = task(10)
        val active = task(11)
        val done = active.copy(status = TransferTaskStatus.COMPLETED)
        val queue = listOf(old, active, done, task(null), task(11, true), active.copy(automatic = null))
        val scoped = currentUsbIntake58(queue, UsbConnectionState.CONNECTED, 11)
        assertEquals(listOf(active, done), scoped)
        assertSame(active, scoped.single { it.status == TransferTaskStatus.FAILED })
        assertEquals(5, queue.count { it.status == TransferTaskStatus.FAILED })
        assertSame(old, queue.first())
        val retried = queue.map { if (it === active) it.copy(status = TransferTaskStatus.PENDING) else it }
        assertFalse(currentUsbIntake58(retried, UsbConnectionState.CONNECTED, 11)
            .any { it.status == TransferTaskStatus.FAILED })
        assertEquals(4, retried.count { it.status == TransferTaskStatus.FAILED })
    }

    @Test fun noHistoricalErrorWhileDetachedOrAwaitingPermission() {
        val queue = listOf(task(17))
        for (state in UsbConnectionState.entries) {
            assertEquals(state == UsbConnectionState.CONNECTED, currentUsbIntake58(queue, state, 17).isNotEmpty())
            assertTrue(currentUsbIntake58(queue, state, null).isEmpty())
        }
        assertTrue(currentUsbIntake58(queue, UsbConnectionState.CONNECTED, 18).isEmpty())
    }
}
