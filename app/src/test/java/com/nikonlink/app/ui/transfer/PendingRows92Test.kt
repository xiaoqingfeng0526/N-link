package com.nikonlink.app.ui.transfer

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PendingRows92Test {
    @get:Rule val tmp=TemporaryFolder()
    @Test fun onlyCurrentTicketsAndDeduplicateBySourceNotName() {
        val one="file:///a/origin.jpg"
        val two="file:///b/origin.jpg"
        val card="ptp://camera/handle"
        fun item(source:String,state:String)=FinishItem47("t-$source-$state",source,"IMG_0001.JPG",true,state)
        val input=listOf(item(one,"running"),item(one,"queued"),item(two,"queued"),
            item(card,"running"),item("file:///c","cancelled"),item("file:///d","done"),item("file:///f","failed"))
        val rows=FinishBatch47(input).pendingPhotos92()
        assertEquals(listOf(one,two),rows.map{it.source})
        assertEquals(rows,FinishBatch47(input.map{it.copy(label="编码中",completed=16,total=100)}).pendingPhotos92())
        assertEquals(listOf(two),pendingLayout92(rows,setOf(-33),mapOf("content://media/external/file/33" to one)){it}.extras.map{it.source})
        assertEquals(rows,pendingLayout92(rows,setOf(33),mapOf("content://media/external/file/33" to one)){it}.extras)
        assertEquals(rows,pendingLayout92(rows,setOf(-33),mapOf("content://media/external/file/33" to "old")){it}.extras)
        assertEquals(rows,pendingLayout92(rows,setOf(-33),mapOf("content://media/other/file/33" to two)){it}.extras)
    }
    @Test fun exactMediaIdentityBeatsAliasAndNoRowDoesNotInventHandles() {
        val pending=PendingPhoto92("file:///new/origin.jpg","x","IMG.JPG")
        val pub=PendingPhoto92("content://media/external_primary/images/media/123","y","IMG.JPG")
        val canon="content://media/external/file/123"
        val alias=mapOf(canon to pending.source)
        val visible=pendingLayout92(listOf(pub,pending),setOf(-123),alias){canon}
        assertEquals(listOf(pending),visible.extras)
        assertEquals(mapOf(-123 to pub.source),visible.sources)
        val missing=pendingLayout92(listOf(pub),setOf(),alias){canon}
        assertTrue(missing.sources.isEmpty())
        assertEquals(listOf(pub),missing.extras)
    }
    @Test fun blocksTraversalSymlinkIncompleteAndOtherAppFiles() {
        val base=tmp.newFolder()
        val folder=File(base,"capture-source-v11/"+"1".repeat(64))
        assertTrue(folder.mkdirs())
        val jpg=File(folder,"origin.jpg")
        val nef=File(folder,"origin.nef")
        jpg.writeText("pixels")
        assertFalse(privateSource92(base,jpg))
        File(folder,"source-v1").writeText("receipt")
        nef.writeText("raw")
        assertTrue(privateSource92(base,jpg))
        assertTrue(privateSource92(base,nef))
        assertFalse(privateSource92(base,File(folder,"source-v1")))
        assertFalse(privateSource92(base,File(folder,"../"+folder.name+"/origin.jpg")))
        assertFalse(privateSource92(base,File(folder,"d/../origin.nef")))
        assertFalse(privateSource92(tmp.newFolder(),jpg))
        val staging=File(folder.parentFile,".new-456")
        assertTrue(staging.mkdirs())
        File(staging,"source-v1").writeText("receipt")
        val other=File(staging,"origin.nef")
        other.writeText("unfinished")
        assertFalse(privateSource92(base,other))
        nef.writeText("")
        assertFalse(privateSource92(base,nef))
        val link=File(folder.parentFile,"2".repeat(64))
        if(runCatching{Files.createSymbolicLink(link.toPath(),folder.toPath())}.isSuccess){
            try {assertFalse(privateSource92(base,File(link,"origin.jpg")))} finally {Files.delete(link.toPath())}
        }
    }
}
