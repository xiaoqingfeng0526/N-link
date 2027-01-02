package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.ui.component.NLinkActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class EditorUi(
    hidden: MutableState<Boolean>, showHistogram: MutableState<Boolean>,
    pageState: MutableState<GalleryPage>, immersiveState: MutableState<Boolean>,
    precisionState: MutableState<GalleryPrecision?>, numericState: MutableState<String>,
) {
    var filmHidden by hidden
    var histogram by showHistogram
    var page by pageState
    var immersive by immersiveState
    var precision by precisionState
    var numeric by numericState
    var comparing by mutableStateOf(false)
    private val scrolls = mutableMapOf<GalleryPage, ScrollState>()
    private val presetScrolls = mutableMapOf<GalleryPresetPath, ScrollState>()
    var presetPath by mutableStateOf(GalleryPresetPath())
    var exportPage by mutableStateOf<GalleryExportPage?>(null)
    var exportDraft by mutableStateOf<ExportLayer?>(null)
    private val zooms = linkedMapOf<String, GalleryZoom>()
    private val journals = linkedMapOf<String, RecipeHistory>()
    private var pendingPreset by mutableStateOf<Pair<String, FinishRecipe>?>(null)
    private var pendingCrop by mutableStateOf<Pair<String, PhotoCrop>?>(null)
    var cropResult by mutableStateOf(false)
    fun cropPreview(source: String) = pendingCrop?.takeIf { it.first == source }?.second
    fun stageCrop(source: String, crop: PhotoCrop) { pendingCrop = source to crop }
    fun clearCrop(source: String) { if (pendingCrop?.first == source) pendingCrop = null; cropResult = false }
    fun presetPreview(source: String) = pendingPreset?.takeIf { it.first == source }?.second
    fun stagePreset(source: String, recipe: FinishRecipe) { pendingPreset = source to recipe }
    fun clearPreset(source: String) { if (pendingPreset?.first == source) pendingPreset = null }
    fun scroll(page: GalleryPage): ScrollState = if (page == GalleryPage.PRESETS)
        presetScrolls.getOrPut(presetPath) { ScrollState(0) } else scrolls.getOrPut(page) { ScrollState(0) }
    fun zoom(source: String): GalleryZoom = zooms.getOrPut(source) {
        if (zooms.size >= 20) zooms.remove(zooms.keys.first())
        GalleryZoom()
    }
    fun journal(source: String, loaded: FinishRecipe): RecipeHistory {
        val cached = journals[source]?.takeIf { it.current == loaded }
        return (cached ?: RecipeHistory(loaded)).also { revise(source, it) }
    }
    fun revise(source: String, history: RecipeHistory) {
        journals.remove(source)
        if (journals.size >= 20) journals.remove(journals.keys.first())
        journals[source] = history
    }
}

/** Per gallery host, independent of composition replacement during a window resize. */
internal class GalleryEditorViewModel : androidx.lifecycle.ViewModel() {
    val ui = EditorUi(mutableStateOf(true), mutableStateOf(false), mutableStateOf(GalleryPage.MAIN),
        mutableStateOf(false), mutableStateOf(null), mutableStateOf(""))
}

@Composable
internal fun rememberSaveableEditorUi(): EditorUi =
    androidx.lifecycle.viewmodel.compose.viewModel<GalleryEditorViewModel>().ui

@Composable
internal fun EditorFilmStrip(store: FinishStore, film: FilmSession, onSync: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(film.film, key = { it }) { source ->
                val photo = store.filmPhoto(source)
                val thumb by produceState<Bitmap?>(null, photo.uri) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { store.context.contentResolver.loadThumbnail(photo.uri, Size(96, 96), null) }.getOrNull()
                    }
                }
                val text by produceState(photo.name, photo.uri) {
                    if (value.isBlank()) value = withContext(Dispatchers.IO) { store.files.name(photo.uri) }
                }
                Column(Modifier.width(72.dp).selectable(source == film.current, onClick = { store.selectFilm(source) })
                    .background(if (source == film.current) MaterialTheme.colorScheme.secondaryContainer else
                        MaterialTheme.colorScheme.surfaceVariant).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                        if (thumb == null) Icon(painterResource(R.drawable.ic_nav_album), null)
                        else Image(thumb!!.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (film.film.size > 1) TextButton(onSync) { Text("同步效果") }
    }
}

@Composable
internal fun SyncFilmDialog(store: FinishStore, film: FilmSession, current: String, recipe: FinishRecipe, onClose: () -> Unit) {
    var scope by remember { mutableStateOf(RecipeScope.COLOR_ONLY) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val targets = film.film.filterNot { it == current }
    AlertDialog(onDismissRequest = onClose, title = { Text("同步效果") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            Text("只替换所选的调整，保留其他照片的其余设置。")
            if ((scope==RecipeScope.ALL || scope==RecipeScope.COLOR_ONLY) &&
                recipe.color.staticBase?.scope==StaticBaseScope.SOURCE &&
                recipe.color.staticBase.forOtherPhoto()==null)
                Text("这份历史底色只适用于原照片，同步时将排除底色。")
            if ((scope==RecipeScope.ALL || scope==RecipeScope.COLOR_ONLY) &&
                (recipe.color.skinGuard?.selectedSource?.isNotEmpty()==true ||
                    recipe.color.portrait?.let { !it.personBound282 && it.steps.any { s -> s.selectedSource.isNotEmpty() } }==true))
                Text("手选人脸只适用于当前照片。同步后，各张照片将使用自己的主脸。")
            if ((scope==RecipeScope.ALL || scope==RecipeScope.COLOR_ONLY) && recipe.color.portrait?.personBound282==true)
                Text("本图按人物匹配的专属美颜不会复制给其他照片。")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RecipeScope.entries.forEach { item ->
                    FilterChip(selected = scope == item, onClick = { scope = item }, label = { Text(item.label) })
                }
            }
            TextButton({ selected = if (selected.size == targets.size) emptySet() else targets.toSet() }) { Text("全选或清空") }
            targets.forEach { target ->
                val photo = store.filmPhoto(target)
                val name by produceState(photo.name, target) {
                    if (value.isBlank()) value = withContext(Dispatchers.IO) { store.files.name(photo.uri) }
                }
                Row(Modifier.fillMaxWidth().clickable {
                    selected = if (target in selected) selected - target else selected + target
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(target in selected, null, Modifier.padding(horizontal = 4.dp))
                    Text(name.ifBlank { target }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }, confirmButton = { NLinkActionButton(onClick = {
        val picked = selected.toList()
        val layer = scope
        store.editorScope.launch {
            try {
                val originals = picked.map { store.originalFor(store.filmPhoto(it)).source }
                    .filterNot { it == current }.distinct()
                store.syncFilm169(originals, recipe, layer)
            }
            catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; store.onFailed("同步照片", e) }
        }
        onClose()
    }, enabled = selected.isNotEmpty()) { Text("同步 ${selected.size} 张") } },
        dismissButton = { TextButton(onClose) { Text("取消") } })
}

@Composable
internal fun EditorMoreDialog(
    store: FinishStore, photo: StudioPhoto, film: FilmSession, edit: PhotoEdit?, onClose: () -> Unit, onExport: () -> Unit,
    histogram: Boolean, toggleHistogram: () -> Unit, photoActions: @Composable () -> Unit = {},
) {
    val latest47 by remember(photo.source,store) { store.studio.lastRow47(photo.source) }
        .collectAsStateWithLifecycle(initialValue=null)
    val last=latest47
    AlertDialog(onClose, title = { Text("照片操作") }, text = {
        Column(Modifier.heightIn(max = 456.dp).verticalScroll(rememberScrollState())) {
            photoActions()
            Text(if (edit?.pending == true) "当前编辑待导出" else "当前照片没有待导出的修改")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                (0..5).forEach { rating ->
                    TextButton(onClick = { store.editorScope.launch { store.studio.rate(photo.source, rating, edit?.favorite == true) } },
                        contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (edit?.stars == rating) "✓$rating" else if (rating == 0) "清除评分" else "$rating 星")
                    }
                }
            }
            TextButton({ store.editorScope.launch { store.studio.rate(photo.source, edit?.stars ?: 0, edit?.favorite != true) } }) {
                Text(if (edit?.favorite == true) "取消收藏" else "收藏")
            }
            TextButton({ toggleHistogram(); onClose() }) { Text(if (histogram) "隐藏直方图" else "显示直方图") }
            if (film.follow) TextButton({ store.stopFilm(); onClose() }) { Text("关闭跟随") }
            if (film.film.size > 1) TextButton({ onExport(); onClose() }) { Text("批量导出待处理照片") }
            if (last!=null&&last.state in setOf("failed","blocked_base")) TextButton({ store.retryJob(last.ticket); onClose() }) {
                Text("重试导出 · ${last.failure}", maxLines = 2)
            } else if (last?.state in listOf("queued", "running")) Text("正在出片")
            else if (last?.state == "done") Text("已保存副本")
        }
    }, confirmButton = { TextButton(onClose) { Text("关闭") } })
}


@Composable
internal fun PhotoHistogram(bitmap: Bitmap?, modifier: Modifier) {
    val bins by produceState(IntArray(64), bitmap) {
        val source = bitmap ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val result = IntArray(64)
            val step = maxOf(1, maxOf(source.width, source.height) / 128)
            val row = IntArray(source.width)
            for (y in 0 until source.height step step) {
                source.getPixels(row, 0, row.size, 0, y, row.size, 1)
                for (x in row.indices step step) {
                    val rgb = row[x]
                    val j = ColorPipeline.luma(rgb ushr 16 and 255, rgb ushr 8 and 255, rgb and 255).toInt() / 4
                    result[j.coerceIn(result.indices)]++
                }
            }
            result
        }
    }
    val outline = MaterialTheme.colorScheme.secondaryContainer
    val bar = MaterialTheme.colorScheme.onSecondaryContainer
    Canvas(modifier.background(outline.copy(alpha = .88f), MaterialTheme.shapes.small).padding(4.dp)) {
        val width = size.width / bins.size
        val peak = bins.max().coerceAtLeast(1).toFloat()
        bins.forEachIndexed { index, count ->
            val h = size.height * count / peak
            drawRect(bar, topLeft = androidx.compose.ui.geometry.Offset(index * width, size.height - h),
                size = androidx.compose.ui.geometry.Size(width, h))
        }
    }
}
