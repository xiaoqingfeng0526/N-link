package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class PreviewTransferTest {
    @Test fun previewWindowChangesDuringDownloadAndReturnsToNormal() {
        val window = PreviewTransfer()
        val normal = 8 * 1024 * 1024
        fun current() = window.size(normal, true)
        assertEquals(256 * 1024, current())
        repeat(10) { window.observe(current(), 28) }
        assertEquals(64 * 1024, current())
        repeat(10) { window.observe(current(), 4) }
        assertEquals(512 * 1024, current())
        assertEquals(normal, window.size(normal, false))
        assertEquals(32 * 1024, window.size(32 * 1024, true))
    }

    @Test fun sharePrefersUnambiguousJpegAndLeavesUnpairedNefForExtraction() {
        val raw = CameraFile(1, "DSC_0061.NEF", 21000000, 0, 1, CameraFileFormat.RAW, captureTimeMillis=1720000000000L)
        val jpg = CameraFile(2, "DSC_0061.jpg", 2100000, 0, 1, CameraFileFormat.JPEG, captureTimeMillis=1720000000000L)
        val solo = raw.copy(handle = 3, fileName = "DSC_0771.nef")
        val all = listOf(raw, jpg, solo)
        assertEquals(listOf(jpg, solo), shareSources(listOf(raw, solo), all))
        assertEquals(listOf(jpg, solo), shareSources(all, all))
        assertEquals(listOf(raw), shareSources(listOf(raw), all + jpg.copy(handle = 4)))
        val unknown = raw.copy(captureTimeMillis = null)
        assertEquals(listOf(unknown), shareSources(listOf(unknown), listOf(unknown, jpg)))
        assertTrue(solo.canMakeJpeg())
        assertFalse(raw.copy(fileName = "DSC_0011.NRW").canMakeJpeg())
    }
}
