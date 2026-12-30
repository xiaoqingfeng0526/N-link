package com.nikonlink.app.ui.transfer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.AutoOutput
import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.gallery.UsbIntakeStatus
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.liveview.UsbIntakeControl
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.liveview.usbIntakeLabel

internal data class IntakeChoice212(
    val usb: Boolean, val auto: AutoStudio, val format: AutoOutput.Mode,
    val current: FinishRecipe?, val unreadable: String?
) {
    val conflict get() = auto.outputConflict169()
    // LEGACY only applies a JPEG finish while retaining a JPEG. A PNG always has a separate NEF route.
    val needsFull213 get() = format == AutoOutput.Mode.NEF && auto.delivery == AutoDelivery11.LEGACY &&
        auto.output.format == StillFormat129.JPEG && !auto.output.pendingOutput154
    fun effect(previous: FinishRecipe?): String {
        if (auto.unresolvedSource197) return "效果来源失效，将保留原片。请先在自动出片中重新选择。"
        val name = when (auto.source) {
            StudioSource.FIXED -> auto.fixed?.meta?.displayName ?: return "尚未选择固定预设，将保留原片。"
            StudioSource.CURRENT -> unreadable?.let { return it } ?: current?.meta?.displayName
            StudioSource.PREVIOUS -> previous?.meta?.displayName ?: return "沿用上一张。若没有可用的上次效果，将先保留原片。"
            StudioSource.ORIGINAL -> null
        }
        return listOfNotNull(auto.source.label, name?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }
}

internal fun link212(link: UsbConnectionState, status: UsbIntakeStatus, uncertain: Boolean): String = when (link) {
    UsbConnectionState.CONNECTED -> when {
        uncertain -> "请检查机身取景"
        status == UsbIntakeStatus.WAITING -> "等待相机就绪"
        else -> usbIntakeLabel(status)
    }
    UsbConnectionState.REQUESTING_PERMISSION -> "等待 USB 授权"
    UsbConnectionState.PERMISSION_DENIED -> "USB 未授权"
    UsbConnectionState.CONNECTING -> "正在连接相机"
    UsbConnectionState.ERROR -> "USB 连接异常"
    UsbConnectionState.DISCONNECTED -> "等待 USB 相机"
}

internal enum class IntakeAction212 { START, START_FULL, STOP, STOP_BOTH }

/** Called only by a confirmed user action. The existing service owns the only collector. */
internal fun change212(
    seen: IntakeChoice212, action: IntakeAction212, read: () -> IntakeChoice212,
    usb: (Boolean) -> String?, configure: (AutoStudio) -> Unit
): String? {
    val changed = "收片或自动出片设置已变化，请重新确认"
    if (read() != seen) return changed
    val full = action == IntakeAction212.START_FULL
    val start = action == IntakeAction212.START || full
    if (start && full != seen.needsFull213) return changed
    if (start) seen.conflict?.let { return it }
    if (start != seen.usb) usb(start)?.let { return it }
    val active = seen.copy(usb = start)
    if (read() != active) return changed
    val enabled = start || (action == IntakeAction212.STOP && seen.auto.enabled)
    if (enabled != seen.auto.enabled || full) {
        // Keep download format, preset, output format and pending tickets as-is.
        val next = seen.auto.copy(enabled = enabled,
            delivery = if (full) AutoDelivery11.FULL else seen.auto.delivery)
        configure(next)
        if (read().auto != next) return "自动出片未能切换，请核对收片和出片设置"
    }
    return null
}

@Composable
internal fun GalleryIntake212(
    control: UsbIntakeControl, transfers: TransferManager, camera: UsbPtpManager,
    store: FinishStore, settings: AppSettings, visible: () -> Boolean
) {
    val context = LocalContext.current
    val usb by control.enabled.collectAsStateWithLifecycle()
    val link by camera.usbState.collectAsStateWithLifecycle()
    val stop by camera.unconfirmedStop.collectAsStateWithLifecycle()
    val status by transfers.usbIntakeStatus.collectAsStateWithLifecycle()
    val auto by store.autoStudio.collectAsStateWithLifecycle()
    val uncertain = stop == camera.sessionGeneration && link == UsbConnectionState.CONNECTED
    val label = link212(link, status, uncertain)
    var open by remember { mutableStateOf(false) }
    IntakeChip212(usb, auto.enabled, label) { open = true }
    if (!open) return
    val notice by transfers.usbIntakeNotice.collectAsStateWithLifecycle()
    val current by store.recipe.collectAsStateWithLifecycle()
    val previous = if (auto.source == StudioSource.PREVIOUS) {
        remember(store) { store.latestAutomatic }.collectAsStateWithLifecycle(initialValue = null).value
    } else null
    fun choice(only: Boolean, config: AutoStudio, recipe: FinishRecipe) = IntakeChoice212(
        only, config, AutoOutput.mode(settings.captureFormat),
        recipe.takeIf { config.source == StudioSource.CURRENT }, store.unreadableRecipe196()
    )
    val seen = choice(usb, auto, current)
    IntakeDialog212(seen, previous, label, if (usb) notice else null, uncertain, { open = false }) { action ->
        open = false
        if (visible()) {
            val issue = change212(seen, action,
                { choice(control.enabled.value, store.autoStudio.value, store.recipe.value) },
                control::setEnabled, store::configureAuto)
            NlFeedback.show(context, issue ?: when(action) {
                IntakeAction212.START_FULL -> "已选高画质，保留 NEF。仅收片和自动出片已开启"
                IntakeAction212.START -> "已开启仅收片和自动出片，请等到开始监听再拍摄"
                IntakeAction212.STOP -> "已关闭仅收片，自动出片" + if (auto.enabled) "保持开启" else "仍关闭"
                IntakeAction212.STOP_BOTH -> "已关闭仅收片和自动出片"
            })
        }
    }
}

@Composable
internal fun IntakeChip212(enabled: Boolean, auto: Boolean, status: String, onClick: () -> Unit) {
    NLinkChip(if (!enabled) "仅收片" else "仅收片 · " + status + if (auto) "" else " · 只下载",
        enabled, onClick, Modifier.testTag("gallery-intake212"))
}

@Composable
internal fun IntakeDialog212(
    seen: IntakeChoice212, previous: FinishRecipe?, status: String, notice: String?,
    uncertain: Boolean, dismiss: () -> Unit, apply: (IntakeAction212) -> Unit
) {
    val auto = seen.auto
    val stop = seen.usb && auto.enabled
    var both by remember(seen) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("仅收片") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (seen.usb) status else "USB 仅收片未开启，可在连接相机前设置。")
            if (uncertain) Text("相机未确认结束监看，请检查机身取景，必要时重新连接 USB。")
            if (!notice.isNullOrBlank()) Text(notice)
            Text("自动出片" + (if (auto.enabled) "已开启" else "已关闭") + " · " + seen.effect(previous))
            Text("下载保留 " + seen.format.label + " · 交付 " + auto.delivery.label)
            seen.conflict?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (seen.needsFull213) {
                Text("当前只收 NEF，不生成处理副本。改用高画质后，仍保留 NEF，并按现有配方另存 JPEG。")
                if (stop) TextButton({ apply(IntakeAction212.START_FULL) }) { Text("改用高画质出片") }
            } else if (auto.output.format == StillFormat129.PNG) {
                Text("生成 PNG 需要相机拍摄 NEF 原片。")
            }
            if (stop) {
                Text("关闭仅收片会停止监听新照片，不会从图库启动监看。自动出片默认保持开启。")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(both, { both = it })
                    Text("同时关闭自动出片")
                }
            } else {
                Text(when {
                    seen.needsFull213 -> "确认将交付改为高画质，并开启 USB 仅收片和自动出片。"
                    seen.usb -> "仅收片已开启。可启用自动出片，或关闭仅收片并保持自动出片关闭。"
                    auto.enabled -> "开启 USB 仅收片，保留已开启的自动出片及原设置。"
                    else -> "同时开启 USB 仅收片和自动出片，沿用现有配方与输出设置。"
                })
                Text("停止手机监看。请连接 USB 并授权，等到显示正在监听再用相机拍摄。不会自动导入卡内旧片。")
                if (seen.usb) TextButton({ apply(IntakeAction212.STOP) }) { Text("关闭仅收片") }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { apply(when {
            !stop && seen.needsFull213 -> IntakeAction212.START_FULL
            !stop -> IntakeAction212.START
            both -> IntakeAction212.STOP_BOTH
            else -> IntakeAction212.STOP
        }) }, enabled = stop || seen.conflict == null) {
            Text(when {
                stop -> if (both) "同时关闭" else "关闭仅收片"
                seen.needsFull213 -> "启用高画质并收片"
                seen.usb -> "开启自动出片"
                auto.enabled -> "开启仅收片"
                else -> "同时开启"
            })
        }
    }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}
