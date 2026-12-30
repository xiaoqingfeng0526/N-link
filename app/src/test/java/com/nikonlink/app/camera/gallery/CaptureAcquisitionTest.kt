package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CaptureAcquisitionTest {
    private fun raw(vararg ints:Int) = ByteBuffer.allocate(4 * ints.size)
        .order(ByteOrder.LITTLE_ENDIAN).apply { ints.forEach(::putInt) }.array()

    @Test fun rawRosterSeparatesConfirmedEmptyFromFailureAndMalformedCounts() {
        assertEquals(emptySet<Int>(),decodeIntakeVector(raw(0)))
        assertEquals(setOf(1,2),decodeIntakeVector(raw(2,1,2)))
        assertNull(decodeIntakeVector(null))
        assertNull(decodeIntakeVector(byteArrayOf()))
        assertNull(decodeIntakeVector(raw(-1)))
        assertNull(decodeIntakeVector(raw(2,1)))
        assertNull(decodeIntakeVector(raw(2,1,1)))
        assertNull(decodeIntakeVector(raw(0,1)))
    }

    private class Device(override val wire:IntakeWire) : CaptureReadPort {
        var reply:ByteArray?=null
        override suspend fun storages()=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(1).array()
        override suspend fun objects(storage: Int) = reply
        override suspend fun photo(handle: Int) = CameraFile(handle,"F$handle.JPG",7600L,0x3801,1,CameraFileFormat.JPEG,1L)
    }

    @Test fun positiveTransactionSurvivesTemporarilyFailedRosterButGenericObjectDoesNot() = runBlocking {
        var clock=0L
        val trace=mutableListOf<String>()
        val intake=CaptureAcquisition({++clock},trace::add)
        val wire=IntakeWire(IntakeChannel.USB,1)
        val port=Device(wire)
        val bound=CaptureBinding(wire,1L)
        val active=StudioIntakeActivation(3,0L,true)
        intake.bind(bound)
        intake.receive(bound,PtpConstants.EVENT_OBJECT_ADDED,listOf(26),88,active,false)
        intake.receive(bound,PtpConstants.EVENT_OBJECT_ADDED,listOf(25),89,active,false)
        assertTrue(intake.drain(bound,port,active,false).isEmpty())
        intake.confirm(bound,CompletedShutter(wire,0L,88))
        val result=intake.drain(bound,port,active,false)
        assertEquals(listOf(26),result.map { it.file.handle })
        assertEquals(listOf(3L),result.map { it.studioGeneration })
        assertTrue(trace.any { it.endsWith("_roster_failed") })
        assertTrue("accepted_capture_transaction" in trace)
    }

    @Test fun anOldShutterReceiptAndBufferedEventCannotCrossAnActivationOrConnection() = runBlocking {
        var clock=10L
        val intake=CaptureAcquisition({++clock})
        val wire=IntakeWire(IntakeChannel.WIFI,2)
        val port=Device(wire)
        val first=CaptureBinding(wire,1L)
        val old=StudioIntakeActivation(1,0,true)
        val new=StudioIntakeActivation(3,11,true)
        intake.bind(first)
        intake.receive(first,PtpConstants.EVENT_OBJECT_ADDED,listOf(25),88,old,false)
        intake.confirm(first,CompletedShutter(wire,7,88))
        assertTrue(intake.drain(first,port,new,false).isEmpty())
        intake.receive(first,PtpConstants.EVENT_OBJECT_ADDED,listOf(26),89,new,false)
        intake.confirm(first,CompletedShutter(wire,7,89))
        assertTrue(intake.drain(first,port,new,false).isEmpty())
        val other=CaptureBinding(wire.copy(connection=3),2)
        intake.bind(other)
        assertFalse(intake.receive(first,PtpConstants.EVENT_OBJECT_ADDED,listOf(27),88,new,false))
        assertFalse(intake.confirm(other,CompletedShutter(wire,15,88)))
    }

    @Test fun downloadOnlyKeepsLocationAcrossDrainWithoutInferringAnyAutomaticEffect() = runBlocking {
        var clock=100L
        val intake=CaptureAcquisition({++clock})
        val wire=IntakeWire(IntakeChannel.USB,1)
        val port=Device(wire)
        val bound=CaptureBinding(wire,1L)
        val disabled=StudioIntakeActivation(3,0L,false)
        intake.bind(bound)
        intake.confirm(bound,CompletedShutter(wire,10,88))
        intake.confirm(bound,CompletedShutter(wire,20,89))
        suspend fun deliver(id:Int,transaction:Int,path:String): CaptureAdmission {
            assertTrue(intake.receive(bound,PtpConstants.EVENT_OBJECT_ADDED,listOf(id),transaction,disabled,true,destination62=path))
            val item=intake.drain(bound,port,disabled,true).single()
            assertNull(item.studioGeneration)
            assertNull(item.choice)
            return item
        }
        assertEquals("A",deliver(26,88,"A").destination62)
        assertEquals("A",deliver(27,88,"B").destination62)
        assertEquals("B",deliver(28,89,"B").destination62)
        val next=CaptureBinding(wire,2L)
        intake.bind(next)
        intake.confirm(next,CompletedShutter(wire,10,88))
        assertTrue(intake.receive(next,PtpConstants.EVENT_OBJECT_ADDED,listOf(26),88,disabled,true,destination62="B"))
        assertEquals("B",intake.drain(next,port,disabled,true).single().destination62)
    }

    @Test fun provenPairFollowsFirstAdmittedLocationButDifferentCaptureDoesNot() {
        val jpeg=CameraFile(12,"A.JPG",5000L,0x3801,1,CameraFileFormat.JPEG,4L)
        val raw=CameraFile(13,"A.NEF",12000L,0x3801,1,CameraFileFormat.RAW,4L)
        val first=CaptureAdmission(jpeg,null,true,destination62="A")
        val second=CaptureAdmission(raw,null,true,destination62="B")
        assertEquals(mapOf(12 to "A",13 to "A"),listOf(first,second).downloadLocations62())
        assertEquals(mapOf(12 to "B",13 to "B"),listOf(second,first).downloadLocations62())
        val other=second.copy(trustedExposure="other")
        assertEquals(mapOf(12 to "A",13 to "B"),listOf(first,other).downloadLocations62())
        assertEquals(setOf(12),AutoOutput.plan(listOf(jpeg,raw),AutoOutput.Mode.JPEG,null).keys)
    }
}
