package com.nikonlink.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.component.FieldSettingsDrawer
import com.nikonlink.app.ui.component.FieldTouch
import com.nikonlink.app.ui.component.NLinkPrimaryButton
import com.nikonlink.app.ui.component.NLinkTonalButton
import com.nikonlink.app.ui.component.fieldTap

internal fun downloadPathLabel(path: String): String = when (path) {
    AppSettings.SAVE_PATH_DCIM -> "DCIM/N-Link"
    AppSettings.SAVE_PATH_DOWNLOAD -> "Download/N-Link"
    else -> "未识别的目录"
}

/** Both entry points use the same preference and never enable download or processing. */
@Composable
internal fun DownloadPathPreference(
    path: String,
    settings: AppSettings,
    events: AppEventLogger,
    isCurrent: () -> Boolean,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val generation62 = remember(settings) { settings.savePathGeneration62 }
    DownloadPathDrawer(path, dismiss, onCommit = { expected, selected ->
        if (isCurrent()) {
            if (settings.commitSavePath(expected, selected, generation62)) {
                events.event("processing", "key" to "save_path", "value" to selected)
            } else NlFeedback.show(context, "保存路径已变化，未覆盖新设置。请重新选择。")
        }
    })
}

@Composable
internal fun DownloadPathDrawer(
    currentPath: String,
    onDismiss: () -> Unit,
    onCommit: (expected: String, selected: String) -> Unit,
    window: (@Composable (cancel: () -> Unit, body: @Composable () -> Unit) -> Unit)? = null,
) {
    val options = listOf(AppSettings.SAVE_PATH_DCIM, AppSettings.SAVE_PATH_DOWNLOAD)
    val original = rememberSaveable { currentPath }
    var selected by rememberSaveable { mutableStateOf(original) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestCommit by rememberUpdatedState(onCommit)
    val valid = original in options && currentPath == original && selected in options
    val choice = fieldTap(FieldTouch.CHOICE)
    val content: @Composable ((() -> Unit) -> Unit) -> Unit = { finish ->
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val title = "默认保存路径"
        Column(Modifier.fillMaxWidth().semantics { paneTitle = title }) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(title, Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    style = type.titleLarge, color = colors.onSurface)
                Text("选择相机下载文件的保存位置。仅影响新任务，已有文件不会移动。",
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = type.bodyMedium, color = colors.onSurfaceVariant)
                Column(Modifier.selectableGroup()) {
                    options.forEach { option ->
                        val dcim = option == AppSettings.SAVE_PATH_DCIM
                        val active = selected == option
                        val ink = if (active) colors.primary else colors.onSurface
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .testTag(if (dcim) "download-dcim" else "download-download")
                            .selectable(active, enabled = valid, role = Role.RadioButton) {
                                if (!active) choice()
                                selected = option
                            }.padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (dcim) "系统相册" else "下载目录", style = type.titleMedium, color = ink)
                                Text(downloadPathLabel(option), style = type.bodyMedium,
                                    color = colors.onSurfaceVariant)
                            }
                            if (active) Icon(painterResource(R.drawable.ic_check), null,
                                Modifier.size(20.dp), tint = ink)
                        }
                    }
                }
                val hint = when {
                    original !in options -> "当前保存位置无法识别，已保留原设置。"
                    !valid -> "保存位置已变化，请取消后重新打开。"
                    else -> "此处不会开启自动下载。成片副本的位置请在「出片设置」中单独选择。"
                }
                Text(hint, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    style = type.bodyMedium, color = if (valid) colors.onSurfaceVariant else colors.error)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NLinkTonalButton({ finish { latestDismiss() } },
                    Modifier.weight(1f).testTag("download-cancel")) { Text("取消") }
                NLinkPrimaryButton({
                    val picked = selected
                    finish {
                        if (valid && picked != original) latestCommit(original, picked)
                        latestDismiss()
                    }
                }, Modifier.weight(1f).testTag("download-confirm"), enabled = valid) { Text("确定") }
            }
        }
    }
    if (window == null) FieldSettingsDrawer(onDismiss, maxWidth = 520.dp, scrollContent = false, content = content)
    else FieldSettingsDrawer(onDismiss, maxWidth = 520.dp, scrollContent = false, window = window, content = content)
}

