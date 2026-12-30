package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class CaptureGuard170Test {
    private val sourceBytes = ByteArray(280011) { (it * 31).toByte() }
    private val receipt = "aa".repeat(32)
    private val group = "cc".repeat(32)
    private val frozen = """{"version":1}"""
    private val hash = CaptureVersions11.hash(frozen)
    private val q = CaptureVersions11.id(receipt, hash, true)

    private fun fixture(
        delivery: AutoDelivery11 = AutoDelivery11.QUICK, pair: String? = null,
        suffix: String = "JPG", test: (CaptureSourceJournal11, CaptureSourceJournal11.Entry) -> Unit
    ) {
        val temp = Files.createTempDirectory("capture-guard170").toFile()
        try {
            val input = File(temp, "A.$suffix").apply { writeBytes(sourceBytes) }
            val journal = CaptureSourceJournal11(File(temp, CaptureSourceJournal11.DIRECTORY))
            val entry = journal.prepare(input,input.name,frozen,false,null,1L,{receipt},{},delivery,pair)
            test(journal, entry)
            assertArrayEquals(sourceBytes, input.readBytes())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun admissionMayPrecedeAcknowledgementAndForeignImportsStayOut() = fixture { j, e ->
        assertFalse(j.admitted49(e))
        checkNotNull(j.guard170(e.source, q) {})()
        j.acknowledge(e)
        checkNotNull(j.guard170(e.source, q) {})()
        val outside = File(e.dir.parentFile!!.parentFile!!,"A.JPG")
        assertNull(j.guard170(outside, q) { fail("unmanaged source") })
        assertTrue(runCatching { j.guard170(e.source,CaptureVersions11.id(group,hash,true)){} }.isFailure)
        assertTrue(runCatching { j.guard170(e.source,CaptureVersions11.id(receipt,group,true)){} }.isFailure)
    }

    @Test fun sameLengthSameMtimeInPlaceIsRejectedTwice() = fixture { j, e ->
        val after = checkNotNull(j.guard170(e.source, q) {})
        val time = e.source.lastModified()
        RandomAccessFile(e.source, "rw").use {
            it.seek(131071L)
            it.write(7)
            it.fd.sync()
        }
        assertTrue(e.source.setLastModified(time))
        assertEquals(time,e.source.lastModified())
        assertEquals(e.bytes,e.source.length())
        assertTrue(runCatching { after() }.isFailure)
        assertTrue(runCatching { j.guard170(e.source,q){} }.isFailure)
        e.source.writeBytes(sourceBytes)
        checkNotNull(j.guard170(e.source,q){})()
    }

    @Test fun replacementOfPairedNefBeforePublishIsRejected() =
        fixture(AutoDelivery11.FULL,group,"NEF") { j,e ->
            val full = CaptureVersions11.id(group,hash,false,true)
            val fallbackQuick = CaptureVersions11.id(group,hash,true)
            checkNotNull(j.guard170(e.source,fallbackQuick){})()
            val after = checkNotNull(j.guard170(e.source,full){})
            val temp = File(e.dir,"new").apply { writeBytes(sourceBytes.reversedArray()) }
            assertTrue(temp.setLastModified(e.source.lastModified()))
            Files.move(temp.toPath(),e.source.toPath(),StandardCopyOption.REPLACE_EXISTING)
            assertTrue(runCatching { after() }.isFailure)
            assertTrue(runCatching { j.guard170(e.source,full){} }.isFailure)
        }

    @Test fun legacyAndUnpairedFullStillWork() {
        fixture(AutoDelivery11.LEGACY) { j,e ->
            for (prefix in listOf("auto:bytes:", "auto:png129:bytes:", "auto:held154:bytes:"))
                checkNotNull(j.guard170(e.source,prefix+receipt){})()
            assertTrue(runCatching { j.guard170(e.source,"auto:bytes:"+group){} }.isFailure)
        }
        fixture(AutoDelivery11.BOTH, suffix="NEF") { j,e ->
            checkNotNull(j.guard170(e.source,CaptureVersions11.id(receipt,hash,false)){})()
            checkNotNull(j.guard170(e.source,q){})()
        }
    }

    @Test fun missingReceiptDoesNotBecomeAnUnmanagedFile() = fixture { j,e ->
        val after = checkNotNull(j.guard170(e.source,q){})
        assertTrue(File(e.dir,"source-v1").delete())
        assertTrue(runCatching { after() }.isFailure)
        assertTrue(runCatching { j.guard170(e.source,q){} }.isFailure)
    }

    @Test fun cancellationAlwaysPropagates() = fixture { j,e ->
        var checks=0
        val initial = runCatching { j.guard170(e.source,q){ if(++checks==3)throw CancellationException() } }
        assertTrue(initial.exceptionOrNull() is CancellationException)
        var cancelled=false
        val after=checkNotNull(j.guard170(e.source,q){ if(cancelled)throw CancellationException() })
        cancelled=true
        assertTrue(runCatching { after() }.exceptionOrNull() is CancellationException)
        checkNotNull(j.guard170(e.source,q){})()
    }
}
