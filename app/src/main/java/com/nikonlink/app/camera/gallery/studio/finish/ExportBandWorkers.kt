package com.nikonlink.app.camera.gallery.studio.finish

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.nikonlink.app.camera.liveview.video.SystemCoop
import java.io.Closeable
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** Render admission only; doesn't change image settings or the device thermal policy. */
internal object ExportPressure {
    private const val MiB=1048576L
    @Volatile private var ctx:Context?=null
    private var latestDraw=0L
    private var typical=0.0
    private var badUntil=0L
    private var reservedRender=0L
    private val cadenceVersion=java.util.concurrent.atomic.AtomicLong()
    private val cadenceWaiters=java.util.concurrent.atomic.AtomicInteger()
    private val cadenceLock=java.lang.Object()
    internal fun cadenceStamp()=cadenceVersion.get()
    private fun cadenceChanged(){
        cadenceVersion.incrementAndGet()
        if(cadenceWaiters.get()!=0)synchronized(cadenceLock){cadenceLock.notifyAll()}
    }
    internal fun awaitCadence(observed:Long,budgetNs:Long){
        if(budgetNs<=0L)return
        cadenceWaiters.incrementAndGet()
        try {
            synchronized(cadenceLock){
                if(cadenceVersion.get()==observed)
                    cadenceLock.wait(budgetNs/1_000_000L,(budgetNs%1_000_000L).toInt())
            }
        }finally{cadenceWaiters.decrementAndGet()}
    }
    @Volatile private var readyOwner:ReadyOwner?=null
    private class ReadyOwner(val token:Any,val backlog:()->Long,val encoded:Boolean)
    internal fun watchReadyVideo(backlog:()->Long,encoded:Boolean):Closeable{
        val token=Any()
        synchronized(this){readyOwner=ReadyOwner(token,backlog,encoded)}
        cadenceChanged()
        return Closeable{
            synchronized(this){if(readyOwner?.token===token)readyOwner=null}
            cadenceChanged()
        }
    }

    private val cached=AtomicReference(Reading(0,0,true,PowerManager.THERMAL_STATUS_SEVERE,0))
    private data class Reading(val total:Long,val available:Long,val low:Boolean,val temp:Int,val stamp:Long)
    data class Gate(val waitingSlots:Int,val decodeAhead:Boolean,val paceMs:Long)
    fun connect(context:Context){ctx=context.applicationContext}
    @Synchronized fun monitorDrawn(now:Long=SystemClock.uptimeMillis()){
        if(latestDraw!=0L&&now>latestDraw){
            val delta=now-latestDraw
            if(delta in 7L..160L){
                if(typical>0&&delta>maxOf(92.0,typical*2.2))badUntil=now+850
                if(typical==0.0||delta<=typical*1.6)
                    typical=if(typical==0.0)delta.toDouble() else typical*.9+delta*.1
            } else if(delta in 161L..450L)badUntil=now+850
            else if(delta>450L)typical=0.0
        }
        latestDraw=now
        cadenceChanged()
    }
    @Synchronized private fun monitor():Pair<Boolean,Boolean>{
        // Take the decision timestamp under the same monitor lock as monitorDrawn.
        val now=SystemClock.uptimeMillis()
        val active=now-latestDraw in 0..900 && latestDraw!=0L
        return active to (active&&(now<badUntil||now-latestDraw>maxOf(150.0,typical*2.6)||
            P5MonitorExperiment.tightens(now)))
    }
    private fun read(now:Long):Reading {
        val prev=cached.get()
        if(prev.stamp>0&&now-prev.stamp<400)return prev
        val c=ctx?:return prev
        val a=c.getSystemService(ActivityManager::class.java)?:return prev
        val m=ActivityManager.MemoryInfo().also(a::getMemoryInfo)
        val status=c.getSystemService(PowerManager::class.java)?.currentThermalStatus
            ?:PowerManager.THERMAL_STATUS_MODERATE
        val sample=Reading(m.totalMem,m.availMem,m.lowMemory,status,now)
        return cached.updateAndGet{if(it.stamp>sample.stamp)it else sample}
    }
    fun decide(total:Long,free:Long,extraHeap:Long,bandBytes:Long,low:Boolean,thermal:Int,
               live:Boolean,late:Boolean,testSlots:Int=0):Gate {
        val need=bandBytes.coerceAtLeast(MiB)
        if(low||free<180*MiB||extraHeap<need*2)return Gate(0,false,if(live)6 else 0)
        if(thermal>=PowerManager.THERMAL_STATUS_SEVERE||late)return Gate(0,false,if(late)8 else 4)
        if(live||thermal>=PowerManager.THERMAL_STATUS_MODERATE)return Gate(1,false,if(live)2 else 0)
        val stock=when{
            total>=15*1024*MiB&&free>1400*MiB->3
            total>=11*1024*MiB&&free>900*MiB->2
            else->1
        }
        val bounded=minOf(if(testSlots>0)testSlots.coerceAtMost(3) else stock,(extraHeap/need-1).toInt().coerceAtMost(3))
        return Gate(bounded,bounded>0&&extraHeap>need*(bounded+2L)&&free>210*MiB,0)
    }
    /** Multiple tickets can be readied/published, but only one heavy renderer owns a GPU lease. */
    data class RenderBudget(val working:Long,val gpu:Long){val total get()=working+gpu}
    internal fun stencilBytes(w:Int,h:Int,rows:Int,pad:Int,sharp:Boolean):Long {
        val cap=minOf(h,3*rows+2*pad)
        val rs=if(sharp)4 else 0
        val ring=w.toLong()*cap*8 // RGBA8888 + horizontal fp32, never full-frame RGBA16F
        val spatial=w.toLong()*(rows+2*rs)*16*(if(sharp)2 else 1)
        return ring+spatial+w.toLong()*rows*4+(128L shl 10) // scanline output + worst kernel/FFT tables
    }
    internal fun fitsGraph(available:Long,existing:Long,budget:RenderBudget,low:Boolean,thermal:Int):Boolean =
        !low&&thermal<PowerManager.THERMAL_STATUS_SEVERE&&existing==0L&&
            budget.working>0&&budget.gpu in 1..(192*MiB)&&available-budget.total>=256*MiB
    private val holds=LinkedHashMap<RenderLease,Held>()
    private data class Held(val budget:RenderBudget,val owner:AesColorRoute?,val route:String)
    class RenderLease internal constructor():Closeable {
        fun stillFits()=checkAttached(this)
        override fun close()=release(this)
    }
    @Synchronized private fun release(lease:RenderLease) {
        holds.remove(lease)?.let{reservedRender-=it.budget.total}
    }
    private fun checkAttached(lease:RenderLease):Boolean {
        val v=read(SystemClock.uptimeMillis()) // do not hold render/callback lock across system calls
        return synchronized(this){
            holds.containsKey(lease)&&!v.low&&v.temp<PowerManager.THERMAL_STATUS_SEVERE&&
                v.available-reservedRender>=256*MiB&&holds.values.sumOf{it.budget.gpu}<=192*MiB
        }
    }
    internal fun fitsSibling(available:Long,existing:RenderBudget,ask:RenderBudget,low:Boolean,thermal:Int)=
        fitsGraph(available,0L,RenderBudget(existing.working+ask.working,existing.gpu+ask.gpu),low,thermal) &&
            ask.working>0 && ask.gpu>0
    private fun canJoin(owner:AesColorRoute?,route:String,held:Held)=
        owner!=null&&owner.ready&&owner.join&&owner===held.owner&&
            (route=="AesBandLease"&&held.route=="ExportLease"||route=="ExportLease"&&held.route=="AesBandLease")
    @JvmOverloads fun reserveGraph(budget:RenderBudget,trace:ExportPerf.Trace?=null,route:String="Graph",owner:AesColorRoute?=null):RenderLease? {
        val v=read(SystemClock.uptimeMillis())
        return synchronized(this){
        val sibling=holds.values.singleOrNull()?.takeIf{canJoin(owner,route,it)}
        val joined=sibling!=null&&fitsSibling(v.available,sibling.budget,budget,v.low,v.temp)
        val passed=joined||fitsGraph(v.available,reservedRender,budget,v.low,v.temp)
        if(trace!=null){
            val reason=when{
                v.low->"LowMemory"
                v.temp>=PowerManager.THERMAL_STATUS_SEVERE->"Thermal"
                joined->"JoinedSameJob"
                sibling!=null->"JoinedBudgetDenied"
                reservedRender!=0L->"OtherLease"
                budget.working<=0L||budget.gpu !in 1..(192*MiB)->"BudgetEnvelope"
                v.available-budget.total<256*MiB->"MemoryReserve"
                else->"Admitted"
            }
            trace.count("r04"+route+reason,1)
            trace.count("r04"+route+"MemAvailable",v.available)
            trace.count("r04"+route+"ThermalStatus",v.temp.toLong())
            trace.count("r04"+route+"ManagedClaim",budget.working)
            trace.count("r04"+route+"GpuClaim",budget.gpu)
        }
        if(!passed)return@synchronized null
        reservedRender+=budget.total
        RenderLease().also{holds[it]=Held(budget,owner,route)}
        }
    }
    fun liveGraphStillFits(budget:RenderBudget):Boolean {
        val v=read(SystemClock.uptimeMillis())
        return synchronized(this){reservedRender==budget.total&&fitsGraph(v.available,0L,budget,v.low,v.temp)}
    }
    @Synchronized private fun committedGraphBytes()=reservedRender
    // Read-only snapshot. No reservation here; real leases retain every later check.
    internal fun packetPressure76():JpegPacket76.Pressure {
        val v=read(SystemClock.uptimeMillis())
        val q=readyAesDecision()
        return JpegPacket76.Pressure(v.available,v.low,v.temp,committedGraphBytes(),
            q.pressure,q.backlog,publicationSlots(2))
    }

    // The overlap obtains the very same process-wide budget as the render graph.
    // It is a CPU-only ticket and never holds or shares an EGL/ORT execution object.
    private var rawAheadHold12:RawAheadLease12?=null
    internal class RawAheadLease12 internal constructor(val nativeAndModelBytes:Long):Closeable {
        fun stillFits():Boolean=rawAheadStillFits12(this)
        override fun close()=releaseRawAhead12(this)
    }
    private fun rawAheadFrameGate12():Boolean {
        val ready=readyAesDecision()
        val keep=(ready.pressure==QueuedMonitorPressure.PASSIVE||
            ready.pressure==QueuedMonitorPressure.READY&&ready.backlog in 0L..1L)
        return keep&&!ReadyWorkBudget.system(SystemCoop.mode,SystemCoop.reading,SystemClock.elapsedRealtime()).limitCpu
    }
    internal fun reserveRawAhead12(modelBytes:Long):RawAheadLease12? {
        if(modelBytes !in (64*MiB)..(1024*MiB)||!rawAheadFrameGate12())return null
        val memory=read(SystemClock.uptimeMillis())
        val claim=(576*MiB)+modelBytes  // conservative existing full RAW cap; not measured APK RSS
        return synchronized(this){
            if(rawAheadHold12!=null||reservedRender!=0L||memory.low||
                memory.temp>=PowerManager.THERMAL_STATUS_MODERATE||memory.available-claim<384*MiB)return@synchronized null
            reservedRender+=claim
            RawAheadLease12(claim).also{rawAheadHold12=it}
        }
    }
    private fun rawAheadStillFits12(lease:RawAheadLease12):Boolean {
        if(!rawAheadFrameGate12())return false
        val m=read(SystemClock.uptimeMillis())
        return synchronized(this){
            rawAheadHold12===lease&&!m.low&&m.temp<PowerManager.THERMAL_STATUS_MODERATE&&
                m.available>=384*MiB // no double charge: allocations already reduce available in the OS reading
        }
    }
    @Synchronized private fun releaseRawAhead12(lease:RawAheadLease12) {
        if(rawAheadHold12===lease){rawAheadHold12=null;reservedRender-=lease.nativeAndModelBytes}
    }
    // Extra NEF rounding lanes and speculative file reads are optional even when
    // the base two-lane path still has room. Never change the in-flight slab.
    fun allowRawOverlap101():Boolean {
        val gate=readyAesDecision()
        val state=read(SystemClock.uptimeMillis())
        val cpu=ReadyWorkBudget.system(SystemCoop.mode,SystemCoop.reading,SystemClock.elapsedRealtime())
        return RawGuideAhead15.allows(gate.pressure,gate.backlog,state.low,state.temp,cpu.limitCpu,
            RenderMemory.remainingHeap(),state.available-committedGraphBytes(),2L*MiB)
    }
    fun publicationSlots(requested:Int):Int {
        if(requested<=1)return 1
        val now=SystemClock.uptimeMillis();val v=read(now);val (live,late)=monitor()
        if(v.low||v.available-committedGraphBytes()<384*MiB||v.temp>=PowerManager.THERMAL_STATUS_SEVERE||late)return 1
        if(ReadyWorkBudget.system(SystemCoop.mode,SystemCoop.reading,SystemClock.elapsedRealtime()).limitCpu)return 1
        val capacity=when{
            live||v.temp>=PowerManager.THERMAL_STATUS_MODERATE->2
            v.total>=15*1024*MiB&&v.available-committedGraphBytes()>=1400*MiB->3
            else->2
        }
        return minOf(requested.coerceIn(1,3),capacity)
    }
    fun queuedMonitorPressure():QueuedMonitorPressure {
        val n=SystemClock.uptimeMillis()
        val state=read(n)
        if(state.low||state.available<384*MiB||state.temp>=PowerManager.THERMAL_STATUS_SEVERE)
            return QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED
        val (active,late)=monitor()
        return if(!active)QueuedMonitorPressure.PASSIVE
            else if(late)QueuedMonitorPressure.LATE else QueuedMonitorPressure.READY
    }
    data class ReadyDecision(val pressure:QueuedMonitorPressure,val reason:String,val backlog:Long)
    internal fun readyAesDecision():ReadyDecision {
        val registered=readyOwner
        val state=read(SystemClock.uptimeMillis())
        if(state.low)return ReadyDecision(QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED,"LowMemory",0)
        if(state.available<384*MiB)return ReadyDecision(QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED,"MemoryReserve",0)
        if(state.temp>=PowerManager.THERMAL_STATUS_SEVERE)return ReadyDecision(QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED,"ThermalSevere",0)
        val (active,late)=monitor()
        val base=if(!active)QueuedMonitorPressure.PASSIVE else if(late)QueuedMonitorPressure.LATE else QueuedMonitorPressure.READY
        if(registered==null){
            return if(base==QueuedMonitorPressure.PASSIVE)ReadyDecision(base,"Passive",0)
            else ReadyDecision(QueuedMonitorPressure.LATE,"MonitorRouteUnobserved",0)
        }
        val depth=registered.backlog()
        if(depth<0)return ReadyDecision(QueuedMonitorPressure.LATE,"UnknownBacklog",depth)
        if(!registered.encoded)return ReadyDecision(QueuedMonitorPressure.LATE,"UnsupportedMonitorRoute",depth)
        if(base==QueuedMonitorPressure.PASSIVE)return ReadyDecision(QueuedMonitorPressure.LATE,"OwnedMonitorFrameStale",depth)
        if(base==QueuedMonitorPressure.LATE)return ReadyDecision(base,"LateCadence",depth)
        if(depth>4L)return ReadyDecision(QueuedMonitorPressure.LATE,"Backlog",depth)
        return ReadyDecision(base,"StableReady",depth)
    }

    @JvmOverloads fun residentAllowed(trace:ExportPerf.Trace?=null,route:String="Resident"):Boolean {
        val n=SystemClock.uptimeMillis();val state=read(n);val (live,late)=monitor()
        val allowed=!state.low&&state.available>=384*MiB&&state.temp<PowerManager.THERMAL_STATUS_SEVERE&&!late
        if(trace!=null){
            val reason=when{
                state.low->"LowMemory"
                state.available<384*MiB->"MemBelowGate"
                state.temp>=PowerManager.THERMAL_STATUS_SEVERE->"Thermal"
                late->"MonitorLate"
                else->"Admitted"
            }
            trace.count("r04"+route+reason,1)
            trace.count("r04"+route+"MonitorActive",if(live)1L else 0L)
            trace.count("r04"+route+"Available",state.available)
        }
        return allowed
    }
    fun gate(extraHeap:Long,bytes:Long,testSlots:Int):Gate {
        val n=SystemClock.uptimeMillis();val v=read(n);val (live,late)=monitor()
        val plan=decide(v.total,v.available,extraHeap,bytes,v.low,v.temp,live,late,testSlots)
        val system=ReadyWorkBudget.system(SystemCoop.mode,SystemCoop.reading,SystemClock.elapsedRealtime())
        return if(system.limitCpu)plan.copy(waitingSlots=minOf(1,plan.waitingSlots),decodeAhead=false) else plan
    }
    /** One closed-P6 band only. No change to decoder, codec or GPU admission. */
    internal fun guideReadAhead15(extraHeap:Long,reserve:Long,trace:ExportPerf.Trace):Boolean {
        val route=readyAesDecision()
        val m=read(SystemClock.uptimeMillis())
        val system=ReadyWorkBudget.system(SystemCoop.mode,SystemCoop.reading,SystemClock.elapsedRealtime())
        val ok=RawGuideAhead15.allows(route.pressure,route.backlog,m.low,m.temp,
            system.limitCpu,minOf(extraHeap,RenderMemory.remainingHeap()),m.available,reserve)
        if(ok&&route.pressure==QueuedMonitorPressure.READY)trace.count("raw15PrefetchReady",1)
        return ok
    }
}

/** Single owner serializes JPEG order. Queue zero is handled synchronously by caller at admission. */
internal interface ExportBandSink:Closeable {
    fun write(pixels:IntArray,rows:Int)
    fun finish()
    companion object {
        fun sync(f:File,w:Int,h:Int,q:Int,trace:ExportPerf.Trace?):ExportBandSink {
            val stream=ScanlineJpeg.open(f,w,h,q)
            return object:ExportBandSink {
                override fun write(pixels:IntArray,rows:Int){ ExportPerf.measure(trace,"encodeRows"){stream.write(pixels,rows)} }
                override fun finish(){ExportPerf.measure(trace,"encodeClose"){stream.finish()} }
                override fun close(){stream.close()}
            }
        }
    }
}

/** Takes ownership of each immutable array. Only the worker opens, uses and closes
 * the codec. Keep callbacks that touch the render context on the producer thread. */
internal class QueuedBands101(height:Int,capacity:Int,
    private val trace:ExportPerf.Trace?,private val check:()->Unit,private val slots:()->Int,
    threadName:String,open:(()->Unit)->ExportBandSink):ExportBandSink {
    private class Packet(val pixels:IntArray?=null,val rows:Int=0)
    private val finish=Packet()
    private val input=ArrayBlockingQueue<Packet>(capacity.coerceIn(1,3))
    private val error=AtomicReference<Throwable?>()
    private val done=CountDownLatch(1)
    @Volatile private var abort=false
    // Monotonic acknowledgement. RAW227 keeps a single band outstanding and
    // drains in order when pressure rises; worker failures must always escape.
    @Volatile private var doneRows227=0
    internal fun awaitRows227(end:Int) {
        while(doneRows227<end){
            check();fail()
            if(done.await(2,TimeUnit.MILLISECONDS)){
                fail()
                kotlin.check(doneRows227>=end){"JPEG worker stopped before required rows"}
            }
        }
        check();fail()
    }

    private val worker=Thread({
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        try {
            open {
                if(abort||Thread.currentThread().isInterrupted)
                    throw java.util.concurrent.CancellationException("Band encoder stopped")
            }.use { enc ->
                var row=0
                while(!abort){
                    val p=input.poll(30,TimeUnit.MILLISECONDS)?:continue
                    if(abort)break
                    if(p===finish){
                        kotlin.check(row==height){"incomplete band order"}
                        ExportPerf.measure(trace,"encodeClose") { enc.finish() };break
                    }
                    kotlin.check(p.rows in 1..(height-row))
                    ExportPerf.measure(trace,"encodeRows") { enc.write(requireNotNull(p.pixels),p.rows) }
                    row+=p.rows
                    doneRows227=row
                }
            }
        }catch(t:Throwable){error.set(t)}
        finally{done.countDown()}
    },threadName).apply{start()}

    private fun fail(){error.get()?.let{throw it}}
    private fun offer(p:Packet){
        ExportPerf.measure(trace,"encodeQueueWait"){
            while(true) {
                check();fail()
                if(done.count==0L){fail();error("band worker unexpectedly ended")}
                // Policy pulls depth back to one under motion/heat; drain in order.
                if(input.size>=slots().coerceAtLeast(1)) {
                    Thread.sleep(3);continue
                }
                if(input.offer(p,12,TimeUnit.MILLISECONDS))return@measure
            }
        }
        trace?.maximum("encodeQueueHigh",input.size.toLong())
    }
    override fun write(pixels:IntArray,rows:Int)=offer(Packet(pixels,rows))
    override fun finish(){
        offer(finish)
        while(!done.await(25,TimeUnit.MILLISECONDS)){check();fail()}
        fail()
    }
    override fun close(){
        abort=true;input.clear()
        var interrupted=false
        while(done.count!=0L)try{done.await()}catch(_:InterruptedException){interrupted=true}
        if(interrupted)Thread.currentThread().interrupt()
    }
}

/** Exactly one prefetched source rectangle; the decoder is never used simultaneously. */
internal class JpegLookahead(private val run:(Int,Int,Boolean)->Bitmap,private val check:()->Unit,
                            private val trace:ExportPerf.Trace?):Closeable {
    private val executor=Executors.newSingleThreadExecutor { command ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            command.run()
        },"nlink-jpeg-ahead")
    }
    private data class Key(val top:Int,val bottom:Int,val context:Boolean)
    private var prefetched:Pair<Key,Future<Bitmap>>?=null
    fun preload(top:Int,bottom:Int,ctx:Boolean){
        if(top>=bottom||prefetched!=null)return
        val k=Key(top,bottom,ctx)
        prefetched=k to executor.submit(Callable{run(top,bottom,ctx)})
        trace?.count("decodePrefetchIssued",1)
    }
    fun take(top:Int,bottom:Int,ctx:Boolean):Bitmap {
        val k=Key(top,bottom,ctx)
        val waiting=prefetched
        if(waiting!=null){
            val image=ExportPerf.measure(trace,"decodePrefetchWait"){
                while(true){
                    check()
                    try { return@measure waiting.second.get(25,TimeUnit.MILLISECONDS) }
                    catch(_:TimeoutException){}
                    catch(t:ExecutionException) { throw (t.cause?:t) }
                }
                @Suppress("UNREACHABLE_CODE")
                error("decoder interrupted")
            }
            prefetched=null
            if(k==waiting.first){trace?.count("decodePrefetchHit",1);return image}
            image.recycle()
        }
        return run(top,bottom,ctx)
    }
    override fun close(){
        var interrupted=false
        // Don't recycle the BitmapRegionDecoder while a submitted JNI decode is in flight.
        prefetched?.second?.let{
            while(true)try{it.get().recycle();break}
            catch(_:InterruptedException){interrupted=true}
            catch(_:ExecutionException){break}
        }
        prefetched=null
        executor.shutdown()
        if(interrupted)Thread.currentThread().interrupt()
    }
}
