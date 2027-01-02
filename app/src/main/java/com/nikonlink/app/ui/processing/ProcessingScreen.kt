package com.nikonlink.app.ui.processing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.AutoOutput
import com.nikonlink.app.camera.gallery.export.ExportStyle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun ProcessingScreen(
    state: ProcessingUiState,
    callbacks: ProcessingCallbacks,
    store: FinishStore,
    modifier: Modifier = Modifier,
) {
    val dock = with(LocalDensity.current) { state.dockBottomPaddingPx.toDp() }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        val content = modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background).padding(bottom = dock)
        if (state.photoEditor) {
            val film by store.film.collectAsStateWithLifecycle()
            val selection = film.current?.let(store::filmPhoto)
            if (selection == null) {
                Box(content, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val host = androidx.compose.ui.platform.LocalContext.current.mainActivity()
                LaunchedEffect(selection.uri) { host?.rememberEditorPhoto(selection.uri) }
                val ui = rememberSaveableEditorUi()
                NLinkTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        key(selection.source) {
                            PhotoEntryGate92(store, selection, state.visible, !film.follow || film.paused,
                                content, onBack = { host?.switchToTab(com.nikonlink.app.MainActivity.TAB_ALBUM) }) {
                                FinishEditor(store, state, callbacks, content, selection, film, ui)
                            }
                        }
                    }
                }
            }
        } else FinishEditor(store, state, callbacks, content.imePadding())
    }
}

internal enum class Sheet(val title: String) {
    AUTO("自动下载"), OUTPUT("出片设置"), SHARE("分享默认值"), SAVE("保存副本"), PICK("选择照片"),
    SOURCE("配方来源"), QUEUE("出片队列")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSheet(
    page: Sheet, store: FinishStore, state: ProcessingUiState, callbacks: ProcessingCallbacks,
    auto: Boolean, setAuto: (Boolean) -> Unit, output: ExportLayer, setOutput: (ExportLayer) -> Unit,
    navigate: (Sheet?) -> Unit, publish: () -> Unit, gallery: () -> Unit, file: () -> Unit, sample: (() -> Unit)?,
    hdrPeople282:Boolean=false,
) {
    var nef by remember { mutableStateOf(store.settings.includeNef) }
    var format by remember { mutableStateOf(AutoOutput.mode(store.settings.captureFormat)) }
    val config by store.autoStudio.collectAsStateWithLifecycle()
    val presets by store.presets.collectAsStateWithLifecycle()
    val jobs by remember { store.studio.queueRows47() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val status by store.status.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = { navigate(null) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        val inset = Modifier.padding(horizontal = NLinkSpacing.pageMargin)
        if (page in listOf(Sheet.SAVE, Sheet.PICK, Sheet.SOURCE, Sheet.QUEUE)) {
            Text(page.title, inset, style = MaterialTheme.typography.titleLarge)
        } else {
            Box(inset) { Choices(listOf(Sheet.AUTO, Sheet.OUTPUT, Sheet.SHARE), page, { it.title }, navigate) }
        }
        key(page) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(top = NLinkSpacing.rowGap, bottom = NLinkSpacing.sectionGap)) {
                when (page) {
                    Sheet.PICK -> {
                        NLinkListRow("从相机相册选择", onClick = { navigate(null); callbacks.onSelectCameraPhoto() })
                        NLinkListRow("从手机相册选择", onClick = gallery)
                        NLinkListRow("从文件选择", value = "含 NEF", onClick = file)
                        if (sample != null) NLinkListRow("切回 AI 样片", onClick = sample)
                    }
                    Sheet.SOURCE -> {
                        var chooseFixed by rememberSaveable { mutableStateOf(false) }
                        if(hdrPeople282) {
                            Box(inset){ Hint("按人物美颜与 HDR 无法同时使用。请先关闭自动出片 HDR，或选择原图。") }
                            NLinkListRow("前往出片设置",onClick={navigate(Sheet.OUTPUT)})
                        }
                        if (!chooseFixed || hdrPeople282) StudioSource.entries.forEach { source ->
                            if(hdrPeople282 && source!=StudioSource.ORIGINAL)return@forEach
                            val selected = !config.unresolvedSource197 && config.source == source
                            NLinkListRow(source.label, value = if (selected) "当前使用" else "", onClick = {
                                if (source == StudioSource.FIXED) chooseFixed = true
                                else { store.pickStudioSource(source); navigate(null) }
                            })
                        }
                        if (chooseFixed && !hdrPeople282) {
                            NLinkListRow("取消选择固定预设", onClick = { chooseFixed = false })

                            if (presets.isEmpty()) Box(inset) { Hint("尚无固定预设。先在样片页面存为预设。") }
                            else presets.forEach { preset ->
                                NLinkListRow(preset.meta.displayName,
                                    value = if (preset == config.fixed) "当前预设" else "",
                                    onClick = { store.pickStudioSource(StudioSource.FIXED, preset); navigate(null) })
                            }
                        }
                        if (config.source == StudioSource.PREVIOUS) Box(inset) { Hint("没有成功出片历史时，只保留新照片，不擅自替换效果。") }
                    }
                    Sheet.QUEUE -> {
                        val batch47 by FinishProgress47.state.collectAsStateWithLifecycle()
                        if(batch47.total>0)Box(inset){Hint(batch47.summary)}
                        if (jobs.isEmpty()&&batch47.total==0) Box(inset) { Hint("暂无出片任务") }
                        val active47=batch47.items.associateBy{it.ticket}
                        jobs.forEach { job ->
                            val item47=active47[job.ticket]?.takeIf {
                                job.state in setOf("queued","running") && it.state in setOf("queued","running","cancelled","blocked_pair","waiting_pair")
                            }
                            val phase = item47?.progressLabel ?: when (job.state) {
                "blocked_base" -> job.failure.ifBlank { "底色待处理" }
                                "queued" -> "等待"
                                "running" -> "处理中"
                                "done" -> "已保存副本"
                                else -> "失败 · " + job.failure
                            }
                            Column(inset.padding(bottom = NLinkSpacing.rowGap)) {
                                Text(job.name, style = MaterialTheme.typography.titleMedium)
                                Hint(phase + if (job.automatic) " · 自动" else " · 手动")
                                item47?.fraction?.let { pct -> LinearProgressIndicator(progress={pct},modifier=Modifier.fillMaxWidth()) }
                                if (job.state in setOf("failed","blocked_base")) NLinkActionButton(onClick = { store.retryJob(job.ticket) }) { Text("重试") }
                            }
                        }
                        if (status.warning.isNotEmpty()) Box(inset) { Hint(status.warning) }
                    }
                    Sheet.OUTPUT, Sheet.SAVE -> Column(inset, verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
                        if (output.pendingOutput154) {
                            val current154 by store.autoStudio.collectAsStateWithLifecycle()
                            val delivery154 = current154.delivery
                            Hint("出片设置无法读取。请确认副本规格，再到任务中重试。已保存的原片不会改变。")
                            val quick154 = delivery154 == AutoDelivery11.QUICK
                            val both154 = delivery154 == AutoDelivery11.BOTH
                            NLinkActionButton({
                                store.confirmAutoOutput154(ExportLayer(
                                    sizeMode = if (quick154) SizeMode.SOCIAL else SizeMode.SOURCE
                                ), delivery154)
                            }) { Text(when {
                                quick154 -> "确认快速 JPEG · 92%"
                                both154 -> "确认快速和原尺寸 JPEG · 92%"
                                else -> "确认原尺寸 JPEG · 92%"
                            }) }
                            if (!quick154) NLinkActionButton({
                                store.confirmAutoOutput154(ExportLayer(sizeMode = SizeMode.SOURCE,
                                    format = StillFormat129.PNG), delivery154)
                            }) { Text(if (both154) "确认快速 JPEG 和原尺寸 PNG" else "确认 NEF 原尺寸 PNG") }
                            else Hint("仅快速出片使用 JPEG。需要 PNG 时请先切换交付模式。")
                        } else if (page == Sheet.OUTPUT || state.photoEditor) {
                            val auto217 = page == Sheet.OUTPUT && !state.photoEditor
                            if (output.format == StillFormat129.PNG) {
                                Hint("原尺寸 PNG 需要 NEF，仅支持 SDR，不支持塑形。快速副本仍为 JPEG。")
                                NLinkActionButton({
                                    if (auto217) store.selectFormat217(config, StillFormat129.JPEG)
                                    else setOutput(output.copy(format = StillFormat129.JPEG))
                                }) { Text("改用 JPEG") }
                            } else {
                                if (auto217) {
                                    val current217 by store.recipe.collectAsStateWithLifecycle()
                                    val conflict217 = store.pngConflict217(config, current217)
                                    NLinkActionButton({ store.selectFormat217(config, StillFormat129.PNG) },
                                        enabled = conflict217 == null) { Text("改用 NEF 原尺寸 PNG") }
                                    Hint(conflict217 ?: "需要 NEF，仅支持 SDR，不支持塑形。快速副本仍为 JPEG。")
                                    if (hdrPeople282) Hint("按人物美颜与 HDR 无法同时使用。请关闭自动出片 HDR，或关闭按人物模式。")
                                    if (output.ultraHdr) NLinkActionButton({
                                        store.editOutput217(config, output.copy(ultraHdr = false))
                                    }) { Text("关闭自动出片 HDR") }
                                }
                                Output(output) { next ->
                                    if (auto217) store.editOutput217(config, next) else setOutput(next)
                                }
                            }
                            NLinkSwitchRow("保存到下载目录", output.toDownloads,
                                { if (auto217) store.editOutput217(config, output.copy(toDownloads = it)) else setOutput(output.copy(toDownloads = it)) }, subtitle = "关闭时，成片副本保存在系统图片目录。")
                        } else Hint("样片副本使用出片设置中的输出规格，不改变生效配方。")
                        if (page == Sheet.OUTPUT) Hint("只影响之后入队的任务，原件与在途任务不变。")
                        if (page == Sheet.SAVE && !output.pendingOutput154) NLinkPrimaryButton(publish, Modifier.fillMaxWidth()) {
                            Text("保存到相册")
                        }
                    }
                    Sheet.SHARE -> {
                        LutRow(state.lutName, callbacks.onImportLut, callbacks.onClearLut)
                        Text("分享版式", inset, style = MaterialTheme.typography.titleMedium)
                        StyleChips(state.exportStyle, callbacks.onSelectExportStyle)
                        Box(inset) { Hint("仅用于分享页。单次分享时的改动不会写回这里。") }
                    }
                    Sheet.AUTO -> {
                        NLinkSwitchRow("USB 仅联机收片", state.intakeLabel.isNotEmpty(),
                            callbacks.onIntake, subtitle=if(state.intakeLabel.isEmpty()) "机身取景拍摄，不开启手机监看。"
                                else state.intakeLabel+" · 只收新片，不补下载卡内旧照片。")
                        if(state.intakeLabel.isEmpty()) NLinkSwitchRow(
                            title = stringResource(R.string.txt_自动下载新照),
                            subtitle = stringResource(R.string.txt_自动下载新照说明),
                            checked = state.autoDownload,
                            onCheckedChange = callbacks.onToggleAutoDownload,
                        )
                        Column(inset) {
                            Text("自动下载保留格式", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(NLinkSpacing.inlineGap))
                            Choices(AutoOutput.Mode.entries, format, { it.label }) {
                                format = it
                                store.settings.captureFormat = it.name
                            }
                            Hint(when (format) {
                                AutoOutput.Mode.JPEG -> "优先使用机内 JPEG。只有 NEF 时提取内嵌 JPEG，手机不保留 NEF。"
                                AutoOutput.Mode.NEF -> "只下载 NEF，跳过 JPEG。原始数据不套滤镜。"
                                AutoOutput.Mode.BOTH -> "保留 NEF 原片和 JPEG。相机只拍 JPEG 时仅保存 JPEG。"
                            })
                        }
                        NLinkListRow(
                            title = stringResource(R.string.txt_下载画质),
                            value = state.downloadQuality,
                            onClick = callbacks.onClickQuality,
                        )
                        NLinkListRow(
                            title = stringResource(R.string.txt_默认保存路径),
                            value = state.savePath,
                            onClick = callbacks.onClickSavePath,
                        )
                        HorizontalDivider(inset, Dp.Hairline, NLinkTheme.colors.borderHairline)
                        NLinkSwitchRow("手动下载另存成片", auto, setAuto,
                            subtitle = "仅相册手动下载时额外保留一张修片副本。")
                        if (auto) NLinkSwitchRow("手动出片包含 NEF", nef, {
                            store.settings.includeNef = it
                            nef = it
                        }, subtitle = "提取相机内嵌 JPEG，不解码 RAW")
                        Column(Modifier.padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.rowGap)) {
                            if (status.queued > 0) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Hint("正在处理 ${status.processing} · 剩余 ${status.queued} 张")
                                NLinkActionButton(onClick = { store.pipeline.cancel() }) { Text("取消本批出片") }
                            }
                            Hint(status.summary.ifBlank { "暂无处理记录" })
                            if (status.warning.isNotEmpty()) Hint(status.warning)
                            if (status.failure.isNotEmpty()) Text("最近失败 · ${status.failure}",
                                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/** LUT 行：当前文件名 + 导入/更换 + 清除（与分享页共用同一份缓存与偏好项） */
@Composable
private fun LutRow(
    lutName: String?,
    onImport: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.rowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.txt_lut文件名),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = lutName ?: stringResource(R.string.txt_lut未导入),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (lutName != null) {
            NLinkActionButton(onClick = onClear) {
                Text(
                    text = stringResource(R.string.txt_lut清除),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        NLinkActionButton(onClick = onImport) {
            Text(
                text = stringResource(
                    if (lutName != null) R.string.txt_lut更换 else R.string.txt_lut导入,
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** 版式三选一（ExportStyle 的展示映射；NONE 也在这儿，选了就等于「不加版式」） */
@Composable
private fun StyleChips(
    selected: ExportStyle,
    onSelect: (ExportStyle) -> Unit,
) {
    val options = listOf(
        R.string.txt_版式无样式 to ExportStyle.NONE,
        R.string.txt_版式参数栏 to ExportStyle.PARAM_BAR,
        R.string.txt_版式白边框 to ExportStyle.WHITE_BORDER,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.rowGap),
        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
    ) {
        options.forEach { (labelRes, style) ->
            NLinkChip(
                label = stringResource(labelRes),
                selected = selected == style,
                onClick = { onSelect(style) },
                borderWidth = Dp.Hairline,
            )
        }
    }
}
