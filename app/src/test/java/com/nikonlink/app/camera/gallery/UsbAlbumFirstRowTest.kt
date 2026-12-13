package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.MtpObjectProps
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbPtpProtocol
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UsbAlbumFirstRowTest {
    private var generation = 7
    private var warm = true
    private val ids = (1..48).toList()
    private val batch = ids.map { id -> MtpObjectProps(id, if (id <= 24) 1 else 2, 0x3801, 500, "$id.jpg") }
    private val usb = mockk<UsbPtpManager>(relaxed = true) {
        every { isConnected() } returns true
        every { sessionGeneration } answers { generation }
        every { isZ6II } returns true
        every { previewActive } answers { warm }
        coEvery { getStorageIds() } returns listOf(1, 2)
        coEvery { getObjectHandles(1) } returns ids.take(24)
        coEvery { getObjectHandles(2) } returns ids.drop(24)
        coEvery { getObjectPropList(allowCounted = any()) } returns batch
        coEvery { getObjectInfo(any()) } coAnswers { raw(firstArg()) }
    }
    private val manager = TransferManager(RuntimeEnvironment.getApplication(),
        mockk(relaxed = true), usb, mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true))

    private fun raw(id: Int): ByteArray {
        val name = ("$id.jpg" + '\u0000').toByteArray(Charsets.UTF_16LE)
        val buf = ByteBuffer.allocate(55 + name.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(if (id <= 24) 1 else 2).putShort(0x3801).putShort(0).putInt(500)
        buf.position(52)
        return buf.put((name.size / 2).toByte()).put(name).array()
    }

    @Test fun warmUiPublishesTwoCardPrefixBeforeTheRestAndNeverStartsFullBatch() = runBlocking {
        assertEquals("Z 6II", UsbPtpProtocol.getCameraName(0x044c))
        val pages = mutableListOf<List<Int>>()
        val got = manager.fetchPhotoListDetailed(
            { files -> pages.add(files.map { it.handle }) },
            { assertEquals(48, it) }
        )
        assertEquals(listOf(24, 48, 23, 47), pages.first())
        assertEquals(listOf(4, 18, 36, 48), pages.map { it.size })
        assertEquals(ids, got.files.map { it.handle }.sorted())
        coVerify(exactly = 0) { usb.getObjectPropList(allowCounted = true) }
        coVerify(exactly = 48) { usb.getObjectInfo(any()) }
    }

    @Test fun leavingAtFirstRowDoesNotQueueMoreObjectsOrLongMtpRequest() = runBlocking {
        val pages = mutableListOf<Int>()
        val collecting = launch {
            val owner = currentCoroutineContext()
            manager.fetchPhotoListDetailed({ files -> pages.add(files.size); owner.cancel() }, {})
        }
        collecting.join()
        assertTrue(collecting.isCancelled)
        assertEquals(listOf(4), pages)
        coVerify(exactly = 4) { usb.getObjectInfo(any()) }
        coVerify(exactly = 0) { usb.getObjectPropList(allowCounted = true) }
    }

    @Test fun changedUsbGenerationStopsListingBeforeNextHandle() = runBlocking {
        val collecting = launch { manager.fetchPhotoListDetailed({ generation++ }, {}) }
        collecting.join()
        assertTrue(collecting.isCancelled)
        coVerify(exactly = 4) { usb.getObjectInfo(any()) }
    }

    @Test fun cooledStreamReturnsToBatchAndKeepsTheWholeCard() = runBlocking {
        val pages = mutableListOf<Int>()
        val got = manager.fetchPhotoListDetailed({ page -> pages.add(page.size); warm = false }, {})
        assertEquals(listOf(4, 18, 48), pages)
        assertEquals(ids, got.files.map { it.handle })
        coVerify(exactly = 1) { usb.getObjectPropList(allowCounted = true) }
        coVerify(exactly = 18) { usb.getObjectInfo(any()) }
    }

    @Test fun partialBatchNeverErasesAlreadyPublishedTiles() = runBlocking {
        warm = false
        coEvery { usb.getObjectPropList(allowCounted = true) } returns batch.take(10)
        val got = manager.fetchPhotoListDetailed({}, {})
        assertEquals(ids, got.files.map { it.handle }.sorted())
        coVerify(exactly = 1) { usb.getObjectPropList(allowCounted = true) }
        coVerify(exactly = 48) { usb.getObjectInfo(any()) }
    }

    @Test fun differentStorageCannotReplaceVisiblePrefix() = runBlocking {
        warm = false
        coEvery { usb.getObjectPropList(allowCounted = true) } returns batch.map { it.copy(storageId = 2) }
        val got = manager.fetchPhotoListDetailed({}, {})
        assertEquals(1, got.files.first { it.handle == 24 }.storageId)
        coVerify(exactly = 48) { usb.getObjectInfo(any()) }
    }

    @Test fun autoDownloadAndOtherBodiesRetainBatchFirst() = runBlocking {
        assertEquals(ids, manager.fetchPhotoList().map { it.handle })
        every { usb.isZ6II } returns false
        assertEquals(ids, manager.fetchPhotoListDetailed({}, {}).files.map { it.handle })
        coVerify(exactly = 2) { usb.getObjectPropList() }
        coVerify(exactly = 0) { usb.getObjectInfo(any()) }
    }

    @Test fun whenInfoIsUnavailableExistingBatchFallbackStillWorks() = runBlocking {
        coEvery { usb.getObjectInfo(any()) } returns null
        val got = manager.fetchPhotoListDetailed({}, {})
        assertEquals(ids, got.files.map { it.handle })
        coVerify(exactly = 1) { usb.getObjectPropList(allowCounted = true) }
        coVerify(exactly = 18) { usb.getObjectInfo(any()) }
    }
}
