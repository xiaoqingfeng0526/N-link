package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import com.nikonlink.app.camera.gallery.PhotoOrientation
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.gallery.studio.finish.EditorRegionGeometry.Box
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException

/** Opt-in, debug-only check of the production FD/BitmapRegionDecoder route on Android. */
class OriginalRegionP1Device : Instrumentation() {
    private var requested = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        requested = arguments?.getString("regionP1") == "jpeg-v1"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(requested && targetContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            val dir = Files.createTempDirectory(targetContext.cacheDir.toPath(), "region-p1-").toFile()
            val file = File(dir, "local.jpg")
            val lut = File(dir, "local.cube")
            try {
                compare(file, lut, result)
            } finally {
                for (item in listOf(file, lut)) check(!item.exists() || item.delete())
                check(dir.delete())
            }
            result.putString("regionP1", "PASS")
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("regionP1", "FAIL")
            result.putString("error", failure.stackTraceToString().take(1500))
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun jpeg(variant: Int): ByteArray {
        val image = Bitmap.createBitmap(193, 129, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val rgb = ((x*7 and 255) shl 16) or ((y*11 and 255) shl 8) or (x*y and 255)
                image.setPixel(x, y, -0x1000000 or (rgb xor variant))
            }
            val out = ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.JPEG, 94, out))
            return out.toByteArray()
        } finally { image.recycle() }
    }

    private fun Bitmap.codes() = IntArray(width*height).also { getPixels(it, 0, width, 0, 0, width, height) }

    private fun compare(file: File, lut: File, result: Bundle) {
        val uri = Uri.fromFile(file)
        val a = jpeg(0)
        val b = jpeg(0xffffff)
        lut.writeText("LUT_3D_SIZE 2\n0 0 .05\n.9 .1 0\n0 1 0\n1 1 0\n0 .1 1\n1 0 .9\n0 1 1\n1 1 1\n")
        val base = ColorLayer(source = ColorSource.CUBE, cubePath = lut.path,
            cubeSha256 = FinishJson.sha256(lut.readBytes()), adjust = Adjust(basic = BasicAdjust(exposure = .5f)))
        val points = listOf(CurvePoint(0f, 0f), CurvePoint(.4f, .29f), CurvePoint(1f, 1f))
        val combined = base.copy(adjust = Adjust(basic = BasicAdjust(exposure = -.65f, temperature = 21f, tint = -9f)),
            develop = DevelopColor(curves = DevelopCurves(master = points)))
        var samples = 0
        var tiles = 0
        var cancelled = 0
        for (o in 1..8) for (color in listOf(base, combined)) {
            val recipe = FinishRecipe(color = color)
            file.writeBytes(PhotoOrientation.tag(a, o))
            val sha = FinishJson.sha256(file.readBytes())
            val raw = requireNotNull(BitmapFactory.decodeFile(file.path))
            val full = PhotoOrientation.apply(raw, o)
            if (raw !== full) raw.recycle()
            val w = full.width
            val h = full.height
            val input = full.codes()
            val looked = ColorPipeline.readCube(color).apply(full)
            val toned = ColorPipeline.applyAdjust(looked, color.adjust)
            val output = LumenColor.apply(toned, color.develop, false)
            val expected = output.codes()
            check(!input.contentEquals(expected))
            if (output !== toned) output.recycle()
            if (toned !== looked) toned.recycle()
            looked.recycle()
            full.recycle()
            val req = ColorOriginal55.Request(uri.toString(), sha, w, h, o, recipe)
            val grade = req.resolve({ req }) { error("unexpected AES") }
            EditorJpegOriginal.open(targetContext.contentResolver, uri, o).use { reader ->
                req.requireSource(uri.toString(), sha, reader.width, reader.height, o)
                val path = listOf(Box(0, 0, 31, 21), Box(11, 7, 42, 28), Box(41, 33, 72, 54),
                    Box(w-31, 0, w, 21), Box(w-31, h-21, w, h), Box(0, h-21, 31, h))
                for (stop in 1..3) {
                    var steps = 0
                    val failure = runCatching {
                        reader.read(path.first(), 8) { if (++steps == stop) throw CancellationException() }.close()
                    }.exceptionOrNull()
                    check(failure is CancellationException)
                    cancelled++
                }
                for (box in path + path.reversed() + path) reader.read(box, 8) {}.use { tile ->
                    val r = tile.plan.uprightHalo
                    val before = tile.bitmap.codes()
                    grade.render(tile) {}.use { out ->
                        val actual = out.bitmap.codes()
                        for (y in box.t until box.b) for (x in box.l until box.r) {
                            val i = (y-r.t)*r.width+x-r.l
                            val pos = y*w+x
                            check(before[i] == input[pos]) { "decoder EXIF $o at $x,$y" }
                            check(actual[i] == expected[pos]) { "grade EXIF $o at $x,$y" }
                            samples++
                        }
                        tiles++
                    }
                }
            }
            file.writeBytes(PhotoOrientation.tag(b, o))
            val changed = FinishJson.sha256(file.readBytes())
            check(runCatching { req.requireSource(uri.toString(), changed, w, h, o) }
                .exceptionOrNull() is IllegalArgumentException)
        }
        check(tiles == 288 && samples == 288*31*21 && cancelled == 48)
        result.putInt("samples", samples)
        result.putInt("tiles", tiles)
        result.putInt("cancelled", cancelled)
    }
}
