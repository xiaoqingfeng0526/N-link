package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorRawStageTest {
    @get:Rule val dir=TemporaryFolder()
    private val uri="content://media/external/images/media/405"
    private val pixels=ByteArray(300_027) { (it*17).toByte() }
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun fallbackProbeAndDevelopUseOneExactSnapshotThenReleaseIt() {
        var reads=0
        val stage=EditorRawStage(uri,digest(pixels))
        stage.use {
            assertNull(it.current(uri))
            val probe=it.capture(uri,dir.root,{}){ reads++;pixels.inputStream() }
            val develop=it.capture(uri,dir.root,{}){ error("reopened provider") }
            assertEquals(probe,develop)
            assertArrayEquals(pixels,develop.readBytes())
            assertThrows(IllegalStateException::class.java) { it.current(uri+"0") }
        }
        assertEquals(1,reads)
        assertThrows(IllegalStateException::class.java) { stage.current(uri) }
        assertEquals(0,dir.root.listFiles()!!.size)
    }

    @Test fun sameUriChangedContentCannotPublishUnderOldHash() {
        val changed=pixels.copyOf().apply { this[lastIndex]=42 }
        assertFalse(pixels.contentEquals(changed))
        EditorRawStage(uri,digest(pixels)).use { stage ->
            assertThrows(EditorRawStage.SourceChanged::class.java) {
                stage.capture(uri,dir.root,{}){ changed.inputStream() }
            }
            assertNull(stage.current(uri))
            assertEquals(0,dir.root.listFiles()!!.size)
        }
        EditorRawStage(uri,digest(changed)).use { stage ->
            assertArrayEquals(changed,stage.capture(uri,dir.root,{}){ changed.inputStream() }.readBytes())
        }
        assertEquals(0,dir.root.listFiles()!!.size)
    }

    @Test fun cancellationAndFailureReleasePartialAndCompleteFiles() {
        var checks=0
        var closed=false
        val input=object:ByteArrayInputStream(pixels) {
            override fun close() { closed=true;super.close() }
        }
        EditorRawStage(uri,null).use { stage ->
            assertThrows(CancellationException::class.java) {
                stage.capture(uri,dir.root,{ if(++checks==3)throw CancellationException() }){ input }
            }
            assertTrue(closed)
            assertNull(stage.current(uri))
            assertEquals(0,dir.root.listFiles()!!.size)
            assertThrows(IOException::class.java) { stage.capture(uri,dir.root,{}){ throw IOException() } }
            assertEquals(0,dir.root.listFiles()!!.size)
            assertThrows(IllegalArgumentException::class.java) { stage.capture(uri,dir.root,{}){ byteArrayOf().inputStream() } }
            assertEquals(0,dir.root.listFiles()!!.size)
        }
        assertThrows(OutOfMemoryError::class.java) {
            EditorRawStage(uri,null).use {
                it.capture(uri,dir.root,{}){pixels.inputStream()}
                throw OutOfMemoryError("simulated decode pressure")
            }
        }
        assertEquals(0,dir.root.listFiles()!!.size)
    }

    @Test fun concurrentReadersOfSameLocationCannotBorrowAnotherGeneration() {
        val replacement=byteArrayOf(0,1,2,3)
        EditorRawStage(uri,digest(pixels)).use { a ->
            val first=a.capture(uri,dir.root,{}){pixels.inputStream()}
            EditorRawStage(uri,digest(replacement)).use { b ->
                val second=b.capture(uri,dir.root,{}){replacement.inputStream()}
                assertNotEquals(first,second)
                assertArrayEquals(replacement,second.readBytes())
            }
            assertArrayEquals(pixels,first.readBytes())
        }
        assertEquals(0,dir.root.listFiles()!!.size)
    }
}
