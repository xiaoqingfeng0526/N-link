package com.nikonlink.app.camera.liveview

import com.nikonlink.app.camera.gallery.IntakeWire
import com.nikonlink.app.camera.gallery.IntakeChannel
import com.nikonlink.app.camera.params.CameraEnum16
import com.nikonlink.app.capture.*
import org.junit.Assert.*
import org.junit.Test

class CameraControlReadbackTest {
    @Test fun movieLedgerBodyWinsAndTimeoutCannotRetryBeforeNewRead() {
        val session=IntakeWire(IntakeChannel.USB,2)
        val stale=IntakeWire(IntakeChannel.USB,1)
        val read=MovieReadback(session,verifyAvailable=true)
        assertFalse(read.begin(MovieCommand.START,true))
        assertTrue(read.observe(BodyMovieReadback(session,1,BodyMovieState.STOPPED)))
        assertTrue(read.begin(MovieCommand.START,true))
        assertFalse(read.begin(MovieCommand.START,true))
        read.finish(uncertain=true)
        assertFalse(read.begin(MovieCommand.START,true))
        assertFalse(read.observe(BodyMovieReadback(stale,99,BodyMovieState.RECORDING)))
        assertTrue(read.observe(BodyMovieReadback(session,2,BodyMovieState.RECORDING)))
        assertFalse(read.begin(MovieCommand.START,true))
        assertTrue(read.begin(MovieCommand.STOP,true))
        read.finish(uncertain=false)
        assertTrue(read.observe(BodyMovieReadback(session,3,BodyMovieState.WRITING_CARD)))
        assertFalse(read.begin(MovieCommand.START,true));assertFalse(read.begin(MovieCommand.STOP,true))
        assertTrue(read.observe(BodyMovieReadback(session,4,BodyMovieState.STOPPED)))
        assertFalse(read.observe(BodyMovieReadback(session,2,BodyMovieState.RECORDING)))
        assertTrue(read.begin(MovieCommand.START,true))
    }
    @Test fun descriptorsDoNotGuessCodesTypeOrWritability() {
        val b=byteArrayOf(0x0b,0x50,4,0,1,3,0,4,0,2,3,0,2,0,3,0,4,0)
        val d=requireNotNull(CameraEnum16.parse(0x500b,b))
        assertEquals(4,d.current);assertTrue(d.writable);assertEquals(setOf(2,3,4),d.values)
        assertNull(CameraEnum16.parse(0x500c,b))
        assertNull(CameraEnum16.parse(0x500b,b.copyOf(14)))
        assertFalse(requireNotNull(CameraEnum16.parse(0x500b,b.clone().apply{this[4]=0})).writable)
        val noEnum=requireNotNull(CameraEnum16.parse(0x500b,b.clone().apply{this[9]=1}))
        assertFalse(noEnum.writable);assertTrue(noEnum.values.isEmpty())
    }
}