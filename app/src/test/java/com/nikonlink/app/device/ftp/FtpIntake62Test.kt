package com.nikonlink.app.device.ftp

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.nikonlink.app.shared.common.AppSettings
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringWriter
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/** No listeners, clients, device storage or camera required. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class FtpIntake62Test {
    private lateinit var app: Context
    private lateinit var settings: AppSettings
    private lateinit var server: FtpPushServer
    private lateinit var media: Media
    private val payload = ByteArray(133337) { (it * 17).toByte() }

    private class Media : ContentProvider() {
        class Row(val collection: Uri, val dir: String, val name: String) {
            val bytes = ByteArrayOutputStream()
            var published = false
        }
        val rows = linkedMapOf<Uri, Row>()
        var inserts = 0
        var deleted = 0
        var onFlush: () -> Unit = {}
        var onCommit: () -> Unit = {}
        var fail = ""
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            inserts++
            if (fail == "insert") return null
            val v = requireNotNull(values)
            check(v.getAsInteger("is_pending") == 1)
            val result = Uri.withAppendedPath(uri, (1000 + inserts).toString())
            val row = Row(uri, v.getAsString("relative_path"), v.getAsString("_display_name"))
            rows[result] = row
            shadowOf(requireNotNull(context).contentResolver).registerOutputStreamSupplier(result) {
                if (fail == "open") throw IOException("storage unavailable")
                if (fail == "null") return@registerOutputStreamSupplier null
                if (fail == "short") {
                    val target = File(requireNotNull(context).filesDir, "ftp-short-test")
                    return@registerOutputStreamSupplier object : java.io.FileOutputStream(target) {
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            super.write(b, off, len - 1)
                        }
                    }
                }
                object : OutputStream() {
                    override fun write(b: Int) = error("expected block")
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        if (fail == "write") throw IOException("full")
                        row.bytes.write(b, off, len)
                    }
                    override fun flush() {
                        if (fail == "flush") throw IOException("flush")
                        onFlush()
                    }
                    override fun close() {
                        if (fail == "close") throw IOException("close")
                    }
                }
            }
            return result
        }
        override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
            check(rows.getValue(uri).published.not())
            checkNotNull(rows.remove(uri))
            deleted++
            return 1
        }
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int {
            val row = rows.getValue(uri)
            check(!row.published && row.bytes.size() > 0)
            check(v!!.getAsInteger("is_pending") == 0)
            if (fail == "update") throw IOException("provider error")
            if (fail == "unmatched") return 0
            row.published = true
            onCommit()
            return 1
        }
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    }

    @Before fun setup() {
        app = RuntimeEnvironment.getApplication()
        settings = AppSettings(app)
        settings.savePath = AppSettings.SAVE_PATH_DCIM
        media = Media()
        media.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", media)
        server = FtpPushServer(app, settings)
        assertFalse(server.isRunning())
    }

    @After fun clean() {
        assertFalse(server.isRunning())
        server.shutdown()
        assertTrue(File(app.cacheDir, "ftp-in").listFiles().orEmpty().isEmpty())
        assertTrue(media.rows.values.none { !it.published })
    }

    private fun send(
        session: FtpSession62 = FtpSession62(), name: String = "N001.JPG",
        open: () -> InputStream = { payload.inputStream() },
    ): List<Int> {
        val replies = StringWriter()
        val output = BufferedWriter(replies)
        server.receiveData62(output, name, session, open)
        return replies.toString().lineSequence().filter { it.isNotBlank() }.map { it.take(3).toInt() }.toList()
    }

    private fun interrupted(end: () -> Int) = object : InputStream() {
        var first = true
        override fun read() = error("expected block")
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!first) return end()
            first = false
            payload.copyInto(b, off, 0, 101)
            return 101
        }
    }

    @Test fun nonemptyPrefixThenTimeoutOrResetIsNotSuccess() {
        for (e in listOf(SocketTimeoutException("idle"), SocketException("reset"), IOException("lost"))) {
            val answer = send { interrupted { throw e } }
            assertEquals("reply=$answer, published=" + media.rows.values.count { it.published },
                listOf(150,426), answer)
            assertEquals(0, media.inserts)
            assertTrue(server.received.value.isEmpty())
        }
    }

    @Test fun noSocketEmptyAndBrokenStreamsNeverPublish() {
        assertEquals(listOf(150,425), send { throw SocketTimeoutException("no connection") })
        assertEquals(listOf(150,426), send { byteArrayOf().inputStream() })
        assertEquals(listOf(150,426), send { interrupted { 0 } })
        assertEquals(listOf(553), send(name = ""))
        assertEquals(0, media.inserts)
        assertTrue(server.received.value.isEmpty())
    }

    @Test fun eofWithoutLengthIsNotIntegrityProof() {
        assertEquals(listOf(150,226), send { interrupted { -1 } })
        assertEquals(101L, server.received.value.single().bytes)
        assertArrayEquals(payload.copyOf(101), media.rows.values.single().bytes.toByteArray())
    }

    @Test fun changedDuringAcceptAppliesOnlyToTheNextFile() {
        val first = send {
            settings.savePath = AppSettings.SAVE_PATH_DOWNLOAD
            payload.inputStream()
        }
        assertEquals(listOf(150,226), first)
        assertEquals(listOf(150,226), send(name = "N002.NEF"))
        assertEquals(listOf(150,226), send(name = "N003.MOV"))
        val rows = media.rows.values.toList()
        assertEquals(listOf("DCIM/N-Link", "Download/N-Link", "Download/N-Link"), rows.map { it.dir })
        assertEquals(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rows[0].collection)
        assertEquals(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rows[1].collection)
        assertEquals(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rows[2].collection)
        assertEquals(3, server.received.value.size)
        for (r in rows) assertArrayEquals(payload, r.bytes.toByteArray())
        assertTrue(server.received.value.all { it.bytes == payload.size.toLong() })
    }

    @Test fun failedMediaWriteOrUnconfirmedPublicationRemovesOnlyOwnedPendingRows() {
        assertEquals(listOf(150,226), send())
        val original = media.rows.keys.single()
        for (fault in listOf("insert","open","null","write","flush","close","update","unmatched","short")) {
            media.fail = fault
            assertEquals(fault, listOf(150,451), send())
            assertEquals(listOf(original), media.rows.keys.toList())
            assertEquals(1, server.received.value.size)
        }
        assertEquals(8, media.deleted)
        assertArrayEquals(payload, media.rows.getValue(original).bytes.toByteArray())
    }

    @Test fun cancelAndRetireNeverReviveAnEarlierTransfer() {
        val session = FtpSession62()
        assertEquals(listOf(150,426), send(session) { interrupted { session.close(); -1 } })
        assertEquals(0, media.inserts)
        assertEquals(listOf(426), send(session))
        try {
            send { interrupted { throw CancellationException("cancelled") } }
            fail("cancellation swallowed")
        } catch (_: CancellationException) {}
        assertTrue(server.received.value.isEmpty())

        val another = FtpSession62()
        media.onFlush = { another.close() }
        assertEquals(listOf(150,426), send(another))
        assertEquals(1, media.deleted)
        assertTrue(media.rows.isEmpty())
        media.onFlush = {}
        assertEquals(listOf(150,226), send())
        assertEquals(1, server.received.value.size)
    }

    @Test fun closeDetachesBlockedResourcesAndLateRegistrationIsRejected() {
        var closed = 0
        val a = Closeable { closed++ }
        val b = Closeable { closed++ }
        val c = Closeable { closed++ }
        val session = FtpSession62()
        assertTrue(session.own(a))
        assertTrue(session.own(b))
        session.release(a)
        session.close()
        session.close()
        session.release(b)
        assertFalse(session.own(c))
        assertEquals(3, closed)
    }

    @Test fun anEarlierStopNeverMutatesAnotherOwnerOrItsNewHistory() {
        val old = FtpSession62()
        val next = FtpSession62()
        var closes = 0
        assertTrue(old.own(Closeable { closes++ }))
        assertTrue(next.own(Closeable { closes++ }))
        val field = FtpPushServer::class.java.getDeclaredField("activeSession62").apply { isAccessible = true }
        field.set(server, old)
        val reply = send(old) {
            interrupted {
                server.stop()
                field.set(server, next)
                -1
            }
        }
        assertEquals(listOf(150,426), reply)
        assertEquals(1, closes)
        assertFalse(old.active)
        assertTrue(next.active)
        assertEquals(0, media.inserts)
        assertEquals(listOf(150,226), send(next))
        server.stop()
        assertEquals(2, closes)
        assertEquals(1, server.received.value.size)
        assertEquals(1, media.rows.size)
    }

    @Test fun lateStopDoesNotDeleteACompleteProviderCommit() {
        val old = FtpSession62()
        media.onCommit = old::close
        send(old)
        assertTrue(media.rows.values.single().published)
        assertEquals(0, media.deleted)
        assertTrue(server.received.value.isEmpty())
        assertArrayEquals(payload, media.rows.values.single().bytes.toByteArray())
    }

    @Test fun twoOverlappingSameNameTransfersOwnDifferentStagingFiles() {
        val session = FtpSession62()
        val result = send(session) {
            interrupted {
                settings.savePath = AppSettings.SAVE_PATH_DOWNLOAD
                assertEquals(listOf(150,226), send(session))
                -1
            }
        }
        assertEquals(listOf(150,226), result)
        val rows = media.rows.values.toList()
        assertEquals(listOf("Download/N-Link","DCIM/N-Link"), rows.map { it.dir })
        assertArrayEquals(payload, rows[0].bytes.toByteArray())
        assertArrayEquals(payload.copyOf(101), rows[1].bytes.toByteArray())
        assertEquals(2, server.received.value.size)
    }

    @Test fun blankOrUnsupportedDestinationNeverOpensData() {
        app.getSharedPreferences("nl_settings", Context.MODE_PRIVATE).edit().putString("save_path", "other").apply()
        assertEquals(listOf(451), send { error("must not reach accept") })
        assertEquals(0, media.inserts)
        assertTrue(server.received.value.isEmpty())
    }
}
