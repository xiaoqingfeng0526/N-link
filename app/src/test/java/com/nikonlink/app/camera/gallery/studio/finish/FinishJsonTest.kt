package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class FinishJsonTest {
    private val recipe = FinishRecipe(
        color = ColorLayer(ColorSource.NP3, BuiltinFilter.WARM_FILM, 0.7f,
            Np3Ref("a", "digest", "测试", true), "b", "cube", true, Adjust(-0.2f, 0.35f, 0.4f)),
        layout = LayoutLayer("POSTCARD", OutputRatio.R3_4, CanvasTone.DARK, true, InfoLevel.WITH_LENS,
            mapOf("loupeFocusX" to "0.1", "loupeFocusY" to "0.8")),
        marks = MarksLayer(
            SignatureMark("签名", "cursive", 5f, 0.2f, Anchor.TOP_CENTER, 8f),
            WatermarkMark("{camera}", "serif", 6f, 0.3f, Anchor.FREE, 1f, false, 0.1f, 0.9f),
            StampMark("stamp", Anchor.FREE, 12f, 0.4f, 8f, 0.3f, 0.25f), true,
        ),
        export = ExportLayer(SizeMode.SOURCE, DetailMode.FINE, 89, false, false),
        meta = RecipeMeta("样片", "cached", 1234),
    )

    @Test fun roundTripAndScopes() {
        val read = FinishJson.fromJson(JSONObject(FinishJson.toJson(recipe).toString()))
        assertEquals(recipe, read)
        assertEquals(recipe.color, FinishJson.readColorLayer(FinishJson.toJson(recipe.color)))
        assertEquals(recipe.layout, FinishJson.readLayoutLayer(FinishJson.toJson(recipe.layout)))
        assertEquals(recipe.marks, FinishJson.readMarksLayer(FinishJson.toJson(recipe.marks)))
        assertEquals(recipe.export, FinishJson.readExportLayer(FinishJson.toJson(recipe.export)))
        val incoming = FinishRecipe(marks = MarksLayer(watermark = WatermarkMark("new")))
        assertEquals(recipe.copy(marks = incoming.marks), incoming.applyTo(recipe, RecipeScope.MARKS_ONLY))
    }

    @Test fun versionsDefaultsAndFingerprints() {
        assertEquals(FinishRecipe(), FinishJson.fromJson(JSONObject().put("future", true)))
        assertThrows(FinishJson.UnsupportedVersionException::class.java) {
            FinishJson.fromJson(JSONObject().put("version", 2))
        }
        val fingerprint = FinishJson.fingerprint(recipe)
        assertEquals(8, fingerprint.length)
        val reordered = recipe.layout.privateParams.toList().reversed().toMap()
        assertEquals(fingerprint, FinishJson.fingerprint(recipe.copy(meta = RecipeMeta(),
            layout = recipe.layout.copy(privateParams = reordered))))
        assertNotEquals(fingerprint, FinishJson.fingerprint(recipe.copy(marks = MarksLayer())))
        assertEquals(0.1f, recipe.layout.focus("X"), 0f)
    }
}
