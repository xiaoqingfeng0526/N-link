package com.nikonlink.app.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import com.nikonlink.app.ui.component.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.NpuPolicy253
import com.nikonlink.app.camera.gallery.studio.finish.LiveColorPreview
import com.nikonlink.app.ui.component.mainActivity
import com.nikonlink.app.ui.component.NLinkListDivider
import com.nikonlink.app.ui.component.NLinkListRow
import com.nikonlink.app.ui.component.NLinkSwitchRow
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    callbacks: SettingsCallbacks,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val c = NLinkTheme.colors
    val density = LocalDensity.current
    val dockBottomDp = with(density) { state.dockBottomPaddingPx.toDp() }

    val host = androidx.compose.ui.platform.LocalContext.current.mainActivity()
    val tap=fieldTap()
    val choice=fieldTap(FieldTouch.CHOICE)
    val sections = listOf("照片编辑","照片传输","取景与拍摄","位置与隐私","相机连接","通用设置","帮助与反馈")
    val keywords = listOf("AI 模型 管理 人像 美颜 自动调色 身体 匀肤 蒙版 天空 代理 缓存","RAW JPEG 标记 自动下载 保存",
        "直方图 USB 分块 取景 帧率 速度 拍摄页 监看 直方图位置","GPS 分享 定位 相机","诊断 WiFi 热点 等待 待机 5GHz 连接 偏好",
        "清理 缩略图 清除缓存 主题 深浅色 后台 字体 日志 更新 关于 小米 MiSans","使用教程 常见问题 意见反馈")
    val icons = listOf(R.drawable.ic_field_edit,R.drawable.ic_field_transfer,R.drawable.ic_field_monitor,
        R.drawable.ic_field_privacy,R.drawable.ic_field_camera,R.drawable.ic_field_general,R.drawable.ic_field_help)
    val scheme=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    val dark=c.isDark
    val paper=if(dark) Color(0xFF0C0C0E) else Color(0xFFF5F6F8)
    val base=if(dark) Color(0xFF1D1D20) else Color.White
    val accent=if(dark) Color(0xFF8DB9FF) else Color(0xFF1677FF)
    val focus=LocalFocusManager.current
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    var changed by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val sectionScroll = rememberScrollState()
    val matches=listOf(listOf(2,4,1),listOf(0,3),listOf(5,6)).map { block ->
        block.filter { (sections[it]+" "+keywords[it]).contains(query.trim(),ignoreCase=true) }
    }.filter { it.isNotEmpty() }
    BoxWithConstraints(modifier.fillMaxSize().background(paper)) {
        val sideWidth=(maxWidth*.33f).coerceIn(239.dp,370.dp)
        val split=maxWidth>=640.dp
        val low=maxHeight<480.dp
        val active=if(selected<0 && split) 2 else selected
        val margin=if(split) 14.dp else 18.dp
        val titleH=if(low) 54.dp else 78.dp
        val back:()->Unit={
            focus.clearFocus()
            when {
                !split && selected >= 0 -> selected = -1
                query.isNotEmpty() -> query = ""
                onClose != null -> onClose()
                else -> host?.returnFromSettings()
            }
        }
        // The drawer owns its window. Its content must handle category/search back first.
        BackHandler(enabled = onClose != null ||
            (host?.settingsVisible == true && (query.isNotEmpty() || !split && selected >= 0))) { back() }
        @Composable fun heading(text:String,arrow:Boolean) {
            Row(Modifier.fillMaxWidth().height(titleH).padding(horizontal=if(arrow) 5.dp else 24.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(arrow) IconButton(onClick={ tap();back() }) { Icon(painterResource(R.drawable.ic_back),"返回",Modifier.size(24.dp),scheme.onSurface) }
                Text(text,style=if(arrow) type.headlineSmall else type.titleLarge,color=scheme.onSurface)
            }
        }
        Row(Modifier.fillMaxSize()) {
            if(split || active<0) Column(Modifier.then(if(split) Modifier.width(sideWidth)
                    else Modifier.fillMaxWidth()).fillMaxHeight().background(if(split) base else paper)) {
                heading("设置",true)
                Column(Modifier.weight(1f).verticalScroll(sectionScroll).padding(horizontal=margin)
                    .padding(bottom=dockBottomDp+24.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min=44.dp).clip(CircleShape)
                        .background(if(split) paper else base).padding(horizontal=16.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_field_search),null,Modifier.size(20.dp),scheme.onSurfaceVariant)
                        BasicTextField(query,{query=it},Modifier.weight(1f).padding(horizontal=8.dp,vertical=10.dp),
                            singleLine=true,textStyle=type.bodyMedium.copy(color=scheme.onSurface),
                            cursorBrush=SolidColor(accent),decorationBox={ field ->
                                Box { if(query.isEmpty()) Text("搜索设置",style=type.bodyMedium,color=scheme.onSurfaceVariant)
                                    field() }
                            })
                        if(query.isNotEmpty()) IconButton(onClick={tap();query=""},modifier=Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_close),"清空搜索",Modifier.size(18.dp),scheme.onSurfaceVariant)
                        }
                    }
                    if(matches.isEmpty()) Text("没有找到相关设置",Modifier.padding(18.dp),color=scheme.onSurfaceVariant)
                    for ((block,items) in matches.withIndex()) {
                        if(split && block>0) HorizontalDivider(Modifier.padding(vertical=10.dp,horizontal=13.dp),
                            color=scheme.onSurface.copy(alpha=.07f)) else Spacer(Modifier.height(15.dp))
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(base)) {
                            for(index in items) {
                                val chosen=active==index
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                    .background(if(chosen) accent.copy(alpha=if(dark) .21f else .11f) else Color.Transparent)
                                    .clickable {
                                        if (!chosen) choice()
                                        focus.clearFocus()
                                        changed = true
                                        selected = index
                                        if (split) query = ""
                                    }
                                    .heightIn(min=if(split) 54.dp else 62.dp).padding(horizontal=if(split) 12.dp else 17.dp,vertical=9.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)) {
                                    Image(painterResource(icons[index]),null,Modifier.size(if(split) 30.dp else 33.dp))
                                    Text(sections[index],Modifier.weight(1f),style=type.titleMedium,
                                        color=if(chosen) accent else scheme.onSurface)
                                    if(!split) Icon(painterResource(R.drawable.ic_field_next),null,Modifier.size(17.dp),
                                        scheme.onSurfaceVariant.copy(alpha=.66f))
                                }
                            }
                        }
                    }
                }
            }
            if(active>=0) key(active) { Column(Modifier.weight(1f).fieldEnter(changed)) {
                heading(sections[active],!split)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal=if(split) 24.dp else 16.dp).padding(bottom=dockBottomDp+24.dp)) {
                    // 1. 传输设置
                    // 两个入口共用同一份下载位置。下载格式及自动下载开关仍由自动出片页管理。
                    if(active==0) {
                        val context=androidx.compose.ui.platform.LocalContext.current
                        SettingsGroup(title = "照片编辑") {
                            NLinkListRow(title = "AI 模型管理",subtitle = "模型准备、主体、人物、天空和物体",onClick = { MaskModelsActivity.open(context) })
                            NLinkListDivider()
                            NLinkListRow(title="人像与自动调色模型",
                                subtitle="前往「自动出片」调整人像和自动调色。",
                                onClick={ host?.switchToTab(com.nikonlink.app.MainActivity.TAB_PROCESSING) })
                            NLinkListDivider()
                            val gpuCapable=remember(context){LiveColorPreview.available(context)}
                            var gpu by remember(context){mutableStateOf(LiveColorPreview.enabled(context))}
                            NLinkSwitchRow(title="GPU 拖动加速",checked=gpu,enabled=gpuCapable,
                                subtitle=if(gpuCapable)"调整照片时优先使用 GPU 预览。画面异常时可关闭。" else "当前设备不支持加速预览。",
                                onCheckedChange={value->
                                    LiveColorPreview.prefs(context).edit().putBoolean(LiveColorPreview.KEY,value).apply()
                                    gpu=value
                                })
                            NLinkListDivider()
                            val npuCapable=remember(context){NpuPolicy253.supported(context)}
                            var npu by remember(context){mutableStateOf(npuCapable && NpuPolicy253.auto(context))}
                            NLinkSwitchRow(title="自动使用 NPU 加速人像",checked=npu,enabled=npuCapable,
                                subtitle=when {
                                    !npuCapable -> "当前设备或安装包不支持此加速，使用兼容模式。"
                                    npu -> "按设备和任务自动选择。如出现闪退或异常，请关闭并重试。"
                                    else -> "已使用兼容模式。重新开启可自动选择 NPU。"
                                },onCheckedChange={value->NpuPolicy253.select(context,value);npu=value})
                            EditorProxySettingsRows()
                        }
                    }
                    if(active==1) {
                        SettingsGroup(title = stringResource(R.string.txt_传输设置)) {
                            NLinkListRow(title="默认保存路径",
                                subtitle="下载文件保存至 " + downloadPathLabel(state.savePath),
                                onClick=callbacks.onClickDownloadPath)
                            NLinkListDivider()
                            NLinkListRow(title="自动下载与格式",
                                subtitle="前往「自动出片」设置下载格式和自动下载。",
                                onClick={ host?.switchToTab(com.nikonlink.app.MainActivity.TAB_PROCESSING) })
                            NLinkListDivider()
                            if (state.showRawPair) {
                                NLinkListRow(
                                    title = stringResource(R.string.txt_r_a_w_j_p),
                                    value = state.rawPairMode,
                                    onClick = callbacks.onClickRawPair,
                                )
                                NLinkListDivider()
                            }
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_标记后自动下),
                                subtitle = stringResource(R.string.txt_相册内标记照),
                                checked = state.markAutoDownload,
                                onCheckedChange = callbacks.onToggleMarkAutoDownload,
                            )
                        }
                    }

                    // 2. 取景（USB 提速：取帧节奏从只有 66ms 一档改成用户可选两档）
                    if(active==2) {
                        SettingsGroup(title = stringResource(R.string.txt_取景)) {
                            NLinkSwitchRow(
                                title = "USB 连接后打开拍摄页",
                                subtitle = "关闭后只连接相机，保留当前页面",
                                checked = state.usbOpenShooting,
                                onCheckedChange = callbacks.onToggleUsbShooting,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = "USB 下载分块",
                                subtitle = "下一张起生效，实际速度取决于线材和机身",
                                value = "${state.usbChunkMiB} MiB",
                                onClick = callbacks.onClickUsbChunk,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = "取景帧率 · USB 提速",
                                subtitle = stringResource(R.string.txt_取景帧率说明),
                                value = state.liveViewFpsLabel,
                                onClick = callbacks.onClickLiveViewFps,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = "直方图位置",
                                subtitle = "直接拖动图表，横竖屏分别记忆；长按切换亮度 / RGB",
                                value = state.histogramCorner,
                                onClick = callbacks.onClickHistogramCorner,
                            )
                        }
                    }

                    // 3. 位置与隐私
                    if(active==3) {
                        SettingsGroup(title = stringResource(R.string.txt_位置与隐私)) {
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_向相机发送位置),
                                subtitle = stringResource(R.string.txt_向相机发送位置说明),
                                statusText = state.cameraLocationStatusText,
                                onStatusClick = callbacks.onClickCameraLocationStatus,
                                checked = state.cameraLocationEnabled,
                                onCheckedChange = callbacks.onToggleCameraLocation,
                            )
                            NLinkListDivider()
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_分享保留_g),
                                subtitle = stringResource(R.string.txt_关闭时分享副),
                                checked = state.shareKeepGps,
                                onCheckedChange = callbacks.onToggleShareKeepGps,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_两个位置选项的区别),
                                onClick = callbacks.onClickGpsExplainer,
                            )
                        }
                    }

                    // 4. 相机设置
                    if(active==4) {
                        SettingsGroup(title = stringResource(R.string.txt_相机设置)) {
                            NLinkListRow(
                                title = stringResource(R.string.txt_连接偏好),
                                value = state.connectionPreference,
                                onClick = callbacks.onClickConnPref,
                            )
                            NLinkListDivider()
                            // 相机断电后的待机等待上限（默认 10 分钟）
                            NLinkListRow(
                                title = stringResource(R.string.txt_相机待机等待),
                                subtitle = stringResource(R.string.txt_相机待机等待说明),
                                value = state.standbyTimeout,
                                onClick = callbacks.onClickStandbyTimeout,
                            )
                            NLinkListDivider()
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_5_g_hz频),
                                subtitle = stringResource(R.string.txt_双频相机_a),
                                checked = state.preferWifi5GHz,
                                onCheckedChange = callbacks.onToggleWifi5G,
                            )
                            NLinkListDivider()
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_v22连),
                                subtitle = stringResource(R.string.txt_热点地址自动),
                                checked = state.conn22Enabled,
                                onCheckedChange = callbacks.onToggleConn22,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_连接诊断),
                                value = stringResource(R.string.tv_conn_diag_value_text),
                                onClick = callbacks.onClickConnDiag,
                            )
                            if (com.nikonlink.app.BuildConfig.BUILD_TYPE == "preview") {
                                NLinkListDivider()
                                NLinkSwitchRow(
                                    title = "USB 详细调试 · 3 分钟",
                                    subtitle = "额外记录普通 PTP 耗时并开启本机调试日志。关闭时仍可在拍摄页保存最近30秒摘要。",
                                    checked = state.detailedUsb,
                                    onCheckedChange = callbacks.onToggleDetailedUsb,
                                )
                            }
                            if (state.showLabs) {
                                NLinkListDivider()
                                NLinkListRow(
                                    title = stringResource(R.string.txt_开发选项),
                                    subtitle = stringResource(R.string.txt_回退闸门),
                                    onClick = callbacks.onClickLabs,
                                )
                            }
                        }
                    }

                    // 5. 通用设置
                    if(active==5) {
                        SettingsGroup(title = stringResource(R.string.txt_通用设置)) {
                            NLinkSwitchRow(
                                title = stringResource(R.string.txt_后台运行),
                                subtitle = stringResource(R.string.txt_后台运行说明),
                                checked = state.backgroundRunAllowed,
                                onCheckedChange = callbacks.onToggleBackgroundRun,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_深浅色模式),
                                value = state.themeLabel,
                                onClick = callbacks.onClickTheme,
                            )
                            NLinkListDivider()
                            NLinkListRow("界面字体", value="小米 MiSans", showChevron=false)
                            NLinkListDivider()
                            NLinkListRow(
                                title = "清理图库缩略图",
                                subtitle = "仅清理至少 24 小时未访问或更新的图库缩略图",
                                enabled = !state.cacheSizeText.endsWith("…"),
                                value = state.cacheSizeText,
                                onClick = callbacks.onClickClearCache,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_导出日志),
                                onClick = callbacks.onClickExportLog,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_检查更新),
                                value = state.updateValueText,
                                valueColor = if (state.updateHighlight) c.stateSuccess else c.textTertiary,
                                enabled = !state.updateChecking,
                                onClick = callbacks.onClickCheckUpdate,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_关于应用),
                                onClick = callbacks.onClickAbout,
                            )
                        }
                    }

                    // 6. 帮助与反馈
                    if(active==6) {
                        SettingsGroup(title = stringResource(R.string.txt_帮助与反馈)) {
                            NLinkListRow(
                                title = stringResource(R.string.txt_使用教程),
                                onClick = callbacks.onClickTutorial,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_常见问题),
                                onClick = callbacks.onClickFaq,
                            )
                            NLinkListDivider()
                            NLinkListRow(
                                title = stringResource(R.string.txt_意见反馈),
                                onClick = callbacks.onClickFeedback,
                            )
                        }
                    }
                }
            } }
        }
    }
}
