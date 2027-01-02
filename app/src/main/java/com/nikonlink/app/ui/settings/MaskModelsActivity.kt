package com.nikonlink.app.ui.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.theme.NLinkTheme
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Uses the same catalog from settings and from missing-model editor states. */
class MaskModelsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val group=MaskModelGroup.entries.firstOrNull{it.name==intent.getStringExtra("model_group")}
        setContent { NLinkTheme { ModelScreen(group) } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun ModelScreen(requested:MaskModelGroup?) {
        val groups=remember(requested){if(requested==null)MaskModelGroup.entries.toList() else listOf(requested)+MaskModelGroup.entries.filter{it!=requested}}
        var states by remember{mutableStateOf<Map<MaskModel,ModelState>>(emptyMap())}
        var pickerPart by rememberSaveable{mutableStateOf<String?>(null)}
        var confirm by remember { mutableStateOf<MaskModel?>(null) }
        var running by remember { mutableStateOf<MaskModel?>(null) }
        var received by remember { mutableLongStateOf(0L) }
        var status by rememberSaveable { mutableStateOf("") }
        var job by remember { mutableStateOf<Job?>(null) }
        val ui=rememberCoroutineScope()
        val app=applicationContext
        suspend fun refresh(force:Boolean=false){
            states=withContext(Dispatchers.IO){MaskModel.entries.associateWith{MaskModels.state(app,it,force)}}
        }
        val settingUp by BundledModels258.preparing.collectAsState()
        LaunchedEffect(settingUp){if(!settingUp)refresh()}
        fun operation(part:MaskModel,success:String,block:suspend ((Long)->Unit)->Unit) {
            if(running!=null)return
            running=part;status="";received=0
            job=ui.launch{
                try {
                    var persisted=0L
                    block{n-> if(n-persisted>=262144L||n==part.bytes){received=n;persisted=n} }
                    status=success
                }catch(c:CancellationException){throw c}
                catch(e:Exception){status=e.message ?: "未完成。原有模型未被替换。"}
                finally{running=null}
                refresh()
            }
        }
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
            val part=MaskModel.entries.firstOrNull{it.name==pickerPart}
            pickerPart=null
            if(part!=null&&uri!=null)operation(part,"已校验并安装 ${part.label}"){progress->MaskModels.import(app,part,uri,progress)}
            else status="已取消文件选择，未改动模型"
        }
        Scaffold(topBar={TopAppBar(
            title={Text("AI 模型管理")},
            navigationIcon={TextButton({finish()}){Text("返回")}},
        )}){padding->
            LazyColumn(Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(16.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                item("explain"){
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                        if(DirectModels283.enabled) {
                            Text("直连版从上游获取模型，照片和推理均留在设备上。")
                            Button({ DirectSetup283.show(this@MaskModelsActivity) },enabled=running==null) {
                                Text("下载或检查全部模型")
                            }
                        } else Text("模型已内置，初次使用会在本机准备。照片和推理均留在设备上。")
                        if(requested!=null)Text("请为编辑器安装或启用「${requested.label}」，然后返回重试。")
                        if(status.isNotBlank())Text(status,Modifier.testTag("mask_model_feedback"),color=MaterialTheme.colorScheme.primary)
                        running?.let{part->
                            Text("处理中：${part.label} ${received*100/part.bytes}%")
                            TextButton({
                                job?.cancel()
                                status="已请求取消，未提交的安装不会生效"
                            }){Text("取消操作")}
                        }
                    }
                }
                items(groups,key={it.name}){group->
                    OutlinedCard(Modifier.fillMaxWidth().testTag("mask_models_${group.name}")){
                        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                            Text(group.label,style=MaterialTheme.typography.titleMedium)
                            Text(group.purpose,style=MaterialTheme.typography.bodyMedium)
                            val count=group.parts.count{states[it] in setOf(ModelState.INSTALLED,ModelState.BUILT_IN)}
                            Text("${size(group.parts.sumOf{it.bytes})}  ·  "+when{
                                count==group.parts.size->"可用"
                                count>0->"部分安装"
                                states[MaskModel.SUBJECT]==ModelState.DISABLED&&group==MaskModelGroup.SUBJECT->"已停用"
                                group.parts.any{states[it]==ModelState.CORRUPT}->"需要修复"
                                else->"未安装"
                            })
                            for(part in group.parts){
                                if(group.parts.size>1)HorizontalDivider(Modifier.padding(top=6.dp))
                                val s=states[part]
                                Text("${part.label} · ${size(part.bytes)} · "+when(s){
                                    ModelState.INSTALLED->"已安装"
                                    ModelState.BUILT_IN->"本机，已校验"
                                    ModelState.DISABLED->"已停用（本机副本未删除）"
                                    ModelState.CORRUPT->"完整性校验失败"
                                    ModelState.MISSING->"未安装"
                                    null->"检查中"
                                })
                                val busy=running!=null||s==null
                                val installed=s==ModelState.INSTALLED||s==ModelState.BUILT_IN
                                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                    TextButton({
                                        pickerPart=part.name
                                        picker.launch(arrayOf("*/*"))
                                    },enabled=!busy,modifier=Modifier.testTag("import_${part.name}")){
                                        Text(if(installed)"离线更新" else "离线导入")
                                    }
                                    if(part!=MaskModel.SUBJECT && !installed)TextButton({
                                        operation(part,"已恢复本机模型"){MaskModels.restoreBundled258(app,part)}
                                    },enabled=!busy){Text("恢复本机")}
                                    if(part.url!=null && installed)TextButton({
                                        operation(part,"已下载并校验 ${part.label}"){progress->MaskModels.download(app,part,progress)}
                                    },enabled=!busy,modifier=Modifier.testTag("download_${part.name}")){
                                        Text(if(installed)"下载重装" else "下载")
                                    }
                                    if(installed)TextButton({
                                        operation(part,"完整性校验通过"){
                                            val checked=withContext(Dispatchers.IO){MaskModels.state(app,part,true)}
                                            check(checked==ModelState.INSTALLED||checked==ModelState.BUILT_IN){"完整性校验失败"}
                                        }
                                    },enabled=!busy,modifier=Modifier.testTag("verify_${part.name}")){Text("校验")}
                                }
                                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                    if(installed||s==ModelState.CORRUPT)TextButton({confirm=part},enabled=!busy,
                                        modifier=Modifier.testTag("delete_${part.name}")){
                                        Text(if(part==MaskModel.SUBJECT)"删除并停用" else "删除")
                                    }
                                    if(part==MaskModel.SUBJECT&&s==ModelState.DISABLED)TextButton({
                                        operation(part,"已启用本机主体模型"){MaskModels.restoreBuiltIn(app)}
                                    },enabled=!busy){Text("启用本机模型")}
                                }
                                Text(when(part){
                                    MaskModel.SUBJECT->"U²-NetP · Apache-2.0 · 发布源：LUMEN RAW / GitHub"
                                    MaskModel.PERSON->"轻量 DeepLabV3 · 可离线导入人物 .nlmodel 资源包或匹配的 ONNX。"
                                    MaskModel.SKY->"轻量 SkySeg · 可离线导入天空 .nlmodel 资源包或匹配的 ONNX。"
                                    else->"发布源：LUMEN RAW / GitHub。权重许可未单独确认。"
                                },style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        confirm?.let{part->
            AlertDialog(onDismissRequest={confirm=null},title={Text("移除 ${part.label}？")},
                text={Text(if(part==MaskModel.SUBJECT)"已存的蒙版不变，不会自动恢复本机模型。" else "移除本地模型，不删除照片或已经保存的蒙版。")},
                confirmButton={TextButton({
                    confirm=null
                    operation(part,"已移除 ${part.label}"){MaskModels.delete(app,part)}
                }){Text("确认移除")}},dismissButton={TextButton({confirm=null}){Text("取消")}})
        }
    }
    private fun size(bytes:Long)=String.format(Locale.ROOT,"%.2f MiB",bytes/1048576.0)
    companion object {
        internal fun open(c:Context,group:MaskModelGroup?=null) {
            val i=Intent(c,MaskModelsActivity::class.java)
            if(group!=null)i.putExtra("model_group",group.name)
            if(c !is android.app.Activity)i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
        }
    }
}

