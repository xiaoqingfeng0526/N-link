package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.export.Np3Parser
import com.nikonlink.app.camera.gallery.studio.FormatId
import com.nikonlink.app.camera.gallery.studio.FramePalette
import com.nikonlink.app.camera.gallery.studio.FramePresets
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable
internal fun Hint(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = NLinkSpacing.tightGap))
}

@Composable
internal fun <T> Choices(values: List<T>, current: T, label: (T) -> String, select: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
        values.forEach { NLinkChip(label(it), it == current, { select(it) }, borderWidth = Dp.Hairline) }
    }
}

internal val LocalStudioGesture = compositionLocalOf<(Boolean) -> Unit> { {} }

@Composable
internal fun Scale(title: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
                  enabled: Boolean = true, reset: (() -> Unit)? = null, ev: Boolean = false, update: (Float) -> Unit) {
    val factor = if (ev || range.endInclusive == 1f) 100 else 1
    val percent = (factor * value).roundToInt()
    var typing by remember(title) { mutableStateOf(false) }
    val lower = (range.start * factor).roundToInt()
    val upper = (range.endInclusive * factor).roundToInt()
    val gesture = LocalStudioGesture.current
    var moving by remember { mutableStateOf(false) }
    val finish by rememberUpdatedState {
        if (moving) {
            moving = false
            gesture(false)
        }
    }
    DisposableEffect(Unit) { onDispose { finish() } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(if (title.length <= 3) NLinkSpacing.space48 else NLinkSpacing.space64 + NLinkSpacing.space16),
            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        Slider(value.coerceIn(range), {
            if (!moving) {
                moving = true
                gesture(true)
            }
            update(it)
        }, Modifier.weight(1f).padding(horizontal = NLinkSpacing.inlineGap),
            enabled = enabled, valueRange = range, onValueChangeFinished = finish)
        Text(if (!enabled) "—" else if (ev) String.format(java.util.Locale.US, "%.2f EV", value) else "$percent%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(NLinkSpacing.space64).clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(enabled) { typing = true }
                .padding(vertical = NLinkSpacing.rowGap), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (reset != null) TextButton(reset, contentPadding = PaddingValues(horizontal = NLinkSpacing.space4)) { Text("归零") }
    }
    if (typing) {
        var number by remember { mutableStateOf(if (ev) String.format(java.util.Locale.US, "%.2f", value) else percent.toString()) }
        val valid = (if (ev) number.toFloatOrNull()?.takeIf { it.isFinite() && it in range }
            else number.toIntOrNull()?.takeIf { it in lower..upper }?.toFloat()?.div(factor))
        AlertDialog(onDismissRequest = { typing = false }, title = { Text(title) },
            text = {
                OutlinedTextField(number, { number = it.take(5) }, singleLine = true,
                    label = { Text(if (ev) "-5 至 +5 EV" else "$lower 至 $upper %") }, isError = valid == null,
                    keyboardOptions = KeyboardOptions(keyboardType = if (lower < 0) KeyboardType.Ascii else KeyboardType.Number))
            }, confirmButton = {
                NLinkActionButton(onClick = { valid?.let(update); typing = false }, enabled = valid != null) {
                    Text("确定")
                }
            }, dismissButton = { NLinkActionButton(onClick = { typing = false }) { Text("取消") } })
    }
}

@Composable
internal fun <T> Samples(
    values: List<T>, selected: T?, bitmaps: List<Bitmap>, label: (T) -> String,
    fit: Boolean = false, onLong: ((T) -> Unit)? = null,
    thumbnail: (@Composable (T) -> Unit)? = null, select: (T) -> Unit,
) {
    val c = NLinkTheme.colors
    val activeIndex = values.indexOf(selected)
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = (activeIndex - 1).coerceAtLeast(0))
    LaunchedEffect(activeIndex) {
        if (activeIndex < 0) return@LaunchedEffect
        val bounds = scroll.layoutInfo
        val visible = bounds.visibleItemsInfo.find { it.index == activeIndex }
        if (visible == null || visible.offset < 0 || visible.offset + visible.size > bounds.viewportEndOffset) {
            scroll.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }
    LazyRow(Modifier.fillMaxWidth(), state = scroll, horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
        itemsIndexed(values) { index, item ->
            val active = item == selected
            Column(Modifier.width(NLinkSpacing.space64 + NLinkSpacing.space8)
                .combinedClickable(onClick = { select(item) }, onLongClick = onLong?.let { { it(item) } }),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f)
                    .background(if (active) c.accent else c.surfaceSunken, MaterialTheme.shapes.medium)
                    .padding(NLinkSpacing.space2).clip(MaterialTheme.shapes.small)
                    .background(c.surfaceSunken), contentAlignment = Alignment.Center) {
                    if (thumbnail != null) thumbnail(item) else bitmaps.getOrNull(index)?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxSize(),
                            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
                    }
                    if (active) Icon(painterResource(R.drawable.ic_check), "已选中",
                        Modifier.align(Alignment.BottomEnd).padding(NLinkSpacing.space4)
                            .background(c.accent, CircleShape).size(NLinkSpacing.space16).padding(NLinkSpacing.space2),
                        tint = c.onAccent)
                }
                Text(label(item), Modifier.padding(top = NLinkSpacing.inlineGap),
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun mini(image: Bitmap): Bitmap {
    val scale = minOf(1f, 240f / maxOf(image.width, image.height))
    return Bitmap.createScaledBitmap(image, (image.width * scale).roundToInt().coerceAtLeast(1),
        (image.height * scale).roundToInt().coerceAtLeast(1), true)
}

private fun BuiltinFilter.layer(adjust: Adjust) = ColorLayer(
    if (this == BuiltinFilter.NONE) ColorSource.NONE else ColorSource.BUILTIN, this, adjust = adjust)

@Composable
internal fun Colors(input: FinishIo.Decoded?, c: ColorLayer, files: FinishFiles, pick: (Pick) -> Unit,
                    library: LookLibrary, openFolder: () -> Unit,
                    looks: List<StudioLook>, manage: (StudioLook, Boolean) -> Unit,
                    export: () -> Unit, save: (ColorLayer, String?) -> Unit) {
    val group = FolderMenu(library, openFolder)
    if (group == null) {
        DefaultLooks(input, c, looks, manage, save)
    } else {
        FolderLooks(input, c, group, manage, save)
    }
    ImportLookButtons(c, files, pick, manage, export, save)
}

@Composable
private fun DefaultLooks(input: FinishIo.Decoded?, c: ColorLayer, looks: List<StudioLook>,
                         manage: (StudioLook, Boolean) -> Unit, save: (ColorLayer, String?) -> Unit) {
    val labels = listOf("原色", "暖调胶片", "冷调青蓝", "褪色", "银盐黑白", "杂志浓郁")
    val samples by produceState<List<Bitmap>>(emptyList(), input, c.adjust) {
        value = if (input == null) emptyList() else withContext(Dispatchers.Default) {
            val small = mini(input.bitmap)
            BuiltinFilter.entries.map { ColorPipeline.apply(small, it.layer(c.adjust)) }
        }
    }
    val selected = c.filter.takeIf { c.source == ColorSource.NONE || c.source == ColorSource.BUILTIN }
    Samples(BuiltinFilter.entries, selected, samples, { labels[it.ordinal] }, onLong = {
        manage(StudioLook(labels[it.ordinal], if (it == selected) c.onlyLook47() else it.layer(Adjust())), false)
    }) {
        if (it != selected) save(c.withLook47(it.layer(c.adjust)), null)
    }
    if (looks.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
            looks.forEach { item ->
                val active = item.color == c.onlyLook47()
                Text(item.name, Modifier.clip(CircleShape)
                    .background(if (active) NLinkTheme.colors.accent else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .combinedClickable(onClick = { save(c.withLook47(item.color), null) },
                        onLongClick = { manage(item, true) })
                    .padding(horizontal = NLinkSpacing.blockGap, vertical = NLinkSpacing.rowGap),
                    color = if (active) NLinkTheme.colors.onAccent else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (c.source == ColorSource.BUILTIN) Scale("强度", c.filterIntensity) { save(c.copy(filterIntensity = it), "intensity") }
}

@Composable
internal fun ImportLookButtons(c: ColorLayer, files: FinishFiles, pick: (Pick) -> Unit,
                              manage: (StudioLook, Boolean) -> Unit, export: () -> Unit,
                              save: (ColorLayer, String?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
        listOf(Pick.NP3, Pick.CUBE).forEach { type ->
            val active = if (type == Pick.NP3) c.source == ColorSource.NP3 else c.source == ColorSource.CUBE
            val name = if (type == Pick.NP3) "NP3" else "LUT"
            Row(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer).clickable { pick(type) }
                .heightIn(min = NLinkSpacing.space64).padding(horizontal = NLinkSpacing.rowGap),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                Icon(painterResource(R.drawable.ic_studio_import), null, Modifier.size(NLinkSpacing.space20),
                    tint = if (NLinkTheme.colors.isDark) NLinkTheme.colors.accent else MaterialTheme.colorScheme.onSurface)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NLinkSpacing.space2)) {
                    Text(if (active) "更换 $name" else "导入 $name", style = MaterialTheme.typography.labelLarge)
                    Text(if (type == Pick.NP3) "尼康优化校准" else "3D 色彩映射",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(NLinkSpacing.space16),
                    tint = NLinkTheme.colors.textTertiary)
            }
        }
    }
    if (c.source == ColorSource.CUBE || c.source == ColorSource.NP3) {
        NLinkActionButton(onClick = { manage(StudioLook(c.np3?.displayName ?: "我的 LUT", c.onlyLook47()), false) }) {
            Text("＋ 保存当前滤镜")
        }
    } else Hint("长按滤镜可添加预设或管理名称")
    val np3 = c.source == ColorSource.NP3 && c.np3?.hasCurve == true
    if (c.source == ColorSource.NP3) c.np3?.let { ref ->
        var info by remember(ref) { mutableStateOf<Np3Parser.Recipe?>(null) }
        var error by remember(ref) { mutableStateOf("") }
        var expanded by remember(ref) { mutableStateOf(false) }
        LaunchedEffect(ref) {
            withContext(Dispatchers.IO) { runCatching { files.np3Info(ref) } }
                .onSuccess { info = it }.onFailure { error = it.message ?: "配方读取失败" }
        }
        Text(ref.displayName, style = MaterialTheme.typography.titleMedium)
        if (error.isNotBlank()) Hint(error)
        info?.let { data ->
            Hint(data.summary)
            Hint(if (np3) "曲线精确，参数近似。手机只套曲线，跳过亮度和对比度。Z6II 不支持灵活颜色，底色会影响结果。"
                else "已保存参数，手机不会模拟这份配方的颜色。可另存供机身试用。")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                NLinkActionButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起参数" else "查看参数") }
                NLinkActionButton(onClick = export) { Text("导出纯参数版") }
            }
            if (expanded) {
                Hint("基础校准编号 ${data.base} · 混色和分级按色相 / 色度 / 亮度显示")
                data.parameters.forEach { (key, value) -> Hint("$key　$value") }
                if (data.note.isNotBlank()) Hint(data.note)
            }
        }
        NLinkActionButton(onClick = { save(c.withLook47(ColorLayer()), null) }) { Text("清除当前 NP3") }
    }
    if (c.source == ColorSource.CUBE) NLinkActionButton(onClick={ save(c.withLook47(ColorLayer()),null) }){Text("移除固定 LUT")}
    if (c.source == ColorSource.CUBE) Hint("3D LUT · ${c.cubeSha256.take(8)}")
}

@Composable
internal fun Adjustments(
    c: ColorLayer, sampling: Boolean, canSample: Boolean, onSample: () -> Unit, save: (ColorLayer, String?) -> Unit,
) {
    val a = c.adjust
    val b = a.basic
    fun change(next: BasicAdjust, group: String, legacy: Adjust = a) = save(c.copy(adjust = legacy.copy(basic = next)), group)
    Text("白平衡", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        NLinkActionButton(onClick = onSample, enabled = canSample) { Text(if (sampling) "取消取样" else "白平衡吸管") }
        if (b.sample != BalanceSample()) NLinkActionButton(onClick = { change(b.copy(sample = BalanceSample()), "wb.sample") }) {
            Text("清除取样")
        }
        NLinkActionButton(onClick = { change(b.copy(temperature = 0f, tint = 0f, sample = BalanceSample()), "wb.reset") }) {
            Text("重置白平衡")
        }
    }
    if (sampling) Hint("点选预览中有纹理的中性灰或白色区域")
    Scale("色温", b.temperature, -100f..100f, reset = { change(b.copy(temperature = 0f), "temperature") }) {
        change(b.copy(temperature = it), "temperature")
    }
    Scale("色调", b.tint, -100f..100f, reset = { change(b.copy(tint = 0f), "tint") }) {
        change(b.copy(tint = it), "tint")
    }
    Text("光影", style = MaterialTheme.typography.titleMedium)
    Scale("曝光", b.exposure, -5f..5f, ev = true, reset = { change(b.copy(exposure = 0f), "exposure") }) {
        change(b.copy(exposure = it), "exposure")
    }
    Scale("对比度", if (a.contrast == 0f) b.contrast else a.contrast * 100f, -100f..100f,
        reset = { change(b.copy(contrast = 0f), "contrast", a.copy(contrast = 0f)) }) {
        change(b.copy(contrast = it), "contrast", a.copy(contrast = 0f))
    }
    Scale("高光", b.highlights, -100f..100f, reset = { change(b.copy(highlights = 0f), "highlights") }) {
        change(b.copy(highlights = it), "highlights")
    }
    Scale("阴影", b.shadows, -100f..100f, reset = { change(b.copy(shadows = 0f), "shadows") }) {
        change(b.copy(shadows = it), "shadows")
    }
    Scale("白色", b.whites, -100f..100f, reset = { change(b.copy(whites = 0f), "whites") }) {
        change(b.copy(whites = it), "whites")
    }
    Scale("黑色", b.blacks, -100f..100f, reset = { change(b.copy(blacks = 0f), "blacks") }) {
        change(b.copy(blacks = it), "blacks")
    }
    Text("颜色", style = MaterialTheme.typography.titleMedium)
    Scale("饱和度", if (a.saturation == 0f) b.saturation else a.saturation * 100f, -100f..100f,
        reset = { change(b.copy(saturation = 0f), "saturation", a.copy(saturation = 0f)) }) {
        change(b.copy(saturation = it), "saturation", a.copy(saturation = 0f))
    }
    Scale("自然饱和度", b.vibrance, -100f..100f, reset = { change(b.copy(vibrance = 0f), "vibrance") }) {
        change(b.copy(vibrance = it), "vibrance")
    }
    val legacy = c.source == ColorSource.NP3 && c.np3?.hasCurve == true
    Scale("旧版亮度", if (legacy) 0f else a.brightness, -1f..1f, !legacy, reset = if (legacy) null else {
        { save(c.copy(adjust = a.copy(brightness = 0f)), "brightness") }
    }) { save(c.copy(adjust = a.copy(brightness = it)), "brightness") }
    NLinkActionButton(onClick = { save(c.onlyLook47(), null) }) { Text("重置所有调整") }
}

private fun LayoutLayer.forFormat(id: FormatId): LayoutLayer {
    val base = FramePresets.of(id)
    return copy(formatId = id.name, rounded = base.corner != null,
        tone = if (base.palette == FramePalette.DARK) CanvasTone.DARK else CanvasTone.LIGHT,
        ratio = if (id == FormatId.CINEMA_SCOPE) OutputRatio.ORIGINAL else ratio)
}

@Composable
internal fun Layout(input: FinishIo.Decoded?, store: FinishStore, recipe: FinishRecipe,
                    imported: Map<String, String>, pickFont: () -> Unit, save: (LayoutLayer) -> Unit) {
    val l = recipe.layout
    val id = when (l.formatId) {
        "NONE" -> FormatId.CLEAN_CANVAS
        "WHITE_BORDER" -> FormatId.CLASSIC_PRINT
        else -> FormatId.valueOf(l.formatId)
    }
    val samples by produceState<List<Bitmap>>(emptyList(), input, recipe.color, l.ratio) {
        value = if (input == null) emptyList() else withContext(Dispatchers.Default) {
            val small = mini(input.bitmap)
            val colored = runCatching { ColorPipeline.apply(small, recipe.color) }.getOrDefault(small)
            FormatId.entries.map { format ->
                ensureActive()
                val layout = LayoutLayer(ratio = l.ratio).forFormat(format)
                runCatching {
                    PreviewShareExporter.renderRecipe(colored, FinishRecipe(layout = layout), input.photo,
                        store.io.assets, input.scale * small.width / input.bitmap.width)
                }.getOrDefault(colored)
            }
        }
    }
    Samples(FormatId.entries, id, samples, { it.displayName }, fit = true) { if (it != id) save(l.forFormat(it)) }
    val supported = FramePresets.of(id).supportedRatios.map { it.name }
    val ratios = OutputRatio.entries.filter { it.name in supported }
    if (ratios.size > 1) {
        Choices(ratios, l.ratio, { listOf("原比例", "1∶1", "3∶4", "4∶5", "9∶16")[it.ordinal] }) {
            save(l.copy(ratio = it))
        }
    } else Hint("宽银幕固定为 2.39∶1")
    val loupe = l.privateParams["loupe"] == "true"
    fun parameter(key: String, value: String) = save(l.copy(privateParams = l.privateParams + (key to value)))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
        CanvasTone.entries.forEach { tone ->
            NLinkChip(if (tone == CanvasTone.LIGHT) "浅色" else "深色", tone == l.tone,
                { save(l.copy(tone = tone)) }, borderWidth = Dp.Hairline)
        }
        NLinkChip("圆角", l.rounded, { save(l.copy(rounded = !l.rounded)) }, borderWidth = Dp.Hairline)
        NLinkChip("放大镜", loupe, { parameter("loupe", (!loupe).toString()) }, borderWidth = Dp.Hairline)
    }
    if (loupe) {
        Scale("水平焦点", l.focus("X")) { parameter("loupeFocusX", it.toString()) }
        Scale("垂直焦点", l.focus("Y")) { parameter("loupeFocusY", it.toString()) }
    }
    if (FramePresets.of(id).info == null && !recipe.marks.exifPlate) {
        NLinkActionButton(onClick = { save(l.forFormat(FormatId.PARAM_BAR)) }) { Text("添加 EXIF 参数栏") }
        return
    }
    if (input?.photo?.filename == "Studio.png") Hint("AI 样片使用示例拍摄参数")
    Text("参数排版", style = MaterialTheme.typography.titleMedium)
    PlateControls(l, input?.photo, save)
    val bundled = if (StudioFonts.hasMiSans) mapOf("misans" to "MiSans") else emptyMap()
    if (l.isSignaturePlate && l.option("mode") != "free") {
        val badge = l.option("badge") != "off"
        NLinkChip("Nikon 标志", badge, { save(l.setOption("badge", if (badge) "off" else "on")) },
            borderWidth = Dp.Hairline)
    }
    val fonts = bundled + mapOf("auto" to "跟随品牌", "sans" to "无衬线", "serif" to "衬线", "mono" to "等宽") + imported
    val fontId = l.option("font") ?: if (l.isSignaturePlate && bundled.isNotEmpty()) "misans" else "auto"
    if (fontId == "misans") Hint("此版式使用小米 MiSans 字体")
    Choices(fonts.keys.toList(), fontId, { fonts.getValue(it) }) { save(l.setOption("font", it)) }
    Row {
        PhoneFonts(fontId) { save(l.setOption("font", it)) }
        NLinkActionButton(onClick = pickFont) { Text("导入字体") }
    }
    val scale = l.number("textSize", 1.2f, .8f, 1.8f)
    Scale("字号", scale * 100, 80f..180f) { save(l.setOption("textSize", (it / 100f).toString())) }
    val bold = l.option("bold") == "true"
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
        NLinkChip("加粗", bold, { save(l.setOption("bold", (!bold).toString())) }, borderWidth = Dp.Hairline)
        if (id != FormatId.SIDE_NOTES && !l.isSignaturePlate) {
            mapOf("auto" to "默认", "left" to "左对齐", "center" to "居中", "right" to "右对齐").forEach { (key, title) ->
                NLinkChip(title, (l.option("textAlign") ?: "auto") == key,
                    { save(l.setOption("textAlign", key)) }, borderWidth = Dp.Hairline)
            }
        }
    }
}

@Composable
internal fun Output(e: ExportLayer, save: (ExportLayer) -> Unit) {
    Choices(SizeMode.entries, e.sizeMode, { if (it == SizeMode.SOCIAL) "社交 · 2560" else "原图尺寸" }) {
        save(e.copy(sizeMode = it))
    }
    Choices(DetailMode.entries, e.detailMode, { if (it == DetailMode.STANDARD) "标准" else "精细 · 更耗内存" }) {
        save(e.copy(detailMode = it))
    }
    Scale("JPEG 质量", e.jpegQuality.toFloat(), 1f..100f) { save(e.copy(jpegQuality = it.roundToInt())) }
    val folder = if (e.toDownloads) "Download/NLinkStudio" else "Pictures/NLinkStudio"
    Hint("原图档视原片、效果和可用内存而定。sRGB，不写入 GPS 或机身序列号。\n成片保存到 $folder")
}

@Composable
internal fun Marks(
    m: MarksLayer, fonts: Map<String, String>, pick: (Pick) -> Unit,
    onFont: (String, String?) -> Unit, save: (MarksLayer) -> Unit,
) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    Choices((0..3).toList(), index, { listOf("水印", "署名", "印章", "铭牌")[it] }) { index = it }
    when (index) {
        0 -> {
            NLinkSwitchRow("画面水印", m.watermark != null, {
                save(m.copy(watermark = if (it) WatermarkMark("© {year}  {camera}") else null))
            })
            m.watermark?.let { w ->
                fun edit(value: WatermarkMark) = save(m.copy(watermark = value))
                TextOptions(w.text, w.fontId, fonts, { edit(w.copy(text = it)) },
                    { edit(w.copy(fontId = it)) }, { pick(Pick.WATERMARK_FONT) }, onFont)
                Hint("{year} {date} {camera} {lens} {focal} {aperture} {shutter} {iso}")
                NLinkSwitchRow("柔和阴影", w.shadow, { edit(w.copy(shadow = it)) })
                Position(w.anchor, w.sizePercent, w.opacity, w.insetPercent, true) { a, s, o, i ->
                    edit(w.copy(anchor = a, sizePercent = s, opacity = o, insetPercent = i))
                }
            }
        }
        1 -> {
            NLinkSwitchRow("艺术署名", m.signature != null, {
                save(m.copy(signature = if (it) SignatureMark(fontId = "cursive") else null))
            })
            m.signature?.let { w ->
                fun edit(value: SignatureMark) = save(m.copy(signature = value))
                TextOptions(w.text, w.fontId, fonts, { edit(w.copy(text = it)) },
                    { edit(w.copy(fontId = it)) }, { pick(Pick.SIGNATURE_FONT) }, onFont)
                Hint("中文手写署名请导入支持中文的 TTF 或 OTF 字体。字体缺失时使用系统字体。")
                Position(w.anchor, w.sizePercent, w.opacity, w.insetPercent, false) { a, s, o, i ->
                    edit(w.copy(anchor = a, sizePercent = s, opacity = o, insetPercent = i))
                }
            }
        }
        2 -> {
            Row {
                NLinkActionButton(onClick = { pick(Pick.STAMP) }) { Text("选择个人印章图片") }
                if (m.stamp != null) NLinkActionButton(onClick = { save(m.copy(stamp = null)) }) { Text("移除") }
            }
            m.stamp?.let { w ->
                Position(w.anchor, w.sizePercent, w.opacity, w.insetPercent, true) { a, s, o, i ->
                    save(m.copy(stamp = w.copy(anchor = a, sizePercent = s, opacity = o, insetPercent = i)))
                }
            }
        }
        3 -> NLinkSwitchRow("附加 EXIF 铭牌", m.exifPlate, { save(m.copy(exifPlate = it)) },
            subtitle = "为无信息栏的版式添加拍摄参数，镜头信息在版式中选择")
    }
}

@Composable
private fun Position(a: Anchor, s: Float, o: Float, i: Float, free: Boolean,
                     update: (Anchor, Float, Float, Float) -> Unit) {
    val labels = listOf("左上", "上方", "右上", "左侧", "居中", "右侧", "左下", "下方", "右下", "自由拖动")
    Choices(Anchor.entries.filter { free || it != Anchor.FREE }, a, { labels[it.ordinal] }) { update(it, s, o, i) }
    if (a == Anchor.FREE) Hint("在上方预览图中拖动定位")
    Scale("大小", s, 1f..40f) { update(a, it, o, i) }
    Scale("不透明度", o) { update(a, s, it, i) }
    Scale("边距", i, 0f..25f) { update(a, s, o, it) }
}

@Composable
private fun TextOptions(
    text: String, id: String, fonts: Map<String, String>, editText: (String) -> Unit, choose: (String) -> Unit,
    pick: () -> Unit, onFont: (String, String?) -> Unit,
) {
    OutlinedTextField(text, editText, Modifier.fillMaxWidth(), singleLine = true, label = { Text("文字") })
    val bundled = if (StudioFonts.hasMiSans) mapOf("misans" to "MiSans") else emptyMap()
    val all = bundled + mapOf("default" to "系统", "cursive" to "手写", "serif" to "衬线", "monospace" to "等宽") + fonts
    Choices(all.keys.toList(), id, { all.getValue(it) }, choose)
    PhoneFonts(id, choose)
    var rename by remember(id) { mutableStateOf(false) }
    var name by remember(id, fonts) { mutableStateOf(fonts[id].orEmpty()) }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        NLinkActionButton(onClick = pick) { Text("导入字体") }
        if (id in fonts) {
            NLinkActionButton(onClick = { rename = true }) { Text("重命名") }
            NLinkActionButton(onClick = { onFont(id, null) }) { Text("删除字体") }
        }
    }
    if (rename) AlertDialog(onDismissRequest = { rename = false },
        title = { Text("重命名字体") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { NLinkActionButton(onClick = { onFont(id, name); rename = false }, enabled = name.isNotBlank()) {
            Text("保存")
        } })
}
