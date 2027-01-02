package com.nikonlink.app.ui.processing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11
import com.nikonlink.app.camera.gallery.studio.finish.AutoStudio
import com.nikonlink.app.camera.gallery.studio.finish.FinishStatus
import com.nikonlink.app.camera.gallery.studio.finish.StudioSource
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
internal fun AutoStudioHeader(
    config: AutoStudio, folded: Boolean, canFold: Boolean, independentDownload: Boolean, status: FinishStatus,
    onSettings: () -> Unit, onFold: () -> Unit, onPower: () -> Unit, onSource: () -> Unit,
    onOutput: () -> Unit, onQueue: () -> Unit,
    onDelivery: (AutoDelivery11)->Unit,
    intakeLabel:String, onIntake:(Boolean)->Unit,
    peopleControl: @Composable () -> Unit = {},
) {
    val colors = NLinkTheme.colors
    val indicator = if (config.enabled) colors.stateSuccess else MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onSettings) { Icon(painterResource(R.drawable.ic_nav_settings), "设置") }
        val title = if (folded) "自动出片 · ${if (config.enabled) "开启" else "关闭"}" else "自动出片"
        if (canFold) TextButton(onFold, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) {
            Box(Modifier.size(8.dp).background(indicator, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(title, maxLines = 1)
            Icon(painterResource(R.drawable.ic_chevron_down), if (folded) "展开自动出片" else "收起自动出片",
                Modifier.padding(start = 4.dp).size(16.dp))
        } else Text(title, Modifier.weight(1f), maxLines = 1)
        IconButton(onQueue) { Icon(painterResource(R.drawable.ic_studio_layers), "出片队列") }
    }
    if (!folded) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onPower, contentPadding = PaddingValues(horizontal = 9.dp)) {
            Box(Modifier.size(8.dp).background(indicator, CircleShape))
            Spacer(Modifier.width(4.dp))
            Text(if (config.enabled) "开启" else "关闭")
        }
        OutlinedButton(onSource, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
            val label = if (config.source == StudioSource.FIXED) config.fixed?.meta?.displayName ?: "选择固定预设"
                else config.source.label
            Text("预设：$label", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onOutput) { Icon(painterResource(R.drawable.ic_studio_adjust), "出片设置") }
    }
    if (!folded) {
        var expanded by remember { mutableStateOf(false) }
        Row(Modifier.padding(horizontal=12.dp).horizontalScroll(rememberScrollState()),
            verticalAlignment=Alignment.CenterVertically) {
          FilterChip(selected=intakeLabel.isNotEmpty(), onClick={onIntake(intakeLabel.isEmpty())},
            label={ Text(if(intakeLabel.isEmpty()) "USB 仅联机收片" else "仅收片 · $intakeLabel") })
          Spacer(Modifier.width(6.dp))
          peopleControl()
          Box {
            TextButton(onClick={expanded=true}) { Text("交付："+config.delivery.label) }
            androidx.compose.material3.DropdownMenu(expanded,{expanded=false}){
                AutoDelivery11.entries.forEach { item ->
                    androidx.compose.material3.DropdownMenuItem(
                        text={Text(item.label+if(item==config.delivery)" ✓" else "")},
                        onClick={expanded=false;onDelivery(item)})
                }
            }
          }
        }
    }
    if (!folded && intakeLabel.isNotEmpty()) {
        Text(if(config.enabled) "机身取景和拍摄 · 新片下载后自动处理" else "机身取景和拍摄 · 仅下载新片",
            Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium)
    }
    if (!folded && (status.queued > 0 || !config.enabled && independentDownload && intakeLabel.isEmpty())) {
        val text = if (status.queued > 0) "出片中 ${status.queued}" else "仍会自动下载"
        Text(text, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun SaveStudioPreset(defaultName: String, rebindFaces:Boolean, onClose: () -> Unit, peopleSnapshot:Boolean=false, save: (String) -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    AlertDialog(onClose, title = { Text("存为预设") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("预设名称") })
            if(rebindFaces) Text("点选的人脸只属于当前照片。预设将把这些效果应用到每张照片的主脸。")
            if(peopleSnapshot) Text("本图按人物匹配的美颜不会写入通用预设。")
        }
    }, confirmButton = { TextButton(onClick = { save(name.trim()); onClose() }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClose) { Text("取消") } })
}
