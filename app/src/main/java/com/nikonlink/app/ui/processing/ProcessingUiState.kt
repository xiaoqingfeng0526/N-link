package com.nikonlink.app.ui.processing

import androidx.compose.runtime.Immutable
import com.nikonlink.app.camera.gallery.export.ExportStyle

@Immutable
data class ProcessingUiState(
    val autoDownload: Boolean = false,
    val lutName: String? = null,
    val exportStyle: ExportStyle = ExportStyle.NONE,
    val downloadQuality: String = "",
    val savePath: String = "",
    val dockBottomPaddingPx: Int = 0,
    val cameraPhoto: android.net.Uri? = null,
    val intakeLabel: String = "",
    val visible: Boolean = true,
    val photoEditor: Boolean = false,
)

@Immutable
data class ProcessingCallbacks(
    val onSelectCameraPhoto: () -> Unit,
    val onCameraPhotoConsumed: () -> Unit,
    val onToggleAutoDownload: (Boolean) -> Unit,
    val onImportLut: () -> Unit,
    val onClearLut: () -> Unit,
    val onSelectExportStyle: (ExportStyle) -> Unit,
    val onClickQuality: () -> Unit,
    val onClickSavePath: () -> Unit,
    val onIntake: (Boolean) -> Unit = {},
)
