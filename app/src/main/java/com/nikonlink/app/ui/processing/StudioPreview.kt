package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate

internal class StudioImage {
    var input by mutableStateOf<FinishIo.Decoded?>(null)
    var output by mutableStateOf<Bitmap?>(null)
    var error by mutableStateOf("")
    var rendering by mutableStateOf(false)
}

@Composable
internal fun rememberPreview(store: FinishStore, photo: Uri?, recipe: FinishRecipe, dragging: Boolean): StudioImage {
    val uri = photo ?: Uri.parse("android.resource://${store.context.packageName}/${R.raw.studio_sample}")
    val image = remember(uri) { StudioImage() }
    val current by rememberUpdatedState(recipe to dragging)
    // Geometry changes cancel this producer. Within a geometry, a single renderer
    // consumes the newest pending state; a continuous drag cannot starve it.
    LaunchedEffect(uri, recipe.layout.formatId, recipe.layout.ratio, recipe.marks.exifPlate, recipe.export.sizeMode) {
        image.rendering = true
        try {
            val input = withContext(Dispatchers.IO) {
                val decoded = store.io.previewSource(uri, if (photo == null) "Studio.png" else store.files.name(uri), recipe)
                if (photo != null) decoded else decoded.copy(photo = FinishPhoto(
                    com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary(
                        "Nikon Z 6II", "NIKKOR Z 24–70mm f/4 S", "35 mm", "f/8", "1/250 s", "100"),
                    "2026-12-12", "Studio.png", "07:15"))
            }
            image.input = input
            val layers = store.io.PreviewLayers(input)
            snapshotFlow { current }.conflate().collect { (next, fast) ->
                image.rendering = true
                try {
                    val result = withContext(Dispatchers.Default) { layers.render(next, fast) }
                    ensureActive()
                    // Discard a superseded final render, or a draft completed after release.
                    // Intermediate drag frames are ordered, never concurrently published.
                    if (current == (next to fast) || fast && current.second) {
                        image.output = result
                        image.error = ""
                    } else result.recycle()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    image.error = e.message ?: "预览失败，请重新选择照片"
                } finally { image.rendering = false }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            image.error = "内存不足，请更换照片"
        } catch (e: Exception) {
            image.error = e.message ?: "预览失败，请重新选择照片"
        } finally { image.rendering = false }
    }
    return image
}

@Composable
internal fun StudioPreview(
    image: StudioImage, modifier: Modifier, recipe: FinishRecipe, sample: Boolean,
    history: RecipeHistory, pick: () -> Unit, change: (RecipeHistory) -> Unit,
    edit: (FinishRecipe, String?) -> Unit,
    editingLayout: Boolean = false, gesture: (Boolean) -> Unit = {},
) {
    val c = NLinkTheme.colors
    var original by remember(image) { mutableStateOf(false) }
    val update by rememberUpdatedState(edit)
    val current by rememberUpdatedState(recipe)
    val onGesture by rememberUpdatedState(gesture)
    var dragStamp by rememberSaveable { mutableStateOf(false) }
    val wm = recipe.marks.watermark?.anchor == Anchor.FREE
    val stamp = recipe.marks.stamp?.anchor == Anchor.FREE
    val movingStamp = stamp && (!wm || dragStamp)
    val movingField = recipe.layout.activeField?.takeIf { editingLayout && recipe.layout.option("mode") == "free" }
    val bitmap = if (original) image.input?.bitmap else image.output
    Box(modifier.background(c.surfaceSunken), contentAlignment = Alignment.Center) {
        if (image.error.isNotBlank() && !original) {
            Text(image.error, Modifier.padding(NLinkSpacing.pageMargin), color = MaterialTheme.colorScheme.error)
        } else if (bitmap != null) {
            val ratio = bitmap.width.toFloat() / bitmap.height
            val drag = if (movingField == null && !wm && !stamp) Modifier else Modifier.pointerInput(movingStamp, movingField) {
                detectDragGestures(onDragStart = { onGesture(true) },
                    onDragEnd = { onGesture(false) }, onDragCancel = { onGesture(false) }) { change, _ ->
                    change.consume()
                    val x = (change.position.x / size.width).coerceIn(0f, 1f)
                    val y = (change.position.y / size.height).coerceIn(0f, 1f)
                    if (movingField != null) {
                        update(current.copy(layout = current.layout.move(movingField, x, y)), "plate.$movingField")
                        return@detectDragGestures
                    }
                    val m = current.marks
                    update(current.copy(marks = if (movingStamp)
                        m.copy(stamp = m.stamp?.copy(freeX = x, freeY = y))
                    else m.copy(watermark = m.watermark?.copy(freeX = x, freeY = y))), "position")
                }
            }
            Image(bitmap.asImageBitmap(), if (original) "原片" else "配方预览", Modifier.aspectRatio(ratio).then(drag))
        }
        if (image.rendering && bitmap == null) CircularProgressIndicator(Modifier.size(NLinkSpacing.space24))
        if (movingField != null) Text("拖动 · ${movingField.title}",
            Modifier.align(Alignment.TopEnd).padding(NLinkSpacing.inlineGap)
                .background(c.cardInverse, MaterialTheme.shapes.small).padding(NLinkSpacing.inlineGap),
            color = c.onInverse, style = MaterialTheme.typography.labelMedium)
        else if (wm || stamp) Text(if (movingStamp) "拖动印章" else "拖动水印",
            Modifier.align(Alignment.TopEnd).padding(NLinkSpacing.inlineGap)
                .background(c.cardInverse, MaterialTheme.shapes.small)
                .clickable(enabled = wm && stamp) { dragStamp = !dragStamp }
                .padding(NLinkSpacing.inlineGap), color = c.onInverse, style = MaterialTheme.typography.labelMedium)
        image.input?.warning?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.align(Alignment.BottomCenter).background(c.cardInverse).padding(NLinkSpacing.tightGap),
                color = c.onInverse, style = MaterialTheme.typography.labelSmall)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.blockGap),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = pick).height(NLinkSpacing.space48),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap)) {
            Icon(painterResource(R.drawable.ic_nav_album), null, Modifier.size(NLinkSpacing.space20))
            Text(if (sample) "AI 样片" else "换照片", style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(NLinkSpacing.space16))
        }
        IconButton({ change(history.undo()) }, enabled = history.canUndo) {
            Icon(painterResource(R.drawable.ic_studio_undo), "撤销", Modifier.size(NLinkSpacing.space20))
        }
        IconButton({ change(history.redo()) }, enabled = history.canRedo) {
            Icon(painterResource(R.drawable.ic_studio_redo), "重做", Modifier.size(NLinkSpacing.space20))
        }
        Row(Modifier.weight(1f).height(NLinkSpacing.space48).pointerInput(image) {
            detectTapGestures(onPress = {
                original = true
                try { tryAwaitRelease() } finally { original = false }
            })
        }, horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_studio_compare), null, Modifier.size(NLinkSpacing.space20))
            Spacer(Modifier.width(NLinkSpacing.tightGap))
            Text(if (original) "查看原片" else "按住对比", style = MaterialTheme.typography.labelLarge)
        }
    }
}
