package com.nikonlink.app.ui.processing

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.component.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.*

internal enum class Pick { PHOTO, CUBE, NP3, STAMP, SIGNATURE_FONT, WATERMARK_FONT, PLATE_FONT, PRESET }
private enum class Panel(val title: String, val icon: Int) {
    COLOR("滤镜", R.drawable.ic_studio_filter), ADJUST("调整", R.drawable.ic_studio_adjust),
    LAYOUT("版式", R.drawable.ic_studio_frame), MARKS("标注", R.drawable.ic_studio_pen),
    PRESET("预设", R.drawable.ic_studio_layers),
}

@Composable
internal fun FinishEditor(store: FinishStore, state: ProcessingUiState, callbacks: ProcessingCallbacks, modifier: Modifier) {
    val saved by store.recipe.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<FinishRecipe?>(null) }
    val status by store.status.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(store.settings.autoFinishEnabled) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var history by remember { mutableStateOf(RecipeHistory(saved)) }
    val recipe = draft ?: history.current
    fun applyHistory(next: RecipeHistory) {
        history = next
        if (next.current != store.recipe.value) store.save(next.current)
    }
    fun edit(next: FinishRecipe, group: String? = null) {
        if (dragging) draft = next
        else applyHistory(history.edit(next, SystemClock.uptimeMillis(), group))
    }
    fun gesture(active: Boolean) {
        dragging = active
        if (!active) {
            draft?.let { applyHistory(history.edit(it, SystemClock.uptimeMillis())) }
            draft = null
        }
    }
    LaunchedEffect(saved) {
        if (history.current != store.recipe.value) {
            draft = null
            dragging = false
            history = RecipeHistory(store.recipe.value)
        }
    }
    var panel by rememberSaveable { mutableStateOf(Panel.COLOR) }
    var kind by rememberSaveable { mutableStateOf(Pick.PHOTO) }
    var scope by rememberSaveable { mutableStateOf(RecipeScope.ALL) }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    LaunchedEffect(state.cameraPhoto) {
        state.cameraPhoto?.let { uri ->
            photo = uri
            callbacks.onCameraPhotoConsumed()
        }
    }
    var pendingLook by remember { mutableStateOf<StudioLook?>(null) }
    var editingLook by remember { mutableStateOf<StudioLook?>(null) }
    val looks by store.looks.collectAsStateWithLifecycle()
    pendingLook?.let { item ->
        var title by remember(item) { mutableStateOf(item.name.take(24)) }
        val valid = title.isNotBlank() && looks.none { it != editingLook && it.name == title.trim() }
        AlertDialog(onDismissRequest = { pendingLook = null },
            title = { Text(if (editingLook == null) "添加到我的滤镜" else "管理滤镜") },
            text = {
                OutlinedTextField(title, { title = it.take(24) }, singleLine = true, isError = !valid,
                    label = { Text("显示名称") }, supportingText = { if (!valid) Text("请输入不重复的名称") })
            },
            confirmButton = {
                NLinkActionButton(onClick = {
                    store.updateLook(editingLook, item.copy(name = title.trim()))
                    pendingLook = null
                }, enabled = valid) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (editingLook != null) NLinkActionButton(onClick = {
                        store.updateLook(editingLook, null)
                        pendingLook = null
                    }) { Text("移出列表", color = MaterialTheme.colorScheme.error) }
                    NLinkActionButton(onClick = { pendingLook = null }) { Text("取消") }
                }
            })
    }
    var message by remember { mutableStateOf("") }
    var fonts by remember { mutableStateOf(store.files.fonts()) }
    val ui = rememberCoroutineScope()
    val files = store.files
    var busy by remember { mutableStateOf(false) }
    var imported by remember { mutableIntStateOf(-1) }
    var importJob by remember { mutableStateOf<Job?>(null) }

    fun operation(action: suspend () -> String) {
        if (busy) return
        ui.launch {
            busy = true
            message = ""
            try {
                message = action()
                fonts = files.fonts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "文件读取失败"
            } catch (_: OutOfMemoryError) {
                message = "内存不足，请选择社交尺寸后重试"
            } finally { busy = false }
        }
    }

    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !busy) {
            importJob = ui.launch {
                busy = true
                imported = 0
                message = ""
                try {
                    message = withContext(Dispatchers.IO) {
                        store.library.importTree(uri) { imported = it }
                    }
                } catch (e: CancellationException) {
                    message = "已取消导入"
                    throw e
                } catch (e: Exception) {
                    message = e.message ?: "文件夹读取失败"
                } finally {
                    imported = -1
                    busy = false
                }
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) operation {
            val before = recipe
            val selection = kind
            val mode = scope
            if (selection == Pick.PHOTO) {
                photo = uri
                ""
            } else {
                val m = before.marks
                val updated = withContext(Dispatchers.IO) {
                    when (selection) {
                        Pick.CUBE, Pick.NP3 -> before.copy(
                            color = files.color(uri, selection == Pick.NP3).copy(adjust = before.color.adjust))
                        Pick.STAMP -> before.copy(marks = m.copy(
                            stamp = (m.stamp ?: StampMark()).copy(imageUri = files.stamp(uri))))
                        Pick.SIGNATURE_FONT -> before.copy(marks = m.copy(
                            signature = (m.signature ?: SignatureMark()).copy(fontId = files.font(uri))))
                        Pick.WATERMARK_FONT -> before.copy(marks = m.copy(
                            watermark = (m.watermark ?: WatermarkMark()).copy(fontId = files.font(uri))))
                        Pick.PLATE_FONT -> before.copy(layout = before.layout.setOption("font", files.font(uri)))
                        Pick.PRESET -> files.import(uri, before, mode)
                        Pick.PHOTO -> before
                    }
                }
                edit(updated)
                if (selection == Pick.CUBE || selection == Pick.NP3) {
                    val title = updated.color.np3?.displayName ?: withContext(Dispatchers.IO) {
                        files.name(uri).substringBeforeLast('.')
                    }
                    editingLook = null
                    pendingLook = StudioLook(title, updated.color.copy(adjust = Adjust()))
                }
                if (selection == Pick.PRESET) "已套用 · ${mode.label}" else "已导入"
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) operation {
            val snapshot = recipe
            withContext(Dispatchers.IO) { files.export(uri, snapshot) }
            "配方已保存"
        }
    }
    val parameters = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val ref = recipe.color.np3
        if (uri != null && ref != null) operation {
            val size = withContext(Dispatchers.IO) { files.exportParameters(uri, ref) }
            "已另存纯参数版 · $size 字节。相机兼容性需实测。"
        }
    }
    fun pick(value: Pick) {
        kind = value
        message = ""
        runCatching { open.launch(arrayOf(if (value == Pick.STAMP) "image/*" else "*/*")) }
            .onFailure { message = "无法打开文件选择器" }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) photo = it
    }
    LaunchedEffect(message) {
        if (message.isNotBlank()) NlFeedback.show(store.context, message, long = true)
    }
    fun publish() {
        val uri = photo ?: return
        val snapshot = recipe
        sheet = null
        operation {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                var warning = ""
                store.io.publish(uri, files.name(uri), snapshot, null, { warning = it }, { job.ensureActive() })
                if (warning.isBlank()) "副本已保存到相册 · NLinkStudio" else "副本已保存 · $warning"
            }
        }
    }

    sheet?.let { page ->
        StudioSheet(page, store, state, callbacks, auto, {
            store.settings.autoFinishEnabled = it
            auto = it
            if (!it) store.pipeline.cancel()
        }, recipe.export, { edit(recipe.copy(export = it), "output") }, { sheet = it }, ::publish,
            gallery = {
                sheet = null
                runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { pick(Pick.PHOTO) }
            },
            file = { sheet = null; pick(Pick.PHOTO) },
            sample = if (photo == null) null else { { sheet = null; photo = null } })
    }
    if (!state.visible) return
    val c = NLinkTheme.colors
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.blockGap, vertical = NLinkSpacing.inlineGap),
            verticalAlignment = Alignment.CenterVertically) {
            Text("处理", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Row(Modifier.clip(MaterialTheme.shapes.small).clickable { sheet = Sheet.AUTO }
                .padding(horizontal = NLinkSpacing.rowGap).height(NLinkSpacing.space40),
                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(NLinkSpacing.space8).background(if (state.autoDownload || auto) c.stateSuccess else c.textDisabled, CircleShape))
                Text(if (status.queued > 0) "出片中 ${status.queued}" else "自动出片", style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(NLinkSpacing.space16))
            }
            NLinkPrimaryButton({ sheet = if (photo == null) Sheet.PICK else Sheet.SAVE },
                Modifier.height(NLinkSpacing.space40), enabled = !busy,
                contentPadding = PaddingValues(horizontal = NLinkSpacing.blockGap)) {
                Text(if (busy) "处理中…" else if (photo == null) "选择照片" else "保存副本")
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val preview = rememberPreview(store, photo, recipe, dragging)
            val canvasHeight = minOf(maxHeight * .46f, maxWidth * 2 / 3)
            Column(Modifier.fillMaxSize()) {
                StudioPreview(preview, Modifier.fillMaxWidth().height(canvasHeight),
                    recipe, photo == null, history, { sheet = Sheet.PICK }, ::applyHistory, ::edit,
                    editingLayout = panel == Panel.LAYOUT, gesture = ::gesture)
                HorizontalDivider(thickness = Dp.Hairline, color = c.borderHairline)
                Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.inlineGap)) {
                    Panel.entries.forEach { tab ->
                        val active = panel == tab
                        val tint = if (!active) MaterialTheme.colorScheme.onSurfaceVariant
                            else if (c.isDark) c.accent else MaterialTheme.colorScheme.onSurface
                        Column(Modifier.weight(1f).selectable(active, role = Role.Tab, onClick = { panel = tab })
                            .padding(top = NLinkSpacing.rowGap), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(painterResource(tab.icon), null, Modifier.size(NLinkSpacing.space24), tint = tint)
                            Text(tab.title, Modifier.padding(top = NLinkSpacing.tightGap, bottom = NLinkSpacing.inlineGap),
                                color = tint, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            Box(Modifier.size(NLinkSpacing.space24, NLinkSpacing.space2)
                                .background(if (active) c.accent else androidx.compose.ui.graphics.Color.Transparent))
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (imported >= 0) Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.blockGap),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("正在导入文件夹 · $imported 款", Modifier.weight(1f))
                    NLinkActionButton(onClick = { importJob?.cancel() }) { Text("取消") }
                }
                key(panel) {
                    CompositionLocalProvider(LocalStudioGesture provides ::gesture) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(NLinkSpacing.blockGap), verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
                            if (!busy) when (panel) {
                                Panel.COLOR -> {
                                    Colors(preview.input, recipe.color, files, ::pick, store.library, {
                                        runCatching { tree.launch(null) }.onFailure { message = "无法打开系统文件夹选择器" }
                                    }, looks, { item, existing ->
                                        editingLook = item.takeIf { existing }
                                        pendingLook = item
                                    }, {
                                        runCatching { parameters.launch("PICCON01.NP3") }
                                            .onFailure { message = "无法创建 NP3 文件" }
                                    }) { color, group -> edit(recipe.copy(color = color), group) }
                                    recipe.color.notice().takeIf { it.isNotBlank() }?.let { Hint(it) }
                                }
                                Panel.ADJUST -> Adjustments(recipe.color) { color, group -> edit(recipe.copy(color = color), group) }
                                Panel.LAYOUT -> Layout(preview.input, store, recipe, fonts, { pick(Pick.PLATE_FONT) }) {
                                    edit(recipe.copy(layout = it))
                                }
                                Panel.MARKS -> Marks(recipe.marks, fonts, ::pick,
                                    onFont = { id, label ->
                                        operation {
                                            if (label == null) files.deleteFont(id) else files.rename(id, label)
                                            if (label == null) "字体已删除，自动回退系统字体" else "字体已重命名"
                                        }
                                    },
                                ) { edit(recipe.copy(marks = it), "marks") }
                                Panel.PRESET -> {
                                    Hint("选择本次导入要替换的部分，其他设置保持原样。")
                                    Choices(RecipeScope.entries, scope, { it.label }) { scope = it }
                                    Row {
                                        NLinkActionButton(onClick = { pick(Pick.PRESET) }) { Text("导入 JSON") }
                                        NLinkActionButton(onClick = {
                                            runCatching { export.launch("NLink-${FinishJson.fingerprint(recipe)}.json") }
                                                .onFailure { message = "无法创建文件" }
                                        }) { Text("导出完整配方") }
                                    }
                                    Hint("JSON 只保存配置。换手机时请先导入同一份 NP3、LUT、字体或印章文件。")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
