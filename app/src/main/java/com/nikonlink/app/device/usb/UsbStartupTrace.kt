package com.nikonlink.app.device.usb

/** App-visible enumeration, not power-on time. Never logs a USB path, serial or filenames. */
internal class UsbStartupTrace(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val emit: (String, Long, Long, Int) -> Unit,
) {
    private var origin = -1L
    private var previous = 0L
    private var attempt = 0
    private var decoded = false
    private var stable = false
    private var lastFrame = -1L
    private var consecutive = 0
    private var interval = 0L
    private var streakStart = 0L
    @Volatile private var reservedUntil = 0L
    val warming get() = clock() < reservedUntil

    @Synchronized fun reset() {
        origin = -1L
        reservedUntil = 0L
        decoded = false
        stable = false
        lastFrame = -1L
        consecutive = 0
    }

    @Synchronized fun detected(granted: Boolean, enumerationMs: Long) {
        if (origin >= 0) return
        attempt++
        origin = clock() - enumerationMs
        previous = origin
        mark(if (granted) "enum_granted" else "enum_no_grant")
    }

    @Synchronized fun mark(stage: String) {
        val now = clock()
        if (origin < 0L) return
        if (stage == "connected") reservedUntil = now + 500
        if (stage == "start_lv") {
            reservedUntil = now + 1600
            decoded = false
            stable = false
            lastFrame = -1L
            consecutive = 0
        }
        emit(stage, now - origin, now - previous, attempt)
        previous = now
    }

    /** Count actual decoded frames, excluding duplicate camera responses. */
    @Synchronized fun frame(targetMs: Long, visible: Boolean) {
        if (origin < 0 || stable) return
        val now = clock()
        if (!decoded) {
            decoded = true
            mark("first_decoded")
        }
        if (!visible || targetMs != interval || lastFrame < 0 || now - lastFrame > targetMs * 5 / 4) {
            consecutive = 0
            streakStart = now
        } else if (++consecutive == 12) {
            val expected = 12 * targetMs
            if (now - streakStart in (expected * 93 / 100)..(expected * 107 / 100)) {
                stable = true
                reservedUntil = 0L
                mark("stable_" + targetMs)
            }
            streakStart = now
            consecutive = 0
        }
        lastFrame = if (visible) now else -1L
        interval = targetMs
    }
}

/** AF is a transient USB state, not a persisted 15/30 preference. */
internal class UsbFocusClock(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }) {
    @Volatile private var until = 0L
    @Volatile private var pressed = false
    val active get() = pressed || clock() < until
    fun hold(on: Boolean) { pressed = on; if (!on) until = 0L }
    fun start() { until = clock() + 650L }
    fun feedback(drive: Int) {
        // Ignore the absent/unknown sentinel; don't infer focus from AF-S/AF-C dial mode.
        if (drive == 1) until = clock() + 180L
    }
}
