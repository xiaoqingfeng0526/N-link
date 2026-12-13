package com.nikonlink.app.ui.processing

import com.nikonlink.app.ui.component.NLinkActionButton
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.theme.NLinkSpacing
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
internal fun FolderMenu(library: LookLibrary, open: () -> Unit): List<StudioLook>? {
    val folders by library.folders.collectAsStateWithLifecycle()
    val selection by library.selection.collectAsStateWithLifecycle()
    val current = folders.find { it.id == selection.id }
    var menu by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<LookFolder?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
        Box(Modifier.weight(1f)) {
            FilledTonalButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(current?.name ?: "内置与收藏", Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text("▾")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                modifier = Modifier.heightIn(max = 360.dp)) {
                DropdownMenuItem(text = { Text("内置与收藏") }, onClick = { library.select(null); menu = false })
                folders.forEach { folder ->
                    DropdownMenuItem(text = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Text("${folder.count} 款") },
                        onClick = { library.select(folder); menu = false })
                }
                if (current != null) {
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("移除此文件夹", color = MaterialTheme.colorScheme.error) },
                        onClick = { remove = current; menu = false })
                }
            }
        }
        OutlinedButton(onClick = open) { Text("＋ 导入文件夹") }
    }
    remove?.let { folder ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("移除「${folder.name}」？") },
            text = { Text("只从风格列表移除。手机里的源文件、收藏和已选配方都会保留。") },
            confirmButton = { NLinkActionButton(onClick = { library.remove(folder); remove = null }) { Text("移除") } },
            dismissButton = { NLinkActionButton(onClick = { remove = null }) { Text("取消") } })
    }
    if (current == null) return null
    val group = selection.category.takeIf { it in current.groups } ?: current.groups.keys.first()
    key(current.id, current.groups.keys) {
        val categories = current.groups.keys.toList()
        val scroll = androidx.compose.foundation.lazy.rememberLazyListState((categories.indexOf(group) - 1).coerceAtLeast(0))
        LaunchedEffect(group) {
            val position = categories.indexOf(group)
            val layout = scroll.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == position }
            if (item == null || item.offset < 0 || item.offset + item.size > layout.viewportEndOffset) {
                scroll.animateScrollToItem(position)
            }
        }
        LazyRow(Modifier.fillMaxWidth(), state = scroll,
            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap)) {
            items(categories, key = { it }) { path ->
                NLinkChip(path.ifEmpty { "根目录" } + " · " + current.groups.getValue(path).size,
                    group == path, { library.select(current, path) }, borderWidth = Dp.Hairline)
            }
        }
    }
    return current.groups.getValue(group)
}

@Composable
internal fun FolderLooks(input: FinishIo.Decoded?, c: ColorLayer, group: List<StudioLook>,
                         manage: (StudioLook, Boolean) -> Unit, save: (ColorLayer, String?) -> Unit) {
    val plain = remember { StudioLook("原色", ColorLayer()) }
    val choices = remember(group) { listOf(plain) + group }
    val selected = choices.find { it.color == c.copy(adjust = Adjust()) }
    val small by produceState<Bitmap?>(null, input) {
        value = input?.let { withContext(Dispatchers.Default) { mini(it.bitmap) } }
    }
    // Large LUTs must not be parsed for an entire folder up front.
    val workers = remember { Semaphore(2) }
    key(group) {
        Samples(choices, selected, emptyList(), { it.name },
            onLong = { if (it != plain) manage(it.copy(name = it.name.take(24)), false) },
            thumbnail = { item ->
                val source = small
                val color = item.color.copy(adjust = c.adjust)
                val parameters = color.source == ColorSource.NP3 && color.np3?.hasCurve != true
                key(source, color) {
                    var failed by remember { mutableStateOf(false) }
                    val preview by produceState<Bitmap?>(null) {
                        if (source != null) try {
                            value = workers.withPermit {
                                withContext(Dispatchers.IO) { ColorPipeline.apply(source, color) }
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                    }
                    val bmp = preview
                    if (bmp != null) Image(bmp.asImageBitmap(), item.name, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                    if (failed || parameters) Surface(shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = .9f)) {
                        Text(if (failed) "加载失败" else "仅参数", Modifier.padding(4.dp),
                            style = MaterialTheme.typography.labelSmall)
                    } else if (bmp == null && source != null) CircularProgressIndicator(Modifier.size(20.dp))
                }
            }) { item -> save(item.color.copy(adjust = c.adjust), null) }
    }
    if (selected != null && selected != plain) Text(selected.name, style = MaterialTheme.typography.labelLarge)
}
