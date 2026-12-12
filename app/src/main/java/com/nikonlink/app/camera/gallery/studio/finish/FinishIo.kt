package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Preview and publication use the same recipe, EXIF orientation and canvas geometry. */
class FinishIo(private val context: Context) {
    val assets = File(context.filesDir, "finish-assets")
    private val resolver = context.contentResolver
    internal data class Decoded(
        val bitmap: Bitmap, val photo: FinishPhoto, val timestamp: String?,
        val scale: Float, val warning: String, val limit: Int,
    )

    private fun decode(uri: Uri, name: String, recipe: FinishRecipe, preview: Boolean, captured: Long?): Decoded {
        fun open(): InputStream = requireNotNull(resolver.openInputStream(uri)) { "无法读取原片" }
        val exif = runCatching { open().use { ExifInterface(it) } }.getOrNull()
        val embedded = if (name.endsWith(".nef", true)) {
            requireNotNull(NefEmbeddedPreview.extract(context, uri)) { "NEF 没有可用的内嵌 JPEG" }
        } else null
        fun read(opts: BitmapFactory.Options): Bitmap? =
            if (embedded == null) open().use { BitmapFactory.decodeStream(it, null, opts) }
            else BitmapFactory.decodeByteArray(embedded, 0, embedded.size, opts)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(opts)
        val w = opts.outWidth
        val h = opts.outHeight
        require(w in 1..65535 && h in 1..65535) { "原片尺寸无效" }
        val longest = maxOf(w, h)
        val source = recipe.export.sizeMode == SizeMode.SOURCE
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val projected = w.toLong() * h * 16 + (32L shl 20)
        val fallback = source && longest > 2560 && projected > available
        val full = minOf(longest, if (source && !fallback) 8256 else 2560)
        val limit = if (preview) minOf(1280, full) else full
        val rotation = exif?.rotationDegrees ?: 0
        val swapped = rotation % 180 != 0
        val fw = ((if (swapped) h else w) * full.toDouble() / longest).roundToInt().coerceAtLeast(1)
        val fh = ((if (swapped) w else h) * full.toDouble() / longest).roundToInt().coerceAtLeast(1)
        val plan = FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate), fw, fh)
        val ratio = limit.toFloat() / maxOf(full, plan.width, plan.height)
        val target = (full * ratio).roundToInt().coerceAtLeast(1)
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        opts.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        val fine = !preview && recipe.export.detailMode == DetailMode.FINE
        while (longest / (opts.inSampleSize * 2) >= target) opts.inSampleSize *= 2
        if (fine && opts.inSampleSize >= 2 && w.toLong() * h * 8 < available / 2) opts.inSampleSize /= 2
        val raw = requireNotNull(read(opts)) { "解码失败" }
        val bitmap = try {
            val scale = minOf(1f, target.toFloat() / maxOf(raw.width, raw.height))
            val matrix = Matrix().apply {
                setScale(if (exif?.isFlipped == true) -scale else scale, scale)
                postRotate(rotation.toFloat())
            }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        } catch (t: Throwable) {
            raw.recycle()
            throw t
        }
        if (raw !== bitmap) raw.recycle()
        val time = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)
            ?: captured?.let { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(it)) }
        val summary = exif?.let { ExportFrame.readExif(it) }
            ?: ExportFrame.ExifSummary(null, null, null, null, null, null)
        val photo = FinishPhoto(summary, time.orEmpty().take(10).replace(':', '-'), name,
            time.orEmpty().drop(11).take(8))
        return Decoded(bitmap, photo, time, limit.toFloat() / full,
            if (fallback) "内存预算不足，已降至社交档" else "", limit)
    }

    private fun render(input: Decoded, recipe: FinishRecipe): Bitmap {
        val result = PreviewShareExporter.renderRecipe(input.bitmap, recipe, input.photo, assets, input.scale)
        val longest = maxOf(result.width, result.height)
        if (longest <= input.limit) return result
        val scale = input.limit.toFloat() / longest
        return try {
            Bitmap.createScaledBitmap(result, (result.width * scale).roundToInt().coerceAtLeast(1),
                (result.height * scale).roundToInt().coerceAtLeast(1), true)
        } finally { result.recycle() }
    }

    // Keep one decoded comparison image while the user moves sliders. Only changes to
    // the source, canvas geometry or output size require another decode.
    internal fun previewSource(uri: Uri, name: String, recipe: FinishRecipe): Decoded =
        decode(uri, name, recipe, true, null)

    internal fun preview(input: Decoded, recipe: FinishRecipe): Bitmap = render(input, recipe)

    @Synchronized
    internal fun renderJpeg(
        uri: Uri, name: String, recipe: FinishRecipe, captured: Long?,
        warn: (String) -> Unit, checkpoint: () -> Unit,
    ): File {
        val input = decode(uri, name, recipe, false, captured)
        if (input.warning.isNotEmpty()) warn(input.warning)
        val output = try {
            checkpoint()
            render(input, recipe)
        } finally { input.bitmap.recycle() }
        val file = try {
            File.createTempFile("finish-", ".jpg", context.cacheDir)
        } catch (t: Throwable) {
            output.recycle()
            throw t
        }
        try {
            try {
                checkpoint()
                file.outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.JPEG, recipe.export.jpegQuality, it)) { "JPEG 编码失败" }
                }
            } finally { output.recycle() }
            ExifInterface(file).apply {
                input.timestamp?.let {
                    setAttribute(ExifInterface.TAG_DATETIME, it)
                    setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, it)
                }
                setAttribute(ExifInterface.TAG_ORIENTATION, "1")
                setAttribute(ExifInterface.TAG_USER_COMMENT, "N-Link Studio " + recipe.color.notice())
                saveAttributes()
            }
            checkpoint()
            return file
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    @Synchronized
    fun publish(
        uri: Uri, name: String, recipe: FinishRecipe, captured: Long?,
        warn: (String) -> Unit, checkpoint: () -> Unit,
    ): Uri {
        val file = renderJpeg(uri, name, recipe, captured, warn, checkpoint)
        try {
            val stem = name.substringAfterLast('/').substringBeforeLast('.').take(100)
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${stem}_finish_${FinishJson.fingerprint(recipe)}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NLinkStudio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val dest = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                checkNotNull(resolver.openOutputStream(dest)).use { out ->
                    file.inputStream().use { check(it.copyTo(out) == file.length()) }
                }
                checkpoint()
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(resolver.update(dest, values, null, null) == 1) { "发布成片失败" }
                return dest
            } catch (t: Throwable) {
                runCatching { resolver.delete(dest, null, null) }
                throw t
            }
        } finally { file.delete() }
    }
}
