package com.nikonlink.app.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.nikonlink.app.MainActivity
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.export.ExportStyle
import com.nikonlink.app.camera.gallery.export.LutStore
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.processing.ProcessingCallbacks
import com.nikonlink.app.ui.processing.ProcessingScreen
import com.nikonlink.app.ui.processing.ProcessingUiState
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class ProcessingFragment : Fragment() {

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var eventLogger: AppEventLogger

    @Inject
    lateinit var store: com.nikonlink.app.camera.gallery.studio.finish.FinishStore

    @Inject lateinit var rawActions47: com.nikonlink.app.camera.gallery.studio.finish.RawActions47
    @Inject lateinit var transfers: com.nikonlink.app.camera.gallery.TransferManager
    @Inject lateinit var intakeControl: com.nikonlink.app.camera.liveview.UsbIntakeControl
    private val uiState = MutableStateFlow(ProcessingUiState())

    /** LUT 文件选择器：拿到 uri 后交给 [LutStore] 解析并写缓存 */
    private val lutLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        runCatching { LutStore.import(ctx, ctx.filesDir, uri) }
            .onSuccess { imported ->
                settings.exportLutName = imported.name
                uiState.update { it.copy(lutName = imported.name) }
                eventLogger.event("processing", "key" to "lut_import", "value" to imported.name)
                NlFeedback.show(ctx, "LUT 已导入：${imported.name}")
            }
            .onFailure { e ->
                Timber.w(e, "Import LUT failed")
                NlFeedback.show(ctx, "LUT 导入失败：${e.message ?: "格式不支持"}")
            }
    }

    private val location62 = androidx.compose.runtime.mutableStateOf<Any?>(null)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val callbacks = buildCallbacks()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme {
                    val state by uiState.collectAsStateWithLifecycle()
                    val path62 by settings.savePathFlow.collectAsStateWithLifecycle()
                    val only by settings.usbIntakeOnlyFlow.collectAsStateWithLifecycle()
                    val intake by transfers.usbIntakeStatus.collectAsStateWithLifecycle()
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.nikonlink.app.ui.processing.LocalRawActions47 provides rawActions47
                    ) {
                    ProcessingScreen(state = state.copy(savePath = path62, intakeLabel=if(only)
                        com.nikonlink.app.ui.liveview.usbIntakeLabel(intake) else ""),
                        callbacks = callbacks, store = store)
                    }
                    if (state.visible && !state.photoEditor) {
                        location62.value?.let { request ->
                            androidx.compose.runtime.key(request) {
                                com.nikonlink.app.ui.settings.DownloadPathPreference(
                                    path62, settings, eventLogger,
                                    isCurrent = { location62.value === request && !isHidden && uiState.value.visible && !uiState.value.photoEditor },
                                    dismiss = { if (location62.value === request) location62.value = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        restoreState()
        if (tag == "processing") store.resumeJobs()
    }

    override fun onDestroyView() {
        location62.value = null
        super.onDestroyView()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) location62.value = null
        if (hidden) uiState.update { it.copy(visible = false) } else restoreState()
    }

    private fun restoreState() {
        val ctx = context ?: return
        val dockSpace = (activity as? MainActivity)?.dockSpace() ?: 0
        // 偏好项里有名字但缓存文件已被清掉的场景（用户清过缓存）按「未导入」显示
        val lutName = settings.exportLutName?.takeIf { LutStore.hasActive(ctx.filesDir) }
        val style = runCatching { ExportStyle.valueOf(settings.exportStyle) }
            .getOrDefault(ExportStyle.NONE)
        uiState.value = ProcessingUiState(
            visible = !isHidden,
            photoEditor = tag == "photoEditor",
            cameraPhoto = uiState.value.cameraPhoto,
            autoDownload = settings.autoDownload,
            lutName = lutName,
            exportStyle = style,
            downloadQuality = settings.downloadQuality,
            savePath = settings.savePath,
            dockBottomPaddingPx = dockSpace,
        )
    }

    fun openPhoto(uri: android.net.Uri) {
        if (tag == "photoEditor") {
            val existing = store.film.value.current?.let(store::filmPhoto)
            if (existing?.uri != uri) lifecycleScope.launch {
                val incoming = com.nikonlink.app.camera.gallery.studio.finish.StudioPhoto(uri)
                val original = store.originalFor(incoming)
                if (!isHidden) store.seedFilm(emptyList(), original)
            }
        } else uiState.update { it.copy(cameraPhoto = uri) }
    }

    private fun buildCallbacks(): ProcessingCallbacks = ProcessingCallbacks(
        onIntake = { enabled -> intakeControl.setEnabled(enabled)?.let{ NlFeedback.show(requireContext(),it) } },
        onSelectCameraPhoto = { (activity as? MainActivity)?.selectStudioPhoto() },
        onCameraPhotoConsumed = { uiState.update { it.copy(cameraPhoto = null) } },
        onToggleAutoDownload = { checked ->
            settings.autoDownload = checked
            uiState.update { it.copy(autoDownload = checked) }
            eventLogger.event("processing", "key" to "auto_download", "value" to checked)
        },
        onImportLut = {
            runCatching { lutLauncher.launch(arrayOf("*/*")) }
                .onFailure {
                    NlFeedback.show(requireContext(), "没有可用的文件选择器")
                }
        },
        onClearLut = {
            val ctx = context
            if (ctx != null) {
                LutStore.clear(ctx.filesDir)
                settings.exportLutName = null
                uiState.update { it.copy(lutName = null) }
                eventLogger.event("processing", "key" to "lut_clear")
                NlFeedback.show(ctx, "已清除 LUT")
            }
        },
        onSelectExportStyle = { style ->
            settings.exportStyle = style.name
            uiState.update { it.copy(exportStyle = style) }
        },
        onClickQuality = {
            singleChoice(
                title = getString(R.string.txt_下载画质),
                options = arrayOf(AppSettings.QUALITY_ORIGINAL, AppSettings.QUALITY_COMPRESSED),
                current = settings.downloadQuality,
            ) { picked ->
                settings.downloadQuality = picked
                uiState.update { it.copy(downloadQuality = picked) }
                eventLogger.event("processing", "key" to "quality", "value" to picked)
            }
        },
        onClickSavePath = {
            if (uiState.value.visible && !isHidden && !uiState.value.photoEditor) location62.value = Any()
        },
    )

    /** 与设置页同款单选弹窗（浅色/深色都由 NlGlass 负责） */
    private fun singleChoice(
        title: String,
        options: Array<String>,
        current: String,
        onPick: (String) -> Unit,
    ) {
        val checkedIdx = options.indexOf(current).coerceAtLeast(0)
        var selection = checkedIdx
        NlGlass.dialog(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(options, checkedIdx) { _, which -> selection = which }
            .setPositiveButton("确定") { _, _ -> onPick(options[selection]) }
            .setNegativeButton("取消", null)
            .show()
    }
}
