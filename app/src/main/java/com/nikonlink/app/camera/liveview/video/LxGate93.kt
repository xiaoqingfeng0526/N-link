package com.nikonlink.app.camera.liveview.video

import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Explicitly local test source. Each generation supplies a separate cold file, containing
 * only the original byte records of that generation. No header or extra payload is inserted.
 * next() is called at startup, then only after the previous input is completely drained.
 * expiresAtMs uses SystemClock.elapsedRealtime() and is set by the offer source.
 *
 * reply() must post without blocking. Its completion reports the exact local READY bytes
 * accepted by the peer harness or null on refusal. This is a test verdict, not a third
 * protocol record. The application must never accept an unverified loopback as peer proof.
 * All preparation callbacks are bounded by the caller; only completion can be asynchronous.
 */
internal class LxGate93(
    val binding: LxBinding,
    private val maxAu: Int,
    private val next: () -> Segment?,
    private val isolated: (LxOffer91) -> Boolean,
    private val reply: (ByteArray, (ByteArray?) -> Unit) -> Unit
) {
    class Segment(val offer: ByteArray, val expiresAtMs: Long, val openLocal: () -> File)

    private var claimed = false
    private var count = 0
    private var current: LxOffer91? = null
    private var segment: Segment? = null
    private var pending = false
    private var validated = false
    private var opened = false
    @Volatile private var accepted = false
    val generation get() = checkNotNull(current).generation
    val mode get() = checkNotNull(current).mode

    @Synchronized fun claim() {
        check(!claimed) { "离线确认源已使用" }
        claimed = true
        require(advance()) { "缺少首代 OFFER" }
    }

    fun advance(): Boolean {
        check(claimed && !pending && (current == null || opened))
        accepted = false
        val slot = next() ?: return false
        require(++count <= 256) { "离线代次数量超限" }
        val o = LxOffer91.parse(binding, slot.offer, current?.generation ?: 0L, maxAu)
        if (current == null) require(o.generation == binding.initialGeneration) { "首代不匹配" }
        current = o
        segment = slot
        validated = false
        pending = true
        opened = false
        return true
    }

    internal fun remaining(): Long {
        val end = checkNotNull(segment).expiresAtMs
        val now = SystemClock.elapsedRealtime()
        if (end <= now) throw IOException("NB91 确认超时")
        return end - now
    }

    fun verifyBoundary(g: Long): LxMode {
        check(pending && g == generation)
        remaining()
        validated = false
        check(isolated(checkNotNull(current))) { "NB91 在途数据未隔离" }
        validated = true
        return mode
    }

    fun ready(closed: () -> Boolean) {
        check(pending && validated)
        remaining()
        val expected = checkNotNull(current).response(true)
        val done = CountDownLatch(1)
        val allow = AtomicReference<Boolean?>()
        pending = false
        reply(expected.copyOf()) { confirmed ->
            if (allow.compareAndSet(null, confirmed != null && expected.contentEquals(confirmed))) done.countDown()
        }
        while (!closed()) {
            if (!done.await(minOf(4L, remaining()), TimeUnit.MILLISECONDS)) continue
            remaining()
            if (allow.get() != true) throw IOException("NB91 本代确认被拒绝或错配")
            if (closed()) return
            accepted = true
            return
        }
    }

    fun declinePending() {
        if (!pending) return
        pending = false
        if (SystemClock.elapsedRealtime() < checkNotNull(segment).expiresAtMs)
            reply(checkNotNull(current).response(false)) { }
    }

    fun openFile(): java.io.InputStream {
        check(accepted && !opened) { "未确认或重复读取监看档" }
        opened = true
        val f = checkNotNull(segment).openLocal()
        require(f.isFile && f.length() > 0L) { "缺少本代离线数据" }
        return f.inputStream()
    }
}
