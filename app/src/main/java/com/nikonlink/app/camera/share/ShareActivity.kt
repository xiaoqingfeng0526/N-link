package com.nikonlink.app.camera.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.gallery.export.CubeLut
import com.nikonlink.app.camera.gallery.export.ExportStyle
import com.nikonlink.app.camera.gallery.export.LutStore
import com.nikonlink.app.camera.gallery.export.Np3Curve
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.share.ShareScreen
import com.nikonlink.app.ui.share.ShareTargetUi
import com.nikonlink.app.ui.share.ShareThumbUi
import com.nikonlink.app.ui.share.ShareUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.InputStream
import javax.inject.Inject

/**
 * 独立分享页（P2-2c Compose 迁移：setContent 承载 ShareScreen）。
 */
@AndroidEntryPoint
class ShareActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_TOKEN = "share_token"

        private val PREFERRED_TARGETS = listOf(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.tencent.tim",
            "com.sina.weibo",
            "com.alibaba.android.rimet",
            "com.xingin.xhs",
            "com.ss.android.ugc.aweme",
        )

        fun start(context: Context, token: String) {
            context.startActivity(
                Intent(context, ShareActivity::class.java).putExtra(EXTRA_TOKEN, token)
            )
        }
    }

    private enum class Mode { PREVIEW, ORIGINAL }

    private sealed interface Pending {
        data class Package(val target: ShareTargetUi) : Pending
        data object More : Pending
    }

    private data class PrepareOutcome(
        val uris: List<Uri>,
        val skipped: List<String>,
        val failed: List<String>,
        val failures: List<String>,
        val gpsMissing: Int = 0,
        val gpsUnreadable: Int = 0,
    )

    @Inject
    lateinit var draftStore: ShareDraftStore

    @Inject
    lateinit var shareExporter: PreviewShareExporter

    @Inject
    lateinit var transferManager: TransferManager

    @Inject
    lateinit var settings: AppSettings

    private val uiState = MutableStateFlow(ShareUiState())
    private lateinit var draft: ShareDraft
    private var mode = Mode.PREVIEW
    private var prepareJob: Job? = null
    private var preparing = false
    private var preparedUris: List<Uri>? = null
    private var preparedMode: Mode? = null
    private var style = ExportStyle.NONE
    private var preparedStyle = ExportStyle.NONE
    private var lut: CubeLut? = null
    private var lutName: String? = null
    private var pending: Pending? = null
    private var lutReadJob: Job? = null
    private var curveReadJob: Job? = null
    private var curve: Np3Curve? = null

    private val curveLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        curveReadJob?.cancel()
        curveReadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        // Known NP3 recipes fit in 1 KiB. Limit reads from arbitrary SAF sources.
                        val buffer = ByteArray(64 * 1024 + 1)
                        var size = 0
                        while (size < buffer.size) {
                            val count = input.read(buffer, size, buffer.size - size)
                            if (count < 0) break
                            size += count
                        }
                        require(size < buffer.size) { "NP3 文件过大" }
                        buffer.copyOf(size)
                    } ?: error("无法读取文件")
                    Np3Curve.parse(bytes)
                }
            }
            result.onSuccess { selected ->
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "NP3"
                setCurve(selected, if (selected == null) null else name)
                if (selected == null) NlFeedback.show(this@ShareActivity, "此配方只有参数，本次跳过曲线")
            }.onFailure {
                NlFeedback.show(this@ShareActivity, "曲线导入失败：${it.message ?: "文件无效"}")
            }
        }
    }

    private val lutLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lutReadJob?.cancel()
        lutReadJob = lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { LutStore.read(this@ShareActivity, uri) } }
                .onSuccess { imported ->
                    setLut(imported.lut, imported.name)
                    NlFeedback.show(this@ShareActivity, "本次 LUT：${imported.name}")
                }
                .onFailure {
                    NlFeedback.show(this@ShareActivity, "LUT 导入失败：${it.message ?: "格式不支持"}")
                }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val token = intent.getStringExtra(EXTRA_TOKEN)
        val loaded = token?.let { draftStore.take(it) }
        if (loaded == null || loaded.items.isEmpty()) {
            finish()
            return
        }
        draft = loaded
        val canPreview = draft.items.any { it.format == CameraFileFormat.JPEG }
        mode = if (canPreview) Mode.PREVIEW else Mode.ORIGINAL
        style = runCatching { ExportStyle.valueOf(settings.exportStyle) }
            .getOrDefault(ExportStyle.NONE)
        preparedStyle = style
        loadCachedLut()

        uiState.update {
            it.copy(
                subtitle = "共 ${draft.count} 项 · " +
                    if (draft.origin == ShareDraft.Origin.CAMERA) "相机相册" else "手机相册",
                canPreview = canPreview,
                isPreviewMode = mode == Mode.PREVIEW,
                exportStyle = style,
            )
        }

        setContent {
            NLinkTheme {
                val state by uiState.collectAsStateWithLifecycle()
                ShareScreen(
                    state = state,
                    onClose = { finish() },
                    onSelectPreviewMode = { preview ->
                        if (preview && !canPreview) return@ShareScreen
                        switchMode(if (preview) Mode.PREVIEW else Mode.ORIGINAL)
                    },
                    onSelectStyle = { candidate ->
                        if (style == candidate) return@ShareScreen
                        style = candidate
                        uiState.update { st -> st.copy(exportStyle = candidate) }
                        if (mode == Mode.PREVIEW) startPrepare()
                    },
                    onImportLut = {
                        runCatching { lutLauncher.launch(arrayOf("*/*")) }
                            .onFailure { NlFeedback.show(this@ShareActivity, "没有可用的文件选择器") }
                    },
                    onClearLut = {
                        lutReadJob?.cancel()
                        setLut(null, null)
                        NlFeedback.show(this@ShareActivity, "本次分享已清除 LUT")
                    },
                    onImportCurve = {
                        runCatching { curveLauncher.launch(arrayOf("*/*")) }
                            .onFailure { NlFeedback.show(this@ShareActivity, "没有可用的文件选择器") }
                    },
                    onClearCurve = {
                        curveReadJob?.cancel()
                        setCurve(null, null)
                    },
                    onClickTarget = { target -> requestShare(target) },
                    onClickMore = { requestShare(null) },
                )
            }
        }

        refreshLutUi()
        updateQualityUi()
        renderThumbnails()
        renderTargets()
        startPrepare()
    }

    override fun onDestroy() {
        prepareJob?.cancel()
        super.onDestroy()
    }

    private fun loadCachedLut() {
        lut = LutStore.load(filesDir)
        lutName = settings.exportLutName
    }

    private fun setLut(selected: CubeLut?, name: String?) {
        if (selected != null) {
            curve = null
            uiState.update { it.copy(curveName = null) }
        }
        lut = selected
        lutName = name
        refreshLutUi()
        if (mode == Mode.PREVIEW) startPrepare()
    }

    private fun setCurve(selected: Np3Curve?, name: String?) {
        if (selected != null) {
            lut = null
            lutName = null
            refreshLutUi()
        }
        curve = selected
        uiState.update { it.copy(curveName = name) }
        if (mode == Mode.PREVIEW) startPrepare()
    }

    private fun refreshLutUi() {
        uiState.update {
            it.copy(
                lutName = lut?.let { lutName ?: "已导入 LUT" } ?: "未导入（可选）",
                hasLut = lut != null,
            )
        }
    }

    private fun switchMode(next: Mode) {
        if (mode == next) return
        mode = next
        pending = null
        updateQualityUi()
        renderTargets()
        startPrepare()
    }

    private fun updateQualityUi() {
        val preview = mode == Mode.PREVIEW
        val note = when {
            preview && settings.shareKeepGps ->
                "预览副本：长边 2048 · 保留位置信息（设置中已开启「分享副本保留 GPS」）"
            preview ->
                "预览副本：长边 2048 · 去除位置信息，仅保留拍摄参数（可在设置中改为保留）"
            else ->
                "原图：完整分辨率与原始 EXIF。若相机已断线，只能分享已经下载到手机的照片。"
        }
        uiState.update { it.copy(isPreviewMode = preview, qualityNote = note) }
    }

    private fun renderTargets() {
        val mime = mimeType()
        val action = if (draft.count > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND
        val probe = Intent(action).setType(mime)
        val infos = runCatching {
            packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        val targetList = infos
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val iconBmp = runCatching {
                    info.loadIcon(packageManager).toBitmap(width = 128, height = 128).asImageBitmap()
                }.getOrNull()
                ShareTargetUi(
                    packageName = info.activityInfo.packageName,
                    activityName = info.activityInfo.name,
                    label = info.loadLabel(packageManager).toString(),
                    icon = iconBmp,
                )
            }
            .sortedWith(compareBy({ preferredRank(it.packageName) }, { it.label }))

        uiState.update { it.copy(targets = targetList) }
    }

    private fun preferredRank(pkg: String): Int {
        val index = PREFERRED_TARGETS.indexOf(pkg)
        return if (index >= 0) index else PREFERRED_TARGETS.size
    }

    private fun startPrepare() {
        prepareJob?.cancel()
        preparedUris = null
        preparedMode = null
        preparing = true
        uiState.update {
            it.copy(
                preparing = true,
                prepareProgress = 0f,
                prepareText = "正在准备照片…",
                noteText = null,
            )
        }

        val requestedMode = mode
        val options = PreviewShareExporter.ExportOptions(style = style, lut = lut, curve = curve)
        prepareJob = lifecycleScope.launch {
            val outcome = prepareAll(requestedMode, options)
            if (!isActive) return@launch
            preparing = false
            preparedUris = outcome.uris.takeIf { it.isNotEmpty() }
            preparedMode = requestedMode
            preparedStyle = options.style
            uiState.update { it.copy(preparing = false) }
            renderShareNote(outcome)
            if (preparedUris != null) {
                renderThumbnails(preparedUris)
            }
            val queued = pending
            pending = null
            if (preparedUris != null && queued != null) {
                when (queued) {
                    is Pending.Package -> launchShare(queued.target)
                    is Pending.More -> launchShare(null)
                }
            }
        }
    }

    private suspend fun prepareAll(requestedMode: Mode, options: PreviewShareExporter.ExportOptions): PrepareOutcome {
        val uris = mutableListOf<Uri>()
        val skipped = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val failures = mutableListOf<String>()
        var gpsMissing = 0
        var gpsUnreadable = 0

        fun recordGps(result: PreviewShareExporter.ExportResult) {
            gpsMissing += result.gpsMissing.size
            gpsUnreadable += result.gpsUnreadable.size
        }

        val total = draft.count.coerceAtLeast(1)
        draft.items.forEachIndexed { index, item ->
            uiState.update {
                it.copy(prepareText = "正在准备 ${index + 1}/${draft.count} · ${item.fileName}")
            }
            try {
                if (requestedMode == Mode.PREVIEW) {
                    if (item.format != CameraFileFormat.JPEG) {
                        skipped.add(item.fileName)
                        return@forEachIndexed
                    }
                    val local = resolveLocalUri(item)
                    val result = if (local != null) {
                        shareExporter.exportPreviewFromUris(
                            listOf(local to item.fileName),
                            options,
                        ) { _, _ -> }
                    } else {
                        val file = item.cameraFile ?: throw IllegalStateException("没有可用的原图")
                        if (!transferManager.hasActiveSession()) {
                            throw IllegalStateException("尚未下载且相机未连接")
                        }
                        shareExporter.export(
                            listOf(file),
                            options,
                        ) { _, _ -> }
                    }
                    recordGps(result)
                    val uri = result.uris.firstOrNull()
                        ?: throw IllegalStateException(result.failed.firstOrNull() ?: "副本生成失败")
                    uris.add(uri)
                } else {
                    val local = resolveLocalUri(item)
                    val uri = when {
                        local != null && item.cameraFile != null ->
                            shareExporter.exportOriginalUri(item.cameraFile, local.toString())
                        local != null -> local
                        item.cameraFile != null && transferManager.hasActiveSession() ->
                            shareExporter.exportOriginalUri(item.cameraFile, null)
                        else -> null
                    } ?: throw IllegalStateException("尚未下载且相机未连接")
                    uris.add(uri)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag("ShareActivity").w(e, "Prepare failed: ${item.fileName}")
                failed.add(item.fileName)
                e.message?.takeIf { it.isNotBlank() }?.let { if (it !in failures) failures.add(it) }
            }
            uiState.update { it.copy(prepareProgress = (index + 1).toFloat() / total.toFloat()) }
        }
        return PrepareOutcome(uris, skipped, failed, failures, gpsMissing, gpsUnreadable)
    }

    private suspend fun resolveLocalUri(item: ShareDraft.ShareItem): Uri? {
        item.localUri?.takeIf { it.isNotBlank() }?.let { return Uri.parse(it) }
        val cameraFile = item.cameraFile ?: return null
        val path = transferManager.completedLocalPath(cameraFile.handle) ?: return null
        return if (path.contains("://")) Uri.parse(path) else Uri.fromFile(File(path))
    }

    private fun renderShareNote(outcome: PrepareOutcome) {
        val lines = mutableListOf<String>()
        if (outcome.uris.isNotEmpty()) {
            lines.add("已准备 ${outcome.uris.size} 项")
        } else {
            lines.add("没有可分享的内容")
        }
        if (outcome.skipped.isNotEmpty()) {
            lines.add("跳过 ${outcome.skipped.size} 个 RAW/视频（预览副本仅支持 JPEG）")
        }
        if (outcome.failed.isNotEmpty()) {
            val reason = outcome.failures.firstOrNull()
            lines.add(
                buildString {
                    append("${outcome.failed.size} 项未准备成功")
                    if (reason != null) append("：$reason")
                }
            )
        }
        if (outcome.gpsMissing > 0) {
            lines.add("${outcome.gpsMissing} 项源图没有位置信息（相机未写入 GPS）")
        }
        if (outcome.gpsUnreadable > 0) {
            lines.add("${outcome.gpsUnreadable} 项位置信息读不出（EXIF 异常，未重复写入）")
        }
        uiState.update { it.copy(noteText = lines.joinToString("\n")) }
    }

    private fun requestShare(target: ShareTargetUi?) {
        if (mode == Mode.PREVIEW && (lutReadJob?.isActive == true || curveReadJob?.isActive == true)) {
            NlFeedback.show(this, "正在读取调色文件，请稍后再分享")
            return
        }
        val ready = preparedUris
        if (ready != null && preparedMode == mode && preparedStyle == style) {
            launchShare(target)
            return
        }
        pending = if (target != null) Pending.Package(target) else Pending.More
        NlFeedback.show(this, "正在准备照片，完成后会自动打开分享")
        if (!preparing) startPrepare()
    }

    private fun launchShare(target: ShareTargetUi?) {
        val uris = preparedUris ?: return
        val multiple = uris.size > 1
        val intent = Intent(
            if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND
        ).apply {
            type = mimeType()
            if (multiple) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            } else {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("shared", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
        }
        if (target != null) {
            intent.setClassName(target.packageName, target.activityName)
        }
        val launch = if (target != null) intent else Intent.createChooser(intent, "分享").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(launch) }
            .onSuccess { finish() }
            .onFailure { e ->
                Timber.tag("ShareActivity").w(e, "Launch share target failed")
                uiState.update {
                    it.copy(noteText = "目标应用无法接收这些文件；可换一个应用，或用「更多分享方式」")
                }
            }
    }

    private fun mimeType(): String = when {
        mode == Mode.PREVIEW -> "image/jpeg"
        draft.items.all { it.format == CameraFileFormat.JPEG } -> "image/jpeg"
        draft.items.all { it.format == CameraFileFormat.VIDEO } -> "video/*"
        else -> "*/*"
    }

    private fun renderThumbnails(prepared: List<Uri>? = null) {
        val items = draft.items
        val shown = minOf(6, items.size)
        val initial = List(shown) { index ->
            ShareThumbUi(
                key = "$index-${items[index].fileName}",
                fileName = items[index].fileName,
                bitmap = null,
            )
        }
        uiState.update {
            it.copy(
                thumbs = initial,
                extraThumbCount = (items.size - shown).coerceAtLeast(0),
            )
        }
        repeat(shown) { index ->
            val source = prepared?.getOrNull(index) ?: items[index].localUri?.let(Uri::parse)
            if (source != null) {
                lifecycleScope.launch {
                    val bitmap = withContext(Dispatchers.IO) { decodeSampled(source) }
                    if (bitmap != null && !isFinishing) {
                        val img = bitmap.asImageBitmap()
                        uiState.update { st ->
                            st.copy(
                                thumbs = st.thumbs.mapIndexed { idx, t ->
                                    if (idx == index) t.copy(bitmap = img) else t
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun decodeSampled(uri: Uri, targetPx: Int = 192): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            openStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    private fun openStream(uri: Uri): InputStream? =
        if (uri.scheme == "file") {
            uri.path?.let { File(it).inputStream() }
        } else {
            contentResolver.openInputStream(uri)
        }
}
