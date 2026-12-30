package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import com.nikonlink.app.camera.liveview.LiveViewFragment
import com.nikonlink.app.camera.liveview.video.*
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AfterFinalIntegration:Instrumentation(){
    private var args=Bundle()
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);args=arguments?:Bundle();start()}
    private val now get()=SystemClock.elapsedRealtime()
    private fun await(ms:Long=6000,desc:String,check:()->Boolean):Long{
        val from=now
        while(now-from<ms){if(check())return now-from;Thread.sleep(25)}
        error(desc)
    }
    private fun onMain(b:()->Unit){if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())b() else runOnMainSync(b)}
    private fun legacy(host:MainActivity):LiveViewFragment?{
        var f:LiveViewFragment?=null
        onMain{f=host.supportFragmentManager.findFragmentByTag("shooting") as? LiveViewFragment};return f
    }
    private val spec=YuvSpec(64,48,YuvFormat.NV12,Plane(0,80,1),Plane(80*48,80,2),
        VisibleCrop(3,1,57,43),80*72,MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED))
    private val live=AtomicLong();private val peak=AtomicLong();private val acquired=AtomicLong();private val freed=AtomicLong()
    private val oldOffers=AtomicLong();private val lowHints=mutableListOf<Int>()
    private val fail=AtomicBoolean(false);private val slow=AtomicBoolean(false);private val startedSlow=AtomicBoolean(false)
    private val synthetic=object:CameraMonitorProvider{
        override fun acquire(req:MonitorAcquire):MonitorLease{
            if(slow.getAndSet(false)){
                startedSlow.set(true)
                val deadline=SystemClock.elapsedRealtime()+500
                while(SystemClock.elapsedRealtime()<deadline)try{Thread.sleep(20)}catch(_:InterruptedException){}
            }
            if(fail.getAndSet(false))throw IOException("Fixture negotiation denied")
            acquired.incrementAndGet();val n=live.incrementAndGet();peak.updateAndGet{maxOf(it,n)}
            val pipe=LatestRawFrames(req.readerGeneration,spec)
            val producer=Thread({
                var sequence=1L
                val bytes=ByteArray(spec.byteSize){128.toByte()}
                while(!Thread.currentThread().isInterrupted){
                    for(y in 0 until spec.height)for(x in 0 until spec.width)
                        bytes[y*80+x]=(16+((x*3+y*2+sequence)%219)).toByte()
                    if(!pipe.offer(req.readerGeneration-1,sequence,bytes))oldOffers.incrementAndGet()
                    if(!pipe.offer(req.readerGeneration,sequence++,bytes))break
                    try{Thread.sleep(33)}catch(_:InterruptedException){break}
                }
            },"fixture-camera").apply{start()}
            val open=AtomicBoolean()
            val s=ShootingVideoSource.RawFrames(ByteInput{
                if(!open.compareAndSet(false,true))throw IOException("synthetic lease double-open")
                pipe.stream()
            },spec,30,false,false)
            return MonitorLease(s){
                pipe.close();producer.interrupt()
                while(producer.isAlive)try{producer.join()}catch(_:InterruptedException){}
                freed.incrementAndGet();live.decrementAndGet()
            }
        }
        override fun onLeaving(rateHint:Int):Boolean{
            synchronized(lowHints){lowHints.add(rateHint)};return false // no physical low-rate capability presumed
        }
    }
    override fun onStart(){
        val result=Bundle();var host:MainActivity?=null;var key=0L
        var oldFps:Int?=null
        try{
            check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&android.os.Build.HARDWARE.contains("ranchu"))
            val h=startActivitySync(Intent(targetContext,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_REMOTE)) as MainActivity
            host=h
            await(desc="Actual shooting tab did not resume"){
                var ready=false;onMain{ready=(h.supportFragmentManager.findFragmentByTag("shooting") as? LiveViewFragment)
                    ?.let{it.isResumed&&!it.isHidden}==true};ready
            }
            val l=checkNotNull(legacy(h))
            oldFps=l.settings.liveViewFps
            onMain{l.settings.liveViewFps=30}
            fun current()=checkNotNull(legacy(h))
            fun frames():Long{var n=0L;onMain{n=current().testVideoStats()?.framesRendered?:0L};return n}
            fun issue():String?{var e:String?=null;onMain{e=current().testVideoIssue()};return e}
            fun fresh(n:Long):Long=try{await(desc="New generation never rendered"){
                acquired.get()>n&&frames()>=2&&issue()==null
            }}catch(e:Exception){
                var snap="";onMain{
                    val l=current();snap="fragment="+l.lifecycle.currentState+" hidden="+l.isHidden+
                    " route="+l.testVideoSource()+" status="+l.testVideoStats()+" issue="+l.testVideoIssue()
                }
                error(e.message+" nearby acquisitions="+acquired.get()+" released="+freed.get()+" active="+live.get()+" "+snap)
            }
            fun active(flag:Boolean)=onMain{current().testSetMonitor(flag)}
            fun attach(){key=ShootingCameraMonitor.attach(synthetic,57,43)}
            check(ShootingVideoInput.source()==null)
            attach();val initialMs=fresh(0)
            val samples=mutableListOf<String>()
            repeat(20){j->
                if(j==10)onMain{current().settings.liveViewFps=15}
                val base=acquired.get()
                when(j%5){
                    0->{active(false);await(desc="Stop did not release"){live.get()==0L};active(true)
                        samples.add("pause-resume="+fresh(base))}
                    1->{onMain{h.switchToTab(MainActivity.TAB_ALBUM)}
                        await(desc="Gallery hide left a reader"){live.get()==0L}
                        val t=now;onMain{h.switchToTab(MainActivity.TAB_REMOTE)}
                        fresh(base);samples.add("actual gallery return="+(now-t))}
                    2->{val before=frames()
                        onMain{h.requestedOrientation=if(j%2==0)android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT}
                        val interval=await(desc="Rotation stuck"){frames()>2&&(acquired.get()>base||frames()>before)}
                        samples.add("rotation="+interval)}
                    3->{onMain{current().testDisplayPolicy("HDR")}
                        Thread.sleep(180);onMain{current().testDisplayPolicy("SDR")}
                        val before=frames();samples.add("HDR/SDR SDR-display="+await(desc="Policy transition stalled"){frames()>before||acquired.get()>base&&frames()>2})}
                    else->{ShootingCameraMonitor.detach(key);await(desc="Detach reader"){live.get()==0L};attach()
                        samples.add("disconnect-reconnect="+fresh(base))}
                }
            }
            active(false);await(desc="Stable close"){live.get()==0L}
            fail.set(true);active(true)
            await(desc="Failed negotiation not surfaced"){issue()?.contains("negotiation denied")==true}
            active(false);Thread.sleep(120);val base=acquired.get();active(true);fresh(base)
            active(false);await(desc="Close before late acquisition"){live.get()==0L}
            slow.set(true);active(true)
            await(desc="Slow callback not armed"){startedSlow.get()}
            val lateStart=MonitorOwnership.stale.get()
            val old=key;attach()
            ShootingCameraMonitor.detach(old)
            await(desc="Late lease did not get rejected"){MonitorOwnership.stale.get()>=lateStart+2L}
            val hit=await(desc="Fresh replacement did not take screen"){frames()>=2&&issue()==null&&live.get()==1L}
            onMain{h.moveTaskToBack(true)}
            val background=await(desc="App background left a raw reader"){live.get()==0L}
            ShootingCameraMonitor.detach(key)
            await(desc="Final reader still alive"){live.get()==0L}
            check(peak.get()==1L&&acquired.get()==freed.get()&&oldOffers.get()>0)
            if(oldFps!=null)onMain{current().settings.liveViewFps=oldFps!!}
            result.putString("stream","OWNERSHIP 20 PASS enterBeforeAttachMs="+initialMs+
                " peakReaders="+peak.get()+" acquisitions="+acquired.get()+" released="+freed.get()+
                " globalLeasePeak="+MonitorOwnership.peak.get()+" stale="+MonitorOwnership.stale.get()+
                " refusedOldFrames="+oldOffers.get()+" lateRecoveryMs="+hit+" backgroundReleaseMs="+background+" idleHints="+lowHints+" transitionsMs="+samples)
            finish(Activity.RESULT_OK,result)
        }catch(t:Throwable){result.putString("stream","OWNERSHIP FAIL "+android.util.Log.getStackTraceString(t));finish(Activity.RESULT_CANCELED,result)}
        finally{ host?.let{h->oldFps?.let{v->runCatching{onMain{(h.supportFragmentManager.findFragmentByTag("shooting") as? LiveViewFragment)?.settings?.liveViewFps=v}}}}
            if(key>0)ShootingCameraMonitor.detach(key);host?.let{h->onMain{h.finish()}} }
    }
}

