package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.PhotoOrientation
import com.nikonlink.app.camera.gallery.studio.finish.EditorRegionGeometry.Box
import com.nikonlink.app.ui.processing.OriginalSession57
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Robolectric 4.16 shadows BitmapRegionDecoder with blank pixels, even in native mode.
 * Decode real sensor crops with native ImageDecoder. Device coverage uses EditorJpegOriginal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OriginalRegionP1Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun jpeg(o: Int, variant: Int = 0): ByteArray {
        val image = Bitmap.createBitmap(93, 65, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val rgb = ((x * 7 and 255) shl 16) or ((y * 11 and 255) shl 8) or (x * y and 255)
                image.setPixel(x, y, -0x1000000 or (rgb xor variant))
            }
            val bytes = ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.JPEG, 94, bytes))
            return PhotoOrientation.tag(bytes.toByteArray(), o)
        } finally { image.recycle() }
    }

    private fun color(curve: Boolean): ColorLayer {
        val lut = tmp.newFile()
        lut.writeText("LUT_3D_SIZE 2\n0 0 .05\n.9 .1 0\n0 1 0\n1 1 0\n0 .1 1\n1 0 .9\n0 1 1\n1 1 1\n")
        val points = listOf(CurvePoint(0f, 0f), CurvePoint(.4f, .29f), CurvePoint(1f, 1f))
        return ColorLayer(source = ColorSource.CUBE, cubePath = lut.path,
            cubeSha256 = FinishJson.sha256(lut.readBytes()),
            adjust = Adjust(basic = if (curve) BasicAdjust(exposure = -.65f, temperature = 21f, tint = -9f)
                else BasicAdjust(exposure = .5f)),
            develop = if (curve) DevelopColor(curves = DevelopCurves(master = points)) else DevelopColor())
    }

    private fun pans(w: Int, h: Int): List<Box> {
        val path = listOf(Box(0, 0, 19, 13), Box(7, 4, 26, 17), Box(21, 19, 40, 32),
            Box(w - 19, 0, w, 13), Box(w - 19, h - 13, w, h), Box(0, h - 13, 19, h))
        return path + path.reversed() + path
    }


    private fun Bitmap.codes() = IntArray(width * height).also {
        getPixels(it, 0, width, 0, 0, width, height)
    }

    private fun crop(bytes: ByteArray, plan: EditorRegionGeometry.Plan, w: Int, h: Int): EditorJpegOriginal.Tile {
        val s = plan.sensor
        // Source has no EXIF here. Apply orientation exactly once after the sensor crop.
        val raw = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.setCrop(Rect(s.l, s.t, s.r, s.b))
        }
        val upright = PhotoOrientation.apply(raw, plan.orientation)
        if (upright !== raw) raw.recycle()
        return EditorJpegOriginal.Tile(upright, plan, w, h)
    }

    @Test fun repeatedJpegSourceRegionsMatchFullFrame() {
        val bytes = jpeg(1)
        val raw = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertTrue(raw.codes().toSet().size > 100)
            for (curve in listOf(false, true)) {
                val c = color(curve)
                val recipe = FinishRecipe(color = c)
                val grade = ColorOriginal55.prepare(recipe) { error("unexpected AES") }
                for (o in 1..8) {
                    val tagged = PhotoOrientation.tag(bytes, o)
                    assertEquals(o, PhotoOrientation.read(tagged) ?: 1)
                    val full = PhotoOrientation.apply(raw, o)
                    val w = full.width
                    val h = full.height
                    val input = full.codes()
                    val looked = ColorPipeline.readCube(c).apply(full)
                    val toned = ColorPipeline.applyAdjust(looked, c.adjust)
                    val output = LumenColor.apply(toned, c.develop, false)
                    val expected = output.codes()
                    assertFalse(input.contentEquals(expected))
                    if (output !== toned) output.recycle()
                    if (toned !== looked) toned.recycle()
                    looked.recycle()
                    if (full !== raw) full.recycle()
                    for (box in pans(w, h)) {
                        val plan = EditorRegionGeometry.plan(raw.width, raw.height, o, box, 8)
                        crop(bytes, plan, w, h).use { tile ->
                            val before = tile.bitmap.codes()
                            val r = plan.uprightHalo
                            grade.render(tile) {}.use { result ->
                                val actual = result.bitmap.codes()
                                for (y in box.t until box.b) for (x in box.l until box.r) {
                                    val i = (y-r.t)*r.width + x-r.l
                                    val pos = y*w+x
                                    if (before[i] != input[pos]) fail("JPEG EXIF $o at $x,$y")
                                    if (actual[i] != expected[pos]) fail("grade EXIF $o at $x,$y curve=$curve")
                                }
                            }
                            var checks = 0
                            assertThrows(CancellationException::class.java) {
                                grade.render(tile) {
                                    if (++checks == 3) throw CancellationException()
                                }.close()
                            }
                            assertFalse(tile.bitmap.isRecycled)
                            assertArrayEquals(before, tile.bitmap.codes())
                        }
                    }
                }
            }
        } finally { raw.recycle() }
    }

    @Test fun sameUriReplacementCancellationAndLateReturn() = runBlocking {
        val uri = "content://fixture/same.jpg"
        val recipe = FinishRecipe(color = color(false))
        val a = jpeg(7)
        val b = jpeg(7, 0xffffff)
        fun request(bytes: ByteArray) = ColorOriginal55.Request(uri, FinishJson.sha256(bytes), 65, 93, 7, recipe)
        val old = request(a)
        val replacement = request(b)
        val back = request(a)
        assertNotEquals(old.sha, replacement.sha)
        assertThrows(IllegalArgumentException::class.java) {
            old.requireSource(uri, replacement.sha, 65, 93, 7)
        }
        val owner = OriginalSession57()
        var active = owner
        var latest = old
        val pending = CompletableDeferred<Unit>()
        val delivered = mutableListOf<String>()
        val late = launch(start = CoroutineStart.UNDISPATCHED) {
            pending.await()
            owner.publish(active) { delivered += "old" }
            assertThrows(CancellationException::class.java) { old.requireCurrent(latest) }
        }
        active = OriginalSession57()
        latest = replacement
        latest.requireSource(uri, FinishJson.sha256(b), 65, 93, 7)
        active.publish(active) { delivered += "replacement" }
        latest = back
        active = OriginalSession57()
        pending.complete(Unit)
        late.join()
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            cancel()
            active.publish(active) { delivered += "cancelled" }
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        back.requireCurrent(latest)
        active.publish(active) { delivered += "back" }
        assertEquals(listOf("replacement", "back"), delivered)
    }
}
