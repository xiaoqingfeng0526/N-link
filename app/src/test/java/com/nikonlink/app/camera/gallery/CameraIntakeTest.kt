package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class CameraIntakeTest {
    @Test fun byteIdenticalSeparateCapturesDoNotShareAPublicationTicket() {
        val payload = "same bytes"
        assertEquals(capturePublicationKey("first", payload), capturePublicationKey("first", payload))
        assertNotEquals(capturePublicationKey("first", payload), capturePublicationKey("second", payload))
    }

    @Test fun durableCameraScopeIsNotLostInAutomaticPublicationIdentity() {
        val x=file(8)
        fun scoped(scope:String)=captureFile(x,scope).let{
            AutoOutput(true,false,null,captureFingerprint=it.fingerprint,captureReceipt=it.durableKey)
        }
        val one=scoped("camera-1")
        val two=scoped("camera-2")
        assertNotEquals(one.sourceReceipt("same-bytes"),two.sourceReceipt("same-bytes"))
        assertEquals(one.sourceReceipt("same-bytes"),one.copy(captureInstanceScope="new-transport").sourceReceipt("same-bytes"))
        val weak=one.copy(captureReceipt=null,captureInstanceScope="weak-a")
        assertNotEquals(weak.sourceReceipt("same-bytes"),weak.copy(captureInstanceScope="weak-b").sourceReceipt("same-bytes"))
    }

    private fun file(handle: Int, store: Int = 1, date: Long? = handle.toLong()): CameraFile =
        CameraFile(handle, "TEST-$handle.JPG", 8192L+handle, 0x3801, store, CameraFileFormat.JPEG, date)

    @Test fun fourSwitchesSeparateOldBackfillFromProvenEvents() {
        val old = (1..25).map { file(it, date=1L) }
        val added = listOf(file(26, date=1L), file(27, date=0L))
        val recipe = FinishRecipe(color=ColorLayer(adjust=Adjust(brightness=.42f)))
        for (download in listOf(false,true)) for (studio in listOf(false,true)) {
            fun plan(origin:CameraIntakeOrigin, files:List<CameraFile>, known:Set<String> = emptySet()) =
                planCameraIntake(origin,files,download,studio,AutoOutput.Mode.JPEG,recipe,"DCIM","fixture",known)
            val reconnect=plan(CameraIntakeOrigin.BACKFILL,old)
            assertEquals(if(download) (25 downTo 6).toList() else emptyList<Int>(),reconnect.files.map { it.handle })
            assertTrue(reconnect.outputs.values.none { it.studioQueue || it.recipe!=null })
            val capture=plan(CameraIntakeOrigin.CAPTURE,added)
            assertEquals(if(download||studio) listOf(26,27) else emptyList<Int>(),capture.files.map { it.handle })
            assertEquals(if(studio) 2 else 0,capture.outputs.values.count { it.studioQueue && it.recipe==recipe })
            val known=capture.outputs.values.mapNotNull { it.captureReceipt }.toSet()
            val redelivered=plan(CameraIntakeOrigin.CAPTURE,added,known)
            // Millis=0 is missing metadata, not a persistent cross-session proof.
            assertEquals(if(download||studio) listOf(27) else emptyList<Int>(),redelivered.files.map{it.handle})
        }
    }

    @Test fun validAppProofKeepsOnePairAcrossIndependentCallbacks() {
        val jpg=CameraFile(5,"DSC_0311.JPG",500,0,1,CameraFileFormat.JPEG,7000L)
        val raw=CameraFile(8,"DSC_0311.NEF",800,0,2,CameraFileFormat.RAW,7000L)
        fun plan(f:List<CameraFile>,e:Map<Int,String>)=planCameraIntake(
            CameraIntakeOrigin.CAPTURE,f,true,true,AutoOutput.Mode.JPEG,FinishRecipe(),"DCIM","scope",
            delivery=AutoDelivery11.BOTH,observedBinding="current-wire",trustedCaptureEvents=e)
        val trusted=mapOf(5 to "app-end-45",8 to "app-end-45")
        val jpegOnly=checkNotNull(plan(listOf(jpg),trusted).outputs[5])
        val rawOnly=checkNotNull(plan(listOf(raw),trusted).outputs[8])
        assertEquals(AutoDelivery11.QUICK,jpegOnly.delivery)
        assertEquals(AutoDelivery11.FULL,rawOnly.delivery)
        assertNotNull(jpegOnly.pairedDeliveryGroup)
        assertEquals(jpegOnly.pairedDeliveryGroup,rawOnly.pairedDeliveryGroup)
        assertFalse(rawOnly.nef)
        assertEquals(jpegOnly.pairedDeliveryGroup,plan(listOf(raw,jpg),trusted).outputs[5]?.pairedDeliveryGroup)
        assertNotEquals(jpegOnly.pairedDeliveryGroup,plan(listOf(raw),mapOf(8 to "another")).outputs[8]?.pairedDeliveryGroup)
        assertNull(plan(listOf(raw),emptyMap()).outputs[8]?.pairedDeliveryGroup)
        val conflicting=RawJpegPairing.plan(listOf(jpg,raw.copy(storageId=1)),mapOf(5 to "a",8 to "b"))
        assertTrue(conflicting.isEmpty)
    }

    @Test fun handleReusedByAnotherStorageOrCameraHasAnotherReceipt() {
        val reused=file(10,store=2,date=9001L)
        assertNotEquals(captureFile(file(10),"same").durableKey,captureFile(reused,"same").durableKey)
        assertNotEquals(captureFile(file(10),"one").durableKey,captureFile(file(10),"two").durableKey)
        assertNull(captureFile(file(10,date=null),"same").durableKey)
    }
}
