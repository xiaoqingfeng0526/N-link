package com.nikonlink.app.ui.processing

import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.nikonlink.app.camera.gallery.studio.finish.EditorProxyStore
import com.nikonlink.app.camera.gallery.studio.finish.FinishStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun EditorProxyPinRow(store:FinishStore,uri:Uri){
    val worker=store.io.editorProxy
    var state by remember(worker,uri){mutableStateOf<EditorProxyStore.Pin?>(null)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(worker,uri){state=withContext(Dispatchers.IO){worker.pinStatus(uri)}}
    val shown=state
    TextButton(onClick={
        if(shown!=null)scope.launch {
            state=withContext(Dispatchers.IO){
                worker.setPinned(uri,shown==EditorProxyStore.Pin.OFF)
                worker.pinStatus(uri)
            }
        }
    },enabled=shown!=null&&worker.enabled&&uri.scheme=="content"){
        Text(when(shown){
            EditorProxyStore.Pin.AVAILABLE->"取消保留离线编辑代理"
            EditorProxyStore.Pin.PENDING->"等待离线代理生成（点击取消）"
            EditorProxyStore.Pin.ORIGINAL_CHANGED->"原片已替换（点击取消旧离线保留）"
            EditorProxyStore.Pin.OFF->"保留离线编辑代理"
            null->"正在检查离线代理"
        })
    }
    if(shown==EditorProxyStore.Pin.PENDING)Text("已有编辑会保留。原图可读且有空闲存储时，重新打开此图生成代理。")
}
