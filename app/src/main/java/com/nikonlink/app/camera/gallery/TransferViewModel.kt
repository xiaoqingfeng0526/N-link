package com.nikonlink.app.camera.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nikonlink.app.camera.data.PhotoMarkRepository
import com.nikonlink.app.capture.RemoteShootingManager
import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.model.ConnectionState
import com.nikonlink.app.device.connect.ConnectionManager
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.PhotoMarkEntity
import com.nikonlink.app.shared.ui.glass.GlassBudget
import com.nikonlink.app.shared.ui.glass.UiFlags
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * 照片传输 ViewModel
 * PRD 2.1: 浏览相机存储卡照片列表、缩略图预览、选择性下载
 */
@HiltViewModel
class TransferViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transferManager: TransferManager,
    private val ptpSession: PtpSessionManager,
    private val connectionManager: ConnectionManager,
    private val usbPtpManager: UsbPtpManager,
    private val thumbnailCache: ThumbnailCache,
    private val settings: AppSettings,
    private val photoMarkRepository: PhotoMarkRepository,
    private val remoteShootingManager: RemoteShootingManager,
    private val apConnection: com.nikonlink.app.device.ap.ApConnectionService
) : ViewModel() {

    companion object {
        private const val TAG = "TransferVM"
        /** 「已下载」状态与媒体库对账的最小间隔（非强制路径），避免频繁扫媒体库 */
        private const val RECONCILE_COOLDOWN_MS = 5_000L

        /**
         * 拍摄完成 → 拉取相册的合并窗口（优化项 3）。
         *
         * 两个作用，缺一不可：
         * 1. **等相机落盘**：快门释放后相机还要把文件写进存储卡，立刻拉列表拿到的
         *    仍是旧清单。留这段时间让 ObjectAdded 真正生效。
         * 2. **合并连拍**：窗口内再次出片只会把窗口往后推。间隔/连拍期间因此
         *    一次都不拉（不会抢 PTP 带宽拖慢拍摄），等一串拍完再统一刷新一次。
         */
        private const val CAPTURE_SYNC_WINDOW_MS = 800L

        /** 长边达到这个值就认为磁盘里已是高清缩略图，不再向相机重取 */
        private const val HD_THUMB_MIN_EDGE_PX = 900

        /**
         * 相册整体加载硬顶：任何单请求卡顿叠加都不允许把加载圈挂到天荒地老。
         * 超时后保留旧列表、复位加载态并给出可操作提示（下拉重试）。
         */
        private const val LOAD_HARD_DEADLINE_MS = 60_000L

        /**
         * 元数据整体失败后的自动重拉间隔（专项 v1 §3.4）。
         *
         * 三档有界而不是无限重试：机身若是在拒读（0x200F），再打也只再拒一页；
         * 60s 仍不通就多半是机身状态/存储卡问题，那不在"再试一次"这一侧。
         * 5s 档覆盖写卡瞬间与相机唤醒，15s/60s 档覆盖 FR-21 实测的机身收回半开 PTP
         * 会话（约 35s）这一量级。
         */
        private val META_RETRY_DELAYS_MS = longArrayOf(5_000L, 15_000L, 60_000L)

        /**
         * 增量分页发射的最小间隔（FR-03）。
         *
         * 每页都排一次累积列表的话，千张卡库要排 50 多次，纯属白烧 CPU；
         * 250ms 一次在人眼上仍是"逐步长出来"，而首屏第一下几乎立刻就到。
         */
        private const val PROGRESSIVE_EMIT_MIN_MS = 250L
    }

    private val _photoList = MutableStateFlow<List<CameraFile>>(emptyList())
    val photoList: StateFlow<List<CameraFile>> = _photoList.asStateFlow()

    /**
     * FR-17 成对显示闸门（`v25_raw_pair`，默认关）。
     *
     * 在 VM 建立时读一次：闸门是回退开关不是运行时偏好，改完重进相册自然生效。
     * 关掉时不只是"不合并显示"——连入队展开都不做，纯 JPEG_ONLY/RAW_ONLY 模式下
     * 也不会因为一个看不见的设置把某一格式悄悄漏掉，这才叫逐位回到 v2.3.2。
     */
    private val rawPairOn: Boolean =
        com.nikonlink.app.shared.ui.glass.UiFlags.rawPairEnabled(context)

    private var completeWire47:IntakeWire?=null
    private val rawList236=RawListing236()
    // Authority for the rows the user can pick while the next page is arriving.
    // Never substitute the newly connected camera's identity for the old rows.
    private var shownWire166:IntakeWire?=null
    private val deleteSelection166=DeleteSelection166()
    internal fun listingWire47()=completeWire47?.takeIf{it==transferManager.deletionWire47() && !loadingGuard.get()}
    private val _localPhotos = MutableStateFlow<List<CameraFile>>(emptyList())
    val localPhotos: StateFlow<List<CameraFile>> = _localPhotos.asStateFlow()
    private val _localFolder = MutableStateFlow<String?>(null)
    val localFolder = _localFolder.asStateFlow()
    fun showLocalFolder(path: String?) {
        _localFolder.value = path
        if (activeAlbum.value != AlbumSource.LOCAL) setAlbum(AlbumSource.LOCAL)
        if (!isLoading.value) fetchLocalPhotos()
    }

    private val _activeAlbum = MutableStateFlow(AlbumSource.CAMERA)
    val activeAlbum: StateFlow<AlbumSource> = _activeAlbum.asStateFlow()

    /**
     * 排序规则，默认「拍摄时间倒序」——新拍的照片排在最前面。
     * 从 AppSettings 恢复；取值非法时 [AlbumSort.fromPersistence] 会回退到默认规则。
     */
    private val _sort = MutableStateFlow(
        AlbumSort.fromPersistence(settings.albumSortDimension, settings.albumSortDirection)
    )
    val sort: StateFlow<AlbumSort> = _sort.asStateFlow()

    /**
     * 更新排序规则并持久化。
     * 只改展示顺序，不触发重新拉取列表；下次打开相册自动沿用，切换相册/目录同样生效。
     */
    fun setSort(sort: AlbumSort) {
        _sort.value = sort
        settings.albumSortDimension = sort.dimension.name
        settings.albumSortDirection = sort.direction.name
    }

    /** 当前标签页展示的列表：相机照片或本地照片。排序统一在 [filteredPhotos] 处理 */
    val displayedPhotos: StateFlow<List<CameraFile>> = combine(
        _photoList,
        _localPhotos,
        _activeAlbum,
        _localFolder,
    ) { camera, local, source, folder ->
        if (source == AlbumSource.CAMERA) camera else local.filter { folder == null || it.localFolder == folder }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _photoFilter = MutableStateFlow(PhotoFilter.ALL)
    val photoFilter: StateFlow<PhotoFilter> = _photoFilter.asStateFlow()

    private val _selectedHandles = MutableStateFlow<Set<Int>>(emptySet())
    val selectedHandles: StateFlow<Set<Int>> = _selectedHandles.asStateFlow()

    // ---------- F1「已标记」分区状态 ----------

    /** 全部标记记录（DB 流驱动：标记/校验清理后自动刷新） */
    private val _markedRecords = MutableStateFlow<List<PhotoMarkEntity>>(emptyList())
    val markedRecords: StateFlow<List<PhotoMarkEntity>> = _markedRecords.asStateFlow()

    /** 当前相机列表中命中标记的 handle 集合（网格星标角标渲染用） */
    val markedHandles: StateFlow<Set<Int>> =
        _markedRecords.map { list -> list.mapTo(mutableSetOf()) { it.objectHandle } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 「已标记」栏可下载项：标记 JOIN 当前相机列表（键校验保证同 handle 即同文件） */
    val markedPhotos: StateFlow<List<CameraFile>> = combine(
        _markedRecords, _photoList
    ) { marks, photos ->
        val byHandle = photos.associateBy { it.handle }
        marks.mapNotNull { mark -> byHandle[mark.objectHandle] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 失效待清的标记（相机列表里找不到对应文件的记录；未连接相机时恒为空是正常态） */
    val staleMarkCount: StateFlow<Int> = combine(
        _markedRecords, _photoList
    ) { marks, photos ->
        val handles = photos.mapTo(HashSet(photos.size)) { it.handle }
        marks.count { it.objectHandle !in handles }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** F2：已标记栏「跳过已下载」开关（默认开，会话内状态不持久化） */
    private val _skipDownloadedInMarks = MutableStateFlow(true)
    val skipDownloadedInMarks: StateFlow<Boolean> = _skipDownloadedInMarks.asStateFlow()

    fun setSkipDownloadedInMarks(enabled: Boolean) {
        _skipDownloadedInMarks.value = enabled
    }

    /** F2：已下载判定集合（传输历史按 handle 查询，传输状态变化时增量刷新） */
    private val _downloadedHandles = MutableStateFlow<Set<Int>>(emptySet())
    val downloadedHandles: StateFlow<Set<Int>> = _downloadedHandles.asStateFlow()

    /** 上次与本地媒体库对账的时间戳（v1.3.0，`reconcileWithLocalMedia` 冷却用） */
    private var lastReconcileAt = 0L

    /**
     * 正在增量抓取的"新照片"句柄（v1.3.0 需求 5）。
     * 尼康事件可能同一张重复上报，且抓取是异步的，
     * 用它防止同一个 handle 被并发抓取两次、插入两条。
     */
    private val inFlightNewHandles = mutableSetOf<Int>()

    /** 「已标记」栏最终展示列表：按标记时间倒序 + 可选跳过已下载（F2 联动） */
    val markedDisplayList: StateFlow<List<CameraFile>> = combine(
        markedPhotos, _downloadedHandles, _skipDownloadedInMarks
    ) { photos, downloaded, skip ->
        if (skip) photos.filterNot { it.handle in downloaded } else photos
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** F2：相机栏「未下载」筛选 chip（与类型筛选可叠加） */
    private val _onlyNotDownloaded = MutableStateFlow(false)
    val onlyNotDownloaded: StateFlow<Boolean> = _onlyNotDownloaded.asStateFlow()

    fun setOnlyNotDownloaded(enabled: Boolean) {
        _onlyNotDownloaded.value = enabled
    }

    /**
     * FR-16：「已保护」标签的呈现状态（出不出、带不带张数）。
     *
     * 只喂**相机源**的 `_photoList`（本地文件永远没有机内保护列，混进来会把
     * "可用"判成"不支持"）。机身没报这一列时标签干脆不出现——与其给一个
     * 筛出空列表的入口，不如根本没有这个入口。
     */
    val protectChip: StateFlow<ProtectChip> = _photoList
        .map { protectChipOf(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ProtectChip(false, PhotoFilter.PROTECTED.label))

    /**
     * 「已保护」专用入口的呈现状态。
     *
     * 与 [protectChip]（保护键 **或** 评级，展示为「已筛选」）分开：用户明确要看的是
     * 机内按过保护键的那批照片。入口始终挂在相机相册上，读到前不带数字；STA 直读下
     * 用户第一次点它时才按需补读 0xDC03（见 [ensureProtectionStatuses]）。
     */
    val protectedOnlyChip: StateFlow<ProtectChip> = _photoList
        .map { files ->
            val count = protectedCountOf(files)
            ProtectChip(
                shown = true,
                label = if (count == 0) {
                    PhotoFilter.PROTECTED_ONLY.label
                } else {
                    "${PhotoFilter.PROTECTED_ONLY.label} $count"
                }
            )
        }
        .stateIn(
            viewModelScope, SharingStarted.Eagerly,
            ProtectChip(true, PhotoFilter.PROTECTED_ONLY.label)
        )

    private var protectionFetchJob: Job? = null

    /** F1：批量下载完成后弹「清除这些标记」确认的一次性事件（载荷 = 可清除张数） */
    private val _clearMarksPrompt = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** 记录从「已标记」栏发起的批量下载，等队列排空后检查是否弹清除提示 */
    private var pendingClearCandidates: Set<Int> = emptySet()

    // 必须在 filteredPhotos 之前声明：后者在属性初始化时就要读它的 flow
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /** 筛选与排序的入参快照 */
    private data class SortInput(
        val files: List<CameraFile>,
        val sort: AlbumSort
    )

    /**
     * 筛选 + 排序后的最终展示列表。
     *
     * 三个要点：
     * 1. **先筛后排** —— 筛选先缩小集合，参与排序的元素更少。
     * 2. **加载期间也保持排序** —— `_photoList` 的落库顺序是相机句柄序
     *    （≈拍摄时间正序），而界面默认是拍摄时间倒序。旧版在 `_isLoading`
     *    为真时直接透传未排序列表：点刷新的瞬间整表先翻成"旧→新"，
     *    等加载结束再排回来，用户看到的就是"其他照片先弹到顶部再弹下"。
     *    这里不再区分加载态——每个分页快照都按同一规则排序，
     *    已加载部分的前缀因此始终稳定，最上方永远是当前已加载的最新一张。
     * 3. **排序在 Dispatchers.Default** —— 大列表不会阻塞主线程。
     *    [mapLatest] 会在新数据到达时取消上一次未完成的排序，避免堆积。
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val filteredPhotos: StateFlow<List<CameraFile>> = combine(
        // F2：先把「未下载」筛选折叠进数据源（关闭时原样透传，行为与 v0.1.4 完全一致）。
        // 2026-09-08：限定**仅相机照片源**生效——开关若作用于本地源，本地页（本就是
        // 已下载集合）会被误清空；已标记源另有 skipDownloadedInMarks，不受此开关影响。
        combine(
            displayedPhotos, _onlyNotDownloaded, _downloadedHandles, _activeAlbum
        ) { photos, hideDownloaded, downloaded, source ->
            if (hideDownloaded && source == AlbumSource.CAMERA) {
                photos.filter { it.handle !in downloaded }
            } else {
                photos
            }
        },
        _photoFilter,
        _sort,
        _activeAlbum
    ) { photos, filter, sort, source ->
        // FR-16：同 F2 的理由，「已保护」也只对相机源生效——本地文件的 CameraFile
        // 永远没有机内保护列，套上去会把整栏清成空的。
        val effective =
            if ((filter == PhotoFilter.PROTECTED || filter == PhotoFilter.PROTECTED_ONLY) &&
                source != AlbumSource.CAMERA
            ) {
                PhotoFilter.ALL
            } else {
                filter
            }
        val kept = photos.filter { effective.matches(it) }
        // FR-17：成对显示只对相机源，且**在筛选之后**做——在筛剩的集合里配对，
        // 意味着"被隐藏的那张一定在同视图里可见"，不会出现 RAW 被筛掉而 JPG 悄悄消失。
        val merged = if (rawPairOn && source == AlbumSource.CAMERA) {
            RawJpegPairing.applyMerge(kept, RawJpegPairing.plan(kept))
        } else kept
        SortInput(merged, sort)
    }.mapLatest { input ->
        when {
            input.files.isEmpty() -> emptyList()
            else -> withContext(Dispatchers.Default) { sortCameraFiles(input.files, input.sort) }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * 模块 4.1：Tab 切换的单一数据源。
     *
     * 旧实现里网格收集器分别订阅 filteredPhotos / markedDisplayList，并用
     * activeAlbum.value 做条件过滤——切 Tab 时目标列表 flow 若没有新值
     * （StateFlow 不重发旧值），收集器永远不会执行，界面停留在上一个 Tab。
     * 现在把「按源取列表」收敛进 combine：_activeAlbum 一变，combine 必然重发，
     * 点击 Tab 后选中态、列表内容原子切换（收集器不再有任何条件判断）。
     */
    val uiPhotos: StateFlow<List<CameraFile>> = combine(
        _activeAlbum,
        filteredPhotos,
        markedDisplayList
    ) { source, filtered, marked ->
        if (source == AlbumSource.MARKED) marked else filtered
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val transferState: StateFlow<TransferState> = transferManager.transferState
    val queue: StateFlow<List<TransferTask>> = transferManager.queue
    val transferSpeedBps: StateFlow<Long> = transferManager.transferSpeedBps
    val batchAverageBps = transferManager.batchAverageBps

    /**
     * O2：剩余下载进度 —— 「已下载 M / 总数 N / 剩余 K」。
     *
     * 统计基准是**未过滤的相机原始列表** `_photoList`（不是 [uiPhotos]）：
     * 开启「不重复下载已下载照片」后列表里只剩未下载项，若以展示列表为基准，
     * 剩余数会永远等于总数。用原始列表才能让「被隐藏的张数 = 剩余 K」自洽。
     */
    val downloadStats: StateFlow<DownloadStats> = combine(
        _photoList, _downloadedHandles
    ) { photos, downloaded ->
        val total = photos.size
        DownloadStats(total, photos.count { it.handle in downloaded })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DownloadStats(0, 0))

    // Recompose only the tile whose bitmap arrived. Cache eviction is handled by each new viewport.
    private val _thumbArrivals = MutableSharedFlow<Int>(extraBufferCapacity = 256)
    val thumbArrivals: SharedFlow<Int> = _thumbArrivals.asSharedFlow()

    private fun publishThumbReady(handle: Int) {
        _thumbArrivals.tryEmit(handle)
    }

    /** 缩略图按需加载并发控制（可见项优先，最多 3 个并发 PTP 请求） */
    private val thumbSemaphore = Semaphore(3)
    private val pendingThumbs = mutableMapOf<Int, Job>()
    private val thumbRetries = mutableMapOf<Int, Job>()
    private val thumbAttempts = mutableMapOf<Int, Int>()

    // A new object can be listed before its embedded JPEG is readable. The grid
    // emits a viewport only on changes, so a stationary tile otherwise stays blank.
    private fun retryVisibleThumbnail(handle: Int, session: Int) {
        if (session != transferManager.albumUsbGeneration() || handle in thumbRetries ||
            visibleThumbWindow?.contains(handle) != true) return
        if (!albumVisible) {
            deferredThumbs.add(handle)
            return
        }
        val attempt = thumbAttempts[handle] ?: 0
        if (attempt >= 2) return
        thumbAttempts[handle] = attempt + 1
        thumbRetries[handle] = viewModelScope.launch {
            delay(if (attempt == 0) 500L else 1_400L)
            thumbRetries.remove(handle)
            if (albumVisible && visibleThumbWindow?.contains(handle) == true &&
                session == transferManager.albumUsbGeneration() && !thumbnailCache.hasInMemory(handle)) {
                requestThumbnail(handle)
            }
        }
    }

    private val _cameraObjectCount = MutableStateFlow(0)
    val cameraObjectCount = _cameraObjectCount.asStateFlow()

    /**
     * 网格快速滑动中（Fragment 的滚动回调同步进来）。
     * 高清升级通道据此挂起/放行：单张数百 KB 的 0x90C4 与新滚入视野的小图抢同一条
     * 串行 PTP 通道，且滑动中触发的升级目标大概率马上滚出视野。
     */
    private val _fastScrolling = MutableStateFlow(false)

    /** Fragment 滚动状态回调：滑动中挂起高清缩略图升级，停止后统一放行 */
    fun setFastScrolling(fast: Boolean) {
        _fastScrolling.value = fast
    }

    /**
     * 当前可见（含预热边距）的缩略图窗口。null = 尚未统计（初始加载，放行一切）。
     *
     * Fragment 在每次滚动停止时经 [notifyVisibleThumbWindow] 更新；
     * 相册切换 / 重新拉列表时置回 null（内容变了旧窗口不可信，回到放行态，
     * 等下一次滚动停止再收窄），避免切 Tab 后可见项被陈旧窗口误伤成永久转圈。
     */
    @Volatile
    private var visibleThumbWindow: Set<Int>? = null

    /** One-column views can use a larger decode from disk without re-fetching. */
    private var tileEdge = thumbnailCache.tileMaxEdgePx

    fun notifyVisibleThumbWindow(handles: Collection<Int>, columns: Int) {
        val old = visibleThumbWindow
        val previousEdge = tileEdge
        tileEdge = (context.resources.displayMetrics.widthPixels / columns).coerceIn(192, 1200)
        val visible = handles.toSet()
        visibleThumbWindow = visible
        thumbAttempts.keys.retainAll(visible)
        (thumbRetries.keys - visible).forEach { thumbRetries.remove(it)?.cancel() }
        deferredThumbs.retainAll(visible)
        deferredHdThumbs.retainAll(visible)
        for (handle in handles) {
            if (old == null || handle !in old || tileEdge > previousEdge || !thumbnailCache.hasInMemory(handle)) requestThumbnail(handle)
            else if (!_fastScrolling.value) upgradeThumbnailToHd(handle)
        }
    }

    /**
     * 高清缩略图升级队列（渐进式加载的第二段）。
     *
     * 与小图通道**分离**是刻意的：高清预览（0x90C4）单张数百 KB，若与小图共用
     * 3 并发窗口，会重新把首屏堵回「转圈」。这里用独立的小并发窗口在后台慢慢替换，
     * 既不抢占首屏带宽，也不阻塞用户滚动。
     */
    private val hdThumbSemaphore = Semaphore(2)
    private val pendingHdThumbs = mutableMapOf<Int, Job>()
    /** 本进程内已确认高清（或磁盘已是高清）的 handle，避免重复发 0x90C4 */
    private val hdThumbDone = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /**
     * 批量原图传输期间攒下来的缩略图请求（PRD v2.2 G9）。
     *
     * PTP 命令通道全局串行，原图分块与缩略图是同一支队伍：下载期间继续发缩略图，
     * 换来的只是「每张原图都慢一截」，而缩略图本来就是后台增强，晚几秒无感。
     * 传输一停就整批补发（见 [drainDeferredThumbnails]）。
     */
    private val deferredThumbs = LinkedHashSet<Int>()
    private val deferredHdThumbs = LinkedHashSet<Int>()

    /**
     * 缩略图已由**本地原图**生成过的 handle（下载完成时回填，长边 1024）。
     * 这些格子再向相机要 0x90C4 是纯粹的倒退与带宽浪费，直接不再发。
     */
    private val localHdThumbs = mutableSetOf<Int>()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    /** 全链路优化: TransferManager 的用户消息流（下载成功/失败/通道切换反馈） */
    val managerMessage: Flow<String> = transferManager.message

    /** 当前数据通道（USB 优先，USB 断开回退 WiFi） */
    fun activeChannel(): String = transferManager.activeChannel()

    /** 供 UI 层显示轻量状态消息 */
    fun showMessage(msg: String) {
        _message.value = msg
    }

    val connectionState: StateFlow<ConnectionState> = connectionManager.connectionState
    val statusMessage: StateFlow<String> = connectionManager.statusMessage
    val usbState: StateFlow<UsbConnectionState> = usbPtpManager.usbState

    /**
     * 相机是否就绪（任一通道可用）。
     *
     * 三个来源都必须覆盖：
     * - `FULLY_CONNECTED`：相机链路完全就绪（WiFi 直连 / BLE+WiFi 双通道 / 其它直连，
     *   2026-10-12 起不按通道名想当然，见 ConnectionManager 状态文案清理）
     * - `BLE_CONNECTED`：BLE 通道在线（配对升级中）；WiFi 直连掉线不再落此态
     *   （2026-10-12 断连自动处理改走 HeartbeatTimeout → ERROR_WAITING_RETRY）
     * - `UsbConnectionState.CONNECTED`：USB 有线通道**不进连接状态机**
     *   （ConnectionManager 对 usbState 只打日志），纯 USB 场景必须单独判定
     *
     * 用 Eagerly 是为了冷启动时就能拿到初值：MainActivity 的四个 Fragment 常驻，
     * TransferFragment 的 onViewCreated 全程只跑一次，若用 Lazily 则首次收集前
     * 拿不到真实状态，已连相机时冷启动就不会自动加载（AC-2）。
     */
    val cameraReady: StateFlow<Boolean> = combine(
        connectionState,
        usbState
    ) { conn, usb ->
        conn == ConnectionState.FULLY_CONNECTED ||
            conn == ConnectionState.BLE_CONNECTED ||
            usb == UsbConnectionState.CONNECTED
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 相册加载守卫：防止自动刷新与手动刷新并发跑两个 fetchPhotoList */
    private val loadingGuard = AtomicBoolean(false)
    private var loadJob: Job? = null
    @Volatile private var loadGeneration = 0
    /** 上一次的就绪状态，用于只在「未就绪 → 就绪」上升沿触发一次自动加载 */
    private var lastReady = false

    /**
     * 元数据整体失败后的自动重拉链（专项 v1 §3.4）：[metaRetryRound] 是已排出去的档数，
     * [metaRetryJob] 是当前的那颗延迟弹。清零时机见 [scheduleMetaRetry] 的注释。
     */
    private var metaRetryRound = 0
    private var metaRetryJob: Job? = null

    /** 拍摄后自动同步的合并窗口任务（优化项 3），新事件到来会取消并重排 */
    private var captureSyncJob: Job? = null

    /**
     * 待补拉的脏标记（优化项 3）：出片时若不满足同步条件（不在相机相册页 /
     * 会话未就绪），只置位不拉取，等条件满足时补一次，保证不漏照片。
     */
    private var pendingCaptureSync = false
    private var albumVisible = false
    // One confirmation capability per visible selection, independent of card identity.
    internal var deletionVisit166:Any?=null
        private set
    private val captures = CaptureInbox()
    private var albumSession: Int? = null
    private var interruptedListing = false

    // Discard only work that belongs to this UI. Transfers have an application scope.
    private fun stopAlbumWork() {
        if (albumSession != null) {
            // Do not leave queued USB thumbnails in front of the next live frame.
            // The transport will still drain any transaction already submitted.
            for (tasks in listOf(pendingThumbs, pendingHdThumbs)) {
                for (handle in tasks.keys.filter { it > 0 }) tasks.remove(handle)?.cancel()
            }
        }
        if (captureSyncJob?.isActive == true || metaRetryJob?.isActive == true) pendingCaptureSync = true
        deferredThumbs.addAll(thumbRetries.keys)
        thumbRetries.values.forEach { it.cancel() }
        thumbRetries.clear()
        thumbAttempts.clear()
        captureSyncJob?.cancel()
        metaRetryJob?.cancel()
        if (loadJob?.isActive == true) {
            interruptedListing = true
            ++loadGeneration
            loadJob?.cancel()
            loadingGuard.set(false)
            _isLoading.value = false
        }
    }

    private fun useAlbumSession(session: Int?) {
        captures.resetFor(session)
        if (albumSession == session) return
        stopAlbumWork()
        albumSession = session
        // Handles are not unique across reconnects. Never merge new metadata into
        // a previous body's list, even if an old request completes after reconnect.
        shownWire166=null
        rawList236.displayed=null
        _photoList.value = emptyList()
        setSelection166(emptySet())
        _downloadedHandles.value = emptySet()
        visibleThumbWindow = null
        deferredThumbs.clear()
        deferredHdThumbs.clear()
        hdThumbDone.clear()
        localHdThumbs.clear()
        metaRetryRound = 0
        interruptedListing = true
    }

    private fun openCameraAlbum() {
        val session = transferManager.albumUsbGeneration()
        useAlbumSession(session)
        val needsBase = interruptedListing || _photoList.value.isEmpty()
        if (needsBase || (session == null && pendingCaptureSync)) {
            if (transferManager.hasActiveSession()) {
                lastReady = true
                if (session == null) pendingCaptureSync = false
                loadPhotos(force = false, holdPages = true, silent = _photoList.value.isNotEmpty())
            } else {
                fetchPhotos(holdPages = true)
                return
            }
        }
        if (session != null && _activeAlbum.value == AlbumSource.CAMERA &&
            (pendingCaptureSync || usbPtpManager.previewActive || needsBase)) scheduleCaptureSync()
    }

    private fun queueUsbCapture(session: Int, handle: Int? = null) {
        useAlbumSession(session)
        captures.signal(session, handle)
        scheduleCaptureSync()
    }

    private fun catchUpUsb(session: Int) {
        captureSyncJob?.cancel()
        pendingCaptureSync = true
        captureSyncJob = viewModelScope.launch {
            delay(CAPTURE_SYNC_WINDOW_MS)
            // An ObjectAdded can race the very first listing. Publish its additions
            // *after* that list, so a late page cannot erase the newly captured file.
            loadJob?.join()
            val baseline = loadGeneration
            fun current() = albumVisible && _activeAlbum.value == AlbumSource.CAMERA &&
                session == transferManager.albumUsbGeneration() && baseline == loadGeneration &&
                remoteShootingManager.shootingState.value == ShootingState.IDLE
            if (!current()) return@launch
            var appended = false
            var reload = false
            try {
                val complete = captures.drain(session, ::current,
                    known = { _photoList.value.mapTo(hashSetOf()) { it.handle } },
                    list = { transferManager.captureHandles(session) },
                    fetch = { transferManager.fetchPhotoByHandle(it) },
                    append = { files ->
                        _photoList.value = (_photoList.value + files).distinctBy { it.handle }
                        appended = true
                    },
                    reloadEmpty = { reload = true },
                )
                if (!complete || !current()) return@launch
                pendingCaptureSync = false
                if (reload) loadPhotos(holdPages = true)
                else if (appended) refreshDownloadedHandles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Deferred USB album refresh failed")
            }
        }
    }


    // MainActivity uses hide/show, so a RESUMED fragment can still be offscreen.
    // The application-level TransferManager (not this UI) owns automatic downloads.
    fun setAlbumVisible(visible: Boolean) {
        if (albumVisible == visible) return
        albumVisible = visible
        deletionVisit166=if(visible)Any() else null
        if (!visible) {
            stopAlbumWork()
            return
        }
        if (_activeAlbum.value != AlbumSource.LOCAL) openCameraAlbum()
        if (!transferManager.isBulkTransferRunning()) drainDeferredThumbnails()
        visibleThumbWindow?.forEach { handle ->
            if (handle > 0) {
                if (!thumbnailCache.hasInMemory(handle)) requestThumbnail(handle)
                else {
                    publishThumbReady(handle)
                    upgradeThumbnailToHd(handle)
                }
            }
        }
        viewModelScope.launch { refreshDownloadedHandles() }
    }

    init {
        // F1：标记记录流驱动（打标/取消/指纹清理后自动广播到网格与「已标记」栏）
        viewModelScope.launch {
            photoMarkRepository.observeAll().collect { _markedRecords.value = it }
        }
        // 优化项 3：拍摄完成后自动同步相册，用户无需手动刷新
        viewModelScope.launch {
            remoteShootingManager.captureEvents.collect {
                val session = transferManager.albumUsbGeneration()
                if (session != null) queueUsbCapture(session) else scheduleCaptureSync()
            }
        }
        // v1.0.2 反馈：机身实体快门拍的照片相册不刷新——captureEvents 只覆盖 App 内
        // 遥控拍摄，机身拍照只会以 PTP ObjectAdded(0x4002) 事件上报（WiFi/USB 两条
        // 事件通道都在发，此前无人消费）。这里对齐 实时刷新机制：收到即排一次同步，
        // 连拍/间隔由 scheduleCaptureSync 的 800ms 合并窗口去抖，不会拉爆 PTP 通道。
        viewModelScope.launch {
            ptpSession.events.collect { event ->
                handleCameraEvent(event.eventCode, event.parameters)
            }
        }
        viewModelScope.launch {
            usbPtpManager.events.collect { event ->
                val session = transferManager.albumUsbGeneration() ?: return@collect
                when (event.eventCode) {
                    PtpConstants.EVENT_OBJECT_ADDED, PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM ->
                        queueUsbCapture(session, event.parameters.firstOrNull())
                    PtpConstants.EVENT_CAPTURE_COMPLETE, PtpConstants.EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM ->
                        queueUsbCapture(session)
                }
            }
        }
        // 拍摄任务（间隔/定时）结束后补一次挂起的同步
        viewModelScope.launch {
            remoteShootingManager.shootingState.collect { state ->
                if (state == ShootingState.IDLE && pendingCaptureSync) {
                    scheduleCaptureSync()
                }
            }
        }
        // 高清缩略图升级：下载原图后本地已生成高清缩略图（内存 + 磁盘都已回填），
        // 这里**只重绘、绝不再走 PTP**。旧实现转手调用 requestThumbnail(handle)，
        // 而该 handle 此时已在 _thumbnails 里 → 落到 upgradeThumbnailToHd → 向相机
        // 重取一次 0x90C4：每下载一张就白插队一次几百 KB 的传输，还会再发一次
        // 缩略图到达事件 → 被 LruCache 驱逐的格子又发请求，形成自激循环。
        // 这即是「网格批量下载时单张明显变慢」的主要放大器。
        viewModelScope.launch {
            transferManager.removedFromCard.collect { handles ->
                if (loadJob?.isActive == true && _activeAlbum.value != AlbumSource.LOCAL)
                    loadPhotos(force = true, silent = !_isLoading.value, holdPages = true)
                _photoList.value = _photoList.value.filterNot { it.handle in handles }
                hdThumbDone.removeAll(handles)
                localHdThumbs.removeAll(handles)
                setSelection166(_selectedHandles.value - handles)
            }
        }
        viewModelScope.launch {
            transferManager.thumbnailUpgrades.collect { handle ->
                pendingThumbs.remove(handle)?.cancel()
                pendingHdThumbs.remove(handle)?.cancel()
                localHdThumbs.add(handle)
                publishThumbReady(handle)
            }
        }
        // 原图批量传输期间让路：传输结束后把攒下的缩略图请求一次性补发。
        // 缓存能命中的项不受影响（让路只拦网络请求），网格不会因此变白。
        //
        // 同一处顺带把玻璃的负载也交出去（PRD §8.4 第 2 条 / AC-7）：传输是这套 UI 最挤的
        // 时候，采集与 CPU 模糊都在跟 PTP 抢同一份 CPU 与内存带宽。放在这里而不是去读
        // PtpSessionManager 的计数，是因为 UI 层本来就有"正在传输"的权威信号。
        viewModelScope.launch {
            transferManager.transferState.collect { state ->
                GlassBudget.transferring = state is TransferState.Downloading
                if (albumVisible && state !is TransferState.Downloading) drainDeferredThumbnails()
            }
        }
        // The worker can publish the next file immediately, without an Idle event.
        viewModelScope.launch {
            queue.collect { tasks ->
                val completed = tasks.filter { it.status == TransferTaskStatus.COMPLETED }
                if (albumVisible && completed.isNotEmpty()) {
                    val files = _photoList.value.associateBy { it.handle }
                    val done = completed.filter { files[it.file.handle]?.fileName == it.file.fileName }
                    _downloadedHandles.update { it + done.map { task -> task.file.handle } }
                }
            }
        }
        // F2 + F1 批量收尾：下载状态变化时刷新已下载集合；
        // 队列排空（Idle）且存在「已标记」栏发起的批量任务时，检查并弹「清除标记」确认
        viewModelScope.launch {
            transferManager.transferState.collect { state ->
                if (state is TransferState.Idle) {
                    if (albumVisible || pendingClearCandidates.isNotEmpty()) refreshDownloadedHandles()
                    val pending = pendingClearCandidates
                    if (pending.isNotEmpty()) {
                        pendingClearCandidates = emptySet()
                        val downloaded = _downloadedHandles.value.intersect(pending)
                        if (downloaded.isNotEmpty()) _clearMarksPrompt.emit(downloaded.size)
                    }
                }
            }
        }
    }

    /** 查询当前相机列表中已成功下载过的 handle 子集（传输历史批量查询 + 本地媒体对账） */
    private suspend fun refreshDownloadedHandles(forceReconcile: Boolean = false) {
        val handles = _photoList.value.map { it.handle }.filter { it > 0 }
        if (handles.isEmpty()) {
            _downloadedHandles.value = emptySet()
            return
        }
        val fromHistory = transferManager.queryDownloadedHandles(handles)
        _downloadedHandles.value = reconcileWithLocalMedia(fromHistory, forceReconcile)
    }

    /**
     * 「已下载」状态自愈（v1.3.0，需求 3）。
     *
     * 传输历史只记录"下载成功过"，不感知本地文件后来是否被删除：
     * - App 内删除（本地照片页删除）→ 已即时触发本方法；
     * - App 外删除（系统相册 / 文件管理器）→ 靠这里与媒体库对账兜住。
     *
     * 做法：拿本地 /N-Link 目录下的真实文件（文件名 + 大小）与传输记录比对，
     * 对不上的记录连同 transfer_history 一起回收 → 相机照片页角标消失、
     * 「未下载」筛选下重新出现、剩余进度计数回升。
     *
     * 无媒体权限时不做对账（避免把"读不到"误判成"已删除"），只保留 App 内删除那条路径。
     * 非强制调用时带 5 秒冷却，避免每次静默同步都扫一遍媒体库。
     */
    private suspend fun reconcileWithLocalMedia(
        downloaded: Set<Int>,
        force: Boolean = false
    ): Set<Int> {
        if (downloaded.isEmpty() || !hasMediaPermission()) return downloaded
        val now = System.currentTimeMillis()
        if (!force && now - lastReconcileAt < RECONCILE_COOLDOWN_MS) return downloaded
        lastReconcileAt = now
        return runCatching {
            val localKeys = withContext(Dispatchers.IO) {
                queryLocalMedia().map { it.fileName to it.size }.toSet()
            }
            val records = transferManager.completedTransferRecords()
                .filter { it.fileHandle in downloaded }
            if (records.isEmpty()) return@runCatching downloaded
            val gone = records.filterNot { (it.fileName to it.fileSize) in localKeys }
            if (gone.isEmpty()) return@runCatching downloaded
            transferManager.forgetDownloads(gone.map { it.fileHandle })
            Timber.tag(TAG).i("Reconciled ${gone.size} downloaded photos: local file gone")
            downloaded - gone.map { it.fileHandle }.toSet()
        }.getOrElse {
            Timber.tag(TAG).w(it, "Reconcile downloaded state failed")
            downloaded
        }
    }

    /** UI 层订阅：批量下载完成后弹「是否清除这些标记」（载荷 = 可清除张数，0 不弹） */
    val clearMarksPrompt: Flow<Int> = _clearMarksPrompt

    // 注：TransferManager 由 ConnectionManager 以应用级 scope 启动（支撑后台自动下载）

    /**
     * 获取相机照片列表
     * @param force 透传给 [loadPhotos]，手动刷新时为 true
     * @param holdPages 透传给 [loadPhotos]，下拉刷新/手动刷新置 true（防跳底）
     */
    fun fetchPhotos(force: Boolean = false, holdPages: Boolean = false) {
        // AP 直连场景：AP 会话在线/建立中都只等 AP，绝不触发旧链路自动重连
        // （相机唯一 PTP/IP 客户端槽归 AP 会话，旧链路一动就会把活会话踢下线）。
        if (apConnection.engaged) {
            if (apConnection.isConnected()) {
                loadPhotos(force, holdPages = holdPages)
                return
            }
            if (!force) _message.value = "正在建立 AP 通道..."
            viewModelScope.launch {
                val ok = withTimeoutOrNull(15_000L) {
                    while (!apConnection.isConnected()) {
                        when (apConnection.state.value) {
                            is com.camerakit.api.CameraState.Failed,
                            is com.camerakit.api.CameraState.Disconnected -> return@withTimeoutOrNull false
                            else -> Unit
                        }
                        delay(200)
                    }
                    true
                }
                if (ok == true) {
                    loadPhotos(force, holdPages = holdPages)
                } else {
                    _isLoading.value = false
                    _message.value = "AP 连接未就绪，请返回连接页重新连接相机"
                }
            }
            return
        }
        if (!transferManager.hasActiveSession()) {
            val usbConnected = usbPtpManager.isConnected()
            if (usbConnected) {
                if (!force) _message.value = "正在建立 USB 通道..."
                viewModelScope.launch {
                    val connected = usbPtpManager.isConnected()
                    if (connected) {
                        loadPhotos(force, holdPages = holdPages)
                    } else {
                        _isLoading.value = false
                        _message.value = "USB 连接尚未就绪，请稍后重试"
                    }
                }
                return
            }
            // USB 设备已插入但会话仍在建立（CONNECTING/权限请求中）时，等待会话就绪，不要误走 WiFi
            if (usbPtpManager.usbState.value == UsbConnectionState.CONNECTING ||
                usbPtpManager.usbState.value == UsbConnectionState.REQUESTING_PERMISSION
            ) {
                _message.value = "正在建立 USB 通道..."
                viewModelScope.launch {
                    val connected = withTimeoutOrNull(15000L) {
                        while (!usbPtpManager.isConnected()) delay(200)
                        true
                    } ?: false
                    if (connected) {
                        loadPhotos(force, holdPages = holdPages)
                    } else {
                        _isLoading.value = false
                        _message.value = "USB 连接尚未就绪，请检查相机 USB 模式（PTP）"
                    }
                }
                return
            }
            if (!force) _message.value = "正在建立 WiFi 通道..."
            connectionManager.requestWifiReconnect()
            viewModelScope.launch {
                val connected = usbPtpManager.isConnected() || connectionManager.awaitPtpSession()
                if (connected) {
                    loadPhotos(force, holdPages = holdPages)
                } else {
                    _isLoading.value = false
                    _message.value = "WiFi 通道未就绪，请先在连接页完成配对"
                }
            }
            return
        }
        loadPhotos(force, holdPages = holdPages)
    }

    /**
     * @param force 为 true 时无条件打断进行中的加载并重新开始（手动刷新走此路径）；
     *              为 false 时若已有加载在途则直接返回，避免自动刷新与手动刷新叠加。
     * @param silent 为 true 时为后台静默刷新（优化项 3 拍摄后自动同步专用）：
     *               不翻转 [_isLoading]（否则会闪全屏进度条、下拉刷新圈），
     *               不清空已勾选的待下载项，也不覆盖用户当前看到的提示文案。
     * @param holdPages 为 true 时不在分页途中逐页发射，仅在全量拉取完成、[_isLoading]
     *               复位之后一次性写入列表：旧版刷新途中会把「handle 原始序」的中间分页
     *               直接推给网格（与刷新前的倒序展示几乎完全逆序），视口被 DiffUtil
     *               锚点拖到底部、排序完成后再弹回顶部。手动刷新与首连自动加载均启用。
     *               **v2.5 FR-03 起**：`v25_album_incr` 打开时这条退让不再必要 —— 途中发射的是
     *               「累积 + 按当前排序排好」的前缀（[AlbumPageAccumulator]），顺序与最终列表
     *               同构，只往尾部补；闸门关掉即回到上面这段老行为（含首屏等全量的代价）。
     */
    private fun loadPhotos(
        force: Boolean = false,
        silent: Boolean = false,
        holdPages: Boolean = false
    ) {
        if (!albumVisible) {
            pendingCaptureSync = true
            return
        }
        if (_activeAlbum.value == AlbumSource.LOCAL) return
        val usbSession = transferManager.albumUsbGeneration()
        useAlbumSession(usbSession)
        if (!force && !loadingGuard.compareAndSet(false, true)) {
            Timber.tag(TAG).d("Photo loading already in progress, skip")
            return
        }
        loadingGuard.set(true)
        completeWire47=null
        val listing=transferManager.deletionWire47()
        val rawStart236=transferManager.rawVisit236()?.takeIf { it.wire==listing }
        // Retained rows keep the previous visit until the new full listing commits.
        if (_photoList.value.isEmpty()) rawList236.displayed=rawStart236
        val generation = ++loadGeneration
        loadJob?.cancel()
        if (usbSession != null && pendingCaptureSync && captureSyncJob?.isActive == true) {
            // A user refresh supersedes a pass that might already have taken a snapshot.
            catchUpUsb(usbSession)
        }
        interruptedListing = false
        fun validListing() = generation == loadGeneration && usbSession == transferManager.albumUsbGeneration()
        if (!silent) {
            setSelection166(emptySet())
            _cameraObjectCount.value = 0
            _isLoading.value = true
        }
        loadJob = viewModelScope.launch {
            var fetched: List<CameraFile> = emptyList()
            var fetchedViaHoldPages = false
            try {
                // 媒体列表按 limit=18 分页，每页完成后立即刷新网格，
                // 避免照片多时等待整份列表返回才看到内容。
                // 先按实际时间显示已读页，不用等全卡元数据返回。
                //
                // 失败兜底（转圈修复的 UI 侧闭环）：
                // 1. 总体硬顶 60s——超时保留旧列表、复位加载态、给出可操作提示；
                // 2. 「整体失败」（通道在线、句柄有货却一条元数据都读不到）静默重试一次，
                //    覆盖插拔瞬间/相机刚唤醒的瞬时抖动，仍失败才以失败文案示人；
                // 3. 部分失败保留已读到的文件并提示缺口，不再静默吞掉。
                var fetch: TransferManager.PhotoListFetch? = null
                for (attempt in 0 until 2) {
                    // FR-03：holdPages 当年是"干脆一页都不发射"，代价是首屏得等全量拉完。
                    // 现在改成发射「累积 + 已排序」的前缀：顺序与最终列表同构，后到的页只往尾部补，
                    // 不会再出现 v1.0.2 那种「中间页与倒序展示几乎完全逆序、视口被拖到底再弹回」。
                    // 用旧列表起积，是为了刷新时第一帧也不会把满屏缩成 18 张。
                    val progressive = !silent && (_photoList.value.isEmpty() || UiFlags.albumIncrementalEnabled(context))
                    val accumulator = AlbumPageAccumulator().apply {
                        if (listing!=null && listing==shownWire166) addAll(_photoList.value)
                    }
                    var lastEmitAt = 0L
                    fetch = withTimeoutOrNull(LOAD_HARD_DEADLINE_MS) {
                        transferManager.fetchPhotoListDetailed(
                            onCount = { if (!silent && coroutineContext.isActive && validListing()) _cameraObjectCount.value = it },
                            onPage = when {
                                progressive -> ({ page: List<CameraFile> ->
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (coroutineContext.isActive && validListing() && (lastEmitAt == 0L || now - lastEmitAt >= PROGRESSIVE_EMIT_MIN_MS)) {
                                        accumulator.addAll(page)
                                        lastEmitAt = now
                                        shownWire166=listing
                                        _photoList.value = accumulator.snapshot(_sort.value)
                                    }
                                })
                                holdPages -> null
                                else -> ({ page: List<CameraFile> -> if (coroutineContext.isActive && validListing() && page.isNotEmpty()) { shownWire166=listing; _photoList.value = page } })
                            }
                        )
                    } ?: run {
                        if (!silent) _message.value = "相册加载超时，请检查连接后下拉重试"
                        null
                    }
                    if (fetch == null || !fetch.totalFailure || fetch.staAccessLocked) break
                    if (attempt == 0) delay(800)
                }
                coroutineContext.ensureActive()
                if (!validListing()) return@launch
                val outcome = fetch ?: return@launch
                if(outcome.completeForSelection47() && listing==transferManager.deletionWire47())completeWire47=listing
                val result = outcome.files
                fetched = result
                fetchedViaHoldPages = holdPages
                if (!holdPages && result.isNotEmpty()) { shownWire166=listing; _photoList.value = result }
                if (!silent) {
                    // 静默刷新不能清勾选：用户可能正勾着一批待下载项在连拍，
                    // 且 handle 是稳定的（新照片只会拿到新 handle），保留勾选是安全的。
                    // Preserve selections made while later pages were still arriving.
                    _message.value = when {
                        // 存储层就报了不可用（0x2013）：指引必须是「查卡」，
                        // 不是那句害人的「下拉重试」—— 规范里这个码不表示繁忙，
                        // 再刷一百次机身也不会把存储变回来（专项 v1 §8.3）。
                        outcome.storeUnavailable ->
                            "相机报告存储不可用：请检查存储卡是否在位、机身是否已弹出或切换卡槽" +
                                "（双卡机身确认当前选中的卡里确实有卡）。这个状态重试无效，处理后下拉刷新"
                        // STA（「连接到电脑」）下机身锁住了相册读取，私有直读也不通：
                        // 重试与查卡都没用，只有换连接方式有用。
                        outcome.staAccessLocked ->
                            "相机处于「连接到电脑」模式，机身禁止本机读取相册（${outcome.totalHandles} 个文件）。" +
                                "请改用热点直连或 USB 浏览相册"
                        outcome.totalFailure ->
                            // 熔断过的场景里「请下拉重试」是最没用的一句指引：相机是在**拒绝**
                            // 读元数据（0x200F），再点一次只会再拒一整页。先排机身状态。
                            // 按 code 分档文案需要把响应码从 transport 一路带上来，
                            // 那会动到下载/监看共用的那条通道接口，本轮刻意不做（专项 v1 §6.3）。
                            if (outcome.breakerTripped)
                                "相机拒绝提供照片信息（${outcome.totalHandles} 个文件）。请检查：存储卡是否插好、" +
                                    "机身是否正在写卡或处于回放/拍摄占用、USB 模式是否为 MTP/PTP；处理后下拉刷新"
                            else
                                "相册加载失败（${outcome.totalHandles} 个文件元数据不可读），正在自动重试…"
                        result.isEmpty() && _photoList.value.isNotEmpty() -> "暂未读到照片，保留上次列表，可下拉重试"
                        outcome.nothingDisplayable -> "未发现可展示的照片或视频"
                        result.isEmpty() -> "存储卡为空或未连接"
                        outcome.partialFailure ->
                            "共 ${result.size} 个文件，${outcome.failedInfoCount} 个读取失败，可下拉重试"
                        else -> "共 ${result.size} 个文件"
                    }
                }
                // 专项 v1 §3.4：整体失败后排一次自动重拉。旧行为是两轮跑完就躺着，
                // 恢复只能靠 cameraReady 上升沿（连接没断、只是相机拒读时它根本不会出现）
                // 或用户下拉 —— 那正是「必须下拉重试」的直接来源。
                if (outcome.totalFailure && !outcome.staAccessLocked && !silent) scheduleMetaRetry()
                if (result.isNotEmpty()) {
                    metaRetryRound = 0
                    metaRetryJob?.cancel()
                }
                if (result.isNotEmpty()) {
                    // F1 失效自愈：全量列表到手后做指纹校验，清理机内已删除/换卡失效的标记。
                    // 仅在非空列表时校验——空列表可能是抓取失败，此时清理会把全部标记误删。
                    runCatching { photoMarkRepository.reconcile(result) }
                        .onFailure { Timber.tag(TAG).w(it, "Photo mark reconcile failed") }
                    refreshDownloadedHandles()
                }
            } finally {
                if (generation == loadGeneration) {
                    if (coroutineContext.isActive && validListing() && fetchedViaHoldPages && fetched.isNotEmpty()) {
                        if (_activeAlbum.value!=AlbumSource.LOCAL && !CardDeletion.stable164(
                                _selectedHandles.value,_photoList.value,fetched,rawPairOn))
                            setSelection166(emptySet())
                        shownWire166=listing
                        _photoList.value=fetched
                    }
                    rawList236.displayed=rawStart236?.takeIf { coroutineContext.isActive && validListing() &&
                        completeWire47==it.wire && fetched.isNotEmpty() && _photoList.value==fetched }
                    if (!silent) _isLoading.value = false
                    loadingGuard.set(false)
                }
            }
        }
    }

    /**
     * 元数据整体失败后的自动重拉链（专项 v1 §3.4）。
     *
     * 三档有界（5s / 15s / 60s），跑完就停手等用户操作，理由有两条：
     * - 相机若是在拒读（0x200F），无限重试只是重演 3007 次 `data_fail` 那次事故；
     * - 60s 之后还不行，问题多半在机身状态或存储卡，不在"再试一次"这一侧。
     *
     * 计数只在**用户主动刷新**和**拉到货**时清零（见 [refreshActiveAlbum] 与 loadPhotos），
     * 其他触发点（切标签、拍摄同步）不清零——否则一轮自动重拉会把自己的预算重置，
     * 变成没有出口的循环。
     */
    private fun scheduleMetaRetry() {
        val delays = META_RETRY_DELAYS_MS
        if (metaRetryRound >= delays.size) {
            Timber.tag(TAG).w(
                "Album metadata still unreadable after ${delays.size} auto retries; " +
                    "waiting for manual refresh"
            )
            return
        }
        val wait = delays[metaRetryRound]
        metaRetryRound++
        metaRetryJob?.cancel()
        metaRetryJob = viewModelScope.launch {
            delay(wait)
            // 会话没了就不打：这条链只治「通道在线、相机拒读元数据」这一类失败
            if (!transferManager.hasActiveSession()) return@launch
            if (_photoList.value.isNotEmpty()) return@launch   // 已拉到货，链自然终止
            Timber.tag(TAG).i("Album metadata auto retry round $metaRetryRound after ${wait}ms")
            loadPhotos(force = true)
        }
    }

    /**
     * 拍摄完成后排一次相册同步（优化项 3）。
     *
     * 合并语义：窗口内再次出片会取消上一个未执行的任务并重排，
     * 因此连拍/间隔拍摄期间一次都不拉，一串拍完（间隔 > [CAPTURE_SYNC_WINDOW_MS]）才刷新。
     *
     * 不满足条件时只置 [pendingCaptureSync] 脏标记、不拉取：
     * - 用户在看本地相册 / 已标记栏：切回相机相册时补（见 [setAlbum]）；
     * - PTP 会话未就绪：不在这里触发重连——重连是有副作用的重动作，
     *   交给连接页和手动刷新；等会话就绪后由 [onCameraReadyChanged] 兜底补拉。
     */
    private fun scheduleCaptureSync() {
        if (!albumVisible || _activeAlbum.value != AlbumSource.CAMERA) {
            pendingCaptureSync = true
            Timber.tag(TAG).d("Capture sync deferred: not on camera album")
            return
        }
        if (!transferManager.hasActiveSession()) {
            pendingCaptureSync = true
            Timber.tag(TAG).d("Capture sync deferred: no active PTP session")
            return
        }
        // 拍摄进行中不拉列表：间隔/定时拍摄期间每次出片都触发同步会与下一张的
        // AF+快门抢占 PTP 通道（表现为间隔拍摄被拖慢甚至超时失败）。
        // 挂起为脏标记，拍摄结束（状态回到 IDLE）后统一补一次。
        val shooting = remoteShootingManager.shootingState.value
        if (shooting == ShootingState.INTERVAL_SHOOTING || shooting == ShootingState.TIMER_COUNTDOWN) {
            pendingCaptureSync = true
            Timber.tag(TAG).d("Capture sync deferred: shooting in progress ($shooting)")
            return
        }
        val usbSession = transferManager.albumUsbGeneration()
        if (usbSession != null) {
            catchUpUsb(usbSession)
            return
        }
        pendingCaptureSync = false
        captureSyncJob?.cancel()
        captureSyncJob = viewModelScope.launch {
            delay(CAPTURE_SYNC_WINDOW_MS)
            if (_activeAlbum.value != AlbumSource.CAMERA || !transferManager.hasActiveSession()) {
                pendingCaptureSync = true
                return@launch
            }
            Timber.tag(TAG).i("Auto syncing album after capture")
            // holdPages：全程保持旧列表可见、结束时一次性提交排序结果——
            // v1.0.2 反馈"拍摄后自动刷新滚到最底部"的根因即静默刷新的逐页
            // 中间发射与当前倒序展示几乎完全逆序，DiffUtil 把视口拖到底部
            loadPhotos(force = false, silent = true, holdPages = true)
        }
    }

    /**
     * 相机事件总入口（v1.3.0 需求 5）。
     *
     * 分两条路：
     * - **尼康私有 `0xC101 ObjectAddedInSDRAM`**：事件自带新对象句柄 → 只抓这一张，
     *   增量插入（真正的「拍一张、立刻出现一张」）；
     * - **标准 `0x4002` 与完成信号 `0x400D`/`0xC102`**：保留原有 800ms 去抖 + 全量同步，
     *   作为"事件缺失/无句柄"时的兜底，保证不倒退、不漏片。
     */
    private fun handleCameraEvent(eventCode: Int, parameters: List<Int>) {
        when (eventCode) {
            PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM ->
                onNikonObjectAdded(parameters.firstOrNull() ?: 0)

            PtpConstants.EVENT_OBJECT_ADDED -> {
                if (usbPtpManager.previewActive) onNikonObjectAdded(parameters.firstOrNull() ?: 0)
                scheduleCaptureSync()
            }
            PtpConstants.EVENT_CAPTURE_COMPLETE,
            PtpConstants.EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM ->
                scheduleCaptureSync()

            else -> Unit
        }
    }

    /**
     * 尼康 `0xC101 ObjectAddedInSDRAM`：逐张增量插入（需求 5 主路径）。
     *
     * 与全量同步的分工：
     * - 句柄有效 → 只取该张 ObjectInfo 插入；抓取失败/无句柄 → 退回 [scheduleCaptureSync]；
     * - 与标准 `0x4002` 可能重复上报 → 用"列表已含该 handle" + 在途集合双重去重；
     * - 不在相机标签页时只置脏标记（与全量同步同一套语义，避免后台频繁拉流）。
     */
    private fun onNikonObjectAdded(handle: Int) {
        if (handle <= 0 || handle == PtpConstants.NIKON_EVENT_HANDLE_NONE) {
            // NEF+RAW 等双拍场景事件不带句柄 → 只能全量同步补齐
            scheduleCaptureSync()
            return
        }
        if (!albumVisible || _activeAlbum.value != AlbumSource.CAMERA) {
            pendingCaptureSync = true
            return
        }
        if (!transferManager.hasActiveSession()) {
            pendingCaptureSync = true
            return
        }
        if (_photoList.value.any { it.handle == handle }) return
        if (!inFlightNewHandles.add(handle)) return
        viewModelScope.launch {
            try {
                val file = transferManager.fetchPhotoByHandle(handle)
                if (file == null) {
                    // 取不到（目录对象/不支持格式/链路抖动）→ 交给全量同步兜底
                    scheduleCaptureSync()
                    return@launch
                }
                if (_photoList.value.any { it.handle == handle }) return@launch
                // 增量插入：排序管线（filteredPhotos → sortCameraFiles）会自动放到正确位置，
                // 不做任何整表重拉，因此不会打断滚动位置或引起列表闪烁
                _photoList.value = _photoList.value + file
                Timber.tag(TAG).i("Incremental add after capture: ${file.fileName} (handle=$handle)")
            } finally {
                inFlightNewHandles.remove(handle)
            }
        }
    }

    /**
     * 相机连接就绪状态变化时由 UI 层回调。
     * 只在「未就绪 → 就绪」的上升沿触发一次加载：
     * 既避免 FULLY_CONNECTED 期间持续重刷，也避免切 Tab 回来时无谓重载（AC-4）。
     */
    fun onCameraReadyChanged(ready: Boolean) {
        val rising = ready && !lastReady
        lastReady = ready
        if (!ready && _activeAlbum.value != AlbumSource.LOCAL) setSelection166(emptySet())
        if (!rising) return
        if (!albumVisible || _activeAlbum.value != AlbumSource.CAMERA) {
            pendingCaptureSync = true
            return
        }
        _message.value = "相机已连接，正在加载相册…"
        // 这次全量加载已包含所有新照片，清掉此前累积的补拉脏标记
        if (transferManager.albumUsbGeneration() == null) pendingCaptureSync = false
        // holdPages：首次就绪加载同样一次性提交排序结果——逐页中间发射是「handle 原始序」
        // （≈拍摄时间正序），与倒序展示几乎完全逆序，DiffUtil 会把视口拖到底再弹回，
        // 表现为「刚进相册页来回滚动/滚到最底」（2026-09-07 反馈）
        loadPhotos(force = true, holdPages = true)
        if (transferManager.albumUsbGeneration() != null && pendingCaptureSync) scheduleCaptureSync()
    }

    /**
     * 切换相册标签：相机照片 / 本地照片 / 已标记（F1）。
     */
    fun setAlbum(source: AlbumSource) {
        if (_activeAlbum.value == source) return
        stopAlbumWork()
        _activeAlbum.value = source
        setSelection166(emptySet())
        _message.value = ""
        // 切源 = 换一批 handle：旧「可见窗口」作废（见 visibleThumbWindow 说明）
        visibleThumbWindow = null
        when (source) {
            AlbumSource.LOCAL -> if (_localPhotos.value.isEmpty()) fetchLocalPhotos()
            AlbumSource.MARKED -> {
                // 首次进入标记栏时刷新一次已下载判定，保证「跳过已下载」开关立即生效；
                // 强制对账一次（不受冷却限制），用户在系统相册删过照片也能立刻反映
                viewModelScope.launch { refreshDownloadedHandles(forceReconcile = true) }
            }
            // 优化项 3：拍摄时若不在本页而留下了补拉标记，切回来时立刻补上
            AlbumSource.CAMERA -> {
                // 切进相机照片页同样强制对账：外部删除的照片在这里应当已是「未下载」
                viewModelScope.launch { refreshDownloadedHandles(forceReconcile = true) }
                if (albumVisible) openCameraAlbum()
            }
        }
    }

    /**
     * 下拉刷新 / 右上角刷新：按当前标签重新拉取对应列表。
     * 「已标记」源的数据源于相机列表，刷新即重拉相机（顺带完成标记指纹校验）。
     */
    fun refreshActiveAlbum() {
        // 用户主动刷新 = 显式要求再给一轮完整预算：把自动重拉的档数清零。
        // 其他触发点（切标签、拍摄同步）不清，否则一轮重拉会把自己的预算重置。
        metaRetryRound = 0
        when (_activeAlbum.value) {
            AlbumSource.LOCAL -> fetchLocalPhotos()
            // 手动刷新永远打断进行中的自动加载，保证用户主动操作必有响应；
            // holdPages：刷新全程保持旧列表可见，最终一次性提交排序结果（防跳底）
            else -> fetchPhotos(force = true, holdPages = true)
        }
    }

    /**
     * 从系统媒体库列出本地照片和视频，保留所在目录供来源筛选。
     */
    fun fetchLocalPhotos(preserveSelection: Boolean = false) {
        if (!hasMediaPermission()) {
            _message.value = "未授予照片访问权限，无法显示本地照片"
            return
        }
        _isLoading.value = true
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { queryLocalMedia() }
            _localPhotos.value = items
            if (!preserveSelection) setSelection166(emptySet())
            _isLoading.value = false
            _message.value = if (items.isEmpty()) "手机中没有可访问的照片" else "本地共 ${items.size} 个文件"
        }
    }

    private fun queryLocalMedia(): List<CameraFile> {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            // 拍摄时间：DATE_TAKEN 由系统在索引时从 EXIF 的 DateTimeOriginal 提取（毫秒），
            // 拿不到时回退 DATE_MODIFIED（秒）。逐个用 ExifInterface 打开文件读原始 EXIF
            // 会退化成 O(n) 次 IO，这里直接用索引列，性能上是 O(1)。
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR " +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val items = mutableListOf<CameraFile>()
        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val folderIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
            // DATE_TAKEN 不是 Files 表的保证列，用 getColumnIndex（返回 -1）而非 ...OrThrow
            val takenIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
            val modifiedIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIndex)
                val name = cursor.getString(nameIndex).orEmpty()
                val mime = cursor.getString(mimeIndex).orEmpty()
                val size = cursor.getLong(sizeIndex)
                val handle = (-id).toInt()
                items += CameraFile(
                    handle = handle,
                    fileName = name,
                    size = size,
                    formatCode = 0,
                    storageId = id.toInt(),
                    format = classifyLocalFormat(name, mime),
                    captureTimeMillis = resolveLocalCaptureTime(cursor, takenIndex, modifiedIndex),
                    localFolder = cursor.getString(folderIndex)?.trimEnd('/'),
                )
            }
        }
        return items
    }

    /**
     * 解析本地文件的拍摄时间：优先 DATE_TAKEN（系统从 EXIF 提取），缺失回退 DATE_MODIFIED。
     *
     * 注意两者量纲不同：DATE_TAKEN 是**毫秒**，DATE_MODIFIED 是**秒**，回退时需 ×1000。
     * 两者都取不到（列不存在或值为 0）时返回 null，由排序逻辑统一兜底到列表末尾。
     */
    private fun resolveLocalCaptureTime(
        cursor: android.database.Cursor,
        takenIndex: Int,
        modifiedIndex: Int
    ): Long? {
        val taken = if (takenIndex >= 0) cursor.getLong(takenIndex) else 0L
        if (taken > 0) return taken
        val modified = if (modifiedIndex >= 0) cursor.getLong(modifiedIndex) else 0L
        return if (modified > 0) modified * 1000L else null
    }

    private fun classifyLocalFormat(name: String, mime: String): CameraFileFormat {
        val upper = name.uppercase()
        return when {
            mime.startsWith("video/") || upper.endsWith(".MOV") ||
                upper.endsWith(".MP4") || upper.endsWith(".AVI") -> CameraFileFormat.VIDEO
            upper.endsWith(".NEF") || upper.endsWith(".NRW") ||
                upper.endsWith(".ARW") || upper.endsWith(".CR2") ||
                upper.endsWith(".DNG") || upper.endsWith(".CR3") || upper.endsWith(".RAF") ||
                upper.endsWith(".ORF") || upper.endsWith(".RW2") -> CameraFileFormat.RAW
            mime.startsWith("image/") || upper.endsWith(".JPG") ||
                upper.endsWith(".JPEG") || upper.endsWith(".PNG") -> CameraFileFormat.JPEG
            else -> CameraFileFormat.OTHER
        }
    }

    private suspend fun loadLocalThumbnailSuspend(handle: Int) {
        if (thumbnailCache.fromMemory(handle) != null) return
        // 网格档解码：本地缩略图只服务网格（预览走系统相册），按格子实际像素解码
        val bitmap = thumbnailCache.get(handle, thumbnailCache.tileMaxEdgePx) ?: withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(
                    localContentUri(handle),
                    Size(512, 512),
                    null
                )
            }.getOrNull()
        }
        if (bitmap != null) {
            // 本地缩略图同时落盘：进程重启后二次打开直接读盘秒出，
            // 不必再逐张走 MediaStore 解码
            thumbnailCache.putBitmap(handle, bitmap, persist = true)
            publishThumbReady(handle)
        }
    }

    /** 本地照片的 MediaStore content URI */
    fun localContentUri(handle: Int): Uri {
        return Uri.withAppendedPath(
            MediaStore.Files.getContentUri("external"),
            (-handle).toString()
        )
    }

    fun selectedLocalUris(): List<Uri> {
        return _localPhotos.value
            .filter { it.handle in _selectedHandles.value }
            .map { localContentUri(it.handle) }
    }

    private fun hasMediaPermission():Boolean=LocalMediaAccess.canList(context)

    private fun deleteLocalSelected(files: List<CameraFile>) {
        viewModelScope.launch(Dispatchers.IO) {
            val deletedHandles = mutableSetOf<Int>()
            try {
                transferManager.rawExclusive47 {
                    files.forEach { file ->
                        runCatching {
                            context.contentResolver.delete(localContentUri(file.handle),
                                "_display_name=? AND _size=?",arrayOf(file.fileName,file.size.toString()))
                        }.onSuccess { count ->
                            if(count==1)deletedHandles.add(file.handle)
                        }
                    }
                }
            }catch(e:IllegalStateException){_message.value=e.message?:"正在下载或删除";return@launch}
            val deleted=deletedHandles.size
            _localPhotos.value = _localPhotos.value.filterNot { it.handle in deletedHandles }
            hdThumbDone.removeAll(deletedHandles)
            setSelection166(emptySet())
            _message.value = if (deleted > 0) "已删除 $deleted 个本地文件" else "删除失败，请检查文件权限"
            // v1.3.0（需求 3）：本地文件没了 → 相机照片页的「已下载」状态必须同步恢复为未下载
            // （角标消失、「未下载」筛选下重新出现、剩余进度回升）。强制对账一次，不受冷却限制。
            if (deleted > 0) refreshDownloadedHandles(forceReconcile = true)
        }
    }

    // The owner must be registered before the first suspension. Removing by
    // identity keeps a late cancellation from untracking a newer visit's tile.
    private fun launchTile(handle: Int, tasks: MutableMap<Int, Job>, load: suspend () -> Unit) {
        if (handle in tasks) return
        val task = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                load()
            } finally {
                if (tasks[handle] === coroutineContext[Job]) {
                    tasks.remove(handle)
                    if (pendingThumbs.isEmpty() && deferredHdThumbs.isNotEmpty() &&
                        !transferManager.isBulkTransferRunning()) drainDeferredHdThumbs()
                }
            }
        }
        tasks[handle] = task
        task.start()
    }

    /**
     * 缩略图请求（渐进式：缓存 → 小图秒出 → 后台升高清）。
     *
     * 旧实现只走「高清优先」，单张数百 KB 且并发窗口仅 3，首屏必然长时间转圈。
     * 现在分两段：
     *   1. 缓存命中直接返回；未命中先取 0x100A 小图（几 KB）立刻填满网格，消除转圈
     *   2. 后台再用 0x90C4 高清覆盖同一缓存键并通知重绘
     * **最终展示的仍是高清预览，画质不降低**，只是把等待从阻塞改为后台替换。
     */
    fun requestThumbnail(handle: Int) {
        if (!albumVisible && handle > 0) return
        val usbSession = transferManager.albumUsbGeneration()
        launchTile(handle, pendingThumbs) {
            thumbSemaphore.withPermit {
                if (visibleThumbWindow?.contains(handle) == false) return@withPermit
                if (handle < 0) {
                    loadLocalThumbnailSuspend(handle)
                    return@withPermit
                }
                val mem = thumbnailCache.fromMemory(handle)
                var bitmap = mem?.takeIf { maxOf(it.width, it.height) >= tileEdge }
                    ?: thumbnailCache.get(handle, tileEdge)
                if (visibleThumbWindow?.contains(handle) == false) return@withPermit
                if (bitmap == null) {
                    // 让路：原图批量传输期间不占用串行命令通道发缩略图，
                    // 传输结束由 drainDeferredThumbnails 整批补发
                    if (!albumVisible || transferManager.isBulkTransferRunning()) {
                        deferredThumbs.add(handle)
                        return@withPermit
                    }
                    // 第一段：小图秒出
                    if (usbSession != transferManager.albumUsbGeneration()) return@withPermit
                    val bytes = transferManager.fetchThumbnailFast(handle)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (usbSession != transferManager.albumUsbGeneration()) return@withPermit
                    bitmap = bytes?.let { thumbnailCache.putBytes(handle, it) }
                    if (bitmap == null && usbSession != null) retryVisibleThumbnail(handle, usbSession)
                }
                if (bitmap != null && usbSession == transferManager.albumUsbGeneration()) {
                    thumbAttempts.remove(handle)
                    thumbRetries.remove(handle)?.cancel()
                    publishThumbReady(handle)
                    // 第二段：后台升高清（不阻塞本通道）
                    upgradeThumbnailToHd(handle)
                }
            }
        }
    }

    /**
     * 后台把某张缩略图升级为高清预览（0x90C4）。
     * 失败静默——网格继续显示已到位的小图，不影响可用性。
     *
     * 两种情况直接跳过：① 本地已有由原图生成的 1024 高清缩略图，向相机重取一次
     * 0x90C4 纯属倒退（它只有几百 KB 的机身预览，还占一条串行命令通道）；
     * ② 原图批量传输在跑，让路到传输结束后补发。
     */
    private fun upgradeThumbnailToHd(handle: Int) {
        if (handle < 0 || handle in localHdThumbs || handle in hdThumbDone ||
            visibleThumbWindow?.contains(handle) == false) return
        if (!albumVisible || transferManager.isBulkTransferRunning()) {
            deferredHdThumbs.add(handle)
            return
        }
        // 相册性能修复：首屏填充期 HD 升级给小图让路。0x100A 小图与 0x90C4 高清
        // 共用机身唯一的串行 PTP 命令通道——首屏 30 个格子各自触发升级时，
        // 数百 KB 的 0x90C4 会插在后续格子的几 KB 小图前面，网格转圈期被拉长。
        // 还有小图请求在排队时，HD 先进让路队列（drainDeferredThumbnails 统一放行）。
        // 注意要排除**当前 handle 自己**：首屏路径是在自己的小图请求还没结束时调用
        // 本函数的，旧判据 pendingThumbs.isNotEmpty() 恒为 true，所有升级都被无限
        // 让路，网格永远停在低清。
        if (pendingThumbs.keys.any { it != handle }) {
            deferredHdThumbs.add(handle)
            return
        }
        val usbSession = transferManager.albumUsbGeneration()
        launchTile(handle, pendingHdThumbs) {
            // 快速滑动期间挂起（不占并发名额，等在挂起点上），停止后统一放行：
            // 滑动中触发升级的格子大概率马上滚出视野，数百 KB 的 0x90C4 会白白
            // 占住串行 PTP 通道，拖慢停下后真正可见的那一批
            _fastScrolling.first { !it }
            hdThumbSemaphore.withPermit {
                try {
                    if (_fastScrolling.value || visibleThumbWindow?.contains(handle) == false) return@withPermit
                    // 磁盘里已经是高清（例如上次会话已升级）就不再向相机重取；
                    // 旧的单键磁盘缓存可能还留着 160/640 小图，此时继续升级。
                    val diskEdge = withContext(Dispatchers.IO) {
                        thumbnailCache.diskMaxEdge(handle)
                    }
                    if (diskEdge >= HD_THUMB_MIN_EDGE_PX) {
                        hdThumbDone.add(handle)
                        return@withPermit
                    }
                    if (visibleThumbWindow?.contains(handle) == false) return@withPermit
                    if (!albumVisible || transferManager.isBulkTransferRunning()) {
                        deferredHdThumbs.add(handle)
                        return@withPermit
                    }
                    if (usbSession != transferManager.albumUsbGeneration()) return@withPermit
                    val hd = transferManager.fetchThumbnail(handle) ?: return@withPermit
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (usbSession != transferManager.albumUsbGeneration()) return@withPermit
                    // 内存位图按网格档解码：磁盘原样存高清字节，预览页要大图时
                    // 会按预览档从磁盘现解（见 ThumbnailCache.get 的档位策略）
                    if (thumbnailCache.putBytes(handle, hd, tileEdge) != null) {
                        hdThumbDone.add(handle)
                        publishThumbReady(handle)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag("TransferVM").d("HD thumb upgrade failed handle=$handle: ${e.message}")
                }
            }
        }
    }

    /** HD 让路队列的续发（与 [drainDeferredThumbnails] 的小图段分离，避免互相递归） */
    private fun drainDeferredHdThumbs() {
        if (!albumVisible || deferredHdThumbs.isEmpty()) return
        val pending = deferredHdThumbs.toList()
        deferredHdThumbs.clear()
        pending.forEach { upgradeThumbnailToHd(it) }
    }

    /** 原图传输停了：把让路期间攒下的缩略图请求整批补发 */
    private fun drainDeferredThumbnails() {
        if (!albumVisible) return
        if (deferredThumbs.isNotEmpty()) {
            val pending = deferredThumbs.toList()
            deferredThumbs.clear()
            pending.forEach { if (!thumbnailCache.hasInMemory(it)) requestThumbnail(it) }
        }
        if (deferredHdThumbs.isNotEmpty()) {
            val pending = deferredHdThumbs.toList()
            deferredHdThumbs.clear()
            pending.forEach { upgradeThumbnailToHd(it) }
        }
    }

    fun setPhotoFilter(filter: PhotoFilter) {
        _photoFilter.value = filter
        if (filter == PhotoFilter.PROTECTED_ONLY && _activeAlbum.value == AlbumSource.CAMERA) {
            ensureProtectionStatuses()
        }
    }

    /**
     * STA 直读模式的列表阶段不带 0xDC03（0x1008/0x9805 被机身锁），只有用户切到
     * 「已保护」时才补读一次，避免每次进相册都为全卡逐张读取拖慢列表。
     * 读不到时退回「全部」并明确提示，绝不把未知当成"全部未保护"。
     */
    private fun ensureProtectionStatuses() {
        if (protectionFetchJob?.isActive == true) return
        val files = _photoList.value
        // 未连接时先给准确原因；否则会落到"相册还没加载完"，与真实状态不符。
        if (!transferManager.hasActiveSession()) {
            _message.value = "相机未连接，无法读取保护状态"
            if (_photoFilter.value == PhotoFilter.PROTECTED_ONLY) {
                _photoFilter.value = PhotoFilter.ALL
            }
            return
        }
        // 空列表必须放在 all{} 之前：空集合的 all 恒为 true，会误判成"已知"。
        if (files.isEmpty()) {
            _message.value = "相册还没加载完，请稍后再试"
            if (_photoFilter.value == PhotoFilter.PROTECTED_ONLY) {
                _photoFilter.value = PhotoFilter.ALL
            }
            return
        }
        // 只看保护列，不看评级；部分文件没报时也要补读，不能拿半份数据下结论。
        if (files.all { it.protectionKnown }) return
        protectionFetchJob = viewModelScope.launch {
            _message.value = "正在读取机内保护状态…"
            val statuses = transferManager.fetchProtectionStatuses(files)
            if (statuses.isEmpty()) {
                _message.value = "当前连接方式无法读取机内保护状态"
                if (_photoFilter.value == PhotoFilter.PROTECTED_ONLY) {
                    _photoFilter.value = PhotoFilter.ALL
                }
                return@launch
            }
            // 读取期间可能发生重连/换卡：列表已变就丢弃这轮结果，避免把旧卡的保护位
            // 套到新列表复用的 handle 上。
            if (_photoList.value.map { it.handle }.toSet() != files.map { it.handle }.toSet()) {
                _message.value = "列表已更新，请重新选择「已保护」"
                return@launch
            }
            _photoList.value = _photoList.value.map { f ->
                statuses[f.handle]?.let { f.copy(protectionStatus = it) } ?: f
            }
            val count = _photoList.value.count { it.isProtected }
            _message.value = when {
                _photoFilter.value != PhotoFilter.PROTECTED_ONLY -> "已读取机内保护状态"
                count == 0 -> "机内没有标记为已保护的照片"
                else -> "已读取保护状态，筛出 $count 张"
            }
        }
    }

    private fun selectionTiles166() =
        if (_activeAlbum.value==AlbumSource.MARKED) markedDisplayList.value else filteredPhotos.value

    private fun setSelection166(handles:Set<Int>) {
        val onCard=_activeAlbum.value!=AlbumSource.LOCAL
        val tiles=selectionTiles166()
        val wire=shownWire166?.takeIf { onCard && tiles==uiPhotos.value }
        deleteSelection166.record(if(onCard)handles else emptySet(), wire, _photoList.value, tiles)
        rawList236.select(if(onCard)handles else emptySet())
        if(albumVisible && handles!=_selectedHandles.value)deletionVisit166=Any()
        _selectedHandles.value=handles
    }

    fun toggleSelection(handle: Int) {
        val current = _selectedHandles.value.toMutableSet()
        if (!current.add(handle)) {
            current.remove(handle)
        }
        setSelection166(current)
    }

    /** One snapshot per crossed tile, including restoration of previously selected handles. */
    fun setDragSelection(handles: Set<Int>) {
        setSelection166(handles)
    }

    fun selectAllFiltered() {
        setSelection166(filteredPhotos.value.mapTo(mutableSetOf()) { it.handle })
    }

    /** 「已标记」栏全选：选中当前展示列表（已应用跳过已下载）全部可下载项 */
    fun selectAllMarked() {
        setSelection166(markedDisplayList.value.mapTo(mutableSetOf()) { it.handle })
    }

    /**
     * 按日期分组的整组全选 / 取消全选。
     *
     * 组内全部已选 → 取消该组；否则 → 把该组并入选中集（不动其它分组的选中）。
     * 只改 [selectedHandles]，UI 的已选数量、底栏按钮、勾选动画都由既有的
     * 收集链路驱动，因此与其它入口（单张点选、底部全选）天然同步。
     */
    fun toggleGroupSelection(handles: List<Int>) {
        if (handles.isEmpty()) return
        val current = _selectedHandles.value.toMutableSet()
        if (handles.all { it in current }) {
            current.removeAll(handles.toSet())
        } else {
            current.addAll(handles)
        }
        setSelection166(current)
    }

    fun clearSelection() {
        setSelection166(emptySet())
    }

    // ---------- F1：标记 / 取消标记 ----------

    /**
     * 底栏「标记」按钮的切换语义：选中集全部已标记 → 取消标记；否则 → 打标。
     * 返回实际动作方向，供按钮文案切换（true = 打标，false = 取消）。
     */
    suspend fun toggleMarkSelection(): Boolean {
        val files = selectedCameraFiles()
        if (files.isEmpty()) {
            _message.value = "请先选择要标记的照片"
            return true
        }
        val marked = markedHandles.value
        val allMarked = files.all { it.handle in marked }
        if (allMarked) {
            photoMarkRepository.unmark(files)
            _message.value = "已取消 ${files.size} 个标记"
        } else {
            photoMarkRepository.mark(files)
            _message.value = "已标记 ${files.size} 张，可在「已标记」栏批量下载"
            // F1 可选增强：标记后自动入队下载原图（设置开关，默认关）
            if (settings.markAutoDownload && transferManager.hasActiveSession()) {
                enqueuePairs(files)
            }
        }
        return !allMarked
    }

    /** 清除指定文件的标记（预览页取消星标入口） */
    suspend fun unmarkFile(file: CameraFile) {
        photoMarkRepository.unmark(listOf(file))
    }

    /** 打标单个文件（预览页加星标入口），返回打标后的状态 */
    suspend fun markFile(file: CameraFile): Boolean {
        photoMarkRepository.mark(listOf(file))
        if (settings.markAutoDownload && transferManager.hasActiveSession()) {
            enqueuePairs(listOf(file))
        }
        return true
    }

    /** AC-5：批量下载完成后「清除已下载项的标记」 */
    fun clearDownloadedMarks() {
        val files = markedPhotos.value.filter { it.handle in _downloadedHandles.value }
        if (files.isEmpty()) return
        viewModelScope.launch {
            photoMarkRepository.unmark(files)
            _message.value = "已清除 ${files.size} 个已下载项的标记"
        }
    }

    /** 当前选中集映射到相机文件（仅相机源有效；标记栏复用同一选中集语义） */
    fun selectedCameraFilesForShare(): List<CameraFile> = selectedCameraFiles()

    /** 本地相册选中的 (MediaStore URI, 文件名)，供独立分享页直接使用 */
    fun selectedLocalShareItems(): List<Pair<Uri, String>> =
        _localPhotos.value
            .filter { it.handle in _selectedHandles.value }
            .map { localContentUri(it.handle) to it.fileName }

    private fun selectedCameraFiles(): List<CameraFile> {
        val source = _activeAlbum.value
        val photos = when (source) {
            AlbumSource.MARKED -> markedPhotos.value
            else -> displayedPhotos.value
        }
        return photos.filter { it.handle in _selectedHandles.value }
    }

    /**
     * F1：「已标记」栏批量下载原图。
     * 入队走现有 TransferManager（去重/断点续传不变）；登记候选集，
     * 队列排空后由 init 的监听弹「清除标记」确认。返回实际入队张数。
     */
    fun downloadMarkedSelected(): Int {
        val selected = selectedCameraFiles()
        if (selected.isEmpty()) {
            _message.value = "请先选择要下载的照片"
            return 0
        }
        val candidates = if (_skipDownloadedInMarks.value) {
            selected.filterNot { it.handle in _downloadedHandles.value }
        } else {
            selected
        }
        if (candidates.isEmpty()) {
            _message.value = "所选照片均已下载"
            return 0
        }
        if (!transferManager.hasActiveSession()) {
            _message.value = "相机未连接，请先在「设备」页连接后再收片"
            return 0
        }
        pendingClearCandidates = candidates.mapTo(mutableSetOf()) { it.handle }
        // v2.6.4：标记是**按格式**打的（可以只标这一张的 JPG、不标它的 NEF），
        // 所以「已标记」栏的全选下载必须严格照标记的句柄下，**不能**套 FR-17 的成对扩展 ——
        // 那会把"只标了 JPG"扩散成 JPG+RAW 双份，等于替用户决定他要什么。
        transferManager.enqueue(candidates)
        _message.value = "已加入队列: ${candidates.size} 个文件"
        return candidates.size
    }

    /**
     * 加载缩略图（旧入口，已由 requestThumbnail 接管）
     */
    @Deprecated("Use requestThumbnail", ReplaceWith("requestThumbnail(handle)"))
    fun loadThumbnail(handle: Int) {
        requestThumbnail(handle)
    }

    private fun loadLocalThumbnail(handle: Int) {
        viewModelScope.launch { loadLocalThumbnailSuspend(handle) }
    }

    /**
     * 下载单张照片。
     *
     * 走 [TransferManager.enqueue] 而不是直接调 `downloadPhoto()`：入队后传输挂在
     * 应用级 scope 上，页面销毁不会掐断它，进度/去重/断点也只有一套口径。
     */
    suspend fun studioCopy(file: CameraFile, cache: java.io.File): Uri? = withContext(Dispatchers.IO) {
        if (!file.isPhoto || cache != context.cacheDir) return@withContext null
        transferManager.studioSource47(file, cache)
    }

    internal fun importSelectedToFolder(folder: String): Boolean =
        transferManager.enqueueOriginalFolder(shareSources(selectedCameraFiles(), _photoList.value), folder)

    fun downloadPhoto(file: CameraFile) {
        if (!transferManager.hasActiveSession()) {
            _message.value = "相机未连接，无法下载"
            return
        }
        enqueuePairs(listOf(file))
        _message.value = "已加入队列: ${file.fileName}"
    }

    /**
     * 批量下载
     */
    internal val currentRecipe get() = transferManager.currentRecipe

    internal fun canDownloadJpeg() = _activeAlbum.value != AlbumSource.LOCAL &&
        selectedCameraFiles().all { it.canMakeJpeg() }

    internal fun downloadJpeg(choice: DownloadChoice): Boolean {
        if (!transferManager.hasActiveSession()) {
            showMessage("相机未连接，无法下载")
            return false
        }
        val marked = _activeAlbum.value == AlbumSource.MARKED
        val selected = selectedCameraFiles().filterNot {
            marked && _skipDownloadedInMarks.value && it.handle in _downloadedHandles.value
        }
        if (selected.isEmpty()) {
            showMessage("没有待下载的照片")
            return false
        }
        val files = shareSources(selected, _photoList.value)
        if (!transferManager.enqueueJpeg(files, choice)) return false
        if (marked) pendingClearCandidates = selected.mapTo(mutableSetOf()) { it.handle }
        showMessage("已加入队列 · ${files.size} 张 JPEG")
        return true
    }

    internal fun previewJpegs(): Map<Int, CameraFile> {
        val all = _photoList.value
        val index = all.associateBy { it.handle }
        return RawJpegPairing.plan(all).jpegOfRaw.mapNotNull { (raw, jpg) ->
            index[jpg]?.let { raw to it }
        }.toMap()
    }

    fun downloadSelected(files: List<CameraFile>) {
        enqueuePairs(files)
        _message.value = "已加入队列: ${files.size} 个文件"
    }

    /** @return 是否真的交给了下载队列（false = 前置校验没过，调用方应保留选中让用户改） */
    fun downloadSelected(): Boolean {
        // F1：已标记栏的下载入口走专用链路（跳过已下载 + 完成后清标记提示）
        if (_activeAlbum.value == AlbumSource.MARKED) {
            return downloadMarkedSelected() > 0
        }
        val selected = displayedPhotos.value.filter { it.handle in _selectedHandles.value }
        if (selected.isEmpty()) {
            _message.value = "请先选择要下载的照片"
            return false
        }
        if (_activeAlbum.value == AlbumSource.LOCAL) {
            _message.value = "本地照片已保存在手机，可分享或删除"
            return false
        }
        if (!transferManager.hasActiveSession() && !usbPtpManager.isConnected()) {
            _message.value = "相机未连接，无法下载"
            return false
        }
        enqueuePairs(selected)
        _message.value = "已加入队列: ${selected.size} 个文件"
        return true
    }

    /**
     * 从相机存储卡删除选中的文件。
     */
    // Only a visible merged camera tile may add its explicitly shown JPEG.
    private fun expandForDelete(selected:List<CameraFile>,rawOnly:Boolean=false):List<CameraFile> {
        if(!albumVisible || _activeAlbum.value==AlbumSource.LOCAL || _isLoading.value)return emptyList()
        val wire=listingWire47()?:return emptyList()
        val tiles=selectionTiles166()
        if(wire!=shownWire166 || tiles!=uiPhotos.value)return emptyList()
        return deleteSelection166.targets(_selectedHandles.value,selected,wire,_photoList.value,
            tiles,rawPairOn && _activeAlbum.value==AlbumSource.CAMERA,rawOnly)
    }

    fun cardDeletionTargets() = expandForDelete(selectedCameraFiles())

    internal fun rawDeleteTargets166() = expandForDelete(selectedCameraFiles(),rawOnly=true)

    internal fun rawCardTargets47():List<CameraFile> =
        if(_activeAlbum.value==AlbumSource.LOCAL || _isLoading.value || listingWire47()==null)emptyList()
        else rawSelection47(selectedCameraFiles(),_photoList.value)

    internal fun listedCard238():ManualEpoch186? =
        rawList236.displayed?.takeIf { it.wire==listingWire47() }

    internal fun rawSelectionVisit236(targets:List<CameraFile>):ManualEpoch186? {
        // Reuse the exact row + companion identity captured at selection.
        if(targets.isEmpty() || rawDeleteTargets166()!=targets)return null
        return rawList236.visit(listingWire47(),selectedCameraFiles(),targets,transferManager::rawSlotCurrent236)
    }

    internal fun refreshRawDeleted47(){
        viewModelScope.launch { refreshDownloadedHandles(forceReconcile = true) }
        refreshActiveAlbum()
    }

    internal fun deleteSelected(confirmed: List<CameraFile>? = null, rawOnly:Boolean=false, wire:IntakeWire?=transferManager.deletionWire47(),visit166:Any?=null): Boolean {
        if (_activeAlbum.value!=AlbumSource.LOCAL && (visit166==null || visit166!==deletionVisit166)) return false
        // F1：已标记栏的删除目标取「标记 ∩ 相机列表」，不落到本地相册
        val selected = selectedCameraFiles()
        if (selected.isEmpty()) {
            _message.value = "请先选择要删除的照片"
            return false
        }
        if (_activeAlbum.value == AlbumSource.LOCAL) {
            if (confirmed != null || rawOnly) return false
            deleteLocalSelected(selected)
            return true
        }
        if (!transferManager.hasActiveSession()) {
            _message.value = "相机未连接，无法删除"
            return false
        }
        // v2.6.4：JPEG+RAW 合并显示模式下，一格代表**一次拍摄**，配对的那一格在界面上是
        // 隐藏的（见 RawJpegPairing），所以选中集里只有 RAW 的句柄。只删 RAW 会留下
        // "删了却在卡里还剩一张"的半吊子结果 —— 用户以为删干净了，下次连上又看到它。
        // 删除目标必须把成对的两种格式都带上；未开启成对显示时行为不变。
        val targets = if(rawOnly) rawDeleteTargets166() else expandForDelete(selected)
        if (wire==null || wire!=listingWire47() || targets.isEmpty() || confirmed != targets) {
            _message.value = "待删除文件已变化，请重新选择"
            return false
        }
        val visit238 = if (wire.channel==IntakeChannel.USB) {
            rawList236.visit(wire,selected,targets,transferManager::rawSlotCurrent236) ?: run {
                _message.value = "相机卡已变化，请刷新并重新选择"
                return false
            }
        } else null
        viewModelScope.launch {
            val result = transferManager.deleteFiles(targets,wire,strictRaw47=rawOnly,confirmedVisit238=visit238)
            val deleted = result.deleted.toSet()
            if (deleted.isNotEmpty()) photoMarkRepository.unmark(targets.filter { it.handle in deleted })
            _message.value = listOfNotNull(
                if (deleted.isNotEmpty()) "已从相机删除 " + deleted.size + " 个文件" else null,
                result.failure
            ).joinToString(" · ")
        }
        return true
    }

    fun downloadFiltered() {
        if (_activeAlbum.value == AlbumSource.LOCAL) return
        val files = filteredPhotos.value
        if (files.isNotEmpty()) {
            enqueuePairs(files)
            _message.value = "已加入队列: ${files.size} 个文件"
        }
    }

    /**
     * 全部下载
     */
    fun downloadAll() {
        if (_activeAlbum.value == AlbumSource.LOCAL) return
        // 与 selectAllFiltered() 保持同一数据源：全选选的是 filteredPhotos，
        // 这里若用 _photoList 会把视频等被筛掉的项也拉进下载队列
        val all = filteredPhotos.value
        if (all.isNotEmpty()) {
            enqueuePairs(all)
            _message.value = "全部加入队列: ${all.size} 个文件"
        }
    }

    /**
     * FR-17：把"用户选的格子"翻译成"该下的文件"。
     *
     * 界面上选中一格 = 选中这一次拍摄；落成几个下载任务由「RAW+JPEG 下载方式」决定。
     * 闸门关着时原样入队（一个字都不改），这是"可回退"的字面意思。
     * 配对表从**完整的相机列表**算而不是从当前筛过的列表算：查搭档要查得到被
     * 隐藏掉的那张 JPG，否则"成对下载"会悄悄退化成"只下 RAW"。
     */
    /** 合并格被藏起的另一张（预览页下载时要用）；未开成对显示或没配对返回 null。 */
    fun pairedFileOf(file: CameraFile): CameraFile? {
        if (!rawPairOn) return null
        val handle = file.pairedJpegHandle ?: return null
        return _photoList.value.firstOrNull { it.handle == handle }
    }

    private fun enqueuePairs(files: List<CameraFile>) {
        if (!rawPairOn || files.isEmpty()) {
            transferManager.enqueue(files)
            return
        }
        val all = _photoList.value
        val byHandle = all.associateBy { it.handle }
        val expanded = RawJpegPairing.expand(
            selected = files,
            plan = RawJpegPairing.plan(all),
            mode = when (settings.rawPairDownloadMode) {
                AppSettings.RAW_PAIR_MODE_RAW -> RawJpegPairing.DownloadMode.RAW_ONLY
                AppSettings.RAW_PAIR_MODE_JPEG -> RawJpegPairing.DownloadMode.JPEG_ONLY
                else -> RawJpegPairing.DownloadMode.BOTH
            },
            lookup = { handle -> byHandle[handle] }
        )
        transferManager.enqueue(expanded)
    }

    fun pauseTransfer() = transferManager.pause()
    fun resumeTransfer() = transferManager.resume()
    fun cancelAll() = transferManager.cancelAll()
    fun retryFailedTransfers() = transferManager.retryFailed()
    fun clearFinishedTransfers() = transferManager.clearFinished()
    fun removeTransfer(shown: TransferTask) = transferManager.removeTask(shown)
}

/**
 * 相册数据源：相机机身 / 手机本地 / 已标记（F1 独立分区）。
 */
enum class AlbumSource(val label: String) {
    CAMERA("相机照片"),
    LOCAL("本地照片"),
    MARKED("已标记")
}

/**
 * 影像筛选：全部 / 照片 / 视频 / RAW / JPG / 已筛选 / 已保护
 * （旧「按日期」选项无实际过滤逻辑，已移除）
 *
 * [PROTECTED] 属 v2.5 FR-16，受 `UiFlags.PROTECT_SELECT` 控制：**标签行在闸门关闭时
 * 根本不会生成这个 chip**，所以这里只是多一个取值，不影响既有筛选的任何判定。
 */
enum class PhotoFilter(val label: String) {
    ALL("全部"),
    PHOTOS("照片"),
    VIDEO("视频"),
    RAW("RAW"),
    JPEG("JPG"),
    /**
     * v2.6.4：机内已筛选 = 保护键 或 评级，任一即算（见 [CameraFile.isScreenedInCamera]）。
     * 标签用「已筛选」而不是「已保护」：这一档现在覆盖两种机内标记方式，
     * 写「已保护」会让打了星却没按保护键的照片出现得莫名其妙。
     */
    PROTECTED("已筛选"),

    /**
     * 只按机内保护键筛选（非零即已保护），不把评级算进来。
     *
     * 与 [PROTECTED] 分开是因为「已保护」是用户在机身上按下的确定性动作；
     * 评级混入会让"我明明按了保护键"的照片和打过星的混在一起。STA 直读下
     * 列表阶段读不到保护位时，由 ViewModel 在首次切到本档时按需补读 0xDC03。
     */
    PROTECTED_ONLY("已保护");

    fun matches(file: CameraFile): Boolean {
        return when (this) {
            ALL -> true
            PHOTOS -> file.isPhoto
            VIDEO -> file.format == CameraFileFormat.VIDEO
            JPEG -> file.format == CameraFileFormat.JPEG
            RAW -> file.format == CameraFileFormat.RAW
            // 未报告（保护列与评级列都没报）的文件按「未筛选」处理：宁缺毋滥，
            // 筛出来少几张可以解释，混进一堆没筛过的让下载的人自己挑是更坏的结果。
            PROTECTED -> file.isScreenedInCamera
            PROTECTED_ONLY -> file.isProtected
        }
    }
}

/**
 * O2：剩余下载进度快照。
 *
 * @param total 相机照片总数（未过滤的原始列表长度）
 * @param downloaded 其中已下载到手机的数量
 */
data class DownloadStats(
    val total: Int,
    val downloaded: Int
) {
    /** 剩余未下载张数 */
    val remaining: Int get() = (total - downloaded).coerceAtLeast(0)

    /** 下载完成百分比（0-100），空列表时为 0 */
    val percent: Int get() = if (total == 0) 0 else (downloaded * 100 / total).coerceIn(0, 100)
}

/** Keep a per-pick visit across silent refresh and drag-selection changes. Never
 * promote an old selection just because a new card reuses all the same handles. */
internal class RawListing236 {
    var displayed:ManualEpoch186?=null
    private val picked=mutableMapOf<Int,ManualEpoch186?>()
    fun select(handles:Set<Int>) {
        picked.keys.retainAll(handles)
        for(h in handles)if(h !in picked)picked[h]=displayed
    }
    fun visit(wire:IntakeWire?, selected:List<CameraFile>, targets:List<CameraFile>,
              valid:(Int,ManualEpoch186?)->Boolean):ManualEpoch186? {
        val list=displayed ?: return null
        if(wire!=list.wire || selected.isEmpty() || targets.isEmpty() || selected.size!=picked.size)return null
        for(row in selected)if(!valid(row.storageId,picked[row.handle]) || !valid(row.storageId,list))return null
        return list.takeIf { targets.all { valid(it.storageId,list) } }
    }
}
