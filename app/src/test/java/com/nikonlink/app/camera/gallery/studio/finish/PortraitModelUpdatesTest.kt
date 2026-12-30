package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.studio.finish.PortraitModelUpdates.Local
import com.nikonlink.app.camera.gallery.studio.finish.PortraitModelUpdates.Pin
import com.nikonlink.app.camera.gallery.studio.finish.PortraitModelUpdates.Upstream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE, sdk=[34], application=android.app.Application::class)
class PortraitModelUpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root
    private val file get() = File(root,"textured.onnx")
    private fun sha(v:String) = VerifiedModelFile.digest(v.byteInputStream())
    private val pin = Pin("textured","face_textured_smooth",3,sha("new"), upgradesFrom=setOf(sha("old")))
    private val index = """{"id":"chocotan2026/pixelmaster","sha":"${"a".repeat(40)}","siblings":[
        {"rfilename":"models/retouch/face_textured_smooth.onnx","lfs":{"sha256":"${sha("unapproved")}"}}]}"""
    private var payload = "new"
    private val downloads = mutableListOf<String>()
    private fun store(listing:String=index, pins:List<Pin> = listOf(pin)) =
        PortraitModelUpdates(root,pins) { url, consume ->
            if(url.contains("/api/")) consume(listing.byteInputStream())
            else { downloads += url; consume(payload.byteInputStream()) }
        }

    @Test fun actualUpstreamSnapshotHasFiveChangedAndOneIdentical() = runBlocking {
        val listing = javaClass.getResourceAsStream("/pixelmaster-six-6c78ad9.json")!!.bufferedReader().use{it.readText()}
        val catalog = PortraitModelUpdates.approved()
        val s = store(listing,catalog)
        val report=s.checkUpdates()
        assertNull(report.checkError)
        assertEquals(5,report.items.count{it.upstream==Upstream.CHANGED})
        assertEquals("neutral_gray",report.items.single{it.upstream==Upstream.SAME}.id)
        assertEquals(6,report.items.count{it.local==Local.MISSING})
        assertTrue(s.updateCompatible(report).applied.isEmpty())
        assertTrue(downloads.isEmpty())
    }

    @Test fun availableOnlyAfterExplicitCompatibilityAndFileValidation() = runBlocking {
        file.writeText("old")
        val s=store()
        val report=s.checkUpdates()
        assertEquals(3L,report.bytes)
        assertEquals(Upstream.CHANGED,report.items.single().upstream)
        val result=s.updateCompatible(report)
        assertEquals(listOf(pin.source),downloads)
        assertEquals(listOf("textured"),result.applied)
        assertTrue(result.failures.isEmpty())
        assertEquals("old",File(root,"retained/textured-${sha("old")}.onnx").readText())
        assertEquals("new",file.readText())
        assertEquals(Local.CURRENT,s.checkUpdates().items.single().local)
        assertTrue(s.updateCompatible(report).failures.isNotEmpty())
        assertEquals(1,downloads.size)
    }

    @Test fun missingNeedsExplicitSelectionAndUnknownStaysUntouched() = runBlocking {
        val s=store()
        val report=s.checkUpdates()
        assertTrue(s.updateCompatible(report).applied.isEmpty())
        assertTrue(downloads.isEmpty())
        assertEquals(listOf("textured"),s.installMissing(report,setOf("textured")).applied)
        file.writeText("xyz")
        val unknown=s.checkUpdates()
        assertEquals(Local.UNRECOGNIZED,unknown.items.single().local)
        assertTrue(s.updateCompatible(unknown).applied.isEmpty())
        assertTrue(s.installMissing(report,setOf("textured")).failures.isNotEmpty())
        assertEquals("xyz",file.readText())
    }

    @Test fun badHashTruncationAndExcessKeepOldAndDiscardStaging() = runBlocking {
        val s=store()
        file.writeText("old")
        for(bad in listOf("bad","ne","new!")) {
            payload=bad
            assertTrue(s.updateCompatible(s.checkUpdates()).failures.isNotEmpty())
            assertEquals("old",file.readText())
            assertEquals(listOf(file),root.listFiles()!!.toList())
        }
    }

    @Test fun oldReportCannotUndoDeleteDuringDownload() = runBlocking {
        val s=store()
        file.writeText("old")
        val report=s.checkUpdates()
        val result=s.updateCompatible(report){_,_,_ ->
            PortraitHost.withModelMutation12 { file.delete();PortraitHost.modelFilesChanged() }
        }
        assertTrue(result.failures.isNotEmpty())
        assertFalse(file.exists())
    }

    @Test fun cancelledDownloadDoesNotPublish() = runBlocking {
        file.writeText("old")
        val s=store()
        try {
            s.updateCompatible(s.checkUpdates()){_,_,_->throw CancellationException()}
            fail()
        } catch (_:CancellationException) {}
        assertEquals(listOf(file),root.listFiles()!!.toList())
        assertEquals("old",file.readText())
    }

    @Test fun releaseCheckErrorsAreNotReportedAsCurrent() = runBlocking {
        file.writeText("new")
        val offline=PortraitModelUpdates(root,listOf(pin)){_,_->throw IOException("offline")}
        for(s in listOf(offline,store(index.replace("pixelmaster","other")),store("x".repeat(1048577)),store("{"))) {
            val r=s.checkUpdates()
            assertNotNull(r.checkError)
            assertEquals(Local.CURRENT,r.items.single().local)
            assertEquals(Upstream.UNAVAILABLE,r.items.single().upstream)
        }
    }

    @Test fun sameSizeConcurrentInstallCannotBeOverwritten() = runBlocking {
        val s=store()
        file.writeText("old")
        val result=s.updateCompatible(s.checkUpdates()){_,_,_ ->
            PortraitHost.withModelMutation12 { file.writeText("xyz"); PortraitHost.modelFilesChanged() }
        }
        assertTrue(result.failures.isNotEmpty())
        assertEquals("xyz",file.readText())
    }
}
