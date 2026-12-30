package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import com.nikonlink.app.camera.liveview.FrameSampler
import com.nikonlink.app.camera.liveview.LvFrameDecoder
import com.nikonlink.app.camera.liveview.ZebraMask
import com.nikonlink.app.ui.component.HistogramSampler
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

/** Test-only replay using the production latest-frame decoder and sampler. Offscreen draw ≠ display scanout. */
internal object MonitorReplayDevice {
    private const val tag="NLinkMonitorReplay"
    private const val width=640
    private const val height=424
    private const val samples=45
    private fun fixtures(coded:Boolean=false):List<ByteArray> = (0..17).map { index ->
        val pixels=IntArray(width*height){i->
            val x=i%width;val y=i/width;val bright=(x-index*13) in 20..110 && y in 25..115
            val b=if(bright)250 else (x+2*y)%167
            if(coded&&x in 452..571&&y in 373..397){
                val tone=if(index and (1 shl ((x-452)/24))!=0)235 else 14
                return@IntArray (255 shl 24) or (tone*0x010101)
            }
            (255 shl 24) or (b shl 16) or ((if(bright)255 else (b+23)%225) shl 8) or (if(bright)246 else b)
        }
        val b=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888)
        try { ByteArrayOutputStream().also { check(b.compress(Bitmap.CompressFormat.JPEG,82,it)) }.toByteArray() }
        finally {b.recycle()}
    }
    suspend fun run() {
        val fixture=fixtures()
        for((mode,aux) in listOf("plain" to false,"overlays" to true,"download-copy-simulation" to true,
            "record-freeze-simulation" to true,"hidden-5-fps-return" to true)) replay(mode,aux,fixture)
    }
    suspend fun sustained(cache:File,requests:Int=440,trackExportPressure:Boolean=false,
                          activeQueue:(()->Pair<Long,Long>)?=null, screen:ScreenMonitor?=null, injectedGapAt:Int=-1) =
        replay("sustained-download-tab-return",true,fixtures(screen!=null),cache,requests.coerceIn(440,7000),trackExportPressure,activeQueue,screen,injectedGapAt)
    private suspend fun replay(mode:String,aux:Boolean, fixture:List<ByteArray>,cache:File?=null,sustainedRequests:Int=440,
        trackExportPressure:Boolean=false,activeQueue:(()->Pair<Long,Long>)?=null, screen:ScreenMonitor?=null, injectedGapAt:Int=-1) = coroutineScope {
        val memoryBefore=Debug.getNativeHeapAllocatedSize()
        val intervals=CopyOnWriteArrayList<Long>();val drawn=AtomicInteger(0)
        val drawTimes=CopyOnWriteArrayList<Long>()
        val shown=CopyOnWriteArrayList<Pair<Long,Int>>()
        val submitTimes=ArrayList<Pair<Long,Int>>()
        val work=CopyOnWriteArrayList<Long>()
        val analysisBusy=AtomicBoolean(false)
        val last=java.util.concurrent.atomic.AtomicLong(0)
        val layer=Bitmap.createBitmap(780,1688,Bitmap.Config.ARGB_8888)
        val draw=Canvas(layer);val fit=Rect(0,585,780,1102)
        val sampler=FrameSampler(96)
        val input=AtomicInteger();val drawBeforeTab=AtomicInteger();val drawAfterTab=AtomicInteger()
        val phase=AtomicInteger(0);val copied=AtomicInteger()
        val received=HashSet<Int>()
        val maxNewestOnly=1
        val start=SystemClock.elapsedRealtimeNanos()
        var postedBytes=0L
        fun onDraw(index:Int,ts:Long){
            val prev=last.getAndSet(ts)
            if(prev>0)intervals+=ts-prev
            if(activeQueue!=null)drawTimes+=ts
            if(index>=0)shown+=ts to index
            drawn.incrementAndGet()
            if(trackExportPressure&&phase.get()!=1)ExportPressure.monitorDrawn()
            if(phase.get()==0)drawBeforeTab.incrementAndGet()
            if(phase.get()==2)drawAfterTab.incrementAndGet()
        }
        val decoder=LvFrameDecoder(this){
            if(screen!=null) screen.present(it)
            else {
                draw.drawBitmap(it,null,fit,null)
                onDraw(-1,SystemClock.elapsedRealtimeNanos())
            }
            if(aux&&analysisBusy.compareAndSet(false,true))launch(Dispatchers.Default){
                val t=SystemClock.elapsedRealtimeNanos()
                try {
                    val source=requireNotNull(sampler.sample(it))
                    val w=sampler.sampledWidth;val h=sampler.sampledHeight
                    val bins=HistogramSampler.sample(source,w*h,true)
                    val zebra=ZebraMask.overlay(source,w,h,90)
                    check(bins.isNotEmpty()&&zebra.any{a->a!=0})
                    if(screen!=null)withContext(Dispatchers.Main) {screen.overlay(bins,zebra,w,h)}
                    work+=SystemClock.elapsedRealtimeNanos()-t
                } finally {if(screen==null)it.recycle();analysisBusy.set(false)}
            }else if(screen==null)it.recycle()
        }
        if(screen!=null)withContext(Dispatchers.Main) {
            screen.onSize={w,h->decoder.setTargetSize(w,h)}
            screen.report={id,ts->onDraw(id,ts)}
            screen.mount()
            withTimeout(8000){ while(!screen.windowReady()) delay(25L) }
        }
        decoder.setTargetSize(780,1688);decoder.start()
        val simulatedIo=if(mode=="download-copy-simulation")launch(Dispatchers.IO){
            val block=ByteArray(2 shl 20)
            while(isActive){val copy=block.copyOf();copy[0]=2;delay(13L)}
        } else if (cache!=null) launch(Dispatchers.IO) {
            val file=File.createTempFile("monitor-replay-",".cache",cache)
            val block=ByteArray((if(sustainedRequests>=1200)1 else 2) shl 20){(it%251).toByte()}
            try {
                while(isActive) {
                    file.outputStream().use {it.write(block)}
                    val n=file.inputStream().use {it.copyTo(object:java.io.OutputStream(){override fun write(value:Int){}; override fun write(data:ByteArray,off:Int,len:Int){}})}
                    check(n==block.size.toLong());copied.incrementAndGet()
                    delay(if(sustainedRequests>=1200)90L else 50L)
                }
            }finally{file.delete()}
        } else null
        var submitted=0
        try {
            var lastIndex=-1
            val limit=if(cache==null)samples else sustainedRequests
            val tabStart=if(cache!=null)limit/3 else 150
            val tabEnd=tabStart+22
            for(i in 0 until limit) {
                input.incrementAndGet()
                if(mode=="record-freeze-simulation"&&i in 15..19) {delay(33L);continue}
                val hidden=(mode=="hidden-5-fps-return"&&i in 15..22)||(cache!=null&&i in tabStart..tabEnd)
                phase.set(if(cache==null||i<tabStart)0 else if(hidden)1 else 2)
                val idx=(i/2)%fixture.size
                if(lastIndex!=idx){
                    if(activeQueue!=null)submitTimes+=SystemClock.elapsedRealtimeNanos() to idx
                    decoder.submit(fixture[idx]);postedBytes+=fixture[idx].size;submitted++;lastIndex=idx;received+=idx
                }
                delay(if(i==injectedGapAt||(injectedGapAt==-2&&i>=40&&i%6==4))242L else if(hidden)200L else 33L)
                if(screen!=null&&i==110&&drawn.get()<12) Log.w(tag,"EARLY screen ready but drawn="+drawn.get()+" input="+submitted+" "+screen.summary()+" "+decoder.stats())
            }
            delay(250L)
            val elapsedMs=(SystemClock.elapsedRealtimeNanos()-start)/1e6
            fun percentile(values:List<Long>,p:Double)=if(values.isEmpty())0.0 else
                values.sorted()[(p*(values.size-1)).toInt()]/1e6
            Log.i(tag,"mode="+mode+" source=640x424 fit=780x517 synthetic=1 offscreen="+(if(screen==null)1 else 0)+""+
                " requests="+input.get()+" dedupSubmitted="+submitted+" drawn="+drawn.get()+
                " deliveredFps="+(drawn.get()*1000/elapsedMs)+" elapsedMs="+elapsedMs+
                " interP50Ms="+percentile(intervals,.50)+" interP95Ms="+percentile(intervals,.95)+
                " longestMs="+percentile(intervals,1.0)+" auxP50Ms="+percentile(work,.50)+
                " auxP95Ms="+percentile(work,.95)+" analyzed="+work.size+" maxPendingLimit="+maxNewestOnly+
                " distinctFixtureFrames="+received.size+" drawnBeforeTab="+drawBeforeTab.get()+" drawnAfterTab="+drawAfterTab.get()+
                " actualCacheCopies="+copied.get()+" bytes="+postedBytes+" nativeHeapDelta="+(Debug.getNativeHeapAllocatedSize()-memoryBefore)+
                " "+decoder.stats())
            if(screen!=null){
                Log.i(tag,"VISIBLE "+screen.summary()+" observedSourceIds="+shown.map{it.second}.distinct().sorted().joinToString(","))
            }
            activeQueue?.invoke()?.let { (from,until)->
                if(from>0&&until>from){
                    val startNs=from*1_000_000;val endNs=until*1_000_000
                    val appeared=drawTimes.filter{it in startNs..endNs}
                    val sent=submitTimes.filter{it.first in startNs..endNs}
                    val gaps=appeared.zipWithNext{a,b->b-a}
                    Log.i(tag,"queueWindowMs="+(until-from)+" submitted="+sent.size+" drawn="+appeared.size+
                        " uniqueSource="+sent.map{it.second}.distinct().size+" interP95Ms="+percentile(gaps,.95)+
                        " longestMs="+percentile(gaps,1.0)+" edgeCountDifference="+(sent.size-appeared.size)+
                        " uniqueShown="+shown.filter{it.first in startNs..endNs}.map{it.second}.distinct().size+
                        " synthetic=1 offscreen="+(if(screen==null)1 else 0)+" fromMs="+from+" untilMs="+until)
                }
            }
            val ok=drawn.get()>12&&drawn.get()<=submitted&&(!aux||work.isNotEmpty())&&
                (cache==null||(drawn.get()>120&&drawBeforeTab.get()>40&&drawAfterTab.get()>60&&copied.get()>40))
            if(!ok)error("monitor verification failed drawn="+drawn.get()+" submitted="+submitted+" "+(screen?.summary()?:"offscreen"))
        }finally{
            simulatedIo?.cancelAndJoin();decoder.stop();layer.recycle()
            if(screen!=null)withContext(NonCancellable+Dispatchers.Main){screen.unmount()}
        }
    }
}