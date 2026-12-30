package com.nikonlink.app.shared.common

import android.app.Application
import android.content.Context
import com.nikonlink.app.ui.settings.downloadPathLabel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class DownloadPathPreferenceTest {
    private val dcim = AppSettings.SAVE_PATH_DCIM
    private val downloads = AppSettings.SAVE_PATH_DOWNLOAD
    private fun reopen() = AppSettings(RuntimeEnvironment.getApplication())

    @Test fun labelsMatchGalleryRootsAndChangesReachBothHosts() {
        val settings = reopen()
        val fromSettings = settings.savePathFlow
        val fromStudio = settings.savePathFlow
        assertEquals("DCIM/N-Link", downloadPathLabel(fromSettings.value))
        assertTrue(settings.commitSavePath(dcim, downloads))
        assertEquals("Download/N-Link", downloadPathLabel(fromStudio.value))
        assertEquals(downloads, reopen().savePath)
        assertTrue(settings.commitSavePath(downloads, dcim))
        assertEquals(dcim, fromSettings.value)
        assertEquals(dcim, reopen().savePath)
    }

    @Test fun rejectedEvenIfAnotherHostSwitchedAwayAndBack() {
        val first = reopen()
        val generation = first.savePathGeneration62
        val second = reopen()
        assertTrue(second.commitSavePath(dcim, downloads))
        assertTrue(second.commitSavePath(downloads, dcim))
        assertFalse(first.commitSavePath(dcim, downloads, generation))
        assertEquals(dcim, first.savePath)
    }

    @Test fun noOpAndSecondConfirmNeverCommit() {
        val settings = reopen()
        assertFalse(settings.commitSavePath(dcim, dcim))
        assertTrue(settings.commitSavePath(dcim, downloads))
        assertFalse(settings.commitSavePath(dcim, downloads))
        assertEquals(downloads, settings.savePathFlow.value)
    }

    @Test fun delayedConfirmCannotReplayAStaleHostValue() {
        val first = reopen()
        val current = first.savePathFlow
        assertEquals(dcim, current.value)
        val second = reopen()
        assertTrue(second.commitSavePath(dcim, downloads))
        assertFalse(first.commitSavePath(dcim, downloads))
        assertEquals(downloads, current.value)
        assertEquals(downloads, first.savePath)
    }

    @Test fun anUnknownStoredValueCannotBeSilentlyReplaced() {
        val previous = "content://another.provider/documents/old-directory"
        RuntimeEnvironment.getApplication().getSharedPreferences("nl_settings", Context.MODE_PRIVATE)
            .edit().putString("save_path", previous).apply()
        val settings = reopen()
        assertFalse(settings.commitSavePath(previous, dcim))
        assertFalse(settings.commitSavePath(dcim, downloads))
        assertEquals(previous, reopen().savePath)
        assertFalse(downloadPathLabel(previous).contains("another.provider"))
    }

    @Test fun rejectsOtherRootsAndRetainsIndependentTransferPreferences() {
        val settings = reopen()
        settings.usbIntakeOnly = true
        settings.captureFormat = "NEF"
        settings.rawPairDownloadMode = AppSettings.RAW_PAIR_MODE_JPEG
        settings.downloadQuality = AppSettings.QUALITY_COMPRESSED
        val epoch = settings.usbIntakeEpoch45.value
        for (bad in listOf("", "../Download", "/sdcard", "content://any/document", "Pictures/NLinkStudio")) {
            assertFalse(settings.commitSavePath(dcim, bad))
            settings.savePath = bad
            assertEquals(dcim, settings.savePath)
        }
        assertTrue(settings.commitSavePath(dcim, downloads))
        assertEquals(epoch, settings.usbIntakeEpoch45.value)
        val readBack = reopen()
        assertTrue(readBack.usbIntakeOnly)
        assertFalse(readBack.autoDownload)
        assertEquals("NEF", readBack.captureFormat)
        assertEquals(AppSettings.RAW_PAIR_MODE_JPEG, readBack.rawPairDownloadMode)
        assertEquals(AppSettings.QUALITY_COMPRESSED, readBack.downloadQuality)
    }
}

