package com.nikonlink.app.camera.liveview.video

import java.util.concurrent.atomic.AtomicLong

/** One decoder binding can see many generations; the same wire tuple may recur on reconnect.
 * All sizes are bytes of a whole AU or of a real codec input buffer, never USB record sizes. */
internal data class LxGenerationStats(
    val session: Long, val epoch: Long, val generation: Long, val bindingId: Long,
    val mode: LxMode, val minSlotBytes: Int?, val decoderStarts: Int, val usbReady: Boolean?,
    val complete: Long, val completePeakBytes: Int, val queued: Long, val queuedPeakBytes: Int,
    val decoded: Long, val rendered: Long, val finished: Boolean
) {
    val negotiatedMaxAu get() = mode.maxAu
    fun event() = "lx-stats session=$session epoch=$epoch g=$generation binding=$bindingId " +
        "size=${mode.width}x${mode.height} fps=${mode.fpsNum}/${mode.fpsDen} " +
        "maxAu=$negotiatedMaxAu minSlot=${minSlotBytes ?: "unknown"} codecs=$decoderStarts " +
        "usbReady=${usbReady ?: "na"} complete=$complete completePeak=$completePeakBytes " +
        "queued=$queued queuedPeak=$queuedPeakBytes decoded=$decoded rendered=$rendered finished=$finished"
}

/** No frame buffers retained. Never call codec, UI or metrics callbacks under this lock. */
internal class LxGenerationMeter(
    private val route: LxBinding, val generation: Long, private val bindingId: Long,
    private val mode: LxMode, usb: Boolean
) {
    companion object {
        private val bindings = AtomicLong()
        fun nextBinding(): Long = bindings.incrementAndGet()
    }

    private var minSlot: Int? = null
    private var decoderStarts = 0
    private var usbReady: Boolean? = if (usb) false else null
    private var complete = 0L
    private var completePeak = 0
    private var queued = 0L
    private var queuedPeak = 0
    private var decoded = 0L
    private var rendered = 0L
    private var finished = false

    @Synchronized fun acknowledged(g: Long) {
        check(!finished && generation == g && usbReady == false)
        usbReady = true
    }
    @Synchronized fun opened() { check(!finished); decoderStarts++ }
    @Synchronized fun slot(bytes: Int) {
        check(!finished && bytes >= 0)
        minSlot = minOf(minSlot ?: bytes, bytes)
    }
    @Synchronized fun complete(au: LxPacket) {
        check(!finished && au.generation == generation)
        complete++
        completePeak = maxOf(completePeak, au.length)
    }
    @Synchronized fun queued(au: LxPacket) {
        check(!finished && au.generation == generation)
        queued++
        queuedPeak = maxOf(queuedPeak, au.length)
    }
    @Synchronized fun decoded() { check(!finished); decoded++ }
    @Synchronized fun rendered() { if (!finished) rendered++ }

    @Synchronized fun snapshot() = LxGenerationStats(
        route.session, route.epoch, generation, bindingId, mode, minSlot, decoderStarts, usbReady,
        complete, completePeak, queued, queuedPeak, decoded, rendered, finished
    )
    @Synchronized fun finish(): LxGenerationStats {
        finished = true
        return snapshot()
    }
}
