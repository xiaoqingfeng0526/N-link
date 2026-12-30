package com.nikonlink.app.shared.common

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import com.nikonlink.app.device.usb.UsbConnectionState
import io.mockk.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UsbDiagnosticFilesTest {
    private val recorder = UsbDiagnostics({ 100L }, { 1_797_000_000_000L })
    private fun snapshot() = recorder.snapshot(UsbConnectionState.PERMISSION_DENIED, preview = false, standby = true)
    private val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI

    @Test fun twoClicksPublishTwoPlainTextFilesWithDistinctIds() {
        val resolver = mockk<ContentResolver>()
        val created = mutableListOf<ContentValues>()
        val bytes = mutableMapOf<Uri, ByteArrayOutputStream>()
        every { resolver.insert(downloads, any()) } answers {
            created += ContentValues(secondArg<ContentValues>())
            Uri.withAppendedPath(downloads, created.size.toString())
        }
        every { resolver.openOutputStream(any()) } answers {
            ByteArrayOutputStream().also { bytes[firstArg()] = it }
        }
        every { resolver.update(any(), any(), null, null) } answers {
            assertEquals(0, secondArg<ContentValues>().getAsInteger(MediaStore.MediaColumns.IS_PENDING))
            1
        }
        val snapshots = listOf(snapshot(), snapshot())
        for (s in snapshots) UsbDiagnosticFiles.publish(resolver, s)
        assertEquals(2, created.size)
        assertEquals(2, bytes.size)
        for ((i, item) in created.withIndex()) {
            assertEquals(1, item.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
            assertEquals("text/plain", item.getAsString(MediaStore.MediaColumns.MIME_TYPE))
            assertEquals("Download/N-Link", item.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
            assertEquals(snapshots[i].filename, item.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
            assertEquals(snapshots[i].render(), bytes.values.elementAt(i).toString("UTF-8"))
        }
        verify(exactly = 0) { resolver.delete(any(), any(), any()) }
    }

    @Test fun unpublishedTextIsRolledBackOnlyOnItsOwnUri() {
        val own = Uri.withAppendedPath(downloads, "52")
        val resolver = mockk<ContentResolver>()
        every { resolver.insert(downloads, any()) } returns own
        every { resolver.openOutputStream(own) } throws IOException("disk full")
        every { resolver.delete(own, null, null) } returns 1
        assertTrue(runCatching { UsbDiagnosticFiles.publish(resolver, snapshot()) }.exceptionOrNull() is IOException)
        verify(exactly = 1) { resolver.delete(own, null, null) }
        verify(exactly = 0) { resolver.update(any(), any(), any(), any()) }
    }
}
