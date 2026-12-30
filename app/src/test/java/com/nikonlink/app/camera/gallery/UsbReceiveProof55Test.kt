package com.nikonlink.app.camera.gallery

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class UsbReceiveProof55Test {
    private val body=UsbBody47(21,"1".repeat(64))
    private val bytes=ByteArray(65_539){it.toByte()}
    private val sha=rawDigest47(MessageDigest.getInstance("SHA-256").digest(bytes))
    private val raw=CameraFile(83,"IMPORT.NEF",bytes.size.toLong(),0x3800,1,CameraFileFormat.RAW,1547L)
    private val stamp=UsbOriginalHints55.Generation(body,12L,16L,0L)

    private fun tap(f:CameraFile=raw,offset:Long=0L,preview:Boolean=false,bodyAfter:UsbBody47?=body,
                    after:(UsbReceiveProof55)->Unit={}):UsbReceiveProof55 {
        val proof=UsbReceiveProof55(body,f)
        val dst=ByteArrayOutputStream()
        val out=proof.attach(dst,offset,preview,bodyAfter)
        out.write(bytes[0].toInt())
        out.write(bytes,1,7)
        out.write(bytes,8,bytes.size-8)
        after(proof)
        dst.close()
        proof.closed(dst.size().toLong())
        assertArrayEquals(bytes,dst.toByteArray())
        return proof
    }

    @Test fun streamedJpegAndNefHashesMatchExactlyOnce55(){
        val jpeg=raw.copy(fileName="IMPORT.JPG",format=CameraFileFormat.JPEG)
        for(file in listOf(jpeg,raw)){
            val proof=tap(file)
            assertEquals(sha,proof.take(body,file){})
            assertNull(proof.take(body,file){})
        }
    }
    @Test fun noReceiptAfterIncompleteResumeLossOrCancellation55(){
        assertNull(tap(offset=1).take(body,raw){})
        assertNull(tap(preview=true).take(body,raw){})
        assertNull(tap(bodyAfter=null).take(body,raw){})
        assertNull(tap().take(body.copy(session=22),raw){})
        assertNull(tap().take(body.copy(digest="0".repeat(64)),raw){})
        assertNull(tap().take(body,raw.copy(storageId=2)){})
        assertNull(tap().take(body,raw.copy(captureTimeMillis=1550L)){})
        assertNull(tap{it.discard()}.take(body,raw){})
        val proof=tap()
        assertThrows(CancellationException::class.java){proof.take(body,raw){throw CancellationException()}}
        assertNull(proof.take(body,raw){})
        for(length in listOf(bytes.size-1,bytes.size+1)){
            val changed=raw.copy(size=length.toLong())
            assertNull(tap(changed).take(body,changed){})
        }
    }
    @Test fun truncatedChunkCannotMakeAProofAfterSuccessfulRetry55(){
        val p=UsbReceiveProof55(body,raw)
        val dst=ByteArrayOutputStream()
        val sink=p.attach(dst,0L,false,body)
        sink.write(bytes,0,500)
        p.discard()
        dst.reset()
        sink.write(bytes)
        assertArrayEquals(bytes,dst.toByteArray())
        p.closed(raw.size)
        assertNull(p.take(body,raw){})
        val q=UsbReceiveProof55(body,raw)
        val failure=object:OutputStream(){ override fun write(b:Int){throw IOException()} }
        val broken=q.attach(failure,0L,false,body)
        assertThrows(IOException::class.java){broken.write(bytes)}
        q.closed(raw.size)
        assertNull(q.take(body,raw){})
    }
    @Test fun onlyFreshSameBodyCameraDigestCanSuggestALocalRow55(){
        val recent=UsbOriginalHints55()
        val path="content://media/external/file/56"
        recent.remember(stamp,stamp.copy(event=1),raw,sha,path)
        recent.remember(stamp,stamp,raw,null,path)
        assertNull(recent.matching(stamp,raw,sha))
        recent.remember(stamp,stamp,raw,sha,path)
        assertEquals(path,recent.matching(stamp,raw,sha))
        assertNull(recent.matching(stamp,raw,"b".repeat(64)))
        assertNull(recent.matching(stamp,raw.copy(handle=10),sha))
        assertNull(recent.matching(stamp,raw.copy(captureTimeMillis=1551),sha))
        assertNull(recent.matching(stamp,raw.copy(storageId=2),sha))
        for(stale in listOf(null,stamp.copy(event=3L),stamp.copy(camera=112),stamp.copy(mode=18),
            stamp.copy(usb=body.copy(session=88)),stamp.copy(usb=body.copy(digest="2".repeat(64)))))
            assertNull(recent.matching(stale,raw,sha))
        repeat(256) {recent.remember(stamp,stamp,raw.copy(handle=101+it),sha,path)}
        assertNull(recent.matching(stamp,raw,sha))
    }
}
