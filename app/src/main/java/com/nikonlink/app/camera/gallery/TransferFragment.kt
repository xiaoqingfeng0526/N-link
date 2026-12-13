package com.nikonlink.app.camera.gallery

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.MainActivity
import com.nikonlink.app.R
import com.nikonlink.app.camera.share.ShareActivity
import com.nikonlink.app.camera.share.ShareDraft
import com.nikonlink.app.camera.share.ShareDraftStore
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.shared.ui.glass.UiFlags
import com.nikonlink.app.ui.theme.NLinkTheme
import com.nikonlink.app.ui.transfer.TransferScreen
import com.nikonlink.app.ui.transfer.TransferUiState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Tab2 相机相册（P2-1b Compose 迁移：ComposeView 承载 TransferScreen，TransferViewModel 零改动）。
 */
@AndroidEntryPoint
class TransferFragment : Fragment() {

    private val viewModel: TransferViewModel by viewModels()

    @Inject
    lateinit var thumbnailCache: ThumbnailCache

    @Inject
    lateinit var shareDraftStore: ShareDraftStore

    private val uiState = MutableStateFlow(TransferUiState())
    private var multiSelectMode = false
    private var albumBeforeMarked = AlbumSource.CAMERA
    private var queuePillHideJob: Job? = null

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            viewModel.setAlbum(AlbumSource.LOCAL)
        } else {
            viewModel.showMessage("未授予照片访问权限，无法显示本地照片")
        }
    }

    private var pickJob: Job? = null
    fun beginStudioPick() {
        setMultiSelectMode(false)
        viewModel.setAlbum(AlbumSource.CAMERA)
        uiState.update { it.copy(studioPick = true) }
    }

    fun handleBackPress(): Boolean {
        if (uiState.value.studioPick && !isHidden) {
            (activity as? MainActivity)?.switchToTab(MainActivity.TAB_PROCESSING)
            return true
        }
        if (!multiSelectMode || isHidden) return false
        if (viewModel.activeAlbum.value == AlbumSource.MARKED) {
            viewModel.setAlbum(albumBeforeMarked)
        }
        setMultiSelectMode(false)
        return true
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme {
                    val state by uiState.collectAsStateWithLifecycle()
                    TransferScreen(
                        state = state,
                        thumbLookup = { handle -> thumbnailCache.fromMemory(handle) },
                        thumbArrivals = viewModel.thumbArrivals,
                        onViewport = { handles, moving, columns ->
                            viewModel.setFastScrolling(moving)
                            viewModel.notifyVisibleThumbWindow(handles, columns)
                        },
                        onClickRefresh = { handleRefresh() },
                        onClickSort = { showSortDialog() },
                        onToggleSkipDownloaded = {
                            viewModel.setSkipDownloadedInMarks(!viewModel.skipDownloadedInMarks.value)
                        },
                        onClickMultiSelect = { if (state.studioPick) handleBackPress() else handleMultiSelectButton() },
                        onClickQueuePill = {
                            TransferQueueSheet(requireContext(), viewLifecycleOwner, viewModel).show()
                        },
                        onSelectFilter = { filter -> viewModel.setPhotoFilter(filter) },
                        onToggleNotDownloaded = {
                            viewModel.setOnlyNotDownloaded(!viewModel.onlyNotDownloaded.value)
                        },
                        onClickPhoto = { file, position -> handlePhotoClick(file, position) },
                        onSelectRange = { handles ->
                            if (!multiSelectMode) setMultiSelectMode(true)
                            viewModel.setDragSelection(handles)
                        },
                        onSelectDay = { handles ->
                            if (!multiSelectMode) setMultiSelectMode(true)
                            viewModel.toggleGroupSelection(handles)
                        },
                        onSelectAlbum = { source -> handleSelectAlbum(source) },
                        onClickSelectAll = {
                            if (viewModel.activeAlbum.value == AlbumSource.MARKED) {
                                viewModel.selectAllMarked()
                            } else {
                                viewModel.selectAllFiltered()
                            }
                        },
                        onClickMark = {
                            viewLifecycleOwner.lifecycleScope.launch {
                                viewModel.toggleMarkSelection()
                                refreshMarkButton()
                            }
                        },
                        onClickDownload = { handleBatchDownload() },
                        onClickShare = {
                            if (shareSelected()) finishMultiSelectAfterAction()
                        },
                        onClickDelete = { handleBatchDelete() },
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
        uiState.update { it.copy(dockBottomPaddingPx = dockSpace) }
        observe()
        viewModel.setAlbumVisible(!isHidden)
        consumeDeepLink()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (view != null) viewModel.setAlbumVisible(!hidden)
        if (hidden) {
            pickJob?.cancel()
            uiState.update { it.copy(studioPick = false, loadingStudioPhoto = false) }
        } else {
            val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
            uiState.update { it.copy(dockBottomPaddingPx = dockSpace) }
        }
    }


    override fun onDestroyView() {
        viewModel.setAlbumVisible(false)
        queuePillHideJob?.cancel()
        queuePillHideJob = null
        super.onDestroyView()
    }

    private fun consumeDeepLink() {
        val intent = activity?.intent ?: return
        if (!intent.getBooleanExtra(TransferManager.EXTRA_OPEN_GALLERY_LOCAL, false)) return
        intent.removeExtra(TransferManager.EXTRA_OPEN_GALLERY_LOCAL)
        if (hasMediaPermission()) {
            viewModel.setAlbum(AlbumSource.LOCAL)
        } else {
            requestMediaPermission()
        }
    }

    private fun hasMediaPermission(): Boolean {
        val ctx = requireContext()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestMediaPermission() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        mediaPermissionLauncher.launch(permissions)
    }

    private fun handleSelectAlbum(source: AlbumSource) {
        if (source == AlbumSource.LOCAL && !hasMediaPermission()) {
            requestMediaPermission()
            return
        }
        viewModel.setAlbum(source)
    }

    private fun handleRefresh() {
        if (viewModel.activeAlbum.value == AlbumSource.LOCAL && !hasMediaPermission()) {
            requestMediaPermission()
        } else {
            viewModel.refreshActiveAlbum()
        }
    }

    private fun handleMultiSelectButton() {
        if (!multiSelectMode) {
            setMultiSelectMode(true)
        } else if (viewModel.selectedHandles.value.isNotEmpty()) {
            viewModel.clearSelection()
        } else {
            setMultiSelectMode(false)
        }
    }

    private fun handlePhotoClick(file: CameraFile, position: Int) {
        if (uiState.value.studioPick) {
            if (pickJob?.isActive == true) return
            if (!file.isPhoto) {
                NlFeedback.show(requireContext(), "请选择照片")
                return
            }
            pickJob = viewLifecycleOwner.lifecycleScope.launch {
                uiState.update { it.copy(loadingStudioPhoto = true) }
                val uri = runCatching { viewModel.studioCopy(file, requireContext().cacheDir) }.getOrNull()
                if (isHidden || !isAdded) return@launch
                uiState.update { it.copy(loadingStudioPhoto = false) }
                if (uri == null) NlFeedback.show(requireContext(), "读取相机原片失败，请检查连接后重试")
                else (activity as? MainActivity)?.openStudioPhoto(uri)
            }
            return
        }
        if (multiSelectMode) {
            viewModel.toggleSelection(file.handle)
            return
        }
        if (viewModel.activeAlbum.value == AlbumSource.LOCAL) {
            openLocalFile(file)
            return
        }
        val list = uiState.value.photos
        if (list.isNotEmpty()) {
            val twins = viewModel.previewJpegs()
            PreviewActivity.start(
                context = requireContext(),
                files = list,
                position = position,
                pairOf = { f -> twins[f.handle] },
            )
        }
    }

    private fun openLocalFile(file: CameraFile) {
        val uri = Uri.withAppendedPath(
            android.provider.MediaStore.Files.getContentUri("external"),
            (-file.handle).toString(),
        )
        val mime = if (file.format == CameraFileFormat.VIDEO) "video/*" else "image/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
            .onFailure { NlFeedback.show(requireContext(), "未找到可打开该文件的应用") }
    }

    private fun showSortDialog() {
        val current = viewModel.sort.value
        val labels = AlbumSort.OPTIONS.map { it.menuLabel }.toTypedArray()
        val checked = AlbumSort.OPTIONS.indexOf(current).coerceAtLeast(0)
        NlGlass.dialog(requireContext())
            .setTitle("排序方式")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                val option = AlbumSort.OPTIONS.getOrNull(which) ?: return@setSingleChoiceItems
                if (option != current) viewModel.setSort(option)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleBatchDownload() {
        if (viewModel.selectedHandles.value.isEmpty()) {
            viewModel.showMessage("请先选择要下载的照片")
            return
        }
        if (viewModel.canDownloadJpeg()) {
            chooseDownload(requireContext(), viewModel.selectedHandles.value.size, viewModel.currentRecipe) { choice ->
                if (choice == DownloadChoice.ORIGINAL) downloadOriginal()
                else if (viewModel.downloadJpeg(choice)) finishMultiSelectAfterAction()
            }
        } else downloadOriginal()
    }

    private fun downloadOriginal() {
        if (viewModel.activeAlbum.value == AlbumSource.MARKED &&
            viewModel.selectedHandles.value.size > LARGE_SELECTION_WARNING
        ) {
            NlGlass.dialog(requireContext())
                .setTitle("批量下载")
                .setMessage(
                    "已选 ${viewModel.selectedHandles.value.size} 张，" +
                        "批量下载原图会占用较多电量与时间，继续吗？"
                )
                .setPositiveButton("继续") { _, _ ->
                    if (viewModel.downloadMarkedSelected() > 0) finishMultiSelectAfterAction()
                }
                .setNegativeButton("取消", null)
                .show()
        } else {
            if (viewModel.downloadSelected()) finishMultiSelectAfterAction()
        }
    }

    private fun handleBatchDelete() {
        val count = viewModel.selectedHandles.value.size
        if (count == 0) return
        val isLocal = viewModel.activeAlbum.value == AlbumSource.LOCAL
        val targets = if (isLocal) null else viewModel.cardDeletionTargets()
        val detail = targets?.joinToString("、", limit = 3) { it.fileName }.orEmpty()
        NlGlass.dialog(requireContext())
            .setTitle("删除")
            .setMessage(
                if (isLocal) "确定要删除手机中的 $count 个本地文件吗？此操作不可恢复。"
                else "确定从相机存储卡删除 " + targets?.size + " 个文件？\n" + detail +
                    "\n包含所列配对格式，手机副本不受影响。此操作不可恢复。"
            )
            .setPositiveButton(if (isLocal) "删除本地" else "删除") { _, _ ->
                if (viewModel.deleteSelected(targets)) finishMultiSelectAfterAction()
            }
            .setNegativeButton("取消", null)
            .show().also(NlGlass::spaceDeleteActions)
    }

    private fun shareSelected(): Boolean {
        val isLocal = viewModel.activeAlbum.value == AlbumSource.LOCAL
        val draft = if (isLocal) {
            val items = viewModel.selectedLocalShareItems().map { (uri, name) ->
                ShareDraft.ShareItem(
                    fileName = name,
                    size = 0L,
                    format = localFormat(name),
                    localUri = uri.toString(),
                )
            }
            if (items.isEmpty()) {
                viewModel.showMessage("请先选择要分享的本地文件")
                return false
            }
            ShareDraft(items, ShareDraft.Origin.LOCAL)
        } else {
            val files = viewModel.selectedCameraFilesForShare()
            if (files.isEmpty()) {
                viewModel.showMessage("请先选择要分享的照片")
                return false
            }
            ShareDraft(
                files.map {
                    ShareDraft.ShareItem(
                        fileName = it.fileName,
                        size = it.size,
                        format = it.format,
                        cameraFile = it,
                    )
                },
                ShareDraft.Origin.CAMERA,
            )
        }
        ShareActivity.start(requireContext(), shareDraftStore.put(draft))
        return true
    }

    private fun localFormat(name: String): CameraFileFormat = when {
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> CameraFileFormat.JPEG
        name.endsWith(".nef", true) || name.endsWith(".nrw", true) -> CameraFileFormat.RAW
        name.endsWith(".mov", true) || name.endsWith(".mp4", true) -> CameraFileFormat.VIDEO
        else -> CameraFileFormat.OTHER
    }

    private fun finishMultiSelectAfterAction() {
        if (viewModel.activeAlbum.value == AlbumSource.MARKED) {
            viewModel.clearSelection()
        } else if (multiSelectMode) {
            setMultiSelectMode(false)
        }
    }

    private fun setMultiSelectMode(enabled: Boolean) {
        multiSelectMode = enabled
        if (!enabled) viewModel.clearSelection()
        uiState.update {
            it.copy(
                multiSelectMode = enabled,
                title = currentTitle(),
            )
        }
        refreshMarkButton()
    }

    private fun currentTitle(): String = if (multiSelectMode) {
        "已选 ${viewModel.selectedHandles.value.size} 项"
    } else if (isAdded) {
        getString(R.string.tv_title_text_3)
    } else {
        "相册"
    }

    private fun refreshMarkButton() {
        val selected = viewModel.selectedHandles.value
        val allMarked = selected.isNotEmpty() && selected.all { it in viewModel.markedHandles.value }
        uiState.update { it.copy(markButtonLabel = if (allMarked) "取消标记" else "标记") }
    }

    private fun emptyMessage(): String = when (viewModel.activeAlbum.value) {
        AlbumSource.LOCAL -> "手机中暂无已下载的照片"
        AlbumSource.MARKED -> "还没有标记的照片，在相机照片里长按可标记"
        AlbumSource.CAMERA -> "连接相机后查看相册 · 当前通道: ${viewModel.activeChannel()}"
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.photoFilter.collect { f -> uiState.update { it.copy(photoFilter = f) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.onlyNotDownloaded.collect { on -> uiState.update { it.copy(onlyNotDownloaded = on) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.skipDownloadedInMarks.collect { on -> uiState.update { it.copy(skipDownloadedInMarks = on) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.protectChip, viewModel.activeAlbum) { chip, source -> chip to source }
                .collect { (chip, source) ->
                    val show = source == AlbumSource.CAMERA &&
                        UiFlags.protectSelectEnabled(requireContext()) &&
                        chip.shown
                    uiState.update {
                        it.copy(
                            showProtectChip = show,
                            protectChipLabel = chip.label,
                        )
                    }
                }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.activeAlbum.collect { source ->
                when (source) {
                    AlbumSource.MARKED -> if (!multiSelectMode) setMultiSelectMode(true)
                    else -> {
                        albumBeforeMarked = source
                        if (multiSelectMode) setMultiSelectMode(false)
                    }
                }
                uiState.update {
                    it.copy(
                        activeAlbum = source,
                        showSortButton = source != AlbumSource.MARKED,
                        emptyMessage = emptyMessage(),
                    )
                }
                renderDownloadStats()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.markedRecords.collect { records ->
                uiState.update { it.copy(markedCount = records.size) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.sort.collect { s -> uiState.update { it.copy(sortLabel = s.shortLabel) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uiPhotos.collect { list ->
                if (list.isEmpty() &&
                    viewModel.activeAlbum.value == AlbumSource.CAMERA &&
                    viewModel.onlyNotDownloaded.value && !viewModel.isLoading.value &&
                    viewModel.photoList.value.isNotEmpty()
                ) {
                    viewModel.setOnlyNotDownloaded(false)
                    NlFeedback.show(requireContext(), "已全部下载，已显示全部照片")
                    return@collect
                }
                uiState.update {
                    it.copy(
                        photos = list,
                        emptyMessage = emptyMessage(),
                    )
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.selectedHandles.collect { selected ->
                uiState.update {
                    it.copy(
                        selectedHandles = selected,
                        title = currentTitle(),
                    )
                }
                refreshMarkButton()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.markedHandles.collect { handles ->
                uiState.update { it.copy(markedHandles = handles) }
                refreshMarkButton()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.downloadedHandles.collect { handles ->
                uiState.update { it.copy(downloadedHandles = handles) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.clearMarksPrompt.collect { count ->
                if (count <= 0) return@collect
                NlGlass.dialog(requireContext())
                    .setTitle("批量下载完成")
                    .setMessage("已下载 $count 张标记照片，是否清除这些标记？")
                    .setPositiveButton("清除") { _, _ -> viewModel.clearDownloadedMarks() }
                    .setNegativeButton("保留", null)
                    .show()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.isLoading, viewModel.cameraObjectCount, viewModel.photoList) { loading, count, photos ->
                Triple(loading, count, photos.size)
            }.collect { (loading, count, loaded) ->
                uiState.update { it.copy(loading = loading, objectCount = count, loadedCount = loaded) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.message.collect { msg ->
                if (msg.isNotBlank()) uiState.update { it.copy(emptyMessage = msg) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.managerMessage.collect { msg ->
                if (msg.isNotBlank()) NlFeedback.show(requireContext(), msg)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.cameraReady.collect { ready -> viewModel.onCameraReadyChanged(ready) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.queue, viewModel.transferState) { _, _ -> Unit }
                .collect { renderQueuePill() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(viewModel.downloadStats, viewModel.transferState) { _, _ -> Unit }
                .collect { renderDownloadStats() }
        }
    }

    private fun renderQueuePill() {
        val summary = TransferQueueSummary.of(viewModel.queue.value)
        val paused = viewModel.transferState.value is TransferState.Paused
        val text = if (summary.active > 0 && !paused) "本批完成 ${summary.completed}/${summary.total}"
            else summary.pillText(paused = paused)
        queuePillHideJob?.cancel()
        queuePillHideJob = null
        val active = viewModel.transferState.value as? TransferState.Downloading
        val fraction = if (active != null && active.total > 0) (active.received.toFloat() / active.total).coerceIn(0f, 1f) else 0f
        val progress = (summary.completed + if (summary.downloading > 0) fraction else 0f) / summary.total.coerceAtLeast(1)
        uiState.update { it.copy(queuePillText = text, queueProgress = progress.coerceIn(0f, 1f)) }
        if (summary.allDone && text != null) {
            queuePillHideJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(QUEUE_DONE_LINGER_MS)
                uiState.update { it.copy(queuePillText = null) }
            }
        }
    }

    private fun renderDownloadStats() {
        val stats = viewModel.downloadStats.value
        val camera = viewModel.activeAlbum.value == AlbumSource.CAMERA
        val text = if (!camera || stats.total <= 0) {
            null
        } else if (viewModel.transferState.value is TransferState.Downloading) {
            "已下载 ${stats.downloaded}/${stats.total} · 剩余 ${stats.remaining} 张 · ${stats.percent}%"
        } else {
            "已下载 ${stats.downloaded}/${stats.total} · 剩余 ${stats.remaining} 张"
        }
        uiState.update { it.copy(downloadStatsText = text) }
    }

    companion object {
        private const val LARGE_SELECTION_WARNING = 30
        private const val QUEUE_DONE_LINGER_MS = 3_000L
    }
}
