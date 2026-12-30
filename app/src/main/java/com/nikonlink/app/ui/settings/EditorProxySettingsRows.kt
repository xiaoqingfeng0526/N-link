package com.nikonlink.app.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.nikonlink.app.camera.gallery.studio.finish.EditorProxyStore
import com.nikonlink.app.ui.component.NLinkListDivider
import com.nikonlink.app.ui.component.NLinkListRow
import com.nikonlink.app.ui.component.NLinkSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable internal fun EditorProxySettingsRows(){
    val context=LocalContext.current
    val proxy=remember(context){EditorProxyStore(context)}
    var enabled by remember(proxy){mutableStateOf(proxy.enabled)}
    var stats by remember(proxy){mutableStateOf(0L to 0L)}
    var ask by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(proxy){stats=withContext(Dispatchers.IO){proxy.usage()}}
    fun mib(value:Long)=String.format(Locale.ROOT,"%.1f MiB",value/1048576.0)
    NLinkListDivider()
    NLinkSwitchRow(title="编辑代理缓存",subtitle="仅在打开照片时生成，不影响原尺寸导出",
        checked=enabled,onCheckedChange={proxy.setEnabled(it);enabled=it})
    NLinkListRow(title="编辑代理占用",subtitle="普通缓存 "+mib(stats.first)+" · 离线保留 "+mib(stats.second),
        onClick={scope.launch{stats=withContext(Dispatchers.IO){proxy.usage()}}})
    NLinkListRow(title="清理普通编辑缓存",subtitle="保留离线代理、原片、编辑记录与已导出的照片",
        onClick={ask=true})
    if(ask)AlertDialog(onDismissRequest={ask=false},title={Text("清理普通编辑缓存？")},
        text={Text("只移除可重新生成的预览。原片、编辑记录和手动保留的离线代理不会被删除。")},
        confirmButton={TextButton({
            ask=false
            scope.launch{stats=withContext(Dispatchers.IO){proxy.clearOrdinary();proxy.usage()}}
        }){Text("清理")}},
        dismissButton={TextButton({ask=false}){Text("取消")}})
}
