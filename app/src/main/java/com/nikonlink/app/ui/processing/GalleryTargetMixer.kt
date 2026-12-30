package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlin.math.*

internal enum class TargetMixerAxis(val label:String){HUE("色相"),CHROMA("饱和度"),LIGHT("明亮度")}

/** LightCraft 265248c colorops.band_weights/cmd/color.targeted and egui targeted_drag, MIT. */
internal object TargetMixer {
    private fun lab(code:Int):BasicTone.Lab {
        fun linear(b:Int):Double {val v=b/255.0;return if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4)}
        return BasicTone.Rgb(linear(code ushr 16 and 255),linear(code ushr 8 and 255),linear(code and 255)).lab()
    }
    private fun wrap(x:Double)=((x%360)+360)%360
    private fun hue(l:BasicTone.Lab)=wrap(atan2(l.b,l.a)*180/PI)
    private val centers=DoubleArray(8){i ->
        val h=MixerColor.entries[i].hsv/60.0;val step=h.toInt();val f=h-step
        val triple=when(step){
            0 -> doubleArrayOf(1.0,f,0.0); 1 -> doubleArrayOf(1-f,1.0,0.0)
            2 -> doubleArrayOf(0.0,1.0,f); 3 -> doubleArrayOf(0.0,1-f,1.0)
            4 -> doubleArrayOf(f,0.0,1.0); else -> doubleArrayOf(1.0,0.0,1-f)
        }
        hue(lab(triple.fold(0){a,b->(a shl 8) or (b*255).roundToInt()}))
    }
    fun weights(color:Int):DoubleArray? {
        if((color ushr 24)<128)return null
        val l=lab(color)
        if(hypot(l.a,l.b)<.005)return null
        val h=hue(l)
        val w=DoubleArray(8)
        for(i in 0..7){
            val span=wrap(centers[(i+1)%8]-centers[i])
            val at=wrap(h-centers[i])
            if(at<=span&&span>0){
                val s=.5-.5*cos(at/span*PI)
                w[i]=1-s;w[(i+1)%8]=s;break
            }
        }
        val top=w.maxOrNull()?.coerceAtLeast(1e-6)?:1.0
        for(i in 0..7){w[i]/=top;if(w[i]<.05)w[i]=0.0}
        return w
    }
    fun edit(src:DevelopColor,axis:TargetMixerAxis,w:DoubleArray,delta:Float):DevelopColor =
        src.copy(mixer=src.mixer.mapIndexed { i,m ->
            fun add(a:Float) = (a+w[i]*delta).toFloat().coerceIn(-100f,100f)
            when(axis){
                TargetMixerAxis.HUE->m.copy(hue=add(m.hue))
                TargetMixerAxis.CHROMA->m.copy(chroma=add(m.chroma))
                TargetMixerAxis.LIGHT->m.copy(light=add(m.light))
            }
        })
}

/** Only attached in explicitly enabled target mode; normal drag/zoom/pan widgets are untouched. */
@Composable internal fun GalleryTargetMixerPicture(
    image:Bitmap,guide:Bitmap,axis:TargetMixerAxis,
    apply:(DoubleArray,Float)->Unit,finish:(Boolean)->Unit,empty:()->Unit,
){
    val update by rememberUpdatedState(apply)
    val end by rememberUpdatedState(finish)
    val invalid by rememberUpdatedState(empty)
    var dot by remember { mutableStateOf<Offset?>(null) }
    val ratio=image.width.toFloat()/image.height
    val drawImage=remember(image){image.asImageBitmap()}
    Box(Modifier.fillMaxSize().pointerInput(guide,axis,ratio) {
        awaitEachGesture {
            val d=awaitFirstDown(requireUnconsumed=false)
            val w=min(size.width.toFloat(),size.height*ratio);val h=w/ratio
            val left=(size.width-w)*.5f;val top=(size.height-h)*.5f
            if(w<=0||h<=0||d.position.x !in left..left+w||d.position.y !in top..top+h)return@awaitEachGesture
            val x=((d.position.x-left)/w*(guide.width-1)).roundToInt().coerceIn(0,guide.width-1)
            val y=((d.position.y-top)/h*(guide.height-1)).roundToInt().coerceIn(0,guide.height-1)
            if(guide.isRecycled)return@awaitEachGesture
            val weights=TargetMixer.weights(guide.getPixel(x,y))?:run{invalid();return@awaitEachGesture}
            val start=d.position
            var accepted=false
            dot=start
            d.consume()
            try {
                while(true){
                    val event=awaitPointerEvent()
                    if(event.changes.any{it.id!=d.id&&it.pressed})break
                    val p=event.changes.firstOrNull{it.id==d.id}?:break
                    if(p.isConsumed)break
                    val v=((start.y-p.position.y)/density*.5f).toInt().toFloat()
                    p.consume()
                    if(!p.pressed){if(v!=0f)update(weights,v);accepted=true;break}
                    update(weights,v)
                }
            }finally{dot=null;end(accepted)}
        }
    }) {
        Image(drawImage,"在照片上拖动调色",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        Canvas(Modifier.fillMaxSize()){dot?.let{drawCircle(Color.Black,7.dp.toPx(),it);drawCircle(Color.Cyan,4.dp.toPx(),it)}}
    }
}

