package com.nikonlink.app.device.usb

/**
 * A single PTP endpoint cannot preempt a transaction. Hold background readers
 * outside the mutex while a frame is queued, or its deadline is within one
 * measured chunk. The reservation expires even if the frame producer stops.
 */
internal class UsbFrameBudget {
    @Volatile private var deadline = 0L
    @Volatile private var cost = 6L
    @Volatile var interval = 33L
    @Volatile private var occupied = 0L
    private val requests = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var pressureFrames = 0
    val congested get() = pressureFrames > 0
    private var decoded = 0
    private var drawn = 0
    private var drawPending = false
    private var lastDraw = -1L
    private var drawFreeze = 0L
    private val drawGaps = Tail()
    private val frameWaits = Tail()
    private val frameHolds = Tail()
    private val chunkWaits = Tail()
    private val chunkHolds = Tail()
    private val frameFirst = Tail()
    private val chunkFirst = Tail()
    private var frameBytes = 0L
    private var chunkBytes = 0L
    private var frameHold = 0L
    private var readCalls = 0
    private var sinkUs = 0L

    // Nearest rank on a bounded ring. Keep maximums separately even beyond ring capacity.
    private class Tail {
        private val times = LongArray(1024)
        private var count = 0
        fun add(value: Long) { times[count++ % times.size] = value }
        fun drain(): Long {
            if (count == 0) return -1L
            val size = minOf(count, times.size)
            times.sort(0, size)
            count = 0
            return times[(size * 95 - 1) / 100]
        }
    }

    @Synchronized fun decoded(visible: Boolean) {
        if (visible) decoded++ else lastDraw = -1L
        drawPending = visible
    }

    @Synchronized fun drawn(now: Long) {
        if (!drawPending) return // overlay animation, not a new image
        drawPending = false
        if (lastDraw >= 0) {
            val gap = now - lastDraw
            drawGaps.add(gap)
            drawFreeze = maxOf(drawFreeze, gap)
        }
        lastDraw = now
        drawn++
    }

    fun queued() { requests.incrementAndGet() }
    fun acquired(now: Long) { deadline = now + interval; occupied = 0L }
    fun done() { requests.decrementAndGet() }
    @Synchronized fun reset() {
        deadline = 0L; cost = 6L; interval = 33L; occupied = 0L
        pressureFrames = 0; lastDraw = -1L; drawPending = false
    }

    fun shouldYield(now: Long, bulk: Boolean = false): Boolean {
        if (requests.get() > 0) return true
        val remaining = deadline - now
        if (deadline <= 0 || remaining < -2) return false
        // Even individually quick chunks can consume a full frame interval in succession.
        val maxBulk = if (congested) 6L else 12L
        return remaining <= cost + 2 || (bulk && interval <= 66 && occupied >= maxBulk)
    }

    private var frameCount = 0
    private var frameWait = 0L
    private var frameMax = 0L
    private var chunkCount = 0
    private var chunkWait = 0L
    private var chunkMax = 0L
    private var chunkHold = 0L
    private var otherMax = 0L
    private var catalogCount = 0
    private var catalogMs = 0L
    private var backgroundYield = 0L

    @Synchronized fun record(frame: Boolean, chunk: Boolean, wait: Long, held: Long,
                             catalog: Boolean = false, yielded: Long = 0L,
                             bytes: Long = 0, firstMs: Long = -1, reads: Int = 0, writeUs: Long = 0) {
        readCalls += reads
        sinkUs += writeUs
        backgroundYield += yielded
        if (catalog) {
            catalogCount++
            catalogMs += held
        }
        when {
            frame -> {
                frameCount++
                frameBytes += bytes
                frameHold += held
                frameWaits.add(wait)
                frameHolds.add(held)
                if (firstMs >= 0) frameFirst.add(firstMs)
                pressureFrames = if (interval <= 66 && wait >= 5) 6 else (pressureFrames - 1).coerceAtLeast(0)
                frameWait += wait
                frameMax = maxOf(frameMax, wait)
            }
            chunk -> {
                cost = maxOf(held, (cost * 3 + held) / 4).coerceIn(2L, 14L)
                if (held >= 12 && interval <= 66) pressureFrames = 6
                chunkWaits.add(wait)
                chunkHolds.add(held)
                if (firstMs >= 0) chunkFirst.add(firstMs)
                chunkBytes += bytes
                occupied += held.coerceAtLeast(1L)
                chunkCount++
                chunkWait += wait
                chunkMax = maxOf(chunkMax, held)
                chunkHold += held
            }
            else -> otherMax = maxOf(otherMax, held)
        }
    }

    @Synchronized fun drain(): Array<Pair<String, Any?>> {
        val stats = arrayOf<Pair<String, Any?>>(
            "requests" to frameCount, "wait_ms" to frameWait, "wait_max_ms" to frameMax,
            "chunks" to chunkCount, "chunk_wait_ms" to chunkWait,
            "chunk_hold_ms" to chunkHold, "chunk_max_ms" to chunkMax, "other_max_ms" to otherMax,
            "catalog_requests" to catalogCount, "catalog_ms" to catalogMs, "yield_ms" to backgroundYield,
            "wait_p95_ms" to frameWaits.drain(), "frame_hold_p95_ms" to frameHolds.drain(),
            "chunk_wait_p95_ms" to chunkWaits.drain(), "chunk_hold_p95_ms" to chunkHolds.drain(),
            "frame_first_p95_ms" to frameFirst.drain(), "chunk_first_p95_ms" to chunkFirst.drain(),
            "frame_hold_ms" to frameHold, "frame_bytes" to frameBytes, "chunk_bytes" to chunkBytes,
            "bulk_reads" to readCalls, "sink_us" to sinkUs,
            "decoded" to decoded, "drawn" to drawn, "draw_p95_ms" to drawGaps.drain(),
            "draw_freeze_ms" to drawFreeze,
        )
        frameCount = 0; frameWait = 0; frameMax = 0
        chunkCount = 0; chunkWait = 0; chunkMax = 0; chunkHold = 0; otherMax = 0
        catalogCount = 0; catalogMs = 0; backgroundYield = 0
        frameBytes = 0; chunkBytes = 0; frameHold = 0; readCalls = 0; sinkUs = 0
        decoded = 0; drawn = 0; drawFreeze = 0
        return stats
    }
}
