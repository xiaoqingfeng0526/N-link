package com.nikonlink.app.ui.transfer

import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.AlbumSource
import com.nikonlink.app.camera.gallery.PhotoFilter
import com.nikonlink.app.camera.gallery.studio.finish.FinishProgress47
import com.nikonlink.app.camera.gallery.studio.finish.sourceUri
import com.nikonlink.app.ui.processing.ProcessingTile47
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

private val previewQueue92 = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun rememberPending92(state: TransferUiState, aliases: Map<String, String>): PendingLayout92 {
    if (state.activeAlbum != AlbumSource.LOCAL || state.multiSelectMode || state.studioPick ||
        state.localFolder != null || state.photoFilter != PhotoFilter.ALL) return PendingLayout92()
    val updates = remember { FinishProgress47.state.map { it.pendingPhotos92() }.distinctUntilChanged() }
    val rows by updates.collectAsStateWithLifecycle(initialValue = emptyList())
    if (rows.isEmpty()) return PendingLayout92()
    val handles = remember(state.photos) { state.photos.mapTo(hashSetOf()) { it.handle } }
    return remember(rows, handles, aliases) { pendingLayout92(rows, handles, aliases, ::sourceUri) }
}

/** No PTP, full RAW rendering, media publishing or persistent URI-keyed cache. */
private suspend fun readThumbnail92(context: Context, source: String): Bitmap? =
    withContext(previewQueue92) {
        suspendCancellableCoroutine { cont ->
            val stop = CancellationSignal()
            cont.invokeOnCancellation { stop.cancel() }
            val bitmap = try {
                stop.throwIfCanceled()
                val uri = Uri.parse(source)
                val size = Size(192, 192)
                when (uri.scheme) {
                    "file" -> {
                        require(uri.authority.isNullOrEmpty() && uri.query == null && uri.fragment == null)
                        val file = File(requireNotNull(uri.path))
                        require(privateSource92(context.noBackupFilesDir, file))
                        ThumbnailUtils.createImageThumbnail(file, size, stop)
                    }
                    "content" -> context.contentResolver.loadThumbnail(uri, size, stop)
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // Provider unavailable, permissions changed or original no longer retained.
            } catch (_: OutOfMemoryError) {
                null // Never retry a thumbnail by decoding the full frame.
            }
            if (cont.isActive) cont.resume(bitmap)
        }
    }

@Composable
internal fun PendingImage92(source: String, ticket: String) {
    val context = LocalContext.current.applicationContext
    // A URI may be reused on the next job. Reset immediately, before launching any reads.
    var bitmap by remember(source, ticket) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(source, ticket) { bitmap = readThumbnail92(context, source) }
    bitmap?.let {
        Image(bitmap = remember(it) { it.asImageBitmap() }, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().testTag("pending-image92"))
    }
}

@Composable
internal fun PendingTiles92(photos: List<PendingPhoto92>, onPending: (String) -> Unit,
    incoming:(androidx.compose.foundation.lazy.LazyListScope.(Boolean,()->Unit)->Unit)?=null,
    queue:()->Unit={}) {
    if (photos.isEmpty() && incoming==null) return
    val compact = LocalConfiguration.current.screenHeightDp < 480
    LazyRow(
        Modifier.fillMaxWidth().testTag("pending-row92"),
        contentPadding = PaddingValues(horizontal = NLinkSpacing.pageMargin, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        incoming?.invoke(this,compact,queue)
        items(photos, key = { it.source }) { item ->
            Box(
                Modifier.size(width = 110.dp, height = if (compact) 54.dp else 94.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(NLinkTheme.colors.surfaceSunken)
                    .testTag("pending-photo92")
                    .clickable(role = Role.Button, onClickLabel = "查看原片") { onPending(item.source) }
                    .semantics { contentDescription = item.name },
            ) {
                PendingImage92(item.source, item.ticket)
                ProcessingTile47(item.source, Modifier.matchParentSize())
            }
        }
    }
}
