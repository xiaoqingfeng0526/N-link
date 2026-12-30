package com.nikonlink.app.camera.liveview

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FocusTransactionTest {
    private val ok=LvCmdResult(true,0x2001)
    private val rejected=LvCmdResult(false,0x2019)
    @Test fun noMovementForDriveOnlyAndNoDriveForMoveOnly()=runBlocking {
        val wire=mutableListOf<String>()
        suspend fun run(i:FocusIntent)=focusTransaction(i,{true},{wire+="move";ok},{wire+="wait"},{wire+="drive";ok})
        assertTrue(run(FocusIntent.MOVE_ONLY).accepted(FocusIntent.MOVE_ONLY))
        assertEquals(listOf("move"),wire);wire.clear()
        assertTrue(run(FocusIntent.DRIVE_ONLY).accepted(FocusIntent.DRIVE_ONLY))
        assertEquals(listOf("drive"),wire);wire.clear()
        assertTrue(run(FocusIntent.MOVE_AND_DRIVE).accepted(FocusIntent.MOVE_AND_DRIVE))
        assertEquals(listOf("move","wait","drive"),wire)
    }
    @Test fun rejectionOrSupersedingTapNeverDrivesOldPoint()=runBlocking {
        var drives=0;var live=true
        val earlier=focusTransaction(FocusIntent.MOVE_AND_DRIVE,{live},{ok},{live=false},{drives++;ok})
        assertTrue(earlier.stale);assertEquals(ok,earlier.area);assertEquals(0,drives)
        val failed=focusTransaction(FocusIntent.MOVE_AND_DRIVE,{true},{rejected},{},{drives++;ok})
        assertFalse(failed.accepted(FocusIntent.MOVE_AND_DRIVE));assertEquals(0,drives)
        val partial=focusTransaction(FocusIntent.MOVE_AND_DRIVE,{true},{ok},{},{drives++;rejected})
        assertEquals(ok,partial.area);assertEquals(rejected,partial.drive);assertEquals(1,drives)
    }
}