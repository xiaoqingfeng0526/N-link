package com.nikonlink.app.camera.gallery.studio.finish

import android.content.*
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class EditorCapture137Test {
    private val context get() = RuntimeEnvironment.getApplication()
    private val original get() = File(context.cacheDir, "test.NEF")
    private val journal get() = CaptureSourceJournal11(File(context.noBackupFilesDir, CaptureSourceJournal11.DIRECTORY))
    private val bytes = ByteArray(269_137){(it * 47).toByte()}
    private val published = Uri.parse("content://media/external_primary/images/media/374")
    private val prefs get() = context.getSharedPreferences("capture-origin47", Context.MODE_PRIVATE)

    private fun make(public: Boolean = false, suffix: String = "NEF"): CaptureSourceJournal11.Entry {
        original.writeBytes(bytes)
        return journal.prepare(original, "IMG_0137." + suffix, "{}", public, null, 12L,
            { "d".repeat(64) }, {})
    }
    private fun probe(f: File) = EditorCapture137.resolve(context, Uri.fromFile(f)) {}
    private fun bind(e: CaptureSourceJournal11.Entry) {
        val a = Uri.fromFile(e.source).toString()
        val text = JSONObject().put("owned", a).put("original", published.toString()).put("sha", e.sha).toString()
        assertTrue(prefs.edit().putString(sourceUri(a), text).putString(sourceUri(published.toString()), text).commit())
    }
    class Shelf(private val f: File) : ContentProvider() {
        var denied = false
        var pending = false
        override fun onCreate() = true
        override fun getType(u: Uri) = "image/x-nikon-nef"
        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, t: String?): MatrixCursor =
            MatrixCursor(p!!).apply { addRow(arrayOf<Any>(f.length(), "test.NEF", if (pending) 1 else 0)) }
        override fun openFile(u: Uri, m: String): ParcelFileDescriptor {
            if (denied) throw SecurityException("revoked")
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(u: Uri,v: ContentValues?): Uri = error("unexpected write")
        override fun update(u: Uri,v: ContentValues?,s: String?,a: Array<out String>?) = error("unexpected write")
        override fun delete(u: Uri,s: String?,a: Array<out String>?) = error("unexpected write")
    }
    @Test fun requireCommittedCapture() {
        val e=make()
        assertNull(probe(e.source))
        journal.acknowledge(e)
        val id = checkNotNull(probe(e.source))
        assertEquals(e.sha, id.sha)
        assertTrue(id.current(context){})
        e.queued.writeBytes(byteArrayOf(1, 1))
        assertFalse(id.current(context){})
        e.queued.writeBytes(byteArrayOf(1))
        File(e.dir,"source-v1").appendBytes(byteArrayOf(0))
        assertFalse(id.current(context){})
    }
    @Test fun failClosedForReplacementEvenWithOriginalLengthAndTime() {
        val e=make()
        journal.acknowledge(e)
        val id=checkNotNull(probe(e.source))
        val old=e.source.lastModified()
        e.source.writeBytes(bytes.copyOf().also{it[18]++})
        assertTrue(e.source.setLastModified(old))
        assertEquals(old,e.source.lastModified())
        assertEquals(e.bytes,e.source.length())
        assertFalse(id.current(context){})
        e.source.writeBytes(bytes)
        assertTrue(id.current(context){})
    }
    @Test fun rejectImportedCompanionAndOtherSchemes() {
        val e=make(suffix="jpg")
        journal.acknowledge(e)
        assertNull(probe(e.source))
        assertNull(probe(original))
        assertNull(probe(original.copyTo(File(e.dir,"origin.nef"))))
        assertNull(EditorCapture137.resolve(context,published){})
    }
    @Test fun rejectUntrustedPathFormsAndCancellation() {
        val e=make()
        journal.acknowledge(e)
        val u=Uri.fromFile(e.source)
        assertNotNull(probe(e.source))
        assertNull(probe(File(e.dir,"../"+e.dir.name+"/origin.nef")))
        for (uri in listOf(u.buildUpon().fragment("part").build(),u.buildUpon().authority("alias").build(),
            u.buildUpon().appendQueryParameter("file","1").build())) {
            assertNull(EditorCapture137.resolve(context,uri){})
        }
        var calls=0
        assertThrows(CancellationException::class.java){
            EditorCapture137.resolve(context,u){ if(++calls>1)throw CancellationException() }
        }
    }
    @Test fun cannotUsePrivateCopyToBypassRevokedPublication() {
        val e=make(public=true)
        journal.acknowledge(e)
        val p=Shelf(original).also {
            it.attachInfo(context,ProviderInfo().apply {authority="media"})
            ShadowContentResolver.registerProviderInternal("media",it)
        }
        assertNull(probe(e.source))
        bind(e)
        val id=checkNotNull(probe(e.source))
        assertEquals(published,id.publicOriginal)
        p.denied=true
        assertFalse(id.current(context){})
        p.denied=false
        p.pending=true
        assertFalse(id.current(context){})
        p.pending=false
        original.writeBytes(bytes.copyOf().also{it[2]++})
        assertFalse(id.current(context){})
        original.writeBytes(bytes)
        assertTrue(id.current(context){})
        prefs.edit().remove(sourceUri(published.toString())).commit()
        assertFalse(id.current(context){})
    }
}
