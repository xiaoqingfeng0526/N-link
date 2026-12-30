package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.PhotoOrientation
import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.CancellationException

/** The window stores raw source pixels. Only the requested independent crop is
 * handed to the existing orientation, portrait, colour and encoder pipeline. */
internal class JpegWindow15(
    private val decoder: BitmapRegionDecoder,
    private val opts: BitmapFactory.Options,
    private val orientation: Int,
    private val plan: WindowPlan15,
    private val checkpoint: () -> Unit,
    private val trace: ExportPerf.Trace?
) : Closeable {
    private val rawW = decoder.width
    private val rawH = decoder.height
    private val rotated = orientation in 5..8
    private val height = if (rotated) rawW else rawH
    private val width = if (rotated) rawH else rawW
    private var start = -1
    private var end = -1
    private var source: Bitmap? = null
    private var disabled = false

    private fun release() {
        source?.recycle()
        source = null
        start = -1
        end = -1
    }

    @Synchronized override fun close() {
        release()
        disabled = true
    }

    // Decode lookahead can move ownership onto its worker. Never allow two
    // readers to own the same window, and never hand the window itself out.
    @Synchronized fun read(top: Int, bottom: Int): Bitmap? {
        if (disabled) return null
        require(top in 0 until height && bottom in top + 1..height)
        checkpoint()
        if (top < start || bottom > end) {
            release()
            val last = plan.end(top, bottom, height)
            if (last <= bottom) return null
            if (RenderMemory.remainingHeap() < plan.reserve || !ExportPressure.residentAllowed()) {
                trace?.count("jpeg15PressureSkip", 1)
                return null
            }
            val r = JpegStreaming.sourceRows(rawW, rawH, top, last, orientation)
            val raw = attempt {
                ExportPerf.measure(trace, "decodeRegion") {
                    decoder.decodeRegion(Rect(r[0], r[1], r[2], r[3]), opts)
                }
            }
            if (raw == null) return disable()
            source = raw
            if (raw.width != r[2] - r[0] || raw.height != r[3] - r[1] ||
                raw.config != Bitmap.Config.ARGB_8888 || raw.allocationByteCount.toLong() > plan.reserve)
                return disable()
            start = top
            end = last
            trace?.count("decodedPixels", width.toLong() * (last - top))
            trace?.count("jpeg15Windows", 1)
            trace?.maximum("jpeg15PeakBitmapBytes", raw.allocationByteCount.toLong())
            checkpoint()
        } else trace?.count("jpeg15Reuse", 1)
        val raw = checkNotNull(source)
        val rect = JpegStreaming.sourceRows(raw.width, raw.height, top - start, bottom - start, orientation)
        val piece = attempt {
            ExportPerf.measure(trace, "jpeg15Crop") {
                Bitmap.createBitmap(raw, rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1])
            }
        } ?: return disable()
        if (piece === raw) return disable()
        var result: Bitmap? = null
        try {
            result = attempt {
                ExportPerf.measure(trace, "orientation") { PhotoOrientation.apply(piece, orientation) }
            }
            val out = result ?: return disable()
            if (out.width != width || out.height != bottom - top) {
                if (out !== piece) out.recycle()
                result = null
                return disable()
            }
            trace?.count("jpeg15ServedPixels", width.toLong() * (bottom - top))
            if (bottom == end) release()
            return out
        } finally {
            if (result !== piece) piece.recycle()
        }
    }

    private fun disable(): Bitmap? {
        close()
        trace?.count("jpeg15Fallback", 1)
        return null
    }
    // Only optional bitmap operations are retried. Never consume a cancellation
    // from the owner or turn an original decoder error into a successful export.
    private inline fun attempt(run: () -> Bitmap?): Bitmap? = try {
        run()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

internal class WindowPlan15 private constructor(val rows: Int, val reserve: Long) {
    fun end(top: Int, bottom: Int, height: Int): Int {
        val count = bottom - top
        val bands = minOf(rows / count, 12)
        return if (bands < 2) bottom else minOf(height, top + bands * count)
    }

    companion object {
        private const val HEADROOM = 12L shl 20
        private const val LIMIT = 16L shl 20
        private const val ALIGN = 256L shl 10
        const val HEADER_LIMIT = 192 * 1024

        fun plan(width: Int, height: Int, minRows: Int, spare: Long): WindowPlan15? {
            if (width !in 1..65500 || height !in 1..65500 || minRows !in 8..128 ||
                height <= minRows || spare <= HEADROOM + ALIGN) return null
            // At most 16 MiB for one raw window. The caller's ordinary budget
            // already covers the cropped band and its upright copy.
            val room = minOf(LIMIT, spare - HEADROOM - ALIGN)
            val rows = minOf(height, (room / (4L * width)).toInt(), minRows * 12)
            if (rows < 2 * minRows) return null
            return WindowPlan15(rows, rows.toLong() * width * 4 + ALIGN)
        }

        /** Matching chroma resolution along the cut axis is necessary for
         * unpadded region decodes. For example 4:2:2 can share horizontal
         * strips in EXIF 1 but not vertical strips in EXIF 6. Fail closed on
         * unknown layouts. No model, device, filename or photo hash filter. */
        fun safeAxis(input: InputStream, orientation: Int): Boolean {
            var left = HEADER_LIMIT
            fun byte(): Int = if (left-- > 0) input.read() else -1
            if (byte() != 255 || byte() != 216) return false
            while (left > 9) {
                if (byte() != 255) return false
                var tag = byte()
                while (tag == 255) tag = byte()
                if (tag <= 0 || tag == 0xd9 || tag == 0xda) return false
                if (tag == 1 || tag in 0xd0..0xd8) continue
                val hi = byte()
                val lo = byte()
                val len = hi * 256 + lo - 2
                if (minOf(hi, lo) < 0 || len !in 0..left) return false
                if (tag in 0xc0..0xc2) {
                    if (len < 9 || byte() != 8) return false
                    repeat(4) { if (byte() < 0) return false }
                    val components = byte()
                    if (components !in listOf(1, 3) || len != 6 + components * 3) return false
                    var step = 0
                    repeat(components) {
                        if (byte() < 0) return false
                        val sampling = byte()
                        if (sampling shr 4 !in 1..4 || sampling and 15 !in 1..4 || byte() < 0) return false
                        val axis = if (orientation in 5..8) sampling shr 4 else sampling and 15
                        if (step != 0 && axis != step) return false
                        step = axis
                    }
                    return true
                }
                var n = len
                while (n > 0) {
                    val skip = input.skip(n.toLong()).toInt()
                    if (skip <= 0) { if (byte() < 0) return false; n-- }
                    else { n -= skip; left -= skip }
                }
            }
            return false
        }
    }
}
