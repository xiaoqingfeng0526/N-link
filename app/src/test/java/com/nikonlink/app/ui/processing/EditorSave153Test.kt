package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.finish.EditorOrigin150
import com.nikonlink.app.camera.gallery.studio.finish.FinishIo
import com.nikonlink.app.camera.gallery.studio.finish.FinishPhoto
import com.nikonlink.app.camera.gallery.studio.finish.NikonRaw
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], manifest=Config.NONE, application=android.app.Application::class)
class EditorSave153Test {
    private val uri=Uri.parse("content://pick/document/481")
    private val first="a".repeat(64)
    private val second="b".repeat(64)

    private fun decoded(origin:Uri=uri, digest:String?=first, raw:Boolean=true) =
        FinishIo.Decoded(Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888),
            FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"",if(raw)"481.NEF" else "a.jpg"),
            null,1f,"",2,if(raw) NikonRaw.Preview(2,2,FloatArray(12)) else null,
            sourceUri=origin,editorSourceSha=digest)

    @Test fun slowSourceAndRejectedFramesNeverUseUnsignedExport() {
        var current:FinishIo.Decoded?=null
        val gate=EditorSave153(uri)
        gate.attach { current }
        // The old capture returned null for a missing frame, indistinguishable from an ordinary JPEG.
        assertNull(EditorOrigin150.capture(uri,null,null,null))
        assertNull(gate.current())
        assertFalse(gate.open(null))
        for (x in listOf(decoded(digest=null),decoded(digest="bad"),decoded().copy(rawPreview=null),
            decoded(origin=Uri.parse("content://pick/document/482")))) {
            current=x
            assertNull(gate.current())
            assertFalse(gate.open(x))
        }
        current=decoded()
        assertEquals(first,gate.current()?.sha)
        assertTrue(gate.open(current))
        val t=requireNotNull(gate.menu)
        assertEquals(first,gate.take(t)?.sha)
        assertNull(gate.take(t))
    }

    @Test fun sameUriReopenedOrSwitchedCannotReuseOldDialogOrOldDigest() {
        var frame=decoded()
        val gate=EditorSave153(uri)
        gate.attach { frame }
        fun show():EditorSave153.Ticket {
            assertTrue(gate.open(frame))
            return requireNotNull(gate.menu)
        }
        val old=show()
        frame=frame.copy()
        assertNull(gate.take(old))
        val reopened=show()
        frame=decoded(digest=second)
        assertNull(gate.take(reopened))
        assertEquals(second,gate.current()?.sha)
        val previous=show()
        gate.release()
        assertNull(gate.current())
        gate.attach { frame }
        val latest=show()
        assertNull(gate.take(previous))
        assertEquals(second,gate.take(latest)?.sha)
        val lost=show()
        gate.release()
        assertNull(gate.take(lost))
        assertFalse(gate.open(frame))
    }

    @Test fun currentJpegDoesNotRequireRawDigestAndPrivateOriginalKeepsItsOwnGate() {
        for (frame in listOf(decoded(digest=null,raw=false),decoded(raw=false),
            decoded(origin=Uri.parse("file:///test/origin.nef"),digest=null))) {
            val gate=EditorSave153(frame.sourceUri)
            gate.attach { frame }
            assertNotNull(gate.current())
            assertTrue(gate.open(frame))
            val receipt=gate.take(requireNotNull(gate.menu))
            assertNotNull(receipt)
            assertNull(receipt!!.sha)
            assertTrue(gate.open(frame))
            val expired=requireNotNull(gate.menu)
            frame.bitmap.recycle()
            assertNull(gate.take(expired))
        }
    }
}
