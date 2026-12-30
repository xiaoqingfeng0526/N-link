package com.nikonlink.app.camera.liveview

import com.nikonlink.app.camera.gallery.IntakeChannel
import com.nikonlink.app.camera.gallery.IntakeWire
import com.nikonlink.app.capture.BodyMovieReadback
import com.nikonlink.app.capture.BodyMovieState
import com.nikonlink.app.capture.IntervalConfig
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbPtpResponse
import com.nikonlink.app.shared.common.AppSettings
import io.mockk.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MonitorScheduleGuardTest {
    private val settings = AppSettings(RuntimeEnvironment.getApplication())
    private val usb = mockk<UsbPtpManager>(relaxed = true) {
        every { isConnected() } returns true
        every { sessionGeneration } returns 12
    }
    private val live = mockk<LiveViewManager>(relaxed = true)
    private val manager = RemoteShootingManager(mockk(relaxed = true), usb, mockk(relaxed = true), live, settings)
    private val control = UsbIntakeControl(settings, live, manager)

    @Test fun idleGapBlocksIntakeAndRecordingEvenWithStoppedReadbackButAllowsStop() = runBlocking {
        settings.usbIntakeOnly = false
        val epoch = settings.usbIntakeEpoch45.value
        val wire = IntakeWire(IntakeChannel.USB, 12)
        coEvery { usb.afDrive() } returns true
        coEvery { usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE, any(), any()) } returns
            UsbPtpResponse(1, 0x2001, emptyList())
        coEvery { usb.stopMovieRecordingResult() } returns (true to 0x2001)
        try {
            manager.startIntervalCapture(IntervalConfig(intervalMs = 60_000L, totalShots = 2))
            val first = withTimeout(12_000) { manager.intervalProgress.first { it.completedShots == 1 } }
            assertTrue(first.lastShotSuccess)
            assertEquals(ShootingState.IDLE, manager.shootingState.value)
            assertTrue(manager.hasActiveSchedule)
            assertNotNull(control.setEnabled(true))
            assertFalse(settings.usbIntakeOnly)
            assertEquals(epoch, settings.usbIntakeEpoch45.value)
            verify(exactly = 0) { live.stopLiveView(byUser = true) }

            assertFalse(manager.startVideoRecording())
            assertTrue(manager.observeMovieBody(BodyMovieReadback(wire, 1, BodyMovieState.STOPPED)))
            assertFalse(manager.startVideoRecording())
            assertNull(manager.moviePresentation.value.pending)
            coVerify(exactly = 0) { usb.startMovieRecordingResult() }
            assertTrue(manager.observeMovieBody(BodyMovieReadback(wire, 2, BodyMovieState.RECORDING)))
            assertTrue(manager.stopVideoRecording())
            coVerify(exactly = 1) { usb.stopMovieRecordingResult() }
            assertTrue(manager.hasActiveSchedule)
        } finally {
            manager.cancelInterval()
        }
        assertFalse(manager.hasActiveSchedule)
    }

    @Test fun scheduleDoesNotBlockExitOrSameValueAndCancelRestoresEntry() {
        settings.usbIntakeOnly = false
        manager.startTimerCapture(60)
        try {
            assertTrue(manager.hasActiveSchedule)
            val previous = requireNotNull(manager.monitorTimer)
            manager.startTimerCapture(60)
            assertNotSame(previous, requireNotNull(manager.monitorTimer))
            assertNull(control.setEnabled(false))
            assertNotNull(control.setEnabled(true))
            // Simulate an externally restored intake preference while the timer is still owned.
            settings.usbIntakeOnly = true
            assertNull(control.setEnabled(true))
            assertNull(control.setEnabled(false))
            assertFalse(settings.usbIntakeOnly)
        } finally {
            manager.cancelTimer()
        }
        assertFalse(manager.hasActiveSchedule)
        assertNull(control.setEnabled(true))
        assertTrue(settings.usbIntakeOnly)
        assertNull(control.setEnabled(false))
    }
}
