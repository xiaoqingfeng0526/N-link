package com.nikonlink.app.ui.processing

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import com.nikonlink.app.camera.gallery.studio.finish.PortraitLayer
import kotlin.math.abs
import kotlin.math.roundToInt

/** One owner per source + layer. A cancelled pointer must not call edit. */
internal class MinFaceDrag208(private val saved:Int) {
    var draft:Int? by mutableStateOf(null)
        private set
    private var disposed=false
    fun move(value:Int,preview:(Int?)->Unit) {
        if(disposed || value !in 0..30 || value==draft)return
        draft=value
        preview(value)
    }
    fun finish(commit:Boolean,preview:(Int?)->Unit):Int? {
        val v=draft?:return null
        draft=null
        preview(null)
        return v.takeIf{commit && !disposed && v!=saved}
    }
    fun close(preview:(Int?)->Unit){
        disposed=true
        finish(false,preview)
    }
    companion object {
        fun percent(x:Float,width:Int,rtl:Boolean):Int {
            require(x.isFinite() && width>0)
            val pos=x.coerceIn(0f,width.toFloat())
            val tick=(30f*pos/width).roundToInt()
            return if(rtl)30-tick else tick
        }
    }
}

@Composable
internal fun MinFaceControl208(source:String?, layer:PortraitLayer, enabled:Boolean,
    minFacePreview208:(Int?)->Unit, onCommit:(PortraitLayer)->Unit) {
    val value=layer.minFacePercent
    val drag=remember(source,layer,enabled){MinFaceDrag208(value)}
    val show by rememberUpdatedState(minFacePreview208)
    val commit by rememberUpdatedState(onCommit)
    DisposableEffect(drag){onDispose{drag.close(show)}}
    val current=drag.draft?:value
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    val text=if(current==0)"无额外限制" else "$current%"
    Text("最小美颜人脸 · $text")
    Box(Modifier.fillMaxWidth()){
        // The system slider handles keyboard and accessibility actions, each a complete edit.
        Slider(current.toFloat(),{v->
            if(enabled && drag.draft==null && v.isFinite()){
                drag.move(v.roundToInt(),show)
                drag.finish(true,show)?.let{commit(layer.copy(minFacePercent=it))}
            }
        },enabled=enabled,valueRange=0f..30f,steps=29,
            modifier=Modifier.fillMaxWidth().semantics{
                contentDescription="最小美颜人脸"
                stateDescription=text
            })
        // Only an actual pointer release is a commit. Parent scrolling, a second finger,
        // ACTION_CANCEL, configuration changes and disposal dismiss the guide without editing.
        if(enabled) Box(Modifier.matchParentSize().pointerInput(drag,rtl){
            awaitEachGesture {
                val down=awaitFirstDown()
                val w=size.width
                if(w<=0 || !down.position.x.isFinite())return@awaitEachGesture
                var horizontal=false
                var released=false
                try{
                    drag.move(MinFaceDrag208.percent(down.position.x,w,rtl),show)
                    while(true){
                        val event=awaitPointerEvent()
                        val p=event.changes.singleOrNull()?:break
                        if(p.id!=down.id || p.isConsumed || !p.position.x.isFinite())break
                        val dx=abs(p.position.x-down.position.x)
                        val dy=abs(p.position.y-down.position.y)
                        if(!horizontal && dy>viewConfiguration.touchSlop && dy>dx)break
                        if(dx>viewConfiguration.touchSlop)horizontal=true
                        if(!p.pressed){
                            if(event.type==PointerEventType.Release){
                                drag.move(MinFaceDrag208.percent(p.position.x,w,rtl),show)
                                p.consume()
                                released=true
                            }
                            break
                        }
                        if(horizontal){
                            p.consume()
                            drag.move(MinFaceDrag208.percent(p.position.x,w,rtl),show)
                        }
                    }
                }finally{
                    drag.finish(released,show)?.let{commit(layer.copy(minFacePercent=it))}
                }
            }
        })
    }
    Text("按人脸短边占照片短边的比例计算。自动出片会逐人跳过小于该比例的脸。")
}
