package com.nikonlink.app.camera.liveview.osd

import android.graphics.Bitmap
import com.nikonlink.app.device.usb.UsbPtpManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Read-only Argus display layer, independent of the live JPEG loop and controls. */
internal class CameraOsd(private val usb: UsbPtpManager) {
    data class Layer(val image: Bitmap? = null, val status: String = "检测中")

    companion object {
        private const val POLL_MS = 270L
        private const val MAX_MISSES = 4
        private const val CHUNK = 65536
        private const val DISPLAY_CONTAINER = 0x94ff
        private const val DISPLAY_READ = 0xf032

        fun supportedModel(name: String) =
            name.uppercase().replace("Ⅱ", "II").filter(Char::isLetterOrDigit)
                .removePrefix("NIKON") in setOf("Z6II", "Z62")

        fun valid(header: OsdRleDecoder.Header) =
            header.seq >= 0 && header.status in listOf(0, 2) &&
                header.nonzeroPx in 0..header.width * header.height &&
                header.rleBytes in 4..OsdRleDecoder.MAX_RLE_BYTES &&
                Z6RamMap.isReadableRange(header.bufAddr, header.rleBytes)
    }

    private suspend fun read(address: Long, size: Int): ByteArray? {
        if (!usb.isConnected() || size !in 1..CHUNK || !Z6RamMap.isReadableRange(address, size)) return null
        return usb.sendCommandWithData(DISPLAY_CONTAINER, listOf(DISPLAY_READ, address.toInt(), size, 0, 0),
            timeoutMs = 800, allowRetry = false)?.takeIf { it.size >= size }
    }

    private suspend fun header() = read(OsdRleDecoder.TELEM_ADDR, OsdRleDecoder.TELEM_BYTES)
        ?.let(OsdRleDecoder::parseHeader)

    private var last: OsdRleDecoder.Header? = null
    private var pixels = IntArray(0)
    private var buffer = ByteArray(0)
    private var previous = Layer()

    private suspend fun sample(): Layer? {
        val h = header() ?: return null
        if (!valid(h)) return null
        if (h.seq == last?.seq && h.bufAddr == last?.bufAddr && h.hash == last?.hash) return previous
        if (buffer.size < h.rleBytes) buffer = ByteArray(h.rleBytes)
        var offset = 0
        while (offset < h.rleBytes) {
            currentCoroutineContext().ensureActive()
            val count = minOf(CHUNK, h.rleBytes - offset)
            val chunk = read(h.bufAddr + offset, count) ?: return null
            chunk.copyInto(buffer, offset, 0, count)
            offset += count
        }
        // The camera may switch banks during a multi-part transfer. Never display a torn layer.
        val after = header() ?: return null
        if (after.seq != h.seq || after.bufAddr != h.bufAddr || after.hash != h.hash ||
            after.rleBytes != h.rleBytes || !valid(after)) return null
        if (!OsdRleDecoder.isPayloadIntact(buffer, h.rleBytes, h.version, h.width, h.height)) return null
        if (pixels.size < h.width * h.height) pixels = IntArray(h.width * h.height)
        if (!OsdRleDecoder.decodeIntoArgb(buffer, h.rleBytes, pixels, h.version, h.width, h.height)) return null
        val bitmap = if (h.nonzeroPx == 0) null
            else Bitmap.createBitmap(pixels, h.width, h.height, Bitmap.Config.ARGB_8888)
        last = h
        previous = Layer(bitmap, "已连接")
        return previous
    }

    fun layers(): Flow<Layer> = flow {
        val device = usb.deviceInfo.value
        if (device == null || !supportedModel(device.cameraModel)) {
            emit(Layer(status = "机型不支持"))
            return@flow
        }
        emit(Layer())
        var misses = 0
        var shown: Layer? = null
        while (usb.isConnected() && usb.deviceInfo.value == device) {
            delay(POLL_MS)
            val next = try {
                sample()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { null }
            if (next == null) {
                if (++misses >= MAX_MISSES) {
                    emit(Layer(status = "不可用"))
                    return@flow
                }
            } else {
                misses = 0
                if (next !== shown) emit(next)
                shown = next
            }
        }
    }
}
