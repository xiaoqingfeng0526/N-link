package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignaturePlateTest {
    private val context = RuntimeEnvironment.getApplication()
    private val io = FinishIo(context)
    private val photo = FinishPhoto(ExifSummary("NIKON Z 6_2", "NIKKOR Z 24–70mm f/4 S",
        "62mm", "f/4", "0.004", "2500"), "2026-12-12", "DSC_0253.JPG", "19:01:32")

    @Test fun galleryAndStudioAgreeOnEightOrientations() {
        val raw = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        raw.eraseColor(android.graphics.Color.RED)
        val bytes = java.io.ByteArrayOutputStream().also { raw.compress(Bitmap.CompressFormat.JPEG, 94, it) }.toByteArray()
        val file = File.createTempFile("orientation", ".jpg", context.cacheDir)
        try {
            for (code in 1..8) {
                val tagged = com.nikonlink.app.camera.gallery.PhotoOrientation.tag(bytes, code)
                file.writeBytes(tagged)
                val preview = io.previewSource(Uri.fromFile(file), file.name, FinishRecipe()).bitmap
                val rotated = com.nikonlink.app.camera.gallery.PhotoOrientation.apply(raw, code)
                assertEquals(if (code >= 5) 200 else 300, preview.width)
                assertEquals(if (code >= 5) 300 else 200, preview.height)
                assertEquals(preview.width, rotated.width)
                assertEquals(preview.height, rotated.height)
                preview.recycle()
                if (rotated !== raw) rotated.recycle()
            }
        } finally { file.delete(); raw.recycle() }
    }

    @Test fun twoStylesMatchBothOrientationsAndRespectBadgeSwitch() {
        val uri = Uri.parse("android.resource://" + context.packageName + "/" + com.nikonlink.app.R.raw.studio_sample)
        val input = io.previewSource(uri, "Studio.png", FinishRecipe()).bitmap
        val tall = Bitmap.createBitmap(input, (input.width - input.height * 3 / 4) / 2, 0, input.height * 3 / 4, input.height)
        val samples = System.getenv("NLINK_PLATE_OUTPUT")?.let(::File)
        if (samples != null) assertTrue(StudioFonts.hasMiSans)
        fun checkPlate(src: Bitmap, style: String, badge: Boolean, dark: Boolean = false) {
            val layout = LayoutLayer(style, tone = if (dark) CanvasTone.DARK else CanvasTone.LIGHT)
                .setOption("badge", if (badge) "on" else "off")
            val out = PreviewShareExporter.renderRecipe(src, FinishRecipe(layout = layout), photo, io.assets)
            assertEquals(src.width, out.width)
            assertTrue(out.height > src.height)
            val fraction = if (style == "NIKON_ULTRA") .132f else .087f
            assertEquals(fraction * src.width, (out.height - src.height).toFloat(), 1f)
            val pixels = IntArray((out.height - src.height) * out.width)
            out.getPixels(pixels, 0, out.width, 0, src.height, out.width, out.height - src.height)
            assertEquals(badge, pixels.any { it == 0xffffdf00.toInt() })
            assertTrue(pixels.distinct().size > 50)
            if (samples != null && badge) File(samples, style + "-" + src.width + ".png").outputStream().use {
                out.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            out.recycle()
        }
        checkPlate(input, "NIKON_ULTRA", true)
        checkPlate(tall, "NIKON_ULTRA", true)
        checkPlate(input, "NIKON_STRIP", true, true)
        checkPlate(input, "NIKON_ULTRA", false)
        assertEquals("1/250s", exposureLabel("0.004"))
        assertEquals("1/250s", exposureLabel("1/250 s"))
        assertEquals("2s", exposureLabel("2.0"))
        tall.recycle()
        input.recycle()
    }

    @Test fun ultraPlateRetainsMarginsAtLargestTextAndWeight() {
        val image = Bitmap.createBitmap(1_200, 800, Bitmap.Config.ARGB_8888)
        val layout = LayoutLayer("NIKON_ULTRA").setOption("bold", "true").setOption("textSize", "1.8")
        val output = PreviewShareExporter.renderRecipe(image, FinishRecipe(layout = layout), photo, io.assets)
        try {
            assertEquals(1_200, output.width)
            assertEquals(158f, (output.height - image.height).toFloat(), 1f)
            val background = output.getPixel(0, output.height - 1)
            val band = IntArray((output.height - image.height) * output.width)
            output.getPixels(band, 0, output.width, 0, image.height, output.width, output.height - image.height)
            val ink = band.indices.filter { band[it] != background }
            assertTrue(ink.minOf { it % output.width } in 50..58)
            assertTrue(ink.maxOf { it % output.width } < output.width - 49)
            assertTrue(ink.minOf { it / output.width } > 0)
            assertTrue(ink.maxOf { it / output.width } < output.height - image.height - 1)
        } finally { output.recycle(); image.recycle() }
    }

    @Test fun cubeColorsAreBakedIntoJpegBeforeDrawingPlate() {
        val uri = Uri.parse("android.resource://" + context.packageName + "/" + com.nikonlink.app.R.raw.studio_sample)
        val cube = File(context.cacheDir, "flat.cube")
        cube.writeText("LUT_3D_SIZE 2\n" + "0.9 0.1 0.2\n".repeat(8))
        val color = ColorLayer(ColorSource.CUBE, cubePath = cube.path, cubeSha256 = FinishJson.sha256(cube.readBytes()))
        val recipe = FinishRecipe(color = color, layout = LayoutLayer("NIKON_ULTRA"))
        val result = io.renderJpeg(uri, "sample.jpg", recipe, null, {}, {})
        try {
            val bitmap = BitmapFactory.decodeFile(result.path)
            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals(230.0, android.graphics.Color.red(pixel).toDouble(), 4.0)
            assertEquals(26.0, android.graphics.Color.green(pixel).toDouble(), 4.0)
            assertEquals(51.0, android.graphics.Color.blue(pixel).toDouble(), 4.0)
            assertEquals(android.graphics.Color.WHITE, bitmap.getPixel(2, bitmap.height - 2))
            bitmap.recycle()
        } finally { result.delete(); cube.delete() }
    }

    @Test fun prefixProducesSameLargestJpegAndMetadataAsFullNef() {
        val nef = System.getenv("NLINK_TEST_NEF")?.let(::File) ?: return
        val whole = nef.inputStream().use { NefEmbeddedPreview.extract(it.channel) }
        val tmp = File.createTempFile("quick-share", ".nef", context.cacheDir)
        try {
            nef.inputStream().use { source ->
                tmp.writeBytes(source.readNBytes(1024 * 1024))
                assertNull(tmp.inputStream().use { NefEmbeddedPreview.completePreview(it.channel, nef.length()) })
                tmp.appendBytes(source.readNBytes(1024 * 1024))
            }
            val prefix = tmp.inputStream().use { NefEmbeddedPreview.completePreview(it.channel, nef.length()) }
            assertNotNull(prefix)
            assertArrayEquals(whole, prefix)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(prefix!!, 0, prefix.size, options)
            assertTrue(maxOf(options.outWidth, options.outHeight) >= 2048)
            val recipe = FinishRecipe(layout = LayoutLayer("NIKON_ULTRA"))
            fun decode(file: File) = io.previewSource(Uri.fromFile(file), nef.name, recipe)
            val a = decode(nef)
            val b = decode(tmp)
            assertEquals(a.photo, b.photo)
            assertNotNull(b.photo.exif.camera)
            assertNotNull(b.photo.exif.shutter)
            assertEquals(a.bitmap.width, b.bitmap.width)
            assertEquals(a.bitmap.height, b.bitmap.height)
            a.bitmap.recycle()
            b.bitmap.recycle()
            val jpeg = io.renderJpeg(Uri.fromFile(tmp), nef.name, recipe, null, {}, {})
            assertTrue(jpeg.length() > 10000)
            jpeg.delete()
        } finally { tmp.delete() }
    }
}
