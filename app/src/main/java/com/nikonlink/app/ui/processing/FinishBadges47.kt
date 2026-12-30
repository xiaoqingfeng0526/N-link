package com.nikonlink.app.ui.processing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

private val signal47=Color(0xff85e2ac)

@Composable
internal fun CaptureBadge47(modifier:Modifier=Modifier) {
    val data by FinishProgress47.state.collectAsStateWithLifecycle()
    if(!data.active)return
    Surface(modifier=modifier,shape=CircleShape,color=Color(0xd5181b1d),contentColor=Color.White) {
        Row(Modifier.padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).background(signal47,CircleShape))
            Text((if(data.running>0)"正在处理" else "正在排队")+
                if(data.total>1)"  "+data.done+"/"+data.total else "",
                style=MaterialTheme.typography.labelMedium,maxLines=1)
        }
    }
}

@Composable
internal fun BatchBar47() {
    val data by FinishProgress47.state.collectAsStateWithLifecycle()
    if((!data.active && data.paused==0) || data.total<=0)return
    val finished=(data.done+data.failed+data.cancelled).coerceIn(0,data.total)
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp)) {
        Text(data.summary,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(4.dp))
        // Stages can restart. Only terminal tickets advance the batch count.
        if(data.total==1 && data.running==1 && data.current?.fraction==null)
            LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress={if(data.total==1 && data.running==1) data.current?.fraction?:0f
            else finished.toFloat()/data.total},modifier=Modifier.fillMaxWidth())
    }
}

@Composable
internal fun ProcessingTile47(source:String, modifier:Modifier) {
    // Avoid recomposing every visible photo on every strip completion.
    val live=remember(source){ FinishProgress47.state.map{it.forSource47(source)}.distinctUntilChanged() }
    val progress by key(source) {
        live.collectAsStateWithLifecycle(initialValue=FinishProgress47.state.value.forSource47(source))
    }
    val task=progress?:return
    val busy=task.state=="running"
    val pct=if(busy && task.total>0 && task.completed in 0..task.total)
        (task.completed*100L/task.total).toInt() else null
    ProgressRing212(
        text=when(task.state){"queued"->"正在排队";"running"->"正在处理";else->"已暂停"},
        percent=pct, spinning=busy || task.state=="queued", modifier=modifier,
        stage=if(busy)task.label else null,
    )
}

/** Paint only a neutral veil and one white stroke. The parent owns all touch handling.
 * Fractions report the named stage, never a prediction of end-to-end completion. */
@Composable
internal fun ProgressRing212(text:String,percent:Int?,spinning:Boolean,
                             modifier:Modifier=Modifier,stage:String?=null) {
    val known=percent?.takeIf{it in 0..100}
    val moving=known==null && spinning
    val rotation=if(moving) rememberInfiniteTransition(label="thumbnail").animateFloat(
        initialValue=0f,targetValue=360f,
        animationSpec=infiniteRepeatable(tween(960,easing=LinearEasing)),label="spin"
    ) else null
    val tag=when {
        known!=null -> "pending-ring212"
        moving -> "pending-spinner92"
        else -> "pending-pause213"
    }
    val description=buildList {
        add(text)
        stage?.takeIf{it.isNotBlank() && it!=text}?.let{add(it)}
        if(known!=null)add("$known%")
    }.joinToString("，")
    Canvas(modifier.testTag(tag).semantics {
        stateDescription=description
        if(known!=null)progressBarRangeInfo=ProgressBarRangeInfo(known/100f,0f..1f)
        else if(moving)progressBarRangeInfo=ProgressBarRangeInfo.Indeterminate
    }) {
        drawRect(Color(0x80505050))
        val stroke=2.5.dp.toPx()
        val diameter=minOf(36.dp.toPx(),size.minDimension)-stroke
        if(diameter>0f) {
            val side=Size(diameter,diameter)
            drawArc(Color.White,(rotation?.value?:0f)-90f,
                // Rounded start marker at 12 o'clock. Semantic progress remains exactly zero.
                when(known) { null -> 252f; 0 -> 1f; else -> known*3.6f },false,
                Offset(center.x-diameter/2f,center.y-diameter/2f),side,
                style=Stroke(stroke,cap=StrokeCap.Round))
        }
    }
}

internal fun FinishBatch47.forSource47(source:String):FinishItem47? =
    items.firstOrNull{it.source==source && it.state=="running"}
        ?:items.firstOrNull{it.source==source && it.state=="queued"} ?:items.firstOrNull{it.source==source && (it.state.startsWith("blocked_")||it.state=="waiting_pair")}
