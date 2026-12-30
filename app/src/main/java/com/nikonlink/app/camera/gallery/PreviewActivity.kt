package com.nikonlink.app.camera.gallery

import com.nikonlink.app.shared.ui.glass.optionButtons
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.SparseArray
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.R
import com.nikonlink.app.camera.data.PhotoMarkRepository
import com.nikonlink.app.camera.share.ShareActivity
import com.nikonlink.app.camera.share.ShareDraft
import com.nikonlink.app.camera.share.ShareDraftStore
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.preview.PreviewPageUi
import com.nikonlink.app.ui.preview.PreviewScreen
import com.nikonlink.app.ui.preview.PreviewUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 全屏预览页（P2-2d Compose 迁移：HorizontalPager + AndroidView(PreviewZoomImageView)）。
 */
@AndroidEntryPoint
class PreviewActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "Preview"

        private const val EXTRA_HANDLES = "handles"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_SIZES = "sizes"
        private const val EXTRA_FORMAT_CODES = "format_codes"
        private const val EXTRA_STORAGE_IDS = "storage_ids"
        private const val EXTRA_CAPTURE_TIMES = "capture_times"
        private const val EXTRA_POSITION = "position"
        private const val EXTRA_PAIR_HANDLES = "pair_handles"
        private const val EXTRA_PAIR_NAMES = "pair_names"
        private const val EXTRA_PAIR_SIZES = "pair_sizes"
        private const val EXTRA_PAIR_FORMAT_CODES = "pair_format_codes"
        private const val EXTRA_PAIR_STORAGE_IDS = "pair_storage_ids"

        private const val PREVIEW_MIN_EDGE_PX = 1200

        fun start(context: Context, file: CameraFile) {
            start(context, listOf(file), 0)
        }

        fun start(
            context: Context,
            files: List<CameraFile>,
            position: Int,
            scope47:String?=null,
            pairOf: (CameraFile) -> CameraFile? = { null },
        ) {
            val safePos = position.coerceIn(0, (files.size - 1).coerceAtLeast(0))
            context.startActivity(Intent(context, PreviewActivity::class.java).apply {
                putExtra(EXTRA_HANDLES, files.map { it.handle }.toIntArray())
                putExtra(EXTRA_NAMES, files.map { it.fileName }.toTypedArray())
                putExtra(EXTRA_SIZES, files.map { it.size }.toLongArray())
                putExtra(EXTRA_FORMAT_CODES, files.map { it.formatCode }.toIntArray())
                putExtra(EXTRA_STORAGE_IDS, files.map { it.storageId }.toIntArray())
                putExtra(EXTRA_CAPTURE_TIMES, files.map { it.captureTimeMillis ?: 0L }.toLongArray())
                putExtra(EXTRA_POSITION, safePos)
                putExtra("review_scope47",scope47)
                val pairs = files.map(pairOf)
                if (pairs.any { it != null }) {
                    putExtra(EXTRA_PAIR_HANDLES, pairs.map { it?.handle ?: -1 }.toIntArray())
                    putExtra(EXTRA_PAIR_NAMES, pairs.map { it?.fileName ?: "" }.toTypedArray())
                    putExtra(EXTRA_PAIR_SIZES, pairs.map { it?.size ?: 0L }.toLongArray())
                    putExtra(EXTRA_PAIR_FORMAT_CODES, pairs.map { it?.formatCode ?: 0 }.toIntArray())
                    putExtra(EXTRA_PAIR_STORAGE_IDS, pairs.map { it?.storageId ?: 0 }.toIntArray())
                }
            })
        }
    }

    @Inject
    lateinit var transferManager: TransferManager

    @Inject
    lateinit var thumbnailCache: ThumbnailCache

    @Inject
    lateinit var photoMarkRepository: PhotoMarkRepository

    @Inject
    lateinit var shareDraftStore: ShareDraftStore

    @Inject
    lateinit var settings: AppSettings

    private val uiState = MutableStateFlow(PreviewUiState())
    private lateinit var files: List<CameraFile>
    private var pairs: Map<Int, CameraFile> = emptyMap()
    private val previewHdInFlight = mutableSetOf<Int>()
    private val loadingHandles = mutableSetOf<Int>()
    private val zoomViews = SparseArray<PreviewZoomImageView>()
    private var file: CameraFile = CameraFile(0, "", 0, 0, 0)
    private var currentPosition = 0
    private val downloadResults = mutableMapOf<Int, String>()
    private var progressJob: Job? = null
    private val downloadHandles = mutableMapOf<Int, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scope164 = intent.getStringExtra("review_scope47")
        val initial164 = CardScope47.roster164(scope164) ?: buildFilesFromIntent()
        pairs = buildPairsFromIntent(initial164)
        files = CardScope47.remaining164(scope164,initial164)
        if (files.isEmpty()) {
            finish()
            return
        }
        currentPosition = intent.getIntExtra(EXTRA_POSITION, 0).coerceIn(0, files.size - 1)
        file = files[currentPosition]

        uiState.value = PreviewUiState(
            pages = files.map { PreviewPageUi(handle = it.handle, fileName = it.fileName) },
            currentIndex = currentPosition,
            fileName = file.fileName,
            pageCounterText = "${currentPosition + 1} / ${files.size}",
        )

        setContent {
            NLinkTheme {
                val state by uiState.collectAsStateWithLifecycle()
                PreviewScreen(
                    state = state,
                    onPageChanged = { pos -> onPageSelected(pos) },
                    onRequestLoadPage = { pos -> loadPage(pos) },
                    onZoomViewBound = { pos, zv ->
                        if (zv != null) zoomViews.put(pos, zv) else zoomViews.remove(pos)
                    },
                    onBack = { finish() },
                    onMore = { showMoreDialog() },
                    onToggleMark = { toggleMark() },
                    onDownload = { download() },
                    onShowExif = { showInfoSheet() },
                    onShare = { openSharePage() },
                    onDelete = { deleteCurrent() },
                )
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val zv = zoomViews.get(currentPosition)
                    if (zv != null && zv.isZoomed) zv.resetZoom() else finish()
                }
            },
        )

        observeMarkState()
        refreshMarkState()
    }

    override fun onStart() {
        super.onStart()
        subscribeProgress()
    }

    override fun onStop() {
        progressJob?.cancel()
        progressJob = null
        super.onStop()
    }

    private fun onPageSelected(position: Int) {
        if (files.isEmpty()) return
        val safe = position.coerceIn(0, files.lastIndex)
        currentPosition = safe
        file = files[safe]
        uiState.update {
            it.copy(
                currentIndex = safe,
                fileName = file.fileName,
                pageCounterText = "${safe + 1} / ${files.size}",
            )
        }
        refreshMarkState()
        subscribeProgress()
    }

    private fun showMoreDialog() {
        NlGlass.dialog(this)
            .setTitle(file.fileName)
            .optionButtons(arrayOf("下载照片", "查看拍摄信息")) { _, which ->
                when (which) {
                    0 -> download()
                    1 -> showInfoSheet()
                }
            }
            .show()
    }

    private fun subscribeProgress() {
        progressJob?.cancel()
        val handle = file.handle
        progressJob = lifecycleScope.launch {
            transferManager.observeDownloadProgress(downloadHandles[handle] ?: handle).collect { progress ->
                if (handle != file.handle) return@collect
                renderDownloadProgress(progress, handle)
            }
        }
    }

    private fun renderDownloadProgress(progress: DownloadProgress, handle: Int) {
        when (progress) {
            is DownloadProgress.Downloading -> {
                val totalKnown = progress.total > 0 && progress.total != 0xFFFFFFFFL
                val frac = if (totalKnown) {
                    (progress.received.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
                } else null
                val label = if (frac != null) "下载中 ${(frac * 100).toInt()}%" else "下载中"
                uiState.update {
                    it.copy(
                        downloadInProgress = true,
                        downloadProgress = frac,
                        downloadLabel = label,
                        downloadCompleted = false,
                    )
                }
            }
            DownloadProgress.Queued -> {
                uiState.update {
                    it.copy(
                        downloadInProgress = true,
                        downloadProgress = null,
                        downloadLabel = "排队中",
                        downloadCompleted = false,
                    )
                }
            }
            is DownloadProgress.Completed -> {
                val posOfHandle = files.indexOfFirst { it.handle == handle }
                if (posOfHandle >= 0) downloadResults[posOfHandle] = progress.localPath
                uiState.update {
                    it.copy(
                        downloadInProgress = false,
                        downloadProgress = 1f,
                        downloadLabel = "已完成",
                        downloadCompleted = true,
                    )
                }
            }
            is DownloadProgress.Failed -> {
                uiState.update {
                    it.copy(
                        downloadInProgress = false,
                        downloadProgress = null,
                        downloadLabel = "重试",
                        downloadCompleted = false,
                    )
                }
            }
            DownloadProgress.NotQueued -> {
                uiState.update {
                    it.copy(
                        downloadInProgress = false,
                        downloadProgress = null,
                        downloadLabel = "下载",
                        downloadCompleted = false,
                    )
                }
            }
        }
    }

    private fun loadPage(position: Int) {
        val target = files.getOrNull(position) ?: return
        val existing = uiState.value.pages.getOrNull(position)
        if (existing?.bitmap != null || !loadingHandles.add(target.handle)) return

        lifecycleScope.launch {
            try {
                var bitmap = withContext(Dispatchers.IO) {
                    thumbnailCache.get(target.handle, ThumbnailCache.PREVIEW_EDGE_PX)
                }
                if (bitmap == null) {
                    val bytes = withContext(Dispatchers.IO) {
                        runCatching { transferManager.fetchThumbnail(target.handle) }.getOrNull()
                    }
                    if (bytes != null) {
                        bitmap = withContext(Dispatchers.IO) {
                            thumbnailCache.putBytes(target.handle, bytes, ThumbnailCache.PREVIEW_EDGE_PX)
                        }
                    }
                }
                updatePageBitmap(target.handle, bitmap, failed = bitmap == null)
                if (bitmap != null) {
                    upgradePreviewIfNeeded(target, bitmap)
                }
            } finally {
                loadingHandles.remove(target.handle)
            }
        }
    }

    private fun updatePageBitmap(handle: Int, bitmap: Bitmap?, failed: Boolean) {
        uiState.update { st ->
            st.copy(
                pages = st.pages.map { p ->
                    if (p.handle == handle) {
                        p.copy(bitmap = bitmap ?: p.bitmap, loading = false, failed = failed)
                    } else p
                }
            )
        }
    }

    private fun upgradePreviewIfNeeded(f: CameraFile, current: Bitmap) {
        if (f.handle < 0) return
        if (maxOf(current.width, current.height) >= PREVIEW_MIN_EDGE_PX) return
        if (!previewHdInFlight.add(f.handle)) return
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { transferManager.fetchThumbnail(f.handle) }.getOrNull()
                } ?: return@launch
                val hd = withContext(Dispatchers.IO) {
                    thumbnailCache.putBytes(f.handle, bytes, ThumbnailCache.PREVIEW_EDGE_PX)
                } ?: return@launch
                if (maxOf(hd.width, hd.height) > maxOf(current.width, current.height)) {
                    updatePageBitmap(f.handle, hd, failed = false)
                }
            } finally {
                previewHdInFlight.remove(f.handle)
            }
        }
    }

    private fun buildFilesFromIntent(): List<CameraFile> {
        val handles = intent.getIntArrayExtra(EXTRA_HANDLES) ?: intArrayOf()
        val names = intent.getStringArrayExtra(EXTRA_NAMES) ?: arrayOf()
        val sizes = intent.getLongArrayExtra(EXTRA_SIZES) ?: longArrayOf()
        val formatCodes = intent.getIntArrayExtra(EXTRA_FORMAT_CODES) ?: intArrayOf()
        val storageIds = intent.getIntArrayExtra(EXTRA_STORAGE_IDS) ?: intArrayOf()
        val captureTimes = intent.getLongArrayExtra(EXTRA_CAPTURE_TIMES) ?: longArrayOf()
        return handles.indices.map { i ->
            val name = names.getOrNull(i) ?: ""
            val fc = formatCodes.getOrNull(i) ?: 0
            CameraFile(
                handle = handles.getOrNull(i) ?: 0,
                fileName = name,
                size = sizes.getOrNull(i) ?: 0,
                formatCode = fc,
                storageId = storageIds.getOrNull(i) ?: 0,
                format = classifyFormat(fc, name),
                captureTimeMillis = captureTimes.getOrNull(i)?.takeIf { it > 0 },
            )
        }
    }

    private fun buildPairsFromIntent(files: List<CameraFile>): Map<Int, CameraFile> {
        val handles = intent.getIntArrayExtra(EXTRA_PAIR_HANDLES) ?: return emptyMap()
        val names = intent.getStringArrayExtra(EXTRA_PAIR_NAMES) ?: arrayOf()
        val sizes = intent.getLongArrayExtra(EXTRA_PAIR_SIZES) ?: longArrayOf()
        val formatCodes = intent.getIntArrayExtra(EXTRA_PAIR_FORMAT_CODES) ?: intArrayOf()
        val storageIds = intent.getIntArrayExtra(EXTRA_PAIR_STORAGE_IDS) ?: intArrayOf()
        val out = HashMap<Int, CameraFile>()
        for (i in files.indices) {
            val h = handles.getOrNull(i) ?: continue
            if (h == -1) continue
            val name = names.getOrNull(i) ?: ""
            val fc = formatCodes.getOrNull(i) ?: 0
            out[files[i].handle] = CameraFile(
                handle = h,
                fileName = name,
                size = sizes.getOrNull(i) ?: 0,
                formatCode = fc,
                storageId = storageIds.getOrNull(i) ?: 0,
                format = classifyFormat(fc, name),
            )
        }
        return out
    }

    private fun filesToDownload(target: CameraFile): List<CameraFile> {
        if (!com.nikonlink.app.shared.ui.glass.UiFlags.rawPairEnabled(this)) return listOf(target)
        val twin = pairs[target.handle] ?: return listOf(target)
        val raw = if (target.format == CameraFileFormat.RAW) target else twin
        val jpeg = if (target.format == CameraFileFormat.RAW) twin else target
        val plan = RawJpegPairing.Plan(
            hiddenJpegHandles = setOf(jpeg.handle),
            jpegOfRaw = mapOf(raw.handle to jpeg.handle),
            rawOfJpeg = mapOf(jpeg.handle to raw.handle),
        )
        val mode = when (settings.rawPairDownloadMode) {
            AppSettings.RAW_PAIR_MODE_RAW -> RawJpegPairing.DownloadMode.RAW_ONLY
            AppSettings.RAW_PAIR_MODE_JPEG -> RawJpegPairing.DownloadMode.JPEG_ONLY
            else -> RawJpegPairing.DownloadMode.BOTH
        }
        val byHandle = mapOf(raw.handle to raw, jpeg.handle to jpeg)
        return RawJpegPairing.expand(listOf(target), plan, mode) { byHandle[it] }
    }

    private fun observeMarkState() {
        lifecycleScope.launch {
            photoMarkRepository.observeAll().collect {
                val marked = withContext(Dispatchers.Default) {
                    photoMarkRepository.isMarked(file)
                }
                uiState.update { it.copy(isMarked = marked) }
            }
        }
    }

    private fun refreshMarkState() {
        lifecycleScope.launch {
            val marked = photoMarkRepository.isMarked(file)
            uiState.update { it.copy(isMarked = marked) }
        }
    }

    private fun toggleMark() {
        lifecycleScope.launch {
            val marked = photoMarkRepository.isMarked(file)
            runCatching {
                if (marked) {
                    photoMarkRepository.unmark(listOf(file))
                } else {
                    photoMarkRepository.mark(listOf(file))
                    if (settings.markAutoDownload && transferManager.hasActiveSession()) {
                        transferManager.enqueue(filesToDownload(file))
                    }
                }
            }.onFailure { e ->
                Timber.tag(TAG).w(e, "Toggle mark failed")
            }
        }
    }

    private fun showInfoSheet() {
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { collectInfo() }
            val sheet = NlGlass.sheet(this@PreviewActivity)
            val container = android.widget.LinearLayout(this@PreviewActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(20), dp(16), dp(20), dp(20))
            }
            val title = android.widget.TextView(this@PreviewActivity).apply {
                text = "拍摄信息"
                setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimensionPixelSize(R.dimen.font_title).toFloat(),
                )
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            container.addView(title)

            val body = android.widget.TextView(this@PreviewActivity).apply {
                text = info.text
                setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimensionPixelSize(R.dimen.font_caption).toFloat(),
                )
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextColor(getColor(R.color.text_primary))
                setPadding(0, dp(12), 0, dp(12))
                setTextIsSelectable(true)
            }
            container.addView(body)

            val copyBtn = android.widget.TextView(this@PreviewActivity).apply {
                text = "复制全部"
                gravity = android.view.Gravity.CENTER
                setBackgroundResource(R.drawable.bg_chip_selected)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setTextColor(getColor(R.color.on_primary))
                setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimensionPixelSize(R.dimen.font_caption).toFloat(),
                )
                setOnClickListener {
                    val clipboard = getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("N-Link 拍摄信息", info.text))
                    NlFeedback.show(this@PreviewActivity, "已复制拍摄信息")
                    sheet.dismiss()
                }
            }
            val copyWrap = android.widget.FrameLayout(this@PreviewActivity)
            container.addView(copyWrap)
            copyWrap.addView(copyBtn)
            sheet.setContentView(container)
            sheet.show()
        }
    }

    private data class InfoText(val text: String)

    private fun collectInfo(): InfoText {
        val base = buildString {
            append("文件名: ").append(file.fileName).append('\n')
            append("格式: ").append(file.format.name).append('\n')
            append("大小: ").append(formatSize(file.size)).append('\n')
            file.captureTimeMillis?.let {
                append("拍摄时间: ").append(
                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                        .format(java.util.Date(it))
                ).append('\n')
            }
        }
        val exifSources = sequence<ExifInterface?> {
            val thumbFile = runCatching { thumbnailCache.diskFile(file.handle) }.getOrNull()
            yield(thumbFile?.let { path ->
                runCatching { java.io.FileInputStream(path).use { ExifInterface(it) } }.getOrNull()
            })
            val localPath = downloadResults[currentPosition]
            if (localPath != null) {
                yield(runCatching {
                    contentResolver.openInputStream(Uri.parse(localPath))
                        ?.use { stream -> ExifInterface(stream) }
                }.getOrNull())
            }
        }
        for (exif in exifSources) {
            if (exif == null) continue
            val fNumber = rational(exif.getAttribute(ExifInterface.TAG_F_NUMBER))
            val exposure = rational(exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME))
            val focal = rational(exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH))
            val hasParams = fNumber != null || exposure != null ||
                exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY) != null
            if (!hasParams) continue

            fun tag(name: String): String = exif.getAttribute(name)?.ifBlank { null } ?: "—"
            val detail = buildString {
                append("光圈: ").append(fNumber?.let { "f/${String.format("%.1f", it)}" } ?: "—").append('\n')
                append("快门: ").append(exposure?.let { formatExposure(it) } ?: "—").append('\n')
                append("ISO: ").append(tag(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)).append('\n')
                append("焦距: ").append(
                    focal?.let { "${if (it == it.toLong().toDouble()) it.toLong() else String.format("%.0f", it)} mm" } ?: "—"
                ).append('\n')
                append("机身: ").append(tag(ExifInterface.TAG_MODEL)).append('\n')
                append("镜头: ").append(tag(ExifInterface.TAG_LENS_MODEL)).append('\n')
            }
            return InfoText(base + "\n" + detail)
        }
        return InfoText(base + "\n光圈 / 快门 / ISO 等参数将在下载原图后完整展示。")
    }

    private fun formatExposure(seconds: Double): String =
        if (seconds < 1) "1/${(1 / seconds).roundToInt()} s" else "$seconds s"

    private fun rational(v: String?): Double? {
        val parts = v?.split("/") ?: return null
        val num = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val den = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        return if (den == 0.0) null else num / den
    }

    private fun openSharePage() {
        val isLocal = file.handle < 0
        val item = if (isLocal) {
            ShareDraft.ShareItem(
                fileName = file.fileName,
                size = file.size,
                format = file.format,
                localUri = localContentUri(file.handle).toString(),
            )
        } else {
            ShareDraft.ShareItem(
                fileName = file.fileName,
                size = file.size,
                format = file.format,
                cameraFile = file,
                localUri = downloadResults[currentPosition],
            )
        }
        val draft = ShareDraft(
            items = listOf(item),
            origin = if (isLocal) ShareDraft.Origin.LOCAL else ShareDraft.Origin.CAMERA,
        )
        ShareActivity.start(this, shareDraftStore.put(draft))
    }

    private fun localContentUri(handle: Int): Uri = Uri.withAppendedPath(
        android.provider.MediaStore.Files.getContentUri("external"),
        (-handle).toString(),
    )

    private fun download() {
        val pos = currentPosition
        val target = file
        if (!transferManager.hasActiveSession()) {
            NlFeedback.show(this, "相机未连接，无法下载")
            return
        }
        fun submit(choice: DownloadChoice) {
            if (currentPosition != pos || file.handle != target.handle) return
            val sources = if (choice == DownloadChoice.ORIGINAL) filesToDownload(target)
                else listOf(pairs[target.handle] ?: target)
            if (choice == DownloadChoice.ORIGINAL) transferManager.enqueue(sources)
            else if (!transferManager.enqueueJpeg(sources, choice)) return
            downloadHandles[target.handle] = sources.first().handle
            subscribeProgress()
        }
        if (target.canMakeJpeg()) chooseDownload(this, 1, transferManager.currentRecipe, ::submit)
        else submit(DownloadChoice.ORIGINAL)
    }

    private fun deleteCurrent() {
        val pos = currentPosition
        if (pos !in files.indices) return
        val target = files[pos]
        val confirmedWire=CardScope47.deleteWire164(intent.getStringExtra("review_scope47"),target)
        val visit238=CardScope47.visit238(intent.getStringExtra("review_scope47"),target)
        if(confirmedWire==null || confirmedWire!=transferManager.deletionWire47() ||
            (confirmedWire.channel==IntakeChannel.USB && !transferManager.rawSlotCurrent236(target.storageId,visit238))){
            NlFeedback.show(this,"相机目录或连接已更改，请回图库刷新后重试")
            return
        }
        NlGlass.dialog(this)
            .setTitle("删除照片")
            .setMessage(
                "将删除相机存储卡上的：${target.fileName}\n\n" +
                    "此操作不可撤销；手机上已下载的副本不受影响。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                if (!transferManager.hasActiveSession()) {
                    NlFeedback.show(this, "相机未连接，无法删除")
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    if (currentPosition!=pos || files.getOrNull(pos)!=target ||
                        CardScope47.deleteWire164(intent.getStringExtra("review_scope47"),target)!=confirmedWire) {
                        NlFeedback.show(this@PreviewActivity,"所选内容已更改，请重新选择")
                        return@launch
                    }
                    val result = transferManager.deleteFiles(listOf(target),confirmedWire,confirmedVisit238=visit238)
                    if (result.deleted.isEmpty()) {
                        NlFeedback.show(this@PreviewActivity, result.failure ?: "未删除", long = true)
                        return@launch
                    }
                    CardScope47.removed164(intent.getStringExtra("review_scope47"),target)
                    photoMarkRepository.unmark(listOf(target))
                    val remaining = files.toMutableList().also { it.removeAt(pos) }
                    if (remaining.isEmpty()) {
                        NlFeedback.show(this@PreviewActivity, "已删除")
                        finish()
                        return@launch
                    }
                    files = remaining
                    val nextPos = pos.coerceAtMost(remaining.lastIndex)
                    currentPosition = nextPos
                    file = remaining[nextPos]
                    uiState.update { st ->
                        st.copy(
                            pages = st.pages.filterNot { it.handle == target.handle },
                            currentIndex = nextPos,
                            fileName = file.fileName,
                            pageCounterText = "${nextPos + 1} / ${remaining.size}",
                        )
                    }
                    refreshMarkState()
                    subscribeProgress()
                    NlFeedback.show(this@PreviewActivity, "已删除 ${target.fileName}")
                }
            }
            .show().also(NlGlass::spaceDeleteActions)
    }

    private fun dp(value: Int): Int =
        android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics,
        ).toInt()

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / 1024f / 1024f)
        bytes >= 1024 -> String.format("%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }
}
