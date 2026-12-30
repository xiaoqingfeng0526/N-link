
package com.nikonlink.app.ui.processing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*

/** Only the official named student styles are offered; a static inherited asset has no infer/switch mode. */
@Composable
internal fun AesLookControls(photo:StudioPhoto,store:FinishStore,recipe:FinishRecipe,edit:(ColorLayer)->Unit,
                             gesture:(Boolean)->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val lastEdit by rememberUpdatedState(edit)
    val current by rememberUpdatedState(recipe)
    val aes=recipe.color.aes
    val static=recipe.color.staticBase
    var model by remember{mutableStateOf<Boolean?>(null)}
    var mode by remember(photo.source,aes?.styleId){mutableStateOf(aes?.style?:AesStyle.FLUX)}
    var status by remember(photo.source){mutableStateOf("")}
    var work by remember(photo.source){mutableStateOf<Job?>(null)}
    var busy by remember(photo.source){mutableStateOf(false)}
    var importing47 by remember(photo.source){mutableStateOf(false)}
    var confirm by remember(photo.source){mutableStateOf(false)}
    LaunchedEffect(Unit){model=withContext(Dispatchers.IO){AesStudent.installed(context)}}
    val restore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val captured=current.color.staticBase
        if(uri!=null&&captured!=null)scope.launch {
            busy=true
            try{
                val recovered=withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{q->
                        StaticColorAssets.restore(store.io.assets,captured,q)
                    }
                    java.io.File(java.io.File(store.io.assets,"static-bases"),captured.digest+".cube").absolutePath
                }
                if(current.color.staticBase==captured)lastEdit(current.color.copy(staticBase=captured.copy(path=recovered)))
                status="原色表校验通过，可在出片队列中重试。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=e.message?:"无法校验原色表"}
            finally{busy=false}
        }
    }
    val recoverModel=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            importing47=true
            busy=true
            try{
                withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{AesStudent.importVerified(context,it)}
                }
                model=withContext(Dispatchers.IO){AesStudent.installed(context)}
                status="模型校验通过，可在出片队列中重试。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=e.message?:"模型导入或校验失败"}
            finally{importing47=false;busy=false}
        }
    }
    fun analyze(){
        val p=current
        val old=p.color.aes
        val next=AesLook(mode.wireId,old?.strength?.takeIf{it>0f}?:1f,old?.localStrength?:1f)
        val candidate=p.copy(color=p.color.copy(staticBase=null,aes=next))
        busy=true
        work=scope.launch {
            try{
                withContext(Dispatchers.IO){store.io.analyzeAes(photo.uri,photo.name,candidate){ensureActive()}}
                lastEdit(current.color.copy(staticBase=null,aes=next))
                status="已在本机分析。改变强度只调色，其他照片会重新分析。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=e.message?:"AesDistill 分析失败，现有配方未改。"}
            finally{busy=false}
        }
    }
    if(busy) EditorStage47(when{
        importing47 -> "正在导入智能底色模型"
        work?.isActive==true -> "正在分析智能底色"
        else -> "正在校验色表"
    })
    Row(Modifier.horizontalScroll(rememberScrollState())){
        for(s in AesStyle.entries)FilterChip(selected=mode==s,enabled=!busy,
            onClick={mode=s},label={Text(s.label)})
    }
    Row(Modifier.horizontalScroll(rememberScrollState())){
        TextButton({if(static?.active==true)confirm=true else analyze()},enabled=model==true&&!busy){
            Text(if(aes?.style==mode&&aes?.active==true)"重新分析底色" else "分析此风格")
        }
        if(model==false)TextButton({recoverModel.launch(arrayOf("*/*"))},enabled=!busy){Text("导入校验版 AesDistill")}
        if(busy&&work?.isActive==true)TextButton({work?.cancel();status="已取消，原配方保留"}){Text("取消分析")}
        if(aes!=null){
            if(current.color.stacked47())TextButton({
                lastEdit(current.color.withLook47(ColorLayer()))
                status="已移除摄影 LUT，保留智能底色"
            },enabled=!busy){Text("移除固定 LUT")}
            TextButton({lastEdit(current.color.copy(aes=null));status="已明确关闭智能底色"},enabled=!busy){Text("关闭智能底色")}
            TextButton({
                status=store.saveAutoBase83(aes)
            },enabled=aes.active&&model==true&&!busy){Text("设为自动出片底色")}
        }
        if(static?.active==true)TextButton(
            {restore.launch(arrayOf("*/*"))},
            enabled=!busy&&static.retainedRecord==null&&StaticColorAssets.digestValid(static.digest)
        ){ Text("重新选择历史原色表") }
    }
    if(model!=true)Text(if(model==null)"正在校验本机 AesDistill 模型" else "缺少可用的 AesDistill 模型。配方和暂停的出片任务已保留。")
    if(static?.active==true)Text(if(static.scope==StaticBaseScope.PORTABLE)
        "历史静态色表（允许跨图），独立于摄影 LUT。" else "历史静态色表，仅限同一原片版本。")
    if(aes!=null&&model==true) {
        var moving by remember(photo.source){mutableStateOf(false)}
        fun start(){if(!moving){moving=true;gesture(true)}}
        fun end(){moving=false;gesture(false)}
        Text("总强度")
        Slider(aes.strength,{
            start();lastEdit(current.color.copy(aes=(current.color.aes?:aes).copy(strength=it)))
        },onValueChangeFinished=::end,enabled=!busy,modifier=Modifier.fillMaxWidth().semantics{contentDescription="智能底色总强度"})
        Text("局部强度")
        Slider(aes.localStrength,{
            start();lastEdit(current.color.copy(aes=(current.color.aes?:aes).copy(localStrength=it)))
        },onValueChangeFinished=::end,enabled=!busy,modifier=Modifier.fillMaxWidth().semantics{contentDescription="智能底色局部强度"})
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},
        title={Text("替换这张照片的历史底色？")},
        text={Text("只有新风格分析成功后才替换当前照片的底色。原色表、历史预设和已导出的副本不会被删除。")},
        confirmButton={TextButton({confirm=false;analyze()}){Text("分析并替换")}},
        dismissButton={TextButton({confirm=false}){Text("取消")}})
    if(status.isNotBlank())Text(status)
}

