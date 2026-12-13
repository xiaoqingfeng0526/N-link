package com.nikonlink.app.camera.liveview

/** Monotonic delivered-frame metrics, including zero-frame seconds and gaps crossing windows. */
internal class UsbFrameWindow(start: Long) {
    private var since = start
    private var second = start
    private var last = start
    private var frames = 0
    private var thisSecond = 0
    private var minimum = Int.MAX_VALUE
    private var sum = 0L
    private var longest = 0L
    private var busy = 0
    private var errors = 0
    private var capture = 0
    private var blackouts = 0
    private var duplicate = 0
    private val gaps = LongArray(1024)
    private val afGaps = LongArray(1024)
    private var count = 0
    private var afCount = 0
    private var previousAf = false
    private var afFreeze = 0L
    private var afRequests = 0

    private fun p95(samples: LongArray, n: Int): Long {
        if (n == 0) return -1
        samples.sort(0, n)
        return samples[(n * 95 - 1) / 100]
    }

    fun sample(
        now: Long, delivered: Boolean, inCapture: Boolean = false, blackout: Boolean = false,
        repeated: Boolean = false, bodyBusy: Boolean = false, failure: Boolean = false, focusing: Boolean = false,
    ): Array<Pair<String, Any?>>? {
        if (now - second >= 1000) {
            minimum = if (now - second >= 2000) 0 else minOf(minimum, thisSecond)
            second += (now - second) / 1000 * 1000
            thisSecond = 0
        }
        if (inCapture) capture++
        if (blackout) blackouts++
        if (repeated) duplicate++
        if (bodyBusy) busy++
        if (failure) errors++
        val interval = now - last
        longest = maxOf(longest, interval)
        if (focusing) {
            afRequests++
            if (previousAf) {
                afFreeze = maxOf(afFreeze, interval)
                if (delivered && afCount < afGaps.size) afGaps[afCount++] = interval
            }
        } else previousAf = false
        if (delivered) {
            previousAf = focusing
            if (count < gaps.size) gaps[count++] = interval
            frames++
            thisSecond++
            sum += now - last
            last = now
        }
        val elapsed = now - since
        if (elapsed < 5000) return null
        val stats = arrayOf<Pair<String, Any?>>(
            "ms" to elapsed, "frames" to frames, "fps_x10" to frames * 10000L / elapsed,
            "min_fps" to minimum, "gap_avg_ms" to if (frames > 0) sum / frames else -1L,
            "freeze_ms" to longest, "body_busy" to busy, "tx_err" to errors,
            "capture_rounds" to capture, "blackouts" to blackouts, "duplicates" to duplicate,
            "gap_p95_ms" to p95(gaps, count), "af_requests" to afRequests,
            "af_intervals" to afCount, "af_p95_ms" to p95(afGaps, afCount),
            "af_freeze_ms" to afFreeze,
        )
        since = now; frames = 0; minimum = Int.MAX_VALUE; sum = 0; longest = 0
        busy = 0; errors = 0; capture = 0; blackouts = 0; duplicate = 0
        count = 0; afCount = 0; afFreeze = 0; afRequests = 0
        return stats
    }
}

/** Fixed phase for a 120 Hz display (six refreshes). Never catch up in a burst. */
internal class AfFramePacer {
    companion object { const val PERIOD = 50L }
    private var due = 0L

    fun delayMs(active: Boolean, start: Long, elapsed: Long): Long {
        if (!active) {
            due = 0L
            return 0L
        }
        if (due == 0L || start - due >= PERIOD / 2) due = start
        due += PERIOD
        if (start + elapsed >= due) {
            due = start + elapsed
            return 0L
        }
        return due - start - elapsed
    }
}
