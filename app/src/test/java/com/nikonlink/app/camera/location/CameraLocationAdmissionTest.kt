package com.nikonlink.app.camera.location

import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.liveview.LiveViewManager
import com.nikonlink.app.camera.liveview.LiveViewState
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.ap.ApConnectionService
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.UsbDiagnostics.Source
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CameraLocationAdmissionTest {
    private val usb = mockk<UsbPtpManager>(relaxed = true)
    private val wifi = mockk<PtpSessionManager>(relaxed = true)
    private val ap = mockk<ApConnectionService>(relaxed = true)
    private val live = mockk<LiveViewManager>()
    private val shooting = mockk<RemoteShootingManager>()
    private val transfers = mockk<TransferManager>()
    private val state = MutableStateFlow(LiveViewState.STOPPED)
    private val operation = MutableStateFlow(ShootingState.IDLE)
    private val channel = CameraLocationChannel(wifi, usb, ap, mockk(relaxed = true),
        { live }, { shooting }, { transfers })
    private val target = CameraLocationChannel.Target.Usb(14)

    init {
        every { usb.isConnected() } returns true
        every { usb.sessionGeneration } returns 14
        every { live.liveViewState } returns state
        every { shooting.shootingState } returns operation
        every { transfers.hasPendingTransfers() } returns false
    }

    @Test fun noUsbLocationCommandDuringStartupPreviewFocusCaptureOrTransfer() = runBlocking {
        suspend fun blocked() {
            for (source in listOf(Source.AUTO_LOCATION, Source.MANUAL_LOCATION, Source.CLEAR_LOCATION)) {
                assertTrue(channel.send(ByteArray(41), target, source) { true }.deferred)
            }
        }
        state.value = LiveViewState.STARTING
        blocked()
        state.value = LiveViewState.RUNNING
        blocked()
        state.value = LiveViewState.STOPPED
        every { usb.previewActive } returns true
        blocked()
        every { usb.previewActive } returns false
        every { usb.isFocusing } returns true
        blocked()
        every { usb.isFocusing } returns false
        for (value in ShootingState.values().filter { it != ShootingState.IDLE }) {
            operation.value = value
            blocked()
        }
        operation.value = ShootingState.IDLE
        every { transfers.hasPendingTransfers() } returns true
        blocked()
        coVerify(exactly = 0) { usb.sendCommandDataOut(any(), any(), any(), any(), any()) }
    }

    @Test fun staleOrRevokedRequestsCannotFallBackToAnotherBody() = runBlocking {
        val clear = CameraLocationPayload.disabled()
        assertTrue(channel.send(clear, target, Source.CLEAR_LOCATION) { false }.deferred)
        every { usb.sessionGeneration } returns 15
        assertTrue(channel.send(clear, target, Source.CLEAR_LOCATION) { true }.deferred)
        every { usb.isConnected() } returns false
        every { wifi.isConnected() } returns true
        assertTrue(channel.send(clear, target, Source.CLEAR_LOCATION) { true }.deferred)
        coVerify(exactly = 0) { usb.sendCommandDataOut(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { wifi.sendCommandWithDataOut(any(), any(), any()) }
    }

    @Test fun cameraErrorIsNotADeferredWriteOrASecondAttempt() = runBlocking {
        coEvery { usb.sendCommandDataOut(any(), any(), any(), any(), any()) } returns -1
        val result = channel.send(CameraLocationPayload.disabled(), target, Source.CLEAR_LOCATION) { true }
        assertFalse(result.deferred)
        assertFalse(result.ok)
        coVerify(exactly = 1) {
            usb.sendCommandDataOut(PtpConstants.OP_NIKON_UPDATE_LOCATION, emptyList(), any(), 14, any())
        }
    }
}
