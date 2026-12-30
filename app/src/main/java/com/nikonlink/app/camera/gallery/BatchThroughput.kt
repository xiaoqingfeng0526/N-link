package com.nikonlink.app.camera.gallery

import java.util.ArrayDeque

/** All inputs are deltas of newly received bytes; adopting an existing prefix adds zero. */
internal class BatchThroughput(private val windowMs: Long = 2_000) {
    data class Rates(val current: Long = 0, val average: Long = 0)
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var start = -1L
    private var bytes = 0L

    @Synchronized fun reset() {
        start = -1L
        bytes = 0L
        samples.clear()
    }

    @Synchronized fun totals(now: Long): Pair<Long, Long> =
        bytes to if (start >= 0) (now - start).coerceAtLeast(0L) else 0L

    @Synchronized fun add(now: Long, delta: Long): Rates {
        require(delta >= 0)
        if (start < 0L) {
            start = now
            samples.addLast(now to 0L)
        }
        bytes += delta
        // Bucket adjacent callbacks (some transports report progress per USB packet).
        if (now - samples.last.first >= 50L) samples.addLast(now to bytes)
        while (samples.size > 1 && samples.first.first < now - windowMs) samples.removeFirst()
        val elapsed = now - samples.first.first
        val average = if (now > start) bytes * 1000 / (now - start) else 0
        val current = if (elapsed > 0) (bytes - samples.first.second) * 1000 / elapsed else average
        return Rates(current, average)
    }
}
