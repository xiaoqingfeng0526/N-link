package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class GuideWindow46Test {
    @Test fun budgetCoversRowsHaloAndPadding() {
        var accepted = 0
        for (w in listOf(1,1920,3011,4000,5504,8256,12000,65500))
        for (h in listOf(1,65,511,1223,3481,6000,8256,10001,65500))
        for (rows in listOf(8,24,64,96,128))
        for (mib in listOf(32,48,64,96,124,256)) {
            val bytes = mib.toLong() shl 20
            val plan = GuideWindow46.plan(w,h,rows,32,bytes) ?: continue
            assertTrue(plan.reserve <= (48L shl 20))
            assertTrue(plan.reserve + (24L shl 20) + 32L*w*rows <= bytes)
            assertTrue(plan.blockRows + 64 < h)
            assertTrue(plan.blockRows <= 3072)
            val ordinary = requireNotNull(WindowPlan15.plan(w,h,rows,Long.MAX_VALUE))
            assertTrue(plan.blockRows + 64 > ordinary.rows)
            assertEquals(0,plan.blockRows % rows)
            assertTrue(plan.reserve >= 4L*w*(plan.blockRows+64))
            accepted++
        }
        assertTrue(accepted > 0)
        assertNull(GuideWindow46.plan(5504,8256,96,32,32L shl 20))
        assertNull(GuideWindow46.plan(5504,8256,96,32,Long.MIN_VALUE))
        assertNull(GuideWindow46.plan(5504,8256,96,Int.MAX_VALUE,128L shl 20))
        assertNull(GuideWindow46.plan(5504,8256,0,32,128L shl 20))
    }

    @Test fun pressureOrFailureRetiresTheOptionalOwnerOnce() {
        val plan = requireNotNull(GuideWindow46.plan(5504,8256,96,32,124L shl 20))
        for (fault in listOf("guide46Pressure","guide46Order","guide46DecodeFailed","oom")) {
            val t = ExportPerf.Trace("F")
            var reads = 0
            val owner = GuideWindow46(plan,t,{},{fault!="guide46Pressure"}) { _,_ ->
                reads++
                if (fault=="oom") throw OutOfMemoryError("injection")
                null
            }
            owner.use {
                assertNull(it.read(if (fault=="guide46Order") 1 else 0,96))
                assertNull(it.read(0,96))
                assertEquals(if (fault=="guide46Pressure" || fault=="guide46Order") 0 else 1,reads)
                assertEquals(1L,t.value(if (fault=="oom") "guide46DecodeFailed" else fault))
            }
        }
    }

    @Test(expected=CancellationException::class)
    fun cancellationIsNotARequestToRedecode() {
        val plan = requireNotNull(GuideWindow46.plan(5504,8256,96,32,124L shl 20))
        GuideWindow46(plan,ExportPerf.Trace("F"),{},{true}) { _,_ ->
            throw CancellationException("cancel")
        }.use { it.read(0,96) }
    }
}
