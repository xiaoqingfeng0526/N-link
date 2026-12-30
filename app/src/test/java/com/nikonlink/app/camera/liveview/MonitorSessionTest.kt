package com.nikonlink.app.camera.liveview

import com.nikonlink.app.ShootingBack
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.IntervalConfig
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.ShootingBack.Action
import com.nikonlink.app.device.usb.UsbPtpEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import com.nikonlink.app.camera.params.CameraParameterManager
import com.nikonlink.app.camera.params.IsoCatalog
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbPtpResponse
import com.nikonlink.app.ui.liveview.sourceToZoom
import com.nikonlink.app.ui.liveview.zoomToSource
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MonitorSessionTest {
    private val usb = mockk<UsbPtpManager>(relaxed = true) {
        every { isConnected() } returns true
        every { isAlive() } returns false
    }
    private val context = RuntimeEnvironment.getApplication()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun receiptOnlyDropsQueuedIsoAndNewPropertyReadsThenResumes() = kotlinx.coroutines.test.runTest {
        val settings = AppSettings(context)
        val ptp = mockk<PtpSessionManager>(relaxed = true) {
            every { events } returns MutableSharedFlow()
        }
        val events = MutableSharedFlow<UsbPtpEvent>(extraBufferCapacity = 8)
        every { usb.events } returns events
        every { usb.previewActive } returns true
        every { usb.warmingUp } returns false
        every { usb.isFocusing } returns false
        val manager = CameraParameterManager(context, ptp, usb, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), settings)
        val battery = PtpConstants.PROP_BATTERY_LEVEL
        coEvery { usb.getDevicePropValue(battery) } returns byteArrayOf(88)
        manager.start(backgroundScope)
        runCurrent()
        events.emit(UsbPtpEvent(0x4006, 0, listOf(0xd054)))
        runCurrent()
        settings.usbIntakeOnly = true
        events.emit(UsbPtpEvent(0x4006, 0, listOf(battery)))
        manager.refreshMonitorControls()
        manager.readAllParameters()
        manager.startModeWatch()
        runCurrent()
        manager.stopModeWatch()
        settings.usbIntakeOnly = false
        advanceTimeBy(120)
        coVerify(exactly = 0) { usb.getDevicePropValue(any()) }
        events.emit(UsbPtpEvent(0x4006, 0, listOf(battery)))
        runCurrent()
        coVerify(exactly = 1) { usb.getDevicePropValue(battery) }
    }

    @Test fun receiptOnlyRefusesRemoteStartsAndResumesWhenOff() = runBlocking {
        val settings = AppSettings(context)
        val manager = RemoteShootingManager(mockk(relaxed = true), usb, mockk(relaxed = true),
            mockk(relaxed = true), settings)
        settings.usbIntakeOnly = true
        assertFalse(manager.halfPressFocus())
        assertFalse(manager.capture(autofocus = false))
        assertFalse(manager.bulbStart())
        assertFalse(manager.startVideoRecording())
        assertFalse(manager.setCameraDisplayMode(true))
        manager.startContinuousFocus()
        manager.startIntervalCapture(IntervalConfig())
        manager.startTimerCapture(60)
        assertEquals(ShootingState.IDLE, manager.shootingState.value)
        coVerify(exactly = 0) { usb.afDrive() }
        verify(exactly = 0) { usb.holdFocus(true) }
        settings.usbIntakeOnly = false
        coEvery { usb.afDrive() } returns true
        assertTrue(manager.halfPressFocus())
        coVerify(exactly = 1) { usb.afDrive() }
    }

    @Test fun firstVerifiedUsbProbeGoesToPreviewWithoutAnotherRead() = runBlocking {
        val manager = LiveViewManager(mockk(relaxed = true), usb, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), AppSettings(context), context)
        coEvery { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) } returns
            UsbPtpResponse(1, 0x2001, emptyList())
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val probe = byteArrayOf(42, 43, 44)
        coEvery { usb.getLiveViewImage() } coAnswers {
            if (reads.getAndIncrement() == 0) probe else { delay(50); byteArrayOf(51, 52, 53) }
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { manager.latestFrame.first() }
        try {
            assertTrue(manager.startLiveView())
            assertSame(probe, withTimeout(2000) { first.await() }.data)
            coVerify(exactly = 0) { usb.getDevicePropValue(PtpConstants.PROP_NIKON_LV_PROHIBIT_CONDITION) }
        } finally {
            first.cancel()
            manager.stopLiveView()
            manager.awaitStop()
        }
        Unit
    }

    @Test fun pendingUsbTransactionNeverRedirectsToClosedWifiAndRestartWaitsForEnd() = runBlocking {
        val wifi = mockk<PtpSessionManager>(relaxed = true)
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        coEvery { usb.getDevicePropValue(any()) } returns null
        coEvery { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) } answers {
            calls.add("start")
            UsbPtpResponse(1, 0x2001, emptyList())
        }
        coEvery { usb.getLiveViewImage() } coAnswers { delay(10); byteArrayOf(1, 2, 3) }
        coEvery { usb.stopLiveView() } coAnswers { delay(80); calls.add("end"); true }
        val manager = LiveViewManager(wifi, usb, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), AppSettings(context), context)
        try {
            assertTrue(manager.startLiveView())
            manager.stopLiveView(byUser = true)
            assertTrue(manager.startLiveView())
            assertEquals(listOf("start", "end", "start"), calls)
            coVerify(exactly = 0) { wifi.getDevicePropValue(any()) }
        } finally {
            manager.stopLiveView()
            withTimeout(2000) { while (calls.lastOrNull() != "end") delay(10) }
        }
    }

    @Test fun tabReturnReusesSessionAndBusyAfDriveNeedsANewExplicitTap() = runBlocking {
        val manager = LiveViewManager(mockk(relaxed = true), usb, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), AppSettings(context), context)
        val ok = UsbPtpResponse(1, 0x2001, emptyList())
        val busy = UsbPtpResponse(1, 0x2019, emptyList())
        coEvery { usb.getDevicePropValue(any()) } returns null
        coEvery { usb.sendCommand(any(), any(), any()) } returns ok
        coEvery { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) } returnsMany
            listOf(UsbPtpResponse(1, 0x200f, emptyList()), ok)
        coEvery { usb.getLiveViewImage() } coAnswers { delay(10); byteArrayOf(1, 2, 3) }
        coEvery { usb.sendCommand(PtpConstants.OP_NIKON_AF_DRIVE, any(), any()) } returnsMany
            listOf(busy, ok, UsbPtpResponse(1, 0x2005, emptyList()))
        val vm = LiveViewViewModel(manager)
        try {
            vm.attachAsHost("test")
            assertTrue(manager.startLiveView())
            vm.keepWarmForTabSwitch()
            vm.onHostViewDestroyed()
            assertEquals(listOf("test"), manager.activeHosts())
            vm.attachAsHost("test")
            assertTrue(manager.startLiveView())
            coVerify(exactly = 2) { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) }
            coVerify(exactly = 1) { usb.sendCommand(PtpConstants.OP_NIKON_DEVICE_READY, any(), any()) }
            coVerify(exactly = 0) { usb.stopLiveView() }
            assertFalse(manager.touchFocus(.25f, .65f))
            assertTrue(manager.touchFocus(.7f, .4f))
            coVerify(exactly = 2) { usb.sendCommand(PtpConstants.OP_NIKON_AF_DRIVE, any(), any()) }
            vm.keepWarmForTabSwitch()
            vm.endTabGracePeriod()
            assertTrue(manager.activeHosts().isEmpty())
        } finally {
            vm.detachFromHost()
            manager.stopLiveView()
        }
    }

    @Test fun dialAndGetSetPreventInvalidWritesEvenFromAnOldSheet() = runBlocking {
        val manager = CameraParameterManager(context, mockk(relaxed = true), usb, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
        var mode = 3
        coEvery { usb.getDevicePropValue(PtpConstants.PROP_EXPOSURE_PROGRAM_MODE) } answers {
            byteArrayOf(mode.toByte(), 0)
        }
        coEvery { usb.sendCommandWithData(PtpConstants.OP_GET_DEVICE_PROP_DESC, any(), any(), any(), any(), any()) } answers {
            val code = secondArg<List<Int>>().single()
            byteArrayOf(code.toByte(), (code shr 8).toByte(), 4, 0, 0)
        }
        assertFalse(manager.setShutterSpeed(40)) // A
        assertFalse(manager.setAperture(400)) // read-only
        mode = 4
        assertFalse(manager.setAperture(400)) // S
        assertFalse(manager.setShutterSpeed(40)) // both D100 and 500D read-only
        mode = 2
        assertFalse(manager.setShutterSpeed(40))
        assertFalse(manager.setAperture(400))
        coVerify(exactly = 0) { usb.setDevicePropValue(any(), any()) }
    }

    @Test fun reenumerationDuringStreamingDoesNotStopTheNewGeneration() = runBlocking {
        val manager = LiveViewManager(mockk(relaxed = true), usb, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), AppSettings(context), context)
        var generation = 1
        every { usb.sessionGeneration } answers { generation }
        coEvery { usb.getDevicePropValue(any()) } returns null
        coEvery { usb.sendCommand(any(), any(), any()) } returns UsbPtpResponse(1, 0x2001, emptyList())
        coEvery { usb.getLiveViewImage() } coAnswers { delay(5); byteArrayOf(1, 2, 3) }
        try {
            assertTrue(manager.startLiveView())
            repeat(5) {
                generation++
                assertTrue(manager.startLiveView())
            }
            coVerify(exactly = 6) { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) }
            coVerify(exactly = 0) { usb.stopLiveView() }
        } finally {
            manager.stopLiveView()
            manager.awaitStop()
        }
    }

    @Test fun autoIsoIsIndependentOfManualSensitivityAndRejectedWritesStayUnconfirmed() = runBlocking {
        var auto = 0
        var iso = 200
        val manager = CameraParameterManager(context, mockk(relaxed = true), usb, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
        coEvery { usb.getDevicePropValue(0xd054) } answers { byteArrayOf(auto.toByte()) }
        coEvery { usb.getDevicePropValue(0x500f) } answers { byteArrayOf(iso.toByte(), (iso shr 8).toByte()) }
        coEvery { usb.setDevicePropValue(0xd054, any()) } answers {
            auto = secondArg<ByteArray>().single().toInt()
            true
        }
        coEvery { usb.setDevicePropValue(0x500f, any()) } answers {
            val bytes = secondArg<ByteArray>()
            iso = (bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8)
            true
        }
        assertTrue(manager.setIso(IsoCatalog.AUTO_ISO_RAW))
        assertEquals(1, auto)
        assertEquals(200, iso)
        assertEquals("AUTO｜实值不可读", manager.iso.value.currentValue)
        assertTrue(manager.setIso(800))
        assertEquals(0, auto)
        assertEquals(800, manager.iso.value.rawValue)
        coEvery { usb.setDevicePropValue(0x500f, any()) } returns true
        assertFalse(manager.setIso(1600))
        assertEquals(800, manager.iso.value.rawValue)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun bodyIsoEventsSurviveWarmupAndUnknownAutoIsNeverDisplayedAsItsFloor() =
        kotlinx.coroutines.test.runTest {
            val ptp = mockk<PtpSessionManager>(relaxed = true) {
                every { events } returns MutableSharedFlow()
            }
            val events = MutableSharedFlow<UsbPtpEvent>(extraBufferCapacity = 8)
            var warm = true
            var auto = 1
            var manual = 400
            every { usb.events } returns events
            every { usb.sessionGeneration } returns 9
            every { usb.previewActive } returns true
            every { usb.isZ6II } returns true
            every { usb.warmingUp } answers { warm }
            coEvery { usb.getDevicePropValue(any()) } returns null
            coEvery { usb.getDevicePropValue(0xd054) } answers { byteArrayOf(auto.toByte()) }
            coEvery { usb.getDevicePropValue(0x500f) } answers {
                if (manual == 0) null else byteArrayOf(manual.toByte(), (manual shr 8).toByte())
            }
            coEvery { usb.getDevicePropValue(0xd0b5) } returns byteArrayOf(0x80.toByte(), 12, 0, 0)
            coEvery { usb.sendCommandWithData(PtpConstants.OP_GET_DEVICE_PROP_DESC, listOf(0xd0b5),
                any(), any(), any(), any()) } returns byteArrayOf(0xb5.toByte(), 0xd0.toByte(), 6, 0, 0) + ByteArray(9)
            val manager = CameraParameterManager(context, ptp, usb, mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), AppSettings(context))
            manager.start(backgroundScope)
            manager.start(backgroundScope)
            manager.startModeWatch()
            runCurrent()
            events.emit(UsbPtpEvent(0x4006, 0, listOf(0xd054)))
            advanceTimeBy(120)
            coVerify(exactly = 0) { usb.getDevicePropValue(0xd054) }
            warm = false
            advanceTimeBy(400)
            assertEquals("AUTO｜实值不可读", manager.iso.value.currentValue)
            coVerify(exactly = 1) { usb.getDevicePropValue(0xd054) }
            verify { usb.isoSample(0xd054, 1, 400, 3200) }
            auto = 0
            manual = 800
            events.emit(UsbPtpEvent(0x4006, 0, listOf(0xd0b4)))
            events.emit(UsbPtpEvent(0x4006, 0, listOf(0x500f)))
            advanceTimeBy(120)
            assertEquals("ISO 800", manager.iso.value.currentValue)
            auto = 1
            events.emit(UsbPtpEvent(0x4006, 0, listOf(0xd054)))
            advanceTimeBy(120)
            assertEquals(IsoCatalog.AUTO_ISO_RAW, manager.iso.value.rawValue)
            manual = 0
            auto = 0
            events.emit(UsbPtpEvent(0x4006, 0, listOf(0xd054)))
            advanceTimeBy(120)
            assertEquals("--", manager.iso.value.currentValue)
            manual = 1600
            advanceTimeBy(900)
            assertEquals("ISO 1600", manager.iso.value.currentValue)
            coVerify(exactly = 0) { usb.setDevicePropValue(any(), any()) }
            manager.stop()
        }

    @Test fun parkedSessionNeitherReadsNorHandshakesAgainOnQuickReturn() = runBlocking {
        val manager = LiveViewManager(mockk(relaxed = true), usb, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), AppSettings(context), context)
        val vm = LiveViewViewModel(manager)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        coEvery { usb.sendCommand(any(), any(), any()) } returns UsbPtpResponse(1, 0x2001, emptyList())
        coEvery { usb.getLiveViewImage() } coAnswers {
            reads.incrementAndGet()
            delay(10L)
            byteArrayOf(1, 2, 3)
        }
        try {
            vm.attachAsHost("test")
            assertTrue(manager.startLiveView())
            vm.keepWarmForTabSwitch()
            vm.onHostViewDestroyed()
            vm.setAppBackground(true)
            delay(250L)
            val before = reads.get()
            delay(300L)
            assertEquals(before, reads.get())
            vm.setAppBackground(false)
            vm.attachAsHost("test")
            assertTrue(manager.startLiveView())
            withTimeout(2_000L) { while (reads.get() <= before) delay(10L) }
            coVerify(exactly = 1) { usb.sendCommand(PtpConstants.OP_NIKON_START_LIVE_VIEW, any(), any()) }
            coVerify(exactly = 0) { usb.stopLiveView() }
        } finally {
            vm.detachFromHost()
            manager.awaitStop()
        }
        Unit
    }

    @Test fun doubleBackUnpinsWhileSheetTimeoutAndManualToggleResetTheWindow() {
        val back = ShootingBack(2_000L)
        assertEquals(Action.HINT, back.consume(false, true, 0))
        assertEquals(Action.SHEET, back.consume(true, true, 150))
        assertEquals(Action.HINT, back.consume(false, true, 300))
        assertEquals(Action.HINT, back.consume(false, true, 2_301))
        back.reset()
        assertEquals(Action.HINT, back.consume(false, true, 2_302))
        assertEquals(Action.PORTRAIT_UNLOCKED, back.consume(false, true, 2_800))
        assertFalse(ShootingBack.upright(-1))
        assertFalse(ShootingBack.upright(90))
        assertFalse(ShootingBack.upright(270))
        assertTrue(ShootingBack.upright(355))
        assertTrue(ShootingBack.upright(0))
        assertEquals(Action.LEAVE, back.consume(false, false, 3_300))
    }

    @Test fun magnificationAndFocusMappingAreInverse() {
        for (zoom in listOf(1f, 2f, 5f)) {
            for (p in listOf(0f, .35f, .5f, .72f, 1f)) {
                assertEquals(p, sourceToZoom(zoomToSource(p, zoom), zoom), .0001f)
            }
        }
        assertEquals(.4f, zoomToSource(0f, 5f), .0001f)
    }
}
