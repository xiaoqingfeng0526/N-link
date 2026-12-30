package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.liveview.video.MonitorWorkHints
import com.nikonlink.app.camera.liveview.video.SystemCoop
import org.junit.Assert.*
import org.junit.Test

class ReadyWorkBudgetTest {
    @Test fun steadyFenceLatencyCanRecoverWithoutRelaxingLateFramesOrThermalLimits() {
        val b=ReadyWorkBudget(SystemCoop.Mode.LOCAL,true)
        val c=ReadyWorkBudget.Constraint()
        repeat(5){b.completeAes(12_000_000,0,c)}
        assertEquals(1,b.rows(7124,0,c))
        repeat(40){assertFalse(b.completeAes(7_000_000,2,c))}
        repeat(40){assertFalse(b.completeAes(7_000_000,0,c.copy(limitGpu=true)))}
        repeat(40){assertFalse(b.completeAes(7_000_000,0,c.copy(limitCpu=true)))}
        assertFalse(b.completeAes(7_000_000,0,c))
        b.late()
        repeat(8){assertFalse(b.completeAes(7_000_000,0,c))}
        assertEquals(1,b.rows(7124,0,c))
        assertTrue(b.completeAes(7_000_000,0,c))
        assertEquals(2,b.rows(7124,0,c))
        repeat(36){b.completeAes(7_000_000,0,c)}
        assertEquals(65536,b.targetPixels(0,c))
        assertTrue(b.targetPixels(2,c)<=24576)
        b.completeAes(10_000_000,0,c)
        assertTrue(b.paceNs(0,c)>0L)
        assertTrue(b.targetPixels(0,c)<=24576)
    }

    @Test fun occasionalSlowFenceDoesNotPermanentlyForceSingleRows() {
        val c=ReadyWorkBudget.Constraint()
        fun simulate(updated:Boolean):Int {
            val q=ReadyWorkBudget(SystemCoop.Mode.LOCAL,true)
            var rows=0
            var calls=0
            while (rows<3672) {
                val n=q.rows(4896,0,c)
                assertTrue(n in 1..13)
                rows+=minOf(n,3672-rows)
                val ns=if(calls<3 || calls%8==7)10_000_000L else 7_000_000L
                if(updated)q.completeAes(ns,0,c) else q.complete(ns)
                calls++
            }
            assertEquals(3672,rows)
            return calls
        }
        val prior=simulate(false)
        val probe=simulate(true)
        assertTrue("simulated dispatches $prior -> $probe",probe<prior*3/4)
    }

    @Test fun cadenceUsesARealMissForImmediateSlowdown() {
        val b=ReadyWorkBudget(SystemCoop.Mode.LOCAL,true,paced15=true)
        val c=ReadyWorkBudget.Constraint()
        repeat(60){b.complete(4_000_000)}
        assertEquals(851968,b.targetPixels(0,c))
        b.complete(11_000_000)
        assertEquals(638976,b.targetPixels(0,c))
        assertTrue(b.targetPixels(2,c)<=24576)
        assertTrue(b.targetPixels(0,c.copy(limitGpu=true))<=24576)
        b.complete(17_000_000)
        assertTrue(b.paceNs(0,c)>0L)
        repeat(20){b.complete(4_000_000)}
        b.late()
        assertTrue(b.targetPixels(0,c)<=24576)
        assertTrue(b.paceNs(0,c)>0L)
    }
    @Test fun largerStripsCannotOverrideFrameOrResourceProtection() {
        val b=ReadyWorkBudget(SystemCoop.Mode.LOCAL,true,true)
        val free=ReadyWorkBudget.Constraint()
        repeat(70){b.complete(2_000_000)}
        assertEquals(524288,b.targetPixels(0,free))
        assertEquals(63,b.rows(8280,0,free))
        assertTrue(b.targetPixels(2,free)<=24576)
        assertTrue(b.targetPixels(0,free.copy(limitGpu=true))<=24576)
        b.complete(10_000_000)
        assertTrue(b.paceNs(0,free)>0L)
        repeat(4){b.complete(4_000_000)}
        assertEquals(262144,b.targetPixels(0,free))
        b.late()
        assertTrue(b.targetPixels(0,free)<=24576)
    }
    @Test fun streamingGrowthAlwaysYieldsToBacklogAndLateFrames() {
        val b=ReadyWorkBudget(SystemCoop.Mode.LOCAL,streaming14=true)
        val free=ReadyWorkBudget.Constraint()
        assertEquals(7,b.rows(8280,0,free))
        repeat(80){b.complete(2_000_000)}
        assertEquals(262144,b.targetPixels(0,free))
        assertEquals(0L,b.paceNs(0,free))
        assertTrue(b.targetPixels(2,free)<=24576)
        assertTrue(b.paceNs(2,free)>0L)
        val pressure=ReadyWorkBudget.Constraint(limitGpu=true)
        assertTrue(b.targetPixels(0,pressure)<=24576)
        assertTrue(b.paceNs(0,pressure)>0L)
        b.late()
        repeat(7){
            assertTrue(b.targetPixels(0,free)<=24576)
            assertTrue(b.paceNs(0,free)>0L)
            b.complete(1_000_000)
        }
        repeat(24){b.complete(18_000_000)}
        assertEquals(1,b.rows(12500,0,free))
    }

    @Test fun staleUnknownAndSignAreSeparate() {
        val r=SystemCoop.Reading(cpu=SystemCoop.Signal(0f,"valid",100,50),
            gpu=SystemCoop.Signal(null,"unknown",100,50),thermal=SystemCoop.Signal(.2f,"valid",100,50))
        assertEquals(ReadyWorkBudget.Constraint(true,false),ReadyWorkBudget.system(SystemCoop.Mode.SYSTEM,r,120))
        assertEquals(ReadyWorkBudget.Constraint(),ReadyWorkBudget.system(SystemCoop.Mode.SYSTEM,r,180))
        val hot=r.copy(thermal=SystemCoop.Signal(1f,"valid",100,50))
        assertEquals(ReadyWorkBudget.Constraint(true,true),ReadyWorkBudget.system(SystemCoop.Mode.SYSTEM,hot,120))
        assertEquals(ReadyWorkBudget.Constraint(),ReadyWorkBudget.system(SystemCoop.Mode.LOCAL,hot,120))
    }
    @Test fun gapsAndPressureNeverIncreaseWork() {
        val b=ReadyWorkBudget(SystemCoop.Mode.LOCAL)
        val no=ReadyWorkBudget.Constraint()
        val initial=b.rows(8280,0,no)
        repeat(80){b.complete(2_000_000)}
        assertTrue(b.rows(8280,0,no)>initial)
        assertTrue(b.rows(8280,3,no)<b.rows(8280,0,no))
        b.late()
        assertTrue(b.paceNs(0,no)>2_000_000)
        val atLate=b.rows(8280,0,no)
        repeat(7){b.complete(2_000_000)}
        assertEquals(atLate,b.rows(8280,0,no))
        repeat(25){b.complete(19_000_000)}
        assertTrue(b.rows(8280,0,no)<=maxOf(2,initial))
        repeat(80){b.complete(2_000_000)}
        val paced=b.rows(8280,0,no)
        for(i in 0..11){b.complete(24_000_000);repeat(7){b.complete(3_200_000)}}
        assertEquals(paced,b.rows(8280,0,no))
        val w=12500
        b.late()
        repeat(64){b.complete(20_000_000)}
        assertEquals(1,b.rows(w,0,ReadyWorkBudget.Constraint(limitGpu=true)))
        val a=ReadyWorkBudget(SystemCoop.Mode.FIXED)
        repeat(50){a.late();a.complete(50_000_000)}
        assertEquals(7,a.rows(8280,4,ReadyWorkBudget.Constraint(true,true)))
    }
    @Test fun cadenceNeedsStableProducerDeltasAndIgnoresDiscontinuity(){
        val c=MonitorWorkHints.Cadence(0)
        repeat(5){assertEquals(0L,c.observe(1L+it*33_333_333L))}
        assertEquals(33_333_333L,c.observe(166_666_666L))
        assertEquals(33_333_333L,c.observe(400_000_000L))
        repeat(4){assertEquals(33_333_333L,c.observe(420_000_000L+it*20_000_000L))}
        assertEquals(20_000_000L,c.observe(500_000_000L))
    }
}
