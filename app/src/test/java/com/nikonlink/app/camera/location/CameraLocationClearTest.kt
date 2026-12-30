package com.nikonlink.app.camera.location

import android.os.Looper
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.common.UsbDiagnostics.Source
import io.mockk.*
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CameraLocationClearTest {
    private val app = RuntimeEnvironment.getApplication()
    private val settings = mockk<AppSettings>()
    private val channel = mockk<CameraLocationChannel>(relaxed = true)
    private val manager = CameraLocationSyncManager(app, settings, channel, mockk(relaxed = true))
    private val target = CameraLocationChannel.Target.Usb(10)

    init {
        every { settings.cameraLocationEnabled } returns false
        every { settings.usbIntakeOnly } returns false
        every { channel.target() } returns target
        every { channel.busy(target) } returns true
        foreground(true)
    }

    private fun foreground(value: Boolean) {
        CameraLocationSyncManager::class.java.getDeclaredField("foreground").apply {
            isAccessible = true
            set(manager, value)
        }
    }

    private fun tick() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1200))

    @Test fun clearWaitsForOriginalSessionAndSendsOnlyOneZeroPacket() {
        val payload = slot<ByteArray>()
        coEvery { channel.send(capture(payload), target, Source.CLEAR_LOCATION, any()) } returns
            CameraLocationChannel.SendResult(true, PtpConstants.RESPONSE_OK, "usb")
        manager.onSettingChanged()
        tick()
        assertEquals(CameraLocationStatus.ClearPending, manager.status.value)
        foreground(false)
        every { channel.busy(target) } returns false
        tick()
        coVerify(exactly = 0) { channel.send(any(), any(), any(), any()) }
        foreground(true)
        tick()
        tick()
        assertTrue(payload.captured.size == 41 && payload.captured.all { it == 0.toByte() })
        coVerify(exactly = 1) { channel.send(any(), target, Source.CLEAR_LOCATION, any()) }
        assertEquals(CameraLocationStatus.Off, manager.status.value)
    }

    @Test fun intakeDefersSameSessionClearEvenWhenIdle() {
        every { settings.usbIntakeOnly } returns true
        every { channel.busy(target) } returns false
        coEvery { channel.send(any(), target, Source.CLEAR_LOCATION, any()) } returns
            CameraLocationChannel.SendResult(true, PtpConstants.RESPONSE_OK, "usb")
        manager.onSettingChanged()
        tick()
        assertEquals(CameraLocationStatus.ClearPending, manager.status.value)
        coVerify(exactly = 0) { channel.send(any(), any(), any(), any()) }
        every { settings.usbIntakeOnly } returns false
        tick()
        tick()
        coVerify(exactly = 1) { channel.send(any(), target, Source.CLEAR_LOCATION, any()) }
        assertEquals(CameraLocationStatus.Off, manager.status.value)
    }

    @Test fun sessionChangeWhileWaitingIsNotReportedAsSuccess() {
        manager.onSettingChanged()
        tick()
        every { channel.target() } returns CameraLocationChannel.Target.Usb(11)
        tick()
        assertEquals(CameraLocationStatus.ClearUnconfirmed, manager.status.value)
        coVerify(exactly = 0) { channel.send(any(), any(), any(), any()) }
    }

    @Test fun aClearWithoutResponseMustNotBeReplayed() {
        every { channel.busy(target) } returns false
        coEvery { channel.send(any(), any(), any(), any()) } returns
            CameraLocationChannel.SendResult(false, -1, "usb")
        manager.onSettingChanged()
        tick()
        tick()
        assertEquals(CameraLocationStatus.ClearUnconfirmed, manager.status.value)
        coVerify(exactly = 1) { channel.send(any(), target, Source.CLEAR_LOCATION, any()) }
    }
}
