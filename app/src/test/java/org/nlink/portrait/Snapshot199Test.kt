package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Snapshot199Test {
    private fun patch()=PortraitCore.Patch(
        Faces.Region(Rect(1,2,3,4),byteArrayOf(4,3,2,1),.98f,7),
        ShortArray(12){it.toShort()}).also{
        it.blemishHeads=ByteArray(12){(it+1).toByte()}
        it.face.lostWrinkleSupport53=true
    }

    @Test fun copiesAllMutableFaceSupportBeforeWorkerCanChange() {
        val input=patch()
        val copy=snapshotPatch199(input)
        input.face.rect.offset(10,20)
        input.face.alpha.fill(0)
        input.delta.fill(0)
        input.blemishHeads!!.fill(0)
        input.face.lostWrinkleSupport53=false
        assertEquals(Rect(1,2,3,4),copy.face.rect)
        assertEquals(7,copy.face.id)
        assertArrayEquals(byteArrayOf(4,3,2,1),copy.face.alpha)
        assertArrayEquals(ShortArray(12){it.toShort()},copy.delta)
        assertArrayEquals(ByteArray(12){(it+1).toByte()},copy.blemishHeads)
        assertTrue(copy.face.lostWrinkleSupport53())
        input.blemishHeads=null
        assertNull(snapshotPatch199(input).blemishHeads)
    }

    @Test fun rejectsOverBudgetKeepsFaceAndBodyOwnershipIndependent() {
        val frame=FrameKey("e".repeat(64),640,480,1,"off","test")
        val field=PortraitCore.Field(640,480).also{it.patches.add(patch())}
        val a=PixelMasterEngine.preparedField(frame,Algorithm("textured","1","a".repeat(64),0),field)
        val b=BodyStep46(Algorithm(Body46.EFFECT,"1","b".repeat(64),0),emptyList(),
            Body46.Prepared.rejected(frame,Body46.State.NO_FACE))
        val both=listOf(a,b)
        assertNull(PixelMasterEngine.snapshot199(both,1L))
        assertNull(PixelMasterEngine.snapshot199(both.reversed(),8L shl 20))
        val many=checkNotNull(PixelMasterEngine.snapshot199(both,8L shl 20))
        val second=checkNotNull(PixelMasterEngine.snapshot199(both,8L shl 20))
        many.forEach{it.close()}
        assertEquals(0L,b.bytes)
        both.forEach{it.close()}
        try{
            assertEquals(0L,(second.last() as BodyStep46).bytes)
            assertNotNull(PixelMasterEngine.retainOnlySparseField(second.first(),true))
        }finally{second.forEach{it.close()}}
    }
}
