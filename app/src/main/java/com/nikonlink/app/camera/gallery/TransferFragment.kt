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
import com.nikonlink.app.camera.gallery.studio.finish.FinishStore
import com.nikonlink.app.camera.gallery.studio.finish.GalleryAliases235
import com.nikonlink.app.camera.gallery.studio.finish.CaptureVersions11
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.app.camera.gallery.studio.finish.StudioPhoto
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CancellationException
import com.nikonlink.app.camera.gallery.studio.finish.RawActions47
import com.nikonlink.app.camera.gallery.studio.finish.FinishProgress47
import com.nikonlink.app.camera.gallery.studio.finish.sourceUri
import com.nikonlink.app.ui.processing.RawRunBar47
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

    @Inject lateinit var finishStore: FinishStore
    @Inject lateinit var rawActions47: RawActions47
    @Inject lateinit var transfers47: TransferManager
    @Inject lateinit var intakeControl212: com.nikonlink.app.camera.liveview.UsbIntakeControl
    @Inject lateinit var intakeCamera212: com.nikonlink.app.device.usb.UsbPtpManager
    @Inject lateinit var intakeSettings212: com.nikonlink.app.shared.common.AppSettings
    private val active47=MutableStateFlow(emptyMap<String,String>())
    private val uiState = MutableStateFlow(TransferUiState())
    private var multiSelectMode = false
    private val publishedVersions = MutableStateFlow(emptyMap<String,Pair<StudioJob,StudioJob>>())
    private var albumBeforeMarked = AlbumSource.CAMERA
    private var queuePillHideJob: Job? = null

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasMediaPermission()) {
            viewModel.showLocalFolder(null)
            viewModel.refreshActiveAlbum()
        } else {
            viewModel.showMessage("未授予照片访问权限，无法显示本地照片")
        }
    }

    private var pickJob: Job? = null
    private var incoming219: Job? = null

    private val visible235=MutableStateFlow<Any?>(null)
    override fun onResume() {
        super.onResume()
        visible235.value=if(isHidden)null else Any()
    }

    override fun onPause() {
        visible235.value=null
        active47.value=emptyMap()
        incoming219?.cancel()
        super.onPause()
    }
    private var refreshOwed47=false
    private var deferredRefresh47:Job?=null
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
                    val revisions by publishedVersions.collectAsStateWithLifecycle()
                    val grouped=if(state.activeAlbum==AlbumSource.LOCAL&&!state.multiSelectMode&&!state.studioPick){
                        val rows=state.photos.associateBy { localPhoto(it).source }
                        val both=revisions.values.distinct().filter{
                            sourceUri(it.first.destination) in rows&&sourceUri(it.second.destination) in rows
                        }
                        val quick=both.mapNotNull{rows[sourceUri(it.first.destination)]?.handle}.toSet()
                        val full=both.mapNotNull{rows[sourceUri(it.second.destination)]?.handle}.toSet()
                        state.copy(photos=state.photos.filterNot{it.handle in quick},pairedDeliveries11=full)
                    }else state
                    val tasks by active47.collectAsStateWithLifecycle()
                    val card by transfers47.queue.collectAsStateWithLifecycle()
                    val visits212 = androidx.compose.runtime.remember(transfers47) {
                        combine(transfers47.scopes212(), viewModel.connectionState) { _, _ ->
                            transfers47.scope212()
                        }.distinctUntilChanged()
                    }
                    val current212 by visits212.collectAsStateWithLifecycle(initialValue = transfers47.scope212())
                    val rawFlow236=androidx.compose.runtime.remember(rawActions47) {
                        rawActions47.state.map { it.tiles236() }.distinctUntilChanged()
                    }
                    val raw236=rawFlow236.collectAsStateWithLifecycle(initialValue=rawActions47.state.value.tiles236()).value
                    fun tile236(file:CameraFile):RawTile236? {
                        if(raw236.isEmpty() || !file.isPhoto)return null
                        if(grouped.activeAlbum==AlbumSource.LOCAL)return raw236.local236(localPhoto(file).source)
                        if(current212==null)return null
                        return raw236.singleOrNull { it.onCard(file,transfers47::rawSlotCurrent236) }
                    }
                    val cardTasks = androidx.compose.runtime.remember(card, current212) {
                        CardProgress212(card, current212)
                    }
                    val live219 = androidx.compose.runtime.remember(transfers47) {
                        val jobs=FinishProgress47.state.map { batch ->
                            batch.items.filter { it.automatic && (it.state=="running" || it.state=="queued" ||
                                it.state.startsWith("blocked_") || it.state=="waiting_pair") }
                                .associate { it.ticket to it.source }
                        }.distinctUntilChanged()
                        combine(transfers47.deliveries218, jobs) { entries, live ->
                            entries.filter { entry -> entry.tickets.any { live[it]==entry.source } }
                        }.distinctUntilChanged()
                    }
                    val delivered by live219.collectAsStateWithLifecycle(initialValue = emptyList())
                    val handoff = androidx.compose.runtime.remember(delivered,current212,tasks) {
                        delivered.filter { it.visit == current212 && tasks.containsKey(sourceUri(it.source)) }
                    }
                    fun cardDelivery(file:CameraFile, row:TransferTask?): Delivery218? =
                        handoff.singleOrNull { receipt ->
                            (row == null || receipt.row == row.rowKey212()) && receipt.matches(file)
                        }
                    val incoming = androidx.compose.runtime.remember(card,current212,tasks,handoff) {
                        com.nikonlink.app.ui.transfer.incomingStrip212(
                            com.nikonlink.app.ui.transfer.arriving212(card,current212) { path ->
                                tasks.containsKey(sourceUri(path))
                            }.filterNot { row -> handoff.any { it.row == row.rowKey212() } },
                            transfers47.transferState, ::selectIncoming218)
                    }
                    TransferScreen(
                        incoming212 = incoming,
                        intake212 = {
                            com.nikonlink.app.ui.transfer.GalleryIntake212(
                                intakeControl212, transfers47, intakeCamera212, finishStore, intakeSettings212
                            ) { isResumed && !isHidden }
                        },
                        rawTile236 = { file -> tile236(file)?.let { it.label to it.percent } },
                        onRawTap236 = { file,position ->
                            incoming219?.cancel()
                            if(grouped.activeAlbum==viewModel.activeAlbum.value && !multiSelectMode && !uiState.value.studioPick) {
                                val preferred=tile236(file)?.let(rawActions47::prefer236)==true
                                if(grouped.activeAlbum==AlbumSource.LOCAL)handlePhotoClick(file,position)
                                else note47(if(preferred)"已优先安排这张 RAW" else "请在下载栏查看 RAW 进度")
                            }
                        },
                        activeAliases92 = tasks,
                        onPending92 = ::openPending92,
                        onRaw47={downloadRaw47()},
                        rawBar47={RawRunBar47(rawActions47)},
                        activeSource47={h->when {
                            tasks.isEmpty()->null
                            grouped.activeAlbum==AlbumSource.LOCAL->tasks[viewModel.localContentUri(h).toString()]
                            else->null
                        }},
                        cardBusy213 = { file ->
                            val row=cardTasks.find(file)
                            cardDelivery(file,row)!=null || row?.waiting212()==true ||
                                row?.outputPath?.let { tasks.containsKey(sourceUri(it)) } == true
                        },
                        cardOverlay212 = { file ->
                            val row = cardTasks.find(file)
                            val receipt = cardDelivery(file,row)
                            if (receipt != null) {
                                com.nikonlink.app.ui.processing.ProcessingTile47(receipt.source,
                                    androidx.compose.ui.Modifier.matchParentSize())
                            } else if (row != null && row.waiting212()) {
                                androidx.compose.runtime.key(row.rowKey212(), row.status) {
                                    val changes = androidx.compose.runtime.remember(row) {
                                        transfers47.transferState.map { row.download212(it) }.distinctUntilChanged()
                                    }
                                    val phase by changes.collectAsStateWithLifecycle(
                                        initialValue = row.download212(transfers47.transferState.value))
                                    phase?.let {
                                        com.nikonlink.app.ui.processing.ProgressRing212(it.text, it.percent,
                                            it.spinning, androidx.compose.ui.Modifier.matchParentSize(), it.stage)
                                    }
                                }
                            } else if (row != null && tasks.isNotEmpty()) {
                                row.outputPath?.let { tasks[sourceUri(it)] }?.let {
                                    com.nikonlink.app.ui.processing.ProcessingTile47(it,
                                        androidx.compose.ui.Modifier.matchParentSize())
                                }
                            }
                        },
                        state = grouped,
                        thumbLookup = { handle -> thumbnailCache.fromMemory(handle) },
                        thumbArrivals = viewModel.thumbArrivals,
                        onViewport = { handles, moving, columns ->
                            viewModel.setFastScrolling(moving)
                            viewModel.notifyVisibleThumbWindow(handles, columns)
                        },
                        onClickRefresh = { handleRefresh() },
                        onClickFolder = ::chooseLocalFolder,
                        onClickFollow = { finishStore.toggleFilm() },
                        onClickConnect = { (activity as? MainActivity)?.showConnection() },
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
                        onClickPhoto = { file, position ->
                            incoming219?.cancel()
                            val cameraTap=grouped.activeAlbum!=AlbumSource.LOCAL &&
                                !grouped.studioPick && !grouped.multiSelectMode && file.isPhoto
                            val row=if(cameraTap)cardTasks.find(file) else null
                            val receipt=if(cameraTap)cardDelivery(file,row) else null
                            when {
                                receipt!=null -> openDelivery218(receipt,grouped.activeAlbum)
                                row!=null && row.waiting212() && row.automatic?.usbSession45!=null && row.file.sameCard219(file) ->
                                    selectIncoming218(row)
                                row!=null && row.waiting212() ->
                                    TransferQueueSheet(requireContext(),viewLifecycleOwner,viewModel).show()
                                else -> handlePhotoClick(file,position)
                            }
                        },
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
                        onClickImportFolder = ::importToNewFolder,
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
        visible235.value=if(!hidden && isResumed)Any() else null
        if(hidden)active47.value=emptyMap()
        if (view != null) {
            viewModel.setAlbumVisible(!hidden)
            if(!hidden && refreshOwed47)refreshAfterEditor()
        }
        if (hidden) {
            incoming219?.cancel()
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

    fun consumeDeepLink() {
        val intent = activity?.intent ?: return
        if (!intent.getBooleanExtra(TransferManager.EXTRA_OPEN_GALLERY_LOCAL, false)) return
        intent.removeExtra(TransferManager.EXTRA_OPEN_GALLERY_LOCAL)
        if (hasMediaPermission()) {
            viewModel.setAlbum(AlbumSource.LOCAL)
        } else {
            requestMediaPermission()
        }
    }

    private fun hasMediaPermission():Boolean=LocalMediaAccess.canList(requireContext())
    private fun hasSelectedMedia():Boolean=LocalMediaAccess.selected(requireContext())

    private fun requestMediaPermission() {
        val permissions = if(Build.VERSION.SDK_INT>=34) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        mediaPermissionLauncher.launch(permissions)
    }

    private fun handleSelectAlbum(source: AlbumSource) {
        incoming219?.cancel()
        pickJob?.cancel()
        uiState.update{it.copy(loadingStudioPhoto=false)}
        if (source == AlbumSource.LOCAL && !hasMediaPermission()) {
            requestMediaPermission()
            return
        }
        if (source == AlbumSource.LOCAL) viewModel.showLocalFolder(null) else viewModel.setAlbum(source)
    }

    private fun chooseLocalFolder() {
        if (!hasMediaPermission()) { requestMediaPermission(); return }
        val paths = viewModel.localPhotos.value.mapNotNull { it.localFolder }.distinct().sorted()
        val selected=!LocalMediaAccess.hasFullPhotoAccess(requireContext())&&hasSelectedMedia()
        if (paths.isEmpty()&&!selected) {
            viewModel.showLocalFolder(null)
            NlFeedback.show(requireContext(), "先读取设备照片，再选本地文件夹")
            return
        }
        val items=listOf(if(selected)"全部已授权照片" else "全部设备照片")+paths+
            (if(selected)listOf("选择更多照片") else emptyList())
        NlGlass.dialog(requireContext()).setTitle("本地文件夹").setItems(items.toTypedArray()) { _, index ->
            if(selected&&index==items.lastIndex)requestMediaPermission()
            else viewModel.showLocalFolder(paths.getOrNull(index - 1))
        }.setNegativeButton("取消", null).show()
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
            if (file.isPhoto) {
                val selected = localPhoto(file)
                val group=publishedVersions.value[selected.source]
                if(group==null)openLocalEditor(selected) else {
                    val full=StudioPhoto(Uri.parse(group.second.destination),group.second.name)
                    NlGlass.dialog(requireContext()).setTitle("同一拍摄 · 高画质与快速版")
                        .setItems(arrayOf("查看高画质","查看快速版","从原片继续编辑")){_,which->
                            when(which){
                                0->viewPublished11(group.second)
                                1->viewPublished11(group.first)
                                else->openLocalEditor(full)
                            }
                        }.setNegativeButton("取消",null).show()
                }
            } else openLocalFile(file)
            return
        }
        if (file.isPhoto) {
            openCameraEditor(file)
            return
        }
        val list = uiState.value.photos
        if (list.isNotEmpty()) {
            val twins = viewModel.previewJpegs()
            PreviewActivity.start(
                context = requireContext(),
                files = list,
                position = position,
                scope47=CardScope47.open(viewModel.listingWire47(),list,viewModel.listedCard238()),
                pairOf = { f -> twins[f.handle] },
            )
        }
    }

    private fun viewPublished11(job:StudioJob){
        val resolver=requireContext().contentResolver
        pickJob?.cancel()
        pickJob=viewLifecycleOwner.lifecycleScope.launch {
            val intent=publishedView174(job,resolver::getType,resolver::openInputStream)
            if(isHidden || !isAdded || !isResumed || multiSelectMode || uiState.value.studioPick ||
                viewModel.activeAlbum.value!=AlbumSource.LOCAL) return@launch
            val pair=publishedVersions.value[sourceUri(job.destination)]
            val current=if(CaptureVersions11.quick(job.ticket))pair?.first else pair?.second
            if(intent==null || current?.ticket!=job.ticket || current.destination!=job.destination)
                return@launch note47("无法核对成片格式或访问权限，请刷新本地相册")
            try{
                startActivity(intent)
            }catch(_:android.content.ActivityNotFoundException){
                note47("没有可查看该照片的应用")
            }catch(_:SecurityException){
                note47("无法访问这张照片，请检查相册权限")
            }
        }
    }

    // Never start studioCopy while the camera transfer owns this object. Until the
    // journal has committed, no URI exists and the editor cannot safely display it.
    private fun selectIncoming218(row: TransferTask) {
        if (isHidden || !isResumed || multiSelectMode || uiState.value.studioPick) return
        incoming219?.cancel()
        val stop=transfers47.stopId219
        val album=viewModel.activeAlbum.value
        if (transfers47.transferState.value == TransferState.Paused) {
            TransferQueueSheet(requireContext(),viewLifecycleOwner,viewModel).show()
            return
        }
        pickJob?.cancel()
        incoming219=viewLifecycleOwner.lifecycleScope.launch(start=kotlinx.coroutines.CoroutineStart.LAZY) {
            val accepted=transfers47.prioritize218(row,stop)
            val key=row.rowKey212()
            fun valid() = !isHidden && isResumed && !multiSelectMode && !uiState.value.studioPick &&
                viewModel.activeAlbum.value==album && row.current212(transfers47.scope212()) &&
                transfers47.stopId219==stop && transfers47.transferState.value!=TransferState.Paused
            if (!valid()) return@launch
            if (accepted) note47(if (row.status==TransferTaskStatus.PENDING) "已优先下载" else "正在下载")
            if (row.automatic?.studioQueue!=true) return@launch
            // A disappearance, failure or cancelled selection never authorizes a new
            // request. Only this queue incarnation's committed capture can open.
            combine(transfers47.queue,transfers47.deliveries218,transfers47.scopes212(),
                transfers47.transferState.map { it==TransferState.Paused }.distinctUntilChanged()) { rows,links,visit,paused ->
                val now=rows.singleOrNull { it.sameRow191(row) }
                val eligible=!paused && row.current212(visit) && (now==null || now.current212(visit) &&
                    (now.waiting212() || now.status==TransferTaskStatus.COMPLETED))
                // A new batch can trim completed rows before combine observes the
                // preceding commit. Never recover by filename or by handle.
                val committed=if (now?.waiting212()==true) links else transfers47.deliveries218.value
                val target=if (eligible) committed.singleOrNull { it.row==key && it.visit==visit } else null
                target to (!eligible || !accepted || now?.waiting212()!=true)
            }.first { it.first!=null || it.second }.first?.let {
                if (valid()) openDelivery218(it,album)
            }
        }
        incoming219?.start()
    }

    private fun openDelivery218(receipt:Delivery218, album:AlbumSource) {
        val item=receipt.active(FinishProgress47.state.value)
        if (item==null || receipt.visit!=transfers47.scope212()) return
        openBound218(receipt.source,album,receipt,item.ticket)
    }

    // This row has no MediaStore handle yet. Only accept the exact live
    // source that backs the row, never a filename or an intent-supplied path.
    private fun openPending92(source:String) {
        incoming219?.cancel()
        openBound218(source,AlbumSource.LOCAL,null,null)
    }

    private fun openBound218(source:String, album:AlbumSource, receipt:Delivery218?, expected:String?) {
        val visit=receipt?.visit
        val stop=if(receipt!=null)transfers47.stopId219 else null
        if (isHidden || multiSelectMode || uiState.value.studioPick ||
            viewModel.activeAlbum.value != album || visit!=null && visit!=transfers47.scope212()) return
        val item = FinishProgress47.state.value.items.lastOrNull {
            (expected==null || expected==it.ticket) && it.source == source && it.state in setOf("running","queued","blocked_base","blocked_pair","waiting_pair")
        } ?: return
        val home = requireContext().noBackupFilesDir
        val cache = requireContext().cacheDir
        pickJob?.cancel()
        pickJob = viewLifecycleOwner.lifecycleScope.launch {
            val uri=Uri.parse(source)
            val photo=try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val row=finishStore.studio.viewJob92(item.ticket)
                    if (row?.source != source || row.automatic != item.automatic) return@withContext null
                    when (uri.scheme) {
                        "file" -> if (!uri.authority.isNullOrEmpty() || uri.query != null || uri.fragment != null ||
                            !com.nikonlink.app.ui.transfer.privateSource92(home, java.io.File(uri.path ?: return@withContext null)) ||
                            !com.nikonlink.app.ui.processing.waitingFile92(cache,home,java.io.File(checkNotNull(uri.path)))
                        ) return@withContext null
                        "content" -> if (uri.authority.isNullOrEmpty()) return@withContext null
                        else -> return@withContext null
                    }
                    val selected=finishStore.filmPhoto(source).copy(name=row.name)
                    if (receipt!=null && (!receipt.allows219(row) ||
                        !receipt.allows219(finishStore.studio.viewHead92(source)))) return@withContext null
                    selected
                }
            } catch (e:CancellationException) { throw e } catch (_:Exception) { null }
            if (isHidden || !isAdded || multiSelectMode || uiState.value.studioPick ||
                viewModel.activeAlbum.value != album || visit!=null && visit!=transfers47.scope212()) return@launch
            if (receipt!=null && (!isResumed || stop!=transfers47.stopId219 ||
                receipt !in transfers47.deliveries218.value || transfers47.queue.value.any {
                    it.rowKey212()==receipt.row && (!it.current212(visit) ||
                        !it.waiting212() && it.status!=TransferTaskStatus.COMPLETED)
                })) return@launch
            if (photo == null) return@launch note47("照片来源已变化，请刷新图库")
            val film=if(album==AlbumSource.LOCAL)uiState.value.photos.filter { it.isPhoto }.map(::localPhoto)
                else emptyList()
            finishStore.seedFilm(film,photo)
            (activity as? MainActivity)?.openVisibleGalleryPhoto59(photo.uri)
        }
        if(receipt!=null) incoming219=pickJob
    }

    private fun openLocalEditor(selected:StudioPhoto){
        pickJob?.cancel()
        pickJob=viewLifecycleOwner.lifecycleScope.launch {
            val original=try{finishStore.originalFor(selected)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){return@launch note47("原件无法核对，请刷新本地相册")}
            if(isHidden||!isAdded||multiSelectMode||viewModel.activeAlbum.value!=AlbumSource.LOCAL)return@launch
            val film=uiState.value.photos.filter{it.isPhoto}.map(::localPhoto)
                .map{if(it.source==selected.source)original else it}
            finishStore.seedFilm(film,original)
            (activity as? MainActivity)?.openVisibleGalleryPhoto59(original.uri)
        }
    }

    private fun openCameraEditor(file: CameraFile) {
        if (pickJob?.isActive == true) return
        val wire=transfers47.deletionWire47()?:return note47("请先连接相机")
        pickJob = viewLifecycleOwner.lifecycleScope.launch {
            uiState.update { it.copy(loadingStudioPhoto = true) }
            val uri = try { viewModel.studioCopy(file, requireContext().cacheDir) }
                catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            if (isHidden || !isAdded) return@launch
            uiState.update { it.copy(loadingStudioPhoto = false) }
            if (uri == null) NlGlass.dialog(requireContext()).setTitle("无法读取相机原片")
                .setMessage("请检查相机和存储卡连接。缩略图不会被用作成片原图。")
                .setPositiveButton("重试") { _, _ -> openCameraEditor(file) }
                .setNegativeButton("返回图库", null).show()
            else {
                val original=try{ finishStore.originalFor(StudioPhoto(uri,file.fileName)) }
                    catch(c:CancellationException){throw c}
                    catch(_:Exception){return@launch note47("原片来源发生变化，请刷新相机卡")}
                if(isHidden||!isAdded||multiSelectMode||wire!=transfers47.deletionWire47())return@launch
                finishStore.seedFilm(emptyList(),original)
                (activity as? MainActivity)?.openVisibleGalleryPhoto59(original.uri)
            }
        }
    }

    private fun localPhoto(file: CameraFile): StudioPhoto = StudioPhoto(
        Uri.withAppendedPath(android.provider.MediaStore.Files.getContentUri("external"), (-file.handle).toString()),
        file.fileName,
    )

    private fun openLocalFile(file: CameraFile) {
        val uri = localPhoto(file).uri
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

    private fun importToNewFolder() {
        if (viewModel.selectedHandles.value.isEmpty()) { viewModel.showMessage("请先选择要导入的照片"); return }
        val field = android.widget.EditText(requireContext()).apply {
            hint = "文件夹名称"
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(64))
        }
        val dialog = NlGlass.dialog(requireContext()).setTitle("导入到新文件夹")
            .setMessage("保留相机原件，导入至设置的保存目录。")
            .setView(field).setNegativeButton("取消", null).setPositiveButton("导入", null).show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val folder = studioImportFolder(field.text.toString())
            if (folder == null) field.error = "请使用有效的文件夹名称"
            else if (!viewModel.importSelectedToFolder(folder)) field.error = "未能入队，请检查相机连接"
            else { dialog.dismiss(); finishMultiSelectAfterAction() }
        }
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

    private fun note47(text:String){context?.let{NlFeedback.show(it,text)}}

    private fun downloadRaw47(){
        val album=viewModel.activeAlbum.value
        val selected=viewModel.selectedCameraFilesForShare()
        if(selected.isEmpty())return note47("请先选择照片")
        if(rawActions47.state.value.active)return note47("正在下载 RAW 原片")
        if(album==AlbumSource.LOCAL){
            val jpegs=selected.filter{it.format==CameraFileFormat.JPEG}.map(::localPhoto)
            if(jpegs.isEmpty())return note47("请选择联机导入的 JPEG 或自动出片")
            if(rawActions47.start(jpegs))finishMultiSelectAfterAction()
            return
        }
        val targets=viewModel.rawCardTargets47()
        if(targets.isEmpty())return note47("相机未连接、目录未读完或没有可确认的 RAW 原片")
        val epoch=transfers47.albumUsbGeneration()?:return note47("请使用 USB 连接相机后下载 RAW 原片")
        val visit236=viewModel.rawSelectionVisit236(targets) ?: return note47("相机或存储卡已变化，请刷新后重新选择原片")
        viewLifecycleOwner.lifecycleScope.launch {
            val paired236=mutableMapOf<String,CardPair236>()
            val existing=try{transfers47.localOrigins47(targets,viewModel.photoList.value){ photo,card ->
                check(paired236.put(photo.source,card)==null)
            }}
                catch(c:CancellationException){throw c}catch(_:Exception){return@launch note47("无法核对已下载的 JPEG，请重试")}
            if(album!=viewModel.activeAlbum.value || targets!=viewModel.rawCardTargets47() ||
                visit236!=viewModel.rawSelectionVisit236(targets) ||
                epoch!=transfers47.albumUsbGeneration())return@launch note47("相机或选择已更改，请重新选择")
            // Only one owner may read USB. Queue direct originals when the verified pairs are done.
            val direct=targets.filterNot{it.handle in existing}
            if(!rawActions47.start(existing.values.toList(),direct=direct,epoch=epoch,visit236=visit236,paired236=paired236))
                return@launch note47("已有下载正在进行")
            note47("已选择 "+targets.size+" 份 RAW 原片，未配对的 JPEG 跳过")
            finishMultiSelectAfterAction()
        }
    }

    private fun confirmRawOnly47(album:AlbumSource,selection:List<CameraFile>,wire:IntakeWire?,visit166:Any){
        val local=album==AlbumSource.LOCAL
        fun unchanged()=visit166===viewModel.deletionVisit166 && viewModel.activeAlbum.value==album &&
            viewModel.selectedCameraFilesForShare()==selection &&
            (local || wire!=null && wire==transfers47.deletionWire47())
        if(!unchanged())return note47("选择已更改，请重新选择")
        val app=requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val files=if(local)try{planLocalRawDelete47(app,transfers47,finishStore,selection)}
                catch(c:CancellationException){throw c}catch(_:Exception){return@launch note47("手机 RAW 原片核对失败")}
                else emptyList()
            val card=if(local)emptyList()else viewModel.rawDeleteTargets166()
            val names=if(local)files.map{it.name}else card.map{it.fileName}
            if(!unchanged()||isHidden)return@launch
            if(names.isEmpty())return@launch note47("没有可安全确认的 RAW 原片")
            val place=if(local)"手机"else "相机存储卡"
            NlGlass.dialog(requireContext()).setTitle("仅删除 RAW")
                .setMessage("确认从"+place+"删除 "+names.size+" 份原片？\n"+names.joinToString("、",limit=4)+
                    "\n保留所有 JPEG，不影响"+(if(local)"相机卡" else "手机")+"上的文件。删除后无法恢复。")
                .setNegativeButton("取消",null)
                .setPositiveButton("仅删除 RAW"){_,_->
                    if(!unchanged())note47("所选内容已更改，请重新选择")
                    else if(local)viewLifecycleOwner.lifecycleScope.launch {
                        val count=try{deleteLocalRaw47(app,transfers47,finishStore,viewModel.selectedCameraFilesForShare(),files)}
                            catch(c:CancellationException){throw c}catch(_:Exception){0}
                        if(count>0){if(unchanged())finishMultiSelectAfterAction();viewModel.refreshRawDeleted47()}
                        note47("已删除手机 RAW "+count+"/"+files.size+
                            if(count<files.size)"，其他文件已变化、正在使用或无删除权限"else "")
                    }else if(viewModel.deleteSelected(card,rawOnly=true,wire=wire,visit166=visit166))finishMultiSelectAfterAction()
                }.show()
        }
    }

    private fun handleBatchDelete() {
        val visit166=viewModel.deletionVisit166?:return
        if(rawActions47.state.value.active)return note47("请在 RAW 原片下载完成后再删除")
        val count = viewModel.selectedHandles.value.size
        if (count == 0) return
        val isLocal = viewModel.activeAlbum.value == AlbumSource.LOCAL
        val album=viewModel.activeAlbum.value
        val selection=viewModel.selectedCameraFilesForShare()
        val wire=if(isLocal)null else viewModel.listingWire47()
        if(!isLocal && wire==null)return note47("相机卡目录尚未完整读取或连接已变化，请刷新后重试")
        val targets = if (isLocal) null else viewModel.cardDeletionTargets()
        if(!isLocal && targets.isNullOrEmpty())return note47("所选内容已更改，请重新选择")
        val detail = targets?.joinToString("、", limit = 3) { it.fileName }.orEmpty()
        NlGlass.dialog(requireContext())
            .setTitle("删除")
            .setMessage(
                if (isLocal) "确定要删除手机中的 $count 个本地文件吗？此操作不可恢复。"
                else "确定从相机存储卡删除 " + targets?.size + " 个文件？\n" + detail +
                    "\n包含所列配对格式，手机副本不受影响。此操作不可恢复。"
            )
            .setPositiveButton(if (isLocal) "删除本地" else "删除") { _, _ ->
                if(visit166!==viewModel.deletionVisit166 || rawActions47.state.value.active||album!=viewModel.activeAlbum.value||selection!=viewModel.selectedCameraFilesForShare())
                    note47("所选内容已更改，请重新选择")
                else if (viewModel.deleteSelected(targets,wire=wire,visit166=visit166)) finishMultiSelectAfterAction()
            }
            .setNegativeButton("取消", null)
            .setNeutralButton("仅删除 RAW"){_,_->confirmRawOnly47(album,selection,wire,visit166)}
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
        if (enabled) incoming219?.cancel()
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
    } else "图库"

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

    fun refreshAfterEditor() {
        refreshOwed47=true
        if(isHidden||view==null||deferredRefresh47?.isActive==true)return
        deferredRefresh47=viewLifecycleOwner.lifecycleScope.launch {
            delay(100)
            viewModel.isLoading.first{!it}
            if(!isHidden && viewModel.activeAlbum.value==AlbumSource.LOCAL){
                refreshOwed47=false
                viewModel.fetchLocalPhotos(preserveSelection = true)
            }
        }
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            rawActions47.state.map{it.number to it.active}.distinctUntilChanged().collect{(n,active)->
                if(n!=0L && !active)refreshAfterEditor()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val jobs=FinishProgress47.state.map { batch ->
                batch.items.filter { it.state=="running" || it.state=="queued" ||
                    it.state.startsWith("blocked_") || it.state=="waiting_pair" }
                    .groupBy({ it.source },{ it.ticket })
            }.distinctUntilChanged()
            combine(visible235,viewModel.activeAlbum) { visible,album -> visible to album }
                .collectLatest { (visible,album) ->
                    active47.value=emptyMap()
                    if(visible==null)return@collectLatest
                    kotlinx.coroutines.coroutineScope {
                        val page=GalleryAliases235(this)
                        jobs.collectLatest { rows ->
                            if(album==AlbumSource.LOCAL)page.project(finishStore,rows){ active47.value=it }
                            else {
                                val card=mutableMapOf<String,String>()
                                for(source in rows.keys)finishStore.captureAlias214(source)?.let { card[it]=source }
                                active47.value=card+rows.keys.associateBy(::sourceUri)
                            }
                        }
                    }
                }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            finishStore.galleryVersions11.collect{ jobs->
                publishedVersions.value=buildMap {
                    jobs.groupBy{CaptureVersions11.group(it.ticket)}.forEach{(key,v)->
                        if(key==null)return@forEach
                        val q=v.singleOrNull{CaptureVersions11.quick(it.ticket)}?:return@forEach
                        val f=v.singleOrNull{CaptureVersions11.full(it.ticket)}?:return@forEach
                        if(q.destination.isNotBlank()&&f.destination.isNotBlank()&&q.destination!=f.destination&&
                            q.ticket.substringAfterLast(':')==f.ticket.substringAfterLast(':')){
                            put(sourceUri(q.destination),q to f);put(sourceUri(f.destination),q to f)
                        }
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            finishStore.publications.collect { count ->
                if (count > 0) refreshAfterEditor()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.localFolder.collect { folder -> uiState.update { it.copy(localFolder = folder) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            var last: String? = null
            finishStore.film.collect { film ->
                val latest = film.current
                uiState.update { it.copy(followText = when {
                    film.paused -> if (film.unseen == 0) "恢复跟随" else "恢复 +${film.unseen}"
                    film.follow -> "跟随中"
                    else -> "跟随最新"
                }) }
                if (!isHidden && !uiState.value.studioPick && !multiSelectMode &&
                    film.follow && !film.paused && latest != null && latest != last) {
                    (activity as? MainActivity)?.openVisibleGalleryPhoto59(finishStore.filmPhoto(latest).uri)
                }
                last = latest
            }
        }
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
