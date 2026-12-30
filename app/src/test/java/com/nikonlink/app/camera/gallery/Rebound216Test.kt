package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class Rebound216Test {
    private val old = ManualEpoch186(IntakeWire(IntakeChannel.USB, 11), 12, 13)
    private val new = ManualEpoch186(IntakeWire(IntakeChannel.USB, 12), 15, 17)
    private val photo = CameraFile(42,"DSC_42.NEF", 3145728, 0xb103, 65537, CameraFileFormat.RAW,
        1734004800000L, captureProof158 = "123:20241212T120000.1")
    private val src = captureFile(photo,"usb:60001")
    private val plan = AutoOutput(false,true,null,usbSession45=11,captureEpoch=12,
        captureReceipt=src.durableKey,legacyReceipt188=src.legacy188,captureFingerprint=src.fingerprint)
    private val fresh = checkNotNull(plan.rebindUsbIntake45(12,15,src))
    private fun task(p:AutoOutput=plan) = TransferTask(photo,TransferTaskStatus.DOWNLOADING,
        automatic=p, row191=CardRow212(old))

    @Test fun onlyProvedRowMovesToNewVisitWithoutChangingTheBusinessTicket() {
        val live=task()
        val before=live.snapshot216()
        val other=task()
        assertTrue(live.rebound216(fresh,new))
        val after=live.snapshot216()
        assertTrue(before.current212(old))
        assertFalse(before.current212(new))
        assertTrue(after.current212(new))
        assertFalse(after.current212(old))
        assertFalse(after.current212(new.copy(card=18)))
        assertTrue(live.sameRow191(before))
        assertTrue(live.sameRow191(after))
        assertTrue(after.sameRow191(after.copy()))
        assertEquals(before.rowKey212(),after.rowKey212())
        assertFalse(other.snapshot216().current212(new))
        assertSame(plan,live.automatic)
        assertSame(after,CardProgress212(listOf(after,other.snapshot216()),new).find(photo))
        assertNull(CardProgress212(listOf(after),new).find(photo.copy(captureProof158="123:20241212T120000.2")))
    }

    @Test fun staleAndContradictoryCredentialsNeverGrantTheNewVisit() {
        val live=task()
        for(bad in listOf(fresh.copy(captureReceipt=null),fresh.copy(captureFingerprint="bad"),
            fresh.copy(legacyReceipt188=null),fresh.copy(usbSession45=14),fresh.copy(captureEpoch=18),
            fresh.copy(nef=false)))assertFalse(live.rebound216(bad,new))
        assertFalse(live.rebound216(fresh,new.copy(wire=IntakeWire(IntakeChannel.WIFI,12))))
        assertNull(plan.rebindUsbIntake45(12,15,captureFile(photo,"usb:60002")))
        assertNull(plan.rebindUsbIntake45(12,15,captureFile(photo.copy(captureProof158="123:20241212T120000.2"),"usb:60001")))
        val weak=task(plan.copy(legacyReceipt188=null))
        assertFalse(weak.rebound216(fresh.copy(legacyReceipt188=null),new))
        assertFalse(live.snapshot216().current212(new))
    }
}
