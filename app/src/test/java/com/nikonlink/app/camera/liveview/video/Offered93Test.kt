package com.nikonlink.app.camera.liveview.video
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Offered93Test {
    private val binding = LxBinding(LxBinding.PROFILE,1,1,1)
    private val received = mutableListOf<String>()
    private val wire = Lx65Wire(binding,262144,LxFile { p,_,_,k->received += "file $p $k" },
        object : LxSink {
            override fun reset(generation: Long) { received += "offer $generation" }
            override fun begin(seq: Long, rawPts: Long) = Unit
            override fun packet(au: LxPacket) = error("unexpected video")
        })
    private fun block(g: Int, pos: Long) = ByteBuffer.allocate(33).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(0x3536584c); putInt(1); putInt(1); putInt(g); putInt(2); putInt(1); putLong(pos); put(0)
    }.array()

    @Test fun prepareBeforePayloadNoDoubleReset() {
        wire.prepareOffered93(1)
        assertEquals(listOf("offer 1"),received)
        wire.feed(block(1,0))
        wire.prepareOffered93(3)
        wire.feed(block(3,1))
        wire.end()
        assertEquals(listOf("offer 1","file 0 1","offer 3","file 1 1"),received)
    }
    @Test fun unannouncedGenerationCannotAdvanceEvenOnFileLane() {
        wire.prepareOffered93(1)
        assertTrue(runCatching { wire.feed(block(2,0)) }.isFailure)
        assertEquals(listOf("offer 1"),received)
        assertTrue(runCatching { wire.prepareOffered93(2) }.isFailure)
    }
    @Test fun partialWireRecordCannotBeConfirmed() {
        wire.prepareOffered93(1)
        wire.feed(block(1,0),0,32)
        assertTrue(runCatching { wire.prepareOffered93(2) }.isFailure)
        assertEquals(listOf("offer 1"),received)
    }
    @Test fun priorOfferCannotBeReused() {
        wire.prepareOffered93(1)
        assertTrue(runCatching { wire.prepareOffered93(1) }.isFailure)
        assertEquals(listOf("offer 1"),received)
    }
}
