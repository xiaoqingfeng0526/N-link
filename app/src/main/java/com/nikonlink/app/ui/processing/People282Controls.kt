package com.nikonlink.app.ui.processing

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/** A photo-specific binding must never be flattened into a reusable preset. */
internal fun portraitForPerson282(layer:PortraitLayer?):PortraitLayer? {
    if (layer==null || !layer.active || layer.personBound282) return null
    if (layer.steps.any { it.nativeTexture || org.nlink.portrait.Body46.isBody(it.algorithm) }) return null
    return PortraitLayer.combine(layer.steps.map {
        it.copy(target=Target.ALL_RELIABLE,selectedSource="",selected=emptyList(),anchor183=null)
    })
}

internal fun hitPerson282(faces:List<Face>,x:Float,y:Float):Int? =
    faces.singleOrNull { face ->
        val b=face.bounds
        x>=b.left && y>=b.top && x<b.right && y<b.bottom
    }?.id

private fun PortraitLayer.summary282()=steps.joinToString(" · ") {
    (portraitLabels282[it.algorithm]?:it.algorithm)+" "+(it.strength*100).roundToInt()+"%"
} + if(minFacePercent>0)" · 最小人脸 "+minFacePercent+"%" else ""

@Composable
internal fun BoundPortrait282(layer:PortraitLayer,ready:Boolean,info:Pair<String,List<Face>>?,clear:()->Unit) {
    val matches=layer.steps.flatMap { it.selected }.distinct().sorted()
    Text("本图专属美颜 · "+matches.size+" 人",style=MaterialTheme.typography.titleSmall)
    matches.forEach { id ->
        val steps=layer.steps.filter { id in it.selected }
        val details=steps.joinToString(" · ") {
            (portraitLabels282[it.algorithm]?:it.algorithm)+" "+(it.faceStrengths282[it.selected.indexOf(id)]*100).roundToInt()+"%"
        }
        val n=info?.takeIf { it.first==layer.selectedSource }?.second?.indexOfFirst { it.id==id }?.takeIf { it>=0 } ?: id
        Text("人脸 "+(n+1)+"  "+details,style=MaterialTheme.typography.bodyMedium)
    }
    Text("本图保留各人的美颜参数。改用手动调整前，请先移除本图专属效果。人物档案会保留。")
    TextButton(onClick=clear,enabled=ready){Text("移除本图专属美颜")}
}

internal data class RegistryRead282(val state:People282.State?=null,val error:String?=null,val reload:()->Unit={})
private data class Option282(val name:String,val layer:PortraitLayer)
private enum class Page282 { LIST, ADD, EDIT, DELETE, CLEAR }

@Composable
internal fun rememberPeople282(store:FinishStore):RegistryRead282 {
    val context=store.context
    val version by People282.changes.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    val read by produceState(RegistryRead282(),context,version,retry) {
        value=try { RegistryRead282(withContext(Dispatchers.IO){ People282.state(context) }) }
        catch(e:CancellationException){ throw e }
        catch(_:Exception){ RegistryRead282(error="暂时无法读取本机人物档案") }
    }
    return read.copy(reload={retry++})
}

@Composable
internal fun People282Entry(store:FinishStore,current:PortraitLayer?,autoPage:Boolean=false,enabled:Boolean=true,
                            read:RegistryRead282=rememberPeople282(store)) {
    var open by rememberSaveable { mutableStateOf(false) }
    val on=read.state?.enabled==true
    val count=read.state?.profiles.orEmpty().count { it.enabled }
    val title=if(autoPage) "按人物" else "人物管理"
    FilterChip(selected=on,onClick={ open=true },enabled=enabled,label={
        Text(title+when {
            read.error!=null -> " · 待读取"
            read.state==null -> ""
            on -> " · "+count+"人"
            else -> " · 关"
        })
    })
    if(open) PeopleDialog282(store,current,read,read.reload,{open=false})
}

@Composable
private fun PeopleDialog282(store:FinishStore,current:PortraitLayer?,read:RegistryRead282,reload:()->Unit,close:()->Unit) {
    val context=store.context
    val config by store.autoStudio.collectAsState()
    val presets by store.presets.collectAsState()
    val scope=rememberCoroutineScope()
    val registry=read.state
    val profiles=registry?.profiles.orEmpty()
    var page by remember { mutableStateOf(Page282.LIST) }
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf<String?>(null) }
    var consent by remember { mutableStateOf(false) }
    var sample by remember { mutableStateOf<People282.Sample?>(null) }
    var faceId by remember { mutableStateOf<Int?>(null) }
    var choice by remember { mutableStateOf<Option282?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val existing=profiles.find { it.id==id }
    val options=remember(current,presets,existing) {
        buildList {
            existing?.let { add(Option282("保留已绑定的效果",it.portrait)) }
            portraitForPerson282(current)?.let { add(Option282("当前面部效果",it)) }
            presets.forEach { r -> portraitForPerson282(r.color.portrait)?.let { add(Option282("预设 · "+r.meta.displayName,it)) } }
            PortraitHost.algorithms.firstOrNull { it.id=="face_textured_smooth" }?.let {
                add(Option282("轻度磨皮",PortraitLayer(it.id,it.revision,it.modelPackSha256,.25f)))
            }
        }
    }

    // Never put the image, feature data, name or consent in saved state. On cancellation
    // the enrollment worker must finish reading the sample before its vectors are erased.
    val owners=remember { mutableMapOf<People282.Sample,Job>() }
    DisposableEffect(sample){
        val old=sample
        onDispose {
            if(old!=null){
                val writer=owners.remove(old)
                if(writer==null) old.close() else writer.invokeOnCompletion { old.close() }
            }
        }
    }
    fun reset(message:String="") {
        page=Page282.LIST
        name=""; id=null; consent=false; sample=null; faceId=null; choice=null; notice=message
    }
    fun back() { if(!busy) { if(page==Page282.LIST)close() else reset() } }
    fun commit(message:String,held:People282.Sample?=null,operation:()->Unit) {
        if(busy)return
        busy=true
        notice=""
        val task=scope.launch(start=CoroutineStart.LAZY){
            try {
                withContext(Dispatchers.IO){ operation() }
                reset(message)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){notice=e.message?:"无法保存，请重试"}
            finally { busy=false }
        }
        if(held!=null)owners[held]=task
        task.start()
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ result ->
        val uri=result.data?.data
        if(result.resultCode==Activity.RESULT_OK && uri!=null && consent && page==Page282.ADD && !busy) {
            busy=true; sample=null; faceId=null; notice=""
            scope.launch {
                var pending:People282.Sample?=null
                try {
                    withContext(Dispatchers.IO) { pending=People282.detect(context,uri) }
                    val value=requireNotNull(pending)
                    if(value.faces.isEmpty())notice="未检测到可用人脸。请换一张清晰、无遮挡的正脸照片。"
                    else {
                        faceId=value.faces.singleOrNull()?.id
                        sample=value
                        pending=null
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){notice=e.message?:"照片读取失败，请选择其他照片"}
                finally { pending?.close();busy=false }
            }
        }
    }
    val adding=page==Page282.ADD
    val chosen=choice?.takeIf { it in options }
    val seen=sample
    val selected=faceId
    val cleanName=name.trim()
    val duplicate=profiles.any { it.id!=id && it.name.equals(cleanName,true) }
    val ready=!busy && chosen!=null && cleanName.isNotEmpty() && !duplicate &&
        if(adding)consent && seen!=null && selected!=null else existing!=null
    val heading=when(page) {
        Page282.LIST -> "人物管理"
        Page282.ADD -> "录入人物"
        Page282.EDIT -> "编辑人物"
        Page282.DELETE -> "删除人物？"
        Page282.CLEAR -> "清空本机人物？"
    }
    val active=profiles.count { it.enabled }
    val settingOn=registry?.enabled==true
    AlertDialog(onDismissRequest=::back,properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
        title={ Column {
            Text(heading)
            if(notice.isNotBlank()) Text(notice,style=MaterialTheme.typography.bodyMedium)
        } },
        text={
            val scroll=key(page){rememberScrollState()}
            Column(Modifier.fillMaxWidth().verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(page==Page282.CLEAR){
                    Text("将移除全部人物特征和专属绑定。此操作无法撤销，已保存的照片保持不变。")
                    Text("清空会关闭按人物模式。后续自动出片恢复原配方，可能对所有人应用美颜。")
                } else if(read.error!=null) {
                    Text(read.error)
                    TextButton(onClick=reload){ Text("重新读取") }
                    TextButton(onClick={reset();page=Page282.CLEAR}){ Text("清空全部人物") }
                } else if(registry==null) Text("正在读取本机档案…")
                else when(page) {
                    Page282.LIST -> {
                        PeopleToggle282("按人物套用美颜",settingOn,
                            !busy && (settingOn || (active>0 && !config.output.ultraHdr))) { on ->
                            commit(if(on)"已开启按人物套用" else "已恢复常规自动出片") { People282.enable(context,on) }
                        }
                        Text("仅作用于后续自动出片。合照中分别套用已匹配人物的面部效果，陌生人和不确定的人脸跳过。保留整图调色。")
                        if(settingOn) Text("样片仍预览普通配方。实际出片时用专属效果替换普通人像美颜，处理时间随识别人数变化。")
                        when {
                            config.output.ultraHdr -> Text("按人物美颜与 HDR 无法同时使用。请先关闭自动出片 HDR。")
                            config.source==StudioSource.ORIGINAL -> Text("当前选择了原图。切换到其他来源后才会按人物处理。")
                            !config.enabled -> Text("自动出片已关闭。可先管理档案，再回到自动出片页开启。")
                        }
                        if(active==0) Text(if(settingOn)"已开启按人物模式，暂无启用的人物。新照片会跳过面部美颜。"
                            else "先录入并启用至少一位人物。")
                        else if(settingOn && active==1) Text("停用最后一人后仍按人物处理，新照片会跳过面部美颜。")
                        Text("仅在本机保存人物特征和美颜快照。请取得本人同意后再录入。",style=MaterialTheme.typography.bodySmall)
                        Button(onClick={reset();page=Page282.ADD},enabled=!busy){ Text("录入人物") }
                        if(profiles.isNotEmpty()) Text("已启用 "+active+" / "+profiles.size+" 人")
                        profiles.forEach { person ->
                            HorizontalDivider()
                            PeopleToggle282(person.name,person.enabled,!busy){ on ->
                                commit(if(on)"已启用该人物" else "已停用该人物"){People282.enablePerson(context,person.id,on)}
                            }
                            Text(person.portrait.summary282())
                            Row {
                                TextButton(onClick={
                                    reset();id=person.id;name=person.name
                                    choice=Option282("保留已绑定的效果",person.portrait)
                                    page=Page282.EDIT
                                },enabled=!busy){ Text("修改绑定") }
                                TextButton(onClick={reset();id=person.id;page=Page282.DELETE},enabled=!busy){ Text("删除") }
                            }
                        }
                        if(profiles.isNotEmpty()){
                            Text("更改档案后，未执行的旧任务可能需重新创建。已保存的照片不受影响。",style=MaterialTheme.typography.bodySmall)
                            TextButton(onClick={reset();page=Page282.CLEAR},enabled=!busy){ Text("清空全部人物") }
                        }
                    }
                    Page282.ADD,Page282.EDIT -> {
                        if(adding) {
                            Row(Modifier.fillMaxWidth().toggleable(consent,enabled=!busy,role=Role.Checkbox){
                                consent=it
                                if(!it){sample=null;faceId=null}
                            },verticalAlignment=Alignment.CenterVertically){
                                Checkbox(consent,onCheckedChange=null,enabled=!busy)
                                Text("我已获得本人同意，在本机保存人脸特征，仅用于按人物自动美颜。")
                            }
                            OutlinedButton(onClick={
                                val request=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type="image/*"
                                    putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                                }
                                try{ picker.launch(request) }catch(_:Exception){notice="无法打开系统选图器"}
                            },enabled=consent && !busy){Text(if(seen==null)"选择本地照片" else "重新选图")}
                            if(seen!=null) PersonSelection282(seen,selected,!busy){faceId=it}
                        }
                        OutlinedTextField(value=name,onValueChange={name=it.take(32)},enabled=!busy,
                            singleLine=true,label={Text("人物名称")},modifier=Modifier.fillMaxWidth(),isError=duplicate)
                        if(duplicate) Text("名称已存在，请换一个名称。",color=MaterialTheme.colorScheme.error)
                        Text("绑定美颜预设",style=MaterialTheme.typography.titleSmall)
                        Text("只保存面部效果和强度。身体匀肤、原尺度磨皮和多人专属结果不可直接绑定。调色和塑形不随人物保存。")
                        if(options.isEmpty()) Text("请先在人像面板调好面部美颜，或保存一份含面部美颜的常规预设，再回来绑定。")
                        options.forEach { opt ->
                            Row(Modifier.fillMaxWidth().clickable(enabled=!busy){choice=opt}.padding(vertical=4.dp),
                                verticalAlignment=Alignment.CenterVertically){
                                RadioButton(chosen==opt,onClick=null,enabled=!busy)
                                Column(Modifier.weight(1f).padding(start=8.dp)){
                                    Text(opt.name)
                                    Text(opt.layer.summary282(),style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        Text("后续编辑原预设不会改变已绑定的快照。",style=MaterialTheme.typography.bodySmall)
                    }
                    Page282.DELETE -> {
                        Text("将移除「"+(existing?.name?:"")+"」的人脸特征和专属绑定。已保存的照片保持不变。")
                        if(settingOn && active==1 && existing?.enabled==true)
                            Text("这是最后一位启用的人物。删除后仍保留按人物模式，新照片会跳过面部美颜。")
                    }
                    Page282.CLEAR -> Unit
                }
            }
        },
        confirmButton={
            when(page){
                Page282.LIST -> TextButton(onClick=::back,enabled=!busy){Text("完成")}
                Page282.DELETE -> TextButton(onClick={
                    existing?.let{ commit("已删除人物"){People282.remove(context,it.id)} }
                },enabled=!busy && existing!=null){Text("确认删除")}
                Page282.CLEAR -> TextButton(onClick={commit("已清空人物，已恢复常规自动出片"){People282.clear(context)}},enabled=!busy){Text("确认清空")}
                Page282.ADD,Page282.EDIT -> TextButton(onClick={
                    val layer=chosen?.layer?:return@TextButton
                    val currentId=existing?.id
                    val agreed=consent
                    commit(if(adding)"已录入，请检查按人物开关" else "已更新绑定",seen) {
                        People282.validate(layer)
                        PortraitHost.preflight(context,layer)
                        if(adding)People282.enroll(context,cleanName,requireNotNull(seen),requireNotNull(selected),layer,agreed)
                        else People282.update(context,requireNotNull(currentId),cleanName,layer)
                    }
                },enabled=ready){Text(if(adding)"录入并绑定" else "保存修改")}
            }
        },
        dismissButton={if(page!=Page282.LIST)TextButton(onClick=::back,enabled=!busy){Text("取消")}}
    )
}

@Composable
private fun PeopleToggle282(label:String,on:Boolean,enabled:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on,enabled=enabled,role=Role.Switch,onValueChange=change),
        verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f))
        Switch(on,onCheckedChange=null,enabled=enabled)
    }
}

@Composable
private fun PersonSelection282(sample:People282.Sample,selected:Int?,enabled:Boolean,choose:(Int)->Unit) {
    val bitmap=sample.bitmap
    val image=remember(bitmap){bitmap.asImageBitmap()}
    val faces=sample.faces
    Text("点选要录入的人脸。每次只录入一人。")
    BoxWithConstraints(Modifier.fillMaxWidth().height(208.dp),contentAlignment=Alignment.Center){
        val scale=minOf(maxWidth.value/bitmap.width,maxHeight.value/bitmap.height)
        val border=MaterialTheme.colorScheme.primary
        Canvas(Modifier.size((bitmap.width*scale).dp,(bitmap.height*scale).dp)
            .pointerInput(sample,enabled){
                if(enabled)detectTapGestures { point ->
                    hitPerson282(faces,point.x*bitmap.width/size.width,point.y*bitmap.height/size.height)?.let(choose)
                }
            }) {
            drawImage(image,dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
            val sx=size.width/bitmap.width
            val sy=size.height/bitmap.height
            for(face in faces) {
                val b=face.bounds
                val offset=Offset(b.left*sx,b.top*sy)
                val box=Size(b.width*sx,b.height*sy)
                drawRect(Color.Black,offset,box,style=Stroke(3.dp.toPx()))
                drawRect(if(face.id==selected)border else Color.White,offset,box,
                    style=Stroke((if(face.id==selected)2.dp else 1.dp).toPx()))
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        faces.forEachIndexed { index,face ->
            FilterChip(selected==face.id,{choose(face.id)},enabled=enabled,label={
                val b=face.bounds
                Canvas(Modifier.size(36.dp)) {
                    drawImage(image,IntOffset(b.left,b.top),IntSize(b.width,b.height),
                        dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
                }
                Text("人脸 "+(index+1))
            })
        }
    }
}
