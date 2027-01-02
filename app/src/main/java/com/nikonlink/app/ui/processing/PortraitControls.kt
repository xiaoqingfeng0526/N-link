package com.nikonlink.app.ui.processing

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.*
import org.nlink.portrait.OrtOps
import org.nlink.portrait.Blemish231
import java.io.File
import java.security.MessageDigest

internal object PortraitLocalInstall {
    private val ids=listOf("face_skin_affine187","segformer_b0","textured","neutral_gray","face_skin_unify","wrinkles_v2","blemish_multihead",Blemish231.ID,org.nlink.portrait.YuNet185.NEW,org.nlink.portrait.YuNet185.OLD,"selfie6_v1","body_skin_unify",
        "face_textured_smooth","face_wrinkles","body_skin_affine257","face_neutral_gray")
    @Synchronized fun inventory(context:Context):List<Pair<String,Long>> = ids.mapNotNull { id ->
        File(PortraitHost.root(context),"$id.onnx").takeIf{it.isFile}?.let{id to it.length()}
    }
    @Synchronized fun delete(context:Context,id:String) {
        require(id in ids)
        val f=File(PortraitHost.root(context),"$id.onnx")
        PortraitHost.withModelMutation12{
            check(!f.exists()||f.delete()){"无法删除本地模型"}
            PortraitHost.modelFilesChanged()
        }
    }
    @Synchronized fun install(context:Context,uris:List<Uri>,checkpoint:()->Unit):Int {
        if(uris.isEmpty())return 0
        require(uris.size<=ids.size){"最多同时选择 ${ids.size} 个已核验模型文件"}
        val model=PortraitHost.root(context)
        check(model.isDirectory||model.mkdirs())
        val pending=linkedMapOf<String,File>()
        try {
            for(uri in uris){
                checkpoint()
                val n=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
                    ?.use { if(it.moveToFirst())it.getString(0)else null }
                val offered=ids.singleOrNull{n=="$it.onnx"}?:error("并非本版本支持的人像模型文件")
                val dst=File.createTempFile("model-stage-",".tmp",model)
                pending["#staging"]=dst
                val digest=MessageDigest.getInstance("SHA-256")
                val data=ByteArray(128*1024)
                var total=0L
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    dst.outputStream().use { output ->
                        while(true){
                            checkpoint()
                            val size=input.read(data)
                            if(size<0)break
                            total+=size
                            require(total<=(256L shl 20)){"模型大小超过限制"}
                            digest.update(data,0,size)
                            output.write(data,0,size)
                        }
                        output.fd.sync()
                    }
                }
                val result=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                // Both releases use face_skin_unify.onnx upstream. Resolve only by the verified digest.
                val id=when {
                    offered=="face_skin_unify" && result==OrtOps.HASH[OrtOps.id("face_skin_affine187")] -> "face_skin_affine187"
                    offered=="body_skin_unify" && result==org.nlink.portrait.Body257.SHA -> "body_skin_affine257"
                    offered=="face_neutral_gray" -> "neutral_gray"
                    else -> offered
                }
                require(id !in pending){"选择了重复模型文件"}
                pending[id]=dst
                pending.remove("#staging")
                val expected=when{
                    id==Blemish231.ID->{
                        require(total==Blemish231.BYTES.toLong()){"新版祛瑕模型文件长度不符"}
                        Blemish231.SHA
                    }
                    org.nlink.portrait.YuNet185.supports(id)->{
                        require(total==org.nlink.portrait.YuNet185.bytes(id).toLong()){"检测模型文件长度不符"}
                        org.nlink.portrait.YuNet185.expected(id)
                    }
                    id=="selfie6_v1"->org.nlink.portrait.Body46.SELFIE_SHA
                    else->OrtOps.HASH[OrtOps.id(id)]
                }
                require(result==expected){"模型 $id 完整性校验未通过，现有文件未修改"}
            }
            checkpoint()
            PortraitHost.withModelMutation12{
                var changed=false
                try {
                    for((id,tmp) in pending) {
                        android.system.Os.rename(tmp.absolutePath,File(model,"$id.onnx").absolutePath)
                        changed=true
                    }
                }finally{if(changed)PortraitHost.modelFilesChanged()}
            }
            return pending.size
        }finally{pending.values.forEach(File::delete)}
    }
}

internal val portraitLabels282=mapOf("textured" to "保留纹理磨皮","neutral_gray" to "中性灰磨皮","face_skin_unify" to "面部匀肤","face_skin_affine187" to "均衡匀肤（实验）","wrinkles_v2" to "面部祛皱","blemish_multihead" to "面部祛瑕",Blemish231.ID to "新版面部祛瑕","body_skin_unify" to "身体匀肤（实验）",
        "face_textured_smooth" to "新版质感磨皮","face_wrinkles" to "新版祛皱","body_skin_affine257" to "新版身体匀肤")

@Composable
internal fun PortraitControls(source:String?,store:FinishStore,recipe:FinishRecipe,
    info:Pair<String,List<Face>>?,status:String?,edit:(PortraitLayer?)->Unit,gesture:(Boolean)->Unit,preview:StudioImage?=null,
    minFacePreview208:(Int?)->Unit={}) {
    val context=store.context
    val scope=rememberCoroutineScope()
    val algorithms=remember { PortraitHost.algorithms }
    val labels=portraitLabels282
    var notice by remember(source){mutableStateOf("")}
    var installing by remember {mutableStateOf(false)}
    var report257 by remember {mutableStateOf<PortraitModelUpdates.Report?>(null)}
    val updates257=remember(context){PortraitModelUpdates(context)}
    var moving by remember(source){mutableStateOf(false)}
    var managing by remember(source){mutableStateOf(false)}
    var deleteId by remember(source){mutableStateOf<String?>(null)}
    var inventory by remember(source){mutableStateOf<List<Pair<String,Long>>>(emptyList())}
    val generation by PortraitHost.modelGeneration.collectAsState()
    LaunchedEffect(managing,generation){
        if(managing)inventory=withContext(Dispatchers.IO){PortraitLocalInstall.inventory(context)}
    }
    val layer=recipe.color.portrait
    val localPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { values->
        if(values.isNotEmpty())scope.launch {
            installing=true
            try {
                val n=withContext(Dispatchers.IO){PortraitLocalInstall.install(context,values){ensureActive()}}
                store.portraitModelsInstalled48()
                notice="已校验并安装 $n 个模型文件，已通知队列重试暂停的人像任务。"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){notice=e.message?: "导入失败"}
            finally{installing=false}
        }
    }
    val incompatible=layer?.incompatible199(algorithms)
    val steps=layer?.steps.orEmpty().filter { it.active }
    val smoothing=setOf("textured","neutral_gray")
    var focused by androidx.compose.runtime.saveable.rememberSaveable(source){mutableStateOf(layer?.algorithm)}
    var checking by remember(source){mutableStateOf(false)}
    // Muted steps are only controls for this photo, never additional recipe entries.
    var dragStart by remember(source){mutableStateOf<PortraitLayer?>(null)}
    var muted256 by remember(source,preview,generation){mutableStateOf<Pair<PortraitLayer,PortraitLayer>?>(null)}
    // A delayed verification must not write into another photo, even after A → B → A.
    val owner231=remember(source){Any()}
    val latestOwner231 by rememberUpdatedState(owner231)
    val latest by rememberUpdatedState(layer)
    val latestEdit by rememberUpdatedState(edit)
    val selected=steps.firstOrNull{it.algorithm==focused}
    val muted=muted256?.takeIf{it.first==layer && it.second.algorithm==focused}?.second
    val current=selected?:dragStart?.copy(strength=0f)?:muted?:layer?.takeUnless{it.active}?:steps.firstOrNull()
    val settingUp by BundledModels258.preparing.collectAsState()
    val ready=!installing&&!checking&&!moving&&!settingUp
    // A resolved group can have two algorithms in the same slot and separate strengths.
    // The ordinary controls would merge those slots, so require an explicit local reset.
    if (source!=null) People282Entry(store,layer,enabled=ready)
    if (layer?.personBound282==true) {
        BoundPortrait282(layer,ready,info,clear={edit(null)})
        status?.let{Text(it)}
        return
    }
    fun applyStep(step:PortraitLayer){
        if(latest?.incompatible199(algorithms)!=null)return
        latestEdit(PortraitLayer.combine(latest?.steps.orEmpty()+step))
    }
    fun activate(a:com.nikonlink.portrait.api.Algorithm){
        notice=""
        muted256=null
        if(steps.any{it.algorithm==a.id}){focused=a.id;return}
        val old=steps.firstOrNull{PortraitLayer.slot(it.algorithm)==PortraitLayer.slot(a.id)}
        if(a.id==org.nlink.portrait.Body46.EFFECT && old!=null && old.target!=Target.MAIN_FACE){
            notice="旧版身体匀肤只支持主脸。请先选择仅主脸。"
            return
        }
        val single=if(Blemish231.supports(a.id))
            PortraitBlemish231.choose(layer,a.id).steps.single{it.algorithm==a.id}
        else if(a.id==org.nlink.portrait.Body46.EFFECT || a.id==org.nlink.portrait.Body257.ID)
            PortraitLayer(a.id,a.revision,a.modelPackSha256,old?.strength?:1f,
                target=old?.target ?: if(a.id==org.nlink.portrait.Body46.EFFECT)Target.MAIN_FACE else Target.ALL_RELIABLE)
        else old?.copy(algorithm=a.id,revision=a.revision,models=a.modelPackSha256,nativeTexture=old.nativeTexture && a.id in smoothing,
            projectedMain243=old.projectedMain243 && a.id in smoothing)
            ?:PortraitLayer(a.id,a.revision,a.modelPackSha256,1f,target=Target.MAIN_FACE)
        val start=layer
        val epoch231=PortraitHost.modelGeneration.value
        checking=true
        scope.launch {
            try {
                withContext(Dispatchers.IO){PortraitHost.preflight(context,single)}
                if(owner231!==latestOwner231 || start!=latest)return@launch
                if(epoch231!=PortraitHost.modelGeneration.value){
                    notice="人像模型已更改，请重新选择。"
                }else{
                    focused=a.id
                    applyStep(single)
                    if(Blemish231.supports(a.id))notice="祛瑕可能淡化痣或雀斑，可单独关闭。"
                }
            }catch(e:CancellationException){throw e}
            catch(e:PortraitHost.Unavailable){
                if(owner231!==latestOwner231 || start!=latest)return@launch
                notice=if(e.outcome==com.nikonlink.portrait.api.Outcome.MODEL_MISSING)
                    if(a.id=="body_skin_affine257")"请导入新版 body_skin_unify.onnx（SHA-256 开头 05fa0b44）、selfie6_v1.onnx、segformer_b0.onnx 和检测模型。"
                    else if(org.nlink.portrait.Body46.isBody(a.id))"请先导入 body_skin_unify.onnx、selfie6_v1.onnx 和检测模型（face_detection_yunet_2026may.onnx 或 yunet_2023mar.onnx）。"
                    else if(a.id=="face_skin_affine187")"请导入新版 face_skin_unify.onnx（SHA-256 开头 a1788388）、segformer_b0.onnx 和检测模型。"
                    else "请先导入 "+a.id+".onnx、segformer_b0.onnx 和检测模型（face_detection_yunet_2026may.onnx 或 yunet_2023mar.onnx）。" else "模型校验失败，请重新导入。"
            }finally{checking=false}
        }
    }
    @Composable fun effectChip(id:String,label:String){
        val a=algorithms.firstOrNull{it.id==id}?:return
        val value=steps.firstOrNull{it.algorithm==id}
        FilterChip(current?.algorithm==id,{activate(a)},{
            Text(label+(value?.let{" "+(it.strength*100).roundToInt()+"%"}?:""))
        },enabled=ready&&incompatible==null)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
        Text("人像 · 已开 "+steps.size+" 项")
        TextButton({focused=null;muted256=null;notice="";edit(null)},enabled=ready&&layer!=null){Text("全部关闭")}
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        effectChip("face_textured_smooth","新版质感磨皮")
        effectChip("textured","质感磨皮")
        effectChip("neutral_gray","中性灰磨皮")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        effectChip("face_skin_unify","匀肤")
        effectChip("face_skin_affine187","均衡匀肤 · 实验")
        effectChip("face_wrinkles","新版祛皱")
        effectChip("wrinkles_v2","祛皱")
        effectChip("blemish_multihead","祛瑕")
        effectChip(Blemish231.ID,"新版祛瑕")
        effectChip("body_skin_affine257","新版身体匀肤")
        effectChip("body_skin_unify","身体匀肤 · 实验")
    }
    if(settingUp)EditorStage47("正在准备本机模型")
    else if(checking)EditorStage47("正在校验人像模型")
    else if(installing&&deleteId==null)EditorStage47("正在导入人像模型")
    if(layer!=null && incompatible!=null){
        val (old,reason)=incompatible
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            Text((labels[old.algorithm]?:old.algorithm)+" · "+reason,modifier=Modifier.weight(1f))
            TextButton({
                if(latest==layer){
                    notice=""
                    focused=null
                    latestEdit(layer.removeStep199(old))
                }
            },enabled=ready){Text("移除此项")}
        }
    }else if(current!=null){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            Text((labels[current.algorithm]?:current.algorithm)+" "+(current.strength*100).roundToInt()+"%")
            TextButton({
                notice=""
                muted256=null
                edit(PortraitLayer.combine(steps.filterNot{it.algorithm==current.algorithm}))
            },enabled=ready){Text("关闭此项")}
        }
        Slider(current.strength,{v->
            if(latest?.incompatible199(algorithms)!=null)return@Slider
            if(!moving){focused=current.algorithm;dragStart=current;moving=true;gesture(true)}
            val next=current.adjustStrength256(latest,v)
            muted256=if(v==0f && next.active)next to current.copy(strength=0f) else null
            latestEdit(next)
            preview?.touch40?.invoke(recipe.copy(color=recipe.color.copy(portrait=next)))
        },onValueChangeFinished={moving=false;dragStart=null;gesture(false)},enabled=!installing&&!checking,
            modifier=Modifier.fillMaxWidth().semantics{contentDescription="人像强度"})
        if(current.algorithm==org.nlink.portrait.Body257.ID)
            Text("按每个人自己的面部肤色分别匀肤，归属不清的区域保持原样。")
        if(current.algorithm==org.nlink.portrait.Body46.EFFECT){
            Text("单独使用时仅处理单人。与面部调整叠加时，可处理与他人分开的主脸身体肤区。若点选不含主脸或归属不清，将跳过身体匀肤。")
        } else Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilterChip(current.target==Target.MAIN_FACE,{applyStep(current.copy(target=Target.MAIN_FACE,selectedSource="",selected=emptyList(),anchor183=null))},{Text("仅主脸")},enabled=ready)
            FilterChip(current.target==Target.ALL_RELIABLE,{applyStep(current.copy(target=Target.ALL_RELIABLE,selectedSource="",selected=emptyList(),anchor183=null))},{Text("所有检测脸")},enabled=ready)
            info?.let{(hash,faces)->
                val ids=remember(current,hash,faces){current.activeIds183(hash,faces)}
                if(current.target==Target.SELECTED_THIS_IMAGE && ids.isEmpty())
                    Text(if(current.anchor183==null)"旧版选脸按编号保留，点选可重新指定" else "人脸有变，请重新点选")
                faces.take(16).forEachIndexed{i,face->
                    val candidate=remember(current,hash,faces,ids,face.id){
                        val next=if(face.id in ids&&ids.size>1)ids-face.id else (ids+face.id).distinct()
                        try { current.select183(hash,faces,next) } catch(_:IllegalArgumentException){null}
                    }
                    FilterChip(face.id in ids,{candidate?.let{applyStep(it)}},
                        {Text("人脸 "+(i+1))},enabled=ready&&candidate!=null&&(steps.none{it.selectedSource.isNotEmpty()&&it.selectedSource!=hash}))
                }
            }
        }
        if(current.algorithm in smoothing){
            FilterChip(current.nativeTexture,{applyStep(current.switchNative243())},
                {Text("原尺度磨皮（原图导出）")},enabled=ready)
            if(current.nativeTexture)Text(if(recipe.color.reshape!=null)
                "编辑预览使用代理磨皮。原图尺寸导出和原尺寸塑形成片查看均按原像素分块磨皮，再塑形。"
                else if(recipe.color.skinGuard?.active==true)
                "预览和智能底色分析使用编辑尺寸。原图导出按原像素磨皮，再用磨皮后的肤色保护。"
                else "预览按编辑尺寸计算，导出时按原像素分块磨皮。")
        }
    }
    if(layer?.active==true && incompatible==null){
        MinFaceControl208(source,layer,ready,minFacePreview208){next->
            if(ready && latest==layer)latestEdit(next)
        }
    }
    notice.takeIf{incompatible==null&&it.isNotEmpty()}?.let{Text(it)}
    status?.let{Text(it)}
    val auto by store.autoStudio.collectAsState()
    val configured=store.recipe.collectAsState().value.color
    if(layer?.active==true || recipe.color.skinGuard?.active==true || recipe.color.reshape!=null){
        if(recipe.color.reshape!=null)Text("自动塑形仅支持单人面部，每张照片将重新检测。")
        if(steps.any{it.target==Target.SELECTED_THIS_IMAGE} || recipe.color.skinGuard?.target==Target.SELECTED_THIS_IMAGE)Text("常规自动出片会改选每张照片的主脸。开启按人物套用后，面部美颜改用人物档案。")
        TextButton({
            notice=store.updateAutoPortrait(recipe.color) ?:
                store.autoStudio.value.syncNotice83("已同步人像，保留当前效果的调色和自动输出设置")
        },enabled=ready&&incompatible==null){Text(if(auto.source==StudioSource.CURRENT)"用于自动出片" else "切到当前效果并用于自动出片")}
    }
    if(auto.source==StudioSource.CURRENT&&(configured.portrait?.active==true || configured.skinGuard?.active==true || configured.reshape!=null))TextButton({
        notice=store.updateAutoPortrait(null) ?:
            store.autoStudio.value.syncNotice83("已从当前效果移除人像调整，保留本图调整")
    },enabled=ready){Text("移除当前效果的人像调整")}
    Row(Modifier.horizontalScroll(rememberScrollState())){
        TextButton(onClick={
            scope.launch{
                installing=true
                try{
                    val n=BundledModels258.install(context,restorePortrait=true)
                    store.portraitModelsInstalled48()
                    notice="已恢复 $n 个缺失的人像模型"
                }catch(e:CancellationException){throw e}
                catch(e:Exception){notice="恢复失败，请检查存储空间"}
                finally{installing=false}
            }
        },enabled=ready){Text("恢复本机人像模型")}
        TextButton({localPicker.launch(arrayOf("*/*"))},enabled=ready){Text("导入人像模型")}
        TextButton(onClick={managing=true},enabled=ready){Text("管理本地人像模型")}
        TextButton(onClick={
            scope.launch {
                installing=true
                try { report257=updates257.checkUpdates() }
                catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message?:"检查失败"}
                finally { installing=false }
            }
        },enabled=ready){Text("检查人像模型更新")}
    }
    report257?.let { report ->
        val missing=report.items.filter{it.local==PortraitModelUpdates.Local.MISSING &&
            it.upstream==PortraitModelUpdates.Upstream.SAME}
        val available=missing.map{it.id}.toSet()
        AlertDialog(onDismissRequest={report257=null},title={Text("PixelMaster 人像精修")},
            text={Text(buildString{
                if(report.checkError!=null)appendLine("暂时无法核对上游清单，可使用本地导入。")
                report.items.forEach { item ->
                    val state=when {
                        item.local==PortraitModelUpdates.Local.UNRECOGNIZED -> "文件不符，已保留"
                        item.upstream==PortraitModelUpdates.Upstream.CHANGED -> "上游已变，待适配"
                        item.local==PortraitModelUpdates.Local.CURRENT -> "已安装"
                        item.id in available -> "可安装"
                        else -> "暂不可用"
                    }
                    appendLine((labels[item.id]?:item.id)+" · "+state)
                }
                append("保留原配方与旧模型。检测与分割模型可在本机准备。")
            })},
            dismissButton={TextButton(onClick={report257=null}){Text("关闭")}},
            confirmButton={if(available.isNotEmpty())TextButton(onClick={
                report257=null
                scope.launch {
                    installing=true
                    try {
                        val result=updates257.installMissing(report,available)
                        if(result.applied.isNotEmpty())store.portraitModelsInstalled48()
                        notice="已安装 "+result.applied.size+" 项"+if(result.failures.isEmpty())""
                            else "，失败 "+result.failures.size+" 项，可重新检查后重试"
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){notice=e.message?:"安装失败，请重试"}
                    finally{installing=false}
                }
            }, enabled=ready){Text("安装 "+available.size+" 项（"+(missing.sumOf{it.targetBytes}/1048576)+" MB）")}}
        )
    }
    if(managing&&deleteId==null) AlertDialog(
        onDismissRequest={managing=false},title={Text("本地人像模型")},
        text={
            androidx.compose.foundation.layout.Column {
                if(inventory.isEmpty())Text("没有已安装模型")
                for((id,bytes) in inventory) TextButton(onClick={deleteId=id}){
                    Text("删除 "+id+" · "+(bytes/1024)+" KB")
                }
            }
        },
        confirmButton={TextButton(onClick={managing=false}){Text("关闭")}}
    )
    deleteId?.let { id -> AlertDialog(
        onDismissRequest={if(!installing)deleteId=null},title={Text("删除 "+id+"？")},
        text={Text("仅删除这个离线模型文件，保留照片、已保存的成片和配方。引用它的预览与待处理出片会提示缺少模型。")},
        dismissButton={TextButton(onClick={deleteId=null},enabled=!installing){Text("取消")}},
        confirmButton={TextButton(onClick={
            scope.launch {
                installing=true
                try {
                    withContext(Dispatchers.IO){PortraitLocalInstall.delete(context,id)}
                    notice="已删除 "+id+"，可用「恢复本机人像模型」重新启用。"
                    deleteId=null
                }catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message?:"删除失败";deleteId=null}
                finally{installing=false}
            }
        },enabled=!installing){Text("确认删除")}}
    ) }
}
