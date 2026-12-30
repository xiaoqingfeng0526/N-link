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
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import com.nikonlink.app.camera.liveview.LiveViewActivity
import com.nikonlink.app.camera.liveview.LiveViewFragment
import com.nikonlink.app.camera.liveview.video.*
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AfterFinalReplay:Instrumentation(){
    private var p=Bundle()
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);p=arguments?:Bundle();start()}
    private val now get()=SystemClock.elapsedRealtime()
    private fun main(b:()->Unit)=runOnMainSync(b)
    private val sdr=MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED)
    private val hlg=MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED)
    private fun <T:View> find(v:View,type:Class<T>):T?{
        if(type.isInstance(v))return type.cast(v)
        if(v is ViewGroup)for(i in 0 until v.childCount)find(v.getChildAt(i),type)?.let{return it}
        return null
    }
    private fun wait(ms:Long=9000,expected:String,cond:()->Boolean):Long{
        val n=now;while(now-n<ms){if(cond())return now-n;Thread.sleep(25)}
        error(expected)
    }
    private class Loop(bytes:ByteArray):InputStream(){
        private val seed=bytes
        private val all=bytes.copyOf()
        private val changes=ArrayList<Triple<Int,Int,Int>>()
        private val b=ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN)
        private var nFrames=0L;private var turn=0L;private var at=0
        init {
            var off=0
            while(off<all.size){
                val q=b.getInt(off+12);val pts=b.getInt(off+16)
                changes.add(Triple(off,q,pts));nFrames=q.toLong()
                off+=36+b.getInt(off+28)
            }
            require(off==all.size&&nFrames>0)
        }
        override fun read():Int{val tmp=ByteArray(1);return if(read(tmp,0,1)==1)(tmp[0].toInt() and 255) else -1}
        override fun read(buf:ByteArray,off:Int,len:Int):Int{
            if(len==0)return 0
            if(at==all.size){
                turn++;at=0
                for((i,q,p) in changes){
                    b.putInt(i+12,(q+nFrames*turn).toInt());b.putInt(i+16,(p+33333L*nFrames*turn).toInt())
                }
            }
            val n=minOf(len,all.size-at);all.copyInto(buf,off,at,at+n);at+=n;return n
        }
    }
    private fun packed(f:File):List<ByteArray>{
        val raw=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val all=ArrayList<ByteArray>()
        while(raw.hasRemaining()){
            val n=raw.int;check(n in 6..raw.remaining());all.add(ByteArray(n).also{raw.get(it)})
        }
        return all
    }
    override fun onStart(){
        val b=Bundle();var a:LiveViewActivity?=null;var release:()->Unit={};var tag=0L
        try{
            check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&android.os.Build.HARDWARE.contains("ranchu"))
            val root=File(targetContext.filesDir,"after-vfinal-fixtures")
            val kind=p.getString("mode")?:"gpu-avc"
            var ingress:HevcAccessUnits?=null
            var staged:Thread?=null
            val source=when(kind){
                "gpu-avc"->ShootingVideoSource.Nlv1Stream(ByteInput{Loop(File(root,"avc-sdr.nlv1").readBytes())},
                    Nlv1Descriptor(9,1,65536),1920,1080,true,sdr)
                "gpu-lut-control"->ShootingVideoSource.EncodedFile(File(root,"gpu-control-color.mp4"),VideoCodec.HEVC,320,180,sdr,true)
                "gpu-hevc"->ShootingVideoSource.EncodedFile(File(root,"motion-hevc-main.mp4"),VideoCodec.HEVC,320,180,sdr,true)
                "stream-hevc","stream-main10"->{
                    val high=kind=="stream-main10"
                    val all=packed(File(root,if(high)"motion-hlg-main10.aupack" else "motion-hevc-main.aupack"))
                    val q=HevcAccessUnits(70);ingress=q
                    staged=Thread({
                        var i=0
                        while(!Thread.currentThread().isInterrupted){
                            val data=all[i%all.size]
                            if(i!=24){q.offer(70L,i+1L,i*33333L,data,data.size)}
                            i++
                            try{Thread.sleep(33)}catch(_:InterruptedException){break}
                        }
                    },"test-live-hevc")
                    release={staged?.interrupt();q.close()}
                    ShootingVideoSource.EncodedLive(q,if(high)VideoCodec.HEVC_MAIN10 else VideoCodec.HEVC,320,180,if(high)hlg else sdr)
                }
                "geometry06","p010-geometry","bad-hlg","unknown-p010"->{
                    val ten=kind!="geometry06";val w=if(ten)320 else 1508;val h=if(ten)180 else 846
                    val yp=if(ten)672 else 1520;val cp=if(ten)704 else 1520
                    val offset=yp*h+(if(ten)64 else 0);val stride=if(ten)2 else 1
                    val spec=YuvSpec(w,h,if(ten)YuvFormat.P010 else YuvFormat.NV12,Plane(0,yp,stride),
                        Plane(offset,cp,stride*2),VisibleCrop(3,5,w-7,h-11),offset+cp*h/2,
                        when(kind){"bad-hlg"->sdr.copy(transfer=MonitorTransfer.HLG);"unknown-p010"->sdr.copy(transfer=MonitorTransfer.UNKNOWN)
                            else->if(ten)hlg else sdr},1,true)
                    val f=File(root,if(ten)"independent-p010-strides.yuv" else "standby06-synthetic-geometry.yuv")
                    ShootingVideoSource.RawFrames(ByteInput{f.inputStream()},spec,30,true,true)
                }
                else->error("Unknown isolated probe")
            }
            tag=ShootingVideoInput.select(source)
            val h=startActivitySync(Intent(targetContext,LiveViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveViewActivity
            a=h;staged?.start()
            fun f()=h.supportFragmentManager.fragments.first{it is LiveViewFragment} as LiveViewFragment
            fun stats():VideoFrameStats? {var s:VideoFrameStats?=null;main{s=f().testVideoStats()};return s}
            fun issue():String? {var s:String?=null;main{s=f().testVideoIssue()};return s}
            if(kind=="stream-main10"||kind=="bad-hlg"){
                wait(expected="Wrong metadata/unsupported codec was not reported"){issue()!=null}
                val why=checkNotNull(issue())
                check(if(kind=="bad-hlg")why.contains("HDR") else why.contains("decoder")||why.contains("tone map"))
                b.putString("stream","EXPECTED REJECTION "+kind+" "+why+" stats="+stats())
            }else{
                wait(expected="No frames in actual shooting: "+kind){(stats()?.framesRendered?:0)>6||issue()!=null}
                check(issue()==null){issue().orEmpty()}
                if(kind=="gpu-lut-control"){
                    main{f().testVideoAux(true)}
                    wait(expected="No GLSL image for controlled LUT"){(stats()?.gpuPreviewFrames?:0)>15}
                    fun color():Int{
                        var b:Bitmap?=null
                        main{b=h.window.decorView.findViewWithTag<TextureView>("nlink-encoded-preview")?.getBitmap(96,54)}
                        return checkNotNull(b).let{try{it.getPixel(48,27)}finally{it.recycle()}}
                    }
                    val raw=color();main{f().testGpuLook(true)};Thread.sleep(650);val adjusted=color()
                    main{f().testGpuLook(false)};Thread.sleep(650);val undone=color()
                    check(raw and 0xffffff>=0x101010&&raw!=adjusted&&raw==undone){"LUT not reversible meaningful color: "+listOf(raw,adjusted,undone).map(Integer::toHexString)}
                    b.putString("stream","GPU LUT CONTROL PASS before="+Integer.toHexString(raw)+" after="+Integer.toHexString(adjusted)+
                        " off="+Integer.toHexString(undone)+" stats="+stats())
                }else if(kind.startsWith("gpu")){
                    lateinit var before:VideoFrameStats;lateinit var after:VideoFrameStats
                    val cpu=android.os.Process.getElapsedCpuTime();val t=now
                    Thread.sleep(3000);before=checkNotNull(stats())
                    val plain=android.os.Process.getElapsedCpuTime()-cpu
                    val start=now;val cpu1=android.os.Process.getElapsedCpuTime()
                    main{f().testVideoAux(true);f().testGpuLook(true)}
                    val switching=wait(expected="GPU preview/LUT/analysis did not start"){var aux=false;main{aux=f().testVideoAuxReady()};
                        (stats()?.gpuPreviewFrames?:0)>8&&aux}
                    var sampled:Bitmap?=null
                    main{sampled=h.window.decorView.findViewWithTag<TextureView>("nlink-encoded-preview")?.getBitmap(96,54)}
                    val pixels=checkNotNull(sampled)
                    val seen=mutableSetOf<Int>()
                    for(y in 2 until 54 step 8)for(x in 2 until 96 step 8)seen.add(pixels.getPixel(x,y))
                    check(seen.size>4){"GLES visible texture lacks image data: "+seen.map(Integer::toHexString)+" "+stats()}
                    pixels.recycle()
                    Thread.sleep(2600);after=checkNotNull(stats())
                    val cost=android.os.Process.getElapsedCpuTime()-cpu1
                    val on=now-start
                    main{f().testVideoAux(false);f().testGpuLook(false)}
                    val back=wait(expected="No in-place return to direct surface"){(stats()?.switches?:0)>=2}
                    b.putString("stream","GPU ROUTE PASS "+kind+" plainCpuMs="+plain+" plainWallMs="+(start-t)+
                        " effectCpuMs="+cost+" effectWallMs="+on+" enableReadyMs="+switching+" returnMs="+back+
                        " distinctPixels="+seen.size+" baseline="+before+" active="+after+" final="+stats())
                }else{
                    Thread.sleep(2200)
                    val actual=checkNotNull(stats())
                    check(actual.framesRendered>=16){"Underlying monitor frames did not sustain: "+actual+" channel="+ingress?.stats()}
                    if(kind=="stream-hevc")check(actual.missing>0&&actual.rejected>0)
                    if(kind=="unknown-p010")check(actual.output.contains("unknown")&&!actual.output.contains("HLG"))
                    if(kind=="p010-geometry")check(actual.output.contains("SDR"))
                    if(kind=="geometry06"||kind=="p010-geometry"){
                        var surface:SurfaceView?=null
                        main{surface=find(h.window.decorView,SurfaceView::class.java)}
                        val bmp=Bitmap.createBitmap(90,60,Bitmap.Config.ARGB_8888)
                        val l=CountDownLatch(1);var outcome=-1
                        PixelCopy.request(checkNotNull(surface),bmp,{outcome=it;l.countDown()},Handler(Looper.getMainLooper()))
                        check(l.await(2,TimeUnit.SECONDS)&&outcome==PixelCopy.SUCCESS)
                        val points=(1..4).map{ i->bmp.getPixel(i*17, i*11) }
                        check(points.toSet().size>1)
                        b.putString("geometryPixels",points.map{Integer.toHexString(it)}.toString())
                        bmp.recycle()
                    }
                    b.putString("stream","ACTUAL REPLAY PASS "+kind+" channel="+ingress?.stats()+" stats="+actual)
                }
            }
            finish(Activity.RESULT_OK,b)
        }catch(t:Throwable){b.putString("stream","REPLAY FAIL "+android.util.Log.getStackTraceString(t));finish(Activity.RESULT_CANCELED,b)}
        finally{release();if(tag>0)ShootingVideoInput.revoke(tag);a?.let{z->main{z.finish()}}}
    }
}

