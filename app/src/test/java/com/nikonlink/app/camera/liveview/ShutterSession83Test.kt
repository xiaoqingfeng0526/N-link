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
class ShutterSession83Test {
    private val settings = AppSettings(RuntimeEnvironment.getApplication())
    private val usb = mockk<UsbPtpManager>(relaxed = true) {
        every { isConnected() } returns true
        every { sessionGeneration } returns 12
    }
    private val live = mockk<LiveViewManager>(relaxed = true)
    private val manager = RemoteShootingManager(mockk(relaxed = true), usb, mockk(relaxed = true), live, settings)
    // A changed camera connection must never inherit a delayed shutter request.

    private val generation=java.util.concurrent.atomic.AtomicLong(12L)
    private val wires=java.util.concurrent.CopyOnWriteArrayList<Long>()
    private fun install(afSwap:Boolean=false){
        settings.usbIntakeOnly=false
        every { usb.sessionGeneration } answers { generation.get().toInt() }
        coEvery { usb.afDrive() } coAnswers { if(afSwap) generation.incrementAndGet(); true }
        coEvery { usb.sendCommand(PtpConstants.OP_INITIATE_CAPTURE, any(), any()) } coAnswers {
            wires+=generation.get()
            UsbPtpResponse(1,0x2001,emptyList())
        }
    }
    @Test fun fixedSessionStillReceivesExactlyOneCommand()=runBlocking {
        install()
        assertTrue(manager.capture(true,1L))
        assertEquals(listOf(12L),wires.toList())
    }
    @Test fun afterAutofocusNeverReleaseOnAnotherConnection()=runBlocking {
        install(true)
        manager.capture(true,1L)
        assertTrue("after AF $wires",wires.isEmpty())
    }
    @Test fun timerTaskDoesNotRetargetAcrossUsbSessions()=runBlocking {
        install()
        try {
            manager.startTimerCapture(1)
            check(manager.hasActiveSchedule)
            generation.incrementAndGet()
            withTimeout(12_000){while(manager.hasActiveSchedule) kotlinx.coroutines.delay(25)}
            assertTrue("timer $wires",wires.isEmpty())
        }finally{manager.cancelTimer()}
    }
    @Test fun intervalDoesNotRetargetAcrossUsbSessions()=runBlocking {
        install()
        try {
            manager.startIntervalCapture(IntervalConfig(intervalMs=600L,totalShots=2))
            withTimeout(12_000){manager.intervalProgress.first{it.completedShots==1}}
            check(wires.toList()==listOf(12L))
            generation.incrementAndGet()
            withTimeout(12_000){while(manager.hasActiveSchedule) kotlinx.coroutines.delay(25)}
            assertEquals("interval $wires",listOf(12L),wires.toList())
        }finally{manager.cancelInterval()}
    }
}
