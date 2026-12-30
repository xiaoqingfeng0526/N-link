package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import android.provider.DocumentsContract
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LookRecovery90Test {
    private val app = RuntimeEnvironment.getApplication()
    private val dir = File(app.filesDir, "look-recovery")
    private fun open() = FinishFiles(app, dir)
    private fun source(name: String, value: Int = 0) = File(app.cacheDir, name).apply {
        writeText("LUT_3D_SIZE 2\n" + (0..7).joinToString("") { i ->
            listOf((i and 1) xor value, i shr 1 and 1, i shr 2).joinToString(" ") + "\n"
        })
    }

    @Test fun changedPrivateCubeCannotPassPresetImportEvenAfterWarmPreview() {
        val color = open().color(Uri.fromFile(source("look.cube")), false)
        val json = FinishJson.toJson(FinishRecipe(color = color))
        assertNotNull(ColorPipeline.previewCube(color))
        val cached = File(requireNotNull(color.cubePath))
        val modified = cached.lastModified()
        val bytes = source("alt.cube", 1).readBytes()
        assertEquals(cached.length(), bytes.size.toLong())
        cached.writeBytes(bytes)
        assertTrue(cached.setLastModified(modified))
        assertEquals(modified, cached.lastModified())
        val current = FinishRecipe()
        for (scope in listOf(RecipeScope.COLOR_ONLY, RecipeScope.ALL)) {
            val error = runCatching { open().resolve(json, current, scope) }.exceptionOrNull()
            assertTrue(error?.message, error is IllegalArgumentException && error.message.orEmpty().contains("LUT"))
        }
        assertEquals(current.color, open().resolve(json, current, RecipeScope.EXPORT_ONLY).color)
    }

    @Test fun authenticReimportRepairsCubeWithoutTouchingOtherLook() {
        val uri = Uri.fromFile(source("look.cube"))
        val first = open().color(uri, false)
        val cached = File(requireNotNull(first.cubePath))
        val other = open().color(Uri.fromFile(source("alt.cube", 1)), false)
        val otherFile = File(requireNotNull(other.cubePath))
        val otherBytes = otherFile.readBytes()
        cached.writeBytes(otherBytes)
        assertEquals(first, open().color(uri, false))
        assertEquals(first.cubeSha256, FinishJson.sha256(cached.readBytes()))
        assertArrayEquals(otherBytes, otherFile.readBytes())
        assertNotNull(ColorPipeline.readCube(first))
        assertFalse(dir.listFiles()!!.any { it.extension == "tmp" })
    }

    @Test fun malformedNp3CacheCanBeRepairedByPickingOriginal() {
        TestTree().register(app)
        val uri = DocumentsContract.buildDocumentUri("test.looks", "plain.NP3")
        val first = open().color(uri, true)
        val ref = requireNotNull(first.np3)
        File(ref.path).writeBytes(byteArrayOf(1, 2))
        assertTrue(runCatching { open().np3Info(ref) }.isFailure)
        assertEquals(first, open().color(uri, true))
        assertEquals(ref.sha256, FinishJson.sha256(File(ref.path).readBytes()))
        assertEquals("Test", open().np3Info(ref).name)
    }

    @Test fun originalMovedOrReplacedDoesNotRetargetStoredRecipe() {
        val file = source("same.cube")
        val first = open().color(Uri.fromFile(file), false)
        val json = FinishJson.toJson(FinishRecipe(color=first))
        val moved = File(File(app.cacheDir, "moved").apply { mkdirs() }, "new.cube")
        assertTrue(file.renameTo(moved))
        val second = open().color(Uri.fromFile(source("same.cube", 1)), false)
        assertNotEquals(first.cubeSha256, second.cubeSha256)
        assertEquals(first, open().color(Uri.fromFile(moved), false))
        assertTrue(moved.delete())
        assertTrue(file.delete())
        val current = FinishRecipe(color=second)
        assertEquals(first, open().resolve(json, current, RecipeScope.COLOR_ONLY).color)
        assertTrue(File(requireNotNull(first.cubePath)).delete())
        assertTrue(runCatching { open().resolve(json, current, RecipeScope.COLOR_ONLY) }.isFailure)
        assertNotNull(ColorPipeline.readCube(second))
    }

    @Test fun cancelledFolderImportPreservesSelectedLibrary() = runBlocking {
        TestTree().register(app)
        fun store() = FinishStore(app, AppSettings(app))
        fun tree(id: String) = DocumentsContract.buildTreeDocumentUri("test.looks", id)
        val lib = store().library
        lib.importTree(tree("second")) {}
        val before = lib.folders.value
        val prior = lib.selection.value
        val failure = runCatching { lib.importTree(tree("root")) { throw CancellationException() } }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        val reopened = store().library
        assertEquals(prior, reopened.selection.value)
        assertEquals(before, reopened.folders.value)
    }
}
