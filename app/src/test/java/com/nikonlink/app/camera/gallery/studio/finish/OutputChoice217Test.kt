package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class OutputChoice217Test {
    private fun withStore(run: (FinishStore) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val store = FinishStore(app, AppSettings(app))
        try { run(store) } finally { store.editorScope.cancel(); store.pipeline.shutdown() }
    }

    @Test fun explicitChoicePersistsAndRestoresJpegPreferences() {
        val jpeg = ExportLayer(jpegQuality = 86, toDownloads = true, stripCaptureMetadata = true)
        val png = jpeg.copy(sizeMode = SizeMode.SOURCE, format = StillFormat129.PNG)
        withStore { store ->
            val before = store.autoStudio.value.copy(enabled = true, output = jpeg, delivery = AutoDelivery11.BOTH)
            store.configureAuto(before)
            assertTrue(store.selectFormat217(before, StillFormat129.PNG))
            store.editOutput217(before, jpeg.copy(jpegQuality = 40))
            assertFalse(store.selectFormat217(before, StillFormat129.JPEG))
            assertEquals(before.copy(output = png), store.autoStudio.value)
        }
        withStore { store ->
            val loaded = store.autoStudio.value
            assertEquals(png, loaded.output)
            assertEquals(AutoDelivery11.BOTH, loaded.delivery)
            assertTrue(store.selectFormat217(loaded, StillFormat129.JPEG))
            assertEquals(jpeg, store.autoStudio.value.output)
            val beforeDrag = store.autoStudio.value
            for (q in 90..94) store.editOutput217(beforeDrag, jpeg.copy(jpegQuality = q))
            assertEquals(jpeg.copy(jpegQuality = 94), store.autoStudio.value.output)
        }
    }

    @Test fun quickHdrAndReshapeDoNotSilentlyChangeSettings() = withStore { store ->
        val start = store.autoStudio.value
        for (candidate in listOf(start.copy(delivery = AutoDelivery11.QUICK),
            start.copy(output = start.output.copy(ultraHdr = true)))) {
            store.configureAuto(candidate)
            assertFalse(store.selectFormat217(candidate, StillFormat129.PNG))
            assertEquals(candidate, store.autoStudio.value)
        }
        val shaped = FinishRecipe(color = ColorLayer(reshape = "R48;blocked"))
        assertNotNull(store.pngConflict217(start, shaped))
        assertNull(store.pngConflict217(start.copy(source = StudioSource.ORIGINAL), shaped))
    }

    @Test fun needsChoiceRemainsAnExplicitRecoveryOnly() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("studio", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putString("studio_output", "broken").commit())
        withStore { store ->
            val before = store.autoStudio.value
            assertTrue(before.output.pendingOutput154)
            assertFalse(store.selectFormat217(before, StillFormat129.PNG))
            store.editOutput217(before, ExportLayer())
            assertEquals("broken", prefs.getString("studio_output", null))
        }
    }
}
