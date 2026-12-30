package com.nikonlink.app.camera.gallery
import com.nikonlink.app.camera.gallery.studio.finish.*
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class Receipt188Test {
    private val manager = spyk(mockk<TransferManager>())
    private fun read(n:String="123",parent:Int=17,jpeg:Boolean=false):CameraFile {
        val h=if(jpeg)21 else 22
        val type=if(jpeg)0x3801 else 0xb103
        val buf=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(65537).putShort(type.toShort()).putShort(0).putInt(16384)
        buf.position(38);buf.putInt(parent);buf.position(52)
        for(s in listOf("DSC_0001."+(if(jpeg)"JPG" else "NEF"),"20240229T125959.$n")){
            buf.put((s.length+1).toByte());buf.put(s.toByteArray(Charsets.UTF_16LE));buf.putShort(0)
        }
        return manager.javaClass.getDeclaredMethod("parseObjectInfo",Int::class.javaPrimitiveType,ByteArray::class.java)
            .apply{isAccessible=true}.invoke(manager,h,buf.array().copyOf(buf.position())) as CameraFile
    }
    private fun make(file:CameraFile,seen:Set<String> =emptySet())=planCameraIntake(
        CameraIntakeOrigin.CAPTURE,listOf(file),true,true,AutoOutput.Mode.JPEG,FinishRecipe(),"DCIM","usb:same",seen)
        .outputs[file.handle]?.copy(usbSession45=7,captureEpoch=1)
    @Test fun sameCameraSameSecondSameLengthNewExposure(){
        val a=read();val b=read("124")
        assertEquals(a.captureTimeMillis,b.captureTimeMillis)
        assertTrue(conflictingCapture159(a,b))
        val ka=checkNotNull(make(a));val kb=checkNotNull(make(b))
        val seen=setOf(checkNotNull(ka.captureReceipt))
        val hit=make(b,seen)!=null
        println("SAME188 stampDiff=true legacyEqual="+(fileFingerprint(a)==fileFingerprint(b))+
            " queueDistinct="+(captureQueueKey46(a,ka)!=captureQueueKey46(b,kb))+
            " secondAdmitted="+hit+" firstReplay="+(make(a,seen)!=null))
        assertTrue(hit);assertNull(make(a,seen))
        assertNotEquals(captureQueueKey46(a,ka),captureQueueKey46(b,kb))
        assertNotEquals(ka.sourceReceipt("same"),kb.sourceReceipt("same"))
        assertNull(ka.rebindUsbIntake45(8,2,captureFile(b,"usb:same")))
        assertNotNull(ka.rebindUsbIntake45(8,2,captureFile(a,"usb:same")))
    }
    @Test fun sameCameraSameSecondDifferentFolder(){
        val a=read();val b=read(parent=18)
        assertNotEquals(make(a)?.captureReceipt,make(b)?.captureReceipt)
    }
    @Test fun bothMustNotJoinTheWrongOldCapture(){
        fun pair(n:String):String?{
            val batch=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(read(n),read(n,jpeg=true)),true,true,
                AutoOutput.Mode.BOTH,FinishRecipe(),"DCIM","usb:same",delivery=AutoDelivery11.BOTH)
            val group=checkNotNull(batch.outputs[21]?.pairedDeliveryGroup)
            assertEquals(group,batch.outputs[22]?.pairedDeliveryGroup)
            return group
        }
        assertNotEquals(pair("123"),pair("124"))
    }
    @Test fun oldWeakMetadataRetainsDedupe() {
        val a=read();val lost=a.copy(captureProof158=null)
        val weak=checkNotNull(make(lost)?.captureReceipt)
        assertNull(make(a,setOf(weak)))
        assertEquals(fileFingerprint(lost),fileFingerprint(a))
        assertNull(captureFile(a,null).durableKey)
        assertEquals(make(a)?.captureReceipt,make(read("1230"))?.captureReceipt)
    }
    @Test fun oldConfirmedJpegKeepsItsPairForTheRemainingNef(){
        val both=listOf(read(),read(jpeg=true))
        val old=both.map{it.copy(captureProof158=null)}
        fun batch(items:List<CameraFile>, seen:Set<String>)=planCameraIntake(
            CameraIntakeOrigin.CAPTURE,items,true,true,AutoOutput.Mode.BOTH,FinishRecipe(),"DCIM",
            "usb:same",seen,delivery=AutoDelivery11.BOTH)
        val before=checkNotNull(batch(old,emptySet()).outputs[21])
        val now=batch(both,setOf(checkNotNull(before.captureReceipt)))
        assertEquals(listOf(22),now.files.map{it.handle})
        assertNotNull(before.pairedDeliveryGroup)
        assertEquals(before.pairedDeliveryGroup,now.outputs[22]?.pairedDeliveryGroup)
    }
}
