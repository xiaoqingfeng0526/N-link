package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawPhase217Test {
    @Test fun firstImageRowAndBandSidesRemainComplete() {
        for (w in listOf(1, 2, 512, 8280)) {
            for (n in listOf(1, 64, 96, 128)) {
                for (x in 0 until w) assertTrue(RawGpu194.sample215(x, 0, w, 0, n))
                for (row in 0 until n) {
                    assertTrue(RawGpu194.sample215(0, row, w, 128, n))
                    assertTrue(RawGpu194.sample215(w - 1, row, w, 128, n))
                }
            }
        }
        assertEquals(1, (1..64).count { RawGpu194.sample215(it, 0, 8280, 5519, 1) })
    }

    @Test fun seamPhasesRotateInsteadOfRevisitingOneColumnEveryBand() {
        for ((rows, phases) in listOf(64 to 32, 96 to 57, 128 to 16)) {
            val lead = HashSet<Int>()
            for (top in rows until 5520 step rows) {
                val n = minOf(rows, 5520 - top)
                val x = (1..64).single { RawGpu194.sample215(it, 0, 8280, top, n) }
                lead.add(x)
                assertEquals(1, (1..64).count { RawGpu194.sample215(it, n - 1, 8280, top, n) })
            }
            assertEquals("rows=$rows", phases, lead.size)
        }
    }

    @Test fun interiorAloneVisitsEveryColumnResidue() {
        for (rows in listOf(64, 96, 128)) {
            val visited = BooleanArray(512)
            for (top in 0 until 5520 step rows) {
                val n = minOf(rows, 5520 - top)
                for (row in 1 until n - 1) {
                    val x = (1..512).single { RawGpu194.sample215(it, row, 8280, top, n) }
                    visited[x - 1] = true
                }
            }
            assertEquals("rows=$rows", 512, visited.count { it })
        }
    }
}
