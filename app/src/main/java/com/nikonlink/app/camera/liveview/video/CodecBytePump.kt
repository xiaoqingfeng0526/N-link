package com.nikonlink.app.camera.liveview.video

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

/**
 * One declared source owns one reader. It never touches a codec, Surface or the provider lease.
 * The codec owner gets bounded wait opportunities while a source blocks. A block is borrowed
 * only for the callback (the parser retains its own bytes), never a separate frame queue.
 */
internal class CodecBytePump(
    open: () -> InputStream,
    private val onSlowRead: ((begun: Long, ended: Long, bytes: Int) -> Unit)? = null
): Closeable {
    private class Slot(val bytes: ByteArray = ByteArray(BLOCK)) { var size = 0 }
    internal enum class Pull { DATA, IDLE, END }

    private val free = ArrayBlockingQueue<Slot>(SLOTS)
    private val filled = ArrayBlockingQueue<Slot>(SLOTS)
    private val stopping = AtomicBoolean()
    private val input = AtomicReference<InputStream?>()
    @Volatile private var finished = false
    @Volatile private var failure: Exception? = null
    @Volatile var peakQueued: Int = 0; private set
    private val reader: Thread

    init {
        repeat(SLOTS) { check(free.offer(Slot())) }
        reader = Thread({ produce(open) }, "nlink-video-source").apply { start() }
    }

    private fun closeInput() { input.getAndSet(null)?.let { runCatching { it.close() } } }
    private fun produce(open: () -> InputStream) {
        try {
            val stream = open()
            check(input.compareAndSet(null, stream))
            while (!stopping.get()) {
                val slot = free.take()
                var handedOff = false
                try {
                    val begun = if (onSlowRead != null) System.nanoTime() else 0L
                    val n = stream.read(slot.bytes)
                    if (begun != 0L) {
                        val ended = System.nanoTime()
                        if (ended - begun >= 100_000_000L) onSlowRead?.invoke(begun, ended, n)
                    }
                    if (stopping.get() || n < 0) break
                    if (n == 0 || n > slot.bytes.size) throw IOException("No progress in video input")
                    slot.size = n
                    check(filled.offer(slot)) // total slots are fixed, never discard a byte on pressure
                    handedOff = true
                    peakQueued = max(peakQueued, filled.size.coerceAtLeast(1))
                } finally {
                    // The consumer may already have returned a submitted slot; it owns recycling.
                    if (!handedOff) { slot.size = 0;check(free.offer(slot)) }
                }
            }
        } catch (e: Exception) {
            if (!stopping.get()) failure = e
        } finally {
            closeInput()
            finished = true // publish terminal only after all data enqueued and exact stream closed
        }
    }

    internal fun pull(timeoutMs: Long, consumer: (ByteArray, Int) -> Unit): Pull {
        require(timeoutMs in 0L..50L)
        if (stopping.get()) return Pull.END
        var s = filled.poll(timeoutMs, TimeUnit.MILLISECONDS)
        if (s == null) {
            if (!finished) return Pull.IDLE
            // A final slot may arrive between the timed-out poll and reading terminal.
            s = filled.poll()
        }
        if (s != null) {
            try {
                if (stopping.get()) return Pull.END
                consumer(s.bytes, s.size)
                return Pull.DATA
            } finally {
                s.size = 0
                check(free.offer(s))
            }
        }
        failure?.let { throw it }
        return Pull.END
    }

    /** Called by async session cancellation. Closing the stream releases cooperative reads. */
    fun requestStop() {
        if (stopping.compareAndSet(false, true)) {
            reader.interrupt()
            closeInput()
        }
    }

    /** Caller must not relinquish its provider lease until the actual source read has returned.
     * Authorized USB adapter has a finite transport timeout. No interrupt can turn this into an
     * early release/reuse of a still active endpoint. Interrupt status belongs to the owner.
     */
    override fun close() {
        requestStop()
        var interrupted = Thread.interrupted()
        try {
            while (reader.isAlive) try { reader.join() } catch (_: InterruptedException) { interrupted = true }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    companion object {
        const val BLOCK = 16 * 1024
        const val SLOTS = 3
    }
}
