package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class LxPlan88Test {
    private val b = LxBinding(LxBinding.PROFILE, 1, 1, 1)
    private val photo = LxMode(1024, 682, 30, 1, 31)
    private val movie = LxMode(1024, 576, 30, 1, 31, 65536)
    private val list = listOf(1L to photo, 2L to movie, 3L to photo)
    @Test fun explicitOrderedSnapshotAndFreshCursors() {
        val input = list.toMutableList()
        val p = LxPlan88(b, input)
        input.clear()
        assertEquals(photo.maxAu, p.maxAu)
        repeat(2) {
            val c = p.cursor()
            for ((g, m) in list) assertEquals(m, c.advance(g))
            c.end()
        }
    }
    @Test fun deniesUnboundGenerationAndPartialInput() {
        val c = LxPlan88(b, list).cursor()
        c.advance(1)
        for (g in listOf(1L, 3L, 10L)) assertTrue(runCatching { c.advance(g) }.isFailure)
        assertTrue(runCatching { c.end() }.isFailure)
    }
    @Test fun malformedDeclarationsAreRejectedBeforeRead() {
        for (items in listOf(emptyList(), list.reversed(), list + list.last(),
                list + (0x100000000L to photo), (1L..257L).map { it to photo })) {
            assertTrue(runCatching { LxPlan88(b, items) }.isFailure)
        }
    }
    @Test fun preflightEveryDistinctRequestedMode() {
        val seen = mutableListOf<Long>()
        LxPlan88(b, list).preflight { g, _ -> seen += g }
        assertEquals(listOf(1L, 2L), seen)
    }
}
