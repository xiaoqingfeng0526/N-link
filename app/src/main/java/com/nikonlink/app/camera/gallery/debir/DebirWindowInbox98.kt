package com.nikonlink.app.camera.gallery.debir

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Offline, single 64x64 sensor-window handoff. Not a USB parser or a capture authority.
 * The caller binds an already established session, hands in one bounded file per offer
 * and independently confirms all four records before take(). No model or app scheduling.
 * Feed on an IO worker. State transitions are serialized, never file reads or callbacks.
 */
internal class DebirWindowInbox98(private val nowNs: () -> Long = System::nanoTime) {
    /** session is a phone-side lifetime. Other IDs come from the matched capture records. */
    data class Binding(
        val session: Long, val groupId: String, val grant: Long, val request: Long,
        val clockId: Long, val mediaEpoch: ULong,
    )
    enum class Mode { FIXED, COMPENSATED }
    enum class Purpose { SYNTHETIC_ONLY, CAPTURE_REVIEW }
    data class Record(
        val binding: Binding, val ticket: Long, val eventId: ULong, val objectId: ULong,
        val frame: DebirFrame, val cropX: Int, val cropY: Int, val validBits: Int,
        val strideBytes: Int, val frameBytes: Long, val storage: String,
        val effectiveGain: Double? = null, val nativeSequence: Long? = null,
    )
    data class Plan(
        val binding: Binding, val mode: Mode, val purpose: Purpose, val referenceIndex: Int,
        val x: Int, val y: Int, val maxFrameBytes: Long, val timeoutNs: Long,
    )
    /** Trusted local adapter only, never deserialize a remote approval flag. */
    data class Confirmation(
        val plan: Plan, val records: List<Record>, val readyAndRestored: Boolean,
    )
    class Token internal constructor()
    enum class State {
        RECEIVING, AWAITING_CONFIRMATION, TAKEN, CANCELLED, STALE, TIMED_OUT,
        INVALID_RECORD, WINDOW_UNAVAILABLE, DUPLICATE, INCONSISTENT, READ_FAILED,
        INVALID_PLANE, BAD_DIGEST, UNCONFIRMED,
    }

    /** Use with DebirWindowEngine.restore(burst,reader,x,y,checkActive,receive).
     * Check the token once more before committing any result; discard partial output.
     */
    class Window internal constructor(
        val plan: Plan, val burst: DebirBurst, val reader: DebirRowReader, val checkActive: () -> Unit,
    ) {
        val x get() = plan.x
        val y get() = plan.y
        fun pack(into: FloatArray) {
            checkActive()
            burst.pack(x, y, SIDE, SIDE, into, reader, checkActive)
            checkActive()
        }
    }

    private class Plane(val pixels: ShortArray, val activeSha: ByteArray)
    private class Group(val plan: Plan, val startNs: Long) {
        val token = Token()
        var elapsed = 0L
        var state = State.RECEIVING
        val rows = arrayOfNulls<Record>(4)
        val planes = arrayOfNulls<Plane>(4)
        fun stop(reason: State): State {
            state = reason
            rows.fill(null)
            planes.fill(null)
            return state
        }
    }
    private var active: Group? = null

    @Synchronized fun begin(plan: Plan): Token {
        val b = plan.binding
        require(b.session > 0 && b.groupId.isNotBlank() && b.mediaEpoch != 0uL)
        require(id(b.grant) && id(b.request) && id(b.clockId))
        require(plan.referenceIndex == 0 && plan.maxFrameBytes > 0 && plan.timeoutNs > 0)
        require(plan.x >= 0 && plan.y >= 0 && plan.x % 2 == 0 && plan.y % 2 == 0)
        val next = Group(plan, nowNs())
        active = next
        return next.token
    }

    @Synchronized fun state(token: Token): State {
        val g = active?.takeIf { it.token === token } ?: return State.STALE
        if (g.state == State.RECEIVING || g.state == State.AWAITING_CONFIRMATION || g.state == State.TAKEN) {
            // Compare elapsed phone time only, never subtract a sensor timestamp.
            val elapsed = nowNs() - g.startNs
            if (elapsed < g.elapsed || elapsed >= g.plan.timeoutNs) return g.stop(State.TIMED_OUT)
            g.elapsed = elapsed
        }
        return g.state
    }

    @Synchronized fun cancel(token: Token): State = when (val s = state(token)) {
        State.RECEIVING, State.AWAITING_CONFIRMATION, State.TAKEN -> active!!.stop(State.CANCELLED)
        else -> s
    }

    /** open() must return an independent U16LE file, not a shared, open-ended stream. */
    fun offer(token: Token, record: Record, open: () -> InputStream): State {
        val i = record.frame.index
        val (plan, frozen) = synchronized(this) {
            val current = state(token)
            if (current == State.AWAITING_CONFIRMATION) return active!!.stop(State.DUPLICATE)
            if (current != State.RECEIVING) return current
            val g = active!!
            if (record.frame.levels.size != 4) return g.stop(State.INVALID_RECORD)
            val copy = record.copy(frame = record.frame.copy(levels = record.frame.levels.toList()))
            validate(g, copy)?.let { return g.stop(it) }
            g.rows[i] = copy
            g.plan to copy
        }
        val result = try {
            insistReceiving(token)
            open().use { read(token, plan, frozen, it) }
        } catch (e: CancellationException) {
            cancel(token)
            throw e
        } catch (e: BadPlane) {
            return fail(token, e.reason)
        } catch (_: IOException) {
            return fail(token, State.READ_FAILED)
        } catch (e: RuntimeException) {
            fail(token, State.READ_FAILED)
            throw e
        }
        return synchronized(this) {
            val current = state(token)
            if (current != State.RECEIVING) return current
            val g = active!!
            if (g.planes.any { it != null && it.activeSha.contentEquals(result.activeSha) })
                return g.stop(State.DUPLICATE)
            g.planes[i] = result
            if (g.planes.all { it != null }) g.state = State.AWAITING_CONFIRMATION
            g.state
        }
    }

    /** Returns at most once. Four arrivals alone can never cause a model call. */
    @Synchronized fun take(token: Token, confirmation: Confirmation): Window? {
        if (state(token) != State.AWAITING_CONFIRMATION) return null
        val g = active!!
        val records = g.rows.requireNoNulls().toList()
        if (confirmation.plan != g.plan || !confirmation.readyAndRestored ||
            confirmation.records.size != 4 || confirmation.records.sortedBy { it.frame.index } != records) {
            g.stop(State.UNCONFIRMED)
            return null
        }
        val frames = records.map { it.frame }
        val burst = DebirBurst(frames)
        val payloads = g.planes.requireNoNulls().toList()
        val guard: () -> Unit = {
            if (state(token) != State.TAKEN) throw CancellationException("DEBIR window retired")
        }
        val plan = g.plan
        val reader = DebirRowReader { frame, x, y, count, dst ->
            guard()
            require(frame.index in 0..3 && frames[frame.index] == frame)
            val left = x - plan.x
            val top = y - plan.y
            require(x >= plan.x && y >= plan.y && left in 0 until SIDE && top in 0 until SIDE)
            require(count in 1..minOf(dst.size, SIDE - left) && x <= burst.width - count && y < burst.height)
            val values = payloads[frame.index].pixels
            val offset = top * SIDE + left
            for (n in 0 until count) dst[n] = values[offset + n].toInt() and 65535
            count
        }
        if (state(token) != State.AWAITING_CONFIRMATION) return null
        g.stop(State.TAKEN)
        return Window(plan, burst, reader, guard)
    }

    private fun validate(g: Group, a: Record): State? {
        val f = a.frame
        val p = g.plan
        val i = f.index
        if (a.binding != p.binding || f.groupId != p.binding.groupId || i !in 0..3 ||
            !id(a.ticket) || a.eventId == 0uL || a.objectId == 0uL ||
            a.nativeSequence?.let { !id(it) } == true || a.cropX < 0 || a.cropY < 0 ||
            f.timestampNs < 0L || f.exposureNs <= 0 || f.timestampNs > Long.MAX_VALUE - f.exposureNs ||
            f.iso <= 0 || f.exifOrientation !in 1..8 || f.cfa != "RGGB" || a.storage != "U16LE" ||
            !SHA.matches(f.sourceSha256) || f.width !in 2..MAX_AXIS || f.height !in 2..MAX_AXIS ||
            f.width % 2 != 0 || f.height % 2 != 0 || a.validBits !in 1..16 ||
            a.strideBytes < 2L * f.width || a.frameBytes > p.maxFrameBytes) return State.INVALID_RECORD
        if (p.x.toLong() + SIDE > aligned(f.width) || p.y.toLong() + SIDE > aligned(f.height))
            return State.WINDOW_UNAVAILABLE
        val span = a.strideBytes.toLong() * f.height
        if (a.frameBytes != span && a.frameBytes != span - a.strideBytes + 2L * f.width)
            return State.INVALID_RECORD
        val maxCode = (1 shl a.validBits) - 1
        if (f.levels.size != 4 || !f.levels.all { it.black >= 0f && it.white > it.black && it.white <= maxCode })
            return State.INVALID_RECORD
        val gain = a.effectiveGain
        if (gain == null && p.mode == Mode.COMPENSATED ||
            gain != null && (!(gain > 0.0) || !(gain * f.exposureNs).isFinite())) return State.INVALID_RECORD
        for (other in g.rows) {
            if (other == null) continue
            val o = other.frame
            if (i == o.index || f.sourceSha256.equals(o.sourceSha256, true) ||
                a.ticket == other.ticket || a.eventId == other.eventId || a.objectId == other.objectId)
                return State.DUPLICATE
            if (f.exifOrientation != o.exifOrientation || f.width != o.width || f.height != o.height ||
                a.cropX != other.cropX || a.cropY != other.cropY ||
                (a.nativeSequence == null) != (other.nativeSequence == null) ||
                (p.mode == Mode.FIXED && o.iso != f.iso)) return State.INCONSISTENT
            val earlier = if (i < o.index) a else other
            val later = if (i < o.index) other else a
            if (earlier.ticket >= later.ticket ||
                earlier.frame.timestampNs + earlier.frame.exposureNs > later.frame.timestampNs ||
                (earlier.nativeSequence != null && earlier.nativeSequence >= checkNotNull(later.nativeSequence)))
                return State.INCONSISTENT
        }
        return null
    }

    private class BadPlane(val reason: State) : Exception()
    private fun insistReceiving(token: Token) {
        val s = state(token)
        if (s != State.RECEIVING) throw BadPlane(s)
    }
    @Synchronized private fun fail(token: Token, reason: State): State {
        val s = state(token)
        return if (s == State.RECEIVING) active!!.stop(reason) else s
    }

    private fun read(token: Token, plan: Plan, a: Record, stream: InputStream): Plane {
        val full = MessageDigest.getInstance("SHA-256")
        val f = a.frame
        // With tight rows both hashes are identical. Most decoded NEF rasters need only one pass.
        val active = if (a.strideBytes == 2 * f.width) null else MessageDigest.getInstance("SHA-256")
        val samples = ShortArray(SIDE * SIDE)
        val bytes = ByteArray(minOf(a.strideBytes, 64 * 1024))
        val lastPad = a.frameBytes == a.strideBytes.toLong() * f.height
        val bound = 1 shl a.validBits
        fun consume(size: Int, row: Int, raster: Boolean) {
            var offset = 0
            while (offset < size) {
                insistReceiving(token)
                val want = minOf(size - offset, bytes.size)
                var used = 0
                while (used < want) {
                    val n = stream.read(bytes, used, want - used)
                    if (n <= 0 || n > want - used) throw BadPlane(State.INVALID_PLANE)
                    used += n
                    if (used < want) insistReceiving(token)
                }
                full.update(bytes, 0, want)
                if (raster) {
                    active?.update(bytes, 0, want)
                    if (a.validBits < 8) {
                        for (j in 0 until want step 2) {
                            if (bytes[j + 1].toInt() != 0 || (bytes[j].toInt() and 255) >= bound)
                                throw BadPlane(State.INVALID_PLANE)
                        }
                    } else if (a.validBits < 16) {
                        val hi = bound ushr 8
                        for (j in 1 until want step 2)
                            if ((bytes[j].toInt() and 255) >= hi) throw BadPlane(State.INVALID_PLANE)
                    }
                    val y = row - plan.y
                    if (y in 0 until SIDE) {
                        val start = offset / 2 - plan.x
                        for (x in maxOf(0, start) until minOf(SIDE, start + want / 2)) {
                            val j = (x - start) * 2
                            samples[y * SIDE + x] = ((bytes[j].toInt() and 255) or
                                (bytes[j + 1].toInt() shl 8)).toShort()
                        }
                    }
                }
                offset += want
            }
        }
        for (row in 0 until f.height) {
            consume(2 * f.width, row, true)
            if (row + 1 < f.height || lastPad) consume(a.strideBytes - 2 * f.width, row, false)
        }
        insistReceiving(token)
        if (stream.read() != -1) throw BadPlane(State.INVALID_PLANE)
        val digest = full.digest()
        if (hex(digest) != f.sourceSha256.lowercase()) throw BadPlane(State.BAD_DIGEST)
        return Plane(samples, active?.digest() ?: digest)
    }

    private companion object {
        const val SIDE = 64
        const val MAX_AXIS = Int.MAX_VALUE / 2
        val SHA = Regex("[0-9a-fA-F]{64}")
        fun aligned(n: Int) = (n + 7) / 8 * 8
        fun id(n: Long) = n in 1L..4294967295L
        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}
