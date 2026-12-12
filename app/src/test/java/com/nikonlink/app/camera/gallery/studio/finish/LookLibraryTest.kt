package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.nio.ByteBuffer

internal class TestTree : ContentProvider() {
    private val cube = "LUT_3D_SIZE 2\n1 1 1\n0 1 1\n1 0 1\n0 0 1\n1 1 0\n0 1 0\n1 0 0\n0 0 0\n"
    private val np3 = ByteBuffer.allocate(392).apply {
        putInt(0x4e435000)
        putInt(256).putInt(4).put("0310".toByteArray())
        putInt(512).putInt(20).put("Test".toByteArray().copyOf(20))
        for (i in 3..30) putInt(i * 256).putInt(2).putShort(0)
        putInt(0x1f00).putInt(28).put(ByteArray(28))
        putInt(0x2000).putInt(20).put(ByteArray(20)).putInt(0)
    }.array()
    private val dirs = mapOf(
        "root" to listOf("film", "travel", "bad.np3", "plain.NP3", "notes.txt"),
        "film" to listOf("inverse.CuBe", "mono"),
        "mono" to listOf("black.np3"),
        "travel" to listOf("summer.CUBE"),
        "second" to listOf("second.cube"),
        "invalid" to listOf("bad.np3"),
    )
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/octet-stream"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        val id = DocumentsContract.getDocumentId(uri)
        val cursor = MatrixCursor(projection!!)
        if (uri.lastPathSegment == "children") {
            dirs.getValue(id).forEach { child ->
                cursor.addRow(arrayOf(child, child, if (child in dirs) DocumentsContract.Document.MIME_TYPE_DIR else getType(uri)))
            }
        } else cursor.addRow(arrayOf(id))
        return cursor
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = DocumentsContract.getDocumentId(uri)
        val file = File(requireNotNull(context).cacheDir, "test-look")
        file.writeBytes(when {
            id == "bad.np3" -> byteArrayOf(1)
            id.endsWith(".np3", true) -> np3
            else -> cube.toByteArray()
        })
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    fun register(app: Context) {
        attachInfo(app, ProviderInfo().also { it.authority = "test.looks" })
        ShadowContentResolver.registerProviderInternal("test.looks", this)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LookLibraryTest {
    @Test fun nestedImportsSurviveRestartAndSelectingAnotherFolder() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        TestTree().register(app)
        fun store() = FinishStore(app, AppSettings(app))
        val lib = store().library
        fun tree(id: String) = DocumentsContract.buildTreeDocumentUri("test.looks", id)
        val note = lib.importTree(tree("root")) {}
        assertTrue(note, note.contains("跳过 1"))
        val first = lib.folders.value.single()
        assertEquals(setOf("", "film", "film / mono", "travel"), first.groups.keys)
        assertEquals(4, first.count)
        assertEquals(false, first.groups.getValue("").first().color.np3?.hasCurve)
        assertEquals(ColorSource.CUBE, first.groups.getValue("film").first().color.source)
        lib.select(first, "film / mono")
        lib.importTree(tree("root")) {}
        assertEquals(1, lib.folders.value.size)
        assertEquals("film / mono", lib.selection.value.category)
        lib.importTree(tree("second")) {}
        assertEquals(2, lib.folders.value.size)
        assertTrue(runCatching { lib.importTree(tree("invalid")) {} }.isFailure)
        lib.select(first)
        val restored = store().library
        assertEquals(lib.folders.value, restored.folders.value)
        assertEquals(FolderSelection(first.id, "film / mono"), restored.selection.value)
        restored.remove(first)
        assertEquals(FolderSelection(), restored.selection.value)
        assertEquals(1, store().library.folders.value.size)
    }
}
