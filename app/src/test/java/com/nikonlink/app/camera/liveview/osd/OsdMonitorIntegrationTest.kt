package com.nikonlink.app.camera.liveview.osd

import com.nikonlink.app.camera.liveview.LvDiagnostics
import com.nikonlink.app.device.usb.UsbCameraInfo
import com.nikonlink.app.device.usb.UsbPtpManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class OsdMonitorIntegrationTest {
    private fun camera(reply: (List<Int>) -> ByteArray?): UsbPtpManager {
        val usb = mockk<UsbPtpManager>()
        every { usb.isConnected() } returns true
        every { usb.sessionGeneration } returns 1
        every { usb.lastFrameFailure } returns UsbPtpManager.LvFrameFailure.NONE
        every { usb.lastFrameLatencyMs } returns 20L
        every { usb.deviceInfo } returns MutableStateFlow(UsbCameraInfo("", 1200, 0, "NIKON Z 6_2", ""))
        coEvery { usb.sendCommandWithData(any(), any(), any(), any(), any(), any()) } answers {
            assertEquals(0x94ff, firstArg<Int>())
            val params = secondArg<List<Int>>()
            assertEquals(0xf032, params.first())
            assertTrue(params[2] in 1..65536)
            reply(params)
        }
        return usb
    }

    private fun header(sequence: Int) = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(OsdRleDecoder.MAGIC)
        putInt(3)
        putInt(sequence)
        putInt(0)
        putInt(512)
        putInt(341)
        putInt(0xc4100000.toInt())
        putInt(12)
        putInt(44, 2)
        putInt(60, OsdRleDecoder.MAGIC.inv())
    }.array()

    @Test fun noModuleStopsProbing() {
        var calls = 0
        val usb = camera { calls++; null }
        val states = runBlocking { withTimeout(6000L) { CameraOsd(usb).layers().toList() } }
        assertEquals(1, calls)
        assertEquals("不可用", states.last().status)
        assertTrue(states.all { it.image == null })
    }

    @Test fun downloadSkipsEvenTheHeader() {
        var calls = 0
        val usb = camera { calls++; null }
        runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(2200L) {
                CameraOsd(usb) { true }.layers().toList()
            }
        }
        assertEquals(0, calls)
    }

    @Test fun tornBankRetriesThenPublishesAndWritesScreenshot() {
        var headers = 0
        var payloads = 0
        val usb = camera { params ->
            if (params[1] == Z6RamMap.TELEM_HEADER.toInt()) {
                header(if (++headers == 1) 1 else 2)
            } else {
                payloads++
                ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(1 shl 20)
                    .put(byteArrayOf(120, 40, -120, -1)).putInt(0).array()
            }
        }
        val states = runBlocking { withTimeout(6000L) { CameraOsd(usb).layers().take(2).toList() } }
        assertEquals(2, payloads)
        val layer = requireNotNull(states.last().image)
        assertEquals(512, layer.width)
        assertEquals(341, layer.height)
        val frame = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
        val report = LvDiagnostics().snapshot("test", states.last().status, "OK")
            .write(RuntimeEnvironment.getApplication().cacheDir, frame, layer)
        val jpeg = Base64.getDecoder().decode(report.readText().substringAfter("base64,").trim())
        assertTrue(jpeg.size > 4)
        assertFalse(frame.isRecycled)
        assertFalse(layer.isRecycled)
    }
}
