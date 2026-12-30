package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CameraJpeg49Test {
    @get:Rule val temp = TemporaryFolder()
    private val name = "DSC_4567.JPG"
    private val content = "queued bytes".encodeToByteArray()
    private val jpeg = CameraFile(37, name, content.size.toLong(), 0x3801, 2, CameraFileFormat.JPEG, 1731187000000L)
    private val serial = "test-serial-012345"
    private val body = UsbBody47(17, rawHash47(serial))
    private fun identity(file: CameraFile = jpeg, live: UsbBody47? = body) =
        CameraJpeg49.confirmed(body, live, jpeg, file, name, content.size.toLong())

    private fun journal() = CaptureSourceJournal11(File(temp.root, "library"))
    private fun ingest(key: String, id: CameraJpeg49? = identity(), checkpoint: () -> Unit = {}) =
        journal().prepare(File(temp.root, name).apply { writeBytes(content) }, name,
            """{"v":1}""", false, null, 120L, { rawHash47(key + it) }, checkpoint, camera49 = id)

    @Test fun coldRecoveryBindsToTheCapturedCamera() {
        val entry = ingest("one")
        val restored = journal().pending().single()
        assertEquals(entry, restored)
        val expected = RawSource47(body.digest, jpeg, entry.sha)
        assertEquals(expected, CameraJpeg49.recover(restored))
        assertFalse(File(entry.dir, CameraJpeg49.NAME).readBytes().decodeToString().contains(serial))
        journal().acknowledge(restored)
        assertTrue(journal().pending().isEmpty())
        val another = body.copy(digest = rawHash47("second"))
        val retry = ingest("one", CameraJpeg49.confirmed(another, another, jpeg, jpeg, name, jpeg.size))
        assertEquals(expected, CameraJpeg49.recover(retry))
        assertArrayEquals(content, retry.source.readBytes())
    }

    @Test fun neverAssociateIncompleteOrChangedSources() {
        assertNull(identity(live = null))
        assertNull(identity(live = body.copy(session = 18)))
        assertNull(identity(live = body.copy(digest = rawHash47("other"))))
        listOf(jpeg.copy(handle = 7), jpeg.copy(fileName = "DSC_4568.JPG"), jpeg.copy(size = 1),
            jpeg.copy(storageId = 3), jpeg.copy(captureTimeMillis = null), jpeg.copy(captureTimeMillis = 1L),
            jpeg.copy(format = CameraFileFormat.RAW)).forEach { assertNull(identity(it)) }
        val unsigned = ingest("unsigned", null)
        assertNull(CameraJpeg49.recover(unsigned))
        assertNull(CameraJpeg49.recover(ingest("unsigned")))
    }

    @Test fun corruptedSidecarDoesNotDiscardThePhoto() {
        val first = ingest("a")
        val second = ingest("b")
        val proof = File(first.dir, CameraJpeg49.NAME)
        val bytes = proof.readBytes()
        File(second.dir, CameraJpeg49.NAME).writeBytes(bytes)
        assertNull(CameraJpeg49.recover(second))
        for (bad in listOf(byteArrayOf(), bytes.copyOf(7), bytes + 0.toByte(), bytes.copyOf(513))) {
            proof.writeBytes(bad)
            assertNull(CameraJpeg49.recover(first))
            assertTrue(journal().verify(first) {})
            assertEquals(2, journal().pending().size)
        }
    }

    @Test fun cancellationAfterStagingPublishesNothing() {
        val root = File(temp.root, "library")
        val failure = assertThrows(IOException::class.java) {
            ingest("a") {
                if (root.listFiles().orEmpty().any { File(it, CameraJpeg49.NAME).isFile })
                    throw IOException("camera-staged")
            }
        }
        assertEquals("camera-staged", failure.message)
        assertTrue(journal().pending().isEmpty())
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith(".new-") })
        assertNotNull(CameraJpeg49.recover(ingest("a")))
    }
}
