package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.liveview.UsbFrameWindow
import com.nikonlink.app.device.usb.UsbFrameBudget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TransferPacingTest {
    @Test fun sharedEndpointReservesOneMeasuredChunkWithoutStarvingDownloads() {
        val budget = UsbFrameBudget()
        budget.queued()
        assertTrue(budget.shouldYield(100))
        budget.acquired(100)
        budget.done()
        budget.record(frame = false, chunk = true, wait = 4, held = 11)
        assertFalse(budget.shouldYield(118))
        assertTrue(budget.shouldYield(122))
        assertTrue(budget.shouldYield(133))
        assertFalse(budget.shouldYield(136))
        budget.record(true, false, 6, 3)
        val snapshot = budget.drain().toMap()
        assertEquals(11L, snapshot["chunk_max_ms"])
        assertEquals(6L, snapshot["wait_max_ms"])
        assertEquals(0, budget.drain().toMap()["chunks"])
    }

    @Test fun compareSyntheticQueueWaitWithAndWithoutFrameDeadline() {
        // Same deterministic load: 10 ms chunk, next frame at t=33 ms.
        // Vary phase across all ten slots. These are simulated waits, not device FPS.
        val before = mutableListOf<Int>()
        val after = mutableListOf<Int>()
        repeat(10) { phase ->
            val gate = UsbFrameBudget()
            gate.acquired(100)
            gate.record(false, true, 0, 10)
            val start = 124 + phase
            val wait = (start + 10 - 133).coerceAtLeast(0)
            before.add(wait)
            after.add(if (gate.shouldYield(start.toLong())) 0 else wait)
        }
        println("SIMULATED ten offsets: sum wait ms ${before.sum()} -> ${after.sum()}")
        assertEquals(55, before.sum())
        assertEquals(0, after.sum())
    }

    @Test fun frameWindowCountsWholeBlackoutSecondsAndDistinguishesErrors() {
        val meter = UsbFrameWindow(0)
        for (i in 1..20) meter.sample(i * 50L, true)
        meter.sample(1500, false, inCapture = true, blackout = true)
        meter.sample(1900, false, bodyBusy = true)
        meter.sample(2200, false, failure = true)
        val report = requireNotNull(meter.sample(5000, false)).toMap()
        assertEquals(40L, report["fps_x10"])
        assertEquals(0, report["min_fps"])
        assertEquals(4000L, report["freeze_ms"])
        assertEquals(1, report["body_busy"])
        assertEquals(1, report["tx_err"])
        assertEquals(1, report["blackouts"])
    }

    @Test fun speedDoesNotResetOnNewFileOrCountTheSamePrefixTwice() {
        val meter = BatchThroughput()
        meter.add(0, 0)
        meter.add(500, 500_000)
        val ahead = meter.add(750, 250_000)
        val adopted = meter.add(750, 0)
        assertEquals(ahead, adopted)
        assertEquals(1_000_000L, adopted.current)
        assertEquals(1_000_000L, meter.add(1000, 250_000).average)
        meter.reset()
        assertEquals(0L, meter.add(2000, 0).current)
    }

    @Test fun diskHeatAndPreviewCapSpeculativeDepth() {
        val free = 300L * NextPhoto.MIB
        assertEquals(2, NextPhoto.depth(false, 100, false, free))
        assertEquals(1, NextPhoto.depth(true, 5, false, free))
        assertEquals(1, NextPhoto.depth(false, 5, false, free / 2))
        assertEquals(0, NextPhoto.depth(false, 5, true, free))
        assertEquals(0, NextPhoto.depth(false, 5, false, 1))
        assertEquals(0, NextPhoto.depth(true, 41, false, free))
    }

    @Test fun failedChunkPreservesExactResumeBoundaryAndBytes() = runBlocking {
        val target = File.createTempFile("nlink", ".part")
        val data = ByteArray(4_194_307) { (it * 13 + 7).toByte() }
        try {
            val prefix = NextPhoto.readPrefix(target, data.size.toLong(), false, { true }, { 262_144 }) { offset, count, out ->
                out.write(data, offset, count)
                offset != 1_048_576
            }
            assertEquals(1_048_576L, prefix)
            assertEquals(prefix, target.length())
            val resumed = NextPhoto.readPrefix(target, data.size.toLong(), false, { true }, { 262_144 },
                resumeFrom = prefix) { offset, count, out ->
                out.write(data, offset, count)
                true
            }
            assertEquals(data.size.toLong(), resumed)
            assertArrayEquals(data, target.readBytes())
        } finally { target.delete() }
        Unit
    }
}
