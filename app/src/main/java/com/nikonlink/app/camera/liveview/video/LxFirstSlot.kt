package com.nikonlink.app.camera.liveview.video

import java.io.IOException

/** Decoder-thread only. A dequeued input slot belongs to that codec until queued or closed. */
internal class LxFirstSlot {
    private var held = -1
    private var attempted = false

    fun reserve(maxAu: Int, budgetMs: () -> Long, checkStop: () -> Unit,
                dequeueUs: (Long) -> Int, observeBytes: (Int) -> Int) {
        check(!attempted)
        attempted = true
        require(maxAu in 1..2*1024*1024)
        while (true) {
            checkStop()
            val left = budgetMs()
            if (left <= 0) throw IOException("等待硬解输入槽超时")
            val index = dequeueUs(minOf(4L, left) * 1000)
            if (index < 0) continue
            checkStop()
            val bytes = observeBytes(index)
            if (bytes < maxAu) throw IOException("解码输入槽小于协商上限 $bytes < $maxAu")
            checkStop()
            if (budgetMs() <= 0) throw IOException("硬解输入槽确认超时")
            held = index
            return
        }
    }

    fun takeOr(next: () -> Int): Int {
        if (held < 0) return next()
        val value = held
        held = -1
        return value
    }
}
