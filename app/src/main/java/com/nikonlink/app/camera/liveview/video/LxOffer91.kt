package com.nikonlink.app.camera.liveview.video

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Independent sideband only. The outer route and AVC IP v1 contract must already be verified.
 * No bytes are read from, or written to, the frame/file byte stream. */
internal class LxOffer91 private constructor(
    val generation: Long, val sourceMode: Int, val mode: LxMode, private val wire: ByteArray
) {
    fun response(ready: Boolean): ByteArray = wire.copyOf().also { it[4] = if (ready) 2 else 3 }

    companion object {
        private const val NB91 = 0x3139424e

        /** Reject invalid, stale, unsupported-by-protocol and foreign proposals without a reply. */
        fun parse(binding: LxBinding, record: ByteArray, previous: Long, maxAu: Int): LxOffer91 {
            require(record.size == 40) { "NB91 长度" }
            val frozen = record.copyOf()
            val b = ByteBuffer.wrap(frozen).order(ByteOrder.LITTLE_ENDIAN)
            fun u(): Long = b.int.toLong() and 0xffffffffL
            require(b.int == NB91 && b.int == 1) { "NB91 OFFER" }
            require(u() == binding.session && u() == binding.epoch) { "NB91 会话或周期不匹配" }
            val g = u()
            require(g >= binding.initialGeneration && g > previous) { "NB91 代次已失效" }
            val mode = b.int
            val width = b.int
            val height = b.int
            val num = b.int
            val den = b.int
            // Exact fractions only. No rounding, rational reduction or hidden downshift.
            val p30 = num == 30 && den == 1
            val spec = when {
                mode == 1 && width == 1024 && height == 682 && p30 -> LxMode(width,height,num,den,31,maxAu)
                mode == 2 && width == 1024 && height == 576 && p30 -> LxMode(width,height,num,den,31,maxAu)
                mode == 2 -> LxMode.targets().singleOrNull {
                    it.width == width && it.height == height && it.fpsNum == num && it.fpsDen == den
                }?.copy(maxAu=maxAu)
                else -> null
            }
            return LxOffer91(g, mode, requireNotNull(spec) { "NB91 档位无效" }, frozen)
        }
    }
}

/** Single-use offline script. The reply sink must check the external pending proposal before
 * returning true. Its Boolean is a local test verdict, never a third wire message. */
internal class LxOffers91(
    binding: LxBinding, offers: List<ByteArray>, maxAu: Int,
    private val isolated: (LxOffer91) -> Boolean,
    private val reply: (ByteArray) -> Boolean
) {
    private val script: List<LxOffer91>
    val plan: LxPlan88
    private var next = 0
    private var pending: LxOffer91? = null
    private var claimed = false
    private var isolatedPending = false

    init {
        require(offers.size in 1..256)
        var previous = 0L
        script = offers.map { bytes ->
            LxOffer91.parse(binding, bytes, previous, maxAu).also { previous = it.generation }
        }
        plan = LxPlan88(binding, script.map { it.generation to it.mode })
    }

    @Synchronized fun claim() { check(!claimed) { "NB91 离线配置已消费" }; claimed = true }

    fun begin(generation: Long) {
        check(claimed && pending == null)
        val offer = script.getOrNull(next)
        require(offer != null && offer.generation == generation) { "NB91 无当前代提议" }
        isolatedPending = false
        pending = offer
        next++
    }

    fun verifyBoundary() {
        isolatedPending = false
        check(isolated(checkNotNull(pending))) { "NB91 旧代未完成隔离" }
        isolatedPending = true
    }

    fun ready() {
        check(isolatedPending) { "NB91 未确认隔离" }
        isolatedPending = false
        val offer = checkNotNull(pending)
        pending = null
        check(reply(offer.response(true))) { "NB91 未确认本代 READY" }
    }

    fun declinePending() {
        val offer = pending ?: return
        pending = null
        reply(offer.response(false))
    }
}
