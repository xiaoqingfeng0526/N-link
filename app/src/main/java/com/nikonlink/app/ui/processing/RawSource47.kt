package com.nikonlink.app.ui.processing

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.usb.UsbConnectionState
import kotlinx.coroutines.CancellationException

internal fun UsbConnectionState.rawStatus50():String = when(this) {
    UsbConnectionState.DISCONNECTED -> "USB 未连接"
    UsbConnectionState.REQUESTING_PERMISSION -> "USB 等待授权"
    UsbConnectionState.PERMISSION_DENIED -> "USB 未获授权"
    UsbConnectionState.CONNECTING -> "USB 连接中"
    UsbConnectionState.CONNECTED -> "USB 已连接"
    UsbConnectionState.ERROR -> "USB 连接失败"
}

internal fun UsbConnectionState.canOpenRaw50(local:Boolean,active:Boolean):Boolean =
    !active && (local || this == UsbConnectionState.CONNECTED)

internal val LocalRawActions47=staticCompositionLocalOf<RawActions47?>{null}

@Composable
internal fun RawRunBar47(actions:RawActions47){
    val run by actions.state.collectAsStateWithLifecycle()
    if(run.label.isBlank())return
    Column(Modifier.fillMaxWidth().padding(horizontal=14.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(run.label,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,maxLines=3,overflow=TextOverflow.Ellipsis)
            TextButton({if(run.active)actions.cancel()else actions.closeNote(run.number)}){
                Text(if(run.active)"取消" else "知道了")
            }
        }
        if(run.active)run.fraction?.let{LinearProgressIndicator(progress={it},modifier=Modifier.fillMaxWidth())}
            ?: LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
    }
}

@Composable
internal fun EditorRaw47(photo:StudioPhoto,store:FinishStore,recipe:FinishRecipe,
                         visible:Boolean,modifier:Modifier,commit:()->Unit){
    val actions=LocalRawActions47.current?:return
    val context=androidx.compose.ui.platform.LocalContext.current
    val connection by actions.connection.collectAsStateWithLifecycle()
    val run by actions.state.collectAsStateWithLifecycle()
    var paired by remember(photo.source){mutableStateOf<RawSourceUi47?>(null)}
    var compact by rememberSaveable(photo.source){mutableStateOf(false)}
    LaunchedEffect(photo.source,connection,run.number,run.active,visible){
        if(visible && !run.active)paired=try {actions.origin(photo)}
            catch(e:CancellationException){throw e}catch(_:Exception){null}
    }
    // Only the same live editor that requested the transfer can navigate automatically.
    // Reopening a JPEG later must not consume an old completion signal.
    var offered by rememberSaveable(photo.source){mutableStateOf(-1L)}
    val mine=run.origin==photo.source
    val next=run.next
    LaunchedEffect(run.number,run.active,visible,mine){
        if(visible&&mine&&!run.active&&next!=null&&offered==run.number&&run.saved==recipe&&store.film.value.current==photo.source){
            com.nikonlink.app.shared.ui.NlFeedback.show(context,run.label)
            actions.closeNote(run.number)
            store.seedFilm(listOf(photo),next)
        }
    }
    if(!visible||paired==null && !mine)return
    val usbStatus=connection.rawStatus50()
    val local=paired?.status?.raw!=null
    Surface(modifier,shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainer.copy(alpha=.95f)){
        if(mine && run.label.isNotBlank()){
            RawRunBar47(actions)
        }else if(compact){
            TextButton({compact=false}){Text(if(local)"JPEG · RAW 已下载" else "JPEG · "+usbStatus)}
        }else{
            Column(Modifier.padding(start=12.dp,end=8.dp,top=7.dp)){
                Text(if(local)"当前使用 JPEG 代理，手机上已有 RAW 原片。"
                     else "您现在正在使用代理文件（JPEG），是否需要下载原片？",
                    style=MaterialTheme.typography.bodySmall)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(usbStatus,Modifier.weight(1f),style=MaterialTheme.typography.labelSmall)
                    TextButton({compact=true}){Text("收起")}
                    FilledTonalButton(onClick={commit();if(actions.start(listOf(photo),recipe))offered=actions.state.value.number},
                        enabled=connection.canOpenRaw50(local,run.active),contentPadding=PaddingValues(horizontal=10.dp,vertical=5.dp)){
                        Text(if(local)"编辑 RAW" else "下载 RAW 原片",style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
