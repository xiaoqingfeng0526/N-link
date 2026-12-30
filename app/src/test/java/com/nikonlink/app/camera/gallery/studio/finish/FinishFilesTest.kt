package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.net.Uri
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class FinishFilesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val io = FinishIo(context)
    private val files = FinishFiles(context, io.assets)

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun automaticOutputAppliesColorAndWatermarkToEncodedJpeg() {
        // Optional on-disk fixture allows checking a camera NEF without bundling private images.
        val nef = System.getenv("NLINK_TEST_NEF")?.let(::File)
        val uri = nef?.let(Uri::fromFile)
            ?: Uri.parse("android.resource://${context.packageName}/${com.nikonlink.app.R.raw.studio_sample}")
        val recipe = FinishRecipe(color = ColorLayer(ColorSource.BUILTIN, BuiltinFilter.MONO_SILVER),
            marks = MarksLayer(watermark = WatermarkMark("© {year}  {camera}")))
        val file = io.renderJpeg(uri, nef?.name ?: "Studio.png", recipe, null, {}, {})
        try {
            val bmp = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
            assertTrue(maxOf(bmp.width, bmp.height) >= 1000)
            val colors = (1..9).map { bmp.getPixel(bmp.width * it / 10, bmp.height / 2) }
            assertTrue(colors.distinct().size >= 2)
            assertTrue(colors.all { kotlin.math.abs(android.graphics.Color.red(it) - android.graphics.Color.blue(it)) < 15 })
            bmp.recycle()
        } finally { file.delete() }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun repeatedEditsCanReuseTheDecodedComparisonPhoto() {
        val uri = Uri.parse("android.resource://${context.packageName}/${com.nikonlink.app.R.raw.studio_sample}")
        val recipe = FinishRecipe()
        val input = io.previewSource(uri, "Studio.png", recipe)
        assertEquals(1.5, input.bitmap.width.toDouble() / input.bitmap.height, 0.01)
        val pixel = input.bitmap.getPixel(100, 100)
        val filtered = io.preview(input, recipe.copy(color = ColorLayer(ColorSource.BUILTIN, BuiltinFilter.MONO_SILVER)))
        val plain = io.preview(input, recipe)
        assertNotSame(input.bitmap, filtered)
        assertNotSame(input.bitmap, plain)
        assertEquals(pixel, input.bitmap.getPixel(100, 100))
        assertTrue(plain.width <= 1280)
        assertEquals(filtered.width, plain.width)
        assertEquals(filtered.height, plain.height)
    }

    private val current = FinishRecipe(
        color = ColorLayer(ColorSource.BUILTIN, BuiltinFilter.MONO_SILVER),
        layout = LayoutLayer("MUSEUM", OutputRatio.R4_5),
        marks = MarksLayer(SignatureMark("author"), WatermarkMark("old"), StampMark("custom"), true),
        export = ExportLayer(SizeMode.SOURCE),
    )

    @Test fun importOnlyWatermarkFromPartialJson() {
        val incoming = JSONObject("""{"marks":{"watermark":{"text":"{camera}"}}}""")
        assertEquals(current.copy(marks = current.marks.copy(watermark = WatermarkMark("{camera}"))),
            files.resolve(incoming, current, RecipeScope.WATERMARK_ONLY))
    }

    @Test fun unsafeFileReferencesFailOnlyForSelectedLayers() {
        val unsafe = JSONObject("""{"color":{"source":"CUBE","cubePath":"/private","cubeSha256":"../other"}}""")
        assertTrue(runCatching { files.resolve(unsafe, current, RecipeScope.COLOR_ONLY) }.isFailure)
        assertEquals(current.color, files.resolve(unsafe, current, RecipeScope.EXPORT_ONLY).color)
    }

    @Test fun exportAndImportLocalJson() {
        val source = current.copy(marks = current.marks.copy(stamp = null))
        val file = File(context.cacheDir, "recipe.json")
        files.export(Uri.fromFile(file), source)
        val result = files.import(Uri.fromFile(file), FinishRecipe(), RecipeScope.ALL)
        assertEquals(source.copy(meta = source.meta.copy(fingerprint = FinishJson.fingerprint(source))), result)
    }

    @Test fun missingFontDoesNotReplaceOrRecycleOriginal() {
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val info = FinishPhoto(ExifSummary("test", null, null, null, null, null), "", "sample.jpg")
        val result = PreviewShareExporter.renderRecipe(bitmap, current.copy(
            marks = MarksLayer(signature = SignatureMark("署名", "unavailable"))), info, io.assets)
        assertNotSame(bitmap, result)
        assertFalse(bitmap.isRecycled)
        assertEquals(4.0 / 5, result.width.toDouble() / result.height, 0.01)
        result.recycle()
        bitmap.recycle()
    }
}
