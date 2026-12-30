package com.nikonlink.app.ui.liveview

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nikonlink.app.MainActivity
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.camera.gallery.studio.finish.AutoStudio
import com.nikonlink.app.camera.gallery.studio.finish.FinishStatus
import com.nikonlink.app.camera.gallery.studio.finish.StudioSource

internal fun usbIntakeLabel(status: UsbIntakeStatus) = when(status) {
    UsbIntakeStatus.OFF -> "准备收片"
    UsbIntakeStatus.WAITING -> "等待 USB 相机"
    UsbIntakeStatus.INDEXING -> "正在核对卡内照片"
    UsbIntakeStatus.LISTENING -> "正在监听新照片"
    UsbIntakeStatus.RETRYING -> "等待相机就绪，正在重试"
}

@Composable
internal fun UsbIntakeScreen(
    modifier:Modifier, status:UsbIntakeStatus, notice:String?, stopUnconfirmed:Boolean, transfer:TransferState,
    queue:List<TransferTask>, config:AutoStudio, finish:FinishStatus,
    format:AutoOutput.Mode, hasPrevious:Boolean, onFull:()->Unit,
    onAuto:(Boolean)->Unit, onReturn:()->Unit, onNavigate:(Int)->Unit
) {
    Surface(modifier) {
        Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
            Column(Modifier.widthIn(max=500.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal=22.dp,vertical=20.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("USB · 仅收片", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onReturn) { Text("联机方式") }
                    TextButton({ onNavigate(MainActivity.TAB_PROCESSING) }) { Text(deliveryLabel60(config.enabled)) }
                }
                Text(usbIntakeLabel(status),style=MaterialTheme.typography.headlineSmall,
                    color=MaterialTheme.colorScheme.primary)
                Text(when(status){
                    UsbIntakeStatus.INDEXING -> "请等到开始监听后再拍摄。卡内已有照片不会自动导入。"
                    UsbIntakeStatus.LISTENING -> "手机只下载新照片。请用相机取景和拍摄。"
                    else -> "请用 USB 连接相机并允许访问。准备就绪后，用相机取景和拍摄。"
                })
                if(stopUnconfirmed) Text("相机未确认结束监看。请先检查机身能否正常取景，必要时重新连接 USB。",
                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.error)
                if(!notice.isNullOrBlank()) {
                    Text(notice,style=MaterialTheme.typography.bodyMedium,
                        color=MaterialTheme.colorScheme.tertiary)
                    TextButton({onNavigate(MainActivity.TAB_ALBUM)}) { Text("前往图库核对卡内照片") }
                }
                if(status!=UsbIntakeStatus.LISTENING)
                    OutlinedButton({onNavigate(MainActivity.TAB_HOME)}) { Text("连接设备") }
                when (transfer) {
                    is TransferState.Downloading -> {
                        val pct=if(transfer.total>0)"  "+(100.0*transfer.received/transfer.total).toInt().coerceIn(0,100)+"%" else ""
                        Text((if(transfer.processing)"处理中  " else "下载中  ")+transfer.file.fileName+pct)
                    }
                    is TransferState.Paused -> Text("下载已暂停，请在图库查看传输队列")
                    is TransferState.Completed -> Text("已下载  "+transfer.file.fileName)
                    else -> Unit
                }
                val failed=queue.count { it.status==TransferTaskStatus.FAILED }
                if(failed>0) Text("传输队列有 "+failed+" 项失败，请在图库重试",color=MaterialTheme.colorScheme.error)
                HorizontalDivider()
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动出片",style=MaterialTheme.typography.titleMedium)
                        Text(if(!config.enabled)"只下载，保留格式按出片设置执行"
                            else if(config.unresolvedSource197)"请重新选择效果来源，当前只保留原片"
                            else if(config.source==StudioSource.FIXED)config.fixed?.meta?.displayName?:"请先选择预设"
                            else config.source.label,style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(config.enabled,onAuto)
                }
                Text("下载保留  "+format.label+if(config.enabled)"    交付  "+config.delivery.label else "",
                    style=MaterialTheme.typography.bodySmall)
                when {
                    config.enabled && config.source==StudioSource.PREVIOUS && !hasPrevious ->
                        Text("还没有上一张的效果。新片将先保留原片，请在「自动出片」选择其他配方。")
                    config.enabled && format==AutoOutput.Mode.NEF &&
                        config.delivery==com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.LEGACY -> {
                        Text("当前仅保留 NEF。需要另存处理后的 JPEG 时，请选择高画质出片。")
                        OutlinedButton(onFull){ Text("切换到高画质出片") }
                    }
                }
                com.nikonlink.app.ui.processing.BatchBar47()
                if(finish.queued>0)Text("出片队列  "+finish.queued+"  "+finish.processing)
                if(finish.failure.isNotBlank())Text(finish.failure,color=MaterialTheme.colorScheme.error)
                else if(finish.warning.isNotBlank())Text(finish.warning)
                else if(finish.summary.isNotBlank())Text(finish.summary)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedButton({onNavigate(MainActivity.TAB_ALBUM)},Modifier.weight(1f)){Text("查看图库")}
                }
            }
        }
    }
}
