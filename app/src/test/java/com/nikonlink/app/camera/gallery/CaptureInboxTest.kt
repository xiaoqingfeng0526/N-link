package com.nikonlink.app.camera.gallery

import androidx.lifecycle.viewModelScope
import com.nikonlink.app.camera.data.PhotoMarkRepository
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.connect.ConnectionManager
import com.nikonlink.app.device.model.ConnectionState
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.usb.UsbPtpEvent
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppSettings
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CaptureInboxTest {
    private fun photo(id: Int) = CameraFile(id, "$id.jpg", 900, 0x3801, 1, CameraFileFormat.JPEG)

    @Test fun visibleAlbumAfterEarlySwitchKeepsQueuedHandleAndDoesNotWaitForWarmPreview() = runBlocking {
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun advanceTimeBy(ms: Long) = looper.idleFor(java.time.Duration.ofMillis(ms))
        fun runCurrent() = looper.idle()
        var active: TransferViewModel? = null
        try {
            val signals = MutableSharedFlow<UsbPtpEvent>(extraBufferCapacity = 8)
            val usb = mockk<UsbPtpManager>(relaxed = true) {
                every { isConnected() } returns true
                every { usbState } returns MutableStateFlow(UsbConnectionState.CONNECTED)
                every { previewActive } returns true
                every { events } returns signals
            }
            val transfer = mockk<TransferManager>(relaxed = true) {
                every { hasActiveSession() } returns true
                every { albumUsbGeneration() } returns 7
                every { transferState } returns MutableStateFlow(TransferState.Idle)
                every { queue } returns MutableStateFlow(emptyList())
                every { thumbnailUpgrades } returns MutableSharedFlow()
                every { removedFromCard } returns MutableSharedFlow()
                every { message } returns MutableSharedFlow()
                coEvery { fetchPhotoListDetailed(any(), any()) } coAnswers {
                    delay(1_200)
                    TransferManager.PhotoListFetch(listOf(photo(1)), 1, 0, true)
                }
                coEvery { fetchPhotoByHandle(2) } returnsMany listOf(null, photo(2))
                coEvery { queryDownloadedHandles(any()) } returns emptySet()
            }
            val body = mockk<RemoteShootingManager>(relaxed = true) {
                every { shootingState } returns MutableStateFlow(ShootingState.IDLE)
                every { captureEvents } returns MutableSharedFlow()
            }
            val ptp = mockk<PtpSessionManager>(relaxed = true) {
                every { events } returns MutableSharedFlow()
            }
            val conn = mockk<ConnectionManager>(relaxed = true) {
                every { connectionState } returns MutableStateFlow(ConnectionState.DISCONNECTED)
            }
            val marks = mockk<PhotoMarkRepository>(relaxed = true) {
                every { observeAll() } returns flowOf(emptyList())
            }
            val ctx = RuntimeEnvironment.getApplication()
            val thumbs = mockk<ThumbnailCache>(relaxed = true) {
                every { fromMemory(any()) } returns null
                coEvery { get(any(), any()) } returns null
            }
            val vm = TransferViewModel(ctx, transfer, ptp, conn, usb, thumbs,
                AppSettings(ctx), marks, body, mockk(relaxed = true))
            active = vm
            runCurrent()
            vm.onCameraReadyChanged(true)
            val added = UsbPtpEvent(PtpConstants.EVENT_OBJECT_ADDED, 1, listOf(2))
            signals.emit(added)
            runCurrent()
            coVerify(exactly = 0) { transfer.fetchPhotoListDetailed(any(), any()) }
            vm.setAlbumVisible(true)
            runCurrent()
            signals.emit(added)
            signals.emit(UsbPtpEvent(PtpConstants.EVENT_CAPTURE_COMPLETE, 1, emptyList()))
            advanceTimeBy(1_300)
            assertEquals(listOf(1), vm.photoList.value.map { it.handle })
            advanceTimeBy(800)
            assertEquals(setOf(1, 2), vm.photoList.value.map { it.handle }.toSet())
            assertFalse(vm.isLoading.value)
            vm.setAlbumVisible(false)
            signals.emit(UsbPtpEvent(PtpConstants.EVENT_OBJECT_ADDED, 2, listOf(3)))
            runCurrent()
            coEvery { transfer.fetchPhotoByHandle(3) } returns photo(3)
            vm.setAlbumVisible(true)
            advanceTimeBy(900)
            assertEquals(listOf(1, 2, 3), vm.photoList.value.map { it.handle })
            coVerify(exactly = 1) { transfer.fetchPhotoListDetailed(any(), any()) }
            coVerify(exactly = 0) { transfer.captureHandles(any(), any()) }
            coEvery { transfer.fetchThumbnailFast(3) } returns null
            vm.notifyVisibleThumbWindow(listOf(3), 3)
            advanceTimeBy(3_000)
            coVerify(exactly = 3) { transfer.fetchThumbnailFast(3) }
            vm.setAlbumVisible(false)
            advanceTimeBy(10_000)
            coVerify(exactly = 3) { transfer.fetchThumbnailFast(3) }

            // Changing tabs discards requests waiting at either the tile permit
            // or the PTP mutex. Unhide can immediately ask for the same handles.
            val started = mutableListOf<Int>()
            var cancelled = 0
            coEvery { transfer.fetchThumbnailFast(any()) } coAnswers {
                started.add(firstArg())
                try { awaitCancellation() } finally { cancelled++ }
            }
            vm.setAlbumVisible(true)
            vm.notifyVisibleThumbWindow(listOf(3, 2, 1, 4), 3)
            runCurrent()
            assertEquals(3, started.size)
            vm.setAlbumVisible(false)
            runCurrent()
            assertEquals(3, cancelled)
            assertEquals(3, started.size)
            vm.setAlbumVisible(true)
            runCurrent()
            assertEquals(6, started.size)
            vm.setAlbumVisible(false)
            runCurrent()
            assertEquals(6, cancelled)
            coVerify(exactly = 1) { transfer.fetchPhotoListDetailed(any(), any()) }
        } finally {
            active?.viewModelScope?.cancel()
        }
    }

    @Test fun completionOnlyBusyThenReadyReadsJustTheDelta() = runTest {
        val inbox = CaptureInbox()
        inbox.signal(1)
        val items = mutableListOf(photo(1))
        var lists = 0
        val requested = mutableListOf<Int>()
        assertTrue(inbox.drain(1, { true }, { items.map { it.handle }.toSet() },
            { if (++lists == 1) emptyList() else listOf(1, 2, 2) },
            { requested.add(it); photo(it) }, { items.addAll(it) }, { fail() }))
        assertEquals(listOf(2), requested)
        assertEquals(listOf(1, 2), items.map { it.handle })
        assertEquals(2, lists)
    }

    @Test fun staleGenerationAndCancelledReadsCannotPublish() = runTest {
        val inbox = CaptureInbox()
        inbox.signal(10, 2)
        assertFalse(inbox.drain(10, { true }, { setOf(1) }, { error("must use handle") },
            { inbox.resetFor(11); photo(it) }, { fail() }, { fail() }))
        inbox.signal(11, 3)
        val job = launch {
            inbox.drain(11, { true }, { setOf(1) }, { error("full scan") },
                { withContext(NonCancellable) { delay(1_000); photo(it) } }, { fail() }, { fail() })
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(inbox.drain(11, { true }, { setOf(1) }, { error("lost handle") },
            { photo(it) }, { assertEquals(3, it.single().handle) }, { fail() }))
    }

    @Test fun emptyBusyCardKeepsCacheAndBoundsRetry() = runTest {
        val inbox = CaptureInbox()
        var count = 0
        inbox.signal(1)
        assertTrue(inbox.drain(1, { true }, { setOf(4) }, { count++; emptyList() },
            { error("unexpected metadata") }, { fail() }, { fail() }))
        assertEquals(3, count)
        var reloads = 0
        assertTrue(inbox.drain(1, { true }, { emptySet() }, { listOf(1, 2) },
            { error("not a complete listing") }, { fail() }, { reloads++ }))
        assertEquals(1, reloads)
    }
}
