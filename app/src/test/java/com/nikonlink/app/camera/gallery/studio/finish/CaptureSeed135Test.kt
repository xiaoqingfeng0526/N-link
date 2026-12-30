package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class CaptureSeed135Test {
    private fun proof(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(""){"%02x".format(it.toInt() and 255)}

    private fun withCapture(run:(CaptureSourceJournal11,CaptureSourceJournal11.Entry,File)->Unit) {
        val root=Files.createTempDirectory("capture-seed135").toFile()
        try{
            val original=File(root,"a.nef").apply{writeBytes(ByteArray(270_000){(it*19).toByte()})}
            val camera=CaptureSourceJournal11(File(root,CaptureSourceJournal11.DIRECTORY))
            val entry=camera.prepare(original,"raw.nef","{}",false,null,1L,{it},{})
            run(camera,entry,original)
            assertEquals(entry.sha,proof(original.readBytes()))
        }finally{root.deleteRecursively()}
    }

    @Test fun onlyVerifiedJournalOriginIsEligible()=withCapture{journal,entry,original->
        assertNull(journal.pinSeed135(original,entry.sha))
        assertNull(journal.pinSeed135(entry.source,"0".repeat(64)))
        val proof=journal.pinSeed135(entry.source,entry.sha)
        if(Files.readAttributes(entry.source.toPath(),BasicFileAttributes::class.java).fileKey()==null){
            assertNull(proof)
        }else{
            assertNotNull(proof)
            assertTrue(proof!!.matches(entry.sha))
            assertFalse(proof.matches(null))
            assertFalse(proof.matches("1".repeat(64)))
            assertTrue(proof.matches(this.proof(entry.source.readBytes())))
        }
        File(entry.dir,"source-v1").writeBytes(byteArrayOf(1))
        assertFalse(proof?.matches(entry.sha)==true)
        assertNull(journal.pinSeed135(entry.source,entry.sha))
    }

    @Test fun sameSizeDamageAndAtomicRepairInvalidateOldSeal()=withCapture{journal,entry,original->
        val old=journal.pinSeed135(entry.source,entry.sha)
        val replacement=File(original.parentFile,"replacement")
        replacement.writeBytes(original.readBytes().apply{this[0]=1})
        val damage=proof(replacement.readBytes())
        replacement.setLastModified(entry.source.lastModified())
        Files.move(replacement.toPath(),entry.source.toPath(),StandardCopyOption.REPLACE_EXISTING)
        assertFalse(old?.matches(entry.sha)==true)
        assertFalse(old?.matches(damage)==true)
        assertNull(journal.pinSeed135(entry.source,damage))
        val repaired=journal.prepare(original,"raw.nef","{}",false,null,2L,{it},{})
        assertTrue(journal.verify(repaired) {})
        if(old!=null){
            assertFalse(old.matches(repaired.sha))
            assertTrue(checkNotNull(journal.pinSeed135(repaired.source,repaired.sha)).matches(entry.sha))
        }
    }
}
