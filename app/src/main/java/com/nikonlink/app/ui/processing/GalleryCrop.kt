package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.PhotoCrop
import java.util.Locale
import kotlin.math.*

@Composable
internal fun GalleryCropTools(crop: PhotoCrop, update: (PhotoCrop) -> Unit, showingResult: Boolean,
                              toggleResult: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ update(crop.copy(turns = (crop.turns + 3) % 4)) }) { Text("左转 90°") }
        TextButton({ update(crop.copy(turns = (crop.turns + 1) % 4)) }) { Text("右转 90°") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ update(crop.copy(flipX = !crop.flipX)) }) { Text(if (crop.flipX) "取消水平翻转" else "水平翻转") }
        TextButton({ update(crop.copy(flipY = !crop.flipY)) }) { Text(if (crop.flipY) "取消垂直翻转" else "垂直翻转") }
    }
    Text(String.format(Locale.ROOT, "拉直 %+.1f°", crop.straighten))
    Slider(crop.straighten, { v ->
        val angle = round(v * 10f) / 10f
        update(crop.copy(straighten = if (angle == 0f) 0f else angle))
    }, valueRange = -45f..45f, modifier = Modifier.semantics { contentDescription = "裁剪拉直角度" })
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(toggleResult) { Text(if (showingResult) "返回裁剪框" else "预览裁剪结果") }
        TextButton({ update(PhotoCrop()) }) { Text("复位裁剪") }
    }
}

@Composable
internal fun GalleryCropPicture(image: Bitmap, crop: PhotoCrop, update: (PhotoCrop) -> Unit, modifier: Modifier) {
    val bitmap = remember(image) { image.asImageBitmap() }
    val draft by rememberUpdatedState(crop)
    val write by rememberUpdatedState(update)
    fun fit(w: Float, h: Float): Rect {
        val ratio = min(w / bitmap.width, h / bitmap.height)
        val dw = bitmap.width * ratio
        val dh = bitmap.height * ratio
        return Rect(Offset((w - dw) * .5f, (h - dh) * .5f), Size(dw, dh))
    }
    Canvas(modifier.semantics { contentDescription = "裁剪框：拖动角点或移动框" }
        .pointerInput(bitmap) {
            var base = PhotoCrop()
            var start = Offset.Zero
            var accumulated = Offset.Zero
            var mode = -1
            var fitted = Rect.Zero
            detectDragGestures(
                onDragStart = {
                    fitted = fit(size.width.toFloat(), size.height.toFloat())
                    if (fitted.width <= 0 || fitted.height <= 0) return@detectDragGestures
                    base = draft
                    start = Offset((it.x - fitted.left) / fitted.width, (it.y - fitted.top) / fitted.height)
                    accumulated = Offset.Zero
                    val candidates = listOf(Offset(base.left, base.top), Offset(base.right, base.top),
                        Offset(base.left, base.bottom), Offset(base.right, base.bottom))
                    val close = candidates.indices.minBy { (start - candidates[it]).getDistanceSquared() }
                    val pixel = start - candidates[close]
                    mode = if (hypot(pixel.x * fitted.width, pixel.y * fitted.height) < 44.dp.toPx()) close
                    else if (start.x in base.left..base.right && start.y in base.top..base.bottom) 4 else -1
                },
                onDrag = { change, delta ->
                    if (mode >= 0) {
                        change.consume()
                        accumulated += Offset(delta.x / fitted.width, delta.y / fitted.height)
                        val dx = accumulated.x
                        val dy = accumulated.y
                        val next = if (mode == 4) {
                            val x = dx.coerceIn(-base.left, 1f - base.right)
                            val y = dy.coerceIn(-base.top, 1f - base.bottom)
                            base.copy(left = base.left + x, right = base.right + x,
                                top = base.top + y, bottom = base.bottom + y)
                        } else {
                            val minSide = .018f
                            val left = if (mode % 2 == 0) (base.left + dx).coerceIn(0f, max(0f, base.right - minSide)) else base.left
                            val right = if (mode % 2 == 1) (base.right + dx).coerceIn(min(1f, base.left + minSide), 1f) else base.right
                            val top = if (mode < 2) (base.top + dy).coerceIn(0f, max(0f, base.bottom - minSide)) else base.top
                            val bottom = if (mode >= 2) (base.bottom + dy).coerceIn(min(1f, base.top + minSide), 1f) else base.bottom
                            base.copy(left = left, top = top, right = right, bottom = bottom)
                        }
                        write(next)
                    }
                },
            )
        }) {
        val frame = fit(size.width, size.height)
        if (frame.width < 1f || frame.height < 1f) return@Canvas
        drawImage(bitmap, dstOffset = IntOffset(frame.left.roundToInt(), frame.top.roundToInt()),
            dstSize = IntSize(frame.width.roundToInt(), frame.height.roundToInt()))
        val l = frame.left + frame.width * crop.left; val r = frame.left + frame.width * crop.right
        val t = frame.top + frame.height * crop.top; val b = frame.top + frame.height * crop.bottom
        val shade = Color.Black.copy(alpha = .61f)
        drawRect(shade, frame.topLeft, Size(frame.width, t - frame.top))
        drawRect(shade, Offset(frame.left, b), Size(frame.width, frame.bottom - b))
        drawRect(shade, Offset(frame.left, t), Size(l - frame.left, b - t))
        drawRect(shade, Offset(r, t), Size(frame.right - r, b - t))
        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(1.2.dp.toPx()))
        for (i in 1..2) {
            val x = l + (r-l) * i / 3; val y = t + (b-t) * i / 3
            drawLine(Color.White.copy(alpha = .55f), Offset(x,t), Offset(x,b))
            drawLine(Color.White.copy(alpha = .55f), Offset(l,y), Offset(r,y))
        }
        for (at in listOf(Offset(l,t), Offset(r,t), Offset(l,b), Offset(r,b))) drawCircle(Color.White, 3.dp.toPx(), at)
    }
}