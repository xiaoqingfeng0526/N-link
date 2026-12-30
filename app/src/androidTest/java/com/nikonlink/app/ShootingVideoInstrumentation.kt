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
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import com.nikonlink.app.camera.gallery.TransferManager
import com.nikonlink.app.camera.gallery.studio.finish.FinishStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Actual shooting Activity entry: this runner is intentionally emulator-only. */
class ShootingVideoInstrumentation:Instrumentation() {
    private var args=Bundle()
    /** A labelled synthetic loop; payload unchanged, synthetic session sequence and low PTS advanced per cycle. */
    private class WireLoop(private val bytes:ByteArray):InputStream(){
        private val headers=mutableListOf<Int>()
        private val array=bytes.copyOf()
        private val b=ByteBuffer.wrap(array).order(ByteOrder.LITTLE_ENDIAN)
        private var at=0
        private var period=0L
        private var last=0
        init {
            var n=0
            while(n<array.size){headers+=n;last=b.getInt(n+12);n+=36+b.getInt(n+28)}
            require(n==array.size&&last>0)
        }
        private fun next(){
            period++
            for(i in headers){
                val original=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(i+12,(original.getInt(i+12)+period*last).toInt())
                b.putInt(i+16,(original.getInt(i+16)+period*last*33333L).toInt())
            }
            at=0
        }
        override fun read():Int{if(at==array.size)next();return array[at++].toInt() and 255}
        override fun read(dst:ByteArray,off:Int,len:Int):Int{
            if(len==0)return 0
            if(at==array.size)next()
            val n=minOf(len,array.size-at);array.copyInto(dst,off,at,at+n);at+=n;return n
        }
    }
    private fun globals():Pair<FinishStore,TransferManager>{
        val comp=(targetContext.applicationContext as dagger.hilt.internal.GeneratedComponentManager<*>).generatedComponent()
        fun get(k:String)=((comp.javaClass.getDeclaredField(k).apply{isAccessible=true}.get(comp)) as javax.inject.Provider<*>).get()
        return get("finishStoreProvider") as FinishStore to get("provideTransferManagerProvider") as TransferManager
    }
    private fun sampleState(host:LiveViewActivity):VideoFrameStats? {
        var s:VideoFrameStats?=null
        runOnMainSync {s=(host.supportFragmentManager.fragments.firstOrNull{it is LiveViewFragment} as? LiveViewFragment)?.testVideoStats()}
        return s
    }
    /** Keeps the ordinary shooting Activity alive while replacing the authorized local replay binding. */
    private fun p5StopAndRebind(host:LiveViewActivity,old:Long,source:ShootingVideoSource):String{
        fun await(label:String,budget:Long=7000L,check:()->Boolean){
            val until=SystemClock.elapsedRealtime()+budget
            do{if(check())return;Thread.sleep(25)}while(SystemClock.elapsedRealtime()<until)
            error("P5 lifecycle timeout "+label)
        }
        val pressure=com.nikonlink.app.camera.gallery.studio.finish.ExportPressure
        val lockedRead=pressure.javaClass.getDeclaredMethod("monitor").apply{isAccessible=true}
        fun verdict():Pair<*,*> = lockedRead.invoke(pressure) as Pair<*,*>
        fun actualSource():ShootingVideoSource?{
            var value:ShootingVideoSource?=null
            runOnMainSync{
                value=(host.supportFragmentManager.fragments.firstOrNull{it is LiveViewFragment}
                    as? LiveViewFragment)?.testVideoSource()
            }
            return value
        }
        await("old actual callbacks"){(sampleState(host)?.framesRendered?:0)>=25&&verdict().first==true}
        val before=sampleState(host)!!.framesRendered
        ShootingVideoInput.revoke(old)
        await("stop detaches real source"){actualSource()==null&&ShootingVideoInput.source()==null}
        val gotStop=SystemClock.elapsedRealtime()
        await("inactive clock window",1800){verdict()==(false to false)}
        val faded=SystemClock.elapsedRealtime()-gotStop
        check(faded<=1600){"Stale monitor gate did not expire "+faded}
        var replacement=0L
        try{
            replacement=ShootingVideoInput.select(source)
            check(replacement>old)
            ShootingVideoInput.revoke(old) // a late message from the closed owner must not kill the new one
            await("new source and callback"){actualSource()===source&&
                (sampleState(host)?.framesRendered?:0)>=24&&verdict().first==true}
            check(ShootingVideoInput.source()===source)
            val after=sampleState(host)!!
            check(after.errors.toInt()==0)
            return "P5 STOP REBIND PASS pre="+before+" new="+after.framesRendered+
                " passiveWaitMs="+faded+" old="+old+" replacement="+replacement+" stats="+after
        }finally{if(replacement!=0L)ShootingVideoInput.revoke(replacement)}
    }

    private fun resourceProbe():String {
        val h=runCatching { java.io.File("/proc/self/status").useLines { lines ->
            lines.filter { line -> listOf("VmRSS:","VmHWM:","VmSwap:").any(line::startsWith) }
                .joinToString(","){it.replace(Regex("\\s+")," ")}
        } }.getOrDefault("rss-unavailable")
        val thermal=if(android.os.Build.VERSION.SDK_INT>=29)
            targetContext.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus else null
        return "{"+h+";nativeMallocBytes="+android.os.Debug.getNativeHeapAllocatedSize()+";thermalStatus="+thermal+"}"
    }

    private fun executeWorkload(host:LiveViewActivity,root:File,kind:String,runArgs:Bundle=args):String {
        var initial:VideoFrameStats?=null;var t=SystemClock.elapsedRealtime()
        while(SystemClock.elapsedRealtime()-t<8500){
            initial=sampleState(host);if((initial?.framesRendered?:0)>9)break;Thread.sleep(60)
        }
        check((initial?.framesRendered?:0)>9){"No real monitor frames before workload"}
        Thread.sleep(2400)
        val before=sampleState(host)!!
        val exact=kind=="bench-avc"&&runArgs.getString("p5ExactWindow")=="1"
        val resourceBefore=resourceProbe()
        val start=SystemClock.elapsedRealtime()
        val cpu0=android.os.Process.getElapsedCpuTime()
        val mode=runArgs.getString("workload")
        val trail=if(mode=="arrival"){
            val file=File(root,"r2-24-exif1.jpg")
            check(file.isFile)
            // Deliberately just local ingress/copy. Real export case below uses CaptureReadPort.
            var bytes=0L
            repeat(10){
                val saved=File.createTempFile("arrival-replay-",".jpg",targetContext.cacheDir)
                try{
                    file.inputStream().use { i->saved.outputStream().use{bytes+=i.copyTo(it)} }
                    check(saved.length()==file.length())
                    Thread.sleep(500)
                }finally{saved.delete()}
            }
            "MOCK ARRIVAL only local copies=10 bytes="+bytes
        }else {
            val (store,transfer)=globals()
            val settings=Bundle(runArgs).apply{
                putString("p5ExactWindow",if(exact)"1" else "0")
                putString("monitor","0");putString("count",runArgs.getString("count")?:"10");putString("jobs",runArgs.getString("jobs")?:"3")
                putString("gpuFixtures","1");putString("intervalMs","320");putString("fixedRecipe","1")
            }
            runBlocking {PerfQueueScenarios.run(transfer,store,settings)}
        }
        val drainedAt=SystemClock.elapsedRealtime()
        val resourceAtDrain=resourceProbe()
        val last=sampleState(host)!!
        Thread.sleep(2400);val after=sampleState(host)!!
        check(last.framesRendered>before.framesRendered&&after.framesRendered>last.framesRendered) {
            "Monitor did not cover the last MediaStore publication or post-idle interval: $before / $last / $after"
        }
        return "SHOOTING OVERLAP PASS mode="+mode+" source="+kind+" workloadMs="+(drainedAt-start)+
            " cpuThroughTailMs="+(android.os.Process.getElapsedCpuTime()-cpu0)+" preIdleFrames="+
            (before.framesRendered-(initial?.framesRendered?:0))+" duringFrames="+(last.framesRendered-before.framesRendered)+
            " tailFrames="+(after.framesRendered-last.framesRendered)+ " before="+before+" atDrain="+last+" end="+after+
            " resourceBefore="+resourceBefore+" resourceAtDrain="+resourceAtDrain+"\n"+trail
    }
    private fun reviewLong(host:LiveViewActivity,root:File,kind:String):String{
        require(kind=="bench-avc"&&Review04Avc.pending())
        // The isolated test Activity owns only its own window. No device setting changes.
        runOnMainSync{host.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
        val initialDeadline=SystemClock.elapsedRealtime()+9000L
        while((sampleState(host)?.framesRendered?:0)<15&&SystemClock.elapsedRealtime()<initialDeadline)Thread.sleep(80)
        check((sampleState(host)?.framesRendered?:0)>=15L){"AVC did not render before 30-minute timed interval"}
        fun bridge(label:String){
            val before=System.nanoTime()
            val boot=SystemClock.elapsedRealtimeNanos()
            val after=System.nanoTime()
            Review04Avc.event("timing09Bridge "+label+" mono_low_ns="+before+" mono_high_ns="+after+" boot_ns="+boot)
        }
        val start=SystemClock.elapsedRealtime();val end=start+1_814_000L
        bridge("start")
        Review04Avc.event("timed-start "+resourceProbe())
        val readyLong=args.getString("readyLong")=="1"
        val programs=if(readyLong)listOf("aes05-z8-combined","aes05-public-originals","aes05-z8-combined","aes05-public-originals","aes05-z8-combined")
            else listOf("p4-raw-guide","45local4","p5-portrait-originals","24full","p4-raw-guide","45local4","p5-portrait-originals")
        val work=ArrayList<String>()
        var bad=0
        val unstarted=ArrayList<String>()
        for((i,set) in programs.withIndex()){
            val launch=start+i*254_000L
            while(SystemClock.elapsedRealtime()<launch)Thread.sleep(minOf(500L,launch-SystemClock.elapsedRealtime()).coerceAtLeast(1))
            if(SystemClock.elapsedRealtime()>end-22000L){
                unstarted.addAll(programs.drop(i));break
            }
            val opts=Bundle(args).apply{
                putString("set",set);putString("workload","auto");putString("p5ExactWindow","1")
                putString("longKeepFailure","1")
                putString("jobs",if(set=="p4-raw-guide")"1" else "3")
                putString("count",when(set){"p4-raw-guide"->"1";"p5-portrait-originals"->"10";"45local4"->"2";else->"4"})
                putString("perf",if(set=="45local4")"F-local-gpu" else "F")
                if(set=="p4-raw-guide"){putString("expected","8288x5520");putString("bandRows","96")}
                if(set=="p5-portrait-originals")putString("allFaces","1")
                if(readyLong){
                    remove("bandRows");remove("preTap");remove("preDigest")
                    if(getString("normalProduct")=="1"){remove("perf");remove("aesReady");putString("timeline09","1")}
                    putString("count",if(set=="aes05-public-originals")"10" else "1")
                    putString("jobs",if(set=="aes05-public-originals")"3" else "1")
                    putString("aesPhotoLut","1");putString("aesPortrait","1")
                    if(getString("actualPhotographyLut")=="1")putString("timeOriginalRead","1")
                }
            }
            Review04Avc.event("workload-start "+i+" "+set+" "+resourceProbe())
            try{
                val witness=executeWorkload(host,root,kind,opts)
                val failed=witness.contains("G2 QUEUE HAS-FAILED")
                if(failed)bad++
                work.add(witness)
                Review04Avc.event("workload-end "+i+" "+set+" failed="+failed+" "+resourceProbe())
            }catch(e:Exception){
                if(e is kotlinx.coroutines.CancellationException)throw e
                bad++
                work.add("WORKLOAD FAILED index="+i+" set="+set+" reason="+e.message)
                Review04Avc.event("workload-failed "+i+" "+set+" "+e.message.orEmpty().take(120)+" "+resourceProbe())
            }
        }
        while(SystemClock.elapsedRealtime()<end)Thread.sleep(minOf(500L,end-SystemClock.elapsedRealtime()).coerceAtLeast(1))
        val elapsed=SystemClock.elapsedRealtime()-start
        check(work.isNotEmpty()&&elapsed>=1_800_000L)
        bridge("end")
        Review04Avc.event("timed-end "+resourceProbe())
        val verdict=if(bad==0&&unstarted.isEmpty()&&work.size==programs.size)"PASS" else "PARTIAL"
        return "REVIEW04 LONG MIXED "+verdict+" actualTimedWallMs="+elapsed+" workloads="+work.size+
            " plannedGroups="+programs.size+" failedGroups="+bad+" unstarted="+unstarted+
            " "+resourceProbe()+"\n"+work.joinToString("\n---\n")
    }
    private fun reviewClose():String{
        val id=args.getString("reviewTrace")?:return ""
        if(!Review04Avc.pending())return ""
        require(id.matches(Regex("[a-z0-9-]{1,64}")))
        return Review04Avc.end(File(targetContext.cacheDir,"review04-"+id+".tsv"))
    }
    override fun onCreate(arguments:Bundle?){
        super.onCreate(arguments);args=arguments?:Bundle()
        SystemCoop.testMode(when(args.getString("systemCoop")){
            "A"->SystemCoop.Mode.FIXED
            "B"->SystemCoop.Mode.LOCAL
            "B2"->SystemCoop.Mode.LOCAL_DELAY_CPU_RETRY
            "B0"->SystemCoop.Mode.LOCAL_CONSERVATIVE
            "C"->SystemCoop.Mode.SYSTEM
            else->null
        })
        start()
    }
    override fun onStart(){
        val result=Bundle()
        result.putInt("processPid",android.os.Process.myPid())
        result.putLong("caseStartBootNs",SystemClock.elapsedRealtimeNanos())
        val generation=SystemClock.elapsedRealtime().coerceAtLeast(1)
        var activity:Activity?=null
        try{
            if(args.containsKey("ai103")&&!args.containsKey("private11")){
                AiSuite103.run(targetContext,args,result)
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("portrait24")){
                PortraitProof24.run(this,globals().first,args,result)
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("reshape24")){
                ReshapeProbe24.run(this,args,result)
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("parity17")){
                ToneParity17.run(this,args,result,globals().first)
                finish(Activity.RESULT_OK,result);return
            }
            if(args.getString("privateView92")=="isolated"){
                PrivateView92.run(this,result)
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("privateEditor15")){
                PrivateEditor15.run(this,args,result){globals().first}
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("turn22Nonce")&&args.getString("private11Turn24")!="1"){
                check(targetContext.packageName=="com.nikonlink.app.p12raw42051")
                runBlocking{TurnComposite22.run(targetContext,globals().first,args,result)}
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("joint21HdrNonce")){
                check(targetContext.packageName=="com.nikonlink.app.p12raw42051"&&android.os.Build.VERSION.SDK_INT>=34)
                runBlocking{JointHdrWitness21.run(targetContext,globals().first,args,result)}
                finish(android.app.Activity.RESULT_OK,result);return
            }
            val joint21=targetContext.packageName=="com.nikonlink.app.p12raw42051"&&
                args.getString("joint21Scope")=="offline-fresh-joint-12"&&android.os.Build.HARDWARE=="ranchu"&&android.os.Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"
            if(args.containsKey("epoch20Nonce")){
                check(targetContext.packageName=="com.nikonlink.app.p20epochlab"||joint21)
                runBlocking{EpochSealedRoom20.run(targetContext,globals().first,args,result)}
                finish(android.app.Activity.RESULT_OK,result);return
            }
            val isolatedManual24=targetContext.packageName in setOf("com.nikonlink.app.p24masklab","com.nikonlink.app.p24turnlab")
            check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")||
                isolatedManual24&&listOf(args.containsKey("mask24ManualNonce"),args.containsKey("mask24AuditNonce"),
                    args.getString("raw12ArgbDirectWitness15") in setOf("1","smoke"), args.containsKey("cleanupP24Nonce"),args.containsKey("surveyP24Nonce"),args.containsKey("coldVisible16Nonce")).count{it}==1)
            if(isolatedManual24)check(com.nikonlink.app.BuildConfig.DEBUG)
            if(args.containsKey("rawGuideImport")){
                RawGuideImportCheck.run(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("coldVisible16Nonce")){
                PublicationColdWitness16.run(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("surveyP24Nonce")){
                CleanupP24Isolated12.survey(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("cleanupP24Nonce")){
                CleanupP24Isolated12.run(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.getString("raw12ArgbDirectWitness15")=="smoke"){
                Raw12ArgbDirectWitness15.smoke(targetContext,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("mask24AuditNonce")){
                ManualPhoto24Mask14.auditFirst(targetContext,globals().first,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("mask24ManualNonce")){
                ManualPhoto24Mask14.run(targetContext,globals().first,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.getString("raw12ArgbDirectWitness15")=="1"){
                Raw12ArgbDirectWitness15.run(targetContext,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("raw12P6CrashMode")){
                Raw12P6CrashProbe14.run(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.containsKey("cleanup12")){
                CleanupTestMedia12.run(targetContext,args,result)
                finish(android.app.Activity.RESULT_OK,result);return
            }
            if(args.getString("raw12NativeGuardWitness")=="1"){
                check(android.os.Build.SUPPORTED_ABIS.first()=="arm64-v8a")
                result.putString("raw12NativeGuardWitness",
                    com.nikonlink.app.camera.gallery.studio.finish.NativeGuardWitness12.run(context))
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            if(args.getString("privateCoop08")=="one"){
                PrivateCoop08Arm.run(this,result)
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("private11Yuv")){
                PrivateYuvDisplay11A.run(this,args,result)
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("private11")){
                privatePhone11(result)
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            check(android.os.Build.HARDWARE.contains("ranchu")||android.os.Build.FINGERPRINT.contains("generic")) {
                "Do not launch the physical phone default screen."
            }
            if(args.containsKey("delivery11")){
                captureDelivery11(result)
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            if(args.containsKey("pairedRaw11")||args.getString("icc11")=="1"){
                if(args.containsKey("pairedRaw11"))pairedRawDelivery11(result) else c11ActualColorMarker(result)
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
                finish(Activity.RESULT_OK,result);return
            }
            val p5Experiment=com.nikonlink.app.camera.gallery.studio.finish.P5MonitorExperiment
            p5Experiment.reset()
            p5Experiment.localWait=args.getString("p5LocalWait")=="1"
            p5Experiment.pressureMs=(args.getString("p5LateMs")?.toLongOrNull()?:0L).coerceIn(0L,2200L)
            val kind=requireNotNull(args.getString("source"))
            if(kind=="aes-idle"){
                check(args.getString("set")=="aes05-z8-combined")
                val(store,transfer)=globals()
                val settings=Bundle(args).apply{
                    putString("p5ExactWindow","0");putString("monitor","0");putString("gpuFixtures","1")
                    putString("count","1");putString("jobs","1");putString("fixedRecipe","1")
                }
                val before=resourceProbe()
                val value=runBlocking{PerfQueueScenarios.run(transfer,store,settings)}
                result.putString("stream","AES IDLE TRUE CAPTURE INTAKE resourceBefore="+before+" resourceAfter="+resourceProbe()+"\n"+value)
                finish(Activity.RESULT_OK,result)
                return
            }
            args.getString("reviewTrace")?.let{
                require(kind=="bench-avc"&&it.matches(Regex("[a-z0-9-]{1,64}")))
                Review04Avc.begin()
            }
            val root=File(targetContext.filesDir,"video-hdr-fixtures")
            val hlg=MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED)
            val sdr=MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED)
            fun raster(f:YuvFormat):ShootingVideoSource{
                val w=320;val h=180;val b=f.bytes;val file=File(root,if(b==1)"motion-nv12.yuv" else "motion-hlg-p010.yuv")
                check(file.isFile)
                return ShootingVideoSource.RawFrames(ByteInput{file.inputStream()},YuvSpec(w,h,f,
                    Plane(0,w*b,b),Plane(w*h*b,w*b,b*2),VisibleCrop(1,1,w-2,h-2),w*h*3/2*b,
                    if(b==1)sdr else hlg),30,true,true)
            }
            val source=when(kind){
                "bench-jpeg"->ShootingVideoSource.JpegCycle(File(root,"common1080-jpeg.jseq"),1920,1080,30)
                "bench-avc"->{
                    val f=File(root,"common1080-avc.nlv1")
                    check(f.length() in 36..(25L*1024*1024))
                    val packet=f.readBytes()
                    ShootingVideoSource.Nlv1Stream(ByteInput{WireLoop(packet)},Nlv1Descriptor(9,1,65536),1920,1080,true,sdr)
                }
                "bench-nv12","bench-p010"->{
                    val w=1920;val h=1080;val ten=kind=="bench-p010";val b=if(ten)2 else 1
                    val file=File(root,if(ten)"common1080-p010.yuv" else "common1080-nv12.yuv")
                    ShootingVideoSource.RawFrames(ByteInput{file.inputStream()},YuvSpec(w,h,if(ten)YuvFormat.P010 else YuvFormat.NV12,
                        Plane(0,w*b,b),Plane(w*h*b,w*b,b*2),VisibleCrop(0,0,w,h),w*h*3/2*b,if(ten)hlg else sdr),30,true,true)
                }
                "bench-hevc"->ShootingVideoSource.EncodedFile(File(root,"common1080-hevc.mp4"),VideoCodec.HEVC,1920,1080,sdr,true)
                "bench-main10"->ShootingVideoSource.EncodedFile(File(root,"common1080-hlg.mp4"),VideoCodec.HEVC_MAIN10,1920,1080,hlg,true)
                "avc","avc-loss","avc-rotate"->{
                    val file=File(root,if(kind=="avc-loss")"drop-frame4.nlv1" else "avc-sdr.nlv1")
                    check(file.isFile)
                    ShootingVideoSource.Nlv1Stream(ByteInput{file.inputStream()},Nlv1Descriptor(9,1,65536),1920,1080,true,sdr)
                }
                "nv12"->raster(YuvFormat.NV12)
                "p010"->raster(YuvFormat.P010)
                "p010-numeric"->{
                    val w=320;val h=180;val file=File(root,"hlg-stair-p010.yuv")
                    ShootingVideoSource.RawFrames(ByteInput{file.inputStream()},YuvSpec(w,h,YuvFormat.P010,
                        Plane(0,w*2,2),Plane(w*h*2,w*2,4),VisibleCrop(0,0,w,h),w*h*3,hlg),30,true,true)
                }
                "hevc"->ShootingVideoSource.EncodedFile(File(root,"motion-hevc-main.mp4"),VideoCodec.HEVC,320,180,sdr,true)
                "main10"->ShootingVideoSource.EncodedFile(File(root,"motion-hlg-main10.mp4"),VideoCodec.HEVC_MAIN10,320,180,hlg,true)
                "jpeg","no-monitor"->null
                else->error("Unknown isolated fixture selection")
            }
            if(source!=null)ShootingVideoInput.bind(generation,source)
            var host=startActivitySync(Intent(targetContext,LiveViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveViewActivity
            activity=host
            waitForIdleSync()
            if(source==null) {
                var present=false
                runOnMainSync{present=host.supportFragmentManager.fragments.any{it is LiveViewFragment}&&findSurface(host.window.decorView)==null}
                check(present){"Legacy shooting Activity did not mount or a video Surface appeared without binding"}
                if(kind=="no-monitor"){
                    check(args.getString("workload")=="auto")
                    val (store,transfer)=globals()
                    val before=resourceProbe()
                    val cpu=android.os.Process.getElapsedCpuTime()
                    val detail=runBlocking {PerfQueueScenarios.run(transfer,store,Bundle(args).apply{
                        putString("p5ExactWindow","0");putString("monitor","0")
                        putString("gpuFixtures","1");putString("fixedRecipe","1")
                    })}
                    result.putString("stream","ORDINARY AUTO WITHOUT MONITOR resourceBefore="+before+
                        " after="+resourceProbe()+" cpuMs="+(android.os.Process.getElapsedCpuTime()-cpu)+"\n"+detail)
                }else result.putString("stream","JPEG ROUTE PRESERVED: actual LiveViewActivity + LiveViewFragment without any negotiated video; camera frames not supplied.")
            }else {
                if(args.getString("p5Rebind")=="1"){
                    check(kind=="bench-avc")
                    result.putString("stream",p5StopAndRebind(host,generation,source))
                    finish(Activity.RESULT_OK,result);return
                }
                if(args.getString("reviewLong")=="1"){
                    val witness=reviewLong(host,root,kind)
                    result.putString("stream",witness)
                    result.putString("review04",reviewClose())
                    finish(if(witness.startsWith("REVIEW04 LONG MIXED PASS "))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
                    return
                }
                if(args.getString("workload")!=null){
                    val workloadAux=args.getString("workloadAux")=="1"
                    if(workloadAux){
                        require(kind=="bench-avc")
                        runOnMainSync{(host.supportFragmentManager.fragments.first {it is LiveViewFragment} as LiveViewFragment).testVideoAux(true)}
                        val until=SystemClock.elapsedRealtime()+7000L
                        while((sampleState(host)?.gpuPreviewFrames?:0L)<12L&&SystemClock.elapsedRealtime()<until)Thread.sleep(40)
                        check((sampleState(host)?.gpuPreviewFrames?:0L)>=12L){"actual auxiliary GLES frames not available; cannot qualify system comparison"}
                    }
                    val first=executeWorkload(host,root,kind)
                    if(workloadAux){
                        val count=sampleState(host)?.gpuPreviewFrames?:0L
                        var ready=false
                        runOnMainSync{
                            ready=(host.supportFragmentManager.fragments.first {it is LiveViewFragment} as LiveViewFragment).testVideoAuxReady()
                        }
                        check(ready&&count>=12L)
                        result.putString("systemAux","actualSurfaceGlesFrames="+count+" hintSessionsBeforeClose="+MonitorWorkHints.activeSessions())
                    }
                    val second=if(args.getString("p5HotPair")=="1"){
                        require(kind=="bench-avc"&&args.getString("set")=="p5-portrait-originals")
                        "\nP5 HOT same Activity and PID; fresh tickets; no cross-input inference reuse\n"+executeWorkload(host,root,kind)
                    }else ""
                    result.putString("stream",(if(second.isNotBlank())"P5 COLD process start; fresh tickets\n" else "")+first+second)
                    if(Review04Avc.pending())result.putString("review04",reviewClose())
                    finish(Activity.RESULT_OK,result);return
                }
                val aux=args.getString("aux")=="1"
                if(aux) runOnMainSync{(host.supportFragmentManager.fragments.first {it is LiveViewFragment} as LiveViewFragment).testVideoAux(true)}
                val cpu0=android.os.Process.getElapsedCpuTime()
                val hashes=linkedSetOf<Long>();var logs="";var last:VideoFrameStats?=null
                var nextFingerprintAt=0L
                var issue:String?=null
                var staircase:List<Int>?=null
                var rotated=false
                var firstEpoch=0L
                val started=SystemClock.elapsedRealtime()
                val span=(args.getString("durationMs")?.toLongOrNull()?:if(kind=="avc-rotate")8000L else 5000L).coerceIn(2500,620000)
                while(SystemClock.elapsedRealtime()-started<span){
                    if(kind=="avc-rotate"&&!rotated&&SystemClock.elapsedRealtime()-started>1450){
                        firstEpoch=last?.framesRendered?:0L
                        check(firstEpoch>=8){"pre-rotation generation missing frames"}
                        val previous=host
                        val priorResources=previous.resources.configuration.orientation
                        var seen=priorResources
                        runOnMainSync{previous.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
                        val orientUntil=SystemClock.elapsedRealtime()+4000L
                        while(SystemClock.elapsedRealtime()<orientUntil&&seen!=android.content.res.Configuration.ORIENTATION_LANDSCAPE){
                            runOnMainSync{seen=previous.resources.configuration.orientation}
                            Thread.sleep(50)
                        }
                        // Manifest handles orientation in place. Independently force an ordinary
                        // lifecycle rebuild to prove replacement Surface ownership, not just rotate layout.
                        check(seen==android.content.res.Configuration.ORIENTATION_LANDSCAPE){"emulator orientation not delivered"}
                        val reopened=java.util.concurrent.atomic.AtomicReference<LiveViewActivity?>()
                        val observer=object:android.app.Application.ActivityLifecycleCallbacks {
                            override fun onActivityCreated(a:Activity,b:Bundle?){}
                            override fun onActivityStarted(a:Activity){}
                            override fun onActivityResumed(a:Activity){if(a is LiveViewActivity&&a!==previous)reopened.set(a)}
                            override fun onActivityPaused(a:Activity){}
                            override fun onActivityStopped(a:Activity){}
                            override fun onActivitySaveInstanceState(a:Activity,b:Bundle){}
                            override fun onActivityDestroyed(a:Activity){}
                        }
                        val app=previous.application
                        runOnMainSync{app.registerActivityLifecycleCallbacks(observer);previous.recreate()}
                        try{
                            val wait=SystemClock.elapsedRealtime()+5000L
                            while(SystemClock.elapsedRealtime()<wait&&reopened.get()==null)Thread.sleep(40)
                            host=checkNotNull(reopened.get()){"shooting Surface host did not rebuild"}
                        }finally{runOnMainSync{app.unregisterActivityLifecycleCallbacks(observer)}}
                        activity=host;rotated=true;last=null
                    }
                    var current:SurfaceView?=null
                    runOnMainSync {
                        val frag=host.supportFragmentManager.fragments.firstOrNull{it is LiveViewFragment} as? LiveViewFragment
                        last=frag?.testVideoStats();issue=frag?.testVideoIssue()
                        current=findSurface(host.window.decorView)
                    }
                    if(kind=="p010-numeric"&&staircase==null&&(last?.framesRendered?:0)>8){
                        current?.takeIf{it.holder.surface.isValid}?.let{surface->staircase=numeric(surface)}
                    }
                    if(hashes.size<8&&SystemClock.elapsedRealtime()>=nextFingerprintAt) {
                        nextFingerprintAt=SystemClock.elapsedRealtime()+137L
                        if(aux&&kind in setOf("bench-avc","bench-hevc")) {
                            if((last?.gpuPreviewFrames?:0L)>1L){
                                var image:Bitmap?=null
                                runOnMainSync {
                                    image=host.window.decorView.findViewWithTag<android.view.TextureView>("nlink-encoded-preview")
                                        ?.getBitmap(32,18)
                                }
                                image?.let { b ->
                                    try{
                                        val a=IntArray(32*18);b.getPixels(a,0,32,0,0,32,18)
                                        hashes.add(a.fold(0L){hash,v->hash*31+v})
                                    }finally{b.recycle()}
                                }
                            }
                        } else current?.takeIf {it.holder.surface.isValid}?.let { sample(it)?.let(hashes::add) }
                    }
                    if(logs.isBlank()&&last?.output?.isNotBlank()==true)logs=last?.output.orEmpty()
                    Thread.sleep(65)
                }
                val stats=checkNotNull(last){"No codec/renderer produced state in the real shooting page: "+logs}
                val support=if(kind in setOf("hevc","main10","bench-hevc","bench-main10"))kind else null
                if(kind=="p010-numeric"){
                    val levels=checkNotNull(staircase)
                    check(levels.distinct().size>=8&&levels.zipWithNext().all{(a,b)->a<=b}&&levels.first()<5&&levels.last()>180){
                        "Captured uneven/highlight-collapsed staircase "+levels
                    }
                    result.putString("stream","SHOOTING HDR NUMERIC PASS 8-bit window sampling (not physical HDR); expected source10 bit levels; levels="+levels+" stats="+stats)
                    finish(Activity.RESULT_OK,result);return
                }
                if(aux){var confirmed=false;runOnMainSync{
                    confirmed=(host.supportFragmentManager.fragments.first {it is LiveViewFragment} as LiveViewFragment).testVideoAuxReady()
                };check(confirmed){"Source waveform, histogram and overlay not sent to shooting UI"}}
                val passing=stats.framesRendered>=12&&(hashes.size>=3||kind=="bench-jpeg")&&(kind!="avc-loss"||stats.missing>=1)&&
                    (kind!="avc-rotate"||rotated)
                if(!passing&&support==null)error("Dynamic shooting surface or loss recovery failed "+stats+" fingerprint="+hashes)
                if(!passing) {
                    result.putString("stream","CODEC NOT ACCEPTED source="+support+" issue="+issue+" stats="+stats+" distinct="+hashes.size)
                    finish(Activity.RESULT_CANCELED,result);return
                }
                result.putString("stream","SHOOTING VIDEO PASS source="+kind+" frameFingerprints="+hashes.size+
                    " wallMs="+(SystemClock.elapsedRealtime()-started)+" aux="+aux+" rotated="+rotated+" priorGeneration="+firstEpoch+" cpuMs="+(android.os.Process.getElapsedCpuTime()-cpu0)+" stats="+stats)
                if(args.getString("systemCoop")=="C"){
                    val beforeClose=MonitorWorkHints.activeSessions()
                    runOnMainSync{host.finish()}
                    val limit=SystemClock.elapsedRealtime()+1200
                    while(MonitorWorkHints.activeSessions()>0&&SystemClock.elapsedRealtime()<limit)Thread.sleep(16)
                    result.putString("hintSessionsBeforeAndAfterClose","$beforeClose/"+MonitorWorkHints.activeSessions())
                    check(MonitorWorkHints.activeSessions()==0){"abandoned Android hint session after owner closed"}
                }
                result.putLong("caseEndBootNs",SystemClock.elapsedRealtimeNanos())
            }
            if(Review04Avc.pending())result.putString("review04",reviewClose())
            finish(Activity.RESULT_OK,result)
        }catch(t:Throwable){
            if(Review04Avc.pending())runCatching{result.putString("review04",reviewClose())}
            result.putString("stream","SHOOTING VIDEO FAIL "+android.util.Log.getStackTraceString(t))
            finish(Activity.RESULT_CANCELED,result)
        }finally{
            com.nikonlink.app.camera.gallery.studio.finish.P5MonitorExperiment.reset()
            P5AvcWindow.cancel()
            ShootingVideoInput.revoke(generation);activity?.let{a->runOnMainSync{a.finish()}}
        }
    }

    private fun privatePhone11(result:Bundle) {
        check(targetContext.packageName=="com.nikonlink.app.p12raw42051")
        check(android.os.Build.VERSION.SDK_INT >= 31)
        val xiaomi = android.os.Build.DEVICE.equals("xuanyuan",true) &&
            android.os.Build.MODEL=="25019PNF3C" && android.os.Build.SOC_MODEL.equals("SM8750",true)
        val y700 = android.os.Build.MANUFACTURER.equals("LENOVO",true) &&
            android.os.Build.DEVICE=="TB324ZC" && android.os.Build.MODEL=="TB324ZC" &&
            android.os.Build.SOC_MODEL.equals("SM8850",true)
        if(y700 && args.getString("private11")=="png-queue129"){
            QueuePng129.run(targetContext,args,result)
            return
        }
        if(y700 && args.getString("private11")=="nef-png98"){
            NefPng98.run(targetContext,args,result)
            return
        }
        check(xiaomi || (y700 && args.getString("private11") in setOf(
            "photo-no-monitor", "photo-with-avc", "avc-probe", "surface-only"
        ))) { "Unsupported device or scenario for private benchmark" }
        val displayMgr=checkNotNull(targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        val lockManager=checkNotNull(targetContext.getSystemService(android.app.KeyguardManager::class.java))
        val fixed11= args.getString("private11FixedDecoder")
        val fixedKind11=args.getString("private11FixedKind")?:"avc"
        val fixedReject11=args.getString("private11FixedReject")=="1"
        val fixedError11=java.util.concurrent.atomic.AtomicReference<String?>()
        val fixedReceipt11=java.util.concurrent.atomic.AtomicReference<String?>()
        check(fixed11==null||fixedKind11 in setOf("avc","hevc","main10","main10-explicit-hlg"))
        check(!fixedReject11||fixed11!=null)
        if(fixed11!=null)check(args.getString("private11")=="avc-probe")
        fun energy11(mark:String){
            val manager=targetContext.getSystemService(android.os.BatteryManager::class.java)?:return
            val e=manager.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
            val current=manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            val stamp=targetContext.registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            result.putString("energy11"+mark,"clock=elapsedRealtimeNanos ns="+SystemClock.elapsedRealtimeNanos()+
                " energyNWh="+(if(e==Long.MIN_VALUE)"unsupported" else e)+
                " deviceCurrentMicroamp="+(if(current==Int.MIN_VALUE)"unsupported" else current)+
                " millivolts="+stamp?.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE,-1)+
                " plug="+stamp?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,-1)+
                " deviceWholeBatteryNotCodecAttribution=true")
        }
        result.putBoolean("deviceLockedAtStart",lockManager.isDeviceLocked)
        result.putString("phoneIdentity",android.os.Build.DEVICE+"/"+android.os.Build.SOC_MODEL+"/"+android.os.Build.MODEL+
            " sdk="+android.os.Build.VERSION.SDK_INT+" board="+android.os.Build.BOARD)
        val (store,manager)=globals()
        val mode=requireNotNull(args.getString("private11"))
        check(mode in setOf("surface-only","avc-probe","photo-no-monitor","photo-with-avc","dual-with-avc"))
        val onlyArgs=Bundle(args).apply{remove("monitor");remove("p4swap");remove("hidden");putString("gpuFixtures","1")}
        val battery=targetContext.registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        result.putInt("batteryPlugged",battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,0)?:-1)
        fun digest11(input:java.io.InputStream):String {
            val digest=java.security.MessageDigest.getInstance("SHA-256")
            input.use { stream->
                val block=ByteArray(64*1024)
                while(true){val n=stream.read(block);if(n<0)break;if(n>0)digest.update(block,0,n)}
            }
            return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        }
        val park=args.getString("private11ParkFixture")
        if(park!=null){
            check(mode.startsWith("photo"))
            val ticket="auto:bytes:7dc512fb9ddb823b421f473c5de55f187dee74fa8735fb0780eebdfe281489a1"
            check(park==ticket)
            val job=checkNotNull(store.studio.job(ticket))
            check(job.automatic&&job.name.matches(Regex("G2-[0-9]+-0[.]JPG"))&&job.destination.isEmpty())
            check(job.state in setOf("running","failed"))
            val source=android.net.Uri.parse(job.source)
            val expected=File(File(targetContext.noBackupFilesDir,"capture-source-v11"),
                ticket.substringAfterLast(':')+"/origin.jpg").canonicalFile
            val privateFile=source.path?.let{File(it).canonicalFile}
            check(source.scheme=="file"&&privateFile==expected&&expected.isFile)
            check(digest11(expected.inputStream())==
                "15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279")
            store.studio.failed(ticket,"11 lab only: archived pre-EOI timeout; isolated next control")
            check(store.studio.job(ticket)?.state=="failed")
            result.putString("parked11Fixture",ticket+" prior="+job.state+" separate e2e result")
        }
        fun runScopedPhoto11():String {
            val tag=args.getString("private11StackTag")
            if(tag!=null)check(tag.matches(Regex("[a-z0-9-]{1,40}")))
            val before=SystemClock.elapsedRealtimeNanos()
            val worker=if(tag==null)null else Thread({
                try { Thread.sleep(18_000L) }catch(_:InterruptedException){return@Thread}
                val stacks=Thread.getAllStackTraces().entries.sortedBy{it.key.name}
                File(targetContext.cacheDir,"physical11-stacks-"+tag+".txt").writeText(
                    "bootStartNs="+before+" bootSampleNs="+SystemClock.elapsedRealtimeNanos()+" pid="+android.os.Process.myPid()+"\n"+
                    stacks.joinToString("\n\n"){(t,f)->t.name+" "+t.state+"\n"+f.joinToString("\n")})
            },"nlink-physical11-diagnostic").apply{isDaemon=true;start()}
            return try{runBlocking{PerfQueueScenarios.run(manager,store,onlyArgs,null)}}
            finally { worker?.interrupt() }
        }
        if(mode=="photo-no-monitor"){
            result.putString("stream",android.os.Build.MANUFACTURER+" PRIVATE ENGINE NO DISPLAY  "+runScopedPhoto11())
            return
        }
        // Separate companion evidence only for the application's own declared private display.
        var display:PrivateVideoSurface11?=null;var session:VideoSurfaceSession?=null
        var trace=false
        val receipt=args.getString("private11Trace")?.also{require(it.matches(Regex("[a-z0-9-]{1,40}")))}
        val live=java.util.concurrent.atomic.AtomicReference<VideoFrameStats?>()
        try {
            runOnMainSync{display=PrivateVideoSurface11(targetContext)}
            val own=checkNotNull(display)
            check(own.awaitSurface()){"No private Surface received"}
            lateinit var surface:android.view.Surface
            runOnMainSync{surface=own.confirm()}
            check(own.id!=android.view.Display.DEFAULT_DISPLAY&&displayMgr.getDisplay(own.id)!=null)
            if(args.getString("private11OverlayProperties")=="1"){
                check(mode=="surface-only"&&fixed11==null)
                val ownedDisplay=checkNotNull(displayMgr.getDisplay(own.id))
                val ownProps=ownedDisplay.overlaySupport
                val cols=ownedDisplay.preferredWideGamutColorSpace?.name?:"none"
                val resultRows=if(android.os.Build.VERSION.SDK_INT<36)"unsupported-per-api" else try{
                    // Only these separately documented public SDK36 methods; no hidden API access.
                    val items=android.hardware.OverlayProperties::class.java.getMethod("getLutProperties").invoke(ownProps) as? Array<*>
                    if(items==null)"null" else items.joinToString(";"){p->
                        val type=Class.forName("android.hardware.LutProperties")
                        check(p!=null&&type.isInstance(p))
                        val dim=type.getMethod("getDimension").invoke(p)
                        val size=type.getMethod("getSize").invoke(p)
                        val keys=(type.getMethod("getSamplingKeys").invoke(p) as IntArray).joinToString(",")
                        "dimension="+dim+" size="+size+" keys="+keys
                    }.ifBlank{"empty"}
                }catch(e:Exception){ "public-query-failed:"+e.javaClass.simpleName+":"+e.cause?.javaClass?.simpleName }
                result.putString("overlay11ACapability","ownedDisplay="+own.id+" api="+android.os.Build.VERSION.SDK_INT+
                    " preferredWideGamut="+cols+" rows="+resultRows+
                    " hintOnly=true physicalDpuProven=false noHiddenAPIs=true noDisplayLutOnExport=true")
            }
            if(mode=="surface-only"){
                Thread.sleep(1500)
                result.putString("stream",android.os.Build.MANUFACTURER+" OWN EMPTY SURFACE "+own.stats())
                return
            }
            val assetName=when(fixedKind11){
                "hevc"->"common1080-hevc.mp4"
                "main10"->"common1080-hlg.mp4"
                "main10-explicit-hlg"->"common1080-explicit-hlg.mp4"
                else->"common1080-avc.nlv1"
            }
            val input=File(targetContext.filesDir,"video-hdr-fixtures/"+assetName)
            val pinned=requireNotNull(args.getString("private11AvcSha")).also{require(it.matches(Regex("[0-9a-f]{64}")))}
            val digest=digest11(input.inputStream())
            check(pinned==digest);result.putString(if(fixed11==null)"avcSourceSHA256" else "fixed11SourceSHA256",digest)
            val sdr=MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED)
            val hlg=MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED)
            val source:ShootingVideoSource = when(fixedKind11){
                "hevc"->ShootingVideoSource.EncodedFile(input,VideoCodec.HEVC,1920,1080,sdr,true)
                "main10","main10-explicit-hlg"->ShootingVideoSource.EncodedFile(input,VideoCodec.HEVC_MAIN10,1920,1080,hlg,true)
                else->ShootingVideoSource.Nlv1Stream(ByteInput{WireLoop(input.readBytes())},Nlv1Descriptor(9,1,65536),1920,1080,true,sdr)
            }
            if(receipt!=null){Review04Avc.begin();trace=true}
            session=VideoSurfaceSession(targetContext,source,surface,VideoOutputPolicy(false),
                drawTick={com.nikonlink.app.camera.gallery.studio.finish.ExportPressure.monitorDrawn()},
                aux={VideoAux()},effectSurface={null},showEffects={},auxSink={},
                callback={stats,error->live.set(stats);if(error!=null)fixedError11.set(error)})
            if(fixed11!=null){
                val mime=if(fixedKind11=="avc")android.media.MediaFormat.MIMETYPE_VIDEO_AVC else android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
                session.requireFixedDecoder11A(mime,fixed11){fixedReceipt11.set(it)}
                result.putString("fixed11Input",assetName+" kind="+fixedKind11+" mime="+mime+
                    " expectedSize=1920x1080 outputPolicy="+(if(fixedKind11.startsWith("main10"))"checked SDR request, not panel HDR" else "SDR"))
                energy11("Begin")
            }
            session.start()
            val allowed=SystemClock.elapsedRealtime()+9000L
            fun ready():Boolean {
                val value=live.get()?:return false
                return value.hardware&&value.framesRendered>=8&&own.roiOkay()
            }
            while(SystemClock.elapsedRealtime()<allowed&&!ready()){
                if(fixed11!=null&&fixedError11.get()!=null)break
                Thread.sleep(35)
            }
            if(fixedReject11){
                val reason=checkNotNull(fixedError11.get())
                val rejected=live.get()
                check(reason.startsWith("STRICT_FIXED_")&&(rejected?.framesRendered?:0L)==0L&&fixedReceipt11.get()==null)
                result.putString("fixed11Rejected",reason)
                energy11("End")
                return
            }
            if(fixed11!=null){
                val opened=fixedReceipt11.get()
                result.putString("fixed11ActualDecoder",opened?:"not-opened; "+(fixedError11.get()?:"no early detail"))
                check(opened!=null&&fixedError11.get()==null){"strict decoder did not open: "+fixedError11.get()}
            }
            val first=live.get()
            result.putString("preflightWitness",own.stats()+" hardware="+first?.hardware+
                " decoder="+first?.backend+" reportedFrames="+first?.framesRendered+" roiOkay="+own.roiOkay())
            if(fixed11!=null)result.putString("fixed11FirstFailure",fixedError11.get()?:"none-reported")
            check(first!=null&&ready()){"Private playback preflight did not establish hardware, frame count and dynamic ROI together"}
            result.putString("surfaceProbe",own.stats()+" decoder="+first.backend+" callbacks="+first.framesRendered)
            val pixelsDuringWork=args.getString("private11Pixels")=="1"
            if(!pixelsDuringWork&&fixed11==null)own.freezePixelProbe()
            if(mode=="photo-with-avc"||mode=="dual-with-avc"){
                val atomicMarker=System.nanoTime()
                if(trace)Review04Avc.event("work-begin $atomicMarker")
                if(pixelsDuringWork)own.beginWorkPixelProbe()
                val physicalLong=args.getString("private11PacedLong")=="1"
                val appHealth=ArrayList<String>(192)
                val sampler=if(physicalLong){
                    check(mode=="photo-with-avc"&&receipt!=null)
                    val power=checkNotNull(targetContext.getSystemService(android.os.PowerManager::class.java))
                    val am=checkNotNull(targetContext.getSystemService(android.app.ActivityManager::class.java))
                    Thread({
                        val runtime=Runtime.getRuntime()
                        while(!Thread.currentThread().isInterrupted&&appHealth.size<240){
                            val now=SystemClock.elapsedRealtime()
                            val reading=SystemCoop.reading
                            val info=android.app.ActivityManager.MemoryInfo()
                            am.getMemoryInfo(info)
                            val counters=listOf(
                                System.nanoTime(),SystemClock.elapsedRealtimeNanos(),
                                runtime.totalMemory()-runtime.freeMemory(),android.os.Debug.getNativeHeapAllocatedSize(),
                                android.os.Debug.getPss(),info.availMem,info.threshold,info.lowMemory,power.currentThermalStatus,
                                SystemCoop.mode,reading.cpu.state,reading.cpu.at(now),reading.gpu.state,reading.gpu.at(now),
                                reading.thermal.state,reading.thermal.at(now))
                            appHealth.add(counters.joinToString("\t"){it?.toString()?:""})
                            try{Thread.sleep(12_000)}catch(_:InterruptedException){return@Thread}
                        }
                    },"nlink-private11-long-health").apply{
                        isDaemon=true;start()
                    }
                }else null
                val detail=try{
                    if(mode=="dual-with-avc"){
                        pairedRawDelivery11(result)
                        "verified distinct quick and original-size full versions through product queue"
                    }else if(args.getString("private11Turn24")=="1"){
                        check(mode=="photo-with-avc"&&args.getString("turn24Memo") in setOf("0","1")&&pixelsDuringWork)
                        val arg=Bundle(args).apply{
                            putString("turn22Scope","physical-owned-42051-s23")
                            putString("turn22Phase","export")
                        }
                        runBlocking{TurnComposite22.run(targetContext,store,arg,result)}
                        "isolated normal Q94 JPEG edit; same two point masks/quarter turn under private AVC"
                    }else if(args.containsKey("ai103")){
                        check(trace && mode=="photo-with-avc" && args.getString("mode103") in setOf("body108","qnn110"))
                        AiSuite103.run(targetContext,args,result)
                        "AI workload under independent AVC"
                    }else runScopedPhoto11()
                }finally{
                    if(pixelsDuringWork)own.endWorkPixelProbe()
                    if(trace)Review04Avc.event("work-end "+System.nanoTime())
                    if(sampler!=null){
                        sampler.interrupt();sampler.join(2500)
                        val file=File(targetContext.cacheDir,"review04-"+receipt+"-health.tsv")
                        if(!sampler.isAlive){
                            file.writeText("monoNs\tbootNs\tjavaHeapUsedBytes\tnativeHeapAllocBytes\tappPssKiB\tsystemAvailableBytes\tsystemThresholdBytes\tsystemLowMemory\tthermalStatus\tmode\tcpuState\tcpuPct\tgpuState\tgpuPct\tthermalForecastState\tthermalForecast3Sec\n"+
                                appHealth.joinToString("\n",postfix="\n"))
                            result.putString("private11HealthFile",file.name)
                            result.putInt("private11HealthSamples",appHealth.size)
                        }else result.putString("private11HealthError","app sampler not done; avoid unbounded shutdown")
                    }
                    result.putBoolean("duringWorkPixelProbe",pixelsDuringWork)
                    if(pixelsDuringWork){
                        val counts=own.workProbeCounts()
                        result.putString("workPixels11",own.workProbeReceipt())
                        result.putBoolean("workPixelsDynamic11",counts.second>=2)
                    }
                }
                if(trace && mode=="photo-with-avc") {
                    // Preserve the production ticket end and work-end marker. Previously
                    // the harness could tear down the replay between two 30 Hz frames,
                    // giving no observation after gallery_ready even with zero drops.
                    // Keep the producer running for a fixed window, never until a pass.
                    Review04Avc.event("tail-observation begin ms=1000")
                    Thread.sleep(1000L)
                    Review04Avc.event("tail-observation end")
                }
                result.putString("stream",android.os.Build.MANUFACTURER+" OWN PRIVATE AVC+PHOTO "+own.stats()+" decoder="+live.get()+"\n"+detail)
            }else {
                if(fixed11!=null){
                    val workMono=System.nanoTime()
                    val workBoot=SystemClock.elapsedRealtimeNanos()
                    if(trace)Review04Avc.event("work-begin "+workMono)
                    own.beginWorkPixelProbe()
                    try{Thread.sleep(3500L)}
                    finally{
                        val haltMono=System.nanoTime()
                        if(trace)Review04Avc.event("work-end "+haltMono)
                        own.endWorkPixelProbe()
                        result.putString("fixed11WorkClock","beginMonoNs="+workMono+" beginBootNs="+workBoot+
                            " endMonoNs="+haltMono+" endBootNs="+SystemClock.elapsedRealtimeNanos())
                        result.putString("fixed11WorkPixels",own.workProbeReceipt())
                        energy11("End")
                    }
                    check(own.workProbeCounts().second>=2 && fixedError11.get()==null){"non-dynamic ROI or strict codec error: "+fixedError11.get()}
                    val after=checkNotNull(live.get())
                    check(after.hardware&&after.gpuPreviewFrames==0L&&after.switches==0L&&after.errors==0L)
                    result.putString("stream",android.os.Build.MANUFACTURER+" 11A STRICT FIXED PRIVATE "+own.stats()+" decoder="+after)
                }else{
                    Thread.sleep(3500L)
                    result.putString("stream",android.os.Build.MANUFACTURER+" OWN PRIVATE AVC "+own.stats()+" decoder="+live.get())
                }
            }
        }finally{
            try{session?.closeAndWaitForPrivateHarness()}
            finally{
                if(trace&&receipt!=null)result.putString("review04",Review04Avc.end(File(targetContext.cacheDir,"review04-"+receipt+".tsv")))
                val own=display
                if(own!=null){
                    runOnMainSync {own.close()}
                    val expiry=SystemClock.elapsedRealtime()+2000L
                    while(SystemClock.elapsedRealtime()<expiry&&!own.screenRemoved())Thread.sleep(20)
                    check(own.screenRemoved()){"Private display did not close"}
                    result.putBoolean("ownDisplayRemoved",true)
                }
            }
        }
    }



    /** Functional only: real product TransferManager -> capture journal -> Room -> production
     * encoder -> ordinary MediaStore. A generated graphic is not a shot or a benchmark. */
    private fun captureDelivery11(result:Bundle) {
        check(targetContext.packageName=="com.nikonlink.app.p12raw42051"&&
            (android.os.Build.HARDWARE.contains("ranchu")||android.os.Build.FINGERPRINT.contains("generic")))
        val mode=requireNotNull(args.getString("delivery11"))
        check(mode in setOf("stage","recover","replay","crash-quick","crash-full-pending","kill-encoder"))
        val sequence=requireNotNull(args.getString("shot11")).also{require(it.matches(Regex("[a-z0-9-]{1,32}")))}
        val (store,transfer)=globals()
        val intentMode=com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11.BOTH
        val root=File(targetContext.filesDir,"fun-delivery11")
        check(root.isDirectory||root.mkdir())
        val f=File(root,"checked-$sequence.jpg")
        if(!f.isFile) {
            val bmp=Bitmap.createBitmap(3276,2191,Bitmap.Config.ARGB_8888)
            val row=IntArray(3276)
            try{
                for(y in 0 until bmp.height) {
                    for(x in row.indices)row[x]=android.graphics.Color.rgb((x/17+y/21)%256,(x/41+y/11)%256,(x/73+y/7)%256)
                    bmp.setPixels(row,0,bmp.width,0,y,bmp.width,1)
                }
                f.outputStream().use{check(bmp.compress(Bitmap.CompressFormat.JPEG,94,it))}
            }finally{bmp.recycle()}
        }
        val pinned=java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)}
        val p=com.nikonlink.app.camera.gallery.AutoOutput(true,false,null,studioQueue=true,
            captureReceipt="ordinary-lab11-$sequence",delivery=intentMode)
        val snapshot=com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe(
            export=com.nikonlink.app.camera.gallery.studio.finish.ExportLayer(jpegQuality=90))
        val id=p.sourceReceipt(pinned)
        val digest=com.nikonlink.app.camera.gallery.studio.finish.CaptureVersions11.hash(
            com.nikonlink.app.camera.gallery.studio.finish.FinishJson.toJson(snapshot).toString())
        val tickets=listOf(true,false).map{
            com.nikonlink.app.camera.gallery.studio.finish.CaptureVersions11.id(id,digest,it)
        }
        result.putString("source",pinned)
        result.putString("tickets",tickets.joinToString("|"))
        val fatalNote=File(root,"$sequence-forced-crash.txt")
        if(mode=="kill-encoder"){
            File(targetContext.cacheDir,"other-owned-control11.txt").writeText("not a JPEG stream scratch")
            val existing=targetContext.cacheDir.listFiles()?.map{it.name}?.toSet()?:emptySet()
            val wrote=java.util.concurrent.atomic.AtomicInteger()
            store.exportPerfFixture={ ticket->
                if(ticket!=tickets[1])null else ExportPerf.Trace("A",bandRows=48,scanline={_,_,lines->
                    val rows=wrote.getAndAdd(lines)
                    if(rows>=480){
                        val jpg=targetContext.cacheDir.listFiles()?.singleOrNull{
                            it.name !in existing&&it.name.startsWith("finish-stream-")&&it.name.endsWith(".jpg")
                        }
                        if(jpg!=null&&jpg.length()>4096){
                            val info=java.io.RandomAccessFile(jpg,"r").use{fd->
                                val head=fd.readUnsignedShort();fd.seek(fd.length()-2);val tail=fd.readUnsignedShort()
                                check(head==0xffd8&&tail!=0xffd9)
                                "$rows|"+fd.length()+"|"+jpg.name
                            }
                            val job=checkNotNull(store.studio.job(ticket))
                            check(job.state=="running"&&job.destination.isBlank())
                            java.io.FileOutputStream(File(root,"$sequence-encoder-crash.txt")).use{
                                it.write("$ticket|$info".toByteArray());it.fd.sync()
                            }
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    }
                })
            }
        }
        if(mode.startsWith("crash-")){
            val role=if(mode=="crash-quick")0 else 1
            val marker=if(role==0)"published_ns" else "output_stream_closed_ns"
            store.exportTimingFixture={ticket,phase,_->
                if(ticket==tickets[role]&&phase==marker){
                    val job=checkNotNull(store.studio.job(ticket))
                    val uri=android.net.Uri.parse(job.destination)
                    check(job.state=="running"&&uri.authority=="media")
                    @Suppress("DEPRECATION")
                    val rowUri=android.provider.MediaStore.setIncludePending(uri)
                    val pending=targetContext.contentResolver.query(rowUri,arrayOf("is_pending"),null,null,null)!!.use {
                        check(it.moveToFirst());it.getInt(0)
                    }
                    check(pending==if(role==0)0 else 1)
                    java.io.FileOutputStream(fatalNote).use {
                        it.write("$ticket|$role|$marker|$uri|$pending".toByteArray());it.fd.sync()
                    }
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }
        runBlocking{
            if(mode=="stage"){
                val entry=store.prepareCaptureSource(f,"NLINK11-$sequence.JPG",snapshot,false,"DCIM",
                    SystemClock.elapsedRealtimeNanos(),p::sourceReceipt,{},intentMode)
                check(tickets.none{store.studio.job(it)!=null})
                check(entry.source.isFile&&!entry.queued.exists())
                File(root,"$sequence-stage.txt").writeText(id)
                result.putString("stage","Source committed privately; both normal Room jobs absent. Restart before recover.")
                return@runBlocking
            }
            if(mode=="recover"){
                check(File(root,"$sequence-stage.txt").readText()==id)
                store.recoverCapturedSources()
            }else{
                val camera=com.nikonlink.app.camera.gallery.CameraFile(11,"NLINK11-$sequence.JPG",f.length(),0x3801,1,
                    com.nikonlink.app.camera.gallery.CameraFileFormat.JPEG,1700000011000L)
                val saved=transfer.saveAutomatic(f,camera,camera.fileName,p.copy(recipe=snapshot))
                check(saved is com.nikonlink.app.camera.gallery.TransferManager.SaveOutcome.Saved)
            }
            kotlinx.coroutines.withTimeout(90000){
                while(tickets.any{store.studio.job(it)?.state!="done"}){
                    tickets.mapNotNull{store.studio.job(it)}.forEach{if(it.state in setOf("failed","blocked_base"))error(it.state+": "+it.failure)}
                    delay(100)
                }
            }
            val jobs=tickets.map{checkNotNull(store.studio.job(it))}
            check(jobs[0].destination!=jobs[1].destination)
            val resolver=targetContext.contentResolver
            val identity=jobs.map{job->
                val u=android.net.Uri.parse(job.destination)
                val bitmap=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                resolver.openInputStream(u)!!.use{android.graphics.BitmapFactory.decodeStream(it,null,bitmap)}
                val sha=java.security.MessageDigest.getInstance("SHA-256")
                resolver.openInputStream(u)!!.use{f->val b=ByteArray(64*1024)
                    while(true){val n=f.read(b);if(n<0)break;if(n>0)sha.update(b,0,n)}
                }
                check(bitmap.outWidth>0&&bitmap.outHeight>0)
                val size=bitmap.outWidth to bitmap.outHeight
                Triple(job.destination,size,sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
            }
            check(identity[0].second.first==2560&&identity[1].second==(3276 to 2191))
            check(identity[0].third!=identity[1].third)
            if(fatalNote.exists()){
                val rec=fatalNote.readText().split('|')
                val role=rec[1].toInt()
                check(rec[0]==tickets[role]&&sourceUri(rec[3])==identity[role].first)
                val finalUri=android.net.Uri.parse(identity[role].first)
                val status=resolver.query(finalUri,arrayOf("mime_type","is_pending"),null,null,null)!!.use {
                    check(it.moveToFirst()&&it.getString(0)=="image/jpeg"&&it.getInt(1)==0);it.getString(0)
                }
                result.putString("hardCrashRecovered",rec.joinToString("|")+" | committed | "+status)
            }
            val mid=File(root,"$sequence-encoder-crash.txt")
            if(mid.exists()){
                val v=mid.readText().split('|');check(v[0]==tickets[1]&&v[1].toInt() in 480..2190)
                check(v[2].toLong()>4096&&v[3].startsWith("finish-stream-"))
                val kept=File(targetContext.cacheDir,"other-owned-control11.txt")
                check(kept.readText()=="not a JPEG stream scratch")
                result.putString("realMidEncodeRecovered",v.joinToString("|")+" | reopened | unrelatedKept=true | orphanExists="+File(targetContext.cacheDir,v[3]).exists())
            }
            val text=identity.joinToString("\n")
            val record=File(root,"$sequence-published.txt")
            if(record.exists())check(record.readText()==text){"previous quick/full URI or read-back changed"}
            else record.writeText(text)
            result.putString("actualPublicVersions",text)
            result.putString("kind","APK production render, durable Room, actual MediaStore readback; test graphic, no perf")
        }
    }


    @Suppress("DEPRECATION")
    private fun c11ActualColorMarker(out:android.os.Bundle) {
        val root=File(targetContext.filesDir,"c11-check")
        val result=org.json.JSONArray()
        val work=File(targetContext.filesDir,"c11-color-"+android.os.SystemClock.elapsedRealtimeNanos())
        check(work.mkdir());out.putString("c11ColorDirectory",work.name)
        val w=384;val h=2704
        val rgb=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        val opts=android.graphics.BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=rgb}
        val neutral=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        var normalizedPositive:Int?=null;var normalizedGamma:Int?=null
        var realOutputPositive:Int?=null;var realOutputGamma:Int?=null
        val points=intArrayOf(32,160,288,416,544,672,800,928)
        fun maxDifference(a:Int,b:Int)=listOf(16,8,0).maxOf{sh->
            kotlin.math.abs((a ushr sh and 255)-(b ushr sh and 255))}
        for(name in listOf("srgb-neg","gamma-pos","untagged")){
            val origin=File(root,"c11-fx-"+name+".jpg")
            val source=checkNotNull(android.graphics.BitmapFactory.decodeFile(origin.absolutePath,opts))
            check(source.width==w&&source.height==h&&source.colorSpace?.isSrgb==true)
            val reference=IntArray(points.size){source.getPixel(80,points[it])}
            source.recycle()
            val sample=reference[0]
            if(name=="srgb-neg")normalizedPositive=sample
            if(name=="gamma-pos")normalizedGamma=sample
            val sourceExif=androidx.exifinterface.media.ExifInterface(origin)
            val output=File(work,name+"-normalized.jpg")
            val off=File(work,name+"-metadata-off.jpg")
            fun encode(f:File,normalize:Boolean):IntArray{
                val absolute=IntArray(points.size)
                var top=0
                val trace=ExportPerf.Trace("A",scanline={pixels,width,rows->
                    check(width==w&&pixels.size==w*rows)
                    for(k in points.indices)if(points[k] in top until top+rows)
                        absolute[k]=pixels[(points[k]-top)*w+80]
                    top+=rows
                },bandRows=96)
                val measured=ExportPerf.record(trace){ScanlineSrgb11.run(normalize){
                    JpegStreaming.write(f,{origin.inputStream()},neutral,1,{},96,true)
                }}
                check(measured?.width==w&&measured.height==h&&top==h&&absolute.all{it ushr 24==255})
                FinishJpegExif.write(f,sourceExif,neutral,w,h,false,normalize)
                return absolute
            }
            val actual=encode(output,true)
            val checkOff=encode(off,false)
            check(actual.contentEquals(checkOff)){"metadata changed pre-encode RGB for $name"}
            val inputVsScan=points.indices.maxOf{maxDifference(actual[it],reference[it])}
            // Independently normalized full input is the oracle, not another streamed output.
            // Sample only the centers of the 128-row flat colour patches.
            check(inputVsScan<=2){"true stream ignored or misapplied source transfer for $name: max=$inputVsScan"}
            if(name=="srgb-neg")realOutputPositive=actual[0]
            if(name=="gamma-pos")realOutputGamma=actual[0]
            val e=androidx.exifinterface.media.ExifInterface(output)
            check(e.getAttributeInt("ColorSpace",-1)==1&&e.getAttributeInt("Orientation",-1)==1)
            check(e.getAttribute("LensMake")=="C11 Synthetic Lens Make"&&e.getAttribute("LensModel")=="C11 Synthetic Lens")
            val expected=when(name){"srgb-neg"->-28.0/3;"gamma-pos"->7.0/3;else->0.0}
            check(kotlin.math.abs(e.getAttributeDouble("ExposureBiasValue",1000.0)-expected)<.000001)
            check(e.getAttribute("BodySerialNumber")==null&&e.getAttribute("ImageUniqueID")==null)
            // The encoders must only differ by metadata. Host independently checks APP2/SOS bytes and real LCMS profile.
            val a=checkNotNull(android.graphics.BitmapFactory.decodeFile(output.absolutePath,opts))
            val b=checkNotNull(android.graphics.BitmapFactory.decodeFile(off.absolutePath,opts))
            var changed=0;var inputVsPublished=0
            try{
                inputVsPublished=points.indices.maxOf{maxDifference(a.getPixel(80,points[it]),reference[it])}
                check(inputVsPublished<=5){"encoded real output color mismatch for $name: max=$inputVsPublished"}
                val aa=IntArray(w);val bb=IntArray(w)
                for(y in 0 until h){
                    a.getPixels(aa,0,w,0,y,w,1);b.getPixels(bb,0,w,0,y,w,1)
                    for(x in aa.indices)if(aa[x]!=bb[x])changed++
                }
            }finally{a.recycle();b.recycle()}
            // Colour-managed decode may differ by 1 code because the profiles are expressed
            // through separate conversions. Exact raw encoded pixel parity is a host gate.
            result.put(org.json.JSONObject().put("name",name).put("normalizedSourceProbe",sample)
                .put("bias",e.getAttribute("ExposureBiasValue")).put("lens",e.getAttribute("LensMake"))
                .put("preEncodeChecks",org.json.JSONArray(actual.toList()))
                .put("inputChecks",org.json.JSONArray(reference.toList()))
                .put("inputVsStreamingMax",inputVsScan)
                .put("inputVsEncodedReadbackMax",inputVsPublished)
                .put("managedReadbackChangedPixels",changed))
        }
        check(normalizedGamma!=null&&normalizedPositive!=null&&maxDifference(normalizedGamma,normalizedPositive)>=8)
        check(realOutputGamma!=null&&realOutputPositive!=null&&maxDifference(realOutputGamma,realOutputPositive)>=8)
        out.putString("c11ColorMarker",result.toString())
    }

    private fun pairedRawDelivery11(result:Bundle){
        val (store,transfer)=globals()
        val shot=requireNotNull(args.getString("shot11")).also{require(it.matches(Regex("[a-z0-9-]{1,40}")))}
        val orphan=args.getString("pairedRaw11")=="orphan"
        val loc=File(targetContext.filesDir,"c11-check/official-z8.NEF")
        fun sha(b:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(b)
            .joinToString(""){"%02x".format(it.toInt() and 255)}
        val actual=sha(loc.readBytes())
        check(actual=="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097")
        val pair=File(targetContext.filesDir,"c11-check/original-hidden-z8.jpg")
        if(!pair.exists()){
            val encoded=java.io.FileInputStream(loc).use {
                NefEmbeddedPreview.completePreview(it.channel,loc.length())
            }
            checkNotNull(encoded);pair.writeBytes(encoded)
        }
        val jpeg=CameraFile(101,shot+".JPG",pair.length(),0x3801,1,CameraFileFormat.JPEG,1700000123456L)
        val raw=CameraFile(102,shot+".NEF",loc.length(),0x3000,2,CameraFileFormat.RAW,1700000123456L)
        val events=mapOf(101 to "emulated-app-receipt11-$shot",102 to "emulated-app-receipt11-$shot")
        val snapshot=FinishRecipe(export=ExportLayer(jpegQuality=91))
        val later=snapshot.copy(export=snapshot.export.copy(jpegQuality=74))
        fun plan(f:CameraFile,recipe:FinishRecipe)=checkNotNull(com.nikonlink.app.camera.gallery.planCameraIntake(
            com.nikonlink.app.camera.gallery.CameraIntakeOrigin.CAPTURE,listOf(f),true,true,
            com.nikonlink.app.camera.gallery.AutoOutput.Mode.JPEG,recipe,"DCIM","task11-functional-z8",
            delivery=AutoDelivery11.BOTH,observedBinding="functional11-$shot",trustedCaptureEvents=events).outputs[f.handle])
        val full=plan(raw,snapshot);val fast=plan(jpeg,later)
        check(full.pairedDeliveryGroup==fast.pairedDeliveryGroup&&full.delivery==AutoDelivery11.FULL&&fast.delivery==AutoDelivery11.QUICK)
        val group=checkNotNull(full.pairedDeliveryGroup)
        val digest=CaptureVersions11.hash(FinishJson.toJson(snapshot).toString())
        val quickId=CaptureVersions11.id(group,digest,true)
        val fullId=CaptureVersions11.id(group,digest,false,awaitPairedQuick=true)
        runBlocking{
            val saved=transfer.saveAutomatic(loc,raw,raw.fileName,full)
            check(saved is TransferManager.SaveOutcome.Saved&&saved.privateSource&&saved.path.startsWith("file:"))
            val blocked=checkNotNull(store.studio.job(fullId))
            check(blocked.destination.isBlank()&&blocked.source.endsWith("origin.nef")&&store.studio.job(quickId)==null)
            if(!orphan){
                transfer.saveAutomatic(pair,jpeg,jpeg.fileName,fast).also{check(it is TransferManager.SaveOutcome.Saved)}
                val first=checkNotNull(store.studio.job(quickId))
                check(first.source.endsWith("origin.jpg")&&first.value().export.jpegQuality==91)
            }
            kotlinx.coroutines.withTimeout(170_000){
                while(listOf(quickId,fullId).any{store.studio.job(it)?.state!="done"}){
                    listOf(quickId,fullId).mapNotNull(store.studio::job).forEach{if(it.state in setOf("failed","blocked_base"))error(it.state+": "+it.failure)}
                    delay(150)
                }
            }
            val rows=listOf(quickId,fullId).map{ id->
                val output=checkNotNull(store.studio.job(id))
                val input=android.net.Uri.parse(output.destination)
                val dims=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                val bytes=targetContext.contentResolver.openInputStream(input)!!.use{it.readBytes()}
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,dims)
                org.json.JSONObject().put("ticket",id).put("uri",output.destination).put("sourceFile",
                    output.source.substringAfterLast('/')).put("size",""+dims.outWidth+"x"+dims.outHeight)
                    .put("sha",sha(bytes)).put("recipeQuality",output.value().export.jpegQuality)
            }
            check(rows[0].getString("size").substringBefore("x").toInt()<=2560)
            check(rows[0].getString("sourceFile")==if(orphan)"origin.nef" else "origin.jpg")
            check(rows[0].getInt("recipeQuality")==91)
            check(rows[1].getString("size")=="8280x5520")
            result.putBoolean("rawOnlyNoCompanion",orphan)
            check(rows[0].getString("uri")!=rows[1].getString("uri"))
            result.putString("paired11",org.json.JSONArray(rows).toString())
            result.putString("paired11OriginalSha",actual)
            result.putString("paired11SourceProof","trusted fixed test callback token, actual Z8 NEF and its real extracted JPEG; camera transport not tested")
        }
    }
    private fun findSurface(v:View):SurfaceView? {
        if(v is SurfaceView)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)findSurface(v.getChildAt(i))?.let{return it}
        return null
    }
    private fun numeric(surface:SurfaceView):List<Int>? {
        val b=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888)
        val done=CountDownLatch(1);var code=-1
        try{
            runOnMainSync{PixelCopy.request(surface,b,{code=it;done.countDown()},Handler(Looper.getMainLooper()))}
            if(!done.await(500,TimeUnit.MILLISECONDS)||code!=PixelCopy.SUCCESS)return null
            return (0..15).map{i->b.getPixel(i*10+5,45) and 255}
        }finally{if(done.count==0L)b.recycle()}
    }
    private fun sample(surface:SurfaceView):Long? {
        val b=Bitmap.createBitmap(32,18,Bitmap.Config.ARGB_8888)
        val done=CountDownLatch(1);var code=-1
        try{
            runOnMainSync{PixelCopy.request(surface,b,{code=it;done.countDown()},Handler(Looper.getMainLooper()))}
            if(!done.await(300,TimeUnit.MILLISECONDS)||code!=PixelCopy.SUCCESS)return null
            val a=IntArray(32*18);b.getPixels(a,0,32,0,0,32,18)
            var hash=0L
            for(v in a)hash=hash*31+v
            return hash
        }finally{if(done.count==0L)b.recycle()}
    }
}



