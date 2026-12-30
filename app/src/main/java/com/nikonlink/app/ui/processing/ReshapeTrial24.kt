package com.nikonlink.app.ui.processing

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private data class Shown24(val edits:List<Reshape24.Edit>,val body:Reshape24.Body?,val output:Bitmap,val mesh:Reshape24.Mesh)

/** Only our own newly inserted pending row is writable. */
private suspend fun writeDemo24(context:Context,b:Bitmap,jpeg:java.io.File?=null):String = withContext(Dispatchers.IO) {
    require(Build.VERSION.SDK_INT>=29)
    val collection=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val title="NL-shape-"+java.util.UUID.randomUUID()+(if(jpeg==null)".png" else ".jpg")
    val cr=context.contentResolver
    val uri=checkNotNull(cr.insert(collection,ContentValues().apply{
        put(MediaStore.MediaColumns.DISPLAY_NAME,title)
        put(MediaStore.MediaColumns.MIME_TYPE,if(jpeg==null)"image/png" else "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/N-Link/Reshape24")
        put(MediaStore.MediaColumns.IS_PENDING,1)
    })){"无法创建试验副本"}
    var published=false
    try {
        checkNotNull(cr.openOutputStream(uri,"w")).use{out->
            if(jpeg==null) check(b.compress(Bitmap.CompressFormat.PNG,100,out))
            else jpeg.inputStream().use{src->check(src.copyTo(out)==jpeg.length())}
        }
        ensureActive()
        check(cr.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)==1)
        published=true
        title
    } finally {
        if(!published)runCatching{cr.delete(uri,null,null)}
    }
}

@Composable
internal fun ReshapeEntry24(context:Context,input:FinishIo.Decoded?,r:FinishRecipe,ready:Boolean,commit:(String?)->Unit) {
    var snapshot by remember(input?.sourceUri,input?.editorSourceSha,r){mutableStateOf<FinishIo.Decoded?>(null)}
    val reason=when{
        input==null || !ready || input.editorOffline->"请等待本地原片就绪"
        input.rawPreview!=null || input.rawDeveloped || input.editorRawInfo!=null ||
            !(input.photo.filename.endsWith(".jpg",true)||input.photo.filename.endsWith(".jpeg",true)) ||
            r.export.ultraHdr || input.bitmap.config!=Bitmap.Config.ARGB_8888 ||
            input.bitmap.colorSpace?.isSrgb!=true || (Build.VERSION.SDK_INT>=34 && input.bitmap.hasGainmap()) ->
                "试验限普通 SDR JPEG"
        !ReshapeJpeg31.acceptsColor54(r.color,r.export.sizeMode) || !r.photoCrop.isIdentity || !ReshapeBitmap24.acceptsLocal(r.photoLocal) ||
            r.layout!=LayoutLayer() || r.marks!=MarksLayer() || r.automaticMasks.isNotEmpty() ->
                "原尺度磨皮需选择原图尺寸。肤色保护需搭配摄影 CUBE 或智能底色。请关闭其他调色、裁剪、空间调整及版式。"
        Build.VERSION.SDK_INT<29 || maxOf(input.bitmap.width,input.bitmap.height)>1280 ||
            minOf(input.bitmap.width,input.bitmap.height)<32 ->"当前预览尺寸不支持"
        else->null
    }
    OutlinedButton(
        onClick={
            val source=input?.bitmap
            if(source!=null && !source.isRecycled)source.copy(Bitmap.Config.ARGB_8888,false)?.let{
                snapshot=requireNotNull(input).copy(bitmap=it)
            }
        },
        enabled=reason==null && snapshot==null
    ){ Text("面部塑形与美体 · 试验") }
    if(reason!=null)Text(reason,style=MaterialTheme.typography.bodySmall)
    snapshot?.let{trial->
        ReshapePanel24(context.applicationContext,trial,r,commit){snapshot=null}
    }
}

@Composable
private fun ReshapePanel24(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,commit:(String?)->Unit,close:()->Unit){
    val source=input.bitmap
    var binding by remember(input){mutableStateOf(input.editorSourceSha==null)}
    var verified by remember(input){mutableStateOf(input.takeIf{it.editorSourceSha!=null})}
    LaunchedEffect(input){
        if(verified==null)try{
            verified=withContext(Dispatchers.IO){
                val job=currentCoroutineContext()
                ReshapeJpeg31.bind32(context,input,recipe){job.ensureActive()}
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){verified=null}
        finally{binding=false}
    }
    val w=source.width;val h=source.height
    val scope=rememberCoroutineScope()
    var faces by remember{mutableStateOf<List<Reshape24.Face>>(emptyList())}
    var status by remember{mutableStateOf("正在定位五官…")}
    var detected by remember{mutableStateOf(false)}
    var bodyBusy by remember{mutableStateOf(false)}
    var body by remember{mutableStateOf<Reshape24.Body?>(null)}
    var person by remember{mutableStateOf<LocalRaster?>(null)}
    var edit by remember{mutableStateOf(Reshape24.Edit())}
    var others by remember{mutableStateOf<Map<Int,Reshape24.Edit>>(emptyMap())}
    var revealMask by remember{mutableStateOf(false)}
    var shown by remember{mutableStateOf<Shown24?>(null)}
    var error by remember{mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    var original by remember{mutableStateOf(false)}
    // A single torso band is shared; changing the selected face never transfers its sliders.
    val stored=others.filterKeys{it!=edit.face}.toMutableMap()
    if(edit.activeFace)stored[edit.face]=edit.copy(waist=0,taper=0)
    val edits=stored.toSortedMap().values.toMutableList().apply{
        if(edit.activeBody){
            if(isEmpty())add(Reshape24.Edit())
            this[0]=first().copy(waist=edit.waist,taper=edit.taper)
        }
    }.toList()
    val active=edits.isNotEmpty()
    val current=shown?.takeIf{it.edits==edits && it.body===body && active}
    val standalone=ReshapeJpeg31.standalone52(recipe)
    val canEdit=detected && !saving && !bodyBusy
    LaunchedEffect(source,binding){
        if(binding)return@LaunchedEffect
        try {
            faces=withContext(Dispatchers.Default){
                val job=currentCoroutineContext()
                ReshapeBitmap24.detect(context,source){job.ensureActive()}
            }
            detected=true
            status=if(faces.isEmpty())"未检测到可靠人脸" else "已定位 "+faces.size+" 张脸，按画面从左至右编号"
        }catch(e:CancellationException){throw e}
        catch(_:Exception){status="五点定位失败，请检查 YuNet 人像模型";return@LaunchedEffect}
        recipe.color.reshape?.let{value->
            detected=false
            try {
                val state=ReshapeHistory48.decode(value)
                state.checkFaces(faces,verified?.editorSourceSha)
                state.anchor?.let{a->
                    val mask=checkNotNull(LocalSemanticSelection.detectOwned(context,
                        LocalSemanticSelection.Mode.PERSON,source.copy(Bitmap.Config.ARGB_8888,false)).raster){"未识别到人物轮廓"}
                    person=mask
                    body=withContext(Dispatchers.Default){requireNotNull(ReshapeBitmap24.band(mask,a.x,a.y)){"请重新选择躯干"}}
                }
                others=state.edits.filter{it.activeFace}.associate{it.face to it.copy(waist=0,taper=0)}
                edit=state.edits.first()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){status=e.message?:"塑形记录不可用，请重新调整"}
            finally{detected=true}
        }
    }
    LaunchedEffect(source,faces,edits,body){
        error=""
        if(!active){shown=null;return@LaunchedEffect}
        val settings=edits;val contour=body;val points=faces
        try {
            delay(42)
            shown=withContext(Dispatchers.Default){
                val job=currentCoroutineContext()
                val mesh=Reshape24.combine(w,h,points,settings,contour){job.ensureActive()}
                Shown24(settings,contour,ReshapeBitmap24.apply(source,mesh){job.ensureActive()},mesh)
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){shown=null;error=e.message?:"无法处理当前选区"}
    }
    val maskPreview by produceState<Bitmap?>(null,current,person,revealMask){
        value=null
        val frame=current?:return@produceState
        val raster=person?:return@produceState
        if(!revealMask)return@produceState
        value=withContext(Dispatchers.Default){
            val job=currentCoroutineContext()
            val alpha=frame.mesh.reproject(raster.decode(),raster.w,raster.h){job.ensureActive()}
            val pixels=IntArray(alpha.size){((alpha[it].toInt() and 255)/3 shl 24) or 0x00dabb}
            Bitmap.createBitmap(pixels,raster.w,raster.h,Bitmap.Config.ARGB_8888)
        }
    }
    fun choose(x:Float,y:Float){
        if(!canEdit)return
        val delta=FloatArray(2)
        current?.mesh?.displacement(x,y,delta)
        bodyBusy=true
        status="正在核对人物轮廓…"
        scope.launch{
            try{
                val mask=person?:checkNotNull(LocalSemanticSelection.detectOwned(context,
                    LocalSemanticSelection.Mode.PERSON,source.copy(Bitmap.Config.ARGB_8888,false)).raster){"未识别到人物轮廓"}
                person=mask
                val region=withContext(Dispatchers.Default){ReshapeBitmap24.band(mask,x+delta[0],y+delta[1])}
                body=region
                if(region==null)edit=edit.copy(waist=0,taper=0)
                status=if(region==null)"该处轮廓不可靠，请点选躯干中心" else "已选水平轮廓，移动美体滑杆试调"
            }catch(e:CancellationException){throw e}
            catch(_:Exception){status="人物轮廓识别失败，请检查人物分割模型"}
            finally{bodyBusy=false}
        }
    }
    Dialog(onDismissRequest={if(!saving)close()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(14.dp)){
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    TextButton({close()},enabled=!saving){Text("关闭")}
                    TextButton({original=!original},enabled=!saving){Text(if(original)"返回效果" else "对照原图")}
                    Button({
                        val sha=verified?.editorSourceSha?:return@Button
                        val value=if(active){
                            if(current==null)return@Button
                            try { ReshapeHistory48.capture(edits,faces,body,sha) }
                            catch(_:IllegalArgumentException){status="选区无效，请重新定位人物";return@Button}
                        }else null
                        close()
                        commit(value)
                    },enabled=canEdit && !original && verified!=null &&
                        (current!=null || (!active && recipe.color.reshape!=null))){Text(if(active)"应用到编辑历史" else "移除塑形")}
                    if(person!=null)TextButton({revealMask=!revealMask},enabled=canEdit){
                        Text(if(revealMask)"隐藏人物遮罩" else "查看人物遮罩")
                    }
                    Button({
                        if(saving)return@Button
                        val original31=verified?:return@Button
                        val frame=current?:return@Button
                        saving=true
                        scope.launch{
                            try{
                                status="正在读取原片并生成 JPEG…"
                                val fileName=withContext(Dispatchers.IO){
                                    val job=currentCoroutineContext()
                                    val full=recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOURCE))
                                    val staged=ReshapeJpeg31.stage(context,original31,full,frame.mesh){job.ensureActive()}
                                    try{
                                        job.ensureActive()
                                        writeDemo24(context,frame.output,staged)
                                    }finally{staged.delete()}
                                }
                                status="已保存 "+fileName
                            }catch(e:CancellationException){throw e}
                            catch(e:IllegalArgumentException){status=when(e.message){
                                "原片发生变化，请重新分析" -> "原片已更换，请重新打开照片"
                                "原片塑形内存不足" -> "内存不足，请稍后重试"
                                else -> "请使用普通 SDR 基线 JPEG"
                            }}
                            catch(_:Exception){status="原尺寸另存失败，请检查原片及可用空间"}
                            finally{saving=false}
                        }
                    },enabled=standalone && current!=null && canEdit && !original && verified!=null &&
                        input.sourceUri!=null){Text("原尺寸 JPEG")}
                    OutlinedButton({
                        if(saving)return@OutlinedButton
                        val frame=current?:return@OutlinedButton
                        saving=true
                        scope.launch{
                            try{status="已保存 "+writeDemo24(context,frame.output)}
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){status="此次另存失败，请检查存储空间"}
                            finally{saving=false}
                        }
                    },enabled=standalone && current!=null && canEdit && !original){Text("预览 PNG")}
                }
                Text(if(binding)"正在核对原片…"
                     else if(verified==null || input.sourceUri==null)"无法核对原片。请重新打开本地原片"
                     else "原片 "+input.sourceWidth+" × "+input.sourceHeight+"　预览 "+w+" × "+h+" · 应用可撤销，另存不改原片",
                     style=MaterialTheme.typography.bodySmall)
                Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=androidx.compose.ui.Alignment.Center){
                    val image=if(original)source else current?.output?:source
                    Image(image.asImageBitmap(),"点选人物躯干中心",
                        modifier=Modifier.aspectRatio(w.toFloat()/h).pointerInput(canEdit,current,person,original){
                            detectTapGestures{p->if(!original)choose(p.x/size.width,p.y/size.height)}
                        },contentScale=ContentScale.FillBounds)
                    if(!original && revealMask && current!=null)maskPreview?.let{
                        Image(it.asImageBitmap(),"重投影人物遮罩",Modifier.aspectRatio(w.toFloat()/h),contentScale=ContentScale.FillBounds)
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())){
                    if(recipe.color.portrait?.nativeTexture==true)
                        Text("此处仅预览塑形。应用后在编辑器查看组合预览，原尺度磨皮在原图尺寸导出时执行。")
                    else if(!standalone)Text("此处仅预览塑形。应用后请在编辑器查看含精修、底色、摄影 LUT、肤色保护或蒙版的组合效果并导出。")
                    Text(status)
                    if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
                    if(active && current==null && error.isEmpty())Text("正在更新预览…")
                    if(current!=null && current.mesh.scale<.999f)Text("已限制形变量，避免网格翻折")
                    if(faces.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            faces.indices.forEach{i->FilterChip(edit.face==i,{
                                others=stored.toMap()
                                edit=(stored[i]?:Reshape24.Edit(face=i)).copy(waist=edit.waist,taper=edit.taper)
                            },{Text("人物 "+(i+1))},enabled=canEdit)}
                        }
                        Slider24("瘦脸",edit.slim,canEdit){edit=edit.copy(slim=it)}
                        Slider24("大眼",edit.eyes,canEdit){edit=edit.copy(eyes=it)}
                        Slider24("鼻翼收窄",edit.nose,canEdit){edit=edit.copy(nose=it)}
                        Slider24("嘴型收窄",edit.mouth,canEdit){edit=edit.copy(mouth=it)}
                        Slider24("下巴缩短",edit.chin,canEdit){edit=edit.copy(chin=it)}
                    }
                    Text("点选躯干中心，按人物轮廓调整宽度。请检查背景及手臂是否变形。",style=MaterialTheme.typography.bodySmall)
                    Slider24("局部收窄",edit.waist,canEdit && body!=null){edit=edit.copy(waist=it)}
                    Slider24("上窄下宽",edit.taper,canEdit && body!=null){edit=edit.copy(taper=it)}
                    OutlinedButton({edit=Reshape24.Edit();others=emptyMap();body=null;original=false;revealMask=false},enabled=canEdit){Text("全部重置")}
                }
            }
        }
    }
}

@Composable
private fun Slider24(label:String,value:Int,enabled:Boolean,onChange:(Int)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Text(label+" "+value,Modifier.width(108.dp))
        Slider(value.toFloat(),{onChange(it.roundToInt())},enabled=enabled,valueRange=-100f..100f)
    }
}

