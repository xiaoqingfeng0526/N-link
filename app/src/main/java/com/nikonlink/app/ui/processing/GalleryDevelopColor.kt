package com.nikonlink.app.ui.processing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.util.Locale
import kotlin.math.*

@Composable
internal fun GalleryColorLinks(settings: DevelopColor, save: (DevelopColor, String?) -> Unit,
                               open: (GalleryPage) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ open(GalleryPage.MIXER) }) { Text("色彩混合") }
        TextButton({ open(GalleryPage.GRADE) }) { Text("颜色分级") }
        FilterChip(settings.monochrome,{ save(settings.copy(monochrome = !settings.monochrome),"develop.mono") },
            label = { Text("黑白") })
    }
}

@Composable
internal fun GalleryColorMixer(ui: EditorUi, settings: DevelopColor, save: (DevelopColor, String?) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(MixerColor.RED) }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        MixerColor.entries.forEach { c -> FilterChip(selected==c,{selected=c},label={Text(c.label)}) }
    }
    val value=settings.mixer[selected.ordinal]
    fun apply(v:DevelopHsl,c:String) = save(settings.with(selected,v),"mixer."+selected.name+"."+c)
    GalleryScale(ui,"色相",value.hue) { apply(value.copy(hue=it),"hue") }
    GalleryScale(ui,"饱和度",value.chroma) { apply(value.copy(chroma=it),"chroma") }
    GalleryScale(ui,"明亮度",value.light) { apply(value.copy(light=it),"light") }
    TextButton({ apply(DevelopHsl(),"reset") }, enabled = value != DevelopHsl()) { Text("复位当前颜色") }
}

@Composable
internal fun GalleryColorGrade(ui: EditorUi, settings: DevelopColor, save: (DevelopColor, String?) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(DevelopZone.MIDTONES) }
    val grading=settings.grading
    val wheel=grading[selected]
    fun apply(g:DevelopGrading,c:String) = save(settings.copy(grading=g),"grade."+selected.name+"."+c)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        DevelopZone.entries.forEach { z -> FilterChip(selected==z,{selected=z},label={Text(z.label)}) }
    }
    val update=(rememberUpdatedState<(DevelopWheel)->Unit> { apply(grading.with(selected,it.copy(luminance=wheel.luminance)),"wheel") })
    val live by rememberUpdatedState(wheel)
    val gesture = LocalStudioGesture.current
    val notify = rememberUpdatedState(gesture)
    val centerHue=MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxWidth().height(104.dp).semantics { contentDescription = "颜色分级色轮" }
        .pointerInput(selected) {
            var dragging=false
            fun send(point:Offset) {
                val relative=point-Offset(size.width/2f,size.height/2f)
                val radius=(min(size.width,size.height)/2f).coerceAtLeast(1f)
                val hue=((atan2(-relative.y,relative.x)*180f/PI.toFloat()+360f)%360f)
                update.value(DevelopWheel(hue, (hypot(relative.x,relative.y)/radius*100f).coerceIn(0f,100f)))
            }
            try {
                detectDragGestures(
                    onDragStart = { dragging=true; notify.value(true); send(it) },
                    onDragEnd = { dragging=false; notify.value(false) },
                    onDragCancel = { dragging=false; notify.value(false) },
                ) { c,_ -> c.consume(); send(c.position) }
            } finally { if (dragging) notify.value(false) }
        }
        .pointerInput(selected) {
            detectTapGestures { point ->
                val relative=point-Offset(size.width/2f,size.height/2f)
                val radius=(min(size.width,size.height)/2f).coerceAtLeast(1f)
                val hue=((atan2(-relative.y,relative.x)*180f/PI.toFloat()+360f)%360f)
                update.value(DevelopWheel(hue,(hypot(relative.x,relative.y)/radius*100f).coerceIn(0f,100f)))
            }
        }) {
        val r=size.minDimension*.48f
        drawCircle(Brush.sweepGradient((0..12).map { Color.hsv(((360-it*30)%360).toFloat(),1f,.9f) },center),r,center)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFE6E6E6),Color(0x00E6E6E6)),center,r),r,center)
        val angle=live.hue.toDouble()*PI/180.0
        val marker=center+Offset(cos(angle).toFloat(),-sin(angle).toFloat())*(r*live.strength/100)
        drawCircle(Color.Black,6.dp.toPx(),marker)
        drawCircle(centerHue,4.dp.toPx(),marker)
    }
    GalleryScale(ui,"色相角",wheel.hue,0f..360f) { apply(grading.with(selected,wheel.copy(hue=it)),"hue") }
    GalleryScale(ui,"分级强度",wheel.strength,0f..100f) { apply(grading.with(selected,wheel.copy(strength=it)),"strength") }
    GalleryScale(ui,"分级明亮度",wheel.luminance) { apply(grading.with(selected,wheel.copy(luminance=it)),"luminance") }
    GalleryScale(ui,"混合",grading.blending ?: 50f,0f..100f) { apply(grading.copy(blending=it),"blending") }
    GalleryScale(ui,"平衡",grading.balance) { apply(grading.copy(balance=it),"balance") }
    TextButton({apply(grading.with(selected,DevelopGrading()[selected]),"reset-wheel")},
        enabled=wheel!=DevelopGrading()[selected]) { Text("复位当前色轮") }
    TextButton({ apply(DevelopGrading(),"reset") },enabled = grading != DevelopGrading()) { Text("复位分级") }
}

@Composable
internal fun GalleryToneCurve(settings: DevelopColor, save: (DevelopColor,String?) -> Unit) {
    var channel by rememberSaveable { mutableStateOf(CurveChannel.RGB) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var numeric by rememberSaveable { mutableStateOf(false) }
    val curve=settings.curves
    val points=curve[channel]
    val evaluated=remember(points,curve.smooth) { LumenCurve(points,curve.smooth) }
    val current by rememberUpdatedState(points)
    val gesture by rememberUpdatedState(LocalStudioGesture.current)
    fun apply(p:List<CurvePoint>,name:String?=null) =
        save(settings.copy(curves=curve.with(channel,p)),name?.let { "curve."+channel.name+"."+it })
    val write by rememberUpdatedState<(List<CurvePoint>)->Unit> { apply(it) }
    fun setPoint(a:List<CurvePoint>,idx:Int,x:Float,y:Float):List<CurvePoint> {
        if (idx !in a.indices) return a
        val px=if (idx==0 || idx==a.lastIndex) a[idx].x else {
            val margin=min(.002f,(a[idx+1].x-a[idx-1].x)*.25f)
            x.coerceIn(a[idx-1].x+margin,a[idx+1].x-margin)
        }
        return a.toMutableList().also { it[idx]=CurvePoint(px,y.coerceIn(0f,1f)) }
    }
    if (numeric) {
        val p=points[selected.coerceIn(points.indices)]
        val unit=Locale.ROOT
        var x by remember(p) { mutableStateOf(String.format(unit,"%.3f",p.x)) }
        var y by remember(p) { mutableStateOf(String.format(unit,"%.3f",p.y)) }
        fun parse(s:String)=s.replace(',','.').toFloatOrNull()?.takeIf { it in 0f..1f }
        AlertDialog(onDismissRequest = { numeric=false }, title={ Text("曲线控制点 · 0–1") }, text={
            Column {
                OutlinedTextField(x,{x=it},label={Text("输入值")},singleLine=true,
                    enabled = selected>0 && selected<points.lastIndex,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                OutlinedTextField(y,{y=it},label={Text("输出值")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            }
        }, confirmButton = { TextButton({
            val xx=parse(x); val yy=parse(y)
            if(xx!=null && yy!=null) { apply(setPoint(points,selected,xx,yy),"numeric"); numeric=false }
        },enabled=parse(x)!=null && parse(y)!=null) { Text("确定") } },
            dismissButton = { TextButton({numeric=false}) {Text("取消")} })
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        CurveChannel.entries.forEach { c -> FilterChip(channel==c,{channel=c;selected=0},label={Text(c.text)}) }
    }
    val ink=when(channel) {
        CurveChannel.RGB -> MaterialTheme.colorScheme.onSurface
        CurveChannel.RED -> Color(0xFFEF777B); CurveChannel.GREEN -> Color(0xFF85CD78); CurveChannel.BLUE -> Color(0xFF6B9FF6)
    }
    Canvas(Modifier.fillMaxWidth().height(151.dp).semantics { contentDescription="曲线图：点按添加，拖动调整" }
        .pointerInput(channel) {
            try {
                detectDragGestures(
                    onDragStart = { start ->
                        val a=current
                        selected=a.indices.minBy { idx ->
                            hypot(a[idx].x-start.x/size.width,a[idx].y-(1-start.y/size.height))
                        }
                        gesture(true)
                    },
                    onDragEnd={gesture(false)},onDragCancel={gesture(false)},
                ) { change,_ ->
                    change.consume()
                    write(setPoint(current,selected,(change.position.x/size.width).coerceIn(0f,1f),
                        (1-change.position.y/size.height).coerceIn(0f,1f)))
                }
            } finally { gesture(false) }
        }
        .pointerInput(channel) {
            detectTapGestures { pt ->
                val a=current
                val xx=(pt.x/size.width).coerceIn(0f,1f)
                val yy=(1-pt.y/size.height).coerceIn(0f,1f)
                selected=a.indices.minBy { abs(a[it].x-xx) }
                if (abs(a[selected].x-xx)>.018f && xx>.002f && xx<.998f && a.size<64) {
                    val new=(a+CurvePoint(xx,yy)).sortedBy { it.x }
                    selected=new.indexOfFirst { it.x==xx }
                    write(new)
                }
            }
        }) {
        for(k in 0..4) {
            val x=size.width*k/4; val y=size.height*k/4
            drawLine(ink.copy(alpha=.19f),Offset(x,0f),Offset(x,size.height))
            drawLine(ink.copy(alpha=.19f),Offset(0f,y),Offset(size.width,y))
        }
        var previous=Offset(0f,(1f-evaluated.value(0.0).toFloat())*size.height)
        for(i in 1..128) {
            val t=i/128.0
            val point=Offset((size.width*t).toFloat(),(1-evaluated.value(t).toFloat())*size.height)
            drawLine(ink,previous,point,1.7.dp.toPx()); previous=point
        }
        points.forEachIndexed { i,p -> drawCircle(ink,(if(i==selected)5 else 3).dp.toPx(),
            Offset(p.x*size.width,(1-p.y)*size.height)) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        FilterChip(curve.smooth,{save(settings.copy(curves=curve.copy(smooth=!curve.smooth)),"curve.interpolate")},
            label={Text(if(curve.smooth)"平滑" else "线性")})
        TextButton({numeric=true}) {Text("控制点数值")}
        TextButton({
            apply(points.filterIndexed { i,_ -> i!=selected },"remove")
            selected=0
        },enabled=selected>0 && selected<points.lastIndex) {Text("删点")}
        TextButton({selected=0;apply(identityCurve,"reset")},enabled=points!=identityCurve) {Text("复位通道")}
    }
}
@Composable
internal fun GalleryDevelopEffects(ui:EditorUi, color:ColorLayer, save:(ColorLayer,String?)->Unit) {
    val fx=color.finishing
    val d=color.detail
    fun detail(v:DevelopDetail,key:String)=save(color.copy(detail=v),key)
    fun finish(v:DevelopFinish,key:String)=save(color.copy(finishing=v),key)
    GalleryScale(ui,"去薄雾",d.dehaze) { detail(d.copy(dehaze=it),"fx.dehaze") }
    GalleryScale(ui,"清晰度",d.clarity) { detail(d.copy(clarity=it),"fx.clarity") }
    GalleryScale(ui,"纹理",d.texture) { detail(d.copy(texture=it),"fx.texture") }
    GalleryScale(ui,"暗角",fx.vignette) { finish(fx.copy(vignette=it),"fx.vignette") }
    GalleryScale(ui,"暗角中点",fx.midpoint,0f..100f) { finish(fx.copy(midpoint=it),"fx.midpoint") }
    GalleryScale(ui,"暗角羽化",fx.feather,0f..100f) { finish(fx.copy(feather=it),"fx.feather") }
    if(fx.vignette<0f) GalleryScale(ui,"暗角高光保护",fx.highlightProtection,0f..100f) {
        finish(fx.copy(highlightProtection=it),"fx.highlightProtection")
    }
    GalleryScale(ui,"颗粒",fx.grain,0f..100f) { finish(fx.copy(grain=it),"fx.grain") }
    GalleryScale(ui,"颗粒大小",fx.grainSize,0f..100f) { finish(fx.copy(grainSize=it),"fx.grainSize") }
    GalleryScale(ui,"辉光",fx.bloom,0f..100f) { finish(fx.copy(bloom=it),"fx.bloom") }
    GalleryScale(ui,"胶片光晕",fx.halation,0f..100f) { finish(fx.copy(halation=it),"fx.halation") }
}

@Composable
internal fun GalleryDevelopDetail(ui:EditorUi,color:ColorLayer,save:(ColorLayer,String?)->Unit) {
    val d=color.detail
    fun edit(v:DevelopDetail,key:String)=save(color.copy(detail=v),key)
    GalleryScale(ui,"锐化",d.sharpness,0f..100f) { edit(d.copy(sharpness=it),"detail.sharpness") }
    GalleryScale(ui,"明度降噪",d.denoise,0f..100f) { edit(d.copy(denoise=it),"detail.luma") }
    GalleryScale(ui,"彩色降噪",d.colorNoise,0f..100f) { edit(d.copy(colorNoise=it),"detail.chroma") }
}
