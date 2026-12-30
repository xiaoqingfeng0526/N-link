@file:Suppress("OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest=Config.NONE, sdk=[34], qualifiers="w420dp-h850dp-mdpi", application=android.app.Application::class)
class MinFaceGuideTouch208Test {
    @Test fun frameTracksFingerInFittedSourceAndDismisses() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val decor = activity.window.decorView
        val main = Shadows.shadowOf(Looper.getMainLooper())
        val frame = Bitmap.createBitmap(420,850,Bitmap.Config.ARGB_8888)
        val original=Bitmap.createBitmap(300,200,Bitmap.Config.ARGB_8888)
        original.eraseColor(0xff415e79.toInt())
        var shown by mutableStateOf<Int?>(null)
        val guides=mutableListOf<Int?>()
        val edits=mutableListOf<Pair<String?,Int>>()
        var source by mutableStateOf<String?>("gallery-A")
        var layer by mutableStateOf(PortraitLayer("textured","v1","a".repeat(64),.72f))
        var mounted by mutableStateOf(true)
        lateinit var root:RootForTest
        try {
            activity.setContent(parent=engine) {
                root=LocalView.current as RootForTest
                MaterialTheme {
                    Column {
                        Box(Modifier.size(400.dp,300.dp)){
                            shown?.let{MinFaceFrame208(original,12000,8000,it,Modifier.fillMaxSize())}
                        }
                        if(mounted)MinFaceControl208(source,layer,true,{shown=it;guides+=it}){next->
                            edits.add(source to next.minFacePercent)
                            layer=next
                        }
                    }
                }
            }
            fun step(n:Int=6) {
                repeat(n) {
                    Snapshot.sendApplyNotifications()
                    main.idleFor(Duration.ofMillis(36))
                    frames.sendFrame(SystemClock.uptimeMillis()*1_000_000L)
                    decor.measure(View.MeasureSpec.makeMeasureSpec(420,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(850,View.MeasureSpec.EXACTLY))
                    decor.layout(0,0,420,850)
                    decor.draw(Canvas(frame))
                }
            }
            fun find(label:String):SemanticsNode? {
                fun search(n:SemanticsNode):SemanticsNode? {
                    if(n.config.getOrNull(SemanticsProperties.TestTag)==label ||
                        label in n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())return n
                    for(child in n.children) search(child)?.let{return it}
                    return null
                }
                return search(root.semanticsOwner.unmergedRootSemanticsNode)
            }
            step()
            val down=MotionEvent.ACTION_DOWN
            val move=MotionEvent.ACTION_MOVE
            val up=MotionEvent.ACTION_UP
            val cancel=MotionEvent.ACTION_CANCEL
            var t=0L
            fun touch(action:Int,tick:Int){
                val r=checkNotNull(find("最小美颜人脸")).boundsInWindow
                if(action==down)t=SystemClock.uptimeMillis()
                val x=(r.left+r.width*tick/30f).coerceIn(r.left+1,r.right-1)
                val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,r.center.y,0)
                event.source=InputDevice.SOURCE_TOUCHSCREEN
                try{activity.dispatchTouchEvent(event)}finally{event.recycle()}
                step(2)
            }
            fun span(expected:Int) {
                val box=find("完整原片参照")
                if(expected==0){
                    assertNull(box)
                    return
                }
                val rect=checkNotNull(box).boundsInWindow
                var x1=frame.width; var x2=0;var y1=frame.height;var y2=0
                val data=IntArray(frame.width*frame.height)
                frame.getPixels(data,0,frame.width,0,0,frame.width,frame.height)
                for(i in data.indices){
                    val y=i/frame.width; val x=i%frame.width
                    if(x<rect.left||x>=rect.right||y<rect.top||y>=rect.bottom)continue
                    val c=data[i]
                    if(((c shr 16)and 255)>200 && ((c shr 8)and 255)>160 && (c and 255)<125){
                        x1=minOf(x1,x);x2=maxOf(x2,x)
                        y1=minOf(y1,y);y2=maxOf(y2,y)
                    }
                }
                assertEquals(rect.center.x,(x1+x2+1)*.5f,1f)
                assertEquals(rect.center.y,(y1+y2+1)*.5f,1f)
                assertEquals(expected.toFloat(),(x2+1-x1).toFloat(),2f)
                assertEquals(expected.toFloat(),(y2+1-y1).toFloat(),2f)
            }
            touch(down,15);span(40)
            touch(move,30);span(80)
            assertTrue(edits.isEmpty())
            touch(up,30);span(0)
            assertEquals(listOf("gallery-A" to 30),edits)
            touch(down,0);span(0)
            assertEquals(0,shown)
            touch(move,15);span(40)
            touch(cancel,15);span(0)
            assertNull(shown)
            assertEquals(1,edits.size)
            source=null
            step()
            touch(down,15);span(40)
            touch(up,15);span(0)
            assertEquals(null to 15,edits.last())
            assertEquals(2,edits.size)
        } finally {
            engine.cancel()
            host.pause().stop().destroy()
            frame.recycle()
            original.recycle()
        }
    }

    @Test fun rotatedReferenceFitsAndRejectsInvalidSizes() {
        assertEquals(40f,minFaceEdge208(400f,300f,12000,8000,15),.001f)
        assertEquals(40f,minFaceEdge208(300f,400f,8000,12000,15),.001f)
        assertEquals(30f,minFaceEdge208(400f,300f,8000,12000,15),.001f)
        assertEquals(30f,minFaceEdge208(300f,400f,12000,8000,15),.001f)
        for(p in listOf(-1,0,31))assertEquals(0f,minFaceEdge208(300f,400f,12000,8000,p),0f)
        assertEquals(0f,minFaceEdge208(Float.NaN,400f,12000,8000,15),0f)
        assertEquals(0f,minFaceEdge208(300f,400f,12000,0,15),0f)
    }
}
