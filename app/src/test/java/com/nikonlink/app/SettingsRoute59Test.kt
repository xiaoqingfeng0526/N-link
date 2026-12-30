package com.nikonlink.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRoute59Test {
    @Test fun keepCurrentPageAndNeverReopenTwoDrawers() {
        for (route in StudioRoute.entries.filter { it != StudioRoute.SETTINGS }) {
            assertEquals(SettingsStart59(route.id, true, false), settingsStart59(route.id, null, true, true))
            assertEquals(SettingsStart59(route.id, false, true), settingsStart59(route.id, null, false, true))
            assertEquals(SettingsStart59(route.id, false, false), settingsStart59(route.id, null, false, false))
        }
    }

    @Test fun upgradePreservesEditorAndCameraOrigins() {
        for (route in StudioRoute.entries.filter { it != StudioRoute.SETTINGS }) {
            assertEquals(SettingsStart59(route.id, true, false), settingsStart59(4, route.id, false, false))
        }
    }

    @Test fun directSettingsAndBadOriginStillHaveAPageBehindThem() {
        for (origin in listOf(null, 0, 4, 999)) {
            assertEquals(SettingsStart59(2, true, false), settingsStart59(4, origin, false, true))
        }
    }

    @Test fun lateFilmOrTapMayNotDismissAnotherScreen() {
        for (page in StudioRoute.entries) {
            assertEquals(false, canOpenGallery59(page.id, true, false))
            assertEquals(false, canOpenGallery59(page.id, false, true))
            assertEquals(page == StudioRoute.GALLERY, canOpenGallery59(page.id, false, false))
        }
    }
}
