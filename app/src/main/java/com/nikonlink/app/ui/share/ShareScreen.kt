package com.nikonlink.app.ui.share

import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.export.ExportStyle
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.component.NLinkSecondaryButton
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Immutable
data class ShareThumbUi(
    val key: String,
    val fileName: String,
    val bitmap: ImageBitmap?,
)

@Immutable
data class ShareTargetUi(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: ImageBitmap?,
)

@Immutable
data class ShareUiState(
    val subtitle: String = "",
    val canPreview: Boolean = true,
    val isPreviewMode: Boolean = true,
    val qualityNote: String = "",
    val exportStyle: ExportStyle = ExportStyle.NONE,
    val lutName: String = "未导入（可选）",
    val hasLut: Boolean = false,
    val curveName: String? = null,
    val thumbs: List<ShareThumbUi> = emptyList(),
    val extraThumbCount: Int = 0,
    val preparing: Boolean = false,
    val prepareProgress: Float = 0f,
    val prepareText: String = "",
    val noteText: String? = null,
    val targets: List<ShareTargetUi> = emptyList(),
)

@Composable
fun ShareScreen(
    state: ShareUiState,
    onClose: () -> Unit,
    onSelectPreviewMode: (Boolean) -> Unit,
    onSelectStyle: (ExportStyle) -> Unit,
    onImportLut: () -> Unit,
    onClearLut: () -> Unit,
    onImportCurve: () -> Unit,
    onClearCurve: () -> Unit,
    onClickTarget: (ShareTargetUi) -> Unit,
    onClickMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = NLinkSpacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(NLinkSpacing.space48),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back),
                    contentDescription = "关闭",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(NLinkSpacing.space24),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "分享",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (state.subtitle.isNotBlank()) {
                    Text(
                        text = state.subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textTertiary,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = NLinkSpacing.pageMargin,
                vertical = NLinkSpacing.blockGap,
            ),
            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.blockGap),
        ) {
            // 1. Thumbnails strip
            if (state.thumbs.isNotEmpty()) {
                item(key = "thumbs") {
                    NLinkCard(contentPadding = PaddingValues(NLinkSpacing.rowGap)) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            items(state.thumbs, key = { it.key }) { thumb ->
                                Box(
                                    modifier = Modifier
                                        .size(NLinkSpacing.space64)
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(c.surfaceSunken),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (thumb.bitmap != null) {
                                        Image(
                                            bitmap = thumb.bitmap,
                                            contentDescription = thumb.fileName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_nav_camera),
                                            contentDescription = thumb.fileName,
                                            tint = c.textTertiary,
                                            modifier = Modifier.size(NLinkSpacing.space24),
                                        )
                                    }
                                }
                            }
                            if (state.extraThumbCount > 0) {
                                item(key = "extra") {
                                    Box(
                                        modifier = Modifier
                                            .size(NLinkSpacing.space48, NLinkSpacing.space64)
                                            .clip(MaterialTheme.shapes.medium)
                                            .background(c.surfaceAlt),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "+${state.extraThumbCount}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Quality & Style options
            if (state.canPreview) {
                item(key = "quality") {
                    NLinkCard {
                        Text(
                            text = "发送方式",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                        Row(horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                            NLinkChip(
                                label = "预览副本",
                                selected = state.isPreviewMode,
                                onClick = { onSelectPreviewMode(true) },
                            )
                            NLinkChip(
                                label = "原图",
                                selected = !state.isPreviewMode,
                                onClick = { onSelectPreviewMode(false) },
                            )
                        }
                        if (state.qualityNote.isNotBlank()) {
                            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                            Text(
                                text = state.qualityNote,
                                style = MaterialTheme.typography.labelMedium,
                                color = c.textTertiary,
                            )
                        }

                        if (state.isPreviewMode) {
                            Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))
                            HorizontalDivider(thickness = 1.dp, color = c.borderHairline)
                            Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))

                            Text(
                                text = "本次分享的出片样式",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                            Row(horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                                NLinkChip(
                                    label = "无样式",
                                    selected = state.exportStyle == ExportStyle.NONE,
                                    onClick = { onSelectStyle(ExportStyle.NONE) },
                                )
                                NLinkChip(
                                    label = "参数栏",
                                    selected = state.exportStyle == ExportStyle.PARAM_BAR,
                                    onClick = { onSelectStyle(ExportStyle.PARAM_BAR) },
                                )
                                NLinkChip(
                                    label = "白边框",
                                    selected = state.exportStyle == ExportStyle.WHITE_BORDER,
                                    onClick = { onSelectStyle(ExportStyle.WHITE_BORDER) },
                                )
                            }

                            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "3D LUT · 模拟效果",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = state.lutName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = c.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (state.hasLut) {
                                        NLinkActionButton(onClick = onClearLut) {
                                            Text(text = "清除", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                    NLinkActionButton(onClick = onImportLut) {
                                        Text(
                                            text = if (state.hasLut) "更换 LUT" else "导入 LUT",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("NP3 · 曲线精确，参数近似", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = state.curveName ?: "未使用",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = c.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (state.curveName != null) {
                                    NLinkActionButton(onClick = onClearCurve) { Text("清除") }
                                }
                                NLinkActionButton(onClick = onImportCurve) {
                                    Text(if (state.curveName == null) "导入 NP3" else "更换 NP3")
                                }
                            }
                        }
                    }
                }
            }

            // 3. Preparation progress / status note
            if (state.preparing || !state.noteText.isNullOrBlank()) {
                item(key = "prepare_status") {
                    NLinkCard {
                        if (state.preparing) {
                            Text(
                                text = state.prepareText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                            LinearProgressIndicator(
                                progress = { state.prepareProgress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(NLinkSpacing.space4),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = c.surfaceSunken,
                            )
                        }
                        if (!state.noteText.isNullOrBlank()) {
                            if (state.preparing) Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                            Text(
                                text = state.noteText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 4. Target Apps Grid (4 columns)
            item(key = "targets") {
                NLinkCard {
                    Text(
                        text = "发送到应用",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                    if (state.targets.isEmpty()) {
                        Text(
                            text = "未找到可接收此类文件的应用，请尝试下方「更多分享方式」。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.textTertiary,
                        )
                    } else {
                        val rows = state.targets.chunked(4)
                        Column(verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
                            rows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                                ) {
                                    rowItems.forEach { target ->
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(MaterialTheme.shapes.small)
                                                .background(c.surfaceAlt)
                                                .clickable { onClickTarget(target) }
                                                .padding(vertical = NLinkSpacing.rowGap, horizontal = NLinkSpacing.space4),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            if (target.icon != null) {
                                                Image(
                                                    bitmap = target.icon,
                                                    contentDescription = target.label,
                                                    modifier = Modifier.size(NLinkSpacing.space40),
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                                            Text(
                                                text = target.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    }
                                    repeat(4 - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))
                    NLinkSecondaryButton(
                        onClick = onClickMore,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "更多分享方式",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}
