package com.nikonlink.app.camera.gallery

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StudioSource47Test {
    private val file=CameraFile(7,"DSC_0034.JPG",17L,0x3801,42,CameraFileFormat.JPEG,21400L)
    private val src=RawSource47("c".repeat(64),file,"b".repeat(64))
    private val saved=StoredJpeg47(src,src.cameraSha,file.size)
    @Test fun trustedFullContentOrNoReuse(){
        assertTrue(StudioSource47.reusable(src,saved,src.cameraSha))
        assertFalse(StudioSource47.reusable(src.copy(body="a".repeat(64)),saved,src.cameraSha))
        assertFalse(StudioSource47.reusable(src.copy(cameraSha="a".repeat(64)),saved,src.cameraSha))
        assertFalse(StudioSource47.reusable(src,saved,"a".repeat(64)))
        assertFalse(StudioSource47.reusable(src,saved.copy(localSize=4L),src.cameraSha))
        assertFalse(StudioSource47.confirmed(file,file.copy(captureTimeMillis=34000L)))
        assertFalse(StudioSource47.confirmed(file,file.copy(storageId=40)))
        assertFalse(StudioSource47.confirmed(file,null))
        assertNotEquals(StudioSource47.name(src),StudioSource47.name(src.copy(body="d".repeat(64))))
    }
    @Test fun onlyOwnedRegularFile(){
        val cache=Files.createTempDirectory("studio47").toFile()
        val dir=StudioSource47.root(cache)
        val hash=shaOfStream47("content".byteInputStream())
        val main=File(dir,StudioSource47.name(src.copy(cameraSha=hash)))
        val old=File(dir,"camera-"+hash+".jpg")
        val sibling=File(cache,main.name)
        val alias=File(dir,StudioSource47.name(src.copy(body="a".repeat(64))))
        try {
            main.writeText("content")
            old.writeText("original")
            sibling.writeText("content")
            assertNotNull(StudioSource47.key(cache,main))
            assertTrue(StudioSource47.verifyExisting(dir,main,hash) {})
            assertNull(StudioSource47.key(cache,old))
            assertNull(StudioSource47.key(cache,sibling))
            if(runCatching { Files.createSymbolicLink(alias.toPath(),main.toPath()) }.isSuccess) {
                assertNull(StudioSource47.key(cache,alias))
                assertFalse(StudioSource47.verifyExisting(dir,alias,hash){})
            }
            main.writeText("replaced")
            assertFalse(StudioSource47.verifyExisting(dir,main,hash){})
            assertEquals("original",old.readText())
        } finally {
            listOf(alias,main,old,sibling,dir,cache).forEach{ Files.deleteIfExists(it.toPath()) }
        }
    }
}
