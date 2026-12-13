package com.nikonlink.app.shared.common

import android.os.SystemClock
import com.nikonlink.app.device.usb.UsbConnectionState
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No images, addresses, filenames, arguments, serials, stack traces or raw log lines.
 * Only monotonic timestamps are compared. Wall time labels the user's click, never a duration.
 * Separate caps keep a burst of reads from evicting the USB lifecycle history.
 */
internal class UsbDiagnostics(
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val wall: () -> Long = { System.currentTimeMillis() },
) {
    enum class Source {
        STARTUP, DISCOVERY, ACTIVITY_CREATE, ACTIVITY_INTENT, ACTIVITY, BROADCAST, GRACE,
        GRANT_PROBE, CALLBACK, RETRY, SHOOTING_BUTTON, DEVICE_BUTTON, STANDBY, MONITOR, PTP,
        AUTO_LOCATION, MANUAL_LOCATION, CLEAR_LOCATION, LINK_PROBE, ACTIVITY_RESUME,
    }
    enum class Stage { BEGIN, COMMAND_OUT, DATA_OUT, RESPONSE }
    enum class Action {
        ATTACH, DETACH, CHECK, REQUEST, PERMISSION_RESULT, NO_DEVICE, ENUMERATED,
        CREATED, NEW_INTENT, RESUME, PAUSE, STOP, DESTROY, OPENING, OPEN, CLOSE, LOST,
        DEFERRED, SUBMITTED, OBJECT_ADDED, CAPTURE_COMPLETE, CHECK_FAILED,
        ATTACH_TARGET, OPEN_CHECK, DRAINED, SAME_DEVICE_RECOVERY,
    }
    companion object {
        const val WINDOW = 30_000L
        const val DETAIL_LIMIT = 180_000L
        private val nextId = AtomicInteger(Random.nextInt(10_000))
    }

    internal data class Row(val t: Long, val text: String)
    internal data class Frame(val t: Long, val session: Int, val enumId: Int)

    private class Ring<T>(private val capacity: Int, private val time: (T) -> Long) {
        private val items = ArrayDeque<T>()
        private var overflowAt: Long? = null
        fun trim(now: Long) {
            while (items.isNotEmpty() && time(items.first()) < now - WINDOW) items.removeFirst()
        }
        fun add(item: T) {
            trim(time(item))
            if (items.size == capacity) overflowAt = time(items.removeFirst())
            items.addLast(item)
        }
        fun truncated(t: Long) = (overflowAt ?: -WINDOW - 1) >= t - WINDOW
        fun copy(t: Long): List<T> { trim(t); return items.toList() }
    }

    private val createdAt = clock()
    private val events = Ring<Row>(1024) { it.t }
    private val frames = Ring<Frame>(2048) { it.t }
    private val issues = Ring<Row>(2048) { it.t }
    private val detail = Ring<Row>(4096) { it.t }
    private val _detailed = MutableStateFlow(false)
    val detailed = _detailed.asStateFlow()
    private var detailUntil = -1L
    private var generation = 0
    private var enumeration = 0
    private var lastFrame = -1L
    private var lastDraw = -1L
    private var ticket = 0L
    private var outstanding = 0L
    private var commandAt = 0L
    private var command = 0
    private var commandWait = 0L
    private var commandSession = 0
    private var commandEnum = 0

    @Synchronized fun setDetail(enabled: Boolean) {
        detailUntil = if (enabled) clock() + DETAIL_LIMIT else -1L
        _detailed.value = enabled
    }

    @Synchronized fun detailActive(): Boolean = checkDetail(clock())

    private fun checkDetail(t: Long): Boolean {
        if (t >= detailUntil && _detailed.value) _detailed.value = false
        return _detailed.value
    }

    @Synchronized fun observe(action: Action, source: Source, enumId: Int, session: Int,
                              granted: Boolean? = null, pending: Boolean? = null,
                              matched: Boolean? = null) {
        val t = clock()
        if (session > generation) {
            generation = session
            lastFrame = -1
            lastDraw = -1
        }
        enumeration = maxOf(enumeration, enumId)
        events.add(Row(t, "usb_flow action=$action source=$source enum_id=$enumId session=$session" +
            (granted?.let { " granted=$it" } ?: "") +
            (pending?.let { " pending=$it" } ?: "") +
            (matched?.let { " matched=$it" } ?: "")))
    }

    // SharedFlow deliveries, not raw polls, duplicate replies or shutter blackout frames.
    @Synchronized fun frame(session: Int) {
        if (session != generation) return
        val t = clock()
        if (lastFrame < 0 || t - lastFrame >= 150L) {
            val gap = if (lastFrame < 0) -1L else t - lastFrame
            events.add(Row(t, "usb_frame session=$session enum_id=$enumeration first=${lastFrame < 0} gap_ms=$gap"))
        }
        lastFrame = t
        frames.add(Frame(t, session, enumeration))
    }

    @Synchronized fun drawn(session: Int) {
        if (session == generation) lastDraw = clock()
    }

    // Only the holder of the single USB command mutex starts a span.
    @Synchronized fun begin(session: Int, op: Int, wait: Long): Long {
        command = op
        commandAt = clock()
        commandSession = session
        commandEnum = enumeration
        commandWait = wait
        outstanding = ++ticket
        return outstanding
    }

    @Synchronized fun end(id: Long, held: Long, code: Int, attempts: Int,
                          essential: Boolean = false, stage: Stage? = null) {
        if (id == 0L || id != outstanding) return
        outstanding = 0
        val t = clock()
        val problem = essential || held >= 70 || commandWait >= 20 || code != 0x2001 || attempts > 1
        if (!checkDetail(t) && !problem) return
        val target = if (problem) issues else detail
        target.add(Row(t, "usb_tx enum_id=$commandEnum session=$commandSession op=$command code=$code" +
            " attempts=$attempts wait_ms=$commandWait held_ms=$held" +
            (if (code < 0 && stage != null) " last_stage=$stage" else "")))
    }

    fun metric(phase: String, values: Array<out Pair<String, Any?>>): String? {
        val line = AppEventLogger.previewUsbLine(phase, values) ?: return null
        synchronized(this) {
            events.add(Row(clock(), "$line context_session=$generation context_enum=$enumeration"))
        }
        return line
    }

    /** Do not clear the rings. Two clicks may legitimately have overlapping windows.
     * Only bounded reference copies on the caller; aggregation and encoding on the writer.
     */
    @Synchronized fun snapshot(state: UsbConnectionState, preview: Boolean, standby: Boolean): Snapshot {
        val t = clock()
        val local = wall()
        val id = (nextId.incrementAndGet() % 10_000).toString().padStart(4, '0')
        fun age(previous: Long) = if (previous < 0) -1L else t - previous
        val current = "usb_snapshot session=$generation enum_id=$enumeration state=$state" +
            " preview=$preview standby=$standby last_frame_age_ms=${age(lastFrame)}" +
            " last_draw_age_ms=${age(lastDraw)} detailed=${checkDetail(t)}" +
            (if (outstanding != 0L) " op=$command op_session=$commandSession in_flight_ms=${t - commandAt}" else "")
        return Snapshot(id, local, t, minOf(WINDOW, t - createdAt), current,
            events.copy(t), issues.copy(t), detail.copy(t), frames.copy(t),
            events.truncated(t) || frames.truncated(t) || issues.truncated(t), detail.truncated(t))
    }

    class Snapshot internal constructor(
        val id: String, val wallMs: Long, private val click: Long, private val historyMs: Long,
        private val current: String, private val events: List<Row>, private val issues: List<Row>,
        private val detail: List<Row>, private val frames: List<Frame>,
        private val truncated: Boolean, private val detailTruncated: Boolean,
    ) {
        private fun date(pattern: String) = java.text.SimpleDateFormat(pattern, Locale.ROOT).format(java.util.Date(wallMs))
        val filename get() = "NLink-USB-${date("yyyyMMdd-HHmmss-SSS")}-$id.txt"
        val localTime get() = date("HH:mm:ss")
        fun render() = buildString {
            appendLine("# N-Link USB v1 id=$id local=${date("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")} cause=UNLABELED")
            appendLine("# window_ms=$WINDOW available_ms=$historyMs truncated=$truncated detail_truncated=$detailTruncated t_ms=relative_to_click")
            appendLine("# new_frames=delivered_to_decoder; no inference about physical power from a detach")
            val rows = ArrayList<Row>(events.size + issues.size + detail.size + 32)
            rows.addAll(events)
            rows.addAll(issues)
            rows.addAll(detail)
            // Aggregate only *after* clipping timestamps. No extra second leaks across the left boundary.
            var start = 0
            while (start < frames.size) {
                val first = frames[start]
                var end = start + 1
                val bucket = (first.t - click + WINDOW) / 1000L
                while (end < frames.size && frames[end].session == first.session &&
                    (frames[end].t - click + WINDOW) / 1000L == bucket) end++
                val last = frames[end - 1]
                rows.add(Row(last.t, "usb_frames session=${first.session} enum_id=${first.enumId}" +
                    " new_frames=${end - start} first_ms=${first.t - click} last_ms=${last.t - click}"))
                start = end
            }
            rows.sortBy { it.t }
            for (row in rows) appendLine("t_ms=${row.t - click} ${row.text}")
            appendLine("t_ms=0 $current")
        }
    }
}
