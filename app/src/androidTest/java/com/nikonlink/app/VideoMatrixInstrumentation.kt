package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import com.nikonlink.app.camera.liveview.LiveViewActivity
import com.nikonlink.app.camera.liveview.LiveViewFragment
import com.nikonlink.app.camera.liveview.video.*
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

/** Diagnostic companion for the exact frozen production APK. Only private test emulator. */
class VideoMatrixInstrumentation:Instrumentation(){
    private var params=Bundle()
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);params=arguments?:Bundle();start()}
    private fun surface(view:View):SurfaceView?{
        if(view is SurfaceView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)surface(view.getChildAt(i))?.let{return it}
        return null
    }
    private fun find(host:LiveViewActivity):LiveViewFragment=
        host.supportFragmentManager.fragments.first{it is LiveViewFragment} as LiveViewFragment
    private data class Patch(val y:Int,val u:Int,val v:Int)
    private val patches=listOf(Patch(91,205,117),Patch(107,99,213),Patch(155,44,92),Patch(185,146,49))
    private fun index(x:Int,y:Int,w:Int,h:Int)=(if(x>=w/2)1 else 0)+(if(y>=h/2)2 else 0)
    private fun rgb(p:Patch,limited:Boolean):List<Int>{
        val y=(p.y-(if(limited)16 else 0))/(if(limited)219.0 else 255.0)
        val u=(p.u-128)/(if(limited)224.0 else 255.0)
        val v=(p.v-128)/(if(limited)224.0 else 255.0)
        val r=y+1.5748*v;val b=y+1.8556*u
        val green=(y-.2126*r-.0722*b)/.7152
        return listOf(r,green,b).map{(it.coerceIn(0.0,1.0)*255).roundToInt()}
    }
    private fun pixels(v:SurfaceView):Bitmap{
        val b=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
        val done=CountDownLatch(1);val result=AtomicInteger(-1)
        runOnMainSync{PixelCopy.request(v,b,{state->result.set(state);done.countDown()},Handler(Looper.getMainLooper()))}
        check(done.await(2,TimeUnit.SECONDS)&&result.get()==PixelCopy.SUCCESS){"Own Surface sample failed: "+result}
        return b
    }
    private fun runCase(vu:Boolean,limited:Boolean,turn:Int,mirror:Boolean,generation:Long):String{
        val w=if(vu)64 else 96;val h=if(vu)48 else 64
        val row=w+16
        val yOff=16;val uvOff=yOff+row*h+17
        val crop=VisibleCrop(3,5,w-7,h-9)
        val bytes=ByteArray(uvOff+row*h/2){0xff.toByte()}
        for(y in 0 until h)for(x in 0 until w)bytes[yOff+y*row+x]=patches[index(x,y,w,h)].y.toByte()
        for(y in 0 until h/2)for(x in 0 until w/2){
            val p=patches[index(x*2,y*2,w,h)]
            bytes[uvOff+y*row+x*2]=(if(vu)p.v else p.u).toByte()
            bytes[uvOff+y*row+x*2+1]=(if(vu)p.u else p.v).toByte()
        }
        val actualRead=AtomicLong();val opens=AtomicLong()
        val inp=ByteInput{
            opens.incrementAndGet()
            object:ByteArrayInputStream(bytes){
                override fun read(b:ByteArray,off:Int,len:Int):Int{
                    val n=super.read(b,off,len)
                    if(n>0)actualRead.addAndGet(n.toLong())
                    return n
                }
            }
        }
        val fmt=YuvSpec(w,h,if(vu)YuvFormat.NV21 else YuvFormat.NV12,Plane(yOff,row,1),Plane(uvOff,row,2),
            crop,bytes.size,MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,
                if(limited)MonitorRange.LIMITED else MonitorRange.FULL),turn,mirror)
        ShootingVideoInput.bind(generation,ShootingVideoSource.RawFrames(inp,fmt,30,true,true))
        var host:LiveViewActivity?=null
        try{
            val a=startActivitySync(Intent(targetContext,LiveViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveViewActivity
            host=a
            fun inspect():Pair<SurfaceView?,Long>{
                var v:SurfaceView?=null;var n=0L
                runOnMainSync{v=surface(a.window.decorView);n=find(a).testVideoStats()?.framesRendered?:0L}
                return v to n
            }
            val deadline=SystemClock.elapsedRealtime()+5500
            var sample=inspect()
            while(SystemClock.elapsedRealtime()<deadline&&(sample.second<12||sample.first==null)){Thread.sleep(100);sample=inspect()}
            check(sample.second>=12){"No padded frame in actual shooting host"}
            val b=pixels(requireNotNull(sample.first));var worst=0;val matrix=ArrayList<String>()
            try{for(fy in listOf(.22,.78))for(fx in listOf(.22,.78)){
                val sx=when(turn){1->fy;2->1-fx;3->1-fy;else->fx}.let{if(mirror)1-it else it}
                val sy=when(turn){1->1-fx;2->1-fy;3->fx;else->fy}
                val exp=rgb(patches[index(crop.x+(crop.width*sx).toInt(),crop.y+(crop.height*sy).toInt(),w,h)],limited)
                val packed=b.getPixel((fx*96).toInt(),(fy*96).toInt())
                val seen=listOf((packed ushr 16)and 255,(packed ushr 8)and 255,packed and 255)
                worst=maxOf(worst,exp.indices.maxOf{abs(exp[it]-seen[it])})
                matrix.add(exp.toString()+"→"+seen)
            }}finally{b.recycle()}
            check(worst<=3){"Odd crop/padding/orientation/chroma/range maximum error "+worst+" "+matrix}
            var hiddenDelta=-1L;var resumedDelta=-1L
            if(vu){
                runOnMainSync{a.supportFragmentManager.beginTransaction().hide(find(a)).commitNow()}
                Thread.sleep(550);val stopped=actualRead.get();Thread.sleep(480)
                hiddenDelta=actualRead.get()-stopped;check(hiddenDelta==0L){"Input still reads while the real fragment is hidden"}
                runOnMainSync{a.supportFragmentManager.beginTransaction().show(find(a)).commitNow()}
                Thread.sleep(980);resumedDelta=actualRead.get()-stopped
                check(resumedDelta>bytes.size*8){"Source did not resume after return"}
            }
            return "PASS "+fmt.format+" "+w+"x"+h+" crop="+crop+" stride="+row+" turn="+turn+" mirror="+mirror+
                " "+fmt.color.range+" maxRGB="+worst+" matrix="+matrix+" inputHiddenBytes="+hiddenDelta+
                " inputResumedBytes="+resumedDelta+" replayOpens="+opens.get()
        }finally{
            ShootingVideoInput.revoke(generation)
            host?.let{a->runOnMainSync{a.finish()}}
            waitForIdleSync()
        }
    }

    private fun pressure(variant:String,goal:String):String {
        check(variant in setOf("F","F-resume","F-resume-fail"))
        val w=320;val h=180;val cap=w*h*3/2
        val fixture=ByteArray(cap){i->if(i>=w*h)128.toByte() else (16+(i/6)%210).toByte()}
        val readN=AtomicLong(0);val opened=AtomicLong(0);val jitter=AtomicLong(0)
        val input=ByteInput {
            val n=opened.incrementAndGet()
            if(n%5==0L&&SystemClock.elapsedRealtime()<jitter.get())Thread.sleep(210)
            object:ByteArrayInputStream(fixture){
                override fun read(b:ByteArray,off:Int,len:Int):Int {
                    val got=super.read(b,off,len)
                    if(got>0)readN.addAndGet(got.toLong())
                    return got
                }
            }
        }
        val generation=SystemClock.elapsedRealtime().coerceAtLeast(1)
        val fmt=YuvSpec(w,h,YuvFormat.NV12,Plane(0,w,1),Plane(w*h,w,2),VisibleCrop(0,0,w,h),
            cap,MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED))
        ShootingVideoInput.bind(generation,ShootingVideoSource.RawFrames(input,fmt,30,true,true))
        var host:LiveViewActivity?=null
        try{
            host=startActivitySync(Intent(targetContext,LiveViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveViewActivity
            val a=checkNotNull(host)
            fun renders():Long {
                var r=0L;runOnMainSync{r=find(a).testVideoStats()?.framesRendered?:0};return r
            }
            val until=SystemClock.elapsedRealtime()+6500
            while(SystemClock.elapsedRealtime()<until&&renders()<20)Thread.sleep(75)
            val before=renders();check(before>=20)
            val comp=(targetContext.applicationContext as dagger.hilt.internal.GeneratedComponentManager<*>).generatedComponent()
            fun get(k:String)=((comp.javaClass.getDeclaredField(k).apply{isAccessible=true}.get(comp)) as javax.inject.Provider<*>).get()
            val transfer=get("provideTransferManagerProvider") as com.nikonlink.app.camera.gallery.TransferManager
            val finishStore=get("finishStoreProvider") as com.nikonlink.app.camera.gallery.studio.finish.FinishStore
            if(goal!="steady")jitter.set(SystemClock.elapsedRealtime()+if(goal=="persistent")18000L else 2600L)
            val settings=Bundle().apply{
                if(params.getString("preTap")=="1")putString("preTap","1")
                putString("perf",variant);putString("set","45");putString("count","1");putString("jobs","1")
                putString("gpuFixtures","1");putString("intervalMs","0");putString("fixedRecipe","1")
                if(goal!="steady")putString("admission","injected-live-yuv")
            }
            val t=SystemClock.elapsedRealtime()
            val report=kotlinx.coroutines.runBlocking{PerfQueueScenarios.run(transfer,finishStore,settings)}
            val elapsed=SystemClock.elapsedRealtime()-t
            val during=renders()-before;Thread.sleep(2500);val tail=renders()-before-during
            check(during>0&&tail>0)
            return "LIVE PRESSURE "+goal+" "+variant+" appInputBytes="+readN.get()+" overlapFrames="+during+
                " tailFrames="+tail+" totalMs="+elapsed+"\n"+report
        } finally {
            ShootingVideoInput.revoke(generation);host?.let{a->runOnMainSync{a.finish()}};waitForIdleSync()
        }
    }

    private fun p010Colors(generation:Long):String{
        val w=96;val h=64;val pitch=w*2+24;val off=16;val uv=off+pitch*h+16
        val bytes=ByteArray(uv+pitch*h/2){0x3f}
        val bars=listOf(Patch(329,668,491),Patch(517,435,636),Patch(713,416,536),Patch(835,585,505))
        fun set(pos:Int,v:Int){val word=v shl 6;bytes[pos]=word.toByte();bytes[pos+1]=(word ushr 8).toByte()}
        for(y in 0 until h)for(x in 0 until w)set(off+y*pitch+x*2,bars[index(x,y,w,h)].y)
        for(y in 0 until h/2)for(x in 0 until w/2){
            val p=bars[index(x*2,y*2,w,h)];set(uv+y*pitch+x*4,p.u);set(uv+y*pitch+x*4+2,p.v)
        }
        val fmt=YuvSpec(w,h,YuvFormat.P010,Plane(off,pitch,2),Plane(uv,pitch,4),
            VisibleCrop(1,3,w-4,h-7),bytes.size,MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,
                MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED))
        fun expected(p:Patch):List<Int> {
            val y=(p.y-64)/876.0;val u=(p.u-512)/896.0;val v=(p.v-512)/896.0
            val r=y+1.4746*v;val b=y+1.8814*u;val green=(y-.2627*r-.0593*b)/.678
            fun hlg(v:Double):Double{
                val f=v.coerceIn(0.0,1.0)
                return if(f<=.5) f*f/3 else (Math.exp((f-.55991073)/.17883277)+.28466892)/12.0
            }
            val x=hlg(r);val l=hlg(green);val z=hlg(b)
            val a=doubleArrayOf(1.660491*x-.587641*l-.07285*z,-.12455*x+1.1329*l-.00835*z,-.01815*x-.10058*l+1.11873*z)
                .map{it.coerceAtLeast(0.0)}
            val den=.32+.2126*a[0]+.7152*a[1]+.0722*a[2]
            return a.map{(255*Math.pow((it/den).coerceIn(0.0,1.0),.454545)).roundToInt()}
        }
        ShootingVideoInput.bind(generation,ShootingVideoSource.RawFrames(ByteInput{ByteArrayInputStream(bytes)},fmt,30,true,true))
        var host:LiveViewActivity?=null
        try{
            val a=startActivitySync(Intent(targetContext,LiveViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveViewActivity
            host=a
            val wait=SystemClock.elapsedRealtime()+5500
            var v:SurfaceView?=null;var n=0L;var diag=""
            while(SystemClock.elapsedRealtime()<wait&&n<12){
                runOnMainSync{v=surface(a.window.decorView);val s=find(a).testVideoStats();n=s?.framesRendered?:0L;diag=s?.output.orEmpty()}
                Thread.sleep(80)
            }
            check(n>=12&&diag.contains("SDR")&&!diag.contains("HLG EGL")){"Not the actual SDR fallback: "+diag}
            val b=pixels(requireNotNull(v));val entries=ArrayList<String>();var max=0
            try{for((i,p) in bars.withIndex()){
                val at=b.getPixel(if(i%2==0)21 else 74,if(i<2)21 else 74)
                val seen=listOf((at ushr 16)and 255,(at ushr 8)and 255,at and 255)
                val want=expected(p)
                max=maxOf(max,seen.indices.maxOf{abs(seen[it]-want[it])});entries.add(want.toString()+"→"+seen)
            }}finally{b.recycle()}
            check(max<=3){"P010 BT2020/HLG to SDR differences="+entries}
            return "PASS P010 padded odd crop, four synthetic chromatic patches (incl. warm swatch), actual SDR tone map maxRGB="+max+" "+entries
        }finally{
            ShootingVideoInput.revoke(generation);host?.let{a->runOnMainSync{a.finish()}};waitForIdleSync()
        }
    }

    override fun onStart(){
        val result=Bundle()
        try{
            check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&android.os.Build.HARDWARE.contains("ranchu"))
            val start=SystemClock.elapsedRealtime().coerceAtLeast(1)
            val option=params.getString("perf")
            result.putString("stream",if(option==null)runCase(true,true,1,true,start)+"\n"+runCase(false,false,3,false,start+1)+"\n"+p010Colors(start+2)
                else pressure(option,params.getString("pressure")?:"short"))
            finish(Activity.RESULT_OK,result)
        }catch(e:Throwable){
            result.putString("stream","MATRIX FAIL "+android.util.Log.getStackTraceString(e))
            finish(Activity.RESULT_CANCELED,result)
        }
    }
}

