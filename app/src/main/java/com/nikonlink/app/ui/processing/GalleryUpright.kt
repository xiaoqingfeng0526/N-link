package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.PerspectiveGuide
import kotlin.math.*

@Composable
internal fun GalleryUprightPicture(image:Bitmap,lines:List<PerspectiveGuide>,selected:Int,
    onChange:(List<PerspectiveGuide>,Int)->Unit, modifier:Modifier) {
    val bitmap=remember(image){image.asImageBitmap()}
    val latest by rememberUpdatedState(lines)
    val write by rememberUpdatedState(onChange)
    val active=Color(0xfff9d275)
    var scale by remember(image){mutableFloatStateOf(1f)}
    var pan by remember(image){mutableStateOf(Offset.Zero)}
    fun base(w:Float,h:Float):Rect {
        val ratio=min(w/bitmap.width,h/bitmap.height)
        val dw=bitmap.width*ratio;val dh=bitmap.height*ratio
        return Rect(Offset((w-dw)*.5f,(h-dh)*.5f),Size(dw,dh))
    }
    fun fit(w:Float,h:Float):Rect {
        val r=base(w,h);val ww=r.width*scale;val hh=r.height*scale
        return Rect(Offset(r.center.x+pan.x*r.width-ww*.5f,r.center.y+pan.y*r.height-hh*.5f),Size(ww,hh))
    }
    fun pt(frame:Rect,x:Float,y:Float)=Offset(frame.left+frame.width*x,frame.top+frame.height*y)
    fun xy(frame:Rect,at:Offset)=Offset(((at.x-frame.left)/frame.width).coerceIn(0f,1f),
        ((at.y-frame.top)/frame.height).coerceIn(0f,1f))
    fun distance(p:Offset,a:Offset,b:Offset):Float {
        val v=b-a;val w=p-a
        val t=((v.x*w.x+v.y*w.y)/v.getDistanceSquared().coerceAtLeast(1e-4f)).coerceIn(0f,1f)
        return (p-(a+v*t)).getDistance()
    }
    fun nearer(frame:Rect,at:Offset,ls:List<PerspectiveGuide>,r:Float):Pair<Int,Int> {
        val ends=ls.flatMapIndexed {i,g->listOf(Triple(i,0,(at-pt(frame,g.x1,g.y1)).getDistance()),
            Triple(i,1,(at-pt(frame,g.x2,g.y2)).getDistance()))}
        val e=ends.minByOrNull{it.third}
        if(e!=null&&e.third<r)return e.first to e.second
        val d=ls.mapIndexed{i,g->i to distance(at,pt(frame,g.x1,g.y1),pt(frame,g.x2,g.y2))}.minByOrNull{it.second}
        return if(d!=null&&d.second<r*.85f) d.first to 2 else -1 to -1
    }
    Canvas(modifier.clipToBounds().semantics { contentDescription="透视引导线，在照片上拖动添加或移动端点" }
        .pointerInput(bitmap) {
            var lastTap=Long.MIN_VALUE
            var lastAt=Offset.Unspecified
            awaitEachGesture {
                val first=awaitFirstDown(requireUnconsumed=false)
                var zooming=false;var dragging=false;var completed=false
                val before=latest
                val base=base(size.width.toFloat(),size.height.toFloat())
                if(base.width<1f||base.height<1f)return@awaitEachGesture
                val frame=fit(size.width.toFloat(),size.height.toFloat())
                val inside=first.position in frame
                val init=xy(frame,first.position)
                var last=first.position
                val hit=if(inside)nearer(frame,first.position,before,23.dp.toPx())else -1 to -1
                val index=if(inside&&hit.first<0&&before.size<4)before.size else hit.first
                try{
                    while(true){
                        val event=awaitPointerEvent()
                        val current=event.changes.filter{it.pressed}
                        if(current.size>=2){
                            if(dragging&&!zooming)write(before,-1)
                            zooming=true
                            val step=event.calculateZoom()
                            val shift=event.calculatePan()
                            val centroid=event.calculateCentroid(useCurrent=false)
                            if(step.isFinite()&&centroid.isSpecified){
                                val z=(scale*step).coerceIn(1f,6f)
                                val px=Offset(pan.x*base.width,pan.y*base.height)
                                val next=(px+base.center-centroid)*(z/scale)+centroid+shift-base.center
                                val limit=(z-1f)*.5f
                                pan=Offset((next.x/base.width).coerceIn(-limit,limit),(next.y/base.height).coerceIn(-limit,limit))
                                scale=z
                            }
                            current.forEach{it.consume()}
                        } else if(!zooming){
                            val lead=event.changes.firstOrNull{it.id==first.id}
                            if(lead!=null){
                                last=lead.position
                                if(lead.pressed&&inside&&index>=0&&
                                    (dragging||(last-first.position).getDistance()>8.dp.toPx())) {
                                    dragging=true;lead.consume()
                                    val q=xy(frame,last)
                                    if(index==before.size)write(before+PerspectiveGuide(init.x,init.y,q.x,q.y),index)
                                    else{
                                        val g=before[index]
                                        val next=when(hit.second){
                                            0 -> g.copy(x1=q.x,y1=q.y)
                                            1 -> g.copy(x2=q.x,y2=q.y)
                                            else->{
                                                val x=(q.x-init.x).coerceIn(-min(g.x1,g.x2),1-max(g.x1,g.x2))
                                                val y=(q.y-init.y).coerceIn(-min(g.y1,g.y2),1-max(g.y1,g.y2))
                                                PerspectiveGuide((g.x1+x).coerceIn(0f,1f),(g.y1+y).coerceIn(0f,1f),
                                                    (g.x2+x).coerceIn(0f,1f),(g.y2+y).coerceIn(0f,1f))
                                            }
                                        }
                                        write(before.toMutableList().also{it[index]=next},index)
                                    }
                                }
                            }
                        }
                        if(current.isEmpty()){
                            if(!zooming){
                                if(dragging&&index==before.size&&
                                    (last-first.position).getDistance()<12.dp.toPx())write(before,-1)
                                else if(!dragging && inside){
                                    val now=event.changes.firstOrNull()?.uptimeMillis?:0L
                                    if(lastAt.isSpecified&&now-lastTap in 0..280&&
                                        (lastAt-first.position).getDistance()<24.dp.toPx()){
                                        scale=1f;pan=Offset.Zero;lastTap=Long.MIN_VALUE;lastAt=Offset.Unspecified
                                    }else{
                                        lastTap=now;lastAt=first.position
                                        write(before,hit.first)
                                    }
                                }
                            }
                            completed=true
                            break
                        }
                    }
                }finally{if(!completed&&dragging)write(before,-1)}
            }
        }) {
        val frame=fit(size.width,size.height)
        if(frame.width<1f||frame.height<1f)return@Canvas
        drawImage(bitmap,dstOffset=IntOffset(frame.left.roundToInt(),frame.top.roundToInt()),
            dstSize=IntSize(frame.width.roundToInt(),frame.height.roundToInt()))
        lines.forEachIndexed { i,g->
            val a=pt(frame,g.x1,g.y1);val b=pt(frame,g.x2,g.y2)
            val c=if(i==selected)active else Color.White
            drawLine(Color.Black,a,b,4.dp.toPx());drawLine(c,a,b,2.dp.toPx())
            for(p in listOf(a,b)){drawCircle(Color.Black,5.dp.toPx(),p);drawCircle(c,3.5.dp.toPx(),p)}
        }
    }
}
