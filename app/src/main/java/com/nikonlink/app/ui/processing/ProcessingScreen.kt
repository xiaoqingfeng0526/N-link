package com.nikonlink.app.ui.processing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
        FinishEditor(store, state, callbacks, modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background).padding(bottom = dock).imePadding())
    }
}

internal enum class Sheet(val title: String) {
    AUTO("自动出片"), OUTPUT("输出规格"), SHARE("分享默认值"), SAVE("保存副本"), PICK("选择照片")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSheet(
    page: Sheet, store: FinishStore, state: ProcessingUiState, callbacks: ProcessingCallbacks,
    auto: Boolean, setAuto: (Boolean) -> Unit, output: ExportLayer, setOutput: (ExportLayer) -> Unit,
    navigate: (Sheet?) -> Unit, publish: () -> Unit, gallery: () -> Unit, file: () -> Unit, sample: (() -> Unit)?,
) {
    var nef by remember { mutableStateOf(store.settings.includeNef) }
    var format by remember { mutableStateOf(AutoOutput.mode(store.settings.captureFormat)) }
    var applyRecipe by remember { mutableStateOf(store.settings.captureUseRecipe) }
    val recipe by store.recipe.collectAsStateWithLifecycle()
    val status by store.status.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = { navigate(null) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        val inset = Modifier.padding(horizontal = NLinkSpacing.pageMargin)
        if (page == Sheet.SAVE || page == Sheet.PICK) {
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
                    Sheet.OUTPUT, Sheet.SAVE -> Column(inset, verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
                        Output(output, setOutput)
                        if (auto) Hint("自动出片也会使用以上设置")
                        if (page == Sheet.SAVE) NLinkPrimaryButton(publish, Modifier.fillMaxWidth()) {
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
                        NLinkSwitchRow(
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
                        if (format != AutoOutput.Mode.NEF) {
                            val look = when (recipe.color.source) {
                                ColorSource.BUILTIN -> listOf("原色", "暖调胶片", "冷调青蓝", "褪色", "银盐黑白", "杂志浓郁")[recipe.color.filter.ordinal]
                                ColorSource.NONE -> "原色"
                                ColorSource.NP3 -> recipe.color.np3?.displayName ?: "NP3"
                                ColorSource.CUBE -> "LUT"
                            }
                            NLinkSwitchRow("自动套用当前配方", applyRecipe, {
                                applyRecipe = it
                                store.settings.captureUseRecipe = it
                            }, subtitle = "当前滤镜 · $look。按输出规格保存一张 JPEG，包含调整、版式和标注。")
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
