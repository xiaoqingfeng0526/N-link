package com.nikonlink.app.ui.processing

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.nikonlink.app.camera.gallery.studio.finish.StillFormat129
import java.io.File

/** Owns the renderer's private output. Only cache/share is exposed to receivers. */
internal object GalleryShare153 {
    private val pngHeader = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val jpegHeader = byteArrayOf(-1, -40, -1)
    private const val PREFIX = "gallery-share-"

    fun chooser(context: Context, format: StillFormat129, rendered: File,
                checkpoint: () -> Unit): Intent =
        prepare(context, format, rendered, { file ->
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }, checkpoint)

    internal fun prepare(context: Context, format: StillFormat129, rendered: File,
                         uriFor: (File) -> Uri, checkpoint: () -> Unit): Intent {
        try {
            checkpoint()
            val png = format == StillFormat129.PNG
            val mime = if (png) "image/png" else "image/jpeg"
            val header = if (png) pngHeader else jpegHeader
            val size = rendered.length()
            check(size > header.size && rendered.inputStream().use { input ->
                header.all { input.read() == (it.toInt() and 255) }
            }) { "成片与所选格式不符，未分享。" }
            val directory = File(context.cacheDir, "share")
            check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
            val cutoff = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
            directory.listFiles()?.filter {
                it.isFile && it.name.startsWith(PREFIX) && it.lastModified() < cutoff
            }?.forEach { it.delete() }
            val output = File.createTempFile(PREFIX, if (png) ".png" else ".jpg", directory)
            try {
                // Both files are private and normally on the same volume. A rename
                // avoids reading and writing a second complete 45MP PNG.
                if (!rendered.renameTo(output)) {
                    rendered.inputStream().use { src ->
                        output.outputStream().use { dst ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                checkpoint()
                                val count = src.read(buffer)
                                if (count < 0) break
                                check(count > 0)
                                dst.write(buffer, 0, count)
                            }
                        }
                    }
                }
                check(output.length() == size)
                checkpoint()
                val uri = uriFor(output)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData(if (png) "N-Link PNG" else "N-Link JPEG", arrayOf(mime), ClipData.Item(uri))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                return Intent.createChooser(send, "系统分享").also { checkpoint() }
            } catch (failure: Throwable) {
                output.delete()
                throw failure
            }
        } finally {
            rendered.delete()
        }
    }
}
