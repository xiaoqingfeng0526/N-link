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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest=Config.NONE, sdk=[34], qualifiers="w420dp-h850dp-mdpi", application=android.app.Application::class)
class ProgressRing212Test {
    @Test fun thumbnailBindsOneRealStageWithoutSwallowingTaps() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = host.get()
        val frames = BroadcastFrameClock()
        val engine = Recomposer(activity.lifecycleScope.coroutineContext + frames)
        activity.lifecycleScope.launch(frames) { engine.runRecomposeAndApplyChanges() }
        val decor = activity.window.decorView
        val main = Shadows.shadowOf(Looper.getMainLooper())
        val frame = Bitmap.createBitmap(420,850,Bitmap.Config.ARGB_8888)
        val row=FinishPending47("ring212","gallery-A","D_0123.JPG",true)
        val next=FinishPending47("ring212-new","gallery-B","D_0123.JPG",true)
        val taps=mutableListOf<String>()
        var source by mutableStateOf(row.source)
        var transfer by mutableStateOf(false)
        var compact by mutableStateOf(false)
        var download by mutableStateOf<Int?>(null)
        lateinit var root:RootForTest
        FinishProgress47.enqueue(listOf(row,next))
        var running:FinishLedger47.Task?=null
        try {
            activity.setContent(parent=engine) {
                root=LocalView.current as RootForTest
                MaterialTheme { Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(110.dp,if(compact)54.dp else 110.dp)
                        .background(Color(0xff242424)).testTag("square212").clickable {taps.add(source)}) {
                        if(transfer) ProgressRing212("正在下载",download,true,Modifier.matchParentSize())
                        else ProcessingTile47(source,Modifier.matchParentSize())
                    }
                } }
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
            fun description(tag:String)=find(tag)?.config?.getOrNull(SemanticsProperties.StateDescription)
            fun pixels(tag:String,expected:Int?=null):IntArray {
                val n=checkNotNull(find(tag))
                assertNull(n.config.getOrNull(SemanticsProperties.Text))
                val b=n.boundsInWindow
                assertEquals(checkNotNull(find("square212")).boundsInWindow,b)
                val w=b.width.toInt()
                val h=b.height.toInt()
                val p=IntArray(w*h)
                frame.getPixels(p,0,w,b.left.toInt(),b.top.toInt(),w,h)
                val backdrop=p.first()
                // Half-opacity 80 over 36 = 58. No backplate, text, coloured accent or track.
                assertTrue((backdrop and 255) in 57..59)
                var white=0
                for((i,c) in p.withIndex()){
                    val l=c and 255
                    assertTrue((c shr 8 and 255)==l && (c shr 16 and 255)==l)
                    val r=kotlin.math.hypot(i%w+0.5-w/2,i/w+0.5-h/2)
                    if(r !in 14.5..19.0)assertEquals(backdrop,c)
                    if(c==android.graphics.Color.WHITE)white++
                }
                assertTrue("The white arc must also be visible at 0%",white>0)
                if(expected!=null){
                    for(deg in 0 until 360 step 4) {
                        if(deg<12 || deg>348 || kotlin.math.abs(deg-expected*3.6)<12)continue
                        val a=Math.toRadians(deg.toDouble())
                        val x=(w/2+16.75*kotlin.math.sin(a)).toInt()
                        val y=(h/2-16.75*kotlin.math.cos(a)).toInt()
                        val c=p[y*w+x]
                        if(deg<expected*3.6)assertTrue((c and 255)>128) else assertEquals(backdrop,c)
                    }
                }
                return p
            }
            fun tap(){
                val p=checkNotNull(find("square212")).boundsInWindow.center
                val t=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                    val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,p.x,p.y,0)
                    event.source=InputDevice.SOURCE_TOUCHSCREEN
                    try{activity.dispatchTouchEvent(event)}finally{event.recycle()}
                    step(2)
                }
            }
            fun spinner(){
                assertNotNull(find("pending-spinner92"))
                assertNull(find("pending-ring212"))
                assertNull(find("pending-pause213"))
                assertEquals(ProgressBarRangeInfo.Indeterminate,
                    find("pending-spinner92")!!.config[SemanticsProperties.ProgressBarRangeInfo])
            }
            fun pct(expected:Int,stage:String?){
                val box=checkNotNull(find("square212")).boundsInWindow
                assertEquals(110f,box.width,0.5f)
                assertEquals(if(compact)54f else 110f,box.height,0.5f)
                val status=if(transfer)"正在下载" else "正在处理"
                assertEquals(listOfNotNull(status,stage,"$expected%").joinToString("，"),
                    description("pending-ring212"))
                assertNull(find("pending-spinner92"))
                val ring=checkNotNull(find("pending-ring212"))
                assertEquals(expected/100f,ring.config[SemanticsProperties.ProgressBarRangeInfo].current,.001f)
                pixels("pending-ring212",expected)
            }
            step();spinner();tap()
            assertEquals("正在排队",description("pending-spinner92"))
            val waiting=pixels("pending-spinner92")
            step(3)
            assertFalse(waiting.contentEquals(pixels("pending-spinner92")))
            val meter=FinishProgress47.begin(row)
            running=meter
            meter.stage("准备原片");step();spinner()
            meter.rows(1,3);step();pct(33,"渲染图像");tap()
            compact=true
            meter.rows(3,3);step();pct(100,"渲染图像")
            meter.stage("确认保存");step();spinner()
            assertEquals("正在处理，确认保存",description("pending-spinner92"))
            meter.rows(5,8);step();pct(62,"渲染图像")
            source=next.source;step();spinner();tap()
            meter.rows(7,8);step();spinner()
            source=row.source;step();pct(87,"渲染图像")
            transfer=true;step();spinner()
            download=0;step();pct(0,null)
            download=77;step();pct(77,null)
            transfer=false;step();pct(87,"渲染图像")
            meter.saved();step()
            assertNull(find("pending-spinner92"))
            assertNull(find("pending-ring212"))
            assertNull(find("pending-pause213"))
            source=next.source
            FinishProgress47.begin(next).failed(blocked=true)
            step()
            assertEquals("已暂停",description("pending-pause213"))
            val stopped=pixels("pending-pause213")
            step(3)
            assertArrayEquals(stopped,pixels("pending-pause213"))
            assertNull(find("pending-spinner92"))
            assertNull(find("pending-ring212"))
            tap()
            assertEquals(listOf(row.source,row.source,next.source,next.source),taps)
        } finally {
            running?.cancel()
            FinishProgress47.reconcile(emptyList(),true)
            engine.cancel()
            host.pause().stop().destroy()
            frame.recycle()
        }
    }
}
