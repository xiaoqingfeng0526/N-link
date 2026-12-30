package com.nikonlink.app.camera.gallery

import android.graphics.Bitmap
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.ui.glass.OptionRow
import com.nikonlink.app.ui.liveview.LiveViewParamSheetUi
import com.nikonlink.app.ui.liveview.LiveViewUiState
import com.nikonlink.app.ui.liveview.closeTarget
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PreviewFeedbackTest {
    @Test fun closingEveryParameterPrefersTheSheet() {
        var dismissed = 0
        var navigated = 0
        val monitor = LiveViewUiState(lvRunning = true)
        for (title in listOf("快门", "光圈", "ISO", "曝光补偿", "白平衡")) {
            val state = monitor.copy(activeSheet = LiveViewParamSheetUi(title, "1", listOf("1"), 0))
            state.closeTarget({ dismissed++ }, { navigated++ })()
            assertTrue(state.lvRunning)
        }
        assertEquals(5, dismissed)
        assertEquals(0, navigated)
        monitor.closeTarget({ dismissed++ }, { navigated++ })()
        assertEquals(1, navigated)
    }

    @Test fun repeatedTypeEditsBorrowTheColoredLayerAndRestoreFullSize() {
        val io = FinishIo(RuntimeEnvironment.getApplication())
        val source = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        val photo = FinishPhoto(ExportFrame.ExifSummary("Z6II", "Lens", "50 mm", "f/2", "1/80", "400"),
            "2026-12-13", "DSC.jpg", "12:01")
        val input = FinishIo.Decoded(source, photo, null, 1f, "", 1280)
        var calls = 0
        val cache = io.PreviewLayers(input) { bitmap, _ -> calls++; bitmap }
        val recipe = FinishRecipe()
        repeat(4) { index ->
            val next = recipe.copy(layout = recipe.layout.setOption("textSize", (1.0 + index * .1).toString()))
            val draft = cache.render(next, true)
            assertTrue(maxOf(draft.width, draft.height) <= 720)
            draft.recycle()
        }
        assertEquals(1, calls)
        val final = cache.render(recipe, false)
        assertTrue(maxOf(final.width, final.height) in 721..1280)
        assertEquals(1, calls)
        assertFalse(source.isRecycled)
        cache.render(recipe.copy(color = ColorLayer(adjust = Adjust(.1f))), false).recycle()
        assertEquals(2, calls)
        final.recycle()
        source.recycle()
    }

    @Test fun recycledOptionRowRestoresBothTextLevelsAndTouchSize() {
        val row = OptionRow(RuntimeEnvironment.getApplication())
        val action = row.getChildAt(0) as LinearLayout
        val labels = action.getChildAt(0) as LinearLayout
        row.bind("取消", true)
        assertEquals(View.GONE, action.getChildAt(1).visibility)
        row.bind("JPEG · 快速分享\n长边 2560px，原色无边框", false)
        assertTrue(action.minimumHeight >= 48 * row.resources.displayMetrics.density - 1)
        assertEquals(View.VISIBLE, action.getChildAt(1).visibility)
        assertEquals("JPEG · 快速分享", (labels.getChildAt(0) as TextView).text.toString())
        assertEquals(View.VISIBLE, labels.getChildAt(1).visibility)
    }
}
