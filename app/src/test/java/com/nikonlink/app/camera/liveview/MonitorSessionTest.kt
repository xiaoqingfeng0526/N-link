package com.nikonlink.app.camera.liveview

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
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), context)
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

    @Test fun tabReturnReusesSessionAndBusyFocusRetriesUntilTheCameraAnswers() = runBlocking {
        val manager = LiveViewManager(mockk(relaxed = true), usb, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), context)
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
            assertTrue(manager.touchFocus(.25f, .65f))
            assertFalse(manager.touchFocus(.7f, .4f))
            coVerify(exactly = 3) { usb.sendCommand(PtpConstants.OP_NIKON_AF_DRIVE, any(), any()) }
            vm.keepWarmForTabSwitch()
            vm.endTabGracePeriod()
            assertTrue(manager.activeHosts().isEmpty())
        } finally {
            vm.detachFromHost()
            manager.stopLiveView()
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
        assertTrue(manager.setIso(800))
        assertEquals(0, auto)
        assertEquals(800, manager.iso.value.rawValue)
        coEvery { usb.setDevicePropValue(0x500f, any()) } returns true
        assertFalse(manager.setIso(1600))
        assertEquals(800, manager.iso.value.rawValue)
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
