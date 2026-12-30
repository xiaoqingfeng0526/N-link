package com.nikonlink.app.camera.liveview.video

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.WorkDuration
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Runtime policy is separate from metrics; no ExportPerf dependency and no process-wide tuning. */
internal object SystemCoop {
    // LOCAL_CONSERVATIVE is a verified lab A/B selector, not a new home/default preference.
    enum class Mode { FIXED, LOCAL, SYSTEM, LOCAL_CONSERVATIVE, LOCAL_DELAY_CPU_RETRY }
    @Volatile private var testMode:Mode?=null
    // A/B/C qualification owns selection of the production default, not logging.
    val mode:Mode get()=testMode?:Mode.LOCAL
    fun testMode(value:Mode?) { testMode=value }
    data class Signal(val value:Float?=null,val state:String="unobserved",val stampMs:Long=0,val maxAgeMs:Long=0) {
        fun at(now:Long):Float? = value?.takeIf { stampMs>0&&now-stampMs in 0..maxAgeMs }
    }
    data class Reading(val cpu:Signal=Signal(),val gpu:Signal=Signal(),val thermal:Signal=Signal())
    @Volatile var reading=Reading()
        private set

    private val gate=Any()
    private var worker:ScheduledThreadPoolExecutor?=null
    private var users=0
    private var generation=0L
    fun monitorOwner(context:Context):Closeable? {
        if(mode!=Mode.SYSTEM)return null
        synchronized(gate) {
            users++
            if(users==1){
                val id=++generation
                val thread=ThreadFactory { task -> Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    task.run()
                },"nlink-system-signals") }
                val runner=ScheduledThreadPoolExecutor(1,thread)
                worker=runner
                val poll=Poll(context.applicationContext)
                runner.scheduleWithFixedDelay({
                    // Public app-scoped Binder calls occur before, not inside, this lock.
                    val result=poll.tick(SystemClock.elapsedRealtime())
                    synchronized(gate){ if(id==generation&&users>0)reading=result }
                },0,500,TimeUnit.MILLISECONDS)
            }
        }
        return object:Closeable {
            private var closed=false
            override fun close(){synchronized(gate) {
                if(closed)return
                closed=true
                if(--users==0){generation++;worker?.shutdownNow();worker=null;reading=Reading()}
            }}
        }
    }
    private class Poll(private val context:Context) {
        private class Probe(private val clazz:String,private val suffix:String) {
            private var next=0L
            private var every=10_000L
            private var call:(()->Float)?=null
            private var value=Signal()
            fun sample(context:Context,now:Long):Signal {
                if(Build.VERSION.SDK_INT<36)return Signal(state="api<36")
                if(now<next)return value
                try {
                    val measure=call?:run {
                        val cls=Class.forName("android.os.health.SystemHealthManager")
                        val service=context.getSystemService(cls)?:throw UnsupportedOperationException("no service")
                        val min=cls.getMethod("get"+suffix+"HeadroomMinIntervalMillis")
                        every=(min.invoke(service) as Number).toLong().coerceAtLeast(3_000)
                        val fn=cls.getMethod("get"+suffix+"Headroom",Class.forName("android.os.health."+clazz))
                        val reader:()->Float={ (fn.invoke(service,null) as Number).toFloat() }
                        call=reader
                        reader
                    }
                    val result=measure()
                    val valid=result.takeIf { it.isFinite()&&it in 0f..100f }
                    value=Signal(valid,if(valid==null)"temporarily-unknown" else "available",now,
                        every.coerceAtMost(120_000)*2)
                    next=SystemClock.elapsedRealtime()+every.coerceIn(3_000,Long.MAX_VALUE/2)
                } catch(e:Exception) {
                    val cause=(e as? InvocationTargetException)?.targetException?:e
                    val unsupported=cause is UnsupportedOperationException || cause is ClassNotFoundException ||
                        cause is NoSuchMethodException ||cause is SecurityException
                    value=Signal(state=if(unsupported)"unsupported:"+cause.javaClass.simpleName else "unavailable:"+cause.javaClass.simpleName)
                    next=if(unsupported)Long.MAX_VALUE else now+10_000
                } catch(e:LinkageError) {
                    value=Signal(state="unlinked:"+e.javaClass.simpleName);next=Long.MAX_VALUE
                }
                return value
            }
        }
        private val cpu=Probe("CpuHeadroomParams","Cpu")
        private val gpu=Probe("GpuHeadroomParams","Gpu")
        private var thermal=Signal()
        private var nextThermal=0L
        private var state=""
        fun tick(now:Long):Reading {
            if(now>=nextThermal){
                // Thermal differs from CPU/GPU percentage: near one means severe, >1 is possible.
                if(Build.VERSION.SDK_INT>=30)try{
                    val v=context.getSystemService(PowerManager::class.java)?.getThermalHeadroom(3)
                    val valid=v?.takeIf{it.isFinite()&&it>=0f}
                    thermal=Signal(valid,if(valid==null)"unknown" else "available",now,24_000)
                }catch(e:Exception){thermal=Signal(state="unavailable:"+e.javaClass.simpleName)}
                nextThermal=SystemClock.elapsedRealtime()+12_000
            }
            val result=Reading(cpu.sample(context,now),gpu.sample(context,now),thermal)
            val status=listOf(result.cpu.state,result.gpu.state,result.thermal.state).joinToString("/")
            if(status!=state){state=status;Log.i("NLinkSystemCoop","headroom cpu/gpu/thermal="+status)}
            return result
        }
    }
}

/** Exactly one app-owned, periodic GL worker. Not MediaCodec, UI, reader, export, or shared pool. */
internal class MonitorWorkHints(private val context:Context,private val surface:Surface,
                                private val route:String,private val declaredFps:Int=0):Closeable {
    companion object {
        private val active=java.util.concurrent.atomic.AtomicInteger()
        fun activeSessions()=active.get()
    }
    private var backend:Backend?=null
    private var attempted=false
    private val eligible=SystemCoop.mode==SystemCoop.Mode.SYSTEM&&Build.VERSION.SDK_INT>=31
    private val cadence=Cadence(declaredFps)
    private var accepted=0L
    private var parts=0L
    private var totalOnly=0L
    private var target=0L

    /** Call only around upload/draw/swap; queue waits, analysis and source I/O are outside. */
    fun frame(render:()->Unit,present:()->Unit) {
        val sink=backend
        if(sink==null||sink.auto){render();present();return}
        val start=uptimeNs()
        val rich=Build.VERSION.SDK_INT>=35&&(accepted and 7L)==0L
        val cpu=if(rich)Debug.threadCpuTimeNanos() else -1L
        val query=if(rich)NativeMonitorHint.beginTimer() else 0
        if(query==0) {
            render();present()
            submit(sink,start,0,0)
            return
        }
        try {
            render()
            NativeMonitorHint.endTimer()
            present()
        } catch(e:Throwable){NativeMonitorHint.discardTimer(query);throw e}
        val gpu=NativeMonitorHint.finishTimer(query)
        submit(sink,start,Debug.threadCpuTimeNanos()-cpu,gpu)
    }
    private fun submit(sink:Backend,start:Long,cpu:Long,gpu:Long) {
        val total=uptimeNs()-start
        if(total<=0||start<=0)return
        // Both components must be measured for this frame and <= its total wall duration.
        val split=Build.VERSION.SDK_INT>=35&&cpu in 1..total&&gpu in 1..total
        try{
            sink.report(start,total,cpu,gpu,split)
            accepted++
            if(split)parts++ else totalOnly++
            if(accepted==1L)Log.i("NLinkSystemCoop","route=$route firstReport="+(if(split)"api35-components" else "total-only")+" tid="+Process.myTid())
        }catch(e:Exception){
            Log.w("NLinkSystemCoop","route=$route reportDisabled="+e.javaClass.simpleName)
            detach()
        }
    }

    /** Producer timestamps set cadence only; work and duration never use media PTS. */
    fun observed(pts:Long) {
        if(!eligible)return
        val period=cadence.observe(pts)
        if(period<=0)return
        if(!attempted){
            attempted=true
            backend=open(period,null)
            if(backend!=null)active.incrementAndGet()
            target=period
        }else if(abs(target-period)>target/12&&backend!=null){
            val old=backend
            if(old?.auto==true){detach();backend=open(period,true);if(backend!=null)active.incrementAndGet()}
            else try{old?.target(period)}catch(_:Exception){detach()}
            target=period
        }
    }
    private fun open(period:Long,preferAuto:Boolean?):Backend? {
        if(Build.VERSION.SDK_INT>=36&&preferAuto!=false&&surface.isValid){
            // The frame-rate vote belongs only to this actual output surface and lasts its lease.
            val voted=setFrameRate(period)
            if(voted) {
                val handle=NativeMonitorHint.open(surface,Process.myTid(),period)
                if(handle>0){
                    Log.i("NLinkSystemCoop","route=$route api36-auto=created periodNs=$period tid="+Process.myTid())
                    return Auto(handle)
                }
                setFrameRate(0)
                Log.i("NLinkSystemCoop","route=$route api36-auto=unavailable code=$handle")
            }
        }
        return try{
            Api31.open(context,period)?.also {
                Log.i("NLinkSystemCoop","route=$route api31-session=created tid="+Process.myTid()+" periodNs=$period")
            }?:run{Log.i("NLinkSystemCoop","route=$route api31-session=null");null}
        }catch(e:Exception){Log.i("NLinkSystemCoop","route=$route api31-session=unavailable "+e.javaClass.simpleName);null}
    }
    private fun setFrameRate(period:Long):Boolean = try {
        if(Build.VERSION.SDK_INT<30||!surface.isValid)false
        else {surface.setFrameRate(if(period>0)(1e9/period).toFloat() else 0f,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);true}
    }catch(_:IllegalStateException){false}catch(_:IllegalArgumentException){false}
    private fun detach(){
        val old=backend;backend=null
        if(old!=null){
            try{old.close()}catch(e:Exception){Log.w("NLinkSystemCoop","route=$route failed session release",e)}
            finally{active.decrementAndGet();if(old.auto)setFrameRate(0)}
        }
    }
    override fun close(){
        if(attempted)Log.i("NLinkSystemCoop","route=$route release auto="+(backend?.auto==true)+" reports=$accepted totalOnly=$totalOnly split=$parts")
        detach()
    }
    private fun uptimeNs():Long=if(Build.VERSION.SDK_INT>=35)Api35.now() else System.nanoTime()
    internal class Cadence(declared:Int){
        private var previous=0L
        private var run=0
        private var mean=0L
        private var stable=if(declared in 1..120)1_000_000_000L/declared else 0L
        fun observe(pts:Long):Long{
            if(pts<=0)return stable
            val delta=pts-previous
            if(previous==0L){previous=pts;return stable}
            if(delta<=0)return stable
            previous=pts
            if(delta !in 8_000_000..100_000_000){run=0;mean=0;return stable}
            if(mean==0L||abs(delta-mean)>mean/10){mean=delta;run=1}
            else{mean=(mean*3+delta)/4;run++}
            if(run>=5)stable=mean
            return stable
        }
    }
    private interface Backend:Closeable{
        val auto:Boolean get()=false
        fun report(start:Long,total:Long,cpu:Long,gpu:Long,split:Boolean){}
        fun target(period:Long){}
    }
    private class Auto(private val handle:Long):Backend{
        override val auto=true
        override fun close(){NativeMonitorHint.close(handle)}
    }
    @RequiresApi(31) private object Api31{
        fun open(context:Context,period:Long):Backend?{
            val s=context.getSystemService(PerformanceHintManager::class.java)
                ?.createHintSession(intArrayOf(Process.myTid()),period)?:return null
            return object:Backend {
                override fun report(start:Long,total:Long,cpu:Long,gpu:Long,split:Boolean){
                    if(split&&Build.VERSION.SDK_INT>=35)Api35.report(s,start,total,cpu,gpu)
                    else s.reportActualWorkDuration(total)
                }
                override fun target(period:Long){s.updateTargetWorkDuration(period)}
                override fun close(){s.close()}
            }
        }
    }
    @RequiresApi(35) private object Api35{
        fun now()=SystemClock.uptimeNanos()
        fun report(session:PerformanceHintManager.Session,start:Long,total:Long,cpu:Long,gpu:Long){
            session.reportActualWorkDuration(WorkDuration().apply {
                setWorkPeriodStartTimestampNanos(start)
                setActualTotalDurationNanos(total)
                setActualCpuDurationNanos(cpu)
                setActualGpuDurationNanos(gpu)
            })
        }
    }
}

internal object NativeMonitorHint {
    private val loaded by lazy { runCatching { System.loadLibrary("nlink_adpf") }.isSuccess }
    fun open(surface:Surface,tid:Int,period:Long):Long=if(loaded)openNative(surface,tid,period) else -1L
    fun close(handle:Long){ if(loaded)closeNative(handle) }
    fun beginTimer():Int=if(loaded)beginNative() else 0
    fun endTimer(){if(loaded)endNative()}
    fun finishTimer(query:Int):Long=if(loaded)finishNative(query) else -1
    fun discardTimer(query:Int){if(loaded)discardNative(query)}
    private external fun openNative(surface:Surface,tid:Int,period:Long):Long
    private external fun closeNative(handle:Long)
    private external fun beginNative():Int
    private external fun endNative()
    private external fun finishNative(query:Int):Long
    private external fun discardNative(query:Int)
}
