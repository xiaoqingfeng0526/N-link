package com.nikonlink.app.ui.processing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.util.Locale
import kotlin.math.roundToInt

internal enum class SliderTint {
    GRAY, WARM, GREEN_MAGENTA, SATURATION;
    fun colors() = when (this) {
        GRAY -> listOf(Color(0xFF868686), Color(0xFF868686))
        WARM -> listOf(Color(0xFF6859E5), Color(0xFF929292), Color(0xFFE7CF45))
        GREEN_MAGENTA -> listOf(Color(0xFF3FA953), Color(0xFF929292), Color(0xFFD767D3))
        SATURATION -> listOf(Color(0xFF777777), Color(0xFF929292), Color(0xFFAABB45), Color(0xFFDA6546))
    }
}

@Composable
internal fun GalleryLight(ui: EditorUi, c: ColorLayer, save: (ColorLayer, String?) -> Unit) {
    val a = c.adjust
    val b = a.basic
    fun set(next: BasicAdjust, group: String, legacy: Adjust = a) = save(c.copy(adjust = legacy.copy(basic = next)), group)
    GalleryScale(ui, "曝光度", b.exposure, -5f..5f, ev = true) { set(b.copy(exposure = it), "exposure") }
    GalleryScale(ui, "对比度", if (a.contrast == 0f) b.contrast else a.contrast * 100f) {
        set(b.copy(contrast = it), "contrast", a.copy(contrast = 0f))
    }
    GalleryScale(ui, "高光", b.highlights) { set(b.copy(highlights = it), "highlights") }
    GalleryScale(ui, "阴影", b.shadows) { set(b.copy(shadows = it), "shadows") }
    GalleryScale(ui, "白色色阶", b.whites) { set(b.copy(whites = it), "whites") }
    GalleryScale(ui, "黑色色阶", b.blacks) { set(b.copy(blacks = it), "blacks") }
    if (a.brightness != 0f) {
        GalleryScale(ui, "旧版亮度", a.brightness * 100f) {
            save(c.copy(adjust = a.copy(brightness = it / 100f)), "brightness")
        }
    }
}

@Composable
internal fun GalleryColor(
    ui: EditorUi, c: ColorLayer, canSample: Boolean, onSample: () -> Unit, save: (ColorLayer, String?) -> Unit,
) {
    val a = c.adjust
    val b = a.basic
    fun set(next: BasicAdjust, group: String, legacy: Adjust = a) = save(c.copy(adjust = legacy.copy(basic = next)), group)
    var whiteBalance by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("白平衡", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Box(Modifier.weight(1.35f)) {
            TextButton(onClick = { whiteBalance = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(if (b.sample != BalanceSample() || b.temperature != 0f || b.tint != 0f) "自定义" else "原照设置",
                    maxLines = 1, style = MaterialTheme.typography.labelMedium)
                Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(15.dp))
            }
            DropdownMenu(whiteBalance, { whiteBalance = false }) {
                DropdownMenuItem(text = { Text("原照设置") }, onClick = {
                    set(b.copy(sample = BalanceSample(), temperature = 0f, tint = 0f), "wb.reset")
                    whiteBalance = false
                })
                if (b.sample != BalanceSample()) DropdownMenuItem(text = { Text("清除取样") }, onClick = {
                    set(b.copy(sample = BalanceSample()), "wb.sample")
                    whiteBalance = false
                })
            }
        }
        IconButton(onClick = onSample, enabled = canSample, modifier = Modifier.width(39.dp)) {
            Icon(painterResource(R.drawable.ic_gallery_eyedropper_r2), "白平衡吸管", Modifier.size(20.dp))
        }
    }
    GalleryScale(ui, "色温", b.temperature, tint = SliderTint.WARM) { set(b.copy(temperature = it), "temperature") }
    GalleryScale(ui, "色调", b.tint, tint = SliderTint.GREEN_MAGENTA) { set(b.copy(tint = it), "tint") }
    GalleryScale(ui, "自然饱和度", b.vibrance, tint = SliderTint.SATURATION) { set(b.copy(vibrance = it), "vibrance") }
    GalleryScale(ui, "饱和度", if (a.saturation == 0f) b.saturation else a.saturation * 100f,
        tint = SliderTint.SATURATION) { set(b.copy(saturation = it), "saturation", a.copy(saturation = 0f)) }
}

private fun Float.displayValue(ev: Boolean): String {
    if (ev) {
        val display = String.format(Locale.US, "%+.2f", this)
        return if (display == "+0.00" || display == "-0.00") "0.00" else display
    }
    val shown = roundToInt()
    return if (shown > 0) "+" + shown else shown.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryScale(
    ui: EditorUi, title: String, value: Float, range: ClosedFloatingPointRange<Float> = -100f..100f,
    ev: Boolean = false, tint: SliderTint = SliderTint.GRAY, update: (Float) -> Unit,
) {
    val gesture = LocalStudioGesture.current
    var dragging by remember { mutableStateOf(false) }
    val stop by rememberUpdatedState {
        if (dragging) {
            dragging = false
            gesture(false)
        }
    }
    DisposableEffect(Unit) { onDispose { stop() } }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value.displayValue(ev), Modifier.clickable {
                ui.numeric = if (ev) String.format(Locale.US, "%.2f", value) else value.roundToInt().toString()
                ui.precision = GalleryPrecision(title, range, ev, update)
            }.semantics { contentDescription = title + "数值" }.padding(horizontal = 4.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = value.coerceIn(range),
            onValueChange = {
                if (!dragging) {
                    dragging = true
                    gesture(true)
                }
                update(it)
            },
            modifier = Modifier.fillMaxWidth().height(29.dp).semantics { contentDescription = title + "滑杆" },
            valueRange = range, onValueChangeFinished = stop,
            thumb = {
                Box(Modifier.size(17.dp).background(Color(0xFF232323), CircleShape)
                    .border(if (dragging) 2.6.dp else 1.35.dp, Color(0xFFD3D3D3), CircleShape))
            },
            track = {
                Canvas(Modifier.fillMaxWidth().height(7.dp)) {
                    val cy = center.y
                    val pivot = ((0f - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f) * size.width
                    drawLine(Brush.horizontalGradient(tint.colors()), Offset(0f, cy), Offset(size.width, cy), 1.dp.toPx())
                    drawLine(Color(0xFFB8B8B8), Offset(pivot, cy - 2.dp.toPx()),
                        Offset(pivot, cy + 2.dp.toPx()), .75.dp.toPx())
                    val now = ((value.coerceIn(range) - range.start) / (range.endInclusive - range.start)) * size.width
                    if (dragging && tint == SliderTint.GRAY) drawLine(Color.White.copy(alpha = .75f),
                        Offset(pivot, cy), Offset(now, cy), 1.dp.toPx())
                }
            },
        )
    }
}

internal data class GalleryPrecision(
    val label: String,
    val range: ClosedFloatingPointRange<Float>,
    val ev: Boolean,
    val update: (Float) -> Unit,
)

/** The modal follows the editor session, not the parameter rail that can relocate on a resize. */
@Composable
internal fun GalleryPrecisionDialog(ui: EditorUi) {
    val target = ui.precision ?: return
    val valid = ui.numeric.trim().replace(',', '.').toFloatOrNull()
        ?.takeIf { it.isFinite() && it in target.range }
    AlertDialog(onDismissRequest = { ui.precision = null }, title = { Text(target.label) },
        text = {
            OutlinedTextField(ui.numeric, { ui.numeric = it.take(8) }, label = {
                Text(if (target.ev) "−5 至 +5 EV" else "−100 至 +100")
            }, isError = valid == null, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (target.ev) KeyboardType.Decimal else KeyboardType.Ascii))
        },
        confirmButton = { TextButton({ valid?.let(target.update); ui.precision = null }, enabled = valid != null) { Text("确定") } },
        dismissButton = {
            Row {
                TextButton({ target.update(0f); ui.precision = null }) { Text("归零") }
                TextButton({ ui.precision = null }) { Text("取消") }
            }
        })
}
