package com.nikonlink.app.camera.gallery
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.*
import io.mockk.mockk
import io.mockk.spyk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class Pair189Test{
    @get:Rule val tmp=TemporaryFolder()
    private val manager=spyk(mockk<TransferManager>())
    private fun file(jpeg:Boolean, date:String=".123",props:Boolean=true,folder:Int?=17):CameraFile{
        val h=if(jpeg)21 else 22
        val type=if(jpeg)0x3801 else 0xb103
        val n=if(jpeg)"DSC_0001.JPG" else "DSC_0001.NEF"
        val time="20240229T125959$date"
        val b=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        fun text(s:String){b.put((s.length+1).toByte());b.put(s.toByteArray(Charsets.UTF_16LE));b.putShort(0)}
        if(!props){
            b.putInt(65537).putShort(type.toShort()).putShort(0).putInt(4096)
            b.position(38);b.putInt(folder?:0);b.position(52)
            text(n);text(time)
            return TransferManager::class.java.getDeclaredMethod("parseObjectInfo",Int::class.javaPrimitiveType,ByteArray::class.java)
                .apply{isAccessible=true}.invoke(manager,h,b.array().copyOf(b.position())) as CameraFile
        }
        fun hdr(code:Int,t:Int){b.putInt(h).putShort(code.toShort()).putShort(t.toShort())}
        b.putInt(if(folder==null)5 else 6)
        hdr(MtpObjectProp.STORAGE_ID,MtpDataType.UINT32);b.putInt(65537)
        hdr(MtpObjectProp.OBJECT_FORMAT,MtpDataType.UINT16);b.putShort(type.toShort())
        hdr(MtpObjectProp.OBJECT_SIZE,MtpDataType.UINT32);b.putInt(4096)
        hdr(MtpObjectProp.OBJECT_FILE_NAME,MtpDataType.STRING);text(n)
        hdr(MtpObjectProp.DATE_CREATED,MtpDataType.STRING);text(time)
        if(folder!=null){hdr(MtpObjectProp.PARENT_OBJECT,MtpDataType.UINT32);b.putInt(folder)}
        val obj=MtpObjectPropListParser.parseUsb(b.array().copyOf(b.position()))!!.single()
        return TransferManager::class.java.getDeclaredMethod("cameraFileFromProps", MtpObjectProps::class.java)
            .apply{isAccessible=true}.invoke(manager,obj) as CameraFile
    }
    private fun batch(files:List<CameraFile>,seen:Set<String> =emptySet())=
        planCameraIntake(CameraIntakeOrigin.CAPTURE,files,true,true,AutoOutput.Mode.BOTH,FinishRecipe(),"DCIM","usb:same",seen,delivery=AutoDelivery11.BOTH).outputs
    private fun receipts(p:AutoOutput,file:CameraFile?=null)=buildSet{
        add(p.captureReceipt!!)
        p.legacyReceipt188?.let{add(it);add("188:$it")
            if(file!=null){
                val raw=file.captureProof158!!.removeSuffix("Z")
                val prefix="parent189:$it:"+raw.substringBefore('.')+":"+('.' in raw)
                add(java.security.MessageDigest.getInstance("SHA-256").digest(prefix.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)})
            }
        }
    }
    @Test fun metadataDrift(){
        val precise=file(true,props=false)
        val same=file(true)
        val reduced=file(true,"")
        val weak=file(true,folder=null)
        assertEquals(fileFingerprint(precise),fileFingerprint(same))
        assertEquals(fileFingerprint(precise),fileFingerprint(reduced))
        assertNotNull(reduced.captureProof158)
        val got=mutableListOf<Boolean>()
        for((a,b) in listOf(precise to same,precise to weak,weak to precise,precise to reduced,reduced to precise,precise to file(true,".124"),
            reduced to file(true,"",folder=18),precise to file(true,"",folder=18),
            reduced to file(true,".124",folder=18),file(true,".000") to precise)){
            val posted=batch(listOf(b),receipts(batch(listOf(a)).getValue(21),a)).isNotEmpty()
            println("META189 "+a.captureProof158+" -> "+b.captureProof158+" admitted="+posted)
            got+=posted
        }
        assertEquals(listOf(false,false,false,false,false,true,true,true,true,true),got)
    }
    @Test fun JPEGFirstDrift(){
        val first=batch(listOf(file(true,props=false),file(false,props=false))).getValue(21)
        val second=batch(listOf(file(true,folder=null),file(false)),receipts(first)).getValue(22)
        val j=CaptureSourceJournal11(tmp.newFolder())
        val blob=tmp.newFile().apply{writeBytes(ByteArray(4096){(it*7).toByte()})}
        fun commit(p:AutoOutput,name:String,style:String)=j.prepare(blob,name,style,false,"DCIM",9,p::sourceReceipt,{},p.delivery,p.pairedDeliveryGroup)
        val jpeg=commit(first,"DSC_0001.JPG","first-0.40")
        val raw=commit(second,"DSC_0001.NEF","second-0.05")
        println("PAIR189 samegroup="+(jpeg.pairedGroup==raw.pairedGroup)+" first="+jpeg.recipe+" raw="+raw.recipe)
        assertEquals(jpeg.recipe,raw.recipe)
        assertEquals(jpeg.pairedGroup,raw.pairedGroup)
    }

    @Test fun conflictingNefMustNotUseLegacyOrStrongPairOfAnEarlierJpeg(){
        val first=batch(listOf(file(true,props=false),file(false,props=false))).getValue(21)
        val other=batch(listOf(file(true,folder=null),file(false,".124")),receipts(first)).getValue(22)
        assertNull(other.pairedDeliveryGroup)
        assertEquals(AutoDelivery11.FULL,other.delivery)
    }

    @Test fun oldReceiptWithUnknownGranularityCannotProveAnotherExposureByGainingDigits(){
        fun old(file:CameraFile):Set<String>{
            val p=batch(listOf(file)).getValue(21)
            return receipts(p)+setOf("old189:"+p.legacyReceipt188,"old189:"+p.captureReceipt)
        }
        assertTrue(batch(listOf(file(true)),old(file(true,""))).isEmpty())
        assertTrue(batch(listOf(file(true,"")),old(file(true))).isEmpty())
        assertTrue(batch(listOf(file(true,".124")),old(file(true))).isNotEmpty())
        assertTrue(batch(listOf(file(true,folder=18)),old(file(true,""))).isNotEmpty())
    }
    @Test fun nefFirstDriftAndNoUnverifiedRecoveryAcrossCameras(){
        val first=batch(listOf(file(true),file(false))).getValue(22)
        val group=checkNotNull(first.pairedDeliveryGroup)
        val known=receipts(first)
        val paired=batch(listOf(file(true),file(false,folder=null)),known)
        assertEquals(listOf(21),paired.keys.toList())
        assertEquals(group,paired.getValue(21).pairedDeliveryGroup)
        val bothWeak=batch(listOf(file(true,folder=null),file(false,folder=null)),known)
        assertNull(bothWeak.getValue(21).pairedDeliveryGroup)
        val changed=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(file(true),file(false)),true,true,
            AutoOutput.Mode.BOTH,FinishRecipe(),"DCIM","usb:other",known,delivery=AutoDelivery11.BOTH).outputs
        assertEquals(2,changed.size)
        assertNotEquals(group,changed.getValue(21).pairedDeliveryGroup)
    }
}
