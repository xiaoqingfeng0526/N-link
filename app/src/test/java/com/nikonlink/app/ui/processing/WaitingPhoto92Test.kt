package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WaitingPhoto92Test {
    @get:Rule val temporary = TemporaryFolder()
    private val ticket = FinishItem47("t1", "s1", "1.jpg", true, "running", "渲染图像", 75, 300)
    private val key = "a".repeat(64)
    private val sha = "0".repeat(64)

    @Test fun onlyLiveStatesMoveAndOnlyRecoverableRowsOfferRetry() {
        for (state in listOf("loading", "queued", "running")) {
            val v = waitingStatus92(state,ticket,"旧错误")
            assertTrue(v.busy)
            assertFalse(v.retry)
            assertFalse(v.note.contains("旧错误"))
            if (state != "running") assertFalse(v.title.contains("%"))
        }
        for (state in listOf("failed","cancelled","blocked_base","blocked_pair","waiting_pair","done","stale","")) {
            val v = waitingStatus92(state,ticket,null)
            assertFalse(v.busy)
            assertFalse(v.title.contains("%"))
            assertEquals(state in listOf("failed","blocked_base"),v.retry)
        }
    }

    @Test fun progressIsPhaseScopedAndNeverUnlocksTheEditor() {
        assertEquals("渲染图像 25%",waitingStatus92("running",ticket,null).title)
        val hundred = waitingStatus92("running",ticket.copy(completed=300),null)
        assertEquals("渲染图像 100%",hundred.title)
        assertTrue(hundred.busy)
        assertEquals("正在出片",waitingStatus92("running",ticket.copy(state="failed"),null).title)
        assertEquals("正在出片",waitingStatus92("running",null,null).title)
        assertEquals("渲染图像",waitingStatus92("running",ticket.copy(completed=301),null).title)
        assertEquals("渲染图像",waitingStatus92("running",ticket.copy(completed=-1),null).title)
        assertFalse(waitingStatus92("running",ticket.copy(total=0),null).title.contains("%"))
    }

    @Test fun failureAndPauseHaveSafeExplanations() {
        assertEquals("缺少资源",waitingStatus92("blocked_base",ticket," 缺少资源 ").note)
        assertTrue(waitingStatus92("failed",null,"  ").note.isNotBlank())
        assertTrue(waitingStatus92("failed",null,"x".repeat(512)).note.length<=180)
        assertFalse(waitingStatus92("cancelled",ticket,"已过期原因").note.contains("过期"))
    }

    @Test fun noUpscaleAndNoFullSizeOnLargeOrRotatedInput() {
        assertEquals(768 to 512,waitingSize92(6000,4000))
        assertEquals(512 to 768,waitingSize92(5504,8256))
        assertEquals(768 to 1,waitingSize92(65535,1))
        assertEquals(1 to 768,waitingSize92(1,65535))
        assertEquals(48 to 32,waitingSize92(48,32))
        assertEquals(1 to 1,waitingSize92(1,1))
        assertThrows(IllegalArgumentException::class.java){waitingSize92(0,100)}
        assertThrows(IllegalArgumentException::class.java){waitingSize92(Int.MAX_VALUE, -1)}
        for (w in listOf(512,5504,8000,8256,8280,12000,65535)) for(h in listOf(4021,1024,3000,3072,4040,5520,1)) {
            val size=waitingSize92(w,h)
            assertTrue(size.first in 1..768 && size.second in 1..768)
            assertEquals(size.second to size.first,waitingSize92(h,w))
        }
    }

    private fun record(dir:File, name:String, n:Long, id:String=key, magic:Int=0x4e4c3133) {
        DataOutputStream(File(dir,"source-v1").outputStream()).use { o ->
            o.writeInt(magic); o.writeUTF(id); o.writeUTF(sha); o.writeLong(n); o.writeUTF(name)
            o.writeBoolean(false);o.writeUTF("");o.writeLong(100L)
            o.writeInt(2);o.writeBytes("{}");o.writeUTF("LEGACY");o.writeUTF("")
        }
    }

    @Test fun journalFilesMustMatchTheirRecordAndRole() {
        val cache=temporary.newFolder("cache")
        val home=temporary.newFolder("no_backup")
        val dir=File(home,"capture-source-v11/$key").apply { mkdirs() }
        val jpeg=File(dir,"origin.jpg").apply{writeBytes(byteArrayOf(1,2))}
        val nef=File(dir,"origin.nef").apply{writeBytes(byteArrayOf(1,2))}
        assertFalse(waitingFile92(cache,home,jpeg))
        record(dir,"a.JPG",2)
        assertTrue(waitingFile92(cache,home,jpeg))
        assertFalse(waitingFile92(cache,home,nef))
        record(dir,"a.NEF",2)
        assertTrue(waitingFile92(cache,home,nef))
        assertFalse(waitingFile92(cache,home,jpeg))
        record(dir,"a.NEF",1)
        assertFalse(waitingFile92(cache,home,nef))
        record(dir,"a.NEF",2,id=sha)
        assertFalse(waitingFile92(cache,home,nef))
        record(dir,"IMG.tif",2)
        assertFalse(waitingFile92(cache,home,jpeg))
        record(dir,"../a.JPG",2)
        assertFalse(waitingFile92(cache,home,jpeg))
        record(dir,"a.NEF",2,magic=0x4e4c3134)
        assertFalse(waitingFile92(cache,home,nef))
        File(dir,"source-v1").writeBytes(byteArrayOf(1,2))
        assertFalse(waitingFile92(cache,home,nef))
    }

    @Test fun studioCacheRejectsForeignFilesAndParentTraversal() {
        val cache=temporary.newFolder("cache")
        val home=temporary.newFolder("no_backup")
        val dir=File(cache,"studio-source").apply {mkdir()}
        val valid=File(dir,"camera-v47-$key-$sha.jpg").apply { writeText("test") }
        assertTrue(waitingFile92(cache,home,valid))
        assertTrue(waitingFile92(cache,home,File(dir,"unpaired47-$key.nef").apply {writeText("x")}))
        assertFalse(waitingFile92(cache,home,File(dir,"camera-v47-$key-$sha.nef").apply {writeText("x")}))
        assertFalse(waitingFile92(cache,home,File(dir,"read47-$key.part").apply {writeText("x")}))
        assertFalse(waitingFile92(cache,home,File(dir,"../studio-source/"+valid.name)))
        assertFalse(waitingFile92(cache,home,File(home,valid.name).apply {writeText("x")}))
        assertFalse(waitingFile92(cache,home,File(dir,"origin.jpg").apply {writeText("x")}))
        valid.writeText("")
        assertFalse(waitingFile92(cache,home,valid))
    }

    @Test fun expectedNameIsInsufficientForADirectoryOrBrokenSource() {
        val cache=temporary.newFolder("cache")
        val home=temporary.newFolder("no_backup")
        val dir=File(cache,"studio-source").apply {mkdir()}
        val outside=File(home,"private.jpg").apply {writeText("x")}
        val link=File(dir,"unpaired47-$sha.jpg")
        assertFalse(waitingFile92(cache,home,link))
        assertTrue(link.mkdir())
        assertFalse(waitingFile92(cache,home,link))
        assertTrue(link.delete())
        // On Windows creating symlinks requires special privileges. The negative directory cases above run everywhere.
        if (File.separatorChar == '/') {
            Files.createSymbolicLink(link.toPath(),outside.toPath())
            try { assertFalse(waitingFile92(cache,home,link)) }
            finally { Files.deleteIfExists(link.toPath()) }
        }
        assertEquals("x",outside.readText())
    }
}
