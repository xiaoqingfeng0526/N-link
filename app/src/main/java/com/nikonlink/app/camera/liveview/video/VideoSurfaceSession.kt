package com.nikonlink.app.camera.liveview.video

import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

internal data class VideoFrameStats(val backend:String,val hardware:Boolean,val source:String,val output:String,
    val bytes:Long,val framesIn:Long,val framesRendered:Long,val rejected:Long,val missing:Long,
    val errors:Long,val maximumGapMs:Double,val p50Ms:Double,val p95Ms:Double,val p99Ms:Double,
    val decoded:Long=0,val minuteDelayAndGaps:String="",val gpuPreviewFrames:Long=0,val switches:Long=0,val failedLook94:Long?=null,
    val lx:LxGenerationStats?=null)
internal class VideoMetrics(val source:String,private val drawTick:(()->Unit)?=null) {
    // LX65 retires previews without a render callback. Lifetime totals cannot measure live work.
    @Volatile var lxGeneration:LxGenerationMeter?=null
    private class LxLoad(val depth:Long,val oldestNs:Long)
    @Volatile private var lxLoad=LxLoad(0,0)
    fun publishLxLoad(depth:Int,oldestNs:Long){
        lxLoad=LxLoad(depth.toLong(),oldestNs)
    }
    fun exportBacklog(lx65:Boolean):Long {
        if(!lx65)return offered.get()-rendered.get()
        val load=lxLoad
        // A short tail can also be stuck. Use the monitor's 900 ms activity horizon
        // and the existing unknown-load verdict. Never age missing feedback into success.
        if(load.depth in 1L..4L && System.nanoTime()-load.oldestNs>900_000_000L)return -1L
        return load.depth
    }
    val bytes=AtomicLong();val offered=AtomicLong();val rendered=AtomicLong();val rejected=AtomicLong()
    val missing=AtomicLong();val errors=AtomicLong()
    val decoded=AtomicLong();val switched=AtomicLong();val effectsDrawn=AtomicLong()
    @Volatile var failedLook94:Long?=null
    @Volatile var phase="source-wait"
    private val first=System.nanoTime()
    private class Minute(val index:Int){
        val bins=LongArray(501)
        var n=0L;var over100=0L;var over200=0L;var maxGap=0L
        val contexts=linkedMapOf<String,Int>()
        fun pack():String {
            fun q(p:Double):Int{val at=kotlin.math.ceil(n*p).toLong().coerceAtLeast(1);var acc=0L;return bins.indices.firstOrNull{acc+=bins[it];acc>=at}?:0}
            return listOf(index,n,q(.5),q(.95),q(.99),over100,over200,maxGap/1e6,contexts).joinToString(":")
        }
    }
    private val minutes=ArrayList<Minute>()
    private var current:Minute?=null

    @Volatile var backend="";@Volatile var hardware=false;@Volatile var output=""
    private val delay=LongArray(1024);private var samples=0;private var last=0L;private var worst=0L
    fun presented(accepted:Long,stamp:Long)=presented(accepted,stamp,true)
    @Synchronized fun presented(accepted:Long,stamp:Long,advanced:Boolean){
        rendered.incrementAndGet()
        if(advanced)drawTick?.invoke()
        val bucket=((stamp-first).coerceAtLeast(0)/60_000_000_000L).coerceAtMost(120L).toInt()
        val m=current?.takeIf{it.index==bucket}?:Minute(bucket).also{minutes.add(it);current=it}
        if(last>0&&stamp>last){
            val gap=stamp-last
            worst=max(worst,gap);m.maxGap=max(m.maxGap,gap)
            if(gap>100_000_000L){m.over100++;m.contexts[phase]=(m.contexts[phase]?:0)+1}
            if(gap>200_000_000L)m.over200++
        }
        last=stamp
        if(accepted>0&&stamp>=accepted){
            val dt=stamp-accepted
            delay[samples%delay.size]=dt;samples++
            m.bins[(dt/1_000_000L).coerceAtMost(500L).toInt()]++;m.n++
        }
    }
    @Synchronized fun read():VideoFrameStats {
        val t=delay.copyOf(minOf(samples,delay.size)).sorted()
        fun q(p:Double)=if(t.isEmpty())0.0 else t[((t.size-1)*p).toInt()]/1e6
        return VideoFrameStats(backend,hardware,source,output,bytes.get(),offered.get(),rendered.get(),
            rejected.get(),missing.get(),errors.get(),worst/1e6,q(.5),q(.95),q(.99),decoded.get(),minutes.joinToString(";"){it.pack()},effectsDrawn.get(),switched.get(),failedLook94,lxGeneration?.snapshot())
    }
}
internal data class VideoOutputPolicy(val hdr:Boolean,val forceSdrTransfer:Boolean=true)
internal object VideoColorOutput {
    fun encoded(format:MediaFormat,source:MonitorColor,policy:VideoOutputPolicy):String {
        if(source.primaries!=MonitorPrimaries.UNKNOWN){
            format.setInteger(MediaFormat.KEY_COLOR_STANDARD,if(source.primaries==MonitorPrimaries.BT2020)
                MediaFormat.COLOR_STANDARD_BT2020 else MediaFormat.COLOR_STANDARD_BT709)
        }
        if(source.range!=MonitorRange.UNKNOWN){
            format.setInteger(MediaFormat.KEY_COLOR_RANGE,if(source.range==MonitorRange.LIMITED)
                MediaFormat.COLOR_RANGE_LIMITED else MediaFormat.COLOR_RANGE_FULL)
        }
        val hdr=source.transfer==MonitorTransfer.HLG||source.transfer==MonitorTransfer.PQ
        if(hdr&&(source.primaries!=MonitorPrimaries.BT2020||source.matrix!=MonitorMatrix.BT2020_NCL))
            throw IOException("HDR 标记与协商色域/矩阵不相符")
        if(source.transfer==MonitorTransfer.VENDOR_LOG)
            throw IOException("Log requires a verified transfer and gamut; not interpreted as HDR.")
        if(hdr&&policy.hdr){
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER,if(source.transfer==MonitorTransfer.HLG)
                MediaFormat.COLOR_TRANSFER_HLG else MediaFormat.COLOR_TRANSFER_ST2084)
            return "HDR Surface requested; presentation depends on actual display"
        }
        if(hdr) {
            // Android 12+ uses the standardized codec tone-map request; verify the returned format.
            if(android.os.Build.VERSION.SDK_INT<31||!policy.forceSdrTransfer)
                throw IOException("HDR to SDR tone map is unavailable for this decoder")
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST,MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            return "SDR codec tone map requested"
        }
        if(source.transfer==MonitorTransfer.SDR)
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER,MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        return if(source.transfer==MonitorTransfer.UNKNOWN) "Surface output; source transfer unknown" else "SDR Surface"
    }
}
internal class VideoSurfaceSession(private val context:android.content.Context,private val input:ShootingVideoSource,private val surface:Surface,
    private val policy:VideoOutputPolicy,private val drawTick:()->Unit,private val aux:()->VideoAux,
    private val effectSurface:()->Surface?,private val showEffects:(MonitorVisibility95)->Unit,
    private val auxSink:(VideoAuxSample)->Unit,private val callback:(VideoFrameStats,String?)->Unit):AutoCloseable {
    private val meters=VideoMetrics(input.description,drawTick)
    private var effects:EncodedPreviewGpu?=null
    private fun releaseEffects(){ effects?.close();effects=null }
    @Volatile private var closed=false
    // Private AVC measurement only. A user leaving the camera still aborts immediately.
    private class ReplayStopped28:Exception()
    @Volatile private var finishReplay28=false
    @Volatile private var stream:InputStream?=null
    @Volatile private var avcInput:CodecBytePump?=null
    @Volatile private var leaveHint=0
    fun leaveForTab(rate:Int){leaveHint=rate}
    private val worker=Thread({run()},"nlink-video-surface")
    private data class FixedDecode11A(val mime:String,val name:String,val receipt:(String)->Unit)
    @Volatile private var fixedDecode11A:FixedDecode11A?=null
    internal fun requireFixedDecoder11A(mime:String,name:String,receipt:(String)->Unit){
        check(worker.state==Thread.State.NEW && fixedDecode11A==null)
        check(mime in setOf(MediaFormat.MIMETYPE_VIDEO_AVC,MediaFormat.MIMETYPE_VIDEO_HEVC))
        check(name.matches(Regex("[a-zA-Z0-9_.-]{1,120}")))
        fixedDecode11A=FixedDecode11A(mime,name,receipt)
    }
    fun start(){worker.start()}
    override fun close(){
        closed=true
        worker.interrupt()
        avcInput?.requestStop()
        // Most sources close immediately; a USB reader with external ownership uses its bounded read timeout.
        runCatching{stream?.close()}
    }
    internal fun closeAndWaitForPrivateHarness(){
        check(Thread.currentThread()!=worker&&android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())
        if(input is ShootingVideoSource.Nlv1Stream && input.replay && Review04Avc.pending() && !closed){
            finishReplay28=true
            Review04Avc.event("replay stop requested; pending="+(meters.offered.get()-meters.rendered.get()))
            try{worker.join(1200)}finally{close()}
        }else close()
        worker.join(4000)
        check(!worker.isAlive){"Private codec owner did not finish"}
    }
    private fun run(){
        try{
            MonitorOwnership.one { epoch ->
                if(closed)return@one
                val route=input as? ShootingVideoSource.Managed
                fun present(s:ShootingVideoSource){
                    val gate=com.nikonlink.app.camera.gallery.studio.finish.ExportPressure
                    val encoded=s is Lx65Source||s is ShootingVideoSource.Nlv1Stream||s is ShootingVideoSource.EncodedFile||s is ShootingVideoSource.EncodedLive
                    if(fixedDecode11A!=null&&!encoded)throw IOException(
                        "STRICT_FIXED_RAW_NOT_VIDEO: no shader fallback on this requested route")
                    SystemCoop.monitorOwner(context).use {
                    gate.watchReadyVideo({meters.exportBacklog(s is Lx65Source)},encoded).use {
                        when(s) {
                            is Lx65Source->{
                                check(fixedDecode11A==null){"Use the v1 hardware probe for LX65"}
                                LxReplay.play(s,surface,meters,{closed},{avcInput=it},callback)
                            }
                            is ShootingVideoSource.Nlv1Stream->avc(s)
                            is ShootingVideoSource.EncodedFile->file(s)
                            is ShootingVideoSource.EncodedLive->live(s)
                            is ShootingVideoSource.RawFrames->RawMonitorGl.play(context,s,surface,policy,meters,{closed},callback,aux,auxSink)
                            else->error("Not a video surface stream")
                        }
                    }
                    }
                }
                if(route==null)present(input)
                else{
                    MonitorOwnership.requireLive(route){closed}
                    route.provider.acquire(MonitorAcquire(epoch){closed||ShootingVideoInput.source()!==route}).use { l ->
                        MonitorOwnership.requireLive(route){closed}
                        check(l.source.size==route.size){"新布局须重新声明并绑定"}
                        try{present(l.source)}
                        finally{
                            val hint=leaveHint
                            if(hint in setOf(3,5)){
                                Thread.interrupted()
                                runCatching{route.provider.onLeaving(hint)}
                            }
                        }
                    }
                }
            }
            if(!closed&&!finishReplay28)callback(meters.read(),"视频流已结束")
        }catch(t:Exception){
            if(!closed) {meters.errors.incrementAndGet();callback(meters.read(),t.message?:t.javaClass.simpleName)}
        }finally{runCatching{stream?.close()};stream=null}
    }
    private fun decoder(format:MediaFormat,surface:Surface):MediaCodec {
        val mime=requireNotNull(format.getString(MediaFormat.KEY_MIME))
        val names=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
            !it.isEncoder&&it.supportedTypes.any{x->x.equals(mime,true)}
        }.sortedByDescending{it.isHardwareAccelerated}
        fixedDecode11A?.let{strict->
            if(!mime.equals(strict.mime,true))
                throw IOException("STRICT_FIXED_SOURCE_MIME expected="+strict.mime+" actual="+mime)
            val i=names.singleOrNull{it.name==strict.name}
                ?:throw IOException("STRICT_FIXED_COMPONENT_MISSING requested="+strict.name+
                    " advertised="+names.joinToString("|"){it.name})
            if(!i.isHardwareAccelerated||i.isSoftwareOnly||!i.isVendor)
                throw IOException("STRICT_FIXED_SOFTWARE_REJECTED component="+i.name)
            if(!i.getCapabilitiesForType(mime).isFormatSupported(format))
                throw IOException("STRICT_FIXED_UNSUPPORTED_FORMAT component="+i.name+" format="+format)
            var c:MediaCodec?=null
            try{
                val picked=MediaCodec.createByCodecName(i.name)
                c=picked
                val opened=picked.codecInfo
                check(picked.canonicalName==i.canonicalName&&opened.isHardwareAccelerated&&
                    !opened.isSoftwareOnly&&opened.isVendor){"actual opened decoder is not the pinned hardware"}
                picked.configure(format,surface,null,0);picked.start()
                meters.hardware=true;meters.backend=picked.canonicalName
                strict.receipt("requested="+i.name+" canonical="+picked.canonicalName+
                    " vendor="+opened.isVendor+" hardware="+opened.isHardwareAccelerated+
                    " software="+opened.isSoftwareOnly+" actualSink=directSurface mimicFallback=false"+
                    " mime="+mime+" codecInputFormat="+format)
                return picked
            }catch(e:Exception){
                runCatching{c?.release()}
                throw IOException("STRICT_FIXED_CODEC_INIT component="+i.name+" error="+e.javaClass.simpleName+
                    ": "+e.message,e)
            }
        }
        var last:Exception?=null
        for(i in names){
            var c:MediaCodec?=null
            try{
                if(!i.getCapabilitiesForType(mime).isFormatSupported(format))continue
                c=MediaCodec.createByCodecName(i.name)
                c.configure(format,surface,null,0);c.start()
                meters.hardware=i.isHardwareAccelerated;meters.backend=i.name
                return c
            }catch(e:Exception){last=e;runCatching{c?.release()}}
        }
        throw IOException("No usable decoder for "+mime,last)
    }
    private inner class Output(private val d:MediaCodec) {
        private val pts=LongArray(64){Long.MIN_VALUE};private val accepted=LongArray(64)
        private val info=MediaCodec.BufferInfo();private var slot=0
        private var lastReport=0L
        private var firstPts=Long.MIN_VALUE
        private var wall=0L
        fun mark(p:Long){
            val stamp=System.nanoTime()
            pts[slot]=p;accepted[slot]=stamp;slot=(slot+1)%pts.size
            P5AvcWindow.accepted(p,stamp)
            Review04Avc.accept(p,stamp)
            meters.offered.incrementAndGet()
        }
        fun sync(p:Long){
            if(firstPts==Long.MIN_VALUE){firstPts=p;wall=System.nanoTime();return}
            val deadline=wall+(p-firstPts)*1000
            if(deadline-System.nanoTime()>1_000_000_000L) throw IOException("Replay clock discontinuity; reopen generation")
            // A later input deadline does NOT prevent making previously submitted frames visible.
            while(!closed){
                val ns=deadline-System.nanoTime()
                if(ns<=0)return
                val before=System.nanoTime()
                drain((ns/1000).coerceIn(1L,4000L),onlyInitialWait=true)
                val left=deadline-System.nanoTime()
                if(left>700_000L&&System.nanoTime()-before<180_000L)Thread.sleep(0,300_000)
            }
        }
        private var converted=false
        private var refused=false
        private var formatSeen=false
        private var codedWidth=input.size.first
        private var codedHeight=input.size.second
        private val layer48=MonitorLayer48.scoped(showEffects)
        private fun route(){
            if(fixedDecode11A!=null){
                if(aux().active)throw IOException("STRICT_FIXED_AUX_REJECTED: no GLES conversion on this route")
                return
            }
            // Managed providers may reopen with different signal metadata. A previous
            // SDR selection cannot become a look on an HDR-to-SDR decoder output.
            val nativeSdr=meters.output.startsWith("SDR Surface")
            val current=aux()
            val request=(current.measure||current.look&&nativeSdr)&&formatSeen&&!policy.hdr&&meters.output.startsWith("SDR")
            if(meters.failedLook94!=null&&meters.failedLook94!=current.lookEpoch94){
                meters.output=meters.output.substringBefore("; GPU 效果不可用")
                meters.failedLook94=null
                refused=false
            }
            fun reject94(epoch:Long, reason:String?){
                if(epoch!=current.lookEpoch94)return
                refused=true
                meters.failedLook94=epoch
                meters.output=meters.output.substringBefore("; GPU 效果不可用")+"; GPU 效果不可用"+
                    (reason?.let { ": "+it }?:"")
            }
            if(!request)refused=false
            if(request&&!refused&&effects==null){
                effectSurface()?.let{target->
                    val id=layer48.newEffect()
                    effects=EncodedPreviewGpu(context,target,codedWidth,codedHeight,{
                        val a=aux()
                        if(nativeSdr||!a.look)a else a.copy(look=false,photoLut47=null)
                    },auxSink){epoch->
                        if(!closed&&aux().lookEpoch94==epoch)layer48.firstEffect(id,epoch)
                    }
                }
            }
            val effect=effects
            if(effect!=null)meters.effectsDrawn.set(effect.frames.get())
            if(!request&&!converted&&effect!=null){
                // User disabled the effect before the worker finished initializing.
                releaseEffects()
            }else if(converted&&(!request||effect?.failure!=null)){
                if(effect?.failure!=null){
                    reject94(effect.attempted94,effect.failure)
                }
                try{
                    d.setOutputSurface(surface);converted=false;layer48.direct();meters.switched.incrementAndGet()
                    releaseEffects()
                }catch(t:Exception){throw IOException("视频效果无法回直出，需要重新连接",t)}
            }else if(request&&!refused&&!converted&&effect?.input!=null&&effect.failure==null){
                try{d.setOutputSurface(checkNotNull(effect.input));converted=true;meters.switched.incrementAndGet()}
                catch(t:Exception){reject94(current.lookEpoch94,null);releaseEffects()}
            }else if(effect?.failure!=null&&!converted){
                reject94(effect.attempted94,effect.failure);releaseEffects()
            }
        }
        init {
            d.setOnFrameRenderedListener({_,p,_->
                var a=0L
                synchronized(this){for(i in pts.indices)if(pts[i]==p){a=accepted[i];pts[i]=Long.MIN_VALUE;break}}
                // Some guest codecs report a host-relative timestamp. Measure delivery to
                // the observation callback with the same monotonic clock as acceptance.
                if(!closed){
                    layer48.rendered(p)
                    val stamp=System.nanoTime()
                    meters.presented(a,stamp)
                    P5AvcWindow.rendered(p,a,stamp)
                    Review04Avc.drawn(p,a,stamp,meters.phase)
                }
            },android.os.Handler(android.os.Looper.getMainLooper()))
        }
        private var lastProbeDrain=0L
        fun drain(timeout:Long=0L,onlyInitialWait:Boolean=false):Boolean {
            route()
            var wait=timeout
            while(!closed){
                val probe=Review04Avc.pending()
                val started=if(probe)System.nanoTime() else 0L
                val cpu0=if(probe)android.os.Debug.threadCpuTimeNanos() else -1L
                val currentWait=wait
                if(onlyInitialWait)wait=0L
                if(probe){
                    val last=lastProbeDrain
                    if(last!=0L&&started-last>=100_000_000L)
                        Review04Avc.event("codec drain call gap beforeNs="+last+" afterNs="+started)
                    lastProbeDrain=started
                }
                val outputSlot=d.dequeueOutputBuffer(info,currentWait)
                if(probe){
                    val ended=System.nanoTime()
                    if(ended-started>=100_000_000L){
                        val cpu1=android.os.Debug.threadCpuTimeNanos()
                        val cpu=if(cpu0>=0L&&cpu1>=cpu0)(cpu1-cpu0).toString() else "unknown"
                        Review04Avc.event("slow codec drain beforeNs="+started+" afterNs="+ended+
                            " threadCpuNs="+cpu+" timeoutUs="+currentWait+" slot="+outputSlot+" pts="+
                            (if(outputSlot>=0)info.presentationTimeUs.toString() else "none"))
                    }
                }
                when(val i=outputSlot){
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f=d.outputFormat
                        // Validate every format change, including mid-stream changes, before
                        // releasing the next video buffer. A missing tag may inherit an explicit
                        // SDR source declaration, but a contradictory tag must never do so.
                        val transfer=if(f.containsKey(MediaFormat.KEY_COLOR_TRANSFER))
                            f.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else null
                        val conflict=when {
                            meters.output.startsWith("SDR codec")&&transfer!=MediaFormat.COLOR_TRANSFER_SDR_VIDEO ->
                                "Decoder did not confirm SDR tone mapping"
                            meters.output.startsWith("SDR Surface")&&transfer!=null&&transfer!=MediaFormat.COLOR_TRANSFER_SDR_VIDEO ->
                                "SDR 监看信号发生变化，请重新选择视频来源"
                            meters.output.startsWith("Surface output")&&
                                (transfer==MediaFormat.COLOR_TRANSFER_HLG||transfer==MediaFormat.COLOR_TRANSFER_ST2084) ->
                                "HDR 输出缺少明确输入描述"
                            else -> null
                        }
                        if(conflict!=null){
                            layer48.invalidate(aux().lookEpoch94)
                            meters.output="视频信号不匹配"
                            throw IOException(conflict)
                        }
                        codedWidth=f.getInteger(MediaFormat.KEY_WIDTH,codedWidth)
                        codedHeight=f.getInteger(MediaFormat.KEY_HEIGHT,codedHeight)
                        formatSeen=true
                        meters.output+=" actual="+f
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER ->return false
                    else ->if(i>=0){
                        meters.phase="codec-output"
                        if(info.size!=0){
                            meters.decoded.incrementAndGet()
                            Review04Avc.decoded(info.presentationTimeUs)
                            if(!converted)layer48.submittedDirect(info.presentationTimeUs,aux().lookEpoch94)
                        }
                        d.releaseOutputBuffer(i,info.size!=0)
                        if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return true
                        val now=SystemClock.elapsedRealtime()
                        if(now-lastReport>=300){lastReport=now;callback(meters.read(),null)}
                    }
                }
            }
            return true
        }
    }
    private fun avc(src:ShootingVideoSource.Nlv1Stream) {
        val f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,src.size.first,src.size.second)
        meters.output=VideoColorOutput.encoded(f,src.color,policy)
        val d=decoder(f,surface)
        try{
            val output=Output(d)
            val parser=Nlv1(src.wire.session,src.wire.epoch,src.wire.maxSubmit) {au,n,p,_->
                if(finishReplay28)throw ReplayStopped28()
                if(src.replay){
                    val before=if(Review04Avc.pending())System.nanoTime() else 0L
                    output.sync(p)
                    if(before>0L){
                        val after=System.nanoTime()
                        if(after-before>=100_000_000L)Review04Avc.event("slow replay sync pts="+p+" beforeNs="+before+" afterNs="+after)
                    }
                }
                if(finishReplay28)throw ReplayStopped28()
                output.drain()
                P5AvcWindow.offered(p)
                Review04Avc.offer(p)
                if(closed) false else {
                    // This synchronous copy is into the codec-owned input; no borrowed AU escapes.
                    val at=d.dequeueInputBuffer(if(src.replay)18000 else 0)
                    if(at<0){Review04Avc.reject(p,0,"codec-no-input-slot");false}
                    else {
                        val b=requireNotNull(d.getInputBuffer(at));b.clear()
                        if(b.capacity()<n){
                            Review04Avc.reject(p,0,"codec-input-capacity")
                            d.queueInputBuffer(at,0,0,p,0);false
                        }
                        else {
                            b.put(au,0,n)
                            synchronized(output){output.mark(p)}
                            try{
                                d.queueInputBuffer(at,0,n,p,0)
                                Review04Avc.queueReturned(p,true)
                            }catch(e:Exception){Review04Avc.queueReturned(p,false);throw e}
                            true
                        }
                    }
                }
            }
            if(Review04Avc.pending())parser.diagnosticDrop=Review04Avc::reject
            val trace=Review04Avc.pending()
            val reader=CodecBytePump(src.input::open,
                if(trace)({before,after,n->Review04Avc.event("slow source read beforeNs="+before+" afterNs="+after+" bytes="+n)}) else null)
            avcInput=reader
            try{
                if(closed)reader.requestStop()
                avcLoop@while(!closed&&!finishReplay28){
                    output.drain()
                    meters.phase="source-wait"
                    when(reader.pull(4){bytes,n->
                        meters.bytes.addAndGet(n.toLong());parser.feed(bytes,0,n)
                        meters.rejected.set(parser.dropped);meters.missing.set(parser.droppedMissing);meters.errors.set(parser.damaged)
                    }){
                        CodecBytePump.Pull.END->{if(!closed)parser.finish();break@avcLoop}
                        CodecBytePump.Pull.DATA,CodecBytePump.Pull.IDLE->Unit
                    }
                }
            }catch(stop:ReplayStopped28){
                check(finishReplay28)
                parser.close()
            }finally{
                try{reader.close()}
                finally{
                    avcInput=null
                    if(trace)Review04Avc.event("source pipe peakQueued="+reader.peakQueued+" slots="+CodecBytePump.SLOTS+
                        " bytesPerSlot="+CodecBytePump.BLOCK)
                }
            }
            if(!closed)end(d,output)
            if(finishReplay28&&!closed){
                // EOS may be dequeued before a queued OnFrameRenderedListener has run.
                val limit=SystemClock.elapsedRealtime()+160
                while(!closed&&meters.rendered.get()<meters.offered.get()&&SystemClock.elapsedRealtime()<limit)
                    Thread.sleep(2)
                Review04Avc.event("replay drained offered="+meters.offered.get()+" rendered="+meters.rendered.get())
            }
        }finally{runCatching{d.stop()};d.release();releaseEffects()}
    }

    private fun live(src:ShootingVideoSource.EncodedLive){
        val f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC,src.size.first,src.size.second)
        if(src.codec==VideoCodec.HEVC_MAIN10)f.setInteger(MediaFormat.KEY_PROFILE,
            android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,src.access.maxAu)
        meters.output=VideoColorOutput.encoded(f,src.color,policy)
        val d=decoder(f,surface)
        try{
            val o=Output(d)
            var rejectedCodec=0L
            while(!closed){
                meters.phase="source-wait"
                o.drain()
                val live=src.access.next(4L){b,n,p->
                    meters.bytes.addAndGet(n.toLong())
                    o.drain()
                    meters.phase="codec-input"
                    val at=d.dequeueInputBuffer(8000L)
                    if(at<0){rejectedCodec++;src.access.decoderStalled()}
                    else {
                        val dest=requireNotNull(d.getInputBuffer(at));dest.clear()
                        if(n>dest.remaining()){
                            d.queueInputBuffer(at,0,0,p,0);src.access.decoderStalled();rejectedCodec++
                        }else{
                            dest.put(b,0,n);synchronized(o){o.mark(p)};d.queueInputBuffer(at,0,n,p,0)
                        }
                    }
                }
                val m=src.access.stats();meters.rejected.set(m.rejected+rejectedCodec);meters.missing.set(m.missing)
                o.drain()
                if(!live)break
            }
            if(!closed)end(d,o)
        }finally{runCatching{d.stop()};d.release();releaseEffects()}
    }
    private fun end(d:MediaCodec,o:Output){
        val until=SystemClock.elapsedRealtime()+600
        var eos=false
        while(!closed&&SystemClock.elapsedRealtime()<until){
            if(!eos){
                val i=d.dequeueInputBuffer(1000)
                if(i>=0){d.queueInputBuffer(i,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM);eos=true}
            }
            if(o.drain(5000)&&eos)break
        }
    }
    private fun file(src:ShootingVideoSource.EncodedFile) {
        do {
            val extract=MediaExtractor()
            try{
                extract.setDataSource(src.path.absolutePath)
                val expected=if(src.codec==VideoCodec.AVC)MediaFormat.MIMETYPE_VIDEO_AVC else MediaFormat.MIMETYPE_VIDEO_HEVC
                val track=(0 until extract.trackCount).firstOrNull{extract.getTrackFormat(it).getString(MediaFormat.KEY_MIME)==expected}
                    ?:throw IOException("File has no track for "+expected)
                val fmt=extract.getTrackFormat(track)
                if(src.codec==VideoCodec.HEVC_MAIN10)fmt.setInteger(MediaFormat.KEY_PROFILE,
                    android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
                extract.selectTrack(track)
                val actualTransfer=if(fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER))fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
                val expectedTransfer=when(src.color.transfer){
                    MonitorTransfer.HLG->MediaFormat.COLOR_TRANSFER_HLG
                    MonitorTransfer.PQ->MediaFormat.COLOR_TRANSFER_ST2084
                    MonitorTransfer.SDR->MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                    else->0
                }
                if(actualTransfer!=0&&expectedTransfer!=0&&actualTransfer!=expectedTransfer)
                    throw IOException("文件实际传递函数与选定描述不同")
                meters.output=VideoColorOutput.encoded(fmt,src.color,policy)
                val d=decoder(fmt,surface)
                try{
                    val output=Output(d)
                    // Known, no-B fixture: keep the same decoder and monotonic presentation
                    // clock at a clean file IDR. Do not reinitialize the codec each 1.2 s.
                    var cycleOffset=0L;var lastSample=Long.MIN_VALUE;var step=33333L
                    while(!closed){
                        output.drain()
                        val i=d.dequeueInputBuffer(8000)
                        if(i<0)continue
                        val buf=requireNotNull(d.getInputBuffer(i));buf.clear()
                        var sample=extract.sampleTime
                        if(sample<0&&src.loop&&lastSample>=0L){
                            extract.seekTo(0,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            sample=extract.sampleTime
                            if(sample>=0L&&extract.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC!=0){
                                cycleOffset+=lastSample+step-sample
                                lastSample=Long.MIN_VALUE
                            }else throw IOException("Replay can only loop onto its initial sync sample")
                        }
                        if(sample<0){d.queueInputBuffer(i,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM);break}
                        if(lastSample!=Long.MIN_VALUE&&sample>lastSample)step=sample-lastSample
                        lastSample=sample
                        val p=cycleOffset+sample
                        val n=extract.readSampleData(buf,0)
                        if(n<=0||n>buf.capacity())throw IOException("Unsupported compressed sample size: "+n)
                        meters.phase="replay-pace"
                        output.sync(p)
                        Review04Avc.offer(p)
                        meters.bytes.addAndGet(n.toLong())
                        synchronized(output){output.mark(p)}
                        try{
                            d.queueInputBuffer(i,0,n,p,0)
                            Review04Avc.queueReturned(p,true)
                        }catch(e:Exception){Review04Avc.queueReturned(p,false);throw e}
                        extract.advance()
                    }
                    val deadline=SystemClock.elapsedRealtime()+600
                    while(!closed&&SystemClock.elapsedRealtime()<deadline&&!output.drain(5000)){}
                }finally{runCatching{d.stop()};d.release();releaseEffects()}
            }finally{extract.release()}
        }while(false)
    }
}

