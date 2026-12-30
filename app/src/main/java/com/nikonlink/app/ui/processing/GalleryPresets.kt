package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.NLinkListRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class GalleryPresetKind { ROOT, BUILTIN, FAVORITES, SAVED, LIBRARY, FOLDER, ASSETS }

internal data class GalleryPresetPath(
    val kind: GalleryPresetKind = GalleryPresetKind.ROOT, val folderId: String = "", val prefix: String = "",
) {
    fun parent(): GalleryPresetPath = when (kind) {
        GalleryPresetKind.FOLDER -> if (prefix.isEmpty()) GalleryPresetPath(GalleryPresetKind.LIBRARY)
            else copy(prefix = prefix.substringBeforeLast(" / ", ""))
        GalleryPresetKind.ASSETS -> GalleryPresetPath(GalleryPresetKind.LIBRARY)
        else -> GalleryPresetPath()
    }
}

internal fun presetChildren(groupCounts: Map<String, Int>, prefix: String): Map<String, Int> {
    val start = if (prefix.isEmpty()) "" else "$prefix / "
    val children = linkedMapOf<String, Int>()
    for ((path, count) in groupCounts) {
        if (path == prefix || !path.startsWith(start)) continue
        val child = path.removePrefix(start).substringBefore(" / ")
        if (child.isNotBlank()) children[child] = (children[child] ?: 0) + count
    }
    return children
}

private val builtinNames = listOf("原色", "暖调胶片", "冷调青蓝", "褪色", "银盐黑白", "杂志浓郁")
private fun lookFor(filter: BuiltinFilter, adjust: Adjust) = StudioLook(builtinNames[filter.ordinal],
    ColorLayer(if (filter == BuiltinFilter.NONE) ColorSource.NONE else ColorSource.BUILTIN, filter, adjust = adjust))

@Composable
private fun GalleryPresetSamples(
    input: FinishIo.Decoded?, values: List<StudioLook>, selected: ColorLayer, adjust: Adjust?,
    onSelect: (Int, ColorLayer) -> Unit, onLong: ((StudioLook) -> Unit)? = null,
) {
    val adjusted = remember(values, adjust) {
        values.mapIndexed { index, item ->
            IndexedValue(index, if (adjust == null) item else item.copy(color = item.color.copy(adjust = adjust)))
        }
    }
    val src by produceState<Bitmap?>(null, input) {
        value = withContext(Dispatchers.Default) { input?.bitmap?.let(::mini) }
    }
    Samples(adjusted, adjusted.firstOrNull { if(adjust==null)it.value.color==selected else it.value.color.onlyLook47()==selected.onlyLook47() }, emptyList(), { it.value.name },
        onLong = onLong?.let { manage -> { item -> manage(item.value.copy(color = item.value.color.onlyLook47())) } },
        thumbnail = { (_, item) ->
            val image by produceState<Bitmap?>(null, src, item.color) {
                value = withContext(Dispatchers.Default) {
                    src?.let { runCatching { ColorPipeline.apply(it, item.color) }.getOrNull() }
                }
            }
            image?.let {
                androidx.compose.foundation.Image(it.asImageBitmap(), null,
                    Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
            }
        }) { onSelect(it.index, it.value.color) }
}

@Composable
internal fun GalleryPresets(
    path: GalleryPresetPath, open: (GalleryPresetPath) -> Unit,
    input: FinishIo.Decoded?, store: FinishStore, preview: FinishRecipe, base: FinishRecipe, looks: List<StudioLook>,
    presets: List<FinishRecipe>, scope: RecipeScope, onScope: (RecipeScope) -> Unit, pick: (Pick) -> Unit,
    openFolder: () -> Unit, manage: (StudioLook, Boolean) -> Unit, exportParameters: () -> Unit,
    stage: (FinishRecipe) -> Unit, savePreset: () -> Unit, exportRecipe: () -> Unit,
) {
    val folders by store.library.folders.collectAsStateWithLifecycle()
    val activeFolder = folders.firstOrNull { it.id == path.folderId }
    fun subgroup(kind: GalleryPresetKind) = GalleryPresetPath(kind)
    fun goUp() = open(path.parent())
    fun stageColor(layer: ColorLayer) = stage(base.copy(color = base.color.withLook47(layer)))
    val list = BuiltinFilter.entries.map { lookFor(it, base.color.adjust) }
    if (path.kind == GalleryPresetKind.ROOT) {
        Text("预设分类", style = MaterialTheme.typography.titleMedium)
        NLinkListRow("内置滤镜", value = "${list.size} 款", onClick = { open(subgroup(GalleryPresetKind.BUILTIN)) })
        NLinkListRow("收藏滤镜", value = "${looks.size} 款", onClick = { open(subgroup(GalleryPresetKind.FAVORITES)) })
        NLinkListRow("我的预设", value = "${presets.size} 款", onClick = { open(subgroup(GalleryPresetKind.SAVED)) })
        NLinkListRow("导入的文件夹", value = "${folders.size} 个 · ${folders.sumOf { it.count }} 款",
            onClick = { open(subgroup(GalleryPresetKind.LIBRARY)) })
        return
    }
    TextButton({ goUp() }) {
        Text(if (path.parent().kind == GalleryPresetKind.ROOT) "返回预设分类" else "上一级")
    }
    when (path.kind) {
        GalleryPresetKind.BUILTIN -> {
            Text("内置滤镜 · ${list.size} 款", style = MaterialTheme.typography.titleMedium)
            GalleryPresetSamples(input, list, preview.color, base.color.adjust, { _, layer -> stageColor(layer) }) { manage(it, false) }
            if (preview.color.source == ColorSource.BUILTIN) Scale("强度", preview.color.filterIntensity) {
                stageColor(preview.color.copy(filterIntensity = it))
            }
        }
        GalleryPresetKind.FAVORITES -> {
            Text("收藏滤镜 · ${looks.size} 款", style = MaterialTheme.typography.titleMedium)
            if (looks.isEmpty()) Hint("长按内置或导入的滤镜，可加入收藏。")
            else GalleryPresetSamples(input, looks, preview.color, base.color.adjust, { _, layer -> stageColor(layer) }) { manage(it, true) }
        }
        GalleryPresetKind.SAVED -> {
            Text("我的预设 · ${presets.size} 款", style = MaterialTheme.typography.titleMedium)
            val colorOptions = remember(presets, base, scope) {
                presets.map { StudioLook(it.meta.displayName, it.applyTo(base, scope).color) }
            }
            if (presets.isEmpty()) Hint("尚无自存预设")
            else {
                // A preset can include layout and marks. The thumbnails preview its colour on this
                // photo; the main preview below always renders the full selected preset.
                GalleryPresetSamples(input, colorOptions, preview.color, null, { i, _ ->
                    presets.getOrNull(i)?.let { stage(it.applyTo(base, scope)) }
                })
            }
            Choices(RecipeScope.entries, scope, { it.label }, onScope)
            TextButton(savePreset) { Text("存为预设") }
            TextButton({ pick(Pick.PRESET) }) { Text("导入 JSON") }
            TextButton(exportRecipe) { Text("导出完整配方") }
        }
        GalleryPresetKind.LIBRARY -> {
            Text("导入的文件夹 · ${folders.size} 个", style = MaterialTheme.typography.titleMedium)
            folders.forEach { folder ->
                NLinkListRow(folder.name, value = "${folder.count} 款",
                    onClick = { open(GalleryPresetPath(GalleryPresetKind.FOLDER, folder.id)) })
            }
            TextButton(openFolder) { Text("导入文件夹") }
            NLinkListRow("管理 LUT / NP3", onClick = { open(subgroup(GalleryPresetKind.ASSETS)) })
        }
        GalleryPresetKind.FOLDER -> {
            if (activeFolder == null) Hint("这个文件夹不在预设库中。")
            else {
                val label = path.prefix.substringAfterLast(" / ").ifEmpty { activeFolder.name }
                Text(label, style = MaterialTheme.typography.titleMedium)
                presetChildren(activeFolder.groups.mapValues { it.value.size }, path.prefix).forEach { (child, count) ->
                    val prefix = if (path.prefix.isEmpty()) child else "${path.prefix} / $child"
                    NLinkListRow(child, value = "$count 款", onClick = { open(path.copy(prefix = prefix)) })
                }
                activeFolder.groups[path.prefix]?.takeIf { it.isNotEmpty() }?.let { entries ->
                    Text("本级 · ${entries.size} 款")
                    GalleryPresetSamples(input, entries, preview.color, base.color.adjust, { _, layer -> stageColor(layer) }) { manage(it, false) }
                }
                if (path.prefix.isEmpty()) {
                    var confirm by remember { mutableStateOf(false) }
                    TextButton({ confirm = true }) { Text("从预设库移除此文件夹") }
                    if (confirm) androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirm = false },
                        title = { Text("移除目录？") },
                        text = { Text("只从 N-Link 预设库移除，不删除文件夹中的原文件。") },
                        confirmButton = { TextButton({ store.library.remove(activeFolder); confirm = false; goUp() }) { Text("移除目录") } },
                        dismissButton = { TextButton({ confirm = false }) { Text("取消") } },
                    )
                }
            }
        }
        GalleryPresetKind.ASSETS -> {
            Text("管理 LUT / NP3", style = MaterialTheme.typography.titleMedium)
            ImportLookButtons(preview.color, store.files, pick, manage, exportParameters, { layer, _ -> stageColor(layer) })
        }
        GalleryPresetKind.ROOT -> Unit
    }
}
