package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.processing.*
import org.junit.Assert.*
import org.junit.Test

class RawSelection47Test {
    private val j=CameraFile(34,"ABC_2012.JPG",1234,0x3801,5,CameraFileFormat.JPEG,1712323234000)
    private val n=j.copy(handle=56,fileName="ABC_2012.NEF",format=CameraFileFormat.RAW,formatCode=0x3000,size=123456)
    @Test fun cardGroupNeverExpandsBackToJpeg(){
        val all=listOf(j,n)
        for(sel in listOf(listOf(n),listOf(j),all,listOf(n.copy(pairedJpegHandle=34)))){
            assertEquals(listOf(n),rawSelection47(sel,all))
        }
    }
    @Test fun noGuessIfReusedOrWrongCardOrAmbiguous(){
        for(all in listOf(listOf(j.copy(size=14),n),listOf(j,n.copy(storageId=9)),
            listOf(j,n.copy(captureTimeMillis=null)),listOf(j,n,n.copy(handle=7)),listOf(j,j,n),
            listOf(j,n.copy(fileName="ABC_2012.JPG")))){
            assertTrue(rawSelection47(listOf(j),all).isEmpty())
        }
        assertTrue(rawSelection47(listOf(n),listOf(n.copy(size=54))).isEmpty())
    }
    @Test fun requireCompleteIdentityThroughFinalDelete(){
        assertTrue(unchangedRaw47(n,n))
        for(changed in listOf(n.copy(captureTimeMillis=null),n.copy(storageId=0),n.copy(size=0xffffffffL),
            n.copy(size=0L),n.copy(format=CameraFileFormat.JPEG),n.copy(handle=-1))){
            assertFalse(unchangedRaw47(n,changed))
            assertFalse(unchangedRaw47(changed,changed))
            assertTrue(rawSelection47(listOf(changed),listOf(changed)).isEmpty())
        }
        assertFalse(unchangedRaw47(n,null))
    }
    @Test fun previewCannotAuthorizeAnotherSessionOrPartialDirectory(){
        val ok=TransferManager.PhotoListFetch(listOf(j,n),2,0,true)
        assertTrue(ok.completeForSelection47())
        assertFalse(ok.copy(failedInfoCount=1).completeForSelection47())
        assertFalse(ok.copy(storeUnavailable=true).completeForSelection47())
        assertFalse(ok.copy(transportOnline=false).completeForSelection47())
        val first=IntakeWire(IntakeChannel.USB,28)
        val token=CardScope47.open(first)
        assertEquals(first,CardScope47.resolve(token))
        assertNull(CardScope47.resolve(null))
        CardScope47.open(IntakeWire(IntakeChannel.USB,29))
        assertNull(CardScope47.resolve(token))
    }
    @Test fun stackWarningNeedsBothStagesAndPositiveTotal(){
        val ai=ColorLayer(aes=AesLook(AesStyle.FLUX.wireId,1f,0f))
        val cube=ColorLayer(ColorSource.CUBE,cubePath="test.cube",cubeSha256="abc")
        val both=ai.withLook47(cube)
        assertFalse(ai.stacked47())
        assertFalse(cube.stacked47())
        assertTrue(both.stacked47())
        assertFalse(both.copy(aes=ai.aes!!.copy(strength=0f)).stacked47())
        assertFalse(both.copy(source=ColorSource.NP3).stacked47())
        assertFalse(both.copy(cubePath="").stacked47())
        assertEquals(cube,both.onlyLook47())
        assertEquals(ai,both.withLook47(ColorLayer()))
    }
    @Test fun replacingCubeCannotErasePortraitOrCarryAnotherPhotosParameters(){
        val ai=AesLook(AesStyle.FIRERED.wireId,.65f,.25f)
        val original=ColorLayer(aes=ai,rawDevelop=RawDevelopMode.CAMERA_REFERENCE,adjust=Adjust(brightness=.3f))
        val look=ColorLayer(ColorSource.CUBE,cubePath="sun.cube",aes=AesLook(AesStyle.STEP.wireId))
        val result=original.withLook47(look)
        assertEquals(original.copy(source=ColorSource.CUBE,cubePath="sun.cube"),result)
        assertNull(result.onlyLook47().aes)
    }
}
