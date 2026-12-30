package com.nikonlink.app.camera.gallery
import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File

class Journal162Test {
    @get:Rule val temp=TemporaryFolder()
    @Test fun completeProofSurvivesRestartAndRejectsDamage(){
        val bytes=ByteArray(129){it.toByte()}
        val jpeg=CameraFile(100,"ONE.jpg",129L,0x3801,2,CameraFileFormat.JPEG,1734000000000L,
            captureProof158="77:20241212T120000.1")
        val body=UsbBody47(19,rawHash47("A"))
        val stage=checkNotNull(CameraJpeg49.confirmed(body,body,jpeg,jpeg,jpeg.fileName,129))
        assertNull(CameraJpeg49.confirmed(body,body,jpeg,jpeg.copy(captureProof158="78:20241212T120000.1"),jpeg.fileName,129))
        fun journal()=CaptureSourceJournal11(File(temp.root,"inbox"))
        val e=journal().prepare(File(temp.root,jpeg.fileName).apply{writeBytes(bytes)},jpeg.fileName,
            """{"v":1}""",false,null,0L,{rawHash47(it)},{},camera49=stage)
        assertEquals(RawSource47(body.digest,jpeg,e.sha),CameraJpeg49.recover(journal().pending().single()))
        val f=File(e.dir,CameraJpeg49.NAME)
        f.writeBytes(f.readBytes().apply{this[lastIndex]++})
        assertNull(CameraJpeg49.recover(e))
        assertArrayEquals(bytes,e.source.readBytes())
    }

    @Test fun oldAndNewTrailerFailuresDoNotModifyTheSource(){
        val bytes=ByteArray(129){it.toByte()}
        val f=CameraFile(100,"ONE.jpg",129L,0x3801,2,CameraFileFormat.JPEG,1734000000000L)
        val body=UsbBody47(19,rawHash47("A"))
        fun make(key:String, photo:CameraFile): CaptureSourceJournal11.Entry {
            val camera=checkNotNull(CameraJpeg49.confirmed(body,body,photo,photo,photo.fileName,129))
            return CaptureSourceJournal11(File(temp.root,"case-"+key)).prepare(
                File(temp.root,photo.fileName).apply{writeBytes(bytes)},photo.fileName,
                """{"v":1}""",false,null,0L,{rawHash47(it)},{},camera49=camera)
        }
        val old=make("legacy",f)
        val check=rawHash47("usb49:"+old.receipt+":"+old.sha+":"+body.digest+":"+f.handle+":"+
            f.storageId+":"+f.formatCode+":"+f.size+":"+f.captureTimeMillis+":"+f.fileName)
        val legacy=java.io.ByteArrayOutputStream().apply {
            java.io.DataOutputStream(this).use { h->
                h.writeUTF(body.digest);h.writeInt(f.handle);h.writeInt(f.storageId);h.writeInt(f.formatCode)
                h.writeLong(checkNotNull(f.captureTimeMillis));h.writeUTF(check)
            }
        }.toByteArray()
        assertArrayEquals(legacy,File(old.dir,CameraJpeg49.NAME).readBytes())
        assertEquals(RawSource47(body.digest,f,old.sha),CameraJpeg49.recover(old))
        val with=f.copy(captureProof158="77:20241212T120000.1")
        val strong=make("strong",with)
        val proof=File(strong.dir,CameraJpeg49.NAME).readBytes()
        assertEquals(RawSource47(body.digest,with,strong.sha),CameraJpeg49.recover(strong))
        val variants=listOf(legacy+byteArrayOf(0),legacy+byteArrayOf(0,0),legacy.copyOf(legacy.size-1),
            proof+byteArrayOf(1),proof.copyOf(legacy.size),proof.copyOf(legacy.size+1),proof.copyOf(proof.size-1))
        for((i,bad) in variants.withIndex()){
            val baseline=if(i<3)old else strong
            val sim=File(temp.root,"corrupt-$i").apply{mkdirs()}
            File(sim,CameraJpeg49.NAME).writeBytes(bad)
            assertNull(CameraJpeg49.recover(baseline.copy(dir=sim)))
            assertArrayEquals(bytes,baseline.source.readBytes())
        }
        assertArrayEquals(legacy,File(old.dir,CameraJpeg49.NAME).readBytes())
        assertArrayEquals(proof,File(strong.dir,CameraJpeg49.NAME).readBytes())
    }
}
