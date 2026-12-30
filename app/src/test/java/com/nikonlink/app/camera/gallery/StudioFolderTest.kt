package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class StudioFolderTest {
    @Test fun oneSafeFolderWithVisibleName() {
        assertEquals("人像 2026", studioImportFolder(" 人像 2026 "))
        for (bad in listOf("", ".", "..", "../parent", "a/b", "a\\b", "hidden.", "C:", "a\u0000b",
            "name?", "\"a\"", "x".repeat(65))) assertNull(bad, studioImportFolder(bad))
    }
}
