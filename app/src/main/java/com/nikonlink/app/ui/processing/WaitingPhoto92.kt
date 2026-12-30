package com.nikonlink.app.ui.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import com.nikonlink.app.camera.gallery.studio.finish.StudioPhoto
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.*

/** Display only. The navigation owner chooses the current ticket and opens the editor after publication. */
internal data class WaitingStatus92(val title: String, val note: String, val busy: Boolean, val retry: Boolean = false)

internal fun waitingStatus92(state: String, progress: FinishItem47?, failure: String?): WaitingStatus92 {
    val reason = failure?.trim()?.takeIf { it.isNotEmpty() }?.take(180)
    val stage = progress?.takeIf { it.state == "running" && it.label.isNotBlank() }
    return when (state) {
        "loading" -> WaitingStatus92("正在读取出片状态", "", true)
        "queued" -> WaitingStatus92("正在排队", "出片完成后自动进入编辑", true)
        "running" -> {
            val title = when {
                stage == null -> "正在出片"
                stage.total > 0 && stage.completed in 0..stage.total -> stage.progressLabel
                else -> stage.label
            }
            WaitingStatus92(title, "出片完成后自动进入编辑", true)
        }
        "blocked_base" -> WaitingStatus92("出片已暂停", reason ?: "请在出片队列中检查所需资源", false, true)
        "blocked_pair" -> WaitingStatus92("出片已暂停", reason ?: "等待快速版恢复", false)
        "waiting_pair" -> WaitingStatus92("等待配对照片", reason ?: "收到配对照片后继续", false)
        "failed" -> WaitingStatus92("出片失败", reason ?: "请在出片队列中查看原因或重试", false, true)
        "cancelled" -> WaitingStatus92("已取消出片", "可返回图库", false)
        "done" -> WaitingStatus92("出片完成", "", false)
        else -> WaitingStatus92("暂时无法编辑", reason ?: "请返回图库查看出片状态", false)
    }
}

private val hash92 = Regex("[0-9a-f]{64}")
private val studioFile92 = Regex("(camera-v47-[0-9a-f]{64}-[0-9a-f]{64}[.]jpg|unpaired47-[0-9a-f]{64}[.](jpg|nef))")

/** Read-only path checks, not a source-identity proof for editing, pairing or publication.
 * Do not acquire the capture journal's writer lock, scan its entries or load recipe bytes. */
internal fun waitingFile92(cache: File, noBackup: File, file: File): Boolean = try {
    val dir = file.parentFile
    val journal = File(noBackup, CaptureSourceJournal11.DIRECTORY)
    when {
        !file.isAbsolute || dir == null || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) ||
            !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) || file.length() <= 0L -> false
        dir == File(cache, "studio-source") -> studioFile92.matches(file.name) &&
            file.canonicalFile == File(File(cache.canonicalFile, "studio-source"), file.name)
        dir.parentFile != journal || !hash92.matches(dir.name) ||
            file.name !in setOf("origin.jpg", "origin.nef") ||
            !Files.isDirectory(journal.toPath(), NOFOLLOW_LINKS) ||
            file.canonicalFile != File(File(noBackup.canonicalFile, journal.name), dir.name + "/" + file.name) -> false
        else -> {
            val record = File(dir, "source-v1")
            Files.isRegularFile(record.toPath(), NOFOLLOW_LINKS) && record.length() in 2L..(512L * 1024 + 2048L) &&
                DataInputStream(Files.newInputStream(record.toPath(), NOFOLLOW_LINKS).buffered()).use { input ->
                    input.readInt() in 0x4e4c3131..0x4e4c3133 && input.readUTF() == dir.name &&
                        hash92.matches(input.readUTF()) && input.readLong() == file.length() &&
                        input.readUTF().let { name ->
                            name.length in 1..128 && name.none { it=='/' || it=='\\' || it.isISOControl() } &&
                                if (file.name == "origin.nef") name.endsWith(".nef", true)
                                else name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)
                        }
                }
        }
    }
} catch (_: Exception) { false }

private const val edge92 = 768
private val waitingLane92 = Dispatchers.IO.limitedParallelism(1)

internal fun waitingSize92(w: Int, h: Int): Pair<Int,Int> {
    require(w in 1..65535 && h in 1..65535)
    val longest = maxOf(w,h)
    if (longest <= edge92) return w to h
    fun dimension(n: Int) = ((n * edge92 + longest / 2) / longest).coerceAtLeast(1)
    return dimension(w) to dimension(h)
}

private fun waitingNef92(context: Context, uri: Uri, signal: CancellationSignal): Bitmap? {
    val exif = context.contentResolver.openFileDescriptor(uri, "r", signal)?.use {
        ExifInterface(it.fileDescriptor).let { e ->
            val size = e.thumbnailRange?.getOrNull(1) ?: return null
            if (size !in 1L..(2L shl 20)) return null
            Triple(e.thumbnail ?: return null, e.isFlipped, e.rotationDegrees)
        }
    } ?: return null
    signal.throwIfCanceled()
    val bytes = exif.first
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val edge = maxOf(options.outWidth, options.outHeight)
    if (edge !in 1..65535) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (edge > edge92 * options.inSampleSize) options.inSampleSize *= 2
    val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    if (!exif.second && exif.third == 0) return image
    val transform = Matrix().apply {
        if (exif.second) setScale(-1f,1f)
        postRotate(exif.third.toFloat())
    }
    return Bitmap.createBitmap(image, 0, 0, image.width, image.height, transform, true)
}

private fun waitingBitmap92(context: Context, photo: StudioPhoto, signal: CancellationSignal): Bitmap? {
    signal.throwIfCanceled()
    val uri = photo.uri
    val resolver = context.contentResolver
    val privateFile = when (uri.scheme) {
        "file" -> {
            if (!uri.authority.isNullOrEmpty() || uri.query != null || uri.fragment != null) return null
            File(uri.path ?: return null).takeIf {
                waitingFile92(context.cacheDir, context.noBackupFilesDir, it)
            } ?: return null
        }
        "content" -> {
            // MediaStore supplies an oriented, sampled thumbnail. Do not rotate the returned bitmap twice.
            val cached = try { resolver.loadThumbnail(uri, Size(edge92, edge92), signal) }
                catch (_: Exception) { signal.throwIfCanceled(); null }
            if (cached != null) {
                val (w,h) = waitingSize92(cached.width,cached.height)
                return if (w == cached.width && h == cached.height) cached
                    else Bitmap.createScaledBitmap(cached, w, h, true)
            }
            null
        }
        else -> return null
    }
    signal.throwIfCanceled()
    if (photo.name.endsWith(".nef",true) || uri.lastPathSegment?.endsWith(".nef",true) == true)
        return waitingNef92(context, uri, signal)
    val source = if (privateFile == null) ImageDecoder.createSource(resolver, uri)
        else ImageDecoder.createSource(privateFile)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        signal.throwIfCanceled()
        require(info.mimeType in setOf("image/jpeg", "image/heic", "image/heif", "image/png", "image/webp", "image/avif"))
        val (w,h) = waitingSize92(info.size.width, info.size.height)
        decoder.setTargetSize(w,h)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

private val tools92 = listOf(
    "动作" to R.drawable.ic_lv_reset, "预设" to R.drawable.ic_studio_filter,
    "裁剪" to R.drawable.ic_studio_frame, "编辑" to R.drawable.ic_studio_adjust,
    "蒙版" to R.drawable.ic_studio_layers, "移除" to R.drawable.ic_studio_pen,
)

@Composable
private fun WaitingTools92(side: Boolean) {
    val scroll = rememberScrollState()
    val style = Modifier.testTag("WaitingTools92").clip(RoundedCornerShape(5.dp)).background(Color(0xff232323))
    val item: @Composable (Pair<String,Int>) -> Unit = { (title, icon) ->
        val size = if (side) Modifier.fillMaxWidth().height(70.dp) else Modifier.width(54.dp).fillMaxHeight()
        Column(size.clearAndSetSemantics {
            testTag = "WaitingDisabled92-" + title
            contentDescription = title
            role = Role.Button
            disabled()
        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val tint = Color(0xff939393)
            Icon(painterResource(icon), null, Modifier.size(21.dp), tint)
            Text(title, color = tint, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
        }
    }
    if (side) Column(style.fillMaxWidth().verticalScroll(scroll)) { tools92.forEach { item(it) } }
    else Row(style.fillMaxHeight().horizontalScroll(scroll)) { tools92.forEach { item(it) } }
}

private data class WaitingThumb92(val bitmap: Bitmap?)

@Composable
private fun WaitingCanvas92(photo: StudioPhoto, status: WaitingStatus92, onBack: () -> Unit, modifier: Modifier, onRetry: (() -> Unit)?) {
    val context = LocalContext.current.applicationContext
    // Reset the state synchronously when the source changes. A stale completion cannot draw over a new photo.
    val thumb = key(photo.source, photo.uri, photo.name) {
        val signal = remember { CancellationSignal() }
        DisposableEffect(signal) { onDispose { signal.cancel() } }
        produceState<WaitingThumb92?>(null, signal) {
            val bitmap = withContext(waitingLane92) {
                try { waitingBitmap92(context, photo, signal) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                catch (_: OutOfMemoryError) { null } // Queue owns memory priority. No full-size retry.
            }
            ensureActive()
            if (!signal.isCanceled) value = WaitingThumb92(bitmap)
        }.value
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = thumb?.bitmap
        if (image != null) {
            Image(image.asImageBitmap(), "低分辨率预览", Modifier.fillMaxSize().testTag("WaitingImage92"), contentScale = ContentScale.Fit)
        } else if (thumb != null) {
            Text("暂无可用预览", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(54.dp)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.65f), Color.Transparent))),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回图库", tint = Color.White) }
            Text(photo.name, Modifier.weight(1f), color=Color.White, maxLines=1,
                overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.labelLarge)
            IconButton({}, enabled=false) { Icon(painterResource(R.drawable.ic_share), "分享与导出", tint=Color.Gray) }
            IconButton({}, enabled=false) { Icon(painterResource(R.drawable.ic_more), "更多操作", tint=Color.Gray) }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(horizontal=12.dp, vertical=10.dp)
            .background(Color(0xe1232323), RoundedCornerShape(16.dp))
            .semantics(mergeDescendants = true) {
                if (!status.busy) liveRegion = LiveRegionMode.Polite
                stateDescription = "只读预览"
            }.padding(horizontal=16.dp,vertical=10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if (status.busy) CircularProgressIndicator(
                modifier = Modifier.size(24.dp).clearAndSetSemantics { testTag = "WaitingSpin92" },
                color=Color.White, strokeWidth=2.dp)
            Column(Modifier.weight(1f, fill=false)) {
                Text(status.title, color=Color.White, style=MaterialTheme.typography.labelLarge,
                    maxLines=1, overflow=TextOverflow.Ellipsis)
                if (status.note.isNotEmpty()) Text(status.note, color=Color.LightGray,
                    style=MaterialTheme.typography.bodySmall, maxLines=2, overflow=TextOverflow.Ellipsis)
            }
            if (status.retry && onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.testTag("WaitingRetry92")) {
                    Text("重试",color = Color(0xff9ecaff))
                }
            }
        }
    }
}

@Composable
internal fun WaitingPhoto92(
    photo: StudioPhoto, state: String, onBack: () -> Unit, modifier: Modifier = Modifier,
    progress: FinishItem47? = null, failure: String? = null, onRetry: (() -> Unit)? = null,
) {
    val status = waitingStatus92(state, progress, failure)
    BoxWithConstraints(modifier.fillMaxSize().testTag("WaitingPhoto92").background(Color.Black)) {
        val layout = galleryGeometry(maxWidth, maxHeight, GalleryPage.MAIN)
        // Same canvas on resize. Only the reserved rail inset and its anchor change.
        val inset = if (layout.side) Modifier.padding(end = layout.main) else Modifier.padding(bottom = layout.main)
        WaitingCanvas92(photo, status, onBack, Modifier.fillMaxSize().then(inset), onRetry)
        val anchor = if (layout.side) Modifier.align(Alignment.CenterEnd).width(layout.main).fillMaxHeight()
            else Modifier.align(Alignment.BottomCenter).height(layout.main).fillMaxWidth()
        Box(anchor, contentAlignment = Alignment.Center) { WaitingTools92(layout.side) }
    }
}
