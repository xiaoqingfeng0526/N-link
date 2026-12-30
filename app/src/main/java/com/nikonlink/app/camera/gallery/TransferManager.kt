package com.nikonlink.app.camera.gallery

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.camerakit.ptp.getLargeThumbnail
import com.camerakit.ptp.rawObjectInfo
import com.nikonlink.app.MainActivity
import com.nikonlink.app.NLinkApp
import com.nikonlink.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import com.nikonlink.app.device.connect.ConnFlags
import com.nikonlink.app.device.ptp.MtpObjectPropListParser
import com.nikonlink.app.device.ptp.MtpObjectProps
import com.nikonlink.app.device.ptp.PtpDataResult
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.ptp.PtpSessionManager
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.device.usb.UsbPtpEvent
import com.nikonlink.app.device.wifi_ap.WifiManager
import com.nikonlink.app.camera.data.TransferRepository
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabaseEntryPoint
import com.nikonlink.app.shared.data.TransferHistoryDao
import com.nikonlink.app.shared.data.TransferRecord
import com.nikonlink.app.shared.data.findTransferredHandlesBatch
import com.nikonlink.app.shared.metrics.BaselineMetrics
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.sync.Semaphore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 照片传输管理器
 *
 * PRD 2.1 照片传输/下载:
 * - 自动传输：相机拍摄后自动传输至手机 (P0)
 * - 手动浏览下载：浏览照片列表，缩略图预览，选择性下载 (P0)
 * - 后台静默传输：App 在后台时持续接收新照片 (P0)
 * - 传输队列管理：暂停/恢复/取消，多任务排队 (P1)
 * - 断点续传：传输中断后自动从断点恢复 (P1)
 *
 * PRD 5.1: 照片传输速率 > 10MB/s (WiFi 5GHz)
 */
@Singleton
class TransferManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ptpSession: PtpSessionManager,
    private val usbPtpManager: UsbPtpManager,
    private val apConnection: com.nikonlink.app.device.ap.ApConnectionService,
    private val transferRepository: TransferRepository,
    private val thumbnailCache: ThumbnailCache,
    private val wifiManager: WifiManager,
    private val settings: AppSettings,
    private val eventLogger: AppEventLogger,
    private val connFlags: ConnFlags,
    private val baselineMetrics: BaselineMetrics,
    private val finishStore: com.nikonlink.app.camera.gallery.studio.finish.FinishStore,
    private val shooting: com.nikonlink.app.capture.RemoteShootingManager,
) {
    companion object {
        private val process131 = java.util.UUID.randomUUID()
        private const val TAG = "TransferMgr"
        // 大分块降低每字节往返开销（4MB/RTT），失败时减半降级到 1MB，
        // 兼容只支持小分块的老相机（部分机型 GetPartialObject 上限 ~1MB）
        private const val PARTIAL_CHUNK_SIZE = 4 * 1024 * 1024

        /**
         * 5GHz / 6GHz 链路上的分段大小。
         *
         * 带宽越高，单块在途时间越短，"每块一次的命令往返 + 数据相位起停"占的比例
         * 就越大；分块翻倍到 8MB 把这项固定开销减半。2.4GHz 仍保持 4MB：
         * 弱链路下单块越大越容易撞上超时，收益也不如 5GHz 明显。
         * 相机不支持 8MB 时沿用既有降级链（8→4→2→1MB），不会卡死。
         */
        private const val PARTIAL_CHUNK_SIZE_5G = 8 * 1024 * 1024
        private const val MIN_PARTIAL_CHUNK_SIZE = 1024 * 1024
        /**
         * 链路断开后的重连等待上限。
         *
         * 大文件首次失败若伴随会话断开，上层 ConnectionManager 会自动重连；
         * 旧逻辑固定 1.5s 后就重试，重连尚未完成时第二次必然失败，临时文件随即被删，
         * 断点续传等于白做。这里等会话回来后再试，最长 30s。
         */
        private const val TRANSFER_RECONNECT_WAIT_MS = 30_000L
        // 媒体列表分页 limit=18，逐页加载避免一次性阻塞
        private const val PAGE_SIZE = 18
        /** Keep only one USB UI metadata read in flight; other transports retain their pipeline. */
        private const val OBJECT_INFO_CONCURRENCY = 4

        /** 单个 ObjectInfo/对象列表请求的兜底超时：坏句柄/链路抖动不允许拖死整页加载 */
        private const val OBJECT_INFO_TIMEOUT_MS = 8000L
        private const val OBJECT_HANDLES_TIMEOUT_MS = 15000L
        /** 镜头 EXIF 只读 JPEG 文件头这一段：APP1 段在 SOI 之后、SOS 之前，128KB 足够 */
        private const val LENS_EXIF_HEAD_BYTES = 128 * 1024
        /** 镜头 EXIF 只回看最近若干个对象（RAW+JPEG 混排时需跨过 NEF） */
        private const val LENS_EXIF_SCAN_LIMIT = 10
        private const val STORAGE_IDS_TIMEOUT_MS = 10000L
        /** 按需补读保护位的总预算与熔断（仅用户点「已保护」时触发，不拖慢常规列表加载）。 */
        private const val PROTECT_FALLBACK_BUDGET_MS = 20_000L
        private const val PROTECT_FAIL_BREAK = 3

        /**
         * MTP 批量元数据（0x9805）整体兜底超时。
         * 正常是一次亚秒级往返；超时只说明该机身不支持或载荷异常，直接回退逐个读取，
         * 不做重试——回退路径本身就能给出完整结果，重试只会白白多等一轮。
         */
        private const val BATCH_PROP_LIST_TIMEOUT_MS = 15000L

        /** STA 下句柄里只有目录时的重列间隔（总计 14s，在 ViewModel 60s 硬顶之内）。 */
        private val STA_NO_MEDIA_RELIST_MS = longArrayOf(2_000L, 4_000L, 8_000L)

        /** 缩略图单请求兜底超时（0x90C4 高清缩略图可达数百 KB，正常远快于该上限） */
        private const val THUMBNAIL_TIMEOUT_MS = 8000L
        /** 快图（0x100A 小图）超时：几 KB 级载荷，给足 5s 已远超正常耗时 */
        private const val THUMBNAIL_FAST_TIMEOUT_MS = 5000L
        /** 自动下载：单次同步上限与去抖间隔（防止相机连拍时涌进大量任务） */
        private const val AUTO_SYNC_MAX_FILES = 20
        private const val AUTO_SYNC_DEBOUNCE_MS = 60_000L
        /** 压缩画质：长边上限与 JPEG 质量 */
        private const val COMPRESS_MAX_EDGE = 3200
        private const val COMPRESS_JPEG_QUALITY = 90

        /**
         * PTP ObjectInfo 的日期格式：`yyyyMMddTHHmmss`（15 字符，机身时间）。
         * DateTimeFormatter 是不可变且线程安全的，可安全用于 ObjectInfo 的并发解析。
         */
        private val CREATED_158 = Regex("[0-9]{8}T[0-9]{6}(?:[.][0-9]{1,9})?Z?")
        private val PTP_DATE_TIME: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter
                .ofPattern("yyyyMMdd'T'HHmmss", Locale.US)
                .withZone(java.time.ZoneOffset.UTC)

        // F5：完成通知的固定 id 与 requestCode（覆盖式更新，不堆积通知）
        private const val NOTIFY_TRANSFER_DONE = 2001
        private const val REQ_CODE_VIEW = 2101
        private const val REQ_CODE_SHARE = 2102

        /** 可以重新排队的任务状态（再点下载 / 「重试失败」） */
        private val RETRYABLE_STATUSES = setOf(TransferTaskStatus.FAILED, TransferTaskStatus.CANCELLED)
        /** 已结束、可从队列清除的任务状态 */
        private val FINISHED_STATUSES = setOf(
            TransferTaskStatus.COMPLETED, TransferTaskStatus.FAILED, TransferTaskStatus.CANCELLED
        )

        /** 深链附加位：通知「查看」落相册页本地照片源 */
        const val EXTRA_OPEN_GALLERY_LOCAL = "open_gallery_local"
    }

    private var scope: CoroutineScope? = null

    // S3（队列状态线程安全）：主线程（UI 点击 → enqueue）与协程线程（下载完成回调）
    // 会并发读写下面这组状态，统一由 queueMutex 保护。
    // 约定：临界区内只做内存状态修改，不做任何 IO / 下载，避免长时间占锁。
    private val queueMutex = Mutex()
    // Detach under queueMutex, unlink only owned files outside it. A queued task
    // must not reuse the outgoing deterministic filename before retirement.
    private var detachCount132 = 0
    private val transferQueue = mutableListOf<TransferTask>()
    private class Prefix(val task: TransferTask, val stamp: UsbEpoch185, val file: File)
    private fun usbEpoch185() = UsbEpoch185(usbPtpManager.sessionGeneration, cameraEpoch.get(), cardEvent55.get())
    // Neither ObjectHandle nor equal ObjectInfo identifies a camera across wires.
    private fun manualEpoch186(port:CameraTransport):ManualEpoch186? =
        // The AP engine object survives reconnects. Use the actual connected visit.
        (if(port===apTransport)deletionWire47()?.takeIf{it.channel==IntakeChannel.AP} else captureWire(port))
            ?.let { ManualEpoch186(it,cameraEpoch.get(),cardEvent55.get()) }
    private fun changed186() = TransferResult.Failed(
        "相机、连接或存储卡来源已变化，无法确认原文件。请刷新相机卡并重新选择", sourceChanged166=true)
    private val prefixes = mutableMapOf<Int, Prefix>() // guarded by queueMutex
    private var currentTask: TransferTask? = null
    private var currentJob: Job? = null
    private var isPaused = false

    /**
     * S2：入队阶段批量查「这批 handle 里哪些已传输」用的 DAO。
     * 本类由 AppModule 手动构造，无法追加构造器参数，改用 Hilt EntryPoint 懒取。
     */
    @Volatile
    private var historyDao: TransferHistoryDao? = null

    private var autoSyncJob: Job? = null
    private var lastAutoSyncAt = 0L

    // ---------- F5：批量完成通知 ----------
    // 批量口径 = 「队列从空到非空的一次连续排空」：单张给 查看/分享 两个 action，
    // 多张聚合为一条摘要（避免连拍 50 张弹 50 条通知）。
    private data class BatchEntry(val fileName: String, val path: String, val sizeBytes: Long)

    /** 镜头 EXIF 扫描串行化：设备页与相册页可能同时触发，避免重复扫同一批对象 */
    private val lensExifMutex = Mutex()

    private val batchMutex = Mutex()
    private val batchFiles = mutableListOf<BatchEntry>()
    private var batchStartedAt = 0L
    private var batchFailed = 0

    private val ptpTransport: CameraTransport = PtpTransport(ptpSession)
    private val usbTransport = UsbTransport(usbPtpManager)
    private val apTransport: CameraTransport = ApTransport(apConnection)

    /** STA（「连接到电脑」）相册直读：固件锁住标准对象命令时改走尼康私有命令。 */
    private val staAlbum = StaDirectAlbum(ptpSession, eventLogger)

    /** 当前通道是 WiFi PTP/IP 且会话经 STA 建立、并已探测为直读模式。 */
    private fun staDirect(transport: CameraTransport = currentTransport()): Boolean =
        transport === ptpTransport && staAlbum.isDirectActive()

    private val _transferState = MutableStateFlow<TransferState>(TransferState.Idle)
    val transferState: StateFlow<TransferState> = _transferState.asStateFlow()

    private val focus218 = IntakeFocus218()
    internal val deliveries218 get() = focus218.deliveries
    internal val stopId219 get() = focus218.stopId219
    internal suspend fun prioritize218(shown: TransferTask, stop: Long = stopId219): Boolean = queueMutex.withLock {
        !isPaused && stop == stopId219 && focus218.select(shown, transferQueue, scope212())
    }

    private val _queue = MutableStateFlow<List<TransferTask>>(emptyList())

    /**
     * 发布队列快照（调用方须持有 queueMutex，或在 start() 之前）。
     * 任务对象是原地改状态的，必须逐个 copy：只 toList() 的话新旧列表元素是同一批引用，
     * StateFlow 判等相同就不发射，界面拿不到状态变化。
     */
    private fun publishQueue() {
        _queue.value = transferQueue.map { it.snapshot216() }
    }
    val queue: StateFlow<List<TransferTask>> = _queue.asStateFlow()

    /** 全链路优化: 面向用户的消息流（成功/失败/通道切换都有反馈，不再静默） */
    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val message = _message.asSharedFlow()

    /** 下载原图后本地高清缩略图生成完成的 handle 通知（UI 局部刷新用） */
    private val _thumbnailUpgrades = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val thumbnailUpgrades: SharedFlow<Int> = _thumbnailUpgrades.asSharedFlow()

    /** 当前传输速率（bytes/s），用于验证 5GHz 高速通道目标。 */
    private val _transferSpeedBps = MutableStateFlow(0L)
    val transferSpeedBps: StateFlow<Long> = _transferSpeedBps.asStateFlow()

    private val throughput = BatchThroughput()
    private val _batchAverageBps = MutableStateFlow(0L)
    val batchAverageBps = _batchAverageBps.asStateFlow()

    private fun postMessage(msg: String) {
        _message.tryEmit(msg)
        Timber.tag(TAG).i("Msg: $msg")
    }

    private var ratePublishedAt = -1L
    @Synchronized private fun accountBytes(delta: Long) {
        val now = android.os.SystemClock.elapsedRealtime()
        val rates = throughput.add(now, delta)
        if (ratePublishedAt >= 0 && now - ratePublishedAt < 75) return
        ratePublishedAt = now
        _transferSpeedBps.value = rates.current
        _batchAverageBps.value = rates.average
    }

    @Synchronized private fun resetTransferSpeed() {
        ratePublishedAt = -1L
        throughput.reset()
        _transferSpeedBps.value = 0
        _batchAverageBps.value = 0
    }

    /** 当前生效的数据通道（UI 展示用）：按连接偏好选择，断线自动回退另一通道 */
    fun activeChannel(): String = when {
        settings.usbIntakeOnly && usbPtpManager.isConnected() -> "USB 有线"
        apTransport.isConnected -> "AP 直连"
        usbPtpManager.isConnected() && ptpSession.isConnected() ->
            if (settings.connectionPreference == AppSettings.CONN_PREF_WIFI) "WiFi" else "USB 有线"
        usbPtpManager.isConnected() -> "USB 有线"
        ptpSession.isConnected() -> "WiFi"
        else -> "未连接"
    }

    /** 主通道失败时的兑底通道（USB↔WiFi 互为兑底） */
    private fun fallbackOf(primary: CameraTransport): CameraTransport? = when {
        primary === usbTransport && ptpSession.isConnected() -> ptpTransport
        primary === ptpTransport && usbPtpManager.isConnected() -> usbTransport
        else -> null
    }

    fun start(scope: CoroutineScope) {
        this.scope = scope
        captureDownloads?.cancel()
        finishStore.bindUsbCompanion45(queue)
        captureDownloads = scope.launch { observeNewPhotos() }
        Timber.tag(TAG).i("TransferManager started")
    }

    private var captureDownloads: Job? = null
    private val _usbIntakeStatus=MutableStateFlow(UsbIntakeStatus.OFF)
    val usbIntakeStatus:StateFlow<UsbIntakeStatus> = _usbIntakeStatus.asStateFlow()
    private val reconnect83=UsbReconnect83()
    private val _usbIntakeNotice=MutableStateFlow<String?>(null)
    val usbIntakeNotice:StateFlow<String?> = _usbIntakeNotice.asStateFlow()
    @Volatile private var usbListing: Pair<Int, Set<Int>>? = null
    // Explicit JPEG -> NEF retrieval is not a camera arrival. No recipe, auto
    // delivery, capture receipt, Wi-Fi fallback or JPEG deletion is involved.
    internal val rawPairs47 by lazy { RawPairStore47(context) }
    // Pair verification, download, and the final recipe transaction must not race either
    // card deletion or MediaStore removal. Do not defer a destructive action across a download.
    internal suspend fun <T> rawExclusive47(block:suspend ()->T):T {
        check(deletionMutex.tryLock()) { "正在下载或删除照片，请稍后重试" }
        return try{ block() }finally{ deletionMutex.unlock() }
    }
    private var rawReading47 = false // queueMutex
    private val originals55=UsbOriginalHints55()
    private val cardEvent55=java.util.concurrent.atomic.AtomicLong()
    // USB reconnect may re-prove an object. An explicit store removal/addition
    // is different: even identical ObjectInfo cannot prove the same card.
    private val swapped223 = HashMap<Int,Long>()
    // Both collectors may see one SharedFlow delivery across a settings toggle.
    // Match the actual envelope, not its payload. Distinct notifications can be identical.
    private val stores225 = java.util.ArrayDeque<UsbPtpEvent>()
    private fun current225(event:UsbPtpEvent):Boolean =
        event.source225?.let { it==usbPtpManager.sessionGeneration } ?: true
    private fun mark225(event:UsbPtpEvent):Boolean = synchronized(swapped223) {
        if(!current225(event) || stores225.any { it===event })return@synchronized false
        if(stores225.size>=64)stores225.removeFirst() // producer capacity 32, plus deliveries in progress
        stores225.addLast(event)
        noteSwap223(event.parameters.firstOrNull())
        true
    }

    private var all223 = 0L
    private var latest223 = 0L
    private fun noteSwap223(id:Int?) = synchronized(swapped223) {
        val stamp = cardEvent55.incrementAndGet()
        latest223 = stamp
        if(id==null || id==0 || id == -1 || (id !in swapped223 && swapped223.size>=64)) {
            all223 = stamp
            swapped223.clear()
        } else swapped223[id] = stamp
    }
    private fun obsolete223(task:TransferTask):Boolean {
        if(task.automatic?.usbSession45==null)return false
        val storage = task.file.storageId
        val original = task.visit212()?.card ?: 0L
        return obsolete223(storage,original)
    }

    private fun obsolete223(storage:Int, original:Long) = synchronized(swapped223) {
        val barrier = if(storage==0 || storage == -1) latest223 else swapped223[storage] ?: all223
        original < barrier
    }

    private fun verifySlot223(storage:Int, original:Long) {
        check(!obsolete223(storage,original)) { "相机存储卡已变化，请刷新后重新选择 RAW" }
    }

    private val generation212 = MutableStateFlow(0L)
    internal fun scope212(): ManualEpoch186? = manualEpoch186(currentTransport())
    internal fun scopes212(): Flow<ManualEpoch186?> =
        combine(generation212, usbPtpManager.usbState, apConnection.client.state, queue) { _, _, _, _ ->
            scope212()
        }.distinctUntilChanged()

    private fun intakeGeneration55():UsbOriginalHints55.Generation? {
        if(!settings.usbIntakeOnly)return null
        return UsbOriginalHints55.Generation(usbBody47() ?: return null,cameraEpoch.get(),
            settings.usbIntakeEpoch45.value,cardEvent55.get())
    }

    /** Explicit card originals. Never dispatch a camera capture, invoke the
     * generic handle-only queue, or fall back onto a different transport. */
    internal fun downloadDestination62(): String = settings.savePath

    // Capture once at selection, before either half of a mixed request. A card
    // event between the JPEG-backed and direct phases must not rebase the latter.
    internal fun rawVisit236():ManualEpoch186? =
        if(usbPtpManager.isConnected()) manualEpoch186(usbTransport) else null

    private fun requireVisit236(selected:ManualEpoch186?):Long {
        val current=rawVisit236()
        check(selected!=null && current!=null && current.wire==selected.wire &&
            current.camera==selected.camera) { "USB 连接已变化，请重新选择" }
        return selected.card
    }

    internal fun rawSlotCurrent236(storage:Int,visit:ManualEpoch186?):Boolean {
        val current=rawVisit236() ?: return false
        return visit!=null && storage!=0 && storage != -1 && visit.wire==current.wire &&
            visit.camera==current.camera && visit.card<=current.card && !obsolete223(storage,visit.card)
    }

    internal suspend fun fetchDirectRaws47(
        files: List<CameraFile>, epoch: Int, destination62: String = settings.savePath,
        visit236:ManualEpoch186?=rawVisit236(), saved236:(CameraFile)->Unit={},
        prefer236:()->CameraFile?={null}, current236:(CameraFile)->Unit={},
        onUpdate: (RawFetchProgress47) -> Unit
    ): Int = rawExclusive47 {
        withContext(Dispatchers.IO) {
            if (files.isEmpty()) return@withContext 0
            val original223 = requireVisit236(visit236)
            val request = DirectRawRead47(rawPort47(), epoch)
            val targets = request.targets(files)
            val handles = targets.map { it.handle }.toSet()
            val job = currentCoroutineContext().job
            queueMutex.withLock {
                check(!rawReading47 && currentTask == null && transferQueue.none {
                    it.file.handle in handles && it.status == TransferTaskStatus.PENDING
                }) { "相机正在传图，请稍后再下载 RAW" }
                rawReading47 = true
            }
            var count = 0
            try {
                val prior = completedTransferRecords().groupBy { it.fileHandle }
                val order236=RawOrder236(targets)
                for (index in targets.indices) {
                    val raw=order236.next(prefer236())
                    current236(raw)
                    fun guard() { job.ensureActive(); request.guard(); requireVisit236(visit236); verifySlot223(raw.storageId,original223) }
                    onUpdate(RawFetchProgress47(Uri.EMPTY, index + 1, targets.size, 0L, 0L))
                    guard()
                    request.verify(raw)
                    val dir = context.cacheDir
                    check(dir.usableSpace >= raw.size * 2L) { "空间不足，请预留 RAW 暂存与保存空间" }
                    val temp = File.createTempFile("direct47-", ".part", dir)
                    try {
                        fun progress(n: Long) {
                            guard()
                            onUpdate(RawFetchProgress47(Uri.EMPTY, index + 1, targets.size, n, raw.size))
                        }
                        progress(0)
                        guard()
                        val outcome = downloadToFile(usbTransport, raw, temp) { n, _ -> progress(n) }
                        check(outcome.isComplete && temp.length() == raw.size) { "NEF 传输不完整，未保存" }
                        request.verify(raw)
                        val head = temp.inputStream().use { input ->
                            ByteArray(4).also { java.io.DataInputStream(input).readFully(it) }
                        }
                        check(rawSignature47(raw.fileName, "", head)) { "相机文件不是有效的 NEF 容器" }
                        val priorUri = prior[raw.handle]?.singleOrNull {
                            it.status == "completed" && it.fileName.equals(raw.fileName, true) && it.fileSize == raw.size
                        }?.let { Uri.parse(it.localPath) }
                        if (priorUri != null && priorUri.scheme == "content" && rawPairs47.existingNef47(priorUri, raw.size)) {
                            val hash = temp.inputStream().use { shaOfStream47(it, ::guard) }
                            val same = try { rawPairs47.sha(priorUri, ::guard) == hash }
                            catch (e: CancellationException) { throw e } catch (_: Exception) { false }
                            guard()
                            if (same) { count++; saved236(raw); continue }
                        }
                        guard()
                        val saved = saveFileToMediaStore(temp, raw.fileName, CameraFileFormat.RAW, location = destination62, checkpoint47 = ::guard)
                        job.ensureActive()
                        if (saved is SaveOutcome.Failed) error(saved.reason)
                        val path = (saved as SaveOutcome.Saved).path
                        count++
                        saved236(raw)
                        runCatching { transferRepository.recordTransfer(raw.handle, raw.fileName, raw.size, path) }
                    } finally { temp.delete() }
                }
                count
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                job.ensureActive()
                if (count == 0) throw e
                count
            } finally {
                withContext(NonCancellable) {
                    queueMutex.withLock { rawReading47 = false }
                    scope?.launch { processQueue() }
                }
            }
        }
    }


    internal fun usbBody47(): UsbBody47? {
        val generation = albumUsbGeneration() ?: return null
        val scope = cameraReceiptScope() ?: return null
        val serial = scope.removePrefix("usb:").trim()
        if (serial.isEmpty()) return null
        return UsbBody47(generation, rawHash47(scope))
    }

    private suspend fun rawInfo47(handle: Int): CameraFile? = withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) {
        usbTransport.objectInfo(handle)?.let { parseObjectInfo(handle, it) }
    }

    // Only for the USB studio open within rawExclusive47. Event coalescing may hide
    // a replaced handle between the pre- and post-download checks.
    internal suspend fun studioInfo162(handle:Int):CameraFile? {
        if(handle<=0||handle==PtpConstants.NIKON_EVENT_HANDLE_NONE)return null
        return try { rawInfo47(handle) } catch(e:CancellationException){throw e}
        catch(_:Exception){ currentCoroutineContext().ensureActive(); null }
    }

    private fun rawPort47() = object : RawCardPort47 {
        override fun body() = usbBody47()
        override suspend fun info(handle: Int) = rawInfo47(handle)
        override suspend fun handles(card: Int) = withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) {
            decodeIntakeVector(usbTransport.captureRoster(PtpConstants.OP_GET_OBJECT_HANDLES, listOf(card, 0, 0)))
        }
        override suspend fun names() = try {
            withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) { usbTransport.objectPropList()?.map(::cameraFileFromProps) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    internal suspend fun pairedRawStatus47(jpeg: Uri): RawPairStatus47 = withContext(Dispatchers.IO) {
        runCatching { rawPairs47.status(jpeg) }.getOrDefault(RawPairStatus47(false))
    }

    internal suspend fun verifiedRawPair47(jpeg: Uri): RawPairReady47? = withContext(Dispatchers.IO) {
        try {
            val stamp = rawPairs47.source(jpeg) ?: return@withContext null
            val job = coroutineContext.job
            rawPairs47.verify(jpeg, stamp) { job.ensureActive() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    internal suspend fun fetchPairedRaw47(
        jpegs: List<Uri>, destination62: String = settings.savePath, onUpdate: (RawFetchProgress47) -> Unit = {},
        visit236:ManualEpoch186?=rawVisit236(), failed236:(Uri,String)->Unit={_,_->},
        selected236:Map<Uri,CardPair236> = emptyMap(),
        prefer236:()->Uri?={null},
        onReady: suspend (RawPairReady47) -> Unit = {}
    ): List<RawFetchResult47> {
        return rawExclusive47 {
            val batch = RawCardBatch47(rawPort47())
            val chosen = jpegs.distinct()
            val order236=RawOrder236(chosen)
            chosen.indices.map { index ->
                val jpeg=order236.next(prefer236())
                currentCoroutineContext().ensureActive()
                var ready: RawPairReady47? = null
                try {
                    val result = withContext(Dispatchers.IO) {
                        onUpdate(RawFetchProgress47(jpeg,index+1,chosen.size,0L,0L))
                        fetchOneRaw47(jpeg, batch, destination62, visit236,selected236[jpeg]) { n, total ->
                            onUpdate(RawFetchProgress47(jpeg, index + 1, chosen.size, n, total))
                        }
                    }
                    ready = result
                    onReady(result)
                    RawFetchResult47(jpeg, result, null)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    val message=e.message ?: "无法补下对应 RAW"
                    failed236(jpeg,message)
                    RawFetchResult47(jpeg, ready, message)
                }
            }
        }
    }

    private suspend fun fetchOneRaw47(jpeg: Uri, batch: RawCardBatch47, destination62: String, visit236:ManualEpoch186?, target236:CardPair236?, progress: (Long, Long) -> Unit): RawPairReady47 {
        val job = currentCoroutineContext().job
        var stamp = rawPairs47.source(jpeg)
        // Only an action on a local JPEG may use an offline pair. A card tap
        // authorises a specific pair of objects, including when we already hold a local copy.
        if(target236!=null) {
            verifySlot223(target236.raw.storageId,requireVisit236(visit236))
            check(stamp!=null && CardOrigins47.matches(batch.checkSession(),stamp,target236.jpeg)) {
                "联机 JPEG 来源已变化，请重新选择"
            }
        }
        val local236=stamp?.let { rawPairs47.forDownload56(jpeg,it) { job.ensureActive() } }
        if(target236==null && local236!=null)return local236
        // Verified, already local pairs above do not require a connected camera.
        val original223=requireVisit236(visit236)
        val session = batch.checkSession()
        fun checkSession() { job.ensureActive(); batch.checkSession(); requireVisit236(visit236) }
        // Pre-Z47 history is unscoped. It only suggests a handle. Require the
        // exact original JPEG bytes on this camera before binding any receipt.
        val source = stamp?.source ?: run {
            val key = checkNotNull(rawPairs47.localKey(jpeg)) { "请选择联机导入的本机 JPEG" }
            val old = checkNotNull(completedTransferRecords().singleOrNull {
                it.status == "completed" && rawPairs47.localKey(Uri.parse(it.localPath)) == key
            }) { "缺少可信联机来源，请从相机卡选择原片" }
            val info = checkNotNull(rawInfo47(old.fileHandle)) { "未找到当时导入的相机文件" }
            check(info.size == old.fileSize && info.fileName.equals(old.fileName, true) &&
                info.format == CameraFileFormat.JPEG && usableCardFile47(info)) { "原 JPEG 信息不一致" }
            val serial = context.contentResolver.openInputStream(jpeg)?.use {
                ExifInterface(it).getAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER)
            }
            check(sameSerial47(serial, cameraReceiptScope()?.removePrefix("usb:"))) {
                "旧记录无法核实同一机身，请从相机卡手动选择原片"
            }
            RawSource47(session.digest, info, rawPairs47.sha(jpeg, ::checkSession))
        }
        fun guard() { checkSession(); verifySlot223(source.jpeg.storageId,original223) }
        guard()
        val pair = batch.locate(source,stamp)
        val raw = pair.raw
        if(target236!=null) {
            check(fileFingerprint(raw)==fileFingerprint(target236.raw) && !conflictingCapture159(raw,target236.raw) &&
                !conflictingCapture159(pair.jpeg,target236.jpeg)) { "已选择的 RAW 已变化，请刷新后重新选择" }
        }
        guard()
        queueMutex.withLock {
            check(!rawReading47 && currentTask == null && transferQueue.none {
                it.file.handle == raw.handle && it.status == TransferTaskStatus.PENDING
            }) { "相机正在传图，请稍后再补 RAW" }
            rawReading47 = true
        }
        try {
            // Verify the current card's JPEG bytes even when metadata matches.
            // Reused handles, replaced cards and reset file numbering are common.
            val dir = context.cacheDir
            check(dir.usableSpace >= maxOf(pair.jpeg.size, raw.size * 2)) { "空间不足，请预留 RAW 暂存与保存空间" }
            val proof = File.createTempFile("pair47-", ".jpg", dir)
            try {
                guard()
                val jpeg55=UsbReceiveProof55(session,pair.jpeg)
                check(downloadToFile(usbTransport, pair.jpeg, proof, proof55=jpeg55) { _, _ -> guard() }.isComplete &&
                    proof.length() == pair.jpeg.size && (jpeg55.take(batch.checkSession(),pair.jpeg,::guard)
                        ?: proof.inputStream().use { shaOfStream47(it, ::guard) }) == source.cameraSha) {
                    "原卡 JPEG 与导入时不一致，已拒绝配对"
                }
            } finally { proof.delete() }
            if (stamp == null) {
                stamp = rawPairs47.remember(jpeg, source, source.cameraSha)
                rawPairs47.verify(jpeg, stamp) { job.ensureActive() }?.let { return it }
            }
            guard()
            val temp = File.createTempFile("pair47-", ".nef", dir)
            try {
                val nef55=UsbReceiveProof55(session,raw)
                guard()
                progress(0L,raw.size)
                check(downloadToFile(usbTransport, raw, temp, proof55=nef55) { n, _ -> guard(); progress(n, raw.size) }.isComplete &&
                    temp.length() == raw.size) { "NEF 传输不完整，未保存" }
                val head = temp.inputStream().use { input ->
                    ByteArray(4).also { java.io.DataInputStream(input).readFully(it) }
                }
                check(rawSignature47(raw.fileName, "", head)) { "相机文件不是有效的 NEF 容器" }
                val streamed55=nef55.take(batch.checkSession(),raw,::guard)
                val digest = streamed55 ?: temp.inputStream().use { shaOfStream47(it, ::guard) }
                val priorSha56 = rawPairs47.expectedRawSha56(jpeg,stamp)
                check(priorSha56==null || priorSha56==digest) {
                    "相机 RAW 与最初已核验的原片不一致，未更新配对"
                }
                // Revalidate after any slow MediaStore copy or existing-file digest.
                suspend fun confirmSource() = batch.confirmSource49(
                    pair, stamp, { rawPairs47.source(jpeg) }, { rawPairs47.sha(jpeg, ::guard) }, ::guard
                )
                guard()
                if(local236!=null) {
                    check(local236.rawSha256==digest) { "相机 RAW 与本机原片内容不同，未更改本机配对" }
                    confirmSource()
                    check(rawPairs47.verify(jpeg, stamp, ::guard)==local236) { "本机配对已变化，请重新选择" }
                    return local236
                }
                // Pre-existing camera download, not a filename join. Reuse only
                // with the same bytes we just transferred. No second USB read.
                val hinted55=originals55.matching(intakeGeneration55(),raw,digest)?.let(Uri::parse)
                val existing = completedTransferRecords().singleOrNull {
                    it.status == "completed" && it.fileHandle == raw.handle && it.fileSize == raw.size &&
                        it.fileName.equals(raw.fileName, true)
                }?.let { Uri.parse(it.localPath) }
                for(candidate in listOfNotNull(existing,hinted55).distinctBy { rawPairs47.localKey(it) }) {
                    if(candidate.scheme!="content" || rawPairs47.localKey(candidate)==null)continue
                    val same = try { rawPairs47.sha(candidate, ::guard) == digest }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { false }
                    guard()
                    if (same && rawPairs47.existingNef47(candidate, raw.size)) {
                        confirmSource()
                        if(candidate!=existing &&
                            originals55.matching(intakeGeneration55(),raw,digest)!=candidate.toString())continue
                        rawPairs47.rememberNef(jpeg, stamp, StoredNef47(candidate, digest, raw.size, raw.fileName), raw)
                        return checkNotNull(rawPairs47.verify(jpeg, stamp, ::guard)) { "本地 NEF 已变更，请重试" }
                    }
                }
                val saved = saveFileToMediaStore(temp, raw.fileName, CameraFileFormat.RAW, location = destination62,
                    expectedSha55=streamed55, checkpoint47 = ::guard, beforePublish47 = { uri ->
                        confirmSource()
                        rawPairs47.rememberNef(jpeg, stamp, StoredNef47(uri, digest, raw.size, raw.fileName), raw)
                    })
                job.ensureActive()
                if (saved is SaveOutcome.Failed) error(saved.reason)
                val path = (saved as SaveOutcome.Saved).path
                runCatching { transferRepository.recordTransfer(raw.handle, raw.fileName, raw.size, path) }
                return checkNotNull(rawPairs47.verify(jpeg, stamp) { job.ensureActive() }) {
                    "RAW 已发布，但无法核验关联，请在图库确认"
                }.copy(reused = false)
            } finally { temp.delete() }
        } finally {
            withContext(NonCancellable) {
                queueMutex.withLock { rawReading47 = false }
                scope?.launch { processQueue() }
            }
        }
    }


    internal fun albumUsbGeneration(): Int? =
        usbPtpManager.sessionGeneration.takeIf { currentTransport() === usbTransport && usbPtpManager.isConnected() }

    // CaptureComplete does not always carry a handle. Share only a very recent enumeration
    // with auto-download, never its "already seen" cursor or its enqueue/de-duplication state.
    private val captureListMutex = Mutex()
    private data class HandleSample(val session: Int, val at: Long, val handles: List<Int>)
    private var lastSample: HandleSample? = null

    internal suspend fun captureHandles(session: Int, fresh: Boolean = false): List<Int> = withContext(Dispatchers.IO) {
        captureListMutex.withLock {
            if (session != albumUsbGeneration()) return@withLock emptyList()
            val now = android.os.SystemClock.elapsedRealtime()
            lastSample?.takeIf { !fresh && it.session == session && now - it.at < 350L }
                ?.let { return@withLock it.handles }
            val ids = withTimeoutOrNull(STORAGE_IDS_TIMEOUT_MS) { usbTransport.storageIds() }.orEmpty()
            if (session != albumUsbGeneration()) return@withLock emptyList()
            val handles = relistHandles(usbTransport, ids)
            ensureActive()
            if (session != albumUsbGeneration()) return@withLock emptyList()
            if (handles.isNotEmpty()) lastSample = HandleSample(session, now, handles)
            handles
        }
    }

    private var deferredSync: Job? = null
    private val recentInfoMutex = Mutex()
    private val recentInfo = linkedMapOf<Int, Pair<Long, CameraFile>>()
    private var infoSession = -1


    private val captureAcquisition = CaptureAcquisition(audit = { Timber.tag(TAG).d("intake: %s", it) })
    private val captureLifecycle = Any()
    private var boundCapture: CaptureBinding? = null
    private var intakeBindingVersion45 = -1L
    private val cameraEpoch = java.util.concurrent.atomic.AtomicLong(0)
    private val anonymousCaptureScope = java.util.UUID.randomUUID().toString()
    private val pending131 by lazy { UsbPending131(context.noBackupFilesDir,process131) }
    private val captureReceipts by lazy { context.getSharedPreferences("capture_intake_receipts", Context.MODE_PRIVATE) }

    private fun cameraReceiptScope(): String? = if (currentTransport() === usbTransport)
        usbPtpManager.deviceInfo.value?.serialNumber?.let { "usb:$it" }?.takeIf(::trustedSerial234) else null

    // Same delivery rules, independent bounded store. A weak serial must never
    // suppress a new visit or evict trusted, durable receipts.
    private val observed234=mutableMapOf<String,String>()
    private fun receiptKeys188(name:String,local:Boolean)=
        (if(local)observed234[name] else captureReceipts.getString(name,"")).orEmpty()
        .lineSequence().filter(String::isNotBlank).toCollection(linkedSetOf())

    private fun seenCaptureReceipts(local:Boolean=false): Set<String> = synchronized(captureReceipts) {
        val seen=receiptKeys188("v1",local)
        for(row in receiptKeys188("proof188",local))if((row.length==129 ||
            row.length==194 && row[129]==':') && row[64]==':'){
            val legacy=row.substring(0,64)
            if(legacy in seen) {
                seen+="188:$legacy"
                seen+=row.substring(65,129)
                if(row.length==194)seen+=row.substring(130)
                else {
                    seen+="old189:$legacy"
                    seen+="old189:"+row.substring(65)
                }
            }
        }
        seen
    }

    internal fun markCaptureReceipt(key: String?,legacy188:String?=null,file189:CameraFile?=null) {
        writeReceipt226(key,legacy188,file189,false)
    }

    private fun writeReceipt226(key:String?,legacy188:String?,file189:CameraFile?,durable:Boolean,local:Boolean=false):Boolean {
        if (key == null) return false
        return synchronized(captureReceipts) {
            val latest=receiptKeys188("v1",local)
            val coarse=legacy188 ?: key
            latest.remove(coarse)
            latest+=coarse
            while(latest.size>2048)latest.remove(latest.first())
            val rows=receiptKeys188("proof188",local)
            rows.removeAll { it.substringBefore(':') !in latest }
            if(legacy188!=null){
                val alias=parentAlias189(file189,legacy188)
                val prefix="$legacy188:$key"
                if(alias!=null)rows.remove(prefix)
                rows+=if(alias==null)prefix else "$prefix:$alias"
            }
            // Never represent a partially evicted family as a complete set of
            // exposures. Keep its v1 success for conservative fallback instead.
            while(rows.size>2048){
                val oldest=rows.firstOrNull{!it.startsWith("$coarse:")} ?: rows.first()
                val group=oldest.substringBefore(':')+":"
                rows.removeAll{it.startsWith(group)}
            }
            if(local) {
                observed234["v1"]=latest.joinToString("\n")
                observed234["proof188"]=rows.joinToString("\n")
                return@synchronized true
            }
            val edit = captureReceipts.edit().putString("v1",latest.joinToString("\n"))
                .putString("proof188",rows.joinToString("\n"))
            if(durable) edit.commit() else { edit.apply(); true }
        }
    }

    private fun captureWire(transport: CameraTransport): IntakeWire? =
        if (transport !== currentTransport() || !transport.isConnected) null
        else when (transport) {
            usbTransport -> IntakeWire(IntakeChannel.USB, usbPtpManager.sessionGeneration)
            ptpTransport -> IntakeWire(IntakeChannel.WIFI, ptpSession.connectGeneration)
            apTransport -> apConnection.session()?.let { IntakeWire(IntakeChannel.AP, it) }
            else -> null
        }

    private fun intakePort(transport: CameraTransport) = object : CaptureReadPort {
        override val wire get() = captureWire(transport)
        override suspend fun storages() = transport.captureRoster(PtpConstants.OP_GET_STORAGE_IDS, emptyList())
        override suspend fun objects(storage: Int) =
            transport.captureRoster(PtpConstants.OP_GET_OBJECT_HANDLES, listOf(storage, 0, 0))
        override suspend fun photo(handle: Int): CameraFile? {
            // Same metadata/special STA path used by gallery; the acquisition module
            // verifies it against its own raw per-card roster, never the gallery cursor.
            if (wire == null) return null
            // Session-bound; do not let a concurrent transport switch query the wrong camera.
            if (transport===usbTransport && settings.usbIntakeOnly)
                return transport.objectInfo(handle)?.let{parseObjectInfo(handle,it)}
            return fetchPhotoByHandle(handle)
        }
    }

    internal fun bindIntake(port: CaptureReadPort): CaptureBinding? = synchronized(captureLifecycle) {
        val wire = port.wire ?: return@synchronized null
        val switch=settings.usbIntakeEpoch45.value
        boundCapture?.takeIf { it.wire == wire && switch==intakeBindingVersion45 } ?: CaptureBinding(wire, cameraEpoch.incrementAndGet()).also {
            generation212.update { it + 1 }
            intakeBindingVersion45=switch
            captureAcquisition.bind(it)
            boundCapture = it
        }
    }

    internal suspend fun refreshCaptureIntake(bound: CaptureBinding, port: CaptureReadPort) =
        captureAcquisition.refresh(bound, port)

    internal fun receiveCaptureSignal(
        bound: CaptureBinding, code: Int, parameters: List<Int> = emptyList(), transaction: Int? = null,
        appCaptureStarted: Long? = null, receivedAt: Long = android.os.SystemClock.elapsedRealtimeNanos(),
    ): Boolean {
        val (active, frozen)=finishStore.captureSnapshot11()
        val eligible = if (receivedAt < active.since || (appCaptureStarted != null && appCaptureStarted < active.since))
            active.copy(enabled = false) else active
        val choice=frozen?.let{ CameraIntakeChoice11(it.first,it.second,AutoOutput.mode(settings.captureFormat),settings.savePath) }
        return captureAcquisition.receive(bound, code, parameters, transaction, eligible, settings.autoDownload, receivedAt,choice,choice?.destination ?: settings.savePath)
    }

    internal fun confirmCaptureShutter(bound: CaptureBinding, shot: CompletedShutter) =
        captureAcquisition.confirm(bound, shot)

    internal suspend fun processCaptureIntake(bound: CaptureBinding, port: CaptureReadPort,
        camera: String? = cameraReceiptScope()) {
        val active = finishStore.intakeState().first
        val files = captureAcquisition.drain(bound, port, active, settings.autoDownload)
        for ((eligibility, admitted) in files.groupBy { Triple(it.studioGeneration,it.download,it.choice) }) {
            val (studioGeneration,download,picked)=eligibility
            if (port.wire != bound.wire || cameraEpoch.get() != bound.epoch) return
            enqueueCameraIntake(CameraIntakeOrigin.CAPTURE, admitted.map { it.file }, camera, bound.epoch,
                studioGeneration, captureDownload = download, captureConnection = { port.wire == bound.wire },
                frozenChoice=picked,destinations62=admitted.downloadLocations62(),
                trustedCaptureEvents=admitted.mapNotNull{a->a.trustedExposure?.let{a.file.handle to it}}.toMap())
        }
    }

    // Camera shutter belongs to the photographer. This collector only reads USB
    // storage/object info and submits new files to the standard transfer queue.
    private suspend fun observeUsbIntake45() {
        combine(settings.usbIntakeEpoch45,usbPtpManager.usbState){epoch,state-> epoch to state}
            .collectLatest { (switch,connection) ->
                cardEvent55.incrementAndGet().also { generation212.update { it + 1 } }
                fun enabled()=settings.usbIntakeOnly && switch==settings.usbIntakeEpoch45.value
                _usbIntakeNotice.value=reconnect83.connection(switch,enabled(),
                    connection==com.nikonlink.app.device.usb.UsbConnectionState.CONNECTED)
                if(!enabled()){_usbIntakeStatus.value=UsbIntakeStatus.OFF;return@collectLatest}
                autoSyncJob?.cancel()
                finishStore.captureSnapshot11() // subscribe to previous edits before first USB exposure
                _usbIntakeStatus.value=UsbIntakeStatus.WAITING
                if(connection!=com.nikonlink.app.device.usb.UsbConnectionState.CONNECTED)return@collectLatest
                while(currentCoroutineContext().isActive && enabled() && usbPtpManager.isConnected()){
                    val port=intakePort(usbTransport)
                    val bound=bindIntake(port)
                    if(bound==null || usbPtpManager.previewActive) {
                        _usbIntakeStatus.value=UsbIntakeStatus.WAITING
                        delay(450)
                        continue
                    }
                    fun current()=enabled() && !usbPtpManager.previewActive &&
                        port.wire==bound.wire && cameraEpoch.get()==bound.epoch
                    val observed=reconnect83.open(bound.wire,port,::usbBody47,cardEvent55::get,::current)
                    val savedBody131=usbBody47()?.takeIf{it.session==bound.wire.connection}
                    val prior131=if(savedBody131==null)null else withContext(Dispatchers.IO){
                        pending131.notice(savedBody131,seenCaptureReceipts())
                    }
                    if(!current())continue
                    fun notices131(message:String?):String? =
                        listOfNotNull(message,prior131?.takeIf { savedBody131==usbBody47() })
                            .joinToString("\n").ifEmpty { null }
                    _usbIntakeNotice.value=notices131(observed.message())
                    val monitor=UsbIntakeMonitor(bound.wire,observed,android.os.SystemClock::elapsedRealtime,
                        snapshot={
                            val (activation,frozen)=finishStore.captureSnapshot11()
                            UsbChoice45(activation.generation.takeIf{activation.enabled},
                                CameraIntakeChoice11(frozen?.first,
                                    frozen?.second?:com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.LEGACY,
                                    AutoOutput.mode(settings.captureFormat),settings.savePath))
                        },selected=::current,witnessRead=observed::photo,notice={text->
                            if(current()) _usbIntakeNotice.value=notices131(observed.notice(text))
                        }) { files,choice,valid ->
                        enqueueCameraIntake(CameraIntakeOrigin.CAPTURE,files,epoch=bound.epoch,
                            studioGeneration=choice.generation,captureDownload=true,captureConnection=valid,
                            frozenChoice=choice.output,usbSession45=bound.wire.connection as Int)
                    }
                    coroutineScope {
                        val wake=kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
                        val events=launch(start=CoroutineStart.UNDISPATCHED){
                            usbPtpManager.events.collect{
                                if(!current225(it) || !current())return@collect
                                val signal = if(it.eventCode==CaptureAcquisition.STORE_ADDED ||
                                    it.eventCode==CaptureAcquisition.STORE_REMOVED) {
                                    // Invalidate in-flight reads first. No old scan may bind to
                                    // the new generation before the monitor revision advances.
                                    synchronized(swapped223) {
                                        if(!current() || !mark225(it))return@collect
                                        monitor.signal(it.eventCode,it.parameters)
                                    }.also { generation212.update { it + 1 } }
                                } else monitor.signal(it.eventCode,it.parameters)
                                if(signal)wake.trySend(Unit)
                            }
                        }
                        try {
                            _usbIntakeStatus.value=UsbIntakeStatus.INDEXING
                            finishStore.prepareUsbIntake45()
                            var signalled=false
                            while(isActive && current()){
                                val state=try { monitor.scan(signalled) }
                                    catch(e:CancellationException){throw e}
                                    catch(e:Exception){
                                        Timber.tag(TAG).w(e,"USB body capture will retry")
                                        UsbIntakeStatus.RETRYING
                                    }
                                if(!current())break
                                _usbIntakeNotice.value=notices131(observed.finish(state))
                                _usbIntakeStatus.value=state
                                signalled=withTimeoutOrNull(monitor.delayMillis(state)){wake.receive()}!=null
                                if(signalled)delay(160) // let file metadata settle, coalesce bursts
                            }
                        }finally{events.cancel();wake.close()}
                    }
                }
                if(enabled())_usbIntakeStatus.value=UsbIntakeStatus.WAITING
            }
    }

    // App and wire capture sources share a single bounded production event buffer. The
    // existing batching/idle behaviour is an I/O optimisation, never the capture boundary.
    private suspend fun observeNewPhotos() = coroutineScope {
        launch(Dispatchers.IO){observeUsbIntake45()}
        val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        fun wireEvent(code: Int, args: List<Int>, tid: Int, transport: CameraTransport, event:UsbPtpEvent?=null) {
            if(settings.usbIntakeOnly || event!=null && !current225(event))return
            if(event!=null && (code==CaptureAcquisition.STORE_ADDED ||
                    code==CaptureAcquisition.STORE_REMOVED)) {
                if(!mark225(event))return
                generation212.update { it + 1 }
            }
            val receivedAt = android.os.SystemClock.elapsedRealtimeNanos()
            val port = intakePort(transport)
            val bound = bindIntake(port) ?: return
            if (receiveCaptureSignal(bound, code, args, tid, receivedAt = receivedAt)) wake.trySend(Unit)
        }
        launch { usbPtpManager.events.collect { wireEvent(it.eventCode, it.parameters, it.transactionId, usbTransport,it) } }
        launch { ptpSession.events.collect { wireEvent(it.eventCode, it.parameters, it.transactionId, ptpTransport) } }
        launch { shooting.intakeShutters.collect { shot ->
            if(settings.usbIntakeOnly)return@collect
            val port = intakePort(currentTransport())
            if (port.wire != shot.wire) return@collect
            val bound = bindIntake(port) ?: return@collect
            confirmCaptureShutter(bound, shot)
            if (receiveCaptureSignal(bound, CaptureAcquisition.APP_COMPLETE, transaction = shot.transaction,
                    appCaptureStarted = shot.started)) wake.trySend(Unit)
        } }
        launch { combine(finishStore.intakeActivation,settings.usbIntakeEpoch45){active,_->active}.collectLatest { active ->
            if(settings.usbIntakeOnly)return@collectLatest
            if (!active.enabled && !settings.autoDownload) return@collectLatest
            val port = intakePort(currentTransport())
            bindIntake(port)?.let { refreshCaptureIntake(it, port) }
        } }
        for (ignored in wake) {
            delay(800)
            if(settings.usbIntakeOnly)continue
            shooting.shootingState.first { it == com.nikonlink.app.capture.ShootingState.IDLE }
            val port = intakePort(currentTransport())
            val bound = bindIntake(port) ?: continue
            try {
                for (shot in shooting.recentIntakeShutters(bound.wire)) confirmCaptureShutter(bound, shot)
                processCaptureIntake(bound, port)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "New photo intake failed")
            }
        }
    }

    /** Legacy backfill still uses the independent preference, partial photo list and cap. */
    fun scheduleAutoSync() {
        val switch=settings.usbIntakeEpoch45.value
        fun legacy()=!settings.usbIntakeOnly && switch==settings.usbIntakeEpoch45.value
        if(!legacy())return
        val active = currentTransport()
        val port = intakePort(active)
        val bound = bindIntake(port) ?: return
        autoSyncJob?.cancel()
        if (!shouldReceiveNewPhotos()) return
        val now = System.currentTimeMillis()
        val backfill = settings.autoDownload && now - lastAutoSyncAt >= AUTO_SYNC_DEBOUNCE_MS
        autoSyncJob = scope?.launch {
            launch { refreshCaptureIntake(bound, port) }
            if (!backfill || !legacy() || isPaused) return@launch
            try {
                if (active === usbTransport) {
                    delay(1200)
                    while (usbPtpManager.previewActive || hasPendingTransfers()) {
                        delay(750)
                        if (!legacy() || !settings.autoDownload || cameraEpoch.get() != bound.epoch || port.wire != bound.wire ||
                            isPaused) return@launch
                    }
                }
                val photos = fetchPhotoListDetailed().files
                if (legacy() && photos.isNotEmpty() && settings.autoDownload && port.wire == bound.wire &&
                    cameraEpoch.get() == bound.epoch) {
                    lastAutoSyncAt = now
                    enqueueCameraIntake(CameraIntakeOrigin.BACKFILL, photos, epoch = bound.epoch,
                        captureConnection = { legacy() && port.wire == bound.wire })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Auto backfill failed")
            }
        }
    }


    fun stop() {
        cardEvent55.incrementAndGet().also { generation212.update { it + 1 } }
        captureDownloads?.cancel()
        reconnect83.connection(settings.usbIntakeEpoch45.value,settings.usbIntakeOnly,false)
        _usbIntakeNotice.value=null
        _usbIntakeStatus.value=UsbIntakeStatus.OFF
        autoSyncJob?.cancel()
        deferredSync?.cancel()
        cancelTransfers131(false)
        scope = null
    }

    /**
     * 当前是否有原图批量传输在跑（PRD v2.2 G9）。
     *
     * 用途是让 UI 层在传输期间**让路**：缩略图（0x100A 小图 / 0x90C4 高清）与原图分块
     * 走的是同一条串行 PTP 命令通道，网格持续插队的请求会把「单张下载」的吞吐拖垮
     * —— 这就是「全屏页单张很快、网格批量下载每张都慢」的成因。
     * 关掉 [ConnFlags.TRANSFER_THUMB_YIELD] 后恒为 false，回到抢占通道的旧行为。
     */
    fun isBulkTransferRunning(): Boolean {
        if (!connFlags.isEnabled(ConnFlags.TRANSFER_THUMB_YIELD)) return false
        if (_transferState.value is TransferState.Downloading) return true
        // 队列里还有没开跑的任务：两张之间的空档（Completed / 重试 delay）不算「闲下来了」，
        // 否则缩略图会在每张缝隙里集体涌进来，等于没让路。
        return _queue.value.any { it.status == TransferTaskStatus.PENDING }
    }

    /**
     * USB 有线优先，其次 WiFi PTP；AP 直连会话在线时同样算有会话。
     */
    fun hasActiveSession(): Boolean {
        return usbPtpManager.isConnected() || ptpSession.isConnected() || apTransport.isConnected
    }

    /**
     * 获取相机存储卡照片列表
     * PRD 2.1: 浏览相机存储卡照片列表
     */
    suspend fun fetchPhotoList(
        onPage: ((List<CameraFile>) -> Unit)? = null
    ): List<CameraFile> = fetchPhotoListDetailed(onPage).files

    /**
     * 按需读取机内保护状态（PTP `0xDC03 ProtectionStatus`）。
     *
     * 普通 AP/USB/未锁 STA 的列表在 0x1008 / 0x9805 阶段已带回保护位；只有 STA
     * 「连接到电脑」的直读模式拿不到（0x1008/0x9805 被机身锁），需要走私有直读引擎
     * 的按需读取。返回空 Map = 当前通道读不到，调用方必须明确提示而不是当成"没保护"。
     */
    suspend fun fetchProtectionStatuses(files: List<CameraFile>): Map<Int, Int?> {
        val transport = currentTransport()
        if (!transport.isConnected || files.isEmpty()) return emptyMap()
        if (staDirect(transport)) {
            return withContext(Dispatchers.IO) {
                staAlbum.readProtection(files.map { it.handle })
            }
        }

        val known = files.mapNotNull { f ->
            f.protectionStatus?.let { f.handle to it }
        }.toMap()
        if (known.size == files.size) return known

        // 批量属性（0x9805）哪些列随机型而定；缺保护列时按需逐张 0x1008 补读。
        // 只读、限时、连续失败即收手；半份清单不作为结果，避免未知被当成未保护。
        return withContext(Dispatchers.IO) {
            val out = LinkedHashMap<Int, Int?>(known)
            var probes = 0
            var consecutiveFailures = 0
            val start = System.currentTimeMillis()
            for (f in files) {
                if (out.containsKey(f.handle)) continue
                if (System.currentTimeMillis() - start > PROTECT_FALLBACK_BUDGET_MS) break
                probes++
                val info = withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) {
                    runCatching { transport.objectInfo(f.handle) }.getOrNull()
                }
                val status = info?.let { parseObjectInfo(f.handle, it)?.protectionStatus }
                if (status == null) {
                    consecutiveFailures++
                    if (consecutiveFailures >= PROTECT_FAIL_BREAK) break
                } else {
                    consecutiveFailures = 0
                    out[f.handle] = status
                }
            }
            eventLogger.event(
                "protect_fallback",
                "requested" to files.size,
                "hits" to out.size,
                "probes_1008" to probes,
                "complete" to (out.size == files.size)
            )
            if (out.size == files.size) out else emptyMap()
        }
    }

    /**
     * 相册列表拉取结果（失败兜底所需的结构化信息）。
     * @param totalHandles 相机上报的对象句柄总数（0 = 相机在线但卡为空）
     * @param failedInfoCount ObjectInfo 读取失败的句柄数（>0 且 files 非空 = 部分失败）
     * @param transportOnline 拉取期间传输通道是否在线
     * @param breakerTripped 是否因「连续一整页零成功」提前收口（专项 v1 §3.4）。
     *   带默认值是为了不动既有构造调用 —— 语义上等价于旧的"跑完全部页"。
     * @param storeUnavailable 机身在**存储层**就报了 0x2013 存储不可用（专项 v1 §8.4 G4）。
     *   这一档与「卡是空的」必须分开：按规范 0x2013 不表示繁忙，重试等不来结果，
     *   唯一有用的是让用户去查卡。
     */
    data class PhotoListFetch(
        val files: List<CameraFile>,
        val totalHandles: Int,
        val failedInfoCount: Int,
        val transportOnline: Boolean,
        val breakerTripped: Boolean = false,
        val storeUnavailable: Boolean = false,
        /**
         * STA（「连接到电脑」）下机身锁住了相册读取，且私有直读命令也不可用。
         * 重试无效，文案要指向「改用热点直连 / USB」。
         */
        val staAccessLocked: Boolean = false
    ) {
        /** 通道在线、句柄有货却有读取失败且一无所获 = 整体失败（区别于「存储卡为空」与「全是不可展示格式」） */
        val totalFailure: Boolean get() =
            transportOnline && totalHandles > 0 && files.isEmpty() && failedInfoCount > 0

        /** 通道在线、句柄有货且全部读取成功，但没有任何可展示的照片/视频 */
        val nothingDisplayable: Boolean get() =
            transportOnline && totalHandles > 0 && files.isEmpty() && failedInfoCount == 0
        val partialFailure: Boolean get() = files.isNotEmpty() && failedInfoCount > 0
    }

    /**
     * 相册列表拉取（带失败统计）。
     *
     * 每个请求都有独立超时：单个坏句柄/一次链路抖动只损失该条（计入 failedInfoCount），
     * 不再允许把整页乃至整次加载拖死——旧版无任何超时与失败分类，一次 5s 级阻塞
     * 叠加全量句柄后表现就是「转圈永远不结束」。
     */
    /**
     * 抓取单张照片（v1.3.0 需求 5：逐张实时加载）。
     *
     * 供尼康私有事件 `0xC101 ObjectAddedInSDRAM` 使用：事件自带新对象句柄，
     * 只取这一张的 ObjectInfo 即可增量插入列表，**不必整表重拉**
     * （旧版每拍一张都走 objectHandles + 全量元数据，是"刷新慢/间歇"的另一半原因）。
     *
     * @return null = 该句柄不可用（目录对象 / 不支持的格式 / 链路抖动），
     *         调用方应回退到全量同步，保证不漏照片。
     */
    suspend fun fetchPhotoByHandle(handle: Int): CameraFile? {
        if (handle <= 0 || handle == PtpConstants.NIKON_EVENT_HANDLE_NONE) return null
        val transport = currentTransport()
        if (!transport.isConnected) return null
        if (staDirect(transport)) {
            return withContext(Dispatchers.IO) {
                runCatching { staAlbum.fileFor(handle) }
                    .onFailure { Timber.tag(TAG).d(it, "STA new-object build failed: $handle") }
                    .getOrNull()
            }
        }
        suspend fun fetch() = withContext(Dispatchers.IO) {
            val info = runCatching {
                withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) { transport.objectInfo(handle) }
            }.onFailure { Timber.tag(TAG).d(it, "New-object info fetch failed: $handle") }
                .getOrNull() ?: return@withContext null
            parseObjectInfo(handle, info)
        }
        if (transport !== usbTransport || !usbPtpManager.previewActive) return fetch()
        // The gallery and automatic capture consumers both receive ObjectAdded.
        // Reuse only that event's immutable metadata, never this cache for deletions.
        return recentInfoMutex.withLock {
            val session = usbPtpManager.sessionGeneration
            if (session != infoSession) {
                recentInfo.clear()
                infoSession = session
            }
            val now = android.os.SystemClock.elapsedRealtime()
            recentInfo[handle]?.takeIf { now - it.first < 1800 }?.let { return@withLock it.second }
            val file = fetch() ?: return@withLock null
            if (session != usbPtpManager.sessionGeneration) return@withLock null
            if (file.size > 0) recentInfo[handle] = now to file
            while (recentInfo.size > 64) recentInfo.remove(recentInfo.keys.first())
            file
        }
    }

    suspend fun fetchPhotoListDetailed(
        onPage: ((List<CameraFile>) -> Unit)? = null,
        onCount: ((Int) -> Unit)? = null
    ): PhotoListFetch {
        val transport = currentTransport()
        if (!transport.isConnected) {
            Timber.tag(TAG).w("No camera transport connected, cannot fetch photo list")
            return PhotoListFetch(emptyList(), 0, 0, transportOnline = false)
        }

        return withContext(Dispatchers.IO) {
            try {
                val generation = usbPtpManager.sessionGeneration
                val usbAlbum = transport === usbTransport && onCount != null
                val listingStart = android.os.SystemClock.elapsedRealtime()
                fun checkListing() {
                    ensureActive()
                    if (usbAlbum && generation != albumUsbGeneration())
                        throw CancellationException("USB album session changed")
                }
                fun record(stage: String, count: Int) {
                    if (usbAlbum) eventLogger.usbDiagnostics.metric("usb_gallery", arrayOf(
                        "stage" to stage, "session" to generation, "found" to count,
                        "ms" to android.os.SystemClock.elapsedRealtime() - listingStart,
                    ))
                }
                checkListing()
                val storageIds = runCatching {
                    withTimeoutOrNull(STORAGE_IDS_TIMEOUT_MS) { transport.storageIds() }
                }.getOrNull().orEmpty()
                checkListing()
                // 遍历所有存储（机身/双卡），避免只读第一张卡漏掉照片
                val perCard = storageIds.map { storageId ->
                    checkListing()
                    runCatching {
                        withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) { transport.objectHandles(storageId) }
                    }.getOrNull().orEmpty()
                }
                var handles = perCard.flatten().distinct()
                checkListing()
                if (handles.isEmpty()) {
                    handles = runCatching {
                        withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) {
                            transport.objectHandles(0xFFFFFFFF.toInt())
                        }
                    }.getOrNull().orEmpty()
                }
                checkListing()
                record("handles_ready", handles.size)
                onCount?.invoke(handles.size)
                if (transport === usbTransport && handles.isNotEmpty() && generation == usbPtpManager.sessionGeneration) {
                    usbListing = generation to handles.toSet()
                }
                Timber.tag(TAG).i("Found ${handles.size} objects on camera")
                // 专项 v1 §8.4 G4：机身在**存储层**就报了「不可用」时，后面的 ObjectInfo
                // 一定连着被拒 —— 2026-10-12 群友那份日志是 `0x1005 GetStorageInfo` 与
                // `0x1007 GetObjectHandles` 报 0x2013，紧跟 664 次 `0x1008` 被拒以 0x200F。
                // 0x2013 按规范不表示"存储繁忙"，所以这一档不排重试、也不进逐条抓取循环，
                // 直接把结论交给文案层：用户能做的是查卡，不是下拉。
                // 只在 WiFi(PTP/IP) 通道判定 —— USB 通道的拒绝码本轮还没接（§8.4 G2 备注）。
                val storeUnavailable = handles.isEmpty() && ptpSession.isConnected() &&
                    ptpSession.lastDataRejectCode == PtpConstants.RESPONSE_STORE_NOT_AVAILABLE
                if (storeUnavailable) {
                    eventLogger.event(
                        "meta_breaker",
                        "op" to "0x1007",
                        "code" to "0x2013",
                        "action" to "store_unavailable",
                        "handles_total" to 0
                    )
                    return@withContext PhotoListFetch(
                        emptyList(), 0, 0,
                        transportOnline = true, storeUnavailable = true
                    )
                }
                if (handles.isEmpty()) {
                    return@withContext PhotoListFetch(emptyList(), 0, 0, transportOnline = true)
                }

                // ---- STA 直读路径 ----
                // 「连接到电脑」模式下尼康把 0x1008/0x9805 锁成 0x200F（2026-10-18 Z30：31 个句柄
                // 全部被拒、熔断循环刷满日志）。先探测一次，锁住了就改用私有命令建列表。
                if (transport === ptpTransport && ptpSession.isStaSession) {
                    var access = staAlbum.probe(handles)
                    // 只列出了目录、一个照片句柄都没有（2026-10-19：注册后首轮只返回 0x11004000）：
                    // 不当空卡、不下结论，隔 2/4/8s 重列，期间出现照片就照常探测。
                    for (wait in STA_NO_MEDIA_RELIST_MS) {
                        if (access != StaDirectRead.Access.NO_MEDIA) break
                        delay(wait)
                        if (!transport.isConnected) break
                        handles = relistHandles(transport, storageIds)
                        eventLogger.event(
                            "sta_relist", "wait_ms" to wait, "handles" to handles.size,
                            "prefix" to StaDirectRead.prefixHistogram(handles)
                        )
                        access = if (handles.isEmpty()) StaDirectRead.Access.NO_MEDIA else staAlbum.probe(handles)
                    }
                    when (access) {
                        StaDirectRead.Access.NO_MEDIA -> {
                            // 重列三轮仍没有照片：按「无可展示内容」收口（文案：未发现可展示的照片或视频）
                            return@withContext PhotoListFetch(emptyList(), handles.size, 0, transportOnline = true)
                        }
                        StaDirectRead.Access.DIRECT -> {
                            val files = staAlbum.buildList(storageIds, handles)
                            onPage?.invoke(files)
                            return@withContext PhotoListFetch(
                                files, handles.size,
                                failedInfoCount = 0,
                                transportOnline = true,
                                staAccessLocked = files.isEmpty()
                            )
                        }
                        StaDirectRead.Access.UNAVAILABLE -> {
                            // 私有直读也不通：不再进逐条 0x1008 循环（只会再拒一整页），直接交给文案层
                            return@withContext PhotoListFetch(
                                emptyList(), handles.size, handles.size,
                                transportOnline = true, breakerTripped = true, staAccessLocked = true
                            )
                        }
                        StaDirectRead.Access.OBJECTINFO -> Unit // 固件没锁，走下面的老路径
                    }
                }

                var failedInfoCount = 0

                // #2296: on Z6II an all-card 0x9805 occupied USB for 2270 ms,
                // then still fell back to 0x1008. The USB gallery can instead
                // display a short prefix immediately. Keep the existing batch
                // path for background consumers, non-Z6II and other transports.
                val rowFirst = usbAlbum && usbPtpManager.isZ6II
                val result = mutableListOf<CameraFile>()
                var batchTried = false
                suspend fun batch(): PhotoListFetch? {
                    checkListing()
                    batchTried = true
                    val props = runCatching {
                        withTimeoutOrNull(BATCH_PROP_LIST_TIMEOUT_MS) {
                            if (rowFirst) usbPtpManager.getObjectPropList(allowCounted = true)
                            else transport.objectPropList()
                        }
                    }.getOrNull()
                    checkListing()
                    record("batch_ready", props?.size ?: 0)
                    if (props.isNullOrEmpty()) return null
                    val byHandle = props.associateBy { it.handle }
                    // Missing properties must not silently remove a tile already
                    // displayed or truncate the set used for mark reconciliation.
                    if (rowFirst && handles.any { byHandle[it]?.objectFormat == null }) return null
                    val batchFiles = handles.mapNotNull { h -> byHandle[h]?.let(::cameraFileFromProps) }
                        .filter { it.format != CameraFileFormat.OTHER }
                    if (batchFiles.isEmpty()) return null
                    if (rowFirst) {
                        if (batchFiles.any { it.fileName.isBlank() || it.size <= 0 }) return null
                        val visible = batchFiles.associateBy { it.handle }
                        if (result.any { old ->
                                val file = visible[old.handle]
                                file == null || file.size != old.size || file.fileName != old.fileName ||
                                    file.storageId != old.storageId
                            }) return null
                    }
                    checkListing()
                    if (result.isEmpty()) record("first_rows", batchFiles.size)
                    onPage?.invoke(batchFiles)
                    return PhotoListFetch(batchFiles, handles.size,
                        (handles.size - batchFiles.size).coerceAtLeast(0), transportOnline = true)
                }
                if (!rowFirst) batch()?.let { return@withContext it }

                var read = 0
                var breakerTripped = false
                // Until dates arrive, probe the newest object numbers first. All visible
                // items are re-ranked by their actual capture timestamp in the ViewModel.
                val ordered = if (onCount != null) newestObjectPages(perCard.filter { it.isNotEmpty() }.ifEmpty { listOf(handles) }, PAGE_SIZE)
                    else handles.chunked(PAGE_SIZE)
                val pages = if (rowFirst && ordered.first().size > 4)
                    listOf(ordered.first().take(4), ordered.first().drop(4)) + ordered.drop(1) else ordered
                for (page in pages) {
                    checkListing()
                    // Never park the warm stream behind the all-card transaction.
                    // Once the warm host expires, retain the large-card fast path.
                    if (!batchTried && read >= PAGE_SIZE && handles.size - read > PAGE_SIZE &&
                        !usbPtpManager.previewActive) batch()?.let { return@withContext it }
                    suspend fun info(handle: Int): CameraFile? {
                        checkListing()
                        val raw = runCatching {
                            withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) { transport.objectInfo(handle) }
                        }.getOrNull()
                        checkListing()
                        return raw?.let { parseObjectInfo(handle, it) }
                    }
                    val parsed = if (usbAlbum) page.map { info(it) } else coroutineScope {
                        val semaphore = Semaphore(OBJECT_INFO_CONCURRENCY)
                        page.map { handle ->
                            async(Dispatchers.IO) {
                                semaphore.acquire()
                                try { info(handle) } finally { semaphore.release() }
                            }
                        }.awaitAll()
                    }
                    read += page.size
                    failedInfoCount += parsed.count { it == null }
                    val pageFiles = parsed.filterNotNull().filter { it.format != CameraFileFormat.OTHER }
                    if (result.isEmpty() && pageFiles.isNotEmpty()) record("first_rows", pageFiles.size)
                    result.addAll(pageFiles)
                    onPage?.invoke(result.toList())
                    // 专项 v1 §3.4 熔断：一整页打下去**一条都没读到**、失败数已攒满一页 ——
                    // 继续往下就是重演 2026-10-11 那份真机日志：`0x1008` 被机身以
                    // 0x200F 连拒 **3007 次**（129s 内约 23 次/秒），同窗保活 0x90C8 却全绿，
                    // 说明机身是在「拒绝」而不是「没醒」，再打一整个卡也不会变结果，
                    // 反而把 3×512KB 日志环整个冲掉，连「相机为什么拒绝」的现场一起冲走。
                    // 判据只看结果、不猜原因：任何原因的连续全失败都不值得再打满一张卡。
                    // 页里混着成功（result 非空）时不触发，部分失败仍按 partialFailure 呈现。
                    // Keep 0x9805 as a bounded fallback if ObjectInfo itself is unavailable.
                    if (!batchTried && result.isEmpty() && (failedInfoCount >= PAGE_SIZE || read == handles.size))
                        batch()?.let { return@withContext it }
                    if (result.isEmpty() && failedInfoCount >= PAGE_SIZE) {
                        breakerTripped = true
                        eventLogger.event(
                            "meta_breaker",
                            "op" to "0x1008",
                            "count" to failedInfoCount,
                            "handles_total" to handles.size,
                            "action" to "halt"
                        )
                        break
                    }
                }
                PhotoListFetch(
                    result, handles.size, failedInfoCount,
                    transportOnline = true, breakerTripped = breakerTripped
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to fetch photo list")
                PhotoListFetch(emptyList(), 0, 0, transportOnline = transport.isConnected)
            }
        }
    }

    /** 重新列一次全部存储的对象句柄（与 fetchPhotoListDetailed 开头同口径）。 */
    private suspend fun relistHandles(transport: CameraTransport, storageIds: List<Int>): List<Int> {
        val listed = storageIds.flatMap { storageId ->
            runCatching {
            currentCoroutineContext().ensureActive()
                withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) { transport.objectHandles(storageId) }
            }.getOrNull().orEmpty()
        }.distinct()
        if (listed.isNotEmpty()) return listed
        currentCoroutineContext().ensureActive()
        return runCatching {
            withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) { transport.objectHandles(0xFFFFFFFF.toInt()) }
        }.getOrNull().orEmpty()
    }

    /**
     * 获取缩略图：优先 Nikon 高清缩略图（0x90C4），失败回退标准 0x100A。
     *
     * 标准 GetThumb 只返回 ~160×120 的小图，拉伸到相册网格（每格 300px+）必然模糊；
     * 0x90C4 返回机身生成的大预览（不支持的机型返回错误响应，自动回退，行为不劣于旧版）。
     * 两级请求各自带兜底超时：高清缩略图不可达时快速回退小图，网格不会因单格卡死。
     */
    suspend fun fetchThumbnail(handle: Int): ByteArray? {
        if (staDirect()) {
            return withContext(Dispatchers.IO) {
                runCatching { staAlbum.hdPreview(handle) }
                    .onFailure { Timber.tag(TAG).d(it, "STA hd preview failed handle=$handle") }
                    .getOrNull()
            }
        }
        return withContext(Dispatchers.IO) {
            try {
                val transport = currentTransport()
                val jpeg = withTimeoutOrNull(THUMBNAIL_TIMEOUT_MS) { transport.largeThumbnail(handle) }
                    ?.takeIf { isPlausibleJpeg(it) }
                    ?: withTimeoutOrNull(THUMBNAIL_TIMEOUT_MS) { transport.thumbnail(handle) }
                    ?: return@withContext null
                // Do not add an object read to fast tiles. Only ask for a short header
                // once the visible HD upgrade is underway and the camera is idle.
                if (PhotoOrientation.read(jpeg) != null || hasPendingTransfers() || transport !== currentTransport())
                    return@withContext jpeg
                val head = try { transport.partialObject(handle, 0, 8192) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                val orientation = head?.let { PhotoOrientation.read(it) } ?: return@withContext jpeg
                if (orientation in 5..8) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
                    if (opts.outHeight > opts.outWidth) return@withContext jpeg
                }
                PhotoOrientation.tag(jpeg, orientation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).e(e, "Failed to fetch thumbnail for handle=$handle")
                null
            }
        }
    }

    /** 粗验 JPEG 载荷：SOI 标记 + 大于标准小缩略图的体量（防止把错误数据当图缓存） */
    private fun isPlausibleJpeg(data: ByteArray): Boolean {
        return data.size > 2048 &&
            data.size >= 2 &&
            (data[0].toInt() and 0xFF) == 0xFF && (data[1].toInt() and 0xFF) == 0xD8
    }

    /**
     * 快图通道：只取标准 GetThumb（0x100A 小图），用于**渐进式首屏**。
     *
     * 0x100A 是机身预生成的 ~160×120 小图，体积通常只有几 KB，单张往返远快于
     * 0x90C4 高清预览（数百 KB）。渐进式策略先用它把网格填满、消除转圈，
     * 再由 [fetchThumbnail] 在后台升级为高清——**最终展示仍是高清，画质不降低**，
     * 只是把「等待高清」从阻塞式改成后台替换式。
     */
    suspend fun fetchThumbnailFast(handle: Int): ByteArray? {
        if (staDirect()) {
            return withContext(Dispatchers.IO) {
                runCatching { staAlbum.thumbnail(handle) }
                    .onFailure { Timber.tag(TAG).d(it, "STA thumbnail failed handle=$handle") }
                    .getOrNull()
            }
        }
        return withContext(Dispatchers.IO) {
            try {
                withTimeoutOrNull(THUMBNAIL_FAST_TIMEOUT_MS) { currentTransport().thumbnail(handle) }
                    ?.takeIf { it.size > 256 && it.size >= 2 && (it[0].toInt() and 0xFF) == 0xFF && (it[1].toInt() and 0xFF) == 0xD8 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).d("fast thumbnail failed handle=$handle: ${e.message}")
                null
            }
        }
    }

    /**
     * 下载原图成功后，从本地文件生成高清缩略图（长边 ≤ 1024）回填两级缓存。
     * 仅处理 JPEG（RAW/视频交给既有本地相册 MediaStore 通道）；失败静默，
     * 相册网格继续用 PTP 缩略图，不影响下载主流程。
     */
    private fun regenerateThumbnailFromLocal(handle: Int, localFile: File) {
        if (!localFile.exists() || localFile.length() == 0L) return
        try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(localFile.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) > 1024) sample *= 2
            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = android.graphics.BitmapFactory.decodeFile(localFile.absolutePath, options)
                ?: return
            val bitmap = PhotoOrientation.apply(raw, localFile.inputStream().use { PhotoOrientation.read(it) })
            if (bitmap !== raw) raw.recycle()
            thumbnailCache.putBitmap(handle, bitmap)
            _thumbnailUpgrades.tryEmit(handle)
            // 磁盘缓存同步覆盖为高清版本，二次进相册不再回退 PTP 小图
            runCatching {
                java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                    thumbnailCache.diskFile(handle).writeBytes(out.toByteArray())
                }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Regenerate thumbnail failed for handle=$handle")
        }
    }

    /**
     * 从相机**最近一张 JPEG** 的 EXIF 读取镜头品牌/型号。
     *
     * 为什么必须读照片：Nikon 的 PTP 镜头属性只有 LensID 与焦距/光圈规格，
     * 没有品牌字符串；规格表也无法覆盖所有副厂镜头。机身写入 JPEG 的
     * LensMake/LensModel 是更可靠的来源。
     *
     * 只读每个候选对象的前 128KB（GetPartialObject），不下载整张原图；
     * 最近的对象可能是 NEF，向后最多看 10 个，遇到第一张有镜头信息的 JPEG 即返回。
     * 任何一步失败都返回 null，调用方保留规格回退，不阻塞设备页。
     */
    suspend fun readLatestPhotoLensExif(): CameraLensExif? = withContext(Dispatchers.IO) {
        lensExifMutex.withLock<CameraLensExif?> {
            val transport = currentTransport()
            if (!transport.isConnected) return@withLock null

            val handles = withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) {
                transport.objectHandles(0xFFFFFFFF.toInt())
            }?.takeIf { it.isNotEmpty() } ?: withTimeoutOrNull(OBJECT_HANDLES_TIMEOUT_MS) {
                transport.storageIds().firstOrNull()?.let { transport.objectHandles(it) }
            }?.takeIf { it.isNotEmpty() } ?: return@withLock null

            for (handle in handles.asReversed().take(LENS_EXIF_SCAN_LIMIT)) {
                val infoBytes = withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) {
                    transport.objectInfo(handle)
                } ?: continue
                val file = parseObjectInfo(handle, infoBytes) ?: continue
                if (file.format != CameraFileFormat.JPEG) continue

                val head = withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) {
                    transport.partialObject(handle, 0, LENS_EXIF_HEAD_BYTES)
                } ?: continue
                val parsed: CameraLensExif? = runCatching {
                    val exif = ExifInterface(head.inputStream())
                    val make = exif.getAttribute(ExifInterface.TAG_LENS_MAKE)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    val model = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    if (make == null && model == null) null else CameraLensExif(make, model)
                }.getOrNull()
                if (parsed != null) {
                    Timber.tag(TAG).i(
                        "Lens EXIF from latest photo handle=$handle make=%s model=%s",
                        parsed.make, parsed.model
                    )
                    return@withLock parsed
                }
            }
            null
        }
    }

    /**
     * 下载完整照片
     * PRD 2.1: 选择性下载原图
     * 全链路优化: USB 优先 + 失败自动回退另一通道；失败原因中文化；状态不卡死
     */
    suspend fun downloadPhoto(
        file: CameraFile,
        onProgress: ((Long, Long) -> Unit)? = null,
        targetFile: File? = null,
        automatic: AutoOutput? = null,
        destination62: String = automatic?.originalDestination ?: settings.savePath,
    ): TransferResult = downloadBound185(file,onProgress,targetFile,automatic,destination62,null)

    private suspend fun downloadBound185(
        file: CameraFile, onProgress: ((Long, Long) -> Unit)?, targetFile: File?,
        automatic: AutoOutput?, destination62: String, stamp185: UsbEpoch185?,
        owner186: TransferTask? = null,
        decided228: ((TransferResult) -> Unit)? = null,
    ): TransferResult {
        if (!hasActiveSession()) {
            postMessage("相机未连接，无法下载")
            _transferState.value = TransferState.Idle
            resetTransferSpeed()
            return TransferResult.Failed("相机未连接")
        }

        val session=automatic?.usbSession45
        val primary=if(session!=null)usbTransport else currentTransport()
        val route=if(session!=null)null else manualEpoch186(primary) ?: return changed186()
        if(route!=null && owner186!=null) {
            if(owner186.manual186?.let{it!=route}==true)return changed186()
            owner186.manual186=route
        }
        if (targetFile == null) resetTransferSpeed()
        accountBytes(0)
        _transferState.value = TransferState.Downloading(file, targetFile?.length() ?: 0L, file.size)

        return withContext(Dispatchers.IO) {
            val tempDir = File(context.cacheDir, "n-link_transfer").apply { mkdirs() }
            // Direct downloads carry no queue ownership. Never adopt a previous
            // caller's partial file, even if its length already matches.
            val tempFile = when {
                owner186!=null -> owner186.bindManual186(tempDir)
                targetFile==null -> usbTicketFile46(tempDir,null)
                session!=null && stamp185!=null -> targetFile
                java.nio.file.Files.isRegularFile(targetFile.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                    targetFile.length()==0L -> targetFile
                java.nio.file.Files.exists(targetFile.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) ->
                    return@withContext changed186()
                else -> targetFile
            }
            if(session!=null && (!usbPtpManager.isConnected() || session!=usbPtpManager.sessionGeneration ||
                    (stamp185!=null && stamp185!=usbEpoch185()))) {
                _transferState.value = TransferState.Idle
                resetTransferSpeed()
                return@withContext TransferResult.Failed("USB 连接已变化，请接回原相机重试或在图库手动选择")
            }
            var success=false
            val result = try {
                downloadVia(primary,file,tempFile,onProgress,targetFile!=null,automatic,destination62,stamp185,route,decided228)
                    .also { success=it is TransferResult.Success }
            } finally {
                if(!success && owner186==null && targetFile==null)tempFile.delete()
            }
            // No common durable camera receipt currently exists for USB and Wi-Fi.
            // A second channel being online cannot authorize a second GetObject.
            if(result is TransferResult.Failed && !result.sourceChanged166 && !result.uncertain228 && session==null &&
                (manualEpoch186(primary)!=route || fallbackOf(primary)!=null)) {
                _transferState.value = TransferState.Idle
                resetTransferSpeed()
                return@withContext TransferResult.Failed(
                    result.reason+"。无法跨连接确认同一相机与文件，请刷新相机卡并重新选择",sourceChanged166=true)
            }
            if (result !is TransferResult.Success) {
                _transferState.value = TransferState.Idle
                resetTransferSpeed()
            }
            result
        }
    }

    /**
     * 仅下载到 App 缓存目录，不写入系统相册。
     * 用于后台快门次数查询等无感导出场景。
     */
    suspend fun downloadPhotoToCache(file: CameraFile, targetFile: File): Boolean {
        if (!hasActiveSession()) return false
        return withContext(Dispatchers.IO) {
            try {
                val transport = currentTransport()
                if (!transport.isConnected) return@withContext false
                targetFile.parentFile?.mkdirs()
                downloadToFile(transport, file, targetFile).isComplete
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Download photo to cache failed: ${file.fileName}")
                false
            }
        }
    }

    /**
     * 只读对象的前 [maxBytes] 字节，用于「只要 EXIF、不要图像数据」的场景（快门次数解析）。
     *
     * 走标准 PTP `GetPartialObject`(0x101B)：45MB 的 NEF 只需 1MB 就能覆盖 EXIF 与 MakerNote
     * （真机实测 MakerNote 落在文件头 0.8~29KB 区间），既避开 WiFi 通道的整文件超时，
     * 也避开把整个 RAW 塞进内存。
     *
     * 返回 null 表示这次拿不到（机身不支持、事务失败、断连），调用方应回退整文件下载。
     */
    suspend fun readObjectHead(file: CameraFile, maxBytes: Int): ByteArray? {
        if (!hasActiveSession()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val transport = currentTransport()
                if (!transport.isConnected) return@withContext null
                transport.partialObject(file.handle, 0, maxBytes)
            }.onFailure {
                Timber.tag(TAG).d(it, "readObjectHead failed: %s", file.fileName)
            }.getOrNull()
        }
    }

    /** 单通道下载实现：传输 → 保存 MediaStore → 记录去重 */
    private suspend fun downloadVia(
        transport: CameraTransport,
        file: CameraFile,
        tempFile: File,
        onProgress: ((Long, Long) -> Unit)?,
        batched: Boolean,
        automatic: AutoOutput?,
        destination62: String,
        stamp185: UsbEpoch185? = null,
        route186: ManualEpoch186? = null,
        decided228: ((TransferResult) -> Unit)? = null,
    ): TransferResult {
        if(route186!=null && manualEpoch186(transport)!=route186)return changed186()
        if (!transport.isConnected) {
            return TransferResult.Failed("相机未连接")
        }
        eventLogger.event(
            "download_start",
            "handle" to file.handle,
            "name" to file.fileName,
            "size" to file.size,
            "channel" to channelName(transport)
        )
        val startMs = System.currentTimeMillis()
        var transferBytes = file.size
        // 口径：单个对象从「发出 GetObject」到「落终态」的耗时与结果（文档 §2）
        fun recordTransfer(outcome: String) = baselineMetrics.recordTransfer(
            BaselineMetrics.TransferSample(
                channel = channelName(transport),
                bytes = transferBytes,
                elapsedMs = System.currentTimeMillis() - startMs,
                outcome = outcome
            )
        )
        // 整段下载期间放宽命令通道超时，并让心跳/event 静默豁免判死。
        // 不能只依赖单条分块命令的 bulkDepth：分块间隙会归零，长视频仍会被自己掐断。
        val rawPairBody47 = if (transport === usbTransport && file.format == CameraFileFormat.JPEG &&
            automatic?.manualCopy != true && (automatic?.recipe == null || automatic.studioQueue || automatic.preserveOriginal))
            usbBody47() else null
        transport.setBulkTransferActive(true)
        return try {
            if (tempFile.length() > file.size) {
                tempFile.delete()
            }

            val quickNef = automatic.mayExtractNef45(file,transport===usbTransport)
            var accounted = tempFile.length()
            val generation55=if(transport===usbTransport && automatic?.usbSession45!=null &&
                !automatic.studioQueue && !automatic.preserveOriginal && !automatic.manualCopy &&
                automatic.recipe==null && !quickNef && (file.format==CameraFileFormat.JPEG ||
                    file.format==CameraFileFormat.RAW && automatic.nef && !automatic.jpeg))
                intakeGeneration55()?.takeIf { it.usb.session==automatic.usbSession45 && it.camera==automatic.captureEpoch }
                else null
            val tap55=generation55?.let { UsbReceiveProof55(it.usb,file) }
            val outcome = downloadToFile(transport, file, tempFile, quickNef,tap55,stamp185) { received, total ->
                val resolvedTotal = resolveProgressTotal(if (quickNef) total else file.size, total, received)
                onProgress?.invoke(received, resolvedTotal)
                _transferState.value = TransferState.Downloading(file, received, resolvedTotal)
                accountBytes((received - accounted).coerceAtLeast(0))
                accounted = received
            }

            if (automatic?.usbSession45!=null && automatic.usbSession45!=usbPtpManager.sessionGeneration) {
                tempFile.delete()
                return TransferResult.Failed("USB 收片连接已变化，未保存不完整文件")
            }
            if(route186!=null && manualEpoch186(transport)!=route186)return changed186()
            if (quickNef) transferBytes = tempFile.length()
            if (!outcome.isComplete) {
                // FR-05 验收③：「机身续传范围之外」与「链路断了」必须分开说 ——
                // 前者重连一万次也不会好，得知道为什么；后者才是可以重试的。
                // FR-50：分类码不变（日志/原因码契约），用户文案统一走纯函数，
                // 补上「已出 N/M + 百分比 + 可否续传」，协议上限与链路中断仍分开说。
                val reasonCode = if (outcome == DownloadOutcome.BeyondResumeRange) "no_resume" else "incomplete"
                val userText = TransferFailureBrief.text(outcome, tempFile.length(), file.size)
                Timber.tag(TAG).w("Incomplete transfer (%s): ${tempFile.length()}/${file.size} via ${channelName(transport)}", reasonCode)
                recordTransfer(reasonCode)
                eventLogger.event("download_fail", "handle" to file.handle, "reason" to reasonCode)
                return TransferResult.Failed(userText)
            }

            val intakeSession=automatic?.usbSession45
            var jpegInfo47: CameraFile? = null
            if(intakeSession!=null) {
                val actual=withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS) {
                    transport.objectInfo(file.handle)?.let{parseObjectInfo(file.handle,it)}
                }
                jpegInfo47 = actual
                if((stamp185!=null && stamp185!=usbEpoch185()) ||
                    (automatic.legacyReceipt188!=null && actual?.captureProof158.isNullOrBlank()) ||
                    !acceptsUsbDownload46(file,actual,tempFile.length(),quickNef,intakeSession,
                        usbPtpManager.sessionGeneration.takeIf{usbPtpManager.isConnected()})) {
                    tempFile.delete()
                    recordTransfer("intake_identity_changed")
                    return TransferResult.Failed("下载后无法核实同一相机文件，未保存。请在图库核对并重试")
                }
            }

            if (rawPairBody47 != null && jpegInfo47 == null && rawPairBody47 == usbBody47()) {
                jpegInfo47 = try { rawInfo47(file.handle) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
            // Explicit card JPEG downloads have no automatic USB session. Do not bind
            // or publish a replacement observed after the transfer. Missing optional
            // metadata still permits a normal download without creating a RAW link.
            if(rawPairBody47!=null && intakeSession==null) {
                val observed=jpegInfo47
                if(rawPairBody47!=usbBody47() || observed!=null && (
                        observed.handle!=file.handle || observed.format!=CameraFileFormat.JPEG ||
                        observed.fileName!=file.fileName || (file.formatCode!=0 && observed.formatCode!=0 && observed.formatCode!=file.formatCode) ||
                        (file.storageId!=0 && observed.storageId!=file.storageId) ||
                        (observed.size>0 && observed.size!=tempFile.length()) ||
                        ((file.captureTimeMillis?:0L)>0L && (observed.captureTimeMillis?:0L)>0L &&
                            file.captureTimeMillis!=observed.captureTimeMillis) ||
                        conflictingCapture159(file,observed))) {
                    tempFile.delete()
                    recordTransfer("jpeg_identity_changed")
                    return TransferResult.Failed("相机 JPEG 来源已变化，未保存。请刷新相机卡并重新选择",sourceChanged166=true)
                }
            }
            // STA 直读模式的列表用的是占位名，落相册前从文件头补出真实卡内编号
            val saveName = if (staDirect(transport)) {
                runCatching { staAlbum.resolveFileName(file) }.getOrDefault(file.fileName)
            } else {
                file.fileName
            }
            if(route186!=null && manualEpoch186(transport)!=route186)return changed186()
            val streamed55=if(tap55!=null && jpegInfo47!=null && generation55==intakeGeneration55()){
                val owner=currentCoroutineContext().job
                tap55.take(usbBody47(),jpegInfo47){owner.ensureActive()}
            }else null
            val receivedNs = android.os.SystemClock.elapsedRealtimeNanos()
            val receivedAt = receivedNs / 1_000_000L
            _transferState.value = TransferState.Downloading(file, tempFile.length(), transferBytes, processing = true)
            val task186=if(stamp185!=null && transport===usbTransport && !quickNef &&
                automatic?.studioQueue==true && file.format==CameraFileFormat.RAW)
                queueMutex.withLock { currentTask?.takeIf { it.tempFile===tempFile && it.file===file } }
                else null
            val part186=if(task186!=null && stamp185!=null)
                com.nikonlink.app.camera.gallery.studio.finish.OwnedPart186.offer(
                    File(context.cacheDir,"n-link_transfer"),task186,stamp185,
                    {usbPtpManager.isConnected() && stamp185==usbEpoch185()}) else null
            overlapNextPhoto(batched && transport === usbTransport, file, tempFile) {
                val journal49 = automatic?.studioQueue == true && automatic.recipe != null && !automatic.preserveOriginal
                val save = if (automatic != null) {
                    val camera49 = if (journal49 && rawPairBody47 != null)
                        CameraJpeg49.confirmed(rawPairBody47, usbBody47(), file, jpegInfo47, saveName, tempFile.length())
                    else null
                    saveAutomatic(tempFile, file, saveName, automatic,receivedNs,camera49,streamed55,part186)
                } else {
                    val renderAt = android.os.SystemClock.elapsedRealtime()
                    val prepared = prepareFileToSave(tempFile, file)
                    logPreparation("prepare", renderAt)
                    try { saveFileToMediaStore(prepared, saveName, file.format, destination62) }
                    finally { if (prepared !== tempFile) prepared.delete() }
                }
                // A canceled withContext can discard the return value on the way out.
                // Latch only this attempt's committed or unresolved publication outcome.
                if (decided228 != null) when (save) {
                    is SaveOutcome.Saved -> decided228(TransferResult.Success(save.path))
                    is SaveOutcome.Failed -> if (save.uncertain228)
                        decided228(TransferResult.Failed(save.reason, uncertain228=true))
                }
                if (batched) eventLogger.event("photo_publish", "ms" to
                    (android.os.SystemClock.elapsedRealtime() - receivedAt), "bytes" to transferBytes,
                    "batch_bps" to throughput.add(android.os.SystemClock.elapsedRealtime(), 0).average,
                    "preview" to usbPtpManager.previewActive, "usb" to (transport === usbTransport),
                    "saved" to (save is SaveOutcome.Saved),"owned186" to (part186?.retired==true))
                val savedPath = (save as? SaveOutcome.Saved)?.path
                if (savedPath != null) {
                    // Durable captures already persisted their scoped identity before acknowledging.
                    if (!journal49 && rawPairBody47 != null && rawPairBody47 == usbBody47()) {
                        try {
                            val actual = jpegInfo47
                            if (actual != null && (file.captureProof158==null || actual.captureProof158!=null) &&
                                CameraJpeg49.confirmed(rawPairBody47,usbBody47(),file,actual,saveName,tempFile.length())!=null) {
                                val sha = streamed55 ?: tempFile.inputStream().use { shaOfStream47(it) }
                                rawPairs47.remember(Uri.parse(savedPath), RawSource47(rawPairBody47.digest, actual, sha))
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { Timber.tag(TAG).w("JPEG saved without RAW pairing proof") }
                    }
                    // 已下载原图 → 用原图生成高清缩略图回填缓存（0x90C4/0x100A 的小图从此不再展示）。
                    // 挪到关键路径之外：全尺寸 JPEG 解码 + 缩放重编码要几百毫秒，串行卡在
                    // 队列里就是「批量下载每张都慢一截」的一部分，而它只影响相册显示质量。
                    // Avoid another full decode during live view. Separate the thumbnail source
                    // from the resume file before another explicit export can start.
                    val thumbSource = File(tempFile.parentFile, "thumb_" + java.util.UUID.randomUUID() + ".bin")
                    if (file.format == CameraFileFormat.JPEG && !usbPtpManager.previewActive &&
                        tempFile.renameTo(thumbSource)) {
                        val job = scope?.launch(Dispatchers.IO) { regenerateThumbnailFromLocal(file.handle, thumbSource) }
                        if (job == null) thumbSource.delete() else job.invokeOnCompletion { thumbSource.delete() }
                    } else if(part186?.retired!=true)tempFile.delete()
                    val storedName = if (automatic?.jpeg == true && !automatic.nef && !automatic.studioQueue && !automatic.preserveOriginal)
                        automatic.jpegName(saveName) else file.fileName
                    val storedSize = (save as SaveOutcome.Saved).size
                    // The item has already been published or durably journaled. A failed
                    // receipt write must not retry GetObject or create another media row.
                    try {
                        val proof=save.pending230
                        if(proof==null)writeReceipt226(automatic?.captureReceipt,automatic?.legacyReceipt188,file,false,automatic.volatile234())
                        else {
                            check(writeReceipt226(automatic?.captureReceipt,automatic?.legacyReceipt188,file,true,automatic.volatile234()))
                            proof.release()
                        }
                    } catch (e:Exception) {
                        Timber.tag(TAG).w(e,"Saved item missing capture receipt")
                        // Use the immutable ticket's original proof even if the USB camera
                        // has since changed. Retry persistence once, never the download.
                        val durable = try {
                            writeReceipt226(automatic?.captureReceipt,automatic?.legacyReceipt188,file,true,automatic.volatile234())
                        } catch (_:Exception) { false }
                        if(durable)save.pending230?.release()
                        if (!durable) postMessage("已接收，但收片记录不完整，再次下载前请检查本地图库")
                    }
                    if(!save.privateSource) {
                        // MediaStore already confirmed publication. A later index write
                        // failure is not a transport failure. Never repeat GetObject.
                        withContext(NonCancellable) {
                            try {
                                transferRepository.recordTransfer(file.handle, storedName, storedSize, savedPath)
                                if (automatic?.manualCopy != true)
                                    historyDaoOrNull()?.promoteOriginal(file.handle, storedName, storedSize, savedPath)
                            } catch (e:Exception) {
                                Timber.tag(TAG).w(e,"Published file missing transfer history")
                                // Flush only the existing per-camera capture proof on this
                                // exceptional path. Never fabricate one from a file handle.
                                val confirmed = try {
                                    writeReceipt226(automatic?.captureReceipt,automatic?.legacyReceipt188,file,true,automatic.volatile234())
                                } catch (_:Exception) { false }
                                postMessage(if(confirmed) "已保存，但未能更新传输记录，请在本地图库查看"
                                    else "已保存，但传输记录不完整，再次下载前请检查本地图库")
                            }
                        }
                    }
                    if (file.isPhoto && automatic?.manualCopy != true) {
                        // The file or journal is committed. This call updates only the film
                        // projection. Keep real cancellation and pipeline admission separate.
                        try {
                            finishStore.arrive(Uri.parse(savedPath),storedName)
                        } catch (e:Exception) {
                            currentCoroutineContext().ensureActive()
                            Timber.tag(TAG).w(e,"Could not refresh film after saving")
                            postMessage("$storedName 已接收，但未能刷新胶片列表，请从本地图库查看")
                        }
                    }
                    if (automatic == null) runCatching {
                        finishStore.pipeline.onPhotoDownloaded(
                            Uri.parse(savedPath), saveName, file.captureTimeMillis, batched,
                        )
                    }.onFailure { Timber.tag(TAG).w(it, "Studio admission failed") }
                    queueMutex.withLock {
                        currentTask?.takeIf { it.file === file && it.tempFile === tempFile }?.let {
                            it.outputPath = savedPath
                            publishQueue()
                        }
                    }
                    if (_queue.value.none { it.status == TransferTaskStatus.PENDING }) {
                        _transferState.value = TransferState.Completed(file)
                        if (batched && transport === usbTransport) {
                            val (bytes, elapsed) = throughput.totals(android.os.SystemClock.elapsedRealtime())
                            eventLogger.event("usb_batch_rate", "bytes" to bytes, "ms" to elapsed,
                                "preview" to usbPtpManager.previewActive)
                        }
                        resetTransferSpeed()
                    }
                    recordTransfer("ok")
                    var msg = "已保存: $storedName"
                    eventLogger.event(
                        "download_done",
                        "handle" to file.handle,
                        // 记实际落相册的名字：STA 直读下列表名是占位名，落盘前会从文件头补真名
                        "name" to saveName,
                        "list_name" to file.fileName.takeIf { it != saveName },
                        "size" to file.size,
                        "path" to savedPath
                    )
                    // 2.4GHz 链路下的速度提示：大文件传输在 5GHz 可提升 2-5 倍
                    val freq = wifiManager.wifiFrequencyMhz.value
                    if (ptpTransport.isConnected && freq in 2400..2495) {
                        msg += "\n当前 2.4GHz 链路，可在设置开启 5GHz 优先提升下载速度"
                    }
                    if (!batched) postMessage(msg)
                    if(streamed55!=null && file.format==CameraFileFormat.RAW){
                        currentCoroutineContext().ensureActive()
                        originals55.remember(generation55,intakeGeneration55(),file,streamed55,savedPath)
                    }
                    TransferResult.Success(savedPath)
                } else {
                    val reason = (save as? SaveOutcome.Failed)?.reason
                        ?: "保存失败：无法写入相册"
                    recordTransfer("storage")
                    eventLogger.event(
                        "download_fail", "handle" to file.handle,
                        "reason" to "storage", "detail" to reason
                    )
                    TransferResult.Failed(reason,uncertain228=(save as? SaveOutcome.Failed)?.uncertain228==true)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Download failed: ${file.fileName}")
            recordTransfer("error:${e.javaClass.simpleName}")
            eventLogger.event("download_fail", "handle" to file.handle, "reason" to (e.message ?: "unknown"))
            TransferResult.Failed(e.message ?: "未知错误")
        } finally {
            transport.setBulkTransferActive(false)
        }
    }

    // While N is rendered, published and entered into history, one producer reads N+1
    // (and possibly N+2). Rejoin only at a PTP boundary. No speculative publish.
    private suspend fun overlapNextPhoto(
        enabled: Boolean, file: CameraFile, source: File, save: suspend () -> TransferResult,
    ): TransferResult {
        if (!enabled || !usbPtpManager.isConnected() || usbPtpManager.isFocusing ||
            usbPtpManager.warmingUp || shooting.shootingState.value != com.nikonlink.app.capture.ShootingState.IDLE)
            return save()
        val stamp = usbEpoch185()
        val session = stamp.session
        val hot = runCatching {
            val power = context.getSystemService(android.os.PowerManager::class.java)
            (power?.currentThermalStatus ?: 0) >= android.os.PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
        val parent = source.parentFile ?: return save()
        val reserve = source.length()
        val depth = NextPhoto.depth(usbPtpManager.previewActive, usbPtpManager.lastFrameLatencyMs,
            hot, parent.usableSpace - reserve)
        if (depth == 0) return save()
        val candidates = queueMutex.withLock {
            if (isPaused || currentTask?.file != file) emptyList()
            else transferQueue.asSequence().filter { it.status == TransferTaskStatus.PENDING }
                .takeWhile { it.admission131?.isCompleted != false }.take(depth).toList()
        }
        if (candidates.isEmpty()) return save()
        return coroutineScope {
            val publishing = java.util.concurrent.atomic.AtomicBoolean(true)
            val reader = launch(Dispatchers.IO) {
                for ((index, next) in candidates.withIndex()) {
                    if (!publishing.get() || stamp != usbEpoch185()) break
                    if (next.automatic?.usbSession45?.let { it!=session }==true || obsolete223(next))break
                    val candidate = next.file
                    if (!candidate.isPhoto || candidate.size <= 0 || candidate.handle == file.handle ||
                        parent.usableSpace < reserve + 96L * NextPhoto.MIB) break
                    if ((next.tempFile?.length() ?: 0L) != 0L || next.manual186?.let{it!=manualEpoch186(usbTransport)}==true)break
                    val existing = queueMutex.withLock { prefixes[candidate.handle] }
                    val resume = existing?.file?.length() ?: 0L
                    if (existing != null && (existing.task !== next || existing.stamp != stamp)) break
                    if (resume == candidate.size) continue
                    if (resume >= (if (usbPtpManager.previewActive) 1L else 64L) * NextPhoto.MIB) break
                    if (existing != null && !queueMutex.withLock { prefixes.remove(candidate.handle) === existing }) break
                    var discard: File? = null
                    try {
                        val temp = existing?.file ?: File.createTempFile("next_", ".part", source.parentFile)
                        discard = temp
                        val quick = next.automatic.mayExtractNef45(candidate,usb=true)
                        val window = PreviewTransfer()
                        val chunk = initialChunkSize(usbTransport)
                        val cap = if (usbPtpManager.previewActive) maxOf(NextPhoto.MIB.toLong(), resume) else candidate.size
                        val received = NextPhoto.readPrefix(temp, minOf(cap, candidate.size), quick,
                            { publishing.get() && usbPtpManager.isConnected() &&
                                stamp == usbEpoch185() &&
                                !usbPtpManager.isFocusing && !usbPtpManager.warmingUp &&
                                !usbPtpManager.frameBudget.congested &&
                                shooting.shootingState.value == com.nikonlink.app.capture.ShootingState.IDLE &&
                                (!usbPtpManager.previewActive || index == 0 && usbPtpManager.lastFrameLatencyMs <= 40) },
                            { window.size(chunk, usbPtpManager.previewActive) }, resumeFrom = resume,
                        ) { offset, count, sink ->
                            val ok = usbTransport.readPart(candidate.handle, offset, count, sink, window) != null
                            if (ok && temp.length() == offset.toLong() + count) {
                                accountBytes(count.toLong())
                                _transferState.update {
                                    if (it is TransferState.Downloading && it.processing && it.file == file)
                                        it.copy(stagedBytes = it.stagedBytes + count) else it
                                }
                            }
                            ok
                        }
                        if (received > 0) queueMutex.withLock {
                            if (!isPaused && currentTask?.file == file && stamp == usbEpoch185() &&
                                transferQueue.any { it === next && it.status == TransferTaskStatus.PENDING }) {
                                prefixes[candidate.handle] = Prefix(next, stamp, temp)
                                discard = null
                            }
                        }
                        if (discard != null) break
                        if (received > resume) eventLogger.event("usb_next_photo",
                            "bytes" to received - resume, "slot" to index + 1)
                        if (received < candidate.size) break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.tag(TAG).d(e, "Read ahead skipped")
                        break
                    } finally { discard?.delete() }
                }
            }
            try { save() } finally {
                publishing.set(false)
                reader.join()
            }
        }
    }

    private fun channelName(transport: CameraTransport): String = when (transport) {
        usbTransport -> "USB"
        apTransport -> "AP"
        else -> "WiFi"
    }

    /**
     * 流式下载到本地文件，支持从已有临时文件断点续传。
     * WiFi PTP 走 sink 流式写盘（内存 O(网络包)），USB 走分块缓冲；
     * 分块请求失败时 chunk 减半降级，兼容只支持小分块的相机。
     */
    private suspend fun downloadToFile(
        transport: CameraTransport,
        file: CameraFile,
        target: File,
        quickNef: Boolean = false,
        proof55: UsbReceiveProof55? = null,
        bound223: UsbEpoch185? = null,
        onProgress: ((Long, Long) -> Unit)? = null
    ): DownloadOutcome {
        var totalReceived = target.length()
        if (file.size > 0 && totalReceived > file.size) {
            target.delete()
            totalReceived = 0
        }
        if (file.size > 0 && totalReceived >= file.size) return DownloadOutcome.Complete

        // 相机未返回可靠文件大小时直接整文件下载，避免循环条件把文件当作空文件。
        if (file.size <= 0) {
            return if (downloadWhole(transport, file, target, onProgress)) DownloadOutcome.Complete
            else DownloadOutcome.LinkBroken
        }

        val startOffset = totalReceived

        // AP 通道（相机热点直连）：从 0 开始优先走一次 GetObject 整对象流式下载。
        // 旧路径每 4MB 发一次 GetPartialObject，命令往返与响应缓冲在高速链路上占掉
        // 可观比例；GetObject 只建一次事务，数据包直接写盘。失败时保留已落盘字节，
        // 继续走下面的分段续传——不支持 GetObject 的机身行为与旧版一致。
        if (transport === apTransport && startOffset == 0L) {
            val wholeOk = downloadWhole(transport, file, target, onProgress)
            if (wholeOk) return DownloadOutcome.Complete
            totalReceived = target.length().coerceAtMost(file.size)
            if (totalReceived >= file.size) return DownloadOutcome.Complete
        }

        // 分块策略按当前 WiFi 频段选：5GHz/6GHz 用 8MB，2.4GHz/未知保持 4MB。
        // 必须在进入循环前定值——传输中途换频段时继续用原值，避免同一文件的分块
        // 大小来回跳。
        val window = PreviewTransfer()
        var nextProbe = if (quickNef) 1024L * 1024 else Long.MAX_VALUE
        var chunkSize = initialChunkSize(transport)
        var abortedBeyondRange = false

        // 整段下载共用一条输出流：旧实现每个分块都 open/close 一次，
        // 在 2.4GHz 上每张照片都要多做十几次文件系统调用，属于纯开销。
        val usbSession = if (transport === usbTransport) usbPtpManager.sessionGeneration else null
        FileOutputStream(target, true).use { out ->
            val sink55=proof55?.attach(out,startOffset,quickNef,
                if(transport===usbTransport)usbBody47() else null) ?: out
            while (totalReceived < file.size) {
                val remaining = (file.size - totalReceived).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                // Probe complete TIFF directories at 1, 2, 3 ... 8 MiB. A truncated
                // prefix is usable ONLY for JPEG output. Resume at the same byte otherwise.
                if (totalReceived >= nextProbe) {
                    val ready = target.inputStream().use {
                        com.nikonlink.app.camera.gallery.studio.finish.NefEmbeddedPreview
                            .completePreview(it.channel, file.size)
                    }?.let { data ->
                        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                        maxOf(opts.outWidth, opts.outHeight) >= 2048 && minOf(opts.outWidth, opts.outHeight) > 0
                    } == true
                    if (ready) {
                        onProgress?.invoke(totalReceived, totalReceived)
                        Timber.tag(TAG).i("Embedded JPEG complete at %d of %d", totalReceived, file.size)
                        return DownloadOutcome.Complete
                    }
                    val step = 1024L * 1024
                    nextProbe = if (totalReceived >= 8 * step) Long.MAX_VALUE else (totalReceived / step + 1) * step
                }
                val preview = transport === usbTransport && usbPtpManager.previewActive
                if (preview && shooting.shootingState.value == com.nikonlink.app.capture.ShootingState.CAPTURING) {
                    // Give the shutter/AF priority between complete PTP transactions, never under commandMutex.
                    withTimeoutOrNull(600L) {
                        shooting.shootingState.first { it != com.nikonlink.app.capture.ShootingState.CAPTURING }
                    }
                }
                if (usbSession != null && (usbSession != usbPtpManager.sessionGeneration ||
                        !usbPtpManager.isConnected())) return DownloadOutcome.LinkBroken
                val budget = window.size(chunkSize, preview,
                    preview && (usbPtpManager.isFocusing || usbPtpManager.warmingUp ||
                        usbPtpManager.frameBudget.congested || usbPtpManager.lastFrameLatencyMs > 30))
                val size = minOf(budget, remaining, (nextProbe - totalReceived).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

                // v2.2（G10）：标准 PTP GetPartialObject 的 offset 是 **32 位**，>2GB 的文件
                // 续传时 totalReceived.toInt() 会回绕成负数、把文件写坏（旧版 4K 长 MOV 必现）。
                // 尼康/MTP 的 64 位变体（GetPartialObject64 = 0x95C1，厂商扩展区）要按机身验证后才能用，
                // 这里先安全退出续传，由下面的整文件下载兜底。
                if (!ResumePolicy.offsetFits(totalReceived, size)) {
                    Timber.tag(TAG).w(
                        "Resume offset %d beyond 32-bit partial range, aborting chunked resume",
                        totalReceived
                    )
                    abortedBeyondRange = true
                    break
                }

                // WiFi 与 USB 统一流式写盘：partialObject 的数据阶段直接写入 sink，
                // 内存 O(64KB)（USB 事务层按容器重组流式转发，不再整块缓冲）
                if(bound223!=null && bound223.card!=cardEvent55.get()) {
                    proof55?.discard()
                    return DownloadOutcome.LinkBroken
                }
                val before = totalReceived
                val result = try {
                    if (preview) usbTransport.readPart(file.handle, totalReceived.toInt(), size, sink55, window)
                    else transport.partialObject(file.handle, totalReceived.toInt(), size, sink55)
                } catch (e: Exception) {
                    proof55?.discard()
                    // Never append after a half-written, unacknowledged chunk on resume.
                    out.channel.truncate(before)
                    throw e
                }
                val delta = out.channel.position() - before
                val wrote = if (result == null || delta !in 0L..size.toLong()) -1L else delta
                if (wrote < 0L) {
                    proof55?.discard()
                    // 命令失败前可能已经落了半块数据：截回分块起点，下一次续传
                    // 才不会被"旧偏移 + 新追加"拼出重复字节。
                    out.channel.truncate(before)
                    if (size > (if (preview) 64 * 1024 else MIN_PARTIAL_CHUNK_SIZE)) {
                        chunkSize = size / 2
                        Timber.tag(TAG).w(
                            "Partial chunk degraded to ${chunkSize / 1024}KB for ${file.fileName}"
                        )
                        continue
                    }
                    break
                }
                if (wrote == 0L) break  // 相机返回 OK 但无新数据，视为文件尾

                totalReceived += wrote
                onProgress?.invoke(totalReceived, file.size)
                if (preview) kotlinx.coroutines.yield()
            }
        }

        if (totalReceived >= file.size) {
            proof55?.closed(target.length())
            return DownloadOutcome.Complete
        }
        proof55?.discard()

        // 部分传输完全不支持、或文件大到 32 位续传范围之外时，清掉占位文件后整文件下载。
        // GetObject 没有 offset 参数，因此 >2GB 文件走这条路是安全的（只是不能续传）。
        if(bound223!=null && bound223.card!=cardEvent55.get()) return DownloadOutcome.LinkBroken
        if (ResumePolicy.restartWholeFileAfterAbort(startOffset)) {
            target.delete()
            val wholeOk = downloadWhole(transport, file, target, onProgress)
            return when {
                wholeOk -> DownloadOutcome.Complete
                abortedBeyondRange -> DownloadOutcome.BeyondResumeRange
                else -> DownloadOutcome.LinkBroken
            }
        }
        return if (abortedBeyondRange) DownloadOutcome.BeyondResumeRange else DownloadOutcome.LinkBroken
    }

    /**
     * 本次传输的初始分块大小：USB 不动（协议层由事务容器统一重组）；
     * WiFi 按频段给 5GHz/6GHz 更大的分块。频段未知时保持旧的 4MB，
     * 不为了"看起来更快"去赌机身上限。
     */
    private fun initialChunkSize(transport: CameraTransport): Int {
        if (transport === usbTransport) return when (settings.usbChunkMiB) {
            1 -> MIN_PARTIAL_CHUNK_SIZE
            8 -> PARTIAL_CHUNK_SIZE_5G
            else -> PARTIAL_CHUNK_SIZE
        }
        val freq = runCatching { wifiManager.currentFrequencyMhz() }.getOrDefault(0)
        val highBand = freq in 4900..5895 || freq >= 5925
        val size = if (highBand) PARTIAL_CHUNK_SIZE_5G else PARTIAL_CHUNK_SIZE
        Timber.tag(TAG).i(
            "Transfer chunk=${size / 1024}KB band=%s",
            if (freq > 0) "${freq}MHz" else "unknown"
        )
        return size
    }

    /** 整文件下载（不支持部分传输时的兜底路径；WiFi/USB 统一流式写盘） */
    private suspend fun downloadWhole(
        transport: CameraTransport,
        file: CameraFile,
        target: File,
        onProgress: ((Long, Long) -> Unit)?
    ): Boolean {
        FileOutputStream(target, false).use { out ->
            val result = transport.getObject(file.handle, { received, _ ->
                onProgress?.invoke(received, file.size)
            }, out)
            if (result == null) return false
        }
        onProgress?.invoke(target.length(), file.size)
        return target.length() > 0 && (file.size <= 0L || file.size == target.length())
    }

    private val deletionMutex = Mutex()
    private val _removedFromCard = MutableSharedFlow<Set<Int>>(extraBufferCapacity = 8)
    internal val removedFromCard = _removedFromCard.asSharedFlow()

    internal fun hasPendingTransfers() = _transferState.value is TransferState.Downloading ||
        _queue.value.any { it.status == TransferTaskStatus.PENDING || it.status == TransferTaskStatus.DOWNLOADING }

    private class ApVisit47(val state:Any) {
        override fun equals(other:Any?)=other is ApVisit47 && state===other.state
        override fun hashCode()=System.identityHashCode(state)
    }
    internal fun deletionWire47():IntakeWire? {
        val port=currentTransport()
        if(port!==apTransport)return captureWire(port)
        val state=apConnection.client.state.value as? com.camerakit.api.CameraState.Connected ?: return null
        return if(port.isConnected && apConnection.session()!=null)IntakeWire(IntakeChannel.AP,ApVisit47(state)) else null
    }

    internal suspend fun deleteFiles(files: List<CameraFile>, confirmedWire:IntakeWire?=deletionWire47(), strictRaw47:Boolean=false, confirmedVisit238:ManualEpoch186?): CardDeleteResult {
        val transport = currentTransport()
        if(confirmedWire==null || confirmedWire!=deletionWire47())
            return CardDeleteResult(emptyList(),"相机连接已更改，请重新选择")
        val generation = usbPtpManager.sessionGeneration
        if (!transport.isConnected) return CardDeleteResult(emptyList(), "相机未连接")
        if (!deletionMutex.tryLock()) return CardDeleteResult(emptyList(), "正在下载或删除照片，请稍后重试")
        val deleted = mutableListOf<Int>()
        try {
            return withContext(Dispatchers.IO) {
                var failure: String? = null
                val targets=files.distinct()
                if(targets.distinctBy { it.handle }.size!=targets.size)
                    return@withContext CardDeleteResult(emptyList(),"句柄重复，请刷新相机卡后重新选择")
                fun stopped164(file:CameraFile):String? = when {
                    shooting.shootingState.value != com.nikonlink.app.capture.ShootingState.IDLE -> "请先结束拍摄或录像"
                    hasPendingTransfers() -> "请等下载结束后再删除"
                    confirmedWire.channel==IntakeChannel.USB &&
                        (confirmedVisit238?.wire!=confirmedWire || !rawSlotCurrent236(file.storageId,confirmedVisit238)) ->
                        "相机卡已变化，请刷新并重新选择"
                    deletionWire47()!=confirmedWire || transport !== currentTransport() || !transport.isConnected ||
                        (transport === usbTransport && generation != usbPtpManager.sessionGeneration) -> "连接已变化，请刷新相册"
                    else -> null
                }
                val observed164=mutableMapOf<Int,CameraFile>()
                suspend fun verify164(file:CameraFile):String? {
                    currentCoroutineContext().ensureActive()
                    stopped164(file)?.let{return it}
                    val current=transport.objectInfo(file.handle)?.let { parseObjectInfo(file.handle, it) }
                    if(strictRaw47 && !unchangedRaw47(file,current))return "无法核对 RAW 原件，请刷新相机卡后重新选择"
                    CardDeletion.check(file,current)?.let{return file.fileName+" · "+it}
                    val prior=observed164[file.handle]
                    if(prior!=null)CardDeletion.check(prior,current)?.let{return file.fileName+" · "+it}
                    observed164[file.handle]=checkNotNull(current)
                    currentCoroutineContext().ensureActive()
                    return stopped164(file)
                }
                // Validate both members of every selected pair before issuing any command.
                // Still re-read each immediately before use. PTP has no atomic pair delete.
                if(!strictRaw47 && targets.size>1) {
                    val pairs=RawJpegPairing.plan(targets)
                    for(file in targets)if(file.handle in pairs.jpegOfRaw || file.handle in pairs.rawOfJpeg) {
                        verify164(file)?.let{return@withContext CardDeleteResult(emptyList(),it)}
                    }
                    for((r,j) in pairs.jpegOfRaw) {
                        val rr=observed164.getValue(r)
                        val jj=observed164.getValue(j)
                        if(conflictingCapture159(rr,jj))
                            return@withContext CardDeleteResult(emptyList(),"配对文件已变化，请刷新相机卡后重新选择")
                    }
                }
                for (file in targets) {
                    failure=verify164(file)
                    if(failure!=null)break
                    val code = if (transport === usbTransport) usbPtpManager.deleteResult(file.handle, generation)
                        else if (transport.deleteObject(file.handle)) PtpConstants.RESPONSE_OK else null
                    failure = CardDeletion.rejection(code)
                    if (failure != null) {
                        Timber.tag(TAG).w("DeleteObject rejected code=%s", code)
                        break
                    }
                    deleted.add(file.handle)
                    thumbnailCache.remove(file.handle)
                }
                CardDeleteResult(deleted, failure)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Card deletion interrupted")
            return CardDeleteResult(deleted, "删除中断，请刷新相册核对")
        } finally {
            if (deleted.isNotEmpty()) _removedFromCard.tryEmit(deleted.toSet())
            deletionMutex.unlock()
        }
    }

    private fun resolveProgressTotal(expected: Long, declared: Long, received: Long): Long {
        val validExpected = expected > 0 && expected != 0xFFFFFFFFL
        val validDeclared = declared > 0 && declared != 0xFFFFFFFFL && declared >= received
        return when {
            validExpected -> expected
            validDeclared -> declared
            else -> 0L
        }
    }

    private fun parseObjectInfo(handle: Int, data: ByteArray): CameraFile? {
        return try {
            val buffer = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val storageId = buffer.int
            val formatCode = buffer.short.toInt() and 0xFFFF
            val protectionStatus = buffer.short.toInt() and 0xFFFF
            var compressedSize = buffer.int.toLong() and 0xFFFFFFFFL
            if (compressedSize == 0xFFFFFFFFL) compressedSize = 0L
            // Skip thumb format, thumb compressed size, thumb pix width/height
            buffer.short; buffer.int; buffer.int; buffer.int
            // Skip image pix width/height, bit depth
            buffer.int; buffer.int; buffer.int
            val parentObject = buffer.int
            val associationType = buffer.short
            val associationDesc = buffer.int
            val sequenceNumber = buffer.int

            // Read filename (UTF-16LE string with length prefix)
            val nameStart161 = buffer.position()
            val nameLength = buffer.get().toInt() and 0xFF
            val nameBytes = ByteArray(nameLength * 2)
            buffer.get(nameBytes)
            val fileName = String(nameBytes, Charsets.UTF_16LE).trimEnd('\u0000')

            // filename 之后依次是 DateCreated、DateModified、Keywords（PTP 标准 ObjectInfo 尾部）。
            // 此前只读到 filename 就收尾，导致相册拿不到任何时间信息，无法按拍摄时间排序。
            // DateCreated 是相机写入的拍摄时间，优先采用；缺失时回退 DateModified。
            val nameComplete161 = MtpObjectPropListParser.wholeString161(buffer, nameStart161, fileName)
            val createdStart161 = buffer.position()
            val rawCreated158 = readPtpString(buffer)
            val stampComplete161 = MtpObjectPropListParser.wholeString161(buffer, createdStart161, rawCreated158)
            val dateCreated = parsePtpDate(rawCreated158)
            val dateModified = parsePtpDate(readPtpString(buffer))

            CameraFile(
                handle = handle,
                fileName = fileName,
                size = compressedSize,
                formatCode = formatCode,
                storageId = storageId,
                format = classifyFormat(formatCode, fileName),
                captureTimeMillis = dateCreated ?: dateModified,
                captureProof158 = if (nameComplete161 && stampComplete161)
                    captureStamp161(handle, parentObject, rawCreated158, dateCreated) else null,
                protectionStatus = protectionStatus
            )
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to parse object info for handle=$handle")
            null
        }
    }

    /**
     * 把 MTP 批量元数据（0x9805）条目转换成相册实体。
     *
     * 机身返回的属性集随机型而异，两个字段允许缺失并各有兜底：
     * - 文件名缺失 → 传空串，改由 formatCode 判定格式（classifyFormat 已支持）
     * - 时间缺失   → captureTimeMillis=null，按项目规则排在「有时间的文件」之后
     * - 保护列缺失 → protectionStatus=null（未报告），**不**当成未保护，见 [CameraFile.protectionStatus]
     */
    private fun cameraFileFromProps(props: MtpObjectProps): CameraFile {
        val name = props.fileName ?: ""
        val formatCode = props.objectFormat ?: 0
        val created = MtpObjectPropListParser.parseMtpDate(props.dateCreatedRaw)
        return CameraFile(
            handle = props.handle,
            fileName = name,
            size = props.objectSize ?: 0L,
            formatCode = formatCode,
            storageId = props.storageId ?: 0,
            format = classifyFormat(formatCode, name),
            captureTimeMillis = created ?: MtpObjectPropListParser.parseMtpDate(props.dateModifiedRaw),
            captureProof158 = captureStamp161(props.handle, props.parentObject, props.dateCreatedRaw, created),
            protectionStatus = props.protectionStatus
        )
    }

    // Sorting may use a prefix, a normalized date or DateModified. Pairing must never do so.
    private fun captureStamp161(handle: Int, parent: Int?, raw: String?, created: Long?): String? {
        if (handle == 0 || handle == -1 || parent == null || parent == 0 || parent == -1 || parent == handle ||
            created == null || created <= 0L || raw == null || !CREATED_158.matches(raw)) return null
        val local = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(created),
            java.time.ZoneId.systemDefault())
        return if (local.format(PTP_DATE_TIME) == raw.take(15)) "$parent:$raw" else null
    }

    /**
     * 读取 PTP 字符串：1 字节长度前缀（含结尾 '\0' 的字符数）+ UTF-16LE 正文。
     * 长度为 0 表示空串（只有长度字节，无正文）。
     * 缓冲区不足时按已读到的部分返回，避免越界。
     */
    private fun readPtpString(buffer: java.nio.ByteBuffer): String {
        if (buffer.remaining() < 1) return ""
        val length = buffer.get().toInt() and 0xFF
        if (length == 0) return ""
        val chars = CharArray(length)
        var i = 0
        while (i < length && buffer.remaining() >= 2) {
            chars[i++] = (buffer.short.toInt() and 0xFFFF).toChar()
        }
        return chars.concatToString(0, i).trimEnd('\u0000')
    }

    /**
     * 解析 PTP 日期字符串为 epoch millis。
     * 兼容 `yyyyMMddTHHmmss` / `...ss.s` / `...ssZ` 三种写法，只取前 15 位。
     * 与批量 MTP 属性保持同一时区，避免双路径出现跨天和删除核对失败。
     * 解析失败（空串、格式异常）返回 null，由调用方走兜底。
     */
    private fun parsePtpDate(raw: String): Long? {
        if (raw.length < 15) return null
        return try {
            java.time.LocalDateTime
                .parse(raw.substring(0, 15), PTP_DATE_TIME)
                .atZone(java.time.ZoneId.systemDefault()).toInstant()
                .toEpochMilli()
        } catch (e: Exception) {
            Timber.tag(TAG).d("Unparsable PTP date: $raw")
            null
        }
    }

    private fun currentTransport(): CameraTransport {
        // Receiver-only tickets always belong to the USB camera, even if AP is online.
        if (settings.usbIntakeOnly && usbPtpManager.isConnected()) return usbTransport
        // AP 直连会话是独立通道：在线时优先（其余链路此时不应再占用相机）
        if (apTransport.isConnected) return apTransport
        // 连接偏好决定双通道在线时的优先级；单通道在线时自然回退另一通道
        if (usbPtpManager.isConnected() && ptpSession.isConnected()) {
            return if (settings.connectionPreference == AppSettings.CONN_PREF_WIFI) {
                ptpTransport
            } else {
                usbTransport
            }
        }
        return if (usbPtpManager.isConnected()) usbTransport else ptpTransport
    }

    /**
     * 添加传输任务到队列
     * PRD 2.1: 传输队列管理 - 多任务排队
     *
     * S2（入队去重）：去重前移到入队阶段，队列内同 handle 与已传输记录都直接丢掉。
     * 去重查询需要访问数据库，为避免阻塞 UI 线程，内部起协程异步入队；
     * 对外函数签名保持不变（TransferViewModel 直接调用本方法）。
     */
    internal val currentRecipe get() = finishStore.recipe.value

    internal fun enqueueJpeg(files: List<CameraFile>, choice: DownloadChoice): Boolean {
        check(choice != DownloadChoice.ORIGINAL)
        val worker = scope ?: return false
        if (files.isEmpty() || files.any { !it.canMakeJpeg() }) {
            postMessage("JPEG 出片仅支持 JPEG 与 NEF，请单独选择照片")
            return false
        }
        val recipe = if (choice == DownloadChoice.CURRENT) currentRecipe
            else com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe()
        val output = AutoOutput(jpeg = true, nef = false, recipe = recipe, manualCopy = true, originalDestination = settings.savePath)
        worker.launch { enqueueInternal(files, files.associate { it.handle to output }) }
        return true
    }

    fun enqueue(files: List<CameraFile>) {
        if (files.isEmpty()) {
            postMessage("没有可下载的文件")
            return
        }
        val scope = this.scope
        if (scope == null) {
            Timber.tag(TAG).w("enqueue() called before start(), dropped ${files.size} files")
            postMessage("传输服务尚未就绪，请稍后重试")
            return
        }
        val location62 = settings.savePath
        scope.launch { enqueueInternal(files, location62 = location62) }
    }

    /**
     * 入队去重实现（协程内执行），两层过滤：
     * 1. 队列中已存在同 handle 的任务（PENDING/DOWNLOADING/COMPLETED 都算）→ 丢弃，挡住重复点击；
     *    FAILED/CANCELLED 的任务原地重置为 PENDING（再点一次下载 = 重试）
     * 2. transfer_history 中已成功传输的 handle → 丢弃，不发起任何 PTP 传输
     * 3. 全部被过滤时给出明确提示，不静默返回
     */
    internal fun enqueueOriginalFolder(files: List<CameraFile>, requestedFolder: String): Boolean {
        val folder = studioImportFolder(requestedFolder) ?: return false
        val worker = scope ?: return false
        if (files.isEmpty() || !hasActiveSession()) return false
        val plan = AutoOutput(false, false, null, originalDestination = settings.savePath,
            originalFolder = folder, preserveOriginal = true)
        worker.launch { enqueueInternal(files, files.associate { it.handle to plan }) }
        return true
    }

    private fun shouldReceiveNewPhotos() = settings.autoDownload || finishStore.autoStudio.value.enabled

    internal suspend fun enqueueCameraIntake(origin: CameraIntakeOrigin, files: List<CameraFile>,
        camera: String? = cameraReceiptScope(), epoch: Long = cameraEpoch.get(), studioGeneration: Long? = null,
        captureDownload: Boolean = settings.autoDownload, captureConnection: () -> Boolean = { true }, frozenChoice:CameraIntakeChoice11?=null,
        trustedCaptureEvents:Map<Int,String> = emptyMap(), usbSession45:Int?=null, destinations62:Map<Int,String> = emptyMap()) {
        val destination = frozenChoice?.destination ?: settings.savePath
        val body=usbSession45!=null && origin==CameraIntakeOrigin.CAPTURE
        if(body!=settings.usbIntakeOnly)return
        val capture = origin == CameraIntakeOrigin.CAPTURE
        val (activation, config) = finishStore.intakeState()
        val studio = capture && studioGeneration == activation.generation && activation.enabled && config.enabled
        val snapshot = if (studio) (if(frozenChoice!=null)frozenChoice.recipe else finishStore.automaticRecipe(config)) else null
        val known = if (capture) emptySet() else queryTransferredHandles(files.map { it.handle })
        val mode = frozenChoice?.mode ?: AutoOutput.mode(settings.captureFormat)
        val local234=body && !trustedSerial234(camera)
        val localRoot=if(local234)"visit234:$anonymousCaptureScope:$epoch:$usbSession45" else null
        val slots=if(local234)synchronized(swapped223) {
            files.map { it.storageId }.distinct().associateWith { storage ->
                val barrier=if(storage==0 || storage == -1) latest223 else swapped223[storage] ?: all223
                "usb:$localRoot:$storage:$barrier"
            }
        } else emptyMap()
        val receipts = if (capture) seenCaptureReceipts(local234) else emptySet()
        val download = if (capture) captureDownload && (body || settings.autoDownload) else settings.autoDownload
        fun planFor(withStudio:Boolean):CameraIntakeBatch {
            val batch = planCameraIntake(origin,files,download,withStudio,mode,
                if(withStudio)snapshot else null,destination,camera,receipts,known,AUTO_SYNC_MAX_FILES,
                delivery=if(withStudio)frozenChoice?.delivery?:config.delivery else com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.LEGACY,
                observedBinding=if(capture)"$anonymousCaptureScope:$epoch" else null, trustedCaptureEvents=trustedCaptureEvents,
                observedSlots234=slots)
            return batch.copy(outputs=batch.outputs.mapValues { (handle, value) ->
                value.copy(originalDestination = frozenChoice?.destination ?: destinations62[handle] ?: destination,
                    captureEpoch=epoch.takeIf { capture },usbSession45=usbSession45,
                    captureInstanceScope=localRoot ?: if(capture) "$anonymousCaptureScope:$epoch" else null)
            })
        }
        val plan=planFor(studio)
        if (plan.files.isNotEmpty()) enqueueInternal(plan.files,plan.outputs,
            expectedEpoch = epoch, studioGeneration = if (studio) studioGeneration else null,
            withoutStudio45 = { planFor(false) },
            intakeDownload = captureDownload, captureConnection = {
                body==settings.usbIntakeOnly && captureConnection()
            },bodyIntake45=body)
    }

    private suspend fun enqueueInternal(files: List<CameraFile>, proposed: Map<Int, AutoOutput> = emptyMap(),
        location62: String = settings.savePath, expectedEpoch: Long? = null, studioGeneration: Long? = null, intakeDownload: Boolean = false,
        captureConnection: () -> Boolean = { true }, bodyIntake45:Boolean=false,
        withoutStudio45:(()->CameraIntakeBatch)?=null) {
        val outputs = proposed.toMutableMap()
        // 数据库查询放在锁外，避免长时间占锁
        val transferred = withContext(Dispatchers.IO) {
            // Use the same frozen recipe as the queue. Arrival has already been
            // timed. Do not await the loader or change capture eligibility.
            if(studioGeneration!=null && expectedEpoch==cameraEpoch.get()){
                proposed.values.firstOrNull{it.studioQueue && it.recipe?.color?.portrait?.active==true}
                    ?.recipe?.let(finishStore::prewarmCapture33)
                if(com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14)
                    proposed.values.firstOrNull { it.studioQueue && it.recipe?.let { r ->
                        r.color.aes?.active==true && !r.export.ultraHdr && r.color.staticBase?.active!=true
                    }==true }
                        ?.recipe?.let(finishStore::prewarmAes127)
            }
            val handles = files.filterNot {
                val output = outputs[it.handle]
                output?.manualCopy == true || output?.originalFolder != null || output?.captureFingerprint != null
            }.map { it.handle }
            val known = queryTransferredHandles(handles)
            val dao = historyDaoOrNull()
            if (dao == null || known.isEmpty()) known else {
                val copies = known.chunked(800).flatMap { dao.jpegCopies(it) }.associateBy { it.fileHandle }
                files.filter { file ->
                    val copy = copies[file.handle]
                    file.handle in known && (copy == null || alreadySaved(file, outputs[file.handle], copy.fileName))
                }.mapTo(hashSetOf()) { it.handle }
            }
        }

        val accepted = mutableListOf<CameraFile>()
        var prepare131:UsbAdmission131?=null
        queueMutex.withLock {
            // Snapshot before checking the monitor revision. A racing swap must
            // never label an old admission with the new card generation.
            val admitted223 = if(bodyIntake45) synchronized(swapped223) { scope212() } else null
            if (expectedEpoch != null && (cameraEpoch.get() != expectedEpoch || !captureConnection())) return
            val studioNow = finishStore.intakeState().first
            var intakeFiles=files
            if (studioGeneration != null && (studioGeneration != studioNow.generation || !studioNow.enabled)) {
                if (!intakeDownload || (!bodyIntake45 && !settings.autoDownload)) return
                // A FULL/QUICK plan may carry a file solely for the studio. Do not
                // manufacture empty JPEG/NEF flags when studio stops before commit.
                val revised=withoutStudio45?.invoke() ?: return
                if(revised.files.isEmpty())return
                intakeFiles=revised.files
                outputs.clear()
                outputs.putAll(revised.outputs)
            } else if (expectedEpoch != null && studioGeneration == null && !bodyIntake45 && !settings.autoDownload) return
            // 新批次（队列里没有还在跑的任务）：先清掉上一批已完成的，「n/m」只算这一批；
            // 失败的留着，用户还能在队列页看到并重试
            if (transferQueue.none { it.status == TransferTaskStatus.PENDING || it.status == TransferTaskStatus.DOWNLOADING }) {
                transferQueue.removeAll { it.status == TransferTaskStatus.COMPLETED }
            }
            fun queueKey(file: CameraFile, plan: AutoOutput?): String =
                captureQueueKey46(file,plan)
            val manual186=if(expectedEpoch==null && intakeFiles.any{outputs[it.handle]==null})manualEpoch186(currentTransport()) else null
            // An explicit new selection may replace a stale failed manual request.
            // Retry from the queue itself never changes its original binding.
            if(manual186!=null)transferQueue.removeAll { old ->
                old.status==TransferTaskStatus.FAILED && old.automatic==null && old.manual186!=null &&
                    old.manual186!=manual186 && intakeFiles.any { it.handle==old.file.handle && outputs[it.handle]==null }
            }
            val byKey = transferQueue.associateBy { queueKey(it.file, it.automatic) }
            val knownKeys = byKey.keys.toMutableSet()
            val revived = mutableListOf<TransferTask>()
            for (file in intakeFiles) {
                if (file.handle in transferred) continue    // 已传输去重
                val output = outputs[file.handle]
                val key = queueKey(file, output)
                if (expectedEpoch != null && output?.captureFingerprint == null) {
                    val fingerprint=captureFile(file,null).fingerprint
                    if(byKey.values.any{it.automatic?.captureFingerprint==fingerprint})continue
                }
                // A capture may upgrade an unstarted backfill of the exact same object, but
                // never replaces a capture already carrying its immutable enqueue snapshot.
                val backfill = if (output?.captureFingerprint != null && output.usbSession45==null)
                    byKey["handle:" + file.handle]
                    ?.takeIf { it.automatic != null && fileFingerprint(it.file) == fileFingerprint(file) } else null
                if (backfill?.status == TransferTaskStatus.PENDING && output != null) {
                    backfill.automatic = output.copy(originalDestination = backfill.destination62 ?: output.originalDestination)
                    knownKeys.add(key)
                    publishQueue()
                    continue
                }
                val existing = byKey[key] ?: backfill
                if (existing != null && existing.status in RETRYABLE_STATUSES && !existing.uncertain228 && revived.none { it === existing }) {
                    revived += existing                     // 失败过的任务：重新排队
                    accepted += file
                    continue
                }
                if (key in knownKeys) continue   // 队列内去重
                knownKeys += key                 // 同一批内部也去重
                accepted += file
            }
            revived.forEach { task ->
                focus218.retry219(task)
                if (task.automatic?.captureFingerprint == null) task.automatic = outputs[task.file.handle]?.let {
                    it.copy(originalDestination = task.destination62 ?: it.originalDestination)
                }
                task.status = TransferTaskStatus.PENDING
                task.failReason = null
                // 重新排到队尾，和新点的文件一起按点击顺序下载
                transferQueue.remove(task)
                transferQueue.add(task)
            }
            val revivedHandles = revived.mapTo(HashSet()) { it.file.handle }
            val fresh = accepted.filter { it.handle !in revivedHandles }
            if (accepted.isNotEmpty()) {
                val visit212 = if(bodyIntake45) admitted223 else manual186 ?: scope212()
                val additions=fresh.map { TransferTask(it, TransferTaskStatus.PENDING, automatic = outputs[it.handle],
                    destination62 = outputs[it.handle]?.originalDestination ?: location62,
                    row191 = CardRow212(visit212)).also { task ->
                        if(task.automatic==null)task.manual186=manual186
                    } }
                if(bodyIntake45 && additions.isNotEmpty()){
                    val body131=usbBody47()
                    if(body131!=null)prepare131=UsbAdmission131(body131,additions)
                }
                transferQueue.addAll(additions)
                publishQueue()   // S3: 快照在锁内生成
            }
        }

        // Complete the batch before returning to the USB listener. The queue and prefix
        // reader skip uncommitted work, without doing storage I/O under queueMutex.
        prepare131?.let { admission->
            try {
                withContext(NonCancellable+Dispatchers.IO) {
                    if(!admission.commit(pending131))postMessage("部分收片无法记录中断提示，仍继续下载，请核对相机卡")
                }
            } finally {
                admission.release()
                if(!currentCoroutineContext().isActive)scope?.launch{processQueue()}
            }
        }

        if (accepted.isEmpty()) {
            // 全部被过滤：明确提示，不静默返回
            // （eventLogger 会写日志文件，放在锁外执行）
            postMessage("所选照片均已在队列中或已下载")
            Timber.tag(TAG).i("Enqueue skipped: ${files.size} files already queued or downloaded")
            eventLogger.event("enqueue_skipped", "requested" to files.size)
            return
        }

        Timber.tag(TAG).i("Enqueued ${accepted.size}/${files.size} files")
        eventLogger.event(
            "enqueue",
            "requested" to files.size,
            "accepted" to accepted.size
        )
        // F5：队列空闲时接受新任务 → 开启新批次计时（通知摘要的耗时口径）
        if (batchStartedAt == 0L) {
            batchMutex.withLock {
                if (batchStartedAt == 0L) batchStartedAt = System.currentTimeMillis()
            }
        }
        processQueue()
    }

    /** 批量查询这批 handle 中已成功传输过的子集（IN 查询一次搞定，避免 N 次 IO） */
    private suspend fun queryTransferredHandles(handles: List<Int>): Set<Int> {
        val dao = historyDaoOrNull()
        if (dao != null) {
            runCatching { dao.findTransferredHandlesBatch(handles) }
                .onSuccess { return it }
                .onFailure { Timber.tag(TAG).w(it, "Batch transferred query failed") }
        }
        // 兑底：DAO 不可用（Hilt 未就绪等）时逐条查询，保证去重逻辑仍然生效
        return handles.filter {
            runCatching { transferRepository.isAlreadyTransferred(it) }.getOrDefault(false)
        }.toSet()
    }

    /**
     * 对外批量查询：这批相机 handle 里哪些已成功下载（F2「已下载」角标与未下载筛选的数据源）。
     * 与入队去重共用同一查询路径，口径完全一致。
     */
    suspend fun queryDownloadedHandles(handles: List<Int>): Set<Int> =
        queryTransferredHandles(handles)

    /**
     * 按 handle 精确订阅某文件的下载进度。
     *
     * 预览页需求：退出预览再进入，仍显示该文件的实时下载进度。
     * 数据来源（只读，不改动队列调度/去重/重试逻辑）：
     * - 队列内部状态（[queue] 快照 + 当前传输态 [transferState]）→ 排队中 / 下载中(含进度) / 已完成 / 失败
     * - 已完成记录（Room transfer_history）→ 已落盘的本地路径
     */
    fun observeDownloadProgress(handle: Int): Flow<DownloadProgress> {
        return combine(queue, transferState) { q, ts -> deriveProgressPhase(handle, q, ts) }
            .distinctUntilChanged()
            .flatMapLatest { phase ->
                when (phase) {
                    is ProgressPhase.Downloading ->
                        flowOf(DownloadProgress.Downloading(phase.received, phase.total))
                    ProgressPhase.Queued -> flowOf(DownloadProgress.Queued)
                    ProgressPhase.Failed -> flowOf(DownloadProgress.Failed(""))
                    ProgressPhase.Done -> flow {
                        val current = queue.value.firstOrNull { it.file.handle == handle }?.outputPath
                        emit(DownloadProgress.Completed(current ?: completedLocalPath(handle).orEmpty()))
                    }
                    ProgressPhase.Absent -> flow {
                        val path = completedLocalPath(handle)
                        emit(if (path != null) DownloadProgress.Completed(path) else DownloadProgress.NotQueued)
                    }
                }
            }
    }

    /**
     * 纯函数：把队列快照 + 全局传输态归约成单个 handle 的进度阶段。
     * 不含 DB 查询，避免每次进度 tick 都打库；DB 查询放到 [observeDownloadProgress] 的 flatMapLatest 里，
     * 仅在进入 Done/Absent 阶段时才查一次（完成/未下载态稳定，distinctUntilChanged 会折叠后续 tick）。
     */
    private fun deriveProgressPhase(
        handle: Int,
        q: List<TransferTask>,
        ts: TransferState
    ): ProgressPhase {
        if (ts is TransferState.Downloading && ts.file.handle == handle) {
            return ProgressPhase.Downloading(ts.received, ts.total)
        }
        if (ts is TransferState.Completed && ts.file.handle == handle) {
            return ProgressPhase.Done
        }
        return when (val status = q.firstOrNull { it.file.handle == handle }?.status) {
            TransferTaskStatus.PENDING -> ProgressPhase.Queued
            TransferTaskStatus.DOWNLOADING -> ProgressPhase.Queued
            TransferTaskStatus.FAILED -> ProgressPhase.Failed
            TransferTaskStatus.COMPLETED -> ProgressPhase.Done
            else -> ProgressPhase.Absent
        }
    }

    /** 只读查询该 handle 已完成记录的本地路径（优先 DAO，Hilt 未就绪时兑底逐条比对） */
    suspend fun completedLocalPath(handle: Int): String? {
        val record = historyDaoOrNull()?.let { dao ->
            runCatching { dao.getByHandle(handle) }
                .onFailure { Timber.tag(TAG).w(it, "getByHandle failed handle=$handle") }
                .getOrNull()
        } ?: runCatching { transferRepository.getCompletedRecords() }
            .getOrDefault(emptyList())
            .firstOrNull { it.fileHandle == handle }
        return record?.takeIf { it.status == "completed" }?.localPath
    }

    /**
     * 全部已完成的传输记录（v1.3.0 「本地删除 → 状态恢复未下载」自愈用）。
     * 记录里带 localPath / fileName / fileSize，用于与本地媒体库比对。
     */
    suspend fun completedTransferRecords(): List<TransferRecord> =
        runCatching { transferRepository.getCompletedRecords() }
            .onFailure { Timber.tag(TAG).w(it, "Read transfer records failed") }
            .getOrDefault(emptyList())

    /** 回收传输记录：本地文件被删除后调用，使「已下载」状态立即恢复为未下载 */
    suspend fun forgetDownloads(handles: List<Int>) {
        if (handles.isEmpty()) return
        runCatching { transferRepository.removeTransfers(handles) }
            .onFailure { Timber.tag(TAG).w(it, "Forget downloads failed") }
    }

    /**
     * 与本地媒体库对账：本地文件已不存在的记录连同记录一起回收。
     * @param isStillLocal localPath 是否仍存在（由调用方注入 MediaStore 判定）
     * @return 被回收的 handle 集合
     */
    suspend fun reconcileTransferHistory(isStillLocal: (String) -> Boolean): Set<Int> {
        val before = runCatching { transferRepository.getCompletedRecords() }
            .getOrDefault(emptyList())
        val stale = before.filterNot { isStillLocal(it.localPath) }.map { it.fileHandle }
        if (stale.isEmpty()) return emptySet()
        forgetDownloads(stale)
        Timber.tag(TAG).i("Reconciled ${stale.size} stale transfers (local file gone)")
        return stale.toSet()
    }

    /**
     * 懒取 TransferHistoryDao：本类由 AppModule 手动构造，无法追加构造器参数，
     * 因此通过 Hilt EntryPoint 按类型取用（见 NLinkDatabaseEntryPoint）。
     */
    private fun historyDaoOrNull(): TransferHistoryDao? {
        historyDao?.let { return it }
        val dao = runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                NLinkDatabaseEntryPoint::class.java
            ).transferHistoryDao()
        }.onFailure { Timber.tag(TAG).w(it, "TransferHistoryDao not available") }.getOrNull()
        historyDao = dao
        return dao
    }

    /**
     * 暂停传输
     * S3: 队列状态统一在锁内修改
     */
    fun pause() {
        val scope = this.scope
        if (scope == null) {
            // start() 之前不存在并发协程，直接置位即可
            focus218.pause233(currentTask)
            isPaused = true
            _transferState.value = TransferState.Paused
            resetTransferSpeed()
            return
        }
        scope.launch {
            queueMutex.withLock {
                focus218.pause233(currentTask)
                isPaused = true
                // Keep the writer until finishTask (or the lazy-job completion hook).
                // A subsequent reset must join even a cancelled writer before unlink.
                currentJob?.cancel()
                _transferState.value = TransferState.Paused
                resetTransferSpeed()
            }
        }
    }

    /**
     * 恢复传输
     */
    fun resume() {
        val scope = this.scope
        if (scope == null) {
            isPaused = false
            return
        }
        scope.launch {
            queueMutex.withLock { isPaused = false }
            processQueue()
        }
    }

    /**
     * 取消所有传输
     */
    private suspend fun retire131(tasks:List<TransferTask>){
        val pins=tasks.mapNotNull{it.admission131}
        if(pins.isEmpty())return
        withContext(NonCancellable+Dispatchers.IO){
            pins.forEach { it.await()?.let(pending131::finish) }
        }
    }
    private suspend fun unlink132(tasks:List<TransferTask>, prefixes:List<File>,
                                  stopped:kotlinx.coroutines.Job?=null){
        try {
            withContext(NonCancellable + Dispatchers.IO){
                stopped?.join()
                discardParts132(File(context.cacheDir,"n-link_transfer"),tasks,prefixes)
            }
        } finally {
            withContext(NonCancellable){queueMutex.withLock { check(detachCount132>0);detachCount132-- }}
            scope?.launch { processQueue() }
        }
    }
    fun cancelAll() = cancelTransfers131(true)
    private fun cancelTransfers131(explicit:Boolean) {
        finishStore.pipeline.endTransferBatch()
        val scope = this.scope
        if (scope == null) {
            focus218.stop219()
            transferQueue.clear()
            currentTask = null
            _queue.value = emptyList()
            _transferState.value = TransferState.Idle
            return
        }
        scope.launch {
            val (dismissed,parts,stopped)=queueMutex.withLock {
                val retired=Triple(transferQueue.toList(),prefixes.values.map { it.file },currentJob)
                detachCount132++
                focus218.stop219()
                isPaused = false
                currentJob?.cancel()
                currentJob = null
                transferQueue.clear()
                prefixes.clear()
                currentTask = null
                _queue.value = emptyList()
                _transferState.value = TransferState.Idle
                resetTransferSpeed()
                retired
            }
            unlink132(dismissed,parts,stopped)
            if(explicit)retire131(dismissed)
        }
    }

    /** 重试队列里所有失败 / 已取消的任务。 */
    fun retryFailed() {
        val scope = this.scope ?: return
        scope.launch {
            val n = queueMutex.withLock {
                val failed = transferQueue.filter { it.status in RETRYABLE_STATUSES && !it.uncertain228 }
                failed.forEach {
                    focus218.retry219(it)
                    it.status = TransferTaskStatus.PENDING
                    it.failReason = null
                }
                if (failed.isNotEmpty()) publishQueue()
                failed.size
            }
            if (n == 0) return@launch
            eventLogger.event("queue_retry_failed", "count" to n)
            if (batchStartedAt == 0L) {
                batchMutex.withLock { if (batchStartedAt == 0L) batchStartedAt = System.currentTimeMillis() }
            }
            processQueue()
        }
    }

    /** 清除已结束的任务（已完成 / 失败 / 已取消），不影响正在下载和排队中的。 */
    fun clearFinished() {
        val scope = this.scope
        if (scope == null) {
            transferQueue.removeAll { it.status in FINISHED_STATUSES }
            publishQueue()
            return
        }
        scope.launch {
            val removed = queueMutex.withLock {
                val done = transferQueue.filter { it.status in FINISHED_STATUSES }
                transferQueue.removeAll(done)
                if(done.isNotEmpty())detachCount132++
                publishQueue()
                done
            }
            if(removed.isNotEmpty())unlink132(removed,emptyList())
            retire131(removed)
            if (removed.isNotEmpty()) eventLogger.event("queue_clear_finished", "count" to removed.size)
        }
    }

    /** 从队列里移除单个还没开始的任务（排队中 / 失败 / 已取消）；正在下载的用暂停或全部取消。 */
    fun removeTask(shown: TransferTask) {
        val scope = this.scope ?: return
        scope.launch {
            val removed = queueMutex.withLock {
                // Handles can identify different photos even within one session.
                // A delayed tap must not retire the replacement or a different prefix.
                val task = transferQueue.singleOrNull {
                    it.sameRow191(shown) && it.status == shown.status &&
                        (it.status == TransferTaskStatus.PENDING || it.status in RETRYABLE_STATUSES)
                } ?: return@withLock null
                val handle = task.file.handle
                transferQueue.remove(task)
                detachCount132++
                val prefix=prefixes[handle]?.takeIf { it.task===task }?.let { prefixes.remove(handle)?.file }
                publishQueue()
                if (transferQueue.none { it.status == TransferTaskStatus.PENDING || it.status == TransferTaskStatus.DOWNLOADING }) {
                    _transferState.value = TransferState.Idle
                }
                task to prefix
            }
            if(removed!=null){
                unlink132(listOf(removed.first),listOfNotNull(removed.second))
                retire131(listOf(removed.first))
            }
        }
    }

    /**
     * 取出下一个待下载任务并启动下载协程。
     *
     * S3: 取任务与写状态全在 queueMutex 内完成；下载协程在锁外启动
     * （临界区内绝不执行下载/IO，否则会长时间占锁，且 Main.immediate 下可能重入死锁）。
     */
    private suspend fun processQueue() {
        // 临时目录与队列状态无关，放在锁外准备
        val tempDir = File(context.cacheDir, "n-link_transfer").apply { mkdirs() }

        val nextTask = queueMutex.withLock {
            if (detachCount132!=0 || rawReading47 || isPaused || currentTask != null || currentJob?.isActive == true) return

            val preferred = if (focus218.requested()) focus218.take(transferQueue, scope212()) else null
            val task = preferred ?: transferQueue.firstOrNull { it.status == TransferTaskStatus.PENDING }
            if (task == null) {
                if (transferQueue.isEmpty()) _transferState.value = TransferState.Idle
                return
            }

            if(task.admission131?.isCompleted==false)return
            currentTask = task
            task.status = TransferTaskStatus.DOWNLOADING
            // Only the very same in-memory ticket may resume its private part.
            val tempFile = if(task.automatic?.usbSession45!=null)
                usbTicketFile46(tempDir,task.tempFile)
            else task.reserveManual186(tempDir)
            prefixes.remove(task.file.handle)?.let { staged ->
                val origin=ManualEpoch186(IntakeWire(IntakeChannel.USB,staged.stamp.session),
                    staged.stamp.camera,staged.stamp.card)
                if (staged.task !== task || staged.stamp != usbEpoch185() ||
                    task.manual186?.let{it!=origin}==true ||
                    !usbPtpManager.isConnected() || currentTransport() !== usbTransport ||
                    tempFile.length() > 0 || !staged.file.renameTo(tempFile)) staged.file.delete()
                else if (task.automatic?.usbSession45 != null) task.part185 = tempFile to staged.stamp
                else task.manual186=origin
            }
            task.tempFile = tempFile
            publishQueue()
            _transferState.value = TransferState.Downloading(
                task.file,
                tempFile.length(),
                task.file.size
            )
            task
        }

        // 先建 LAZY 任务，等到锁外再 start：避免协程体在持锁路径上同步执行造成重入
        val started = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = scope?.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            started.set(true)
            try {
                runTask(nextTask)
            } catch (e: CancellationException) {
                // 暂停/取消可能打断下载之外的等待点（失败重试的 delay）：
                // 兜底退回 PENDING 并收尾，否则任务会永久卡在 DOWNLOADING
                Timber.tag(TAG).i("Task interrupted: ${nextTask.file.fileName}")
                if (nextTask.status == TransferTaskStatus.DOWNLOADING)
                    nextTask.status = TransferTaskStatus.PENDING
                finishTask(nextTask, skipped = false)
                throw e
            }
        }
        if (job == null) {
            // 传输服务已停止：任务退回 PENDING，等 start() 后重新调度，避免任务永久卡住
            queueMutex.withLock {
                nextTask.status = TransferTaskStatus.PENDING
                if (currentTask === nextTask) currentTask = null
                publishQueue()
            }
            Timber.tag(TAG).w("scope unavailable, task stays PENDING: ${nextTask.file.fileName}")
            return
        }
        // A pause between reservation and installation must not strand a lazy job.
        queueMutex.withLock {
            if (isPaused || currentTask !== nextTask) {
                job.cancel()
                if (currentTask === nextTask) {
                    nextTask.status = TransferTaskStatus.PENDING
                    currentTask = null
                    publishQueue()
                }
                return
            }
            currentJob = job
        }
        // Cancellation before the dispatcher runs the first instruction never enters try/finally.
        job.invokeOnCompletion {
            if (!started.get()) scope?.launch {
                queueMutex.withLock {
                    if (currentTask !== nextTask) return@launch
                    nextTask.status = TransferTaskStatus.PENDING
                    currentTask = null
                    if (currentJob === job) currentJob = null
                    publishQueue()
                }
                processQueue()
            }
        }
        job.start()
    }

    /**
     * 单个任务的执行体：二次去重 → 下载（失败重试 1 次）→ 状态回退 → 调度下一个。
     */
    private fun alreadySaved(file: CameraFile, output: AutoOutput?, saved: String): Boolean {
        if (output?.manualCopy == true || output?.originalFolder != null) return false
        if (output?.jpeg == true && !output.nef) return true
        // An earlier JPEG export of the NEF must never block a subsequent original.
        return !saved.endsWith("_share.JPG", true) &&
            (!file.fileName.endsWith(".nef", true) || saved.endsWith(".nef", true))
    }

    private suspend fun runTask(task: TransferTask) {
        // S5: 真正的去重已前移到入队阶段（enqueueInternal），这里只作二次保险 ——
        // 覆盖「入队后到执行前该 handle 又被自动下载完成」这类时序竞态。
        val alreadyDone = runCatching {
            withContext(Dispatchers.IO) {
                val dao = historyDaoOrNull()
                when {
                    task.automatic?.manualCopy == true || task.automatic?.originalFolder != null -> false
                    task.automatic?.captureFingerprint != null -> seen188(
                        seenCaptureReceipts(task.automatic.volatile234()),task.automatic?.captureReceipt,task.automatic?.legacyReceipt188,task.file)
                    dao == null -> transferRepository.isAlreadyTransferred(task.file.handle)
                    else -> dao.getByHandle(task.file.handle)?.let {
                        it.status == "completed" && alreadySaved(task.file, task.automatic, it.fileName)
                    } == true
                }
            }
        }.getOrDefault(false)
        if (alreadyDone) {
            Timber.tag(TAG).i("Skip already downloaded: ${task.file.fileName}")
            finishTask(task, skipped = true)
            return
        }

        // S1（核心修复）：只有在第一次「失败」时才重试第二次，成功绝不重试。
        // v0.1.2 的 repeat(2) 没有成功终止条件，成功后又跑一轮，
        // 而首轮成功已删除临时文件，第二轮会重新完整下载并二次落盘，产生 "xxx (1).JPG"。
        var result = downloadOnce(task)
        if(result is TransferResult.Failed && !result.uncertain228 && obsolete223(task)) result=changed186()
        if (result is TransferResult.Failed && !result.sourceChanged166 && !result.uncertain228) {
            Timber.tag(TAG).w("Task retry after failure: ${task.file.fileName}（${result.reason}）")
            if (!hasActiveSession()) {
                // 会话已断：等上层自动重连完成再续传（临时文件仍在，downloadToFile 从断点继续）。
                val recovered = withTimeoutOrNull(TRANSFER_RECONNECT_WAIT_MS) {
                    while (!hasActiveSession()) delay(500)
                    true
                } ?: false
                eventLogger.event(
                    "transfer_reconnect_wait",
                    "handle" to task.file.handle,
                    "recovered" to recovered
                )
            } else {
                delay(1500)
            }
            result = downloadOnce(task)
        }

        // S5: 状态回退 —— 取消（暂停/停止）的任务退回 PENDING，恢复后可继续，不会被永久卡住
        // Publish the no-retry bit before any observer can see FAILED.
        if (result is TransferResult.Failed) task.uncertain228 = result.uncertain228
        task.status = when (result) {
            is TransferResult.Success -> TransferTaskStatus.COMPLETED
            is TransferResult.Failed -> TransferTaskStatus.FAILED
            is TransferResult.Cancelled -> TransferTaskStatus.PENDING
        }
        when (result) {
            is TransferResult.Failed -> {
                // 全链路优化: 失败原因上抛给用户，不静默
                task.failReason = result.reason
                postMessage("下载失败: ${task.file.fileName}（${result.reason}）")
                if(task.ownsManual186() || task.ownsPart185())task.tempFile?.delete()
                task.manualFile186=null
                task.part185 = null
                task.tempFile = null
                batchMutex.withLock { batchFailed++ }
            }
            is TransferResult.Cancelled -> {
                // 保留临时文件，恢复传输时可从断点继续
                Timber.tag(TAG).i("Task cancelled, back to PENDING: ${task.file.fileName}")
            }
            is TransferResult.Success -> {
                task.outputPath = result.path
                // F5：登记本批次的成功条目（队列排空时聚合发一条完成通知）
                batchMutex.withLock {
                    batchFiles.add(BatchEntry(task.file.fileName, result.path, task.file.size))
                }
            }
        }
        finishTask(task, skipped = false)
    }

    /** 单次下载尝试；取消与异常统一收敛成 TransferResult，便于上层判断是否重试。 */
    private suspend fun downloadOnce(task: TransferTask): TransferResult {
        var decision: TransferResult? = null
        val attempt = tryDownload228(task) { decision = it }
        return decision ?: attempt
    }

    private suspend fun tryDownload228(task: TransferTask, decided228: (TransferResult) -> Unit): TransferResult = try {
        val plan = task.automatic
        val stamp185=usbEpoch185()
        val checkingEpoch=stamp185.camera
        val session=stamp185.session
        val changedPart=task.part185?.second?.let { it!=stamp185 }==true
        val swapped = obsolete223(task)
        val resolved = when {
            swapped -> null
            plan?.usbSession45!=null && (session!=plan.usbSession45 || checkingEpoch!=plan.captureEpoch || changedPart) -> {
                val port=intakePort(usbTransport)
                val expected=IntakeWire(IntakeChannel.USB,session)
                val source=if(port.wire==expected) withTimeoutOrNull(OBJECT_INFO_TIMEOUT_MS){
                    port.photo(task.file.handle)?.let { captureFile(it,cameraReceiptScope()) }
                } else null
                if(port.wire!=expected || stamp185!=usbEpoch185() ||
                    (changedPart && plan.captureReceipt==null) ||
                    (source!=null && conflictingCapture159(task.file,source.file))) null
                else plan.rebindUsbIntake45(session,checkingEpoch,source)
            }
            plan?.captureEpoch!=null && plan.captureEpoch!=checkingEpoch -> {
                val fileNow=fetchPhotoByHandle(task.file.handle)
                val identity=fileNow?.let { captureFile(it,cameraReceiptScope()) }
                plan.takeIf { checkingEpoch==cameraEpoch.get() && identity?.fingerprint==plan.captureFingerprint &&
                    (plan.captureReceipt==null || plan.captureReceipt==identity?.durableKey) }
            }
            else -> plan
        }
        if(swapped) changed186()
        else if (plan!=null && resolved==null) TransferResult.Failed(
            "无法确认原相机和原文件，请接回同一相机或在图库手动选择")
        else {
            val usb=resolved?.usbSession45!=null
            if(usb)task.bindPart185(File(context.cacheDir,"n-link_transfer"),stamp185)
            // downloadOnce re-read this object and verified the durable USB receipt.
            // Expose only the active row in its new visit. No queued sibling inherits it.
            if(usb && resolved !== plan && resolved?.captureReceipt!=null) queueMutex.withLock {
                val visit=ManualEpoch186(IntakeWire(IntakeChannel.USB,session),checkingEpoch,stamp185.card)
                if(currentTask===task && !isPaused && task.status==TransferTaskStatus.DOWNLOADING &&
                    stamp185==usbEpoch185() && visit==scope212() && task.rebound216(resolved,visit)) publishQueue()
            }
            downloadBound185(task.file,null,task.tempFile,resolved,
                resolved?.originalDestination ?: task.destination62 ?: settings.savePath,if(usb)stamp185 else null,
                if(usb)null else task,decided228)
        }
    } catch (e: CancellationException) {
        TransferResult.Cancelled
    } catch (e: Exception) {
        TransferResult.Failed(e.message ?: "未知错误")
    }

    /**
     * 任务收尾：在锁内更新快照、释放 currentTask/currentJob，然后在锁外调度下一个任务。
     * S3: 递归自调用改为 scope.launch，避免在持锁路径上重入死锁。
     */
    private suspend fun finishTask(task: TransferTask, skipped: Boolean) {
        // NonCancellable：任务协程已被取消（暂停/停止）时收尾逻辑仍必须跑完，
        // 否则 currentJob 不释放、任务卡在 DOWNLOADING，队列再也无法推进。
        var drained = false
        withContext(NonCancellable) {
            queueMutex.withLock {
                if (skipped) {
                    task.status = TransferTaskStatus.COMPLETED
                    postMessage("${task.file.fileName} 已下载过，自动跳过")
                }
                publishQueue()
                if (currentTask === task) {
                    currentTask = null
                    currentJob = null
                }
                if (transferQueue.none { it.status == TransferTaskStatus.PENDING }) {
                    _transferState.value = TransferState.Idle
                    resetTransferSpeed()
                    drained = true
                }
            }
        }
        if(skipped || task.status==TransferTaskStatus.COMPLETED)retire131(listOf(task))
        // F5：队列排空时聚合发一条完成通知（通知本身有 IO，放锁外）
        if (drained) {
            finishStore.pipeline.endTransferBatch()
            notifyBatchCompleted()
        }
        scope?.launch { processQueue() }   // 处理下一个
    }

    /** F5：批量完成通知（单张：查看/分享；多张：摘要 + 查看全部） */
    private fun notifyBatchCompleted() {
        val scope = this.scope ?: return
        scope.launch {
            val snapshot = batchMutex.withLock {
                val files = batchFiles.toList()
                batchFiles.clear()
                val startedAt = batchStartedAt
                batchStartedAt = 0L
                val failed = batchFailed
                batchFailed = 0
                Triple(files, startedAt, failed)
            }
            val (files, startedAt, failed) = snapshot
            if (files.isEmpty()) return@launch
            // Once per drained batch, even if Android notifications are disabled.
            if (files.size == 1 && failed == 0) postMessage("已保存: " + files.first().fileName)
            else postMessage("本批已保存 " + files.size + " 张" + if (failed > 0) "，失败 $failed 张" else "")

            val notificationManager = context.getSystemService(
                android.app.NotificationManager::class.java
            )
            if (notificationManager?.areNotificationsEnabled() != true) return@launch
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                Timber.tag(TAG).d("POST_NOTIFICATIONS not granted, skip completion notification")
                return@launch
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_ALBUM)
                putExtra(EXTRA_OPEN_GALLERY_LOCAL, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPending = PendingIntent.getActivity(
                context, REQ_CODE_VIEW, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = if (files.size == 1) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = getMimeType(files.first().fileName)
                    putExtra(Intent.EXTRA_STREAM, Uri.parse(files.first().path))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val sharePending = PendingIntent.getActivity(
                    context, REQ_CODE_SHARE,
                    Intent.createChooser(shareIntent, "分享照片"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                NotificationCompat.Builder(context, NLinkApp.CHANNEL_TRANSFER)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(context.getString(R.string.notification_transfer_done_single_title))
                    .setContentText(files.first().fileName)
                    .setContentIntent(openPending)
                    .addAction(0, context.getString(R.string.notification_transfer_action_view), openPending)
                    .addAction(0, context.getString(R.string.notification_transfer_action_share), sharePending)
            } else {
                val totalBytes = files.sumOf { it.sizeBytes }
                val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000).coerceAtLeast(1)
                val speedMb = totalBytes / 1024.0 / 1024.0 / elapsedSec
                val summary = buildString {
                    append(files.size).append(" 张 · ")
                        .append(formatBytes(totalBytes))
                    append(" · ").append(String.format(Locale.US, "%.1f", speedMb)).append(" MB/s")
                    if (failed > 0) append(" · ").append(failed).append(" 张失败")
                }
                NotificationCompat.Builder(context, NLinkApp.CHANNEL_TRANSFER)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(context.getString(R.string.notification_transfer_done_batch_title))
                    .setContentText(summary)
                    .setContentIntent(openPending)
                    .addAction(
                        0,
                        context.getString(R.string.notification_transfer_action_view),
                        openPending
                    )
            }
            builder.setAutoCancel(true)
            notificationManager.notify(NOTIFY_TRANSFER_DONE, builder.build())
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
        else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    /**
     * 按设置「下载画质」预处理待保存文件：
     * 压缩模式仅对 JPG 重编码（长边 ≤ 3200、质量 90），RAW 与其它格式原样保存。
     */
    private fun prepareFileToSave(source: File, file: CameraFile): File {
        if (settings.downloadQuality != AppSettings.QUALITY_COMPRESSED ||
            file.format != CameraFileFormat.JPEG
        ) {
            return source
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) > COMPRESS_MAX_EDGE) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeFile(source.absolutePath, opts)
                ?: return source
            val target = File(source.parentFile, source.nameWithoutExtension + "_compressed.jpg")
            target.outputStream().use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, COMPRESS_JPEG_QUALITY, out)
            }
            bitmap.recycle()
            // Keep orientation and exposure in the temporary compressed download for the studio.
            // Never copy GPS, body/lens serial numbers or MakerNote.
            if (target.length() > 0) runCatching {
                val original = ExifInterface(source)
                val compressed = ExifInterface(target)
                listOf(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
                    ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_FOCAL_LENGTH,
                    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
                    ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                ).forEach { tag ->
                    original.getAttribute(tag)?.let { compressed.setAttribute(tag, it) }
                }
                compressed.saveAttributes()
            }.onFailure { Timber.tag(TAG).d(it, "Compressed download EXIF unavailable") }
            if (target.length() > 0) target else source
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "JPEG re-encode failed, saving original")
            source
        }
    }

    private fun logPreparation(stage: String, start: Long) {
        if (usbPtpManager.isConnected()) {
            eventLogger.event("usb_publish_stage", "stage" to stage,
                "ms" to (android.os.SystemClock.elapsedRealtime() - start))
        }
    }

    // A previous version may have committed the full original, then died before
    // recording its delivery. Probe its exact key under the existing journal lock.
    // Matching still validates its receipt, bytes and digest. Never enumerate the gallery.
    private fun sourceKey188(plan:AutoOutput):(String)->String {
        val old=plan.legacyReceipt188 ?: return plan::sourceReceipt
        val journal=File(context.noBackupFilesDir,
            com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11.DIRECTORY)
        return { sha->
            val previous=capturePublicationKey(old,sha)
            val path=File(journal,previous).toPath()
            when {
                java.nio.file.Files.notExists(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)->plan.sourceReceipt(sha)
                java.nio.file.Files.isDirectory(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)->previous
                else->throw java.io.IOException("无法核实既有收片凭据，请检查存储后重试")
            }
        }
    }

    /** Commit automatic outputs from the transfer cache. Never publish an NEF as a
     * temporary stepping stone to JPEG, or silently substitute an unfiltered file. */
    internal suspend fun saveAutomatic(source: File, file: CameraFile, name: String, plan: AutoOutput,
                                       localReadableNs:Long=android.os.SystemClock.elapsedRealtimeNanos(),
                                       camera49: CameraJpeg49? = null,streamed55:String?=null,
                                       part186: com.nikonlink.app.camera.gallery.studio.finish.OwnedPart186?=null): SaveOutcome {
        val job = currentCoroutineContext().job
        val jpegName = plan.jpegName(name)
        // Until 234, non-blank placeholder serials could name a 230 publication.
        // A matching outstanding reservation can block this attempt, never bind it.
        val rejectOld234=if(plan.volatile234())usbPtpManager.deviceInfo.value?.serialNumber
            ?.takeIf { it.isNotBlank() && !trustedSerial234("usb:$it") }
            ?.let { captureFile(file,"usb:$it") }?.let { it.legacy188 ?: it.durableKey } else null
        val proof230=PendingMedia230.open(context,plan,file,source,streamed55,rejectOld234) {
            // Only after finding a pending publication. A serial placeholder in
            // a legacy key cannot identify the camera on a later connection.
            val camera=cameraReceiptScope()
            val body=usbBody47()
            camera!=null && body!=null && body.session==plan.usbSession45 &&
                body.digest==rawHash47(camera) && captureFile(file,camera).durableKey==plan.captureReceipt
        }
        var temp: File? = null
        var jpeg: SaveOutcome.Saved? = null
        fun report228(failure:SaveOutcome.Failed):SaveOutcome.Failed {
            // A secondary UI/prefs error must not turn an ambiguous commit into a retry.
            try { finishStore.captureResult("$name · "+failure.reason,failed=true) }
            catch(e:Exception){ Timber.tag(TAG).w(e,"Unable to report publication state") }
            return failure
        }
        try {
            if (plan.preserveOriginal) {
                if(file.size>0 && source.length()!=file.size)
                    throw java.io.IOException("保留原片需要完整相机文件")
                return saveFileToMediaStore(source, name, file.format, plan.originalDestination, plan.originalFolder, proof230=proof230)
            }
            if (plan.studioQueue && plan.recipe != null) {
                // JPEG-only retention must not send the only NEF to a public collection.
                // Every full job uses a durable receipt BEFORE publishing or handing off the source.
                val raw=name.endsWith(".nef",true)
                if(raw&&source.length()!=file.size&&file.size>0L)
                    throw java.io.IOException("高画质自动出片需要完整相机原件")
                val captured=finishStore.prepareCaptureSource(source,name,plan.recipe,
                    publicOriginal=if(raw)plan.nef else plan.jpeg,destination=plan.originalDestination,receivedNs=localReadableNs,
                    keyForSha=sourceKey188(plan),
                    checkpoint={job.ensureActive()},delivery=plan.delivery,pairedGroup=plan.pairedDeliveryGroup,
                    camera49=camera49,part186=part186)
                val saved=finishStore.acceptCapturedSource(captured){job.ensureActive()}
                if (plan.usbSession45 != null) queueMutex.withLock {
                    currentTask?.takeIf { it.file === file && it.tempFile === source }?.let { task ->
                        focus218.link(task, Uri.fromFile(captured.source).toString(), scope212(),
                            com.nikonlink.app.camera.gallery.studio.finish.FinishProgress47.state.value)
                    }
                }
                return SaveOutcome.Saved(saved.uri.toString(),captured.bytes,saved.privateSource)
            }
            if (plan.jpeg) {
                val renderAt = android.os.SystemClock.elapsedRealtime()
                val output = when {
                    plan.recipe != null -> {
                        if (plan.recipe.color.source == com.nikonlink.app.camera.gallery.studio.finish.ColorSource.NP3 &&
                            plan.recipe.color.np3?.hasCurve != true) error("纯参数 NP3 没有可套用的曲线，请选择带曲线的 NP3")
                        finishStore.io.renderJpeg(Uri.fromFile(source), name, plan.recipe,
                            file.captureTimeMillis, finishStore::onWarning) { job.ensureActive() }.also { temp = it }
                    }
                    name.endsWith(".nef", true) -> {
                        val data = source.inputStream().use {
                            com.nikonlink.app.camera.gallery.studio.finish.NefEmbeddedPreview.extract(it.channel)
                        }
                        if (data == null) {
                            finishStore.io.renderJpeg(Uri.fromFile(source), name,
                                com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe(),
                                file.captureTimeMillis, finishStore::onWarning) { job.ensureActive() }.also { temp = it }
                        } else File.createTempFile("capture-", ".jpg", context.cacheDir).also {
                            temp = it
                            it.writeBytes(data)
                            val orientation = source.inputStream().use { input -> PhotoOrientation.read(input) }?.toString()
                                ?: ExifInterface(source).getAttribute(ExifInterface.TAG_ORIENTATION)
                            if (orientation != null && orientation != "1") ExifInterface(it).apply {
                                setAttribute(ExifInterface.TAG_ORIENTATION, orientation)
                                saveAttributes()
                            }
                        }
                    }
                    else -> prepareFileToSave(source, file).also { if (it !== source) temp = it }
                }
                logPreparation(if (plan.recipe != null) "recipe" else "prepare", renderAt)
                job.ensureActive()
                val saved = saveFileToMediaStore(output, jpegName, CameraFileFormat.JPEG, plan.originalDestination, proof230=proof230)
                if (saved is SaveOutcome.Failed) return report228(saved)
                jpeg = saved as SaveOutcome.Saved
            }
            val result = if (plan.nef) {
                val raw = saveFileToMediaStore(source, name, file.format, plan.originalDestination,
                    checkpoint47=streamed55?.let { { job.ensureActive() } }, expectedSha55=streamed55,proof230=proof230)
                if (raw is SaveOutcome.Failed) {
                    // A visible JPEG is no longer a temporary file. Replaying this
                    // dual request would create another JPEG.
                    if(jpeg==null)return report228(raw)
                    val problem="JPEG 已保存，RAW 未确认，请核对图库并单独选择 RAW。"+raw.reason
                    return report228(SaveOutcome.Failed(problem,uncertain228=true))
                }
                raw
            } else checkNotNull(jpeg)
            val savedAs = listOfNotNull(jpegName.takeIf { plan.jpeg }, name.takeIf { plan.nef })
            val status = if (plan.recipe != null) "已套用配方" else "已保存"
            finishStore.captureResult("$status · ${savedAs.joinToString(" + ")}")
            eventLogger.event("auto_output", "jpeg" to plan.jpeg, "nef" to plan.nef,
                "recipe" to (plan.recipe != null), "color" to plan.recipe?.color?.source?.name)
            return result
        } catch (e: CancellationException) {
            if (jpeg != null && plan.nef)
                return report228(SaveOutcome.Failed("JPEG 已保存，RAW 操作中断，请核对图库并单独选择 RAW。", uncertain228=true))
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: "自动出片失败"
            finishStore.captureResult("$name · $reason", failed = true)
            return SaveOutcome.Failed(reason)
        } finally {
            temp?.delete()
        }
    }

    private fun AutoOutput.jpegName(name: String) =
        name.substringBeforeLast('.') + if (manualCopy) "_share.JPG" else ".JPG"

    internal sealed class SaveOutcome {
        data class Saved(val path: String, val size: Long, val privateSource:Boolean=false) : SaveOutcome() {
            internal var pending230:PendingMedia230?=null
        }
        data class Failed @JvmOverloads constructor(val reason: String, val uncertain228:Boolean=false) : SaveOutcome()
    }

    /**
     * 将下载完成的临时文件保存到 MediaStore（Android Scoped Storage）。
     *
     * 集合必须按类型/目录分流：视频 MIME 插进 Images 集合会被 MediaProvider 拒绝，
     * 而 Download 目录对 Images/Video 都不是合法主目录。此前后者统一写 Images，
     * 于是视频（以及设置成 Download 目录时的照片）会落不进相册，却被统一报成
     * 「存储空间不足或无写入权限」。
     */
    private suspend fun saveFileToMediaStore(
        file: File,
        fileName: String,
        format: CameraFileFormat,
        location: String? = null,
        folder: String? = null,
        checkpoint47: (() -> Unit)? = null,
        beforePublish47: (suspend (Uri) -> Unit)? = null,
        expectedSha55: String? = null,
        proof230: PendingMedia230? = null,
    ): SaveOutcome {
        val mediaAt = android.os.SystemClock.elapsedRealtime()
        val savePath = location ?: settings.savePath
        val basePath = if (savePath == AppSettings.SAVE_PATH_DOWNLOAD) {
            Environment.DIRECTORY_DOWNLOADS + "/N-Link"
        } else {
            Environment.DIRECTORY_DCIM + "/N-Link"
        }
        val relativePath = if (folder == null) basePath else "$basePath/$folder"
        val toDownloadDir = savePath == AppSettings.SAVE_PATH_DOWNLOAD
        val isVideo = format == CameraFileFormat.VIDEO ||
            fileName.endsWith(".MOV", ignoreCase = true) ||
            fileName.endsWith(".MP4", ignoreCase = true)
        val (collectionUri, collectionName) = when {
            toDownloadDir -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "downloads"
            isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video"
            else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "images"
        }

        // 硬空间校验：剩余空间连文件本身都放不下时，insert/写入必然失败。
        // 提前给出可核对数字，避免把 MediaProvider 的任意异常都报成"空间不足"。
        val freeBytes = runCatching {
            android.os.StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes
        }.getOrNull()
        if (freeBytes != null && file.length() > 0 && freeBytes < file.length()) {
            return SaveOutcome.Failed(
                "保存失败：存储空间不足（剩余 ${formatBytes(freeBytes)}，需要 ${formatBytes(file.length())}）"
            )
        }

        val resolver = context.contentResolver
        // 插入后写入失败要删掉半成品，免得相册里留一条 0 字节的条目
        var inserted: Uri? = null
        fun saved230(uri:Uri)=SaveOutcome.Saved(uri.toString(),file.length()).also{it.pending230=proof230}
        var publishing228=false
        var confirmed228:SaveOutcome.Saved?=null
        fun failure228(reason:String):SaveOutcome {
            confirmed228?.let{return it}
            val uri=inserted?:return SaveOutcome.Failed(reason)
            val outcome=try {
                PendingMedia228.resolve(context,collectionUri,uri,file,fileName,getMimeType(fileName),
                    relativePath,publishing228,expectedSha55)
            }catch(_:Exception){PendingMedia228.Result.UNCERTAIN}
            return when(outcome){
                PendingMedia228.Result.VISIBLE -> saved230(uri)
                PendingMedia228.Result.REMOVED -> {
                    proof230?.release(getMimeType(fileName))
                    SaveOutcome.Failed(reason)
                }
                PendingMedia228.Result.UNCERTAIN -> SaveOutcome.Failed(
                    "相册提交状态不明，已停止自动重传，请先核对图库。"+reason,uncertain228=true)
            }
        }
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, getMimeType(fileName))
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            if(proof230!=null){
                val job=currentCoroutineContext().job
                val prior=try {
                    proof230.recover(collectionUri,file,fileName,getMimeType(fileName),relativePath){job.ensureActive()}
                }catch(c:CancellationException){throw c}
                catch(_:Exception){return SaveOutcome.Failed("上次收片发布信息不符，请核对相机卡和本地图库，未重复写入。",uncertain228=true)}
                if(prior!=null)return saved230(prior)
            }
            val uri = resolver.insert(collectionUri, contentValues)
                ?: return SaveOutcome.Failed("保存失败：相册不接受该文件（${getMimeType(fileName)}）")
            inserted = uri

            val output = resolver.openOutputStream(uri)
            if (output == null) {
                return failure228("保存失败：无法打开相册写入流")
            }
            val copyDigest55=if(expectedSha55!=null || proof230!=null)java.security.MessageDigest.getInstance("SHA-256") else null
            output.use { out ->
                val source55=file.inputStream()
                val copied = (if(copyDigest55==null)source55 else java.security.DigestInputStream(source55,copyDigest55)).use { input ->
                    if (checkpoint47 == null) input.copyTo(out, 256 * 1024)
                    else {
                        val buffer = ByteArray(256 * 1024)
                        var written = 0L
                        while (true) {
                            checkpoint47()
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            written += count
                        }
                        written
                    }
                }
                if (copied <= 0 || copied != file.length()) throw java.io.IOException("文件长度校验失败")
            }

            val sha230=copyDigest55?.let{rawDigest47(it.digest())}
            if(expectedSha55!=null && sha230!=expectedSha55)
                throw java.io.IOException("保存前原件内容有变化，请重新接收")
            beforePublish47?.invoke(uri)
            checkpoint47?.invoke()
            contentValues.clear()
            contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
            if(proof230!=null){
                val job=currentCoroutineContext().job
                job.ensureActive()
                proof230.reserve(uri,file,fileName,getMimeType(fileName),relativePath,checkNotNull(sha230)){job.ensureActive()}
                currentCoroutineContext().ensureActive()
            }
            publishing228=true
            if (resolver.update(uri, contentValues, "_id=? AND is_pending=?", arrayOf(uri.lastPathSegment,"1")) != 1)
                throw java.io.IOException("相册未确认发布")
            confirmed228=saved230(uri)
            inserted = null

            // B5/O3：补一次媒体库扫描。
            // MediaStore.insert + IS_PENDING=0 只保证文件进了媒体库，部分机型/相册 App
            // （Google 相册等）要等下一次全盘扫描才出现，表现为「App 里已下载，系统相册
            // 要手动刷新才看得到」。这里主动通知一次，让新照片即时可见。
            notifyMediaScanner(uri, relativePath, fileName)

            logPreparation("media", mediaAt)
            Timber.tag(TAG).i("Saved to MediaStore(%s): %s", collectionName, fileName)
            checkNotNull(confirmed228)
        } catch (e: CancellationException) {
            val resolved=failure228("相册操作中断")
            // Cancellation before publication or after a proven rollback can resume.
            // A visible or unresolved item must never become a fresh insertion.
            if (publishing228 && (currentCoroutineContext().isActive || resolved is SaveOutcome.Saved ||
                    (resolved as? SaveOutcome.Failed)?.uncertain228 == true)) return resolved
            throw e
        } catch (e: SecurityException) {
            Timber.tag(TAG).e(e, "No permission to save to MediaStore")
            failure228("保存失败：没有相册写入权限")
        } catch (e: java.io.IOException) {
            Timber.tag(TAG).e(e, "Failed to write MediaStore")
            failure228("保存失败：写入相册中断（${e.message ?: "IO 错误"}）")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to save to MediaStore")
            failure228("保存失败：${e.message ?: "未知错误"}")
        }
    }

    /**
     * B5/O3：通知系统媒体库扫描刚落盘的文件。
     *
     * 双保险：① 能拼出真实路径就走 [MediaScannerConnection.scanFile]（最可靠）；
     * ② 拿不到路径时退化为 `ACTION_MEDIA_SCANNER_SCAN_FILE` 广播携带 Uri。
     * 扫描失败不影响下载结果，只记警告。
     */
    private fun notifyMediaScanner(uri: Uri, relativePath: String, fileName: String) {
        try {
            // relativePath 形如 "DCIM/N-Link" 或 "Download/N-Link"
            val top = relativePath.substringBefore("/")
            val sub = relativePath.substringAfter("/", "")
            val dir = if (sub.isEmpty()) {
                Environment.getExternalStoragePublicDirectory(top)
            } else {
                File(Environment.getExternalStoragePublicDirectory(top), sub)
            }
            val realFile = File(dir, fileName)
            if (realFile.exists()) {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(realFile.absolutePath),
                    arrayOf(getMimeType(fileName)),
                    null
                )
                Timber.tag(TAG).i("MediaScanner requested: ${realFile.absolutePath}")
            } else {
                @Suppress("DEPRECATION")
                context.sendBroadcast(
                    Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, uri)
                )
                Timber.tag(TAG).i("MediaScanner broadcast fallback: $uri")
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to notify media scanner")
        }
    }

    private fun getMimeType(fileName: String): String {
        return when {
            fileName.endsWith(".JPG", ignoreCase = true) -> "image/jpeg"
            fileName.endsWith(".NEF", ignoreCase = true) -> "image/x-nikon-nef"
            fileName.endsWith(".PNG", ignoreCase = true) -> "image/png"
            fileName.endsWith(".MOV", ignoreCase = true) -> "video/quicktime"
            fileName.endsWith(".MP4", ignoreCase = true) -> "video/mp4"
            else -> "application/octet-stream"
        }
    }
}

/** 相机照片 EXIF 里的镜头信息（LensMake 可为空，LensModel 一般总有） */
data class CameraLensExif(
    val make: String?,
    val model: String?
)

/**
 * 相机文件信息
 */
data class CameraFile(
    val handle: Int,
    val fileName: String,
    val size: Long,
    val formatCode: Int,
    val storageId: Int,
    val format: CameraFileFormat = CameraFileFormat.OTHER,
    /**
     * 拍摄时间（epoch millis）；null 表示无法获取。
     *
     * 来源与优先级：
     * - 相机侧：PTP ObjectInfo 的 DateCreated（相机写入的拍摄时间），缺失回退 DateModified
     * - 本地侧：MediaStore 的 DATE_TAKEN（系统索引时已从 EXIF 提取），缺失回退 DATE_MODIFIED
     *
     * 为 null 的文件在排序时统一排在「有时间数据」的文件之后，不参与时间比较。
     */
    val captureTimeMillis: Long? = null,
    /**
     * 机内保护状态原值（PTP ProtectionStatus，u16）；**null = 机身未报告这一项**，
     * 不等于「未保护」。FR-16 的筛选必须把这两种情况分开，否则批量属性路径
     * 一旦不含保护列，「只传已保护的」会静默筛出空列表，看着像"你没保护过任何一张"。
     *
     * 两条来源：逐张 `0x1008 GetObjectInfo` 的结构里必有此字段；
     * 批量 `0x9805 GetObjectPropList` 则随机型返回的属性集而定。
     */
    val protectionStatus: Int? = null,
    /**
     * 这一次拍摄的另一张（JPG）句柄；null 表示没有配对的 JPG，或相册未开启成对显示。
     *
     * 只用于两件事：格子上多打一个「+JPG」角标、入队时把该下的一张找回来。
     * **界面上这一格的"已下载"仍然只看 RAW 自己**——否则会出现"传了 JPG 就显示
     * NEF 也传了"，那是假信息（FR-17 验收②）。
     */
    val pairedJpegHandle: Int? = null,

    /**
     * 机内评级原值（星级，0~5）；**null = 机身未报告这一项**（不等于"未评级"）。
     *
     * v2.6.4：与 [protectionStatus] 同一套约定 —— 批量属性路径（0x9805）返回哪些列
     * 随机型而定，一旦某机型不带评级列，把 null 当 0 会让「只显示已筛选的」筛出空列表，
     * 用户看到的是"我明明给照片打过星"。
     *
     * 现实约束（如实记录）：尼康机内评级主要写在**文件自身的元数据**里，
     * 通过 PTP 暴露该属性的机型/固件有限。所以这个字段绝大多数情况为 null，
     * 此时"已筛选"等价于"已保护"——这一点在筛选文档与 UI 文案里都写明了，不含糊。
     */
    val rating: Int? = null,
    val localFolder: String? = null,
    /** ObjectInfo only: a real parent accompanied by DateCreated, never DateModified alone. */
    val captureProof158: String? = null,
)

/**
 * 相机文件格式分类。传输页只展示照片（JPEG/RAW），视频与其他文件不进列表。
 */
enum class CameraFileFormat {
    JPEG,
    RAW,
    VIDEO,
    OTHER
}

val CameraFile.isPhoto: Boolean
    get() = format == CameraFileFormat.JPEG || format == CameraFileFormat.RAW

internal fun classifyFormat(formatCode: Int, fileName: String): CameraFileFormat {
    val upperName = fileName.uppercase()
    return when {
        formatCode == 0x3801 || formatCode == 0x3808 || formatCode == 0x380B ||
                upperName.endsWith(".JPG") || upperName.endsWith(".JPEG") -> CameraFileFormat.JPEG
        formatCode == 0xB103 ||
                upperName.endsWith(".NEF") || upperName.endsWith(".NRW") ||
                upperName.endsWith(".ARW") || upperName.endsWith(".CR2") ||
                upperName.endsWith(".DNG") -> CameraFileFormat.RAW
        formatCode in VIDEO_FORMAT_CODES ||
                upperName.endsWith(".MOV") || upperName.endsWith(".MP4") ||
                upperName.endsWith(".AVI") -> CameraFileFormat.VIDEO
        else -> CameraFileFormat.OTHER
    }
}

private val VIDEO_FORMAT_CODES = setOf(0x300A, 0x300B, 0x300D, 0xB104, 0xB982, 0xB980)

/**
 * 传输任务
 */
data class TransferTask(
    val file: CameraFile,
    var status: TransferTaskStatus,
    var tempFile: File? = null,
    /** 最近一次失败的原因（队列页展示用）；重新排队时清空。 */
    var failReason: String? = null,
    var automatic: AutoOutput? = null,
    var outputPath: String? = null,
    val destination62: String? = null,
    // A snapshot retains the queue incarnation, never a file lease or cancellation pin.
    private var row191: Any = CardRow212(null),
) {
    // Keep the admission immutable for subsequent reconnect/retry checks.
    // Only projected snapshots get the verified session. Old snapshots never mutate.
    private class Visit216(val owner:CardRow212,val visit:ManualEpoch186,val plan:AutoOutput)
    private var projected216:Visit216?=null
    private fun identity216():Any=(row191 as? Visit216)?.owner ?: row191
    internal fun renew219() {
        val original = row191 as CardRow212
        row191 = CardRow212(original.visit)
        projected216 = null
    }
    internal fun sameRow191(other: TransferTask) = identity216() === other.identity216()
    internal fun rowKey212(): Long = (identity216() as CardRow212).key
    internal fun visit212(): ManualEpoch186? = (row191 as? Visit216)?.visit ?: (row191 as? CardRow212)?.visit
    internal fun rebound216(resolved:AutoOutput, visit:ManualEpoch186):Boolean {
        val original=automatic ?: return false
        val owner=row191 as? CardRow212 ?: return false
        val session=resolved.usbSession45 ?: return false
        if(status!=TransferTaskStatus.DOWNLOADING || original.usbSession45==null ||
            original.captureReceipt.isNullOrBlank() || original.legacyReceipt188.isNullOrBlank() ||
            original.captureFingerprint.isNullOrBlank() || original.captureEpoch==null ||
            visit.wire!=IntakeWire(IntakeChannel.USB,session) || visit.camera!=resolved.captureEpoch ||
            resolved!=original.copy(usbSession45=session,captureEpoch=visit.camera))return false
        projected216=Visit216(owner,visit,resolved)
        return true
    }
    internal fun snapshot216():TransferTask {
        val view=projected216 ?: return copy()
        return copy(row191=view,automatic=view.plan)
    }

    // Ephemeral. Not a data-class constructor property, so snapshots do not inherit it.
    @Volatile internal var admission131:kotlinx.coroutines.CompletableDeferred<String?>?=null

    // Like admission131, never inherited by a UI snapshot or a reconstructed queue.
    @Volatile internal var uncertain228=false
    @Volatile internal var part185:Pair<File,UsbEpoch185>?=null

    @Volatile internal var manual186:ManualEpoch186?=null
    @Volatile internal var manualFile186:File?=null
    internal fun ownsManual186()=tempFile!=null && tempFile===manualFile186

    internal fun reserveManual186(root:File):File {
        val old=tempFile
        if(old!=null && ownsManual186() && old.parentFile==root && UsbEpoch185.partName.matches(old.name))return old
        return usbTicketFile46(root,null).also { tempFile=it;manualFile186=it }
    }
    internal fun bindManual186(root:File):File {
        val path=reserveManual186(root)
        if(java.nio.file.Files.exists(path.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            check(java.nio.file.Files.isRegularFile(path.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
        return path
    }
    internal fun ownsPart185():Boolean = tempFile!=null && part185?.first===tempFile

    internal fun bindPart185(root:File, stamp:UsbEpoch185) {
        val old=tempFile
        val owned=ownsPart185()
        // A reusable object identity does not certify bytes from an earlier mount.
        // The old path may be full length. Drop it before the complete-file fast path.
        val same=owned && part185?.second==stamp
        val safe=old!=null && old.parentFile==root && UsbEpoch185.partName.matches(old.name)
        if(owned && !same && safe) {
            discardParts132(root,listOf(this),emptyList())
            check(!old!!.exists()) { "无法清退旧 USB 分段文件" }
        }
        val file=if(safe && (same || !owned && !old!!.exists())) old!! else usbTicketFile46(root,null)
        if(java.nio.file.Files.exists(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            check(same && java.nio.file.Files.isRegularFile(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))
        tempFile=file
        part185=file to stamp
    }
}

internal data class ManualEpoch186(val wire:IntakeWire,val camera:Long,val card:Long)

internal data class UsbEpoch185(val session:Int,val camera:Long,val card:Long) {
    companion object {
        val partName=Regex("usb46_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.part")
    }
}

enum class TransferTaskStatus {
    PENDING, DOWNLOADING, COMPLETED, FAILED, CANCELLED
}

/**
 * 传输状态
 */
sealed class TransferState {
    data object Idle : TransferState()
    data class Downloading(
        val file: CameraFile, val received: Long, val total: Long, val processing: Boolean = false,
        val stagedBytes: Long = 0,
    ) : TransferState()
    data object Paused : TransferState()
    data class Completed(val file: CameraFile) : TransferState()
}

/**
 * 传输结果
 */
sealed class TransferResult {
    data class Success(val path: String) : TransferResult()
    // A contradictory USB identity is terminal for this request. A second transport
    // or a queue retry could otherwise publish a different object under this ticket.
    data class Failed @JvmOverloads constructor(val reason: String, val sourceChanged166:Boolean=false, val uncertain228:Boolean=false) : TransferResult()
    data object Cancelled : TransferResult()
}

/**
 * 单个文件的下载进度（预览页按 handle 订阅，对应 [TransferManager.observeDownloadProgress]）。
 */
sealed class DownloadProgress {
    /** 不在队列中，也未下载过 → 显示「下载」按钮态 */
    data object NotQueued : DownloadProgress()
    /** 已入队，等待下载 */
    data object Queued : DownloadProgress()
    /** 下载中（received/total 字节） */
    data class Downloading(val received: Long, val total: Long) : DownloadProgress()
    /** 已完成（本地路径） */
    data class Completed(val localPath: String) : DownloadProgress()
    /** 下载失败 */
    data class Failed(val reason: String) : DownloadProgress()
}

/** 进度归约中间态：纯内存判定，不含 DB 查询 */
private sealed class ProgressPhase {
    data class Downloading(val received: Long, val total: Long) : ProgressPhase()
    data object Queued : ProgressPhase()
    data object Failed : ProgressPhase()
    data object Done : ProgressPhase()
    data object Absent : ProgressPhase()
}

/**
 * 相机传输通道抽象：USB 有线优先，WiFi PTP 兜底。
 */
private interface CameraTransport {
    val isConnected: Boolean
    suspend fun storageIds(): List<Int>
    suspend fun objectHandles(storageId: Int): List<Int>
    suspend fun objectInfo(handle: Int): ByteArray?
    suspend fun captureRoster(op: Int, params: List<Int>): ByteArray?
    /**
     * MTP 批量元数据（0x9805 GetObjectPropList）：一次往返取回全部对象的属性。
     * 返回 null 表示该通道/机身不支持，调用方回退到逐个 [objectInfo]。
     */
    suspend fun objectPropList(): List<MtpObjectProps>?
    suspend fun getObject(
        handle: Int,
        onProgress: ((Long, Long) -> Unit)? = null,
        sink: OutputStream? = null
    ): ByteArray?
    suspend fun thumbnail(handle: Int): ByteArray?
    suspend fun largeThumbnail(handle: Int): ByteArray?
    suspend fun partialObject(
        handle: Int,
        offset: Int,
        size: Int,
        sink: OutputStream? = null
    ): ByteArray?
    suspend fun deleteObject(handle: Int): Boolean
    /** 整段传输标记：WiFi PTP 下放宽命令超时并豁免心跳/event 静默判死；USB/AP no-op。 */
    fun setBulkTransferActive(active: Boolean)
}

private class PtpTransport(
    private val ptp: PtpSessionManager
) : CameraTransport {
    override val isConnected: Boolean get() = ptp.isConnected()
    override suspend fun storageIds(): List<Int> = ptp.getStorageIds()
    override suspend fun objectHandles(storageId: Int): List<Int> =
        ptp.getObjectHandles(storageId)
    override suspend fun objectInfo(handle: Int): ByteArray? = ptp.getObjectInfo(handle)
    override suspend fun captureRoster(op: Int, params: List<Int>): ByteArray? =
        (ptp.sendCommandWithData(op, params) as? PtpDataResult.Success)?.data
    override suspend fun objectPropList(): List<MtpObjectProps>? = runCatching {
        val result = ptp.sendCommandWithData(
            PtpConstants.OP_MTP_GET_OBJECT_PROP_LIST, listOf(-1, 0, -1, 0, -1)
        )
        val data = (result as? PtpDataResult.Success)?.data ?: return null
        MtpObjectPropListParser.parse(data)
    }.getOrNull()
    override suspend fun getObject(handle: Int, onProgress: ((Long, Long) -> Unit)?, sink: OutputStream?): ByteArray? =
        ptp.getObject(handle, onProgress, sink)
    override suspend fun thumbnail(handle: Int): ByteArray? = ptp.getThumbnail(handle)
    override suspend fun largeThumbnail(handle: Int): ByteArray? = ptp.getLargeThumbnail(handle)
    override suspend fun partialObject(handle: Int, offset: Int, size: Int, sink: OutputStream?): ByteArray? =
        ptp.getPartialObject(handle, offset, size, sink)
    override suspend fun deleteObject(handle: Int): Boolean = ptp.deleteObject(handle)
    override fun setBulkTransferActive(active: Boolean) = ptp.setBulkTransferActive(active)
}

private class UsbTransport(
    private val usb: UsbPtpManager
) : CameraTransport {
    override val isConnected: Boolean get() = usb.isConnected()
    override suspend fun storageIds(): List<Int> = usb.getStorageIds()
    override suspend fun objectHandles(storageId: Int): List<Int> =
        usb.getObjectHandles(storageId)
    override suspend fun objectInfo(handle: Int): ByteArray? = usb.getObjectInfo(handle)
    override suspend fun captureRoster(op: Int, params: List<Int>): ByteArray? =
        usb.sendCommandWithData(op, params)
    override suspend fun objectPropList(): List<MtpObjectProps>? = usb.getObjectPropList()
    // USB 事务层流式重组：sink 直接吃数据阶段字节流，内存 O(64KB)
    override suspend fun getObject(handle: Int, onProgress: ((Long, Long) -> Unit)?, sink: OutputStream?): ByteArray? =
        usb.getObject(handle, onProgress, sink)
    override suspend fun thumbnail(handle: Int): ByteArray? = usb.getThumbnail(handle)
    override suspend fun largeThumbnail(handle: Int): ByteArray? = usb.getLargeThumbnail(handle)
    override suspend fun partialObject(handle: Int, offset: Int, size: Int, sink: OutputStream?): ByteArray? =
        usb.getPartialObject(handle, offset, size, sink)
    suspend fun readPart(handle: Int, offset: Int, size: Int, sink: OutputStream, window: PreviewTransfer): ByteArray? =
        usb.getPartialObject(handle, offset, size, sink) { held ->
            if (usb.previewActive) window.observe(size, held)
        }
    override suspend fun deleteObject(handle: Int): Boolean = usb.deleteObject(handle)
    override fun setBulkTransferActive(active: Boolean) = Unit
}

/**
 * AP 直连通道（工作树连接方案会话）。读取语义与 [PtpTransport] 对齐：
 * 批量元数据（0x9805）不走该通道，返回 null 由上层回退逐条读取 ObjectInfo。
 */
private class ApTransport(
    private val ap: com.nikonlink.app.device.ap.ApConnectionService
) : CameraTransport {
    override val isConnected: Boolean get() = ap.isConnected()

    override suspend fun storageIds(): List<Int> =
        ap.session()?.listStorages()?.map { it.storageId } ?: emptyList()

    override suspend fun objectHandles(storageId: Int): List<Int> =
        ap.session()?.listObjectHandles(storageId, 0)?.map { it.toInt() } ?: emptyList()

    override suspend fun objectInfo(handle: Int): ByteArray? =
        ap.bridge()?.rawTransact(PtpConstants.OP_GET_OBJECT_INFO, listOf(handle))
            ?.takeIf { it.isOk }?.dataIn?.takeIf { it.isNotEmpty() }

    override suspend fun captureRoster(op: Int, params: List<Int>): ByteArray? =
        ap.bridge()?.rawTransact(op, params)?.takeIf { it.isOk }?.dataIn
    override suspend fun objectPropList(): List<MtpObjectProps>? = null

    override suspend fun getObject(
        handle: Int,
        onProgress: ((Long, Long) -> Unit)?,
        sink: OutputStream?
    ): ByteArray? {
        if (sink != null) {
            // AP 引擎自带整对象流式下载（GetObject）：数据包直接写 sink，
            // 不在内存里攒 ByteArrayOutputStream，也不按 4MB 反复发分段命令。
            // 失败返回 null，上层会回退到分段续传。
            val bridge = ap.bridge() ?: return null
            val ok = bridge.download(handle.toLong(), sink) { received, total ->
                onProgress?.invoke(received, total)
            }
            return if (ok) ByteArray(0) else null
        }
        val session = ap.session() ?: return null
        val out = java.io.ByteArrayOutputStream()
        var received = 0L
        session.readObject(handle.toLong(), 0L) { chunk ->
            received += chunk.size
            out.write(chunk)
            onProgress?.invoke(received, 0L)
        }
        return out.toByteArray()
    }

    override suspend fun thumbnail(handle: Int): ByteArray? =
        ap.session()?.getThumbnail(handle.toLong())?.takeIf { it.isNotEmpty() }

    override suspend fun largeThumbnail(handle: Int): ByteArray? =
        ap.bridge()?.rawTransact(PtpConstants.OP_NIKON_GET_LARGE_THUMB, listOf(handle))
            ?.takeIf { it.isOk }?.dataIn?.takeIf { it.isNotEmpty() }

    override suspend fun partialObject(
        handle: Int,
        offset: Int,
        size: Int,
        sink: OutputStream?
    ): ByteArray? {
        val session = ap.session() ?: return null
        val data = session.readRange(handle.toLong(), offset.toLong(), size)
        if (sink != null && data.isNotEmpty()) sink.write(data)
        return data
    }

    override suspend fun deleteObject(handle: Int): Boolean {
        val session = ap.session() ?: return false
        return runCatching {
            session.deleteObject(handle.toLong())
            true
        }.getOrDefault(false)
    }

    override fun setBulkTransferActive(active: Boolean) = Unit
}

private fun trustedSerial234(scope:String?):Boolean {
    if(scope==null || !scope.startsWith("usb:"))return false
    val serial=scope.removePrefix("usb:").trim()
    return serial.isNotEmpty() && serial.any { it!='0' } &&
        !serial.equals("unknown",true) && !serial.equals("null",true)
}

internal fun AutoOutput?.volatile234():Boolean =
    this?.usbSession45!=null && captureInstanceScope?.startsWith("visit234:")==true
