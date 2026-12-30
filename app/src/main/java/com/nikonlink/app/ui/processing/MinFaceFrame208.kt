package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

// Measure against the fitted original, independent of screen orientation, zoom and export crop.
internal fun minFaceEdge208(viewW:Float,viewH:Float,sourceW:Int,sourceH:Int,percent:Int):Float {
    if (percent !in 1..30 || sourceW<=0 || sourceH<=0 ||
        viewW<=0 || viewH<=0 || !viewW.isFinite() || !viewH.isFinite()) return 0f
    return minOf(viewW/sourceW,viewH/sourceH)*minOf(sourceW,sourceH)*(percent/100f)
}

@Composable
internal fun MinFaceFrame208(bitmap:Bitmap,sourceW:Int,sourceH:Int,percent:Int,modifier:Modifier) {
    if (percent !in 1..30 || bitmap.isRecycled) return
    val w=sourceW.takeIf { it>0 } ?: bitmap.width
    val h=sourceH.takeIf { it>0 } ?: bitmap.height
    Box(modifier.background(Color.Black),contentAlignment=Alignment.Center) {
        Image(bitmap.asImageBitmap(),"完整原片参照",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        Canvas(Modifier.fillMaxSize()) {
            val edge=minFaceEdge208(size.width,size.height,w,h,percent)
            if (edge<=0f) return@Canvas
            val top=Offset((size.width-edge)/2f,(size.height-edge)/2f)
            val line=minOf(1.5.dp.toPx(),edge/5f)
            drawRect(Color.Black.copy(alpha=.85f),top,Size(edge,edge),style=Stroke(line*2.25f))
            drawRect(Color(0xFFFFCF48),top,Size(edge,edge),style=Stroke(line))
        }
    }
}
