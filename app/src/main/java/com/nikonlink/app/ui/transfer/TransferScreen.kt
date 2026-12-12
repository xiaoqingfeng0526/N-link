package com.nikonlink.app.ui.transfer

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.AlbumSource
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.PhotoFilter
import com.nikonlink.app.ui.component.NLinkBadge
import com.nikonlink.app.ui.component.NLinkBadgeVariant
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Immutable
data class TransferUiState(
    val title: String = "相册",
    val activeAlbum: AlbumSource = AlbumSource.CAMERA,
    val markedCount: Int = 0,
    val photoFilter: PhotoFilter = PhotoFilter.ALL,
    val onlyNotDownloaded: Boolean = false,
    val skipDownloadedInMarks: Boolean = false,
    val showProtectChip: Boolean = false,
    val protectChipLabel: String = "已筛选",
    val sortLabel: String = "时间↓",
    val showSortButton: Boolean = true,
    val multiSelectMode: Boolean = false,
    val selectedHandles: Set<Int> = emptySet(),
    val markedHandles: Set<Int> = emptySet(),
    val downloadedHandles: Set<Int> = emptySet(),
    val photos: List<CameraFile> = emptyList(),
    val thumbVersion: Int = 0,
    val showSkeleton: Boolean = false,
    val emptyMessage: String = "暂无照片",
    val downloadStatsText: String? = null,
    val studioPick: Boolean = false,
    val loadingStudioPhoto: Boolean = false,
    val queueProgress: Float = 0f,
    val queuePillText: String? = null,
    val markButtonLabel: String = "标记",
    val dockBottomPaddingPx: Int = 0,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TransferScreen(
    state: TransferUiState,
    thumbLookup: (Int) -> Bitmap?,
    onRequestThumb: (Int) -> Unit,
    onClickRefresh: () -> Unit,
    onClickSort: () -> Unit,
    onToggleSkipDownloaded: () -> Unit,
    onClickMultiSelect: () -> Unit,
    onClickQueuePill: () -> Unit,
    onSelectFilter: (PhotoFilter) -> Unit,
    onToggleNotDownloaded: () -> Unit,
    onClickPhoto: (CameraFile, Int) -> Unit,
    onSelectRange: (List<Int>, Boolean) -> Unit,
    onSelectDay: (List<Int>) -> Unit,
    onSelectAlbum: (AlbumSource) -> Unit,
    onClickSelectAll: () -> Unit,
    onClickMark: () -> Unit,
    onClickDownload: () -> Unit,
    onClickShare: () -> Unit,
    onClickDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    val density = LocalDensity.current
    val dockBottomDp = with(density) { state.dockBottomPaddingPx.toDp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar (56dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = NLinkSpacing.pageMargin),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (state.loadingStudioPhoto) "正在读取原片…" else if (state.studioPick) "选择相机照片" else state.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.showSortButton) {
                        TextButton(
                            onClick = onClickSort,
                            contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp),
                        ) {
                            Text(text = state.sortLabel, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    TextButton(
                        onClick = onClickMultiSelect,
                        contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp),
                    ) {
                        Text(
                            text = if (state.multiSelectMode || state.studioPick) "取消" else "多选",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    IconButton(
                        onClick = onClickRefresh,
                        modifier = Modifier.size(NLinkSpacing.space40),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = "刷新相册",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(NLinkSpacing.space20),
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = c.borderHairline)

            // Filter Chips Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.inlineGap),
                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val baseFilters = listOf(
                    PhotoFilter.ALL,
                    PhotoFilter.PHOTOS,
                    PhotoFilter.RAW,
                    PhotoFilter.JPEG,
                    PhotoFilter.VIDEO,
                )
                baseFilters.forEach { f ->
                    NLinkChip(
                        label = f.label,
                        selected = state.photoFilter == f,
                        onClick = { onSelectFilter(f) },
                    )
                }
                if (state.activeAlbum == AlbumSource.CAMERA) {
                    NLinkChip(
                        label = "未下载",
                        selected = state.onlyNotDownloaded,
                        onClick = onToggleNotDownloaded,
                    )
                    if (state.showProtectChip) {
                        NLinkChip(
                            label = state.protectChipLabel,
                            selected = state.photoFilter == PhotoFilter.PROTECTED,
                            onClick = { onSelectFilter(PhotoFilter.PROTECTED) },
                        )
                    }
                } else if (state.activeAlbum == AlbumSource.MARKED) {
                    NLinkChip(
                        label = "跳过已下载",
                        selected = state.skipDownloadedInMarks,
                        onClick = onToggleSkipDownloaded,
                    )
                }
            }

            // Download stats + Queue pill bar
            if (!state.downloadStatsText.isNullOrBlank() || !state.queuePillText.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.tightGap),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.downloadStatsText.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!state.queuePillText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(NLinkSpacing.inlineGap))
                        Row(Modifier.clip(CircleShape).clickable(onClick = onClickQueuePill)
                            .padding(NLinkSpacing.tightGap), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                            Text(state.queuePillText, color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelMedium)
                            Box(Modifier.size(NLinkSpacing.space32), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(progress = { state.queueProgress },
                                    modifier = Modifier.fillMaxSize(), strokeWidth = NLinkSpacing.space2,
                                    color = c.accentEdge, trackColor = c.borderStrong)
                                Icon(painterResource(R.drawable.ic_studio_import), "下载队列", Modifier.size(NLinkSpacing.space16),
                                    tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }

            // Main Content: Skeleton / Empty / 3-column Photo Grid
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.showSkeleton -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(
                                start = NLinkSpacing.space4,
                                end = NLinkSpacing.space4,
                                top = NLinkSpacing.space4,
                                bottom = dockBottomDp + 80.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(12) {
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(c.surfaceSunken),
                                )
                            }
                        }
                    }

                    state.photos.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(NLinkSpacing.space32),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = state.emptyMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.textTertiary,
                            )
                        }
                    }

                    else -> {
                        val grid = rememberLazyGridState()
                        var columns by rememberSaveable { mutableIntStateOf(3) }
                        val current by rememberUpdatedState(state)
                        val groups = remember(state.photos, state.sortLabel) {
                            val date = java.text.SimpleDateFormat("yyyy年M月d日", java.util.Locale.CHINA)
                            state.photos.withIndex().groupBy { entry ->
                                val day = entry.value.captureTimeMillis?.let { date.format(java.util.Date(it)) } ?: "日期未知"
                                if (state.sortLabel.startsWith("类型")) entry.value.fileName.substringAfterLast('.', "").uppercase() + " · " + day else day
                            }
                        }
                        val handles = remember(groups) { groups.values.flatten().map { it.value.handle } }
                        val positions = remember(handles) { handles.withIndex().associate { it.value to it.index } }
                        val gesture = Modifier.pointerInput(grid) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var factor = 1f
                                var resized = false
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } >= 2) {
                                        factor *= event.calculateZoom()
                                        if (factor < .79f || factor > 1.24f) {
                                            columns = (columns + if (factor < 1f) 1 else -1).coerceIn(1, 6)
                                            factor = 1f
                                            resized = true
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else if (resized) event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }.pointerInput(handles, state.studioPick) {
                            if (state.studioPick) return@pointerInput
                            fun hit(point: androidx.compose.ui.geometry.Offset): Int? {
                                val item = grid.layoutInfo.visibleItemsInfo.firstOrNull {
                                    point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                                        point.y >= it.offset.y && point.y < it.offset.y + it.size.height
                                } ?: return null
                                return positions[item.key as? Int ?: return null]
                            }
                            var last: Int? = null
                            var select = true
                            detectDragGesturesAfterLongPress(
                                onDragStart = { point ->
                                    last = hit(point)
                                    last?.let { index ->
                                        val handle = handles[index]
                                        select = handle !in current.selectedHandles
                                        onSelectRange(listOf(handle), select)
                                    }
                                },
                                onDrag = { change, _ ->
                                    val start = last
                                    val end = hit(change.position)
                                    if (start != null && end != null && start != end) {
                                        onSelectRange(handles.subList(minOf(start, end), maxOf(start, end) + 1), select)
                                        last = end
                                    }
                                },
                            )
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = grid,
                            contentPadding = PaddingValues(
                                start = NLinkSpacing.space4,
                                end = NLinkSpacing.space4,
                                top = NLinkSpacing.space4,
                                bottom = dockBottomDp + 88.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                            modifier = Modifier.fillMaxSize().then(gesture),
                        ) {
                            groups.forEach { (day, entries) ->
                                item(key = day, span = { GridItemSpan(maxLineSpan) }) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.rowGap),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text("$day  ·  ${entries.size} 张", Modifier.weight(1f).padding(vertical = NLinkSpacing.rowGap),
                                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                                        if (!state.studioPick) TextButton(onClick = { onSelectDay(entries.map { it.value.handle }) }) {
                                            Text(if (entries.all { it.value.handle in state.selectedHandles }) "取消全选" else "全选")
                                        }
                                    }
                                }
                                itemsIndexed(entries, key = { _, entry -> entry.value.handle }) { _, (index, file) ->
                                    val selected = file.handle in state.selectedHandles
                                    val marked = file.handle in state.markedHandles
                                    val downloaded = file.handle in state.downloadedHandles
                                    val bitmap = remember(file.handle, state.thumbVersion) {
                                        thumbLookup(file.handle)
                                    }
                                    LaunchedEffect(file.handle) {
                                        if (bitmap == null) onRequestThumb(file.handle)
                                    }

                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .clip(MaterialTheme.shapes.extraSmall)
                                            .background(c.surfaceSunken)
                                            .clickable { onClickPhoto(file, index) },
                                    ) {
                                        if (bitmap != null) {
                                            Image(
                                                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                                                contentDescription = file.fileName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }

                                        // Format badge (bottom-left)
                                        val formatLabel = when {
                                            file.pairedJpegHandle != null -> "RAW+JPG"
                                            file.format == CameraFileFormat.RAW -> "RAW"
                                            file.format == CameraFileFormat.VIDEO -> "VIDEO"
                                            else -> null
                                        }
                                        if (formatLabel != null) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(NLinkSpacing.space4)
                                                    .clip(MaterialTheme.shapes.extraSmall)
                                                    .background(Color(0xAA000000))
                                                    .padding(horizontal = NLinkSpacing.space4, vertical = NLinkSpacing.space2),
                                            ) {
                                                Text(
                                                    text = formatLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White,
                                                )
                                            }
                                        }

                                        // Status indicators (top-left: star / downloaded)
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(NLinkSpacing.space4),
                                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.space4),
                                        ) {
                                            if (marked) {
                                                NLinkBadge(text = "★", variant = NLinkBadgeVariant.Warning)
                                            }
                                            if (downloaded && state.activeAlbum != AlbumSource.LOCAL) {
                                                NLinkBadge(text = "✓", variant = NLinkBadgeVariant.Success)
                                            }
                                        }

                                        // Multi-select overlay + checkbox (top-right)
                                        if (state.multiSelectMode) {
                                            if (selected) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(Color(0x33000000)),
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(NLinkSpacing.space4)
                                                    .size(NLinkSpacing.space24)
                                                    .clip(CircleShape)
                                                    .background(if (selected) c.accent else Color(0x66000000))
                                                    .border(1.dp, Color.White, CircleShape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (selected) {
                                                    Text(
                                                        text = "✓",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = c.onAccent,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom Floating Controls (above MainActivity dock)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = NLinkSpacing.pageMargin,
                    end = NLinkSpacing.pageMargin,
                    bottom = dockBottomDp + NLinkSpacing.rowGap,
                ),
        ) {
            if (state.multiSelectMode) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = NLinkSpacing.space8,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = NLinkSpacing.space8),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onClickSelectAll) {
                            Text("全选", style = MaterialTheme.typography.labelLarge)
                        }
                        if (state.activeAlbum != AlbumSource.LOCAL) {
                            TextButton(onClick = onClickMark) {
                                Text(state.markButtonLabel, style = MaterialTheme.typography.labelLarge)
                            }
                            TextButton(onClick = onClickDownload) {
                                Text("下载", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        TextButton(onClick = onClickShare) {
                            Text("分享", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(onClick = onClickDelete) {
                            Text(
                                text = if (state.activeAlbum == AlbumSource.LOCAL) "删除本地" else "删除",
                                style = MaterialTheme.typography.labelLarge,
                                color = c.stateDanger,
                            )
                        }
                    }
                }
            } else if (!state.studioPick) {
                val sources = listOf(AlbumSource.CAMERA, AlbumSource.MARKED, AlbumSource.LOCAL)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    sources.forEachIndexed { idx, src ->
                        val label = if (src == AlbumSource.MARKED && state.markedCount > 0) {
                            "已标记 ${state.markedCount}"
                        } else {
                            src.label
                        }
                        SegmentedButton(
                            selected = state.activeAlbum == src,
                            onClick = { onSelectAlbum(src) },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = sources.size),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = MaterialTheme.colorScheme.primary,
                                activeContentColor = MaterialTheme.colorScheme.onPrimary,
                                activeBorderColor = c.borderStrong,
                                inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                inactiveBorderColor = c.borderHairline,
                            ),
                            icon = {},
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
