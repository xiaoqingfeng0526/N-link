package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SerialP6Ticket26Test {
    @get:Rule val dir=TemporaryFolder()
    private val uri get()=Uri.fromFile(File(dir.root,"source.nef"))
    private val sha="7".repeat(64)
    private var decodes=0

    private fun prepare(id:String=sha,src:Uri=uri):NikonRaw.FullGraphP6 {
        decodes++
        val spool=dir.newFile("owned-$decodes.ppm")
        spool.outputStream().use { it.write("P6\n32 24\n65535\n".toByteArray()); it.write(ByteArray(32*24*6)) }
        val info=NikonRaw.Info(32,24,0,14,0L,DoubleArray(4),null)
        return NikonRaw.FullGraphP6(src,id,spool,info,RawSpool09.verify(spool,32,24,100_000_000L))
    }

    @Test fun retryReusesOneVerifiedSensorAndCloseReclaimsIt(){
        val trace=ExportPerf.Trace("F")
        val owner=NikonRaw.SerialP6(uri,sha){ prepare() }
        val path=ExportPerf.record(trace){
            owner.use {
                val first=it.borrow{}
                val retry=it.borrow{}
                assertSame(first,retry)
                assertTrue(retry.file.isFile)
                retry.file
            }
        }
        assertEquals(1,decodes)
        assertEquals(1L,trace.value("raw26SerialP6Created"))
        assertEquals(1L,trace.value("raw26SerialP6Reused"))
        assertFalse(path.exists())
        owner.close()
        assertTrue(runCatching { owner.borrow{} }.exceptionOrNull() is IllegalStateException)
        assertEquals(1,decodes)
    }

    @Test fun idleFallbackDoesNotDecodeAndCancellationAfterDecodeReclaimsSpool(){
        NikonRaw.SerialP6(uri,sha){ prepare() }.close()
        assertEquals(0,decodes)
        val failure=runCatching {
            NikonRaw.SerialP6(uri,sha){ prepare() }.use { owner ->
                owner.borrow { if(decodes>0) throw CancellationException("stopped") }
            }
        }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        assertEquals(1,decodes)
        assertFalse(File(dir.root,"owned-1.ppm").exists())
    }

    @Test fun mismatchedUriOrDigestIsNeverBorrowed(){
        for(badUri in listOf(true,false)){
            val failure=runCatching {
                NikonRaw.SerialP6(uri,sha){
                    if(badUri) prepare(src=Uri.fromFile(File(dir.root,"another.nef")))
                    else prepare("8".repeat(64))
                }.use { it.borrow{} }
            }
            assertTrue(failure.exceptionOrNull() is IllegalStateException)
            assertFalse(File(dir.root,"owned-$decodes.ppm").exists())
        }
        assertEquals(2,decodes)
    }

    @Test fun truncatedSpoolFailsBeforeRetryAndIsNotSilentlyReplaced(){
        NikonRaw.SerialP6(uri,sha){ prepare() }.use { owner ->
            val p=owner.borrow{}
            p.file.writeBytes(ByteArray(16))
            assertTrue(runCatching { owner.borrow{} }.exceptionOrNull() is IllegalStateException)
            assertEquals(1,decodes)
        }
        assertFalse(File(dir.root,"owned-1.ppm").exists())
    }
}
