package com.nikonlink.app.ui.transfer

import com.nikonlink.app.ui.component.NLinkActionButton
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableStateOf
import com.nikonlink.app.camera.gallery.gridColumns
import com.nikonlink.app.camera.gallery.remainingTiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.ui.component.mainActivity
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
    val title: String = "图库",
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
    val loading: Boolean = false,
    val objectCount: Int = 0,
    val loadedCount: Int = 0,
    val emptyMessage: String = "暂无照片",
    val downloadStatsText: String? = null,
    val studioPick: Boolean = false,
    val loadingStudioPhoto: Boolean = false,
    val queueProgress: Float = 0f,
    val queuePillText: String? = null,
    val markButtonLabel: String = "标记",
    val dockBottomPaddingPx: Int = 0,
    val localFolder: String? = null,
    val pairedDeliveries11:Set<Int> = emptySet(),
    val followText: String = "跟随最新",
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TransferScreen(
    state: TransferUiState,
    thumbLookup: (Int) -> Bitmap?,
    thumbArrivals: Flow<Int>,
    onViewport: (List<Int>, Boolean, Int) -> Unit,
    onClickRefresh: () -> Unit,
    onClickSort: () -> Unit,
    onToggleSkipDownloaded: () -> Unit,
    onClickMultiSelect: () -> Unit,
    onClickQueuePill: () -> Unit,
    onSelectFilter: (PhotoFilter) -> Unit,
    onToggleNotDownloaded: () -> Unit,
    onClickPhoto: (CameraFile, Int) -> Unit,
    onSelectRange: (Set<Int>) -> Unit,
    onSelectDay: (List<Int>) -> Unit,
    onSelectAlbum: (AlbumSource) -> Unit,
    onClickSelectAll: () -> Unit,
    onClickMark: () -> Unit,
    onClickDownload: () -> Unit,
    onClickShare: () -> Unit,
    onClickDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onClickFolder: () -> Unit = {},
    onClickFollow: () -> Unit = {},
    onClickConnect: () -> Unit = {},
    onClickImportFolder: () -> Unit = {},
    onRaw47: (() -> Unit)? = null,
    activeSource47: (Int)->String? = { null },
    rawBar47: @Composable ()->Unit = {},
    onPending92: (String) -> Unit = {},
    activeAliases92: Map<String, String> = emptyMap(),
    cardOverlay212: @Composable androidx.compose.foundation.layout.BoxScope.(CameraFile) -> Unit = {},
    intake212: @Composable () -> Unit = {},
    incoming212: (androidx.compose.foundation.lazy.LazyListScope.(Boolean,()->Unit)->Unit)? = null,
    cardBusy213: (CameraFile)->Boolean = { false },
    rawTile236: (CameraFile)->Pair<String,Int?>? = { null },
    onRawTap236: ((CameraFile,Int)->Unit)? = null,
) {
    val c = NLinkTheme.colors
    var columns by rememberSaveable { mutableIntStateOf(3) }
    var menu by remember { mutableStateOf(false) }
    val pending92 = rememberPending92(state, activeAliases92)
    val incoming = incoming212.takeIf { state.activeAlbum==AlbumSource.LOCAL &&
        !state.studioPick && !state.multiSelectMode && state.localFolder==null && state.photoFilter==PhotoFilter.ALL }
    val scanning = state.loading && state.activeAlbum == AlbumSource.CAMERA
    val waiting = if (scanning && state.photoFilter == PhotoFilter.ALL && !state.onlyNotDownloaded) {
        remainingTiles(state.objectCount, state.loadedCount, true)
    } else if (state.loading && state.photos.isEmpty()) 18 else 0
    val count = if (scanning && state.objectCount > 0) "约 " + state.objectCount + " 项"
        else if (state.photos.isNotEmpty()) state.photos.size.toString() + " 项" else ""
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
                val host = androidx.compose.ui.platform.LocalContext.current.mainActivity()
                IconButton(onClick = { host?.switchToTab(com.nikonlink.app.MainActivity.TAB_SETTINGS) }) {
                    Icon(painterResource(R.drawable.ic_nav_settings), "设置")
                }
                Text(
                    text = if (state.loadingStudioPhoto) "正在读取原片…" else if (state.studioPick) "选择相机照片"
                        else if (state.multiSelectMode || count.isBlank()) state.title else "图库 · " + count,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!state.multiSelectMode && !state.studioPick) {
                        androidx.compose.material3.TextButton(onClick = onClickFollow,
                            contentPadding = PaddingValues(horizontal = 3.dp)) { Text(state.followText, maxLines = 1) }
                        IconButton(onClickConnect, Modifier.size(40.dp)) {
                            Icon(painterResource(R.drawable.ic_nav_camera_filled), "相机连接")
                        }
                    }
                    if (state.multiSelectMode || state.studioPick) {
                        NLinkActionButton(onClick = onClickMultiSelect,
                            contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp)) { Text("取消") }
                    } else Box {
                        IconButton({ menu = true }, Modifier.size(40.dp)) {
                            Icon(painterResource(R.drawable.ic_more), "图库选项")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("刷新相册") }, onClick = { menu = false; onClickRefresh() })
                            DropdownMenuItem(text = { Text("选择照片") }, onClick = { menu = false; onClickMultiSelect() })
                            if (state.markedCount > 0) DropdownMenuItem(text = { Text("已标记") },
                                onClick = { menu = false; onSelectAlbum(AlbumSource.MARKED) })
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = c.borderHairline)
            if (state.loadingStudioPhoto) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())

            // Filter Chips Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.inlineGap),
                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.studioPick) {
                    if (!state.multiSelectMode) intake212()
                    NLinkChip("设备照片", state.activeAlbum == AlbumSource.LOCAL && state.localFolder == null,
                        { onSelectAlbum(AlbumSource.LOCAL) })
                    NLinkChip("相机卡", state.activeAlbum == AlbumSource.CAMERA, { onSelectAlbum(AlbumSource.CAMERA) })
                    NLinkChip(state.localFolder?.substringAfterLast('/') ?: "本地文件夹",
                        state.activeAlbum == AlbumSource.LOCAL && state.localFolder != null, onClickFolder)
                }
                if (state.showSortButton) NLinkChip(state.sortLabel, false, onClickSort)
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

            com.nikonlink.app.ui.processing.BatchBar47()
            rawBar47()
            PendingTiles92(pending92.extras, onPending92, incoming, onClickQueuePill)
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

            // A single lazy grid keeps its scroll state while placeholders become photos.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.photos.isEmpty() && (pending92.extras.isNotEmpty() || incoming!=null) -> Unit
                    state.photos.isEmpty() && waiting == 0 -> {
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
                        LaunchedEffect(grid, state.activeAlbum, state.sortLabel, state.photoFilter, state.onlyNotDownloaded) {
                            grid.scrollToItem(0)
                        }
                        ObserveViewport(grid, columns, onViewport)
                        val current by rememberUpdatedState(state)
                        val groups = remember(state.photos, state.sortLabel) {
                            val zone = java.time.ZoneId.systemDefault()
                            val labels = mutableMapOf<java.time.LocalDate, String>()
                            state.photos.withIndex().groupBy { entry ->
                                val day = entry.value.captureTimeMillis?.let { timestamp ->
                                    val d = java.time.Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
                                    labels.getOrPut(d) { d.year.toString() + "年" + d.monthValue + "月" + d.dayOfMonth + "日" }
                                } ?: "日期未知"
                                if (state.sortLabel.startsWith("类型")) entry.value.fileName.substringAfterLast('.', "").uppercase() + " · " + day else day
                            }
                        }
                        val handles = remember(groups) { groups.values.flatten().map { it.value.handle } }
                        val positions = remember(handles) { handles.withIndex().associate { it.value to it.index } }
                        val selectRange by rememberUpdatedState(onSelectRange)
                        val haptic = LocalHapticFeedback.current
                        val gesture = Modifier.pointerInput(grid) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var factor = 1f
                                var pinching = false
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } >= 2) {
                                        pinching = true
                                        factor *= event.calculateZoom()
                                        val next = gridColumns(columns, factor)
                                        if (next != columns) {
                                            val center = event.calculateCentroid()
                                            val anchor = grid.layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key is Int && center.x >= it.offset.x && center.x < it.offset.x + it.size.width &&
                                                    center.y >= it.offset.y && center.y < it.offset.y + it.size.height
                                            }
                                            columns = next
                                            if (anchor != null) {
                                                val edge = grid.layoutInfo.viewportSize.width / next
                                                grid.requestScrollToItem(anchor.index, edge / 2 - center.y.toInt())
                                            }
                                            factor = 1f
                                        }
                                    }
                                    if (pinching) event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }.pointerInput(handles, state.activeAlbum, state.studioPick) {
                            if (state.studioPick) return@pointerInput
                            val padding = NLinkSpacing.space4.toPx()
                            fun hit(point: Offset, exact: Boolean): Int? {
                                val layout = grid.layoutInfo
                                val x = point.x - padding
                                val y = point.y - layout.beforeContentPadding
                                var best = Float.POSITIVE_INFINITY
                                var found: Int? = null
                                for (item in layout.visibleItemsInfo) {
                                    val index = positions[item.key as? Int ?: continue] ?: continue
                                    val dx = maxOf(item.offset.x - x, x - item.offset.x - item.size.width, 0f)
                                    val dy = maxOf(item.offset.y - y, y - item.offset.y - item.size.height, 0f)
                                    val distance = dx * dx + dy * dy
                                    if (distance == 0f) return index
                                    if (!exact && distance < best) {
                                        best = distance
                                        found = index
                                    }
                                }
                                return found
                            }
                            val edge = 56.dp.toPx()
                            val maxStep = 16.dp.toPx()
                            val toolbar = 72.dp.toPx()
                            coroutineScope {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    var point = down.position
                                    val anchor = hit(point, true) ?: return@awaitEachGesture
                                    var drag: AlbumDrag? = null
                                    fun update() {
                                        val index = hit(point, false) ?: return
                                        drag?.move(index)?.let(selectRange)
                                    }
                                    // Let taps, pinch and list scrolling use the unconsumed stream until
                                    // the hold expires. The timer and hit test share the main dispatcher.
                                    val timeout = viewConfiguration.longPressTimeoutMillis
                                    val slop = viewConfiguration.touchSlop
                                    val scrolling = launch(Dispatchers.Main.immediate) {
                                        delay(timeout)
                                        if (hit(point, true) != anchor || grid.isScrollInProgress) return@launch
                                        drag = AlbumDrag(handles, current.selectedHandles, anchor)
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        update()
                                        while (isActive) {
                                            delay(16)
                                            val bottom = grid.layoutInfo.viewportSize.height - current.dockBottomPaddingPx - toolbar
                                            val speed = AlbumDrag.edgeSpeed(point.y, bottom, edge)
                                            if (speed != 0f && grid.scrollBy(speed * maxStep) != 0f) update()
                                        }
                                    }
                                    try {
                                        while (true) {
                                            // Consume Up before the tile's clickable can toggle the anchor twice.
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            if (event.changes.size != 1) break
                                            val change = event.changes.first()
                                            if (change.id != down.id) break
                                            if (drag == null) {
                                                if (!change.pressed || change.isConsumed ||
                                                    (change.position - down.position).getDistance() > slop) break
                                                point = change.position
                                            } else {
                                                change.consume()
                                                if (!change.pressed) break
                                                point = change.position
                                                update()
                                            }
                                        }
                                    } finally {
                                        scrolling.cancel()
                                    }
                                }
                            }
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = grid,
                            contentPadding = PaddingValues(
                                start = NLinkSpacing.space4,
                                end = NLinkSpacing.space4,
                                top = NLinkSpacing.space4,
                                bottom = dockBottomDp + if (state.multiSelectMode) 88.dp else 12.dp,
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
                                        if (!state.studioPick) NLinkActionButton(onClick = { onSelectDay(entries.map { it.value.handle }) }) {
                                            Text(if (entries.all { it.value.handle in state.selectedHandles }) "取消全选" else "全选")
                                        }
                                    }
                                }
                                itemsIndexed(entries, key = { _, entry -> entry.value.handle }) { _, (index, file) ->
                                    val selected = file.handle in state.selectedHandles
                                    val marked = file.handle in state.markedHandles
                                    val downloaded = file.handle in state.downloadedHandles
                                    var tile by remember(file.handle) { mutableStateOf(thumbLookup(file.handle)) }
                                    LaunchedEffect(file.handle, thumbArrivals) {
                                        tile = thumbLookup(file.handle)
                                        thumbArrivals.collect { handle ->
                                            if (handle == file.handle) tile = thumbLookup(handle)
                                        }
                                    }
                                    val bitmap = tile
                                    val taskSource47=pending92.sources[file.handle] ?: activeSource47(file.handle)
                                    val ordinary236=taskSource47!=null ||
                                        (state.activeAlbum!=AlbumSource.LOCAL && cardBusy213(file))
                                    val raw236=if(ordinary236)null else rawTile236(file)

                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .clip(MaterialTheme.shapes.extraSmall)
                                            .background(c.surfaceSunken)
                                            .clickable {
                                                if(raw236!=null && onRawTap236!=null && !state.multiSelectMode && !state.studioPick)
                                                    onRawTap236(file,index)
                                                else onClickPhoto(file,index)
                                            }
                                            .semantics { contentDescription = file.fileName },
                                    ) {
                                        if (bitmap != null) {
                                            Image(
                                                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                                                contentDescription = null, // The clickable tile owns the accessible name, before thumbnail decode.
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }

                                        if(raw236!=null) {
                                            com.nikonlink.app.ui.processing.ProgressRing212(raw236.first,raw236.second,
                                                true,Modifier.matchParentSize())
                                        } else if (taskSource47 == null && state.activeAlbum != AlbumSource.LOCAL)
                                            cardOverlay212(file)
                                        taskSource47?.let { source ->
                                            if (bitmap == null && state.activeAlbum == AlbumSource.LOCAL &&
                                                source.startsWith("file:///") && file.handle in pending92.sources) {
                                                PendingImage92(source, source)
                                            }
                                            com.nikonlink.app.ui.processing.ProcessingTile47(source,Modifier.matchParentSize())
                                        }
                                        val busy213=ordinary236 || raw236!=null
                                        // Format badge (bottom-left)
                                        val formatLabel = when {
                                            file.handle in state.pairedDeliveries11 -> "双路 · 高画质"
                                            file.pairedJpegHandle != null -> "RAW+JPG"
                                            file.format == CameraFileFormat.RAW -> "RAW"
                                            file.format == CameraFileFormat.VIDEO -> "VIDEO"
                                            else -> null
                                        }
                                        if (!busy213 && formatLabel != null) {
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

                                        // Keep only the progress ring above a pending image.
                                        if (!busy213) Row(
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
                            items(waiting, contentType = { "placeholder" }) {
                                Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.extraSmall)
                                    .background(c.surfaceSunken))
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
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = NLinkSpacing.space8),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NLinkActionButton(onClick = onClickSelectAll) {
                            Text("全选", style = MaterialTheme.typography.labelLarge)
                        }
                        if (state.activeAlbum != AlbumSource.LOCAL) {
                            NLinkActionButton(onClick = onClickMark) {
                                Text(state.markButtonLabel, style = MaterialTheme.typography.labelLarge)
                            }
                            NLinkActionButton(onClick = onClickDownload) {
                                Text("下载", style = MaterialTheme.typography.labelLarge)
                            }
                            NLinkActionButton(onClick = onClickImportFolder) { Text("导入新文件夹") }
                        }
                        if(onRaw47!=null)NLinkActionButton(onClick=onRaw47) {
                            Text("下载 RAW 原片",style=MaterialTheme.typography.labelLarge)
                        }
                        NLinkActionButton(onClick = onClickShare) {
                            Text("分享", style = MaterialTheme.typography.labelLarge)
                        }
                        NLinkActionButton(onClick = onClickDelete) {
                            Text(
                                text = if (state.activeAlbum == AlbumSource.LOCAL) "删除本地" else "删除",
                                style = MaterialTheme.typography.labelLarge,
                                color = c.stateDanger,
                            )
                        }
                    }
                }
            } else if (!state.studioPick) {
                if (state.markedCount > 0) NLinkActionButton(onClick = { onSelectAlbum(AlbumSource.MARKED) }) {
                    Text("已标记 ${state.markedCount}")
                }
            }
        }
    }
}

@Composable
private fun ObserveViewport(grid: LazyGridState, columns: Int, onViewport: (List<Int>, Boolean, Int) -> Unit) {
    val report by rememberUpdatedState(onViewport)
    val visible by remember(grid) {
        derivedStateOf {
            grid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Int }
        }
    }
    val moving = grid.isScrollInProgress
    LaunchedEffect(visible, moving, columns) { report(visible, moving, columns) }
    DisposableEffect(grid) { onDispose { report(emptyList(), false, 3) } }
}
