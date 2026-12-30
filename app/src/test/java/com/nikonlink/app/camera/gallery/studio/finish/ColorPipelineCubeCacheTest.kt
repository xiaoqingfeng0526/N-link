package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ColorPipelineCubeCacheTest {
    @get:Rule val dir = TemporaryFolder()

    private var heap = 96L shl 20
    private val reader = ColorPipeline.VerifiedCubeReader { heap }
    private val cube = "LUT_3D_SIZE 2\n0.1 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n"
    private fun write(file: File, text: String = cube): ColorLayer {
        file.writeText(text)
        return ColorLayer(source = ColorSource.CUBE, cubePath = file.absolutePath,
            cubeSha256 = FinishJson.sha256(text.toByteArray()))
    }

    @Test fun sameSizeAndTimestampNeverBypassDigestOrFileErrors() {
        val file = dir.newFile()
        val first = write(file)
        val stamp = file.lastModified()
        val old = reader.read(first, true)
        val replacement = write(file, cube.replace("0.1", "0.9"))
        assertTrue(file.setLastModified(stamp))
        assertEquals("LUT 已更换，请重新选择", assertThrows(IllegalArgumentException::class.java) {
            reader.read(first, true)
        }.message)
        val next = reader.read(replacement, true)
        assertNotEquals(old.packedExact(0), next.packedExact(0))
        assertTrue(file.delete())
        assertEquals("LUT 不存在或过大", assertThrows(IllegalArgumentException::class.java) {
            reader.read(replacement, true)
        }.message)
    }

    @Test fun onlyParsedTableIsSharedAndOnlyWithinOneMode() {
        val first = write(dir.newFile())
        val second = write(dir.newFile()).copy(adjust = Adjust(.5f))
        val trace = ExportPerf.Trace("F")
        ExportPerf.record(trace) {
            val regular = reader.read(first, false)
            assertSame(regular, reader.read(second, false))
            val fast = reader.read(first, true)
            assertNotSame(regular, fast)
            assertSame(fast, reader.read(second, true))
            assertNotSame(regular, reader.read(first, false))
            val expected = requireNotNull(CubeLut.parse(cube))
            // GPU callers receive independent arrays. Their writes must not poison the cached table.
            fast.gpuEntries().fill(0f)
            for (pixel in listOf(0, 0x7f002345, 0xff378abc.toInt(), -1)) {
                for (strength in listOf(0f, .25f, 1f)) {
                    val value = expected.packedExact(pixel, strength)
                    assertEquals(value, regular.packedExact(pixel, strength))
                    assertEquals(value, fast.packedExact(pixel, strength))
                }
            }
        }
        assertEquals(2L, trace.value("verifiedCubeParseHit"))
        assertEquals(3L, trace.value("verifiedCubeParseMiss"))
    }

    @Test fun unpinnedAndAuthorDomainCannotBorrowVerifiedResult() {
        val file = dir.newFile()
        val pinned = write(file)
        val lut = reader.read(pinned, true)
        val unpinned = pinned.copy(cubeSha256 = "")
        assertNotSame(lut, reader.read(unpinned, true))
        assertNotSame(reader.read(unpinned, false), reader.read(unpinned, false))
        val invalid = write(file, "DOMAIN_MAX 1.0001 1.0001 1.0001\n" + cube)
        for (mode in listOf(false, true)) {
            assertEquals("LUT 格式无效", assertThrows(IllegalArgumentException::class.java) {
                reader.read(invalid, mode)
            }.message)
        }
    }

    @Test fun lowHeapEvictsWithoutDisablingRendering() {
        val recipe = write(dir.newFile())
        val lut = reader.read(recipe, true)
        heap = 16L shl 20
        val low = reader.read(recipe, true)
        assertEquals(lut.packedExact(0), low.packedExact(0))
        heap = 96L shl 20
        val new = reader.read(recipe, true)
        assertNotSame(lut, new)
        assertNotSame(low, new)
        assertSame(new, reader.read(recipe, true))
    }
}
