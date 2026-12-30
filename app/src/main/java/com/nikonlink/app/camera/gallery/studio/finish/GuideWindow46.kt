package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import java.util.concurrent.CancellationException

/**
 * One temporary, upright, *raw* JPEG decoder window. The ordinary strip and
 * chroma context are unchanged. Only scratch not yet used by spatial rendering
 * can be borrowed. Never publish or pass this owner to the next stage.
 */
internal class GuideWindow46(
    private val plan: Plan,
    private val trace: ExportPerf.Trace,
    private val checkpoint: () -> Unit,
    private val permit: (Long) -> Boolean,
    private val decode: (Int, Int) -> Bitmap?
) : AutoCloseable {
    internal data class Plan(
        val width: Int, val height: Int, val rows: Int, val context: Int,
        val blockRows: Int, val reserve: Long
    )
    internal companion object {
        private const val LIMIT = 48L shl 20
        private const val ALIGN = 256L shl 10
        private const val FLOOR = 24L shl 20

        /** This limit EXCLUDES the ordinary decoder, Guide/LUT and spool reservations.
         * Only use the component of Budget.peakBytes that is free during prepare().
         * Keep its 24 MiB floor and at least 32 B per active row pixel for transforms.
         */
        fun plan(w: Int, h: Int, rows: Int, context: Int, working: Long): Plan? {
            if (w !in 1..65500 || h !in 1..65500 || rows !in 8..128 || context !in 0..64) return null
            val band = w.toLong() * rows
            val keep = FLOOR + 32L * band
            if (working <= keep + ALIGN) return null
            val room = minOf(LIMIT, working - keep)
            val availableRows = ((room - ALIGN) / (4L * w)).toInt() - 2 * context
            // Whole bands, bounded decode latency, and never a full-resolution bitmap.
            val n = minOf(availableRows / rows, 3072 / rows, (h - 1 - 2 * context) / rows)
            if (n < 2) return null
            // Balance whole strips across the minimum number of reads, so the
            // final two rows need not trigger another near-EOF entropy scan.
            val total = (h + rows - 1) / rows
            val groups = (total + n - 1) / n
            val span = ((total + groups - 1) / groups) * rows
            val bytes = (span + 2L * context) * w * 4L + ALIGN
            val ordinary = WindowPlan15.plan(w,h,rows,Long.MAX_VALUE) ?: return null
            if (span + 2 * context <= ordinary.rows || bytes > room) return null
            return Plan(w,h,rows,context,span,bytes)
        }
    }

    private var from = 0
    private var until = 0
    private var source: Bitmap? = null
    private var next = 0
    private var disabled = false

    override fun close() {
        source?.recycle()
        source = null
        disabled = true
    }

    private fun stop(reason: String): Bitmap? {
        trace.count(reason,1)
        close()
        return null
    }

    // A newly decoded strip is independent. If an optional operation fails,
    // drop this copy and re-read the same range through the original path.
    fun read(top: Int, bottom: Int): Bitmap? {
        if (disabled) return null
        checkpoint()
        if (top != next || top >= plan.height || bottom != minOf(plan.height, top + plan.rows))
            return stop("guide46Order")
        val lo = maxOf(0, top - plan.context)
        val hi = minOf(plan.height, bottom + plan.context)
        if (source == null || lo < from || hi > until) {
            source?.recycle()
            source = null
            if (!permit(plan.reserve)) return stop("guide46Pressure")
            from = lo
            until = minOf(plan.height, top + plan.blockRows + plan.context)
            val image = optional { ExportPerf.measure(trace,"decodeRegion") { decode(from, until) } }
                ?: return stop("guide46DecodeFailed")
            source = image
            if (image.width != plan.width || image.height != until - from ||
                image.config != Bitmap.Config.ARGB_8888 || image.colorSpace?.isSrgb != true ||
                image.allocationByteCount.toLong() > plan.reserve ||
                (android.os.Build.VERSION.SDK_INT >= 34 && image.hasGainmap()))
                return stop("guide46Unsupported")
            trace.maximum("guide46Peak",image.allocationByteCount.toLong())
            trace.count("decodedPixels",plan.width.toLong() * image.height)
            trace.count("guide46Windows",1)
            checkpoint()
        }
        val raw = requireNotNull(source)
        // Keep 32 real lines on BOTH sides inside the decoder window. No
        // unpadded decode occurs at a band boundary, even on a 4:2:0 source.
        val piece = optional { ExportPerf.measure(trace,"jpeg15Crop") {
            Bitmap.createBitmap(raw,0,top-from,plan.width,bottom-top)
        } } ?: return stop("guide46CropFailed")
        if (piece === raw) return stop("guide46Unsupported")
        next = bottom
        trace.count("guide46Rows",(bottom-top).toLong())
        if (next == plan.height) close()
        return piece
    }

    private inline fun optional(run: () -> Bitmap?): Bitmap? = try {
        run()
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
