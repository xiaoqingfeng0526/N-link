package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class RawLocalDelete47Test {
    private val raw = CameraFile(-91, "DSC_0034.NEF", 8000, 0, 91, CameraFileFormat.RAW)
    private val row = LocalRawDelete47(raw.fileName, "content://media/external/file/91", 91L,
        8000, 123, 5, "012345", "frozen-selection")

    @Test fun requiresLocalStorageConvention() {
        assertEquals(91L, localId47(raw))
        listOf(raw.copy(handle = 91), raw.copy(handle = Int.MIN_VALUE), raw.copy(handle = 0),
            raw.copy(storageId = 1), raw.copy(formatCode = 0xb103), raw.copy(size = 0))
            .forEach { assertNull(localId47(it)) }
    }

    @Test fun aJpegRenamedNefIsNeverARawDeleteTarget() {
        val little = byteArrayOf(73,73,42,0)
        assertTrue(rawSignature47("DSC_0034.NEF", "image/x-nikon-nef", little))
        assertTrue(rawSignature47("DSC_0034.nef", "application/octet-stream", byteArrayOf(77,77,0,42)))
        assertFalse(rawSignature47("DSC_0034.NEF", "image/jpeg", little))
        assertFalse(rawSignature47("DSC_0034.JPG", "image/x-nikon-nef", little))
        assertFalse(rawSignature47("DSC_0034.NEF", "application/octet-stream", byteArrayOf(-1,-40,-1,0)))
    }

    @Test fun refusesAnyChangeToSelectionIdentityOrRawBytes() {
        assertTrue(deletionConfirmed47(listOf(row), listOf(row)))
        assertFalse(deletionConfirmed47(emptyList(), emptyList()))
        assertFalse(deletionConfirmed47(listOf(row, row), listOf(row, row)))
        assertFalse(deletionConfirmed47(listOf(row), emptyList()))
        listOf(row.copy(id = 2L), row.copy(name = "other.NEF"), row.copy(sha = "other"),
            row.copy(generation = 6L), row.copy(selection = "changed"), row.copy(bytes = 7L),
            row.copy(uri = "content://media/external/file/84"), row.copy(modified = 124L))
            .forEach { assertFalse(deletionConfirmed47(listOf(row), listOf(it))) }
    }
}
