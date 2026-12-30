package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlin.math.min
import kotlin.math.roundToInt

@Composable internal fun GalleryOptics(calibration:OpticsCalibration?,local:PhotoLocal,commit:(PhotoLocal,String?)->Unit) {
    Text("镜头校正",style=MaterialTheme.typography.titleSmall)
    if(calibration==null) {
        Text("此原片未识别到匹配的机身、镜头及焦距校准。")
        return
    }
    Text(calibration.label,style=MaterialTheme.typography.labelMedium)
    val unlocked=!local.painted
    if(!unlocked)Text("局部编辑使用当前校正坐标。移除蒙版和修复后可更改镜头校正。")
    if(calibration.distortion!=null) LocalSlider("镜头畸变",local.optics.distortion,0f..100f,unlocked) {
        commit(local.copy(optics=local.optics.copy(distortion=it)),"optics.distortion")
    }
    if(calibration.chromatic!=null)FilterChip(local.optics.chromatic,{
        commit(local.copy(optics=local.optics.copy(chromatic=!local.optics.chromatic)),"optics.chromatic")
    },{Text("校正横向色差")},enabled=unlocked)
    if(calibration.vignette!=null)LocalSlider("镜头暗角",local.optics.vignette,0f..100f,unlocked) {
        commit(local.copy(optics=local.optics.copy(vignette=it)),"optics.vignette")
    } else Text("缺少适用光圈校准，镜头暗角不可调。")
    TextButton({commit(local.copy(optics=OpticsChoice()),"optics.reset")},enabled=unlocked&&!local.optics.neutral) {Text("复位镜头校正")}
}

@Composable internal fun GalleryLocalMaskTools(local:PhotoLocal,index:Int,select:(Int)->Unit,
    radius:Float,onRadius:(Float)->Unit,erase:Boolean,onErase:(Boolean)->Unit,commit:(PhotoLocal,String?)->Unit,
    subjectRunning:Boolean,subjectReady:Boolean,onSubject:()->Unit,onBackground:()->Unit,onPerson:()->Unit,onSky:()->Unit,onObject:()->Unit,onCancelSubject:()->Unit,
    showRange:Boolean,setShowRange:(Boolean)->Unit,rasterBrush:Boolean,setRasterBrush:(Boolean)->Unit) {
    Text("局部蒙版",style=MaterialTheme.typography.titleSmall)
    if(subjectRunning) {
        TextButton(onCancelSubject){Text("取消蒙版识别")}
    } else Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        TextButton(onSubject,enabled=subjectReady&&local.masks.size<12){Text("AI 主体蒙版 · 本机")}
        TextButton(onBackground,enabled=subjectReady&&local.masks.size<12){Text("AI 背景蒙版 · 本机")}
        TextButton(onPerson,enabled=subjectReady&&local.masks.size<12){Text("AI 人物蒙版")}
        TextButton(onSky,enabled=subjectReady&&local.masks.size<12){Text("AI 天空蒙版")}
        TextButton(onObject,enabled=subjectReady&&local.masks.size<12){Text("AI 点选物体")}
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf(LocalMaskKind.BRUSH to "画笔",LocalMaskKind.LINEAR to "线性渐变",LocalMaskKind.RADIAL to "径向渐变",
            LocalMaskKind.LUMINANCE to "亮度范围",LocalMaskKind.COLOR to "颜色范围").forEach { (kind,label) ->
            AssistChip({
                val next=local.masks+LocalMask(kind)
                commit(local.copy(masks=next),null);select(next.lastIndex)
            },{Text(label)},enabled=local.masks.size<12)
        }
    }
    if(local.masks.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        local.masks.forEachIndexed { i,m ->
            FilterChip(index==i,{select(i)},{Text((i+1).toString()+" · "+when(m.kind) {
                LocalMaskKind.BRUSH->"画笔";LocalMaskKind.LINEAR->"线性";LocalMaskKind.RADIAL->"径向";LocalMaskKind.LUMINANCE->"亮度";LocalMaskKind.COLOR->"颜色";LocalMaskKind.SUBJECT->"AI 主体";LocalMaskKind.BACKGROUND->"AI 背景";LocalMaskKind.PERSON->"AI 人物";LocalMaskKind.SKY->"AI 天空";LocalMaskKind.OBJECT->"AI 物体"
            })})
        }
    }
    val m=local.masks.getOrNull(index)?:return
    fun update(next:LocalMask,group:String?) {commit(local.copy(masks=local.masks.mapIndexed{i,x->if(i==index)next else x}),group)}
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(showRange,{setShowRange(!showRange)},{Text("显示范围")})
        FilterChip(m.enabled,{update(m.copy(enabled=!m.enabled),"mask.enabled")},{Text("启用蒙版")})
        if(m.raster!=null)FilterChip(rasterBrush,{setRasterBrush(!rasterBrush)},{Text("修整边缘")})
    }
    if(m.kind==LocalMaskKind.BRUSH||m.raster!=null&&rasterBrush) {
        Text("在照片上绘制；画笔限制 64 笔。")
        FilterChip(erase,{onErase(!erase)},{Text("擦除画笔")})
        LocalSlider("画笔大小",radius*100f,.5f..20f){onRadius(it/100f)}
    }else if(m.kind==LocalMaskKind.LUMINANCE) {
        LocalSlider("亮度下限",m.low,0f..100f){update(m.copy(low=it.coerceAtMost(m.high)),"mask.low")}
        LocalSlider("亮度上限",m.high,0f..100f){update(m.copy(high=it.coerceAtLeast(m.low)),"mask.high")}
        LocalSlider("范围过渡",m.falloff,0f..100f){update(m.copy(falloff=it),"mask.falloff")}
    }else if(m.kind==LocalMaskKind.COLOR) {
        Text("点击照片选取相连的颜色。容差变更后点照片重新取样。")
        LocalSlider("颜色容差",m.tolerance,1f..70f){update(m.copy(tolerance=it),"mask.color.tolerance")}
    }else if(m.kind==LocalMaskKind.SUBJECT||m.kind==LocalMaskKind.BACKGROUND)
        Text(if(m.kind==LocalMaskKind.BACKGROUND)"选中主体之外的区域。加入自动出片后逐张识别，不复制修边笔迹。" else "在本机识别主体。加入自动出片后逐张识别，不复制修边笔迹。")
    else if(m.kind==LocalMaskKind.PERSON||m.kind==LocalMaskKind.SKY||m.kind==LocalMaskKind.OBJECT) Text("离线模型生成，可用修整画笔调整边缘。")
    else Text("在照片上拖动以设定范围。")
    LocalSlider("局部曝光",m.exposure,-5f..5f){update(m.copy(exposure=(it*20f).roundToInt()/20f),"mask.ev")}
    LocalSlider("局部暗部",m.shadows,-100f..100f){update(m.copy(shadows=it.roundToInt().toFloat()),"mask.shadows")}
    LocalSlider("局部亮部",m.highlights,-100f..100f){update(m.copy(highlights=it.roundToInt().toFloat()),"mask.highlights")}
    LocalSlider("局部色温",m.temperature,-100f..100f){update(m.copy(temperature=it.roundToInt().toFloat()),"mask.temperature")}
    LocalSlider("局部对比度",m.contrast,-100f..100f){update(m.copy(contrast=it.roundToInt().toFloat()),"mask.contrast")}
    LocalSlider("局部白色阶",m.whites,-100f..100f){update(m.copy(whites=it.roundToInt().toFloat()),"mask.whites")}
    LocalSlider("局部黑色阶",m.blacks,-100f..100f){update(m.copy(blacks=it.roundToInt().toFloat()),"mask.blacks")}
    LocalSlider("局部色调（绿／洋红）",m.tint,-100f..100f){update(m.copy(tint=it.roundToInt().toFloat()),"mask.tint")}
    LocalSlider("局部色相",m.hue,-100f..100f){update(m.copy(hue=it.roundToInt().toFloat()),"mask.hue")}
    LocalSlider("局部饱和度",m.saturation,-100f..100f){update(m.copy(saturation=it.roundToInt().toFloat()),"mask.saturation")}
    LocalSlider("局部纹理",m.texture,-100f..100f){update(m.copy(texture=it.roundToInt().toFloat()),"mask.texture")}
    LocalSlider("局部去朦胧",m.dehaze,-100f..100f){update(m.copy(dehaze=it.roundToInt().toFloat()),"mask.dehaze")}
    LocalSlider("局部明度降噪",m.denoise,0f..100f){update(m.copy(denoise=it.roundToInt().toFloat()),"mask.denoise")}
    LocalSlider("局部清晰度",m.clarity,-100f..100f){update(m.copy(clarity=it.roundToInt().toFloat()),"mask.clarity")}
    LocalSlider("局部锐化",m.sharpness,0f..100f){update(m.copy(sharpness=it.roundToInt().toFloat()),"mask.sharpness")}
    LocalSlider("蒙版不透明度",m.opacity,0f..100f){update(m.copy(opacity=it),"mask.opacity")}
    if(m.kind==LocalMaskKind.BRUSH||m.kind==LocalMaskKind.RADIAL||m.raster!=null)
        LocalSlider("蒙版羽化",m.feather,0f..100f){update(m.copy(feather=it),"mask.feather")}
    FilterChip(m.invert,{update(m.copy(invert=!m.invert),"mask.invert")},{Text("反相")})
    TextButton({
        val next=local.masks.filterIndexed{i,_->i!=index}
        commit(local.copy(masks=next),null);select(min(index,next.lastIndex))
    }) {Text("删除此蒙版")}
}

@Composable internal fun GalleryRepairTools(local:PhotoLocal,kind:LocalRepairKind,setKind:(LocalRepairKind)->Unit,
    radius:Float,onRadius:(Float)->Unit,origin:LocalPoint?,clearOrigin:()->Unit,chosen:Int,select:(Int)->Unit,
    commit:(PhotoLocal,String?)->Unit) {
    Text("手动修复",style=MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(kind==LocalRepairKind.HEAL,{setKind(LocalRepairKind.HEAL)},{Text("修复画笔")})
        FilterChip(kind==LocalRepairKind.CLONE,{setKind(LocalRepairKind.CLONE)},{Text("仿制图章")})
    }
    Text(if(kind==LocalRepairKind.HEAL) "在小污点上轻点或涂绘。非 AI 生成。"
        else if(origin==null) "先点击照片选择来源，再涂绘目的区域。"
        else "已选取来源，涂绘要覆盖的位置。")
    if(origin!=null)TextButton(clearOrigin){Text("重选仿制来源")}
    LocalSlider("修复笔大小",radius*100f,.3f..8f){onRadius(it/100f)}
    if(local.repairs.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        local.repairs.forEachIndexed { i,r ->
            FilterChip(chosen==i,{select(i)},{Text((i+1).toString()+if(r.kind==LocalRepairKind.HEAL)" 修复" else " 仿制")})
        }
    }
    val r=local.repairs.getOrNull(chosen)?:return
    fun update(v:LocalRepair,tag:String) {
        commit(local.copy(repairs=local.repairs.mapIndexed { i,x->if(i==chosen)v else x }),tag)
    }
    LocalSlider("修复强度",r.opacity,0f..100f){update(r.copy(opacity=it),"repair.opacity")}
    LocalSlider("修复羽化",r.feather,0f..100f){update(r.copy(feather=it),"repair.feather")}
    TextButton({
        val next=local.repairs.filterIndexed{i,_->i!=chosen}
        commit(local.copy(repairs=next),null);select(min(chosen,next.lastIndex))
    }){Text("删除此笔修复")}
}

@Composable private fun LocalSlider(name:String,v:Float,range:ClosedFloatingPointRange<Float>,
    enabled:Boolean=true,set:(Float)->Unit) {
    val gesture=LocalStudioGesture.current
    var adjusting by remember { mutableStateOf(false) }
    val finish by rememberUpdatedState {
        if(adjusting){
            adjusting=false
            gesture(false)
        }
    }
    DisposableEffect(Unit){onDispose{finish()}}
    Text(name+"  "+((v*10f).roundToInt()/10f))
    Slider(v.coerceIn(range),onValueChange={
        if(!adjusting){adjusting=true;gesture(true)}
        set(it)
    },onValueChangeFinished=finish,valueRange=range,enabled=enabled,
        modifier=Modifier.fillMaxWidth().semantics {contentDescription=name})
}

@Composable internal fun ObjectMaskTools(count:Int,positive:Boolean,setPositive:(Boolean)->Unit,running:Boolean,
    ready:Boolean,undo:()->Unit,commit:()->Unit,cancel:()->Unit){
    Text("点选物体",style=MaterialTheme.typography.titleSmall)
    Text("先在照片上加点选中物体，再用减点排除不需要的区域。")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        FilterChip(positive,{setPositive(true)},{Text("加点")},enabled=!running)
        FilterChip(!positive,{setPositive(false)},{Text("减点")},enabled=!running&&count>0)
        TextButton(undo,enabled=!running&&count>0){Text("撤销点选")}
    }
    Row {
        TextButton(cancel){Text("取消点选")}
        TextButton(commit,enabled=ready&&!running){Text("确认物体蒙版")}
    }
}

/** Fits the *uncropped rectified* preview. A pointer outside this image must not write a point. */
@Composable internal fun GalleryLocalPicture(bitmap:Bitmap,interaction:Boolean,origin:LocalPoint?,
    photoDescription:String, onGesture:(List<LocalPoint>)->Unit, modifier:Modifier=Modifier,
    coverage:Bitmap?=null,markers:List<LocalObjectSelection.Prompt> = emptyList(),liveImage:StudioImage?=null) {
    val latest by rememberUpdatedState(onGesture)
    val image=remember(bitmap){bitmap.asImageBitmap()}
    var stroke by remember { mutableStateOf<List<LocalPoint>>(emptyList()) }
    val aspect=bitmap.width.toFloat()/bitmap.height
    val touch=if(!interaction)Modifier else Modifier.pointerInput(aspect) {
        awaitEachGesture {
            val first=awaitFirstDown(requireUnconsumed=false)
            val iw=min(size.width.toFloat(),size.height*aspect); val ih=iw/aspect
            val left=(size.width-iw)*.5f; val top=(size.height-ih)*.5f
            fun contains(p:Offset)=p.x in left..left+iw && p.y in top..top+ih
            fun point(p:Offset)=LocalPoint(((p.x-left)/iw).coerceIn(0f,1f),((p.y-top)/ih).coerceIn(0f,1f))
            if(iw<=0f||ih<=0f||!contains(first.position))return@awaitEachGesture
            first.consume()
            val path=mutableListOf(point(first.position));stroke=path.toList()
            while(true) {
                val event=awaitPointerEvent()
                val p=event.changes.firstOrNull{it.id==first.id}?:break
                if(p.isConsumed)break
                if(!p.pressed){p.consume(); latest(path.toList());break}
                val prev=path.last()
                val next=point(p.position)
                if(path.size<256 && (kotlin.math.abs(prev.x-next.x)+kotlin.math.abs(prev.y-next.y)>.002f)) {
                    path+=next;stroke=path.toList()
                }
                p.consume()
            }
            stroke=emptyList()
        }
    }
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center) {
        Image(image,photoDescription,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        if(liveImage?.live==true&&liveImage.input!=null){
            // Fit the TextureView to the same rect used for strokes, CPU reference
            // and overlays; never let native view interop own the painting gesture.
            val iw=minOf(maxWidth,maxHeight*aspect);val ih=iw/aspect
            if(iw.value.isFinite()&&ih.value.isFinite()&&iw.value>0f&&ih.value>0f){
                val opacity=if(liveImage.liveVisible)1f else if(!liveImage.livePrimed&&liveImage.lastLatch>0L)0f else .004f
                key(liveImage){ LiveColorView(liveImage,Modifier.size(iw,ih).graphicsLayer{alpha=opacity}) }
            }
        }
        coverage?.let{Image(remember(it){it.asImageBitmap()},null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)}
        Canvas(Modifier.fillMaxSize()) {
            val iw=min(size.width,size.height*aspect);val ih=iw/aspect
            fun at(p:LocalPoint)=Offset((size.width-iw)*.5f+p.x*iw,(size.height-ih)*.5f+p.y*ih)
            for(i in 1 until stroke.size)drawLine(Color.Cyan.copy(alpha=.6f),at(stroke[i-1]),at(stroke[i]),3.dp.toPx())
            origin?.let{drawCircle(Color.Cyan,5.dp.toPx(),at(it))}
            for(m in markers) {
                val p=at(m.point)
                val color=if(m.add)Color.Cyan else Color(0xFFFF905F)
                drawCircle(Color.Black,6.dp.toPx(),p)
                drawCircle(color,4.dp.toPx(),p)
            }
        }
        // A separate, transparent touch layer is above the native TextureView.
        Spacer(Modifier.fillMaxSize().then(touch))
    }
}