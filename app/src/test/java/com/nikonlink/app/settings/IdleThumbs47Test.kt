package com.nikonlink.app.settings

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.FileTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IdleThumbs47Test {
    @get:Rule val folder = TemporaryFolder()
    private val now = System.currentTimeMillis()
    private val old = now - 48L * 3_600_000L

    private fun stamp(file: File, m: Long = old, a: Long = old): File {
        Files.getFileAttributeView(file.toPath(), BasicFileAttributeView::class.java)
            .setTimes(FileTime.fromMillis(m), FileTime.fromMillis(a), null)
        return file
    }
    private fun sample(dir: File, name: String) =
        stamp(File(dir, name).also { it.writeText("12345") })

    @Test fun scopeAndAgeFilterAndPostDeleteRecount() {
        val cache = folder.root
        val dir = folder.newFolder("thumbnails_v2")
        val oldThumb = sample(dir, "oriented_2147483647.jpg")
        val localThumb = sample(dir, "oriented_-3.jpg")
        val retained = listOf(
            sample(cache, "oriented_2.jpg"), sample(folder.newFolder("n-link_transfer"), "usb46_test.part"),
            sample(folder.newFolder("models"), "skin.onnx"), sample(folder.newFolder("publish"), "in-progress.nef"),
            sample(folder.newFolder("thumbnails_v2", "nested"), "oriented_9.jpg"),
            sample(dir, "other.jpg"), sample(dir, "oriented_05.jpg"), sample(dir, "oriented_2147483648.jpg"),
            sample(dir, "oriented_3.jpg.tmp"), sample(dir, "oriented_4.jpeg"),
            stamp(sample(dir, "oriented_6.jpg"), now, old),
            stamp(sample(dir, "oriented_7.jpg"), old, now)
        )
        assertEquals(IdleThumbs47.Result(10L, 0L), IdleThumbs47.inspect(cache, false, now))
        assertTrue(oldThumb.exists() && localThumb.exists())
        assertEquals(IdleThumbs47.Result(0L, 10L), IdleThumbs47.inspect(cache, true, now))
        assertTrue(retained.all { it.readText() == "12345" })
        assertFalse(oldThumb.exists() || localThumb.exists())
        assertTrue(dir.isDirectory)
        assertEquals(IdleThumbs47.Result(0L, 0L), IdleThumbs47.inspect(cache, true, now))
    }

    @Test fun replacementIsNotDeletedAndRemainingRecounted() {
        val file = sample(folder.newFolder("thumbnails_v2"), "oriented_8.jpg")
        val result = IdleThumbs47.inspect(folder.root, true, now) {
            file.writeText("new content")
            stamp(file)
        }
        assertEquals(0L, result.removed)
        assertEquals(11L, result.remaining)
        assertEquals("new content", file.readText())
    }

    @Test fun cancellationLeavesCandidate() {
        val file = sample(folder.newFolder("thumbnails_v2"), "oriented_9.jpg")
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            IdleThumbs47.inspect(folder.root, true, now) { throw java.util.concurrent.CancellationException() }
        }
        assertTrue(file.exists())
    }

    @Test fun avoidFollowingLinksWhenHostSupportsThem() {
        val dir = folder.newFolder("thumbnails_v2")
        val original = sample(folder.root, "original.jpg")
        val link = File(dir, "oriented_14.jpg").toPath()
        val created = runCatching { Files.createSymbolicLink(link, original.toPath()) }.isSuccess
        println("Symlink created: " + created)
        if (created) {
            assertEquals(IdleThumbs47.Result(0, 0), IdleThumbs47.inspect(folder.root, true, now))
            assertTrue(Files.isSymbolicLink(link))
            assertEquals("12345", original.readText())
        }
    }
}
