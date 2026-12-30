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
import kotlinx.coroutines.*
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Admission178Test {
    private val settings = AppSettings(RuntimeEnvironment.getApplication())
    private val usb = mockk<UsbPtpManager>(relaxed = true) {
        every { isConnected() } returns true
        every { sessionGeneration } returns 12
    }
    private val live = mockk<LiveViewManager>(relaxed = true)
    private val manager = RemoteShootingManager(mockk(relaxed = true), usb, mockk(relaxed = true), live, settings)
    private val control = UsbIntakeControl(settings, live, manager)


    private fun setup() {
        settings.usbIntakeOnly=false
        coEvery { usb.afDrive() } returns true
        coEvery { usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE, any(), any()) } returns UsbPtpResponse(1,0x2001, emptyList())
    }
    @Test fun timerExcludesIntervalAndSingleShot() = runBlocking {
        setup()
        try {
            manager.startTimerCapture(60)
            val owner=requireNotNull(manager.monitorTimer)
            manager.startIntervalCapture(IntervalConfig(intervalMs=60_000,totalShots=2))
            val single=manager.capture(false)
            assertNull(manager.monitorInterval)
            assertFalse(single)
            assertSame(owner,manager.monitorTimer)
            coVerify(exactly=0){usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE,any(),any())}
        } finally { manager.stop() }
    }
    @Test fun idleGapExcludesTimerAndManualShutter() = runBlocking {
        setup()
        try {
            manager.startIntervalCapture(IntervalConfig(intervalMs=60_000,totalShots=2))
            withTimeout(12000){manager.intervalProgress.first { it.completedShots==1 }}
            assertEquals(ShootingState.IDLE,manager.shootingState.value)
            val single=manager.capture(false)
            manager.startTimerCapture(60)
            assertNull(manager.monitorTimer)
            assertFalse(single)
            coVerify(exactly=1){usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE,any(),any())}
        } finally { manager.stop() }
    }
    @Test fun recordingBodyBlocksShutterAndSchedules()=runBlocking {
        setup()
        try {
            val wire=IntakeWire(IntakeChannel.USB,12)
            assertTrue(manager.observeMovieBody(BodyMovieReadback(wire,1,BodyMovieState.RECORDING)))
            val single=manager.capture(false)
            manager.startTimerCapture(60)
            assertFalse(single)
            assertFalse(manager.hasActiveSchedule)
            coVerify(exactly=0){usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE,any(),any())}
            assertTrue(manager.observeMovieBody(BodyMovieReadback(wire,2,BodyMovieState.STOPPED)))
            assertTrue(manager.capture(false))
        } finally { manager.stop() }
    }
    @Test fun waitingForMovieSelectorOwnsTheConnection()=runBlocking {
        setup()
        val entered=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        coEvery {usb.getDevicePropValue(0xD1A6)} coAnswers {entered.complete(Unit); release.await(); byteArrayOf(0)}
        val movie=async(Dispatchers.Default) {manager.startVideoRecording()}
        try{
            withTimeout(12000){entered.await()}
            manager.startTimerCapture(60)
            assertFalse(manager.hasActiveSchedule)
            assertFalse(manager.capture(false))
            assertNotNull(control.setEnabled(true))
        } finally { release.complete(Unit);movie.await();manager.stop() }
    }
    @Test fun stoppedReadbackDoesNotOverrideAnActiveShutter()=runBlocking {
        setup()
        val entered=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        coEvery {usb.afDrive()} coAnswers {entered.complete(Unit);release.await();true}
        val wire=IntakeWire(IntakeChannel.USB,12)
        assertTrue(manager.observeMovieBody(BodyMovieReadback(wire,1,BodyMovieState.STOPPED)))
        coEvery {usb.getDevicePropValue(0xD1A6)} returns byteArrayOf(0)
        val pending=async(Dispatchers.Default){manager.capture(true,0)}
        try {
            withTimeout(12000){entered.await()}
            assertFalse(manager.startVideoRecording())
            coVerify(exactly=0){usb.getDevicePropValue(0xD1A6)}
            assertFalse(manager.capture(false))
        } finally {release.complete(Unit);pending.await();manager.stop()}
        assertTrue(manager.capture(false))
    }
    @Test fun recordingDuringFocusSuppressesRelease() = runBlocking {
        setup()
        coEvery { usb.afDrive() } coAnswers {
            manager.observeMovieBody(BodyMovieReadback(IntakeWire(IntakeChannel.USB,12), 1, BodyMovieState.RECORDING))
            true
        }
        assertFalse(manager.capture(true,0))
        coVerify(exactly=0){usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE,any(),any())}
    }
    @Test fun pendingShotExcludesBulbAndCancellationReleasesOwner() = runBlocking {
        setup()
        val entered=CompletableDeferred<Unit>()
        coEvery { usb.afDrive() } coAnswers { entered.complete(Unit); awaitCancellation() }
        val pending=launch(Dispatchers.Default) { manager.capture(true,0) }
        try {
            withTimeout(12000){ entered.await() }
            assertFalse(manager.bulbStartTimed(20))
            coVerify(exactly=0){usb.getDevicePropValue(PtpConstants.PROP_EXPOSURE_TIME)}
            assertNotNull(control.setEnabled(true))
        }finally { pending.cancelAndJoin() }
        assertNull(control.setEnabled(true))
        assertNull(control.setEnabled(false))
        assertTrue(manager.capture(false))
    }
    @Test fun noIntakeOrSecondShotBeforeFirstGuardReturns()=runBlocking {
        setup()
        val entered=CompletableDeferred<Unit>()
        val stop=java.util.concurrent.CountDownLatch(1)
        every { live.beginCaptureGuard() } answers {
            entered.complete(Unit); check(stop.await(12,java.util.concurrent.TimeUnit.SECONDS))
        }
        val held=async(Dispatchers.Default){manager.capture(false)}
        try {
            withTimeout(12000){entered.await()}
            assertEquals(ShootingState.IDLE,manager.shootingState.value)
            assertNotNull(control.setEnabled(true))
            repeat(10){manager.startTimerCapture(5)}
            assertFalse(manager.hasActiveSchedule)
        }finally{ stop.countDown();manager.cancelTimer() }
        assertTrue(held.await())
        assertNull(control.setEnabled(true))
    }
    private suspend fun captureAP(swapAt:Int) {
        setup()
        every{ usb.isConnected() } returns false
        val ap=mockk<com.nikonlink.app.device.ap.ApConnectionService>(relaxed=true)
        val bridge=mockk<com.camerakit.ap.ApEngineBridge>()
        every{ ap.isConnected() } returns true
        every{ ap.bridge() } returns bridge
        val state=mockk<kotlinx.coroutines.flow.StateFlow<com.camerakit.api.CameraState>>()
        val session=mockk<com.camerakit.api.CameraSession>()
        every{ ap.session() } returns session
        every{ ap.state } returns state
        var generation=mockk<com.camerakit.api.CameraState.Connected>(relaxed=true)
        every{ state.value } answers { generation }
        val calls=mutableListOf<Int>()
        coEvery{ bridge.command(any(),any()) } coAnswers {
            val code=firstArg<Int>()
            calls.add(code)
            if(calls.size==swapAt) generation=mockk<com.camerakit.api.CameraState.Connected>(relaxed=true)
            if(code==PtpConstants.OP_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA)
                com.camerakit.ap.ApCmdResult(false,PtpConstants.RESPONSE_PARAMETER_NOT_SUPPORTED)
            else com.camerakit.ap.ApCmdResult(true,0x2001)
        }
        val camera=RemoteShootingManager(mockk(relaxed=true),usb,ap,live,settings)
        val success=camera.capture(true,0)
        val expected=listOf(PtpConstants.OP_NIKON_AF_DRIVE,PtpConstants.OP_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
            PtpConstants.OP_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,PtpConstants.OP_INITIATE_CAPTURE)
        assertEquals(if(swapAt==0)expected else expected.take(swapAt),calls)
        assertEquals(swapAt==0,success)
    }
    @Test fun apReconnectDuringAf()=runBlocking { captureAP(1) }
    @Test fun apReconnectBeforeRetry()=runBlocking { captureAP(2) }
    @Test fun apReconnectBeforeLegacyFallback()=runBlocking { captureAP(3) }
    @Test fun stableApPreservesFallback()=runBlocking { captureAP(0) }
}
