package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.*

/**
 * Ordered FP64 equivalent of jpegGuide27. One writer owns this object.
 * Only a copy of mature coefficients can be handed off early. The complete
 * Guide is borrowed by the final renderer after all source rows are sealed.
 */
internal class JpegGuideRows44 private constructor(
    private val width: Int, private val height: Int,
    wb: BasicTone.Rgb, linear: DoubleArray
) {
    private val scale = min(1.0, 512.0 / max(width, height))
    val gw = max(1, (width * scale).roundToInt())
    val gh = max(1, (height * scale).roundToInt())
    private val sx = width.toDouble() / gw
    private val sy = height.toDouble() / gh
    private val area = 1 / (sx * sy)
    private val radius = max(2, (min(gw, gh) / 20.0).roundToInt())
    private val red = DoubleArray(256) { linear[it] * wb.r * .2126 }
    private val green = DoubleArray(256) { linear[it] * wb.g * .7152 }
    private val blue = DoubleArray(256) { linear[it] * wb.b * .0722 }
    private val col = IntArray(width) { min((it / sx).toInt(), gw - 1) }
    private val weight = DoubleArray(width) { min(1.0, (col[it]+1)*sx - it).coerceIn(0.0,1.0) }
    private val end = IntArray(gw).also { e ->
        for (x in 0 until width) if (weight[x] == 1.0) e[col[x]] = x+1
    }
    private val cells = DoubleArray(2 * gw)
    private val a = DoubleArray(gw * gh)
    private val b = DoubleArray(gw * gh)
    private val log = DoubleArray(gw)
    private val moment = DoubleArray(gw)
    private val mean = RollingBlur()
    private val mean2 = RollingBlur()
    private val smoothA = RollingBlur()
    private val smoothB = RollingBlur()
    private var fed = 0
    private var sealed = false
    var rowsRead = 0
        private set
    var ready = 0
        private set
    var firstReadyAfter = 0
        private set

    /** Reflection uses the edges of the full image, never the current prefix. */
    private inner class RollingBlur {
        private val span = min(gh, 2 * radius + 2) // includes the outgoing row of the next sliding sum
        private val buffer = DoubleArray(gw * span)
        private val sum = DoubleArray(gw)
        private val divisor = 2.0 * radius + 1
        private var count = 0
        private var emitted = 0
        private fun reflect(i: Int, n: Int): Int {
            val z = Math.floorMod(i, n * 2)
            return if (z < n) z else 2 * n - 1 - z
        }
        fun push(values: DoubleArray) {
            check(!canPop() && count < gh)
            val off = count % span * gw
            var s = 0.0
            for (j in -radius..radius) s += values[reflect(j, gw)]
            for (x in 0 until gw) {
                buffer[off + x] = s / divisor
                s += values[reflect(x + radius + 1, gw)] - values[reflect(x - radius, gw)]
            }
            count++
        }
        fun canPop() = emitted < gh && (count == gh || emitted + radius < count)
        private fun offset(row: Int): Int {
            val index = reflect(row, gh)
            check(index < count && index >= count - span)
            return (index % span) * gw
        }
        fun pop(out: DoubleArray, start: Int = 0) {
            check(canPop())
            if (emitted == 0) {
                for (j in -radius..radius) {
                    val off = offset(j)
                    for (x in 0 until gw) sum[x] += buffer[off + x]
                }
            } else {
                val incoming = offset(emitted + radius)
                val outgoing = offset(emitted - radius - 1)
                for (x in 0 until gw) sum[x] += buffer[incoming+x] - buffer[outgoing+x]
            }
            for (x in 0 until gw) out[start+x] = sum[x] / divisor
            emitted++
        }
    }

    private fun completeGridRow() {
        val start = (fed % 2) * gw
        for (i in 0 until gw) {
            val v = log2(max(1.0 / 65536, cells[start + i]))
            cells[start + i] = 0.0
            log[i] = v
            moment[i] = v * v
        }
        fed++
        mean.push(log)
        mean2.push(moment)
        while (mean.canPop()) {
            mean.pop(log)
            mean2.pop(moment)
            for (i in 0 until gw) {
                val l = log[i]
                val v = max(0.0, moment[i] - l*l)
                log[i] = v / (v + .05)
                moment[i] = l * (1 - log[i])
            }
            smoothA.push(log)
            smoothB.push(moment)
            while (smoothA.canPop()) {
                if (ready == 0) firstReadyAfter = rowsRead
                smoothA.pop(a, ready * gw)
                smoothB.pop(b, ready * gw)
                ready++
            }
        }
    }

    fun append(y: Int, row: IntArray) = appendAt(y,row,0)

    // Borrow the post-LUT ARGB strip only for this call. No row copy or retained reference.
    fun appendPacked76(top: Int, count: Int, pixels: IntArray, checkpoint: () -> Unit) {
        check(!sealed && top == rowsRead)
        require(count > 0 && count <= height-top && count.toLong()*width == pixels.size.toLong())
        for (local in 0 until count) {
            if (local % 16 == 0) checkpoint()
            appendAt(top+local,pixels,local*width)
        }
    }

    private fun appendAt(y: Int, row: IntArray, offset: Int) {
        check(!sealed && y == rowsRead && y < height)
        require(offset >= 0 && offset <= row.size-width)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val line = min((y / sy).toInt(), gh-1)
        check(line == fed)
        val top = (line % 2) * gw
        val bottom = (min(line+1,gh-1) % 2) * gw
        val wa = min(1.0, (line+1)*sy - y).coerceIn(0.0,1.0)
        var x = 0
        while (x < width) {
            val i = col[x]
            val stop = end[i]
            if (wa == 1.0 && x < stop) {
                var sum = cells[top+i]
                do {
                    val p = row[offset+x++]
                    sum += (red[p ushr 16 and 255]+green[p ushr 8 and 255]+blue[p and 255])*area
                } while (x < stop)
                cells[top+i] = sum
            } else {
                val p = row[offset+x]
                val t = weight[x++]
                val j = min(i+1,gw-1)
                val v = (red[p ushr 16 and 255]+green[p ushr 8 and 255]+blue[p and 255])*area
                cells[top+i] += v*wa*t
                cells[top+j] += v*wa*(1-t)
                cells[bottom+i] += v*(1-wa)*t
                cells[bottom+j] += v*(1-wa)*(1-t)
            }
        }
        rowsRead++
        val target = if (rowsRead == height) gh else min((rowsRead / sy).toInt(), gh-1)
        while (fed < target) completeGridRow()
    }

    /** If a spool write failed before the end of a band, read precisely the unseen suffix. */
    fun completeBand(top: Int, bottom: Int, scratch: IntArray, read: (Int, IntArray) -> Unit) {
        check(!sealed && top >= 0 && rowsRead in top..bottom && bottom <= height)
        while (rowsRead < bottom) {
            val y = rowsRead
            read(y - top, scratch)
            append(y, scratch)
        }
    }

    fun copyReady(first: Int, lastExclusive: Int): Pair<DoubleArray,DoubleArray> {
        require(first in 0..lastExclusive && lastExclusive <= ready)
        return a.copyOfRange(first*gw,lastExclusive*gw) to b.copyOfRange(first*gw,lastExclusive*gw)
    }

    fun finish(): BasicTone.Guide {
        check(!sealed && rowsRead == height && ready == gh && fed == gh)
        sealed = true
        return BasicTone.Guide(width,height,gw,gh,a,b)
    }

    companion object {
        fun create(w:Int,h:Int,wb:BasicTone.Rgb,linear:DoubleArray): JpegGuideRows44? {
            require(w>0 && h>0 && linear.size==256)
            if (!wb.r.isFinite() || !wb.g.isFinite() || !wb.b.isFinite() ||
                wb.r<=0 || wb.g<=0 || wb.b<=0) return null
            return JpegGuideRows44(w,h,wb,linear)
        }
    }
}
