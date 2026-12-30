package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.io.IOException

import android.graphics.Bitmap

/** Exact P3 colour order for global Highlights/Shadows in the full-resolution RAW path:
 * RAW sensor WB/EV and sRGB coding (upstream) -> look -> legacy adjustments ->
 * BasicTone (globally fitted, reflected boundaries) -> existing detail and HSL (downstream).
 * Owned render windows may only live within this call; the small guide survives the pass.
 */
internal class GuidedBandTone(color:ColorLayer,private val exactFast:Boolean=false,private val exactRows:Boolean=false,
    private val spoolDir:File?=null,private val rawSource:Boolean=false,
    private val nativeStats:Boolean=false,private val packedContract:Int=0,private val exactGamut25:Boolean=false,
    private val memoJpeg15:Boolean=false,private val trial145:RawSpool145?=null):AutoCloseable {
    internal var exact191:RawTone191?=null
    private var sharedOperator:BasicTone.Operator?=null
    private var sharedGuide:BasicTone.Guide?=null
    private var selectiveScalarGuide12:BasicTone.Guide?=null
    private var selectiveScalar12:BasicTone.SelectiveScalar12?=null
    private val settings=color.adjust.basic
    private val aesPrefix=color.aes?.active==true
    private val baseRuntime=BaseColorRuntime.current(color)
    private var spool:LookSpool?=null
    private var claimed=0L
    private var scratch:IntArray?=null
    private var witness148:LookSpool.Rows148?=null
    private var packed12:IntArray?=null
    private var canonicalUntilEnd12=true
    private fun canonical12(bitmap:Bitmap):Boolean = bitmap.config==Bitmap.Config.ARGB_8888 &&
        bitmap.colorSpace?.isSrgb==true && (android.os.Build.VERSION.SDK_INT<34||!bitmap.hasGainmap())
    private fun releaseSpool(){
        try{
            spool?.let {
                val trace=ExportPerf.current()
                it.drain18()
                trial145?.apply{wrote=it.writeBytes;read=it.readBytes}
                trace?.count("aesLookSpoolWrittenBytes",it.writeBytes)
                trace?.count("aesLookSpoolReadBytes",it.readBytes)
                trace?.count("aesLookSpoolWrittenBands",it.writeBands.toLong())
                trace?.count("aesLookSpoolReadBands",it.readBands.toLong())
                runCatching { it.close() }.onFailure {
                    trial145?.let{p->p.failed++}
                    trace?.count("aesLookSpoolDisposeFailed",1)
                }
            }
        }finally{spool=null;scratch=null;packed12=null;unclaim(claimed);claimed=0}
    }
    private var helper14:java.util.concurrent.ExecutorService?=null
    override fun close(){
        helper14?.shutdown()
        helper14=null
        witness148=null
        releaseSpool()
    }
    // Each task writes disjoint rows. No Bitmap/GL/session or mutable tone operator crosses threads.
    private fun parallelRepair14(candidate:IntArray,raw:IntArray,w:Int,n:Int,top:Int,
                                 guide:BasicTone.Guide,trace:ExportPerf.Trace):Bitmap{
        val scalar=if(selectiveScalarGuide12===guide)selectiveScalar12 else null
        val lookup=scalar?:BasicTone.SelectiveScalar12(settings,guide).also{
            selectiveScalarGuide12=guide;selectiveScalar12=it
        }
        val pool=helper14?:java.util.concurrent.Executors.newSingleThreadExecutor { job->
            Thread(job,"raw-rounding").apply{isDaemon=true}
        }.also{helper14=it}
        val caller=Thread.currentThread()
        fun lane(parity:Int,step:Int=2):Long{
            if(caller.isInterrupted)throw InterruptedException()
            val stats=if(trace.value("guard15")==1L)lookup.guard15(candidate,raw,top,n,if(step==4)parity+2 else parity,trace)else -1L
            var exact=if(stats<0L)0L else stats and 0xffffffffL
            var routed=exact
            if(stats>=0L){
                trace.count("nativeGuard15",exact)
                if(exact==stats.ushr(32))return stats
            }
            var fallback:BasicTone.Operator?=null
            for(y in parity until n step step){
                if(caller.isInterrupted)throw InterruptedException()
                for(x in 0 until w){
                    val i=y*w+x
                    if(candidate[i]!=0)continue
                    val pixel=raw[i]
                    val computed=lookup.opaqueOrStock(pixel,x,top+y)
                    if(computed!=0){candidate[i]=computed;exact++}
                    else{
                        val local=fallback?:BasicTone.Operator(settings,prepared=guide).also{fallback=it}
                        candidate[i]=local.pixel(pixel,x,top+y)
                    }
                    routed++
                }
            }
            return (routed shl 32) or exact
        }
        return ExportPerf.wallAndOwnerCpu(trace,"rawGuideSelectiveCpu"){
            val extra=if(trace.value("cpu66Four")==1L &&
                (!ordinary12 || ExportPressure.allowRawOverlap101()))
                CodedGuard65.tryFour(trace,candidate,n,pool){lane(it,4)}
            else null
            val both=extra?:run {
                val future=pool.submit(java.util.concurrent.Callable { lane(1) })
                var secondary:Long
                val primary=try{lane(0)}finally{
                    // Drain first, even on interruption, before the caller may reuse a band.
                    var interrupted=false
                    try{
                        while(true){
                            try{secondary=future.get();break}
                            catch(e:InterruptedException){interrupted=true}
                        }
                    }finally{if(interrupted)caller.interrupt()}
                }
                if(caller.isInterrupted)throw InterruptedException()
                primary+secondary
            }
            val routed=both ushr 32
            val exact=both and 0xffffffffL
            trace.count("rawGuideSelectiveUsedBands",1)
            trace.count("raw14ParallelBands",1)
            trace.count("rawGuideSelectiveCpuPixels",routed)
            trace.count("rawGuideSelectiveGpuPixels",candidate.size-routed)
            trace.count("raw12BasicSelectiveScalarExactPixels",exact)
            trace.count("raw12BasicSelectiveStockPixels",routed-exact)
            ExportPerf.measure(trace,"raw12BasicFinalBitmapCreate"){
                Bitmap.createBitmap(candidate,w,n,Bitmap.Config.ARGB_8888)
            }
        }
    }
    fun renderWindow15(src:Bitmap,renderer:AesBandGpu.WindowGuide15,lease:ExportPressure.RenderLease,
                       capacity:Long,trace:ExportPerf.Trace,checkpoint:()->Unit,
                       global:BasicTone.Guide?,top:Int):Bitmap {
        val w=src.width
        val n=src.height
        val pixels=IntArray(w*n)
        src.getPixels(pixels,0,w,0,0,w,n)
        // Each historical halo is a distinct fitted guide. Keep its original
        // summation order, coordinates, WB and boundary conditions.
        val y=if(global!=null)top else 0
        val field=global?:ExportPerf.measure(trace,"jpegWindow15Fit"){
            BasicTone.windowGuide16(w,n,settings,pixels)
        }
        return renderPacked17(pixels,w,n,y,field,renderer,lease,capacity,trace,checkpoint)
    }
    fun renderPacked17(pixels:IntArray,w:Int,n:Int,y:Int,field:BasicTone.Guide,
                       renderer:AesBandGpu.WindowGuide15,lease:ExportPressure.RenderLease,
                       capacity:Long,trace:ExportPerf.Trace,checkpoint:()->Unit):Bitmap {
        val candidate=renderer.evaluate(lease,capacity,pixels,w,n,y,field,settings,trace,checkpoint)
        return finishCandidate20(candidate,pixels,w,n,y,field,trace)
    }
    // This entry owns no GL, decoder or spool. Its caller supplies a distinct
    // tone instance per CPU coordinator, including its private scalar and helper.
    fun finishCandidate20(candidate:IntArray?,pixels:IntArray,w:Int,n:Int,y:Int,field:BasicTone.Guide,
                          trace:ExportPerf.Trace):Bitmap{
        val codes=candidate?:IntArray(w*n).also{trace.count("jpegWindow15Scalar",it.size.toLong())}
        return parallelRepair14(codes,pixels,w,n,y,field,trace)
    }
    private fun openSpool(w:Int,h:Int,rows:Int,checkpoint:()->Unit){
        val root=spoolDir?:return
        val size=w.toLong()*h*4L
        val removed=LookSpool.removeAbandoned(root.toPath())
        if(removed>0)ExportPerf.current()?.count("aesLookSpoolAbandonedRemoved",removed.toLong())
        val reserve=trial145?.reserve(size)?:0L
        if(!claim(size,root,reserve)){
            trial145?.diskDenied=true
            ExportPerf.current()?.count("aesLookSpoolSpaceDenied",1);return
        }
        claimed=size+reserve
        try{
            spool=LookSpool.open(root.toPath(),w,h,rows,size,checkpoint)
            if(spool==null){trial145?.let{it.failed++};releaseSpool();return}
            trial145?.used=true
            spool?.span192=trial145?.span192
            scratch=IntArray(w)
            ExportPerf.current()?.maximum("aesLookSpoolPeakDiskBytes",size)
            ExportPerf.current()?.maximum("aesLookSpoolPeakScratchBytes",4L*w*(rows+1L)+4L*h)
        }catch(e:IOException){
            trial145?.let{it.failed++}
            ExportPerf.current()?.count("aesLookSpoolOpenFailed",1);releaseSpool()
            if(trial145!=null && (Thread.currentThread().isInterrupted || e is java.nio.channels.ClosedByInterruptException))throw e
        }
    }
    private val ordinary12=rawSource&&baseRuntime?.exportRoute?.raw12Product==true
    private val fusedRawCube=ExportPerf.current()?.takeIf{ordinary12||it.raw12FusePhotographyCube}
        ?.let { trace ->
            if(!rawSource||baseRuntime?.exportRoute?.let{it.ready&&it.gpu&&it.quantMilliCode>0}!=true ||
                !aesPrefix || color.skinGuard?.active==true || color.staticBase?.active==true || color.source!=ColorSource.CUBE ||
                !color.cubeSha256.matches(Regex("[a-fA-F0-9]{64}"))) {
                trace.count("raw12PrefixFusionRecipeExcluded",1);null
            }else {
                val lut=ExportPerf.measure(trace,"raw12PrefixPhotographyParse"){
                    ColorPipeline.readCube(color,verifiedPhotoDecimal=trace.raw12VerifiedPhotoDecimal)
                }
                if(trace.raw12VerifiedPhotoDecimal)trace.count("raw12VerifiedPhotoDecimalParsed",1)
                lut.takeIf{it.raw12FusionEligible()}.also{
                    trace.count(if(it!=null)"raw12PrefixFusionEligible" else "raw12PrefixFusionLutExcluded",1)
                }
            }
        }
    private val beforeColor=color.copy(adjust=color.adjust.copy(
        contrast=color.adjust.contrast.takeIf{settings.contrast==0f}?:0f,
        saturation=color.adjust.saturation.takeIf{settings.saturation==0f}?:0f,basic=BasicAdjust()))
    // Only valid during loadBand. The original decoded bitmap still belongs to this
    // owner. A spool failure must not invalidate the current band's guide input.
    private var offer66=false
    private var direct66:IntArray?=null
    private val pass195=if(rawSource && trial145!=null && fusedRawCube==null && !memoJpeg15 &&
        !ordinary12 && packedContract==0 && ExportPerf.current()==null)
        RawGuide195.forColor(RawGuide195.selection(spoolDir),beforeColor) else null
    private val timing195=pass195?.takeUnless{it.arm==3}
    private val before=if(memoJpeg15 && !rawSource && JpegLook15.eligible(beforeColor)) {
        val verified=ColorPipeline.readCube(beforeColor)
        JpegLook15.wrap66(beforeColor,verified,ColorPipeline.baseTransformAt(beforeColor,previewCube=verified)){pixels ->
            if(!offer66 || !pixels.all{it ushr 24==255})false
            else { direct66=pixels; true }
        }
    } else ColorPipeline.baseTransformAt(beforeColor,previewCube=pass195?.lut,fusedRawCube=fusedRawCube)
    // Preserve positional and trailing-lambda call sites in the old JPEG/companion lane.
    fun prepare(w:Int,h:Int,rows:Int,checkpoint:()->Unit,read:(Int,Int)->Bitmap):BasicTone.Guide =
        prepare(w,h,rows,checkpoint,null,read)
    fun prepare(w:Int,h:Int,rows:Int,checkpoint:()->Unit,
                nativeBand18:((Int,Int)->Raw12PrefixBand18?)?,read:(Int,Int)->Bitmap):BasicTone.Guide {
        require(BasicTone.needsGuide(settings)&&rows>0)
        FinishProgress47.current()?.stage("分析全图影调")
        openSpool(w,h,rows,checkpoint)
        if(packedContract!=0&&spool!=null)packed12=IntArray(Math.multiplyExact(w,rows))
        var packedBandValid=false
        val stats=if(nativeStats&&Raw12NativeGuideStats.available)BasicTone.OrderedGuideBands12(w,h,settings,rows)else null
        var original:Bitmap?=null
        var toned:Bitmap?=null
        var top=-1
        var bottom=-1
        val trial147=if(trial145!=null) RawAes147.begin(baseRuntime,spool!=null && trial145.used,
            rawSource && !memoJpeg15 && !ordinary12 && packedContract==0 && nativeBand18==null &&
                fusedRawCube==null && aesPrefix)?.also{it.configure246(spoolDir,trial145.plainJpeg248 &&
                    ExportPressure.readyAesDecision().pressure==QueuedMonitorPressure.PASSIVE)} else null
        fun release(){
            toned?.let{if(it!==original&&!it.isRecycled)it.recycle()}
            original?.let{if(!it.isRecycled)it.recycle()}
            direct66=null;toned=null;original=null
        }
        try {
            // Share each canonical JPEG row while LookSpool owns it. If the file
            // is discarded, the ordinary bitmap still supplies the unconsumed suffix.
            val trace44=if(!rawSource && memoJpeg15 && spool!=null && stats==null && packedContract==0)
                ExportPerf.current() else null
            // Only an admitted CPU RAW spool has this ticket-local row and no other guide consumer.
            // Keep the exact FP64 order, using the same reflected rolling guide as the JPEG path.
            val share166=rawSource && trial145!=null && spool!=null && stats==null &&
                packedContract==0 && ExportPerf.current()==null
            val rows44=if(share166 || (trace44!=null && trace44.value("earlyGuide44")==1L &&
                trace44.value("jpegGuide27")==1L)) BasicTone.newJpegGuide44(w,h,settings) else null
            val line44=if(rows44==null)null else requireNotNull(scratch)
            val directRequested66=trace44?.value("guidePacked66")==1L &&
                trace44.value("jpegGuide27")==1L && JpegLook15.eligible(beforeColor)
            var shared44=0
            fun loadBand(y:Int){
                if(y>=bottom){
                    release();checkpoint()
                    top=y;bottom=minOf(y+rows,h)
                    val trace=ExportPerf.current()
                    trace?.count("guideLookPixels",w.toLong()*(bottom-top))
                    if(aesPrefix)trace?.count("aesGuidePassPixels",w.toLong()*(bottom-top))
                    val returned148=trial147?.bands
                    try{toned=ExportPerf.aesPhase(trace,"Guide"){
                        val packed=if(nativeBand18!=null&&fusedRawCube!=null)
                            ExportPerf.measure(trace,"raw18DirectP6ReadAndConvert"){nativeBand18(top,bottom)} else null
                        val gpu=packed?.let{
                            ExportPerf.wallAndOwnerCpu(trace,"r04GuideLookCpu"){
                                baseRuntime?.applyPacked18(beforeColor,it,top,w,h,requireNotNull(fusedRawCube))
                            }
                        }
                        if(gpu==null){
                            val begin195=if(timing195!=null)System.nanoTime()else 0L
                            val b=ExportPerf.measure(trace,"raw12GuideOwnedSourceRead"){read(top,bottom)}
                            timing195?.let{it.readNs+=System.nanoTime()-begin195}
                            original=b
                            offer66=directRequested66 && spool!=null && canonical12(b) && b.width==w && b.height==bottom-top
                            if(trial147!=null){
                                if(spool==null)trial147.stop("Spool")
                                baseRuntime?.guide147=trial147
                            }
                            val look195=if(timing195!=null)System.nanoTime()else 0L
                            try { ExportPerf.wallAndOwnerCpu(trace,"r04GuideLookCpu"){
                                if(pass195!=null && share166 && rows44!=null && spool!=null &&
                                    trial147!=null && baseRuntime!=null && canonical12(b) && b.width==w && b.height==bottom-top &&
                                    pass195.forward197())
                                    pass195.transform(b,top,w,h,baseRuntime,beforeColor,trial147){direct66=it}
                                else before(b,0,top,w,h)
                            }.also { timing195?.let{it.lookNs+=System.nanoTime()-look195} } }
                            finally { offer66=false; if(trial147!=null)baseRuntime?.guide147=null }
                        }else {
                            trace?.count("raw18GuideAcceptedNoSourceBitmap",w.toLong()*(bottom-top))
                            var result:Bitmap?=null
                            try {
                                result=ExportPerf.wallAndOwnerCpu(trace,"r04GuideLookCpu"){
                                    ExportPerf.wallAndOwnerCpu(trace,"raw12PrefixLegacyCpu"){
                                        ColorPipeline.finishDirectPrefix18(gpu,beforeColor.adjust)
                                    }
                                }
                                result
                            } finally {if(result!==gpu&&!gpu.isRecycled)gpu.recycle()}
                        }
                    }}
                    catch(t:Throwable){release();throw t}
                    val picture=requireNotNull(toned)
                    if(trial147!=null && trial147.bands!=returned148){
                        if(!canonical12(picture) || picture.width!=w || picture.height!=bottom-top)
                            throw AesRetryWholeImage()
                        witness148=spool?.expect148(top,bottom)?:throw AesRetryWholeImage()
                    }
                    trial145?.let{it.guide+=w.toLong()*(bottom-top)}
                    if((memoJpeg15||trial145!=null)&&spool!=null&&!canonical12(picture))releaseSpool()
                    if(stats!=null)ExportPerf.measure(trace,"raw12NativeGuideBandPack"){stats.load(picture,top)}
                    if(packedContract!=0&&!canonical12(picture))canonicalUntilEnd12=false
                    val slab=packed12?.takeIf{(packedContract and 1)!=0&&canonicalUntilEnd12}
                    packedBandValid=slab!=null
                    if(slab!=null){
                        ExportPerf.measure(trace,"raw12GuideSharedPackOnce"){
                            picture.getPixels(slab,0,w,0,0,w,bottom-top)
                        }
                        trace?.count("raw12GuideSharedPackPixels",w.toLong()*(bottom-top))
                    }
                    // When wrap66 returns the source Bitmap, only direct66 carries the LUT.
                    // Commit the whole strip to the guide before the fallible spool write.
                    val start195=if(timing195!=null)System.nanoTime()else 0L
                    val packed76=direct66
                    if(rows44!=null && packed76!=null){
                        ExportPerf.measure(trace,"guidePacked76"){
                            rows44.appendPacked76(top,bottom-top,packed76,checkpoint)
                        }
                        shared44+=bottom-top
                        trace?.count("packedRows76",(bottom-top).toLong())
                    }
                    try{
                        spool?.let{
                            val a=requireNotNull(scratch)
                            val stage=if(rows44==null)"aesLookSpoolWrite" else "guideAndSpool44"
                            ExportPerf.measure(ExportPerf.current(),stage){
                                val stable=direct66
                                if(stable!=null){
                                    trace?.count("guidePacked66Pixels",stable.size.toLong())
                                    it.append(top,bottom-top,stable)
                                }else if(slab!=null)it.append(top,bottom-top,slab)
                                else it.appendRows(top,bottom-top,a){y,row->
                                    if(stats!=null)stats.row(y,row)else picture.getPixels(row,0,w,0,y,w,1)
                                    if(rows44!=null){
                                        rows44.append(top+y,row)
                                        shared44++
                                    }
                                }
                            }
                        }
                    }catch(e:IOException){
                        trial145?.let{it.failed++}
                        if((rows44!=null || trial145!=null) && (Thread.currentThread().isInterrupted ||
                                e is java.nio.channels.ClosedByInterruptException))throw e
                        ExportPerf.current()?.count("aesLookSpoolWriteFailed",1)
                        releaseSpool()
                    }finally{timing195?.let{it.rowsNs+=System.nanoTime()-start195}}
                }
            }
            fun readGuideRow27(y:Int,out:IntArray){
                loadBand(y)
                if(y%16==0)checkpoint()
                val slab=direct66?:if(packedBandValid)packed12 else null
                if(slab!=null)System.arraycopy(slab,(y-top)*w,out,0,w)
                else requireNotNull(toned).getPixels(out,0,w,0,y-top,w,1)
            }
            val result=if(stats==null) {
                val trace27=if(!rawSource && memoJpeg15)ExportPerf.current() else null
                if(rows44!=null || (trace27!=null && trace27.value("jpegGuide27")==1L)) {
                    val guide=if(rows44==null)BasicTone.jpegGuide27(w,h,settings,::readGuideRow27) else {
                        val line=requireNotNull(line44)
                        while(rows44.rowsRead<h){
                            val begin=rows44.rowsRead
                            loadBand(begin)
                            check(top==begin && bottom>begin)
                            rows44.completeBand(top,bottom,line){local,row->
                                if(local%16==0)checkpoint()
                                requireNotNull(toned).getPixels(row,0,w,0,local,w,1)
                            }
                        }
                        trace27?.count("sharedRows44",shared44.toLong())
                        trace27?.count("firstReadyAfter44",rows44.firstReadyAfter.toLong())
                        trace27?.count("recoveryRows44",(h-shared44).toLong())
                        rows44.finish().also {
                            if(share166) {
                                trial145.sharedRows166=shared44
                                trial145.recoveredRows166=h-shared44
                            }
                        }
                    }
                    trace27?.count("jpegGuide27Rows",h.toLong())
                    guide
                } else BasicTone.guide(w,h,settings,::readGuideRow27)
            }else {
                var y=0
                while(y<h){
                    checkpoint();loadBand(y);stats.append(y,checkpoint,ExportPerf.current());y=bottom
                }
                ExportPerf.wallAndOwnerCpu(ExportPerf.current(),"raw12NativeGuideFinishSameFP64"){stats.finish()}
            }
            try{spool?.finish()}catch(e:IOException){
                trial145?.let{it.failed++}
                ExportPerf.current()?.count("aesLookSpoolSealFailed",1);releaseSpool()
                if(trial145!=null && (Thread.currentThread().isInterrupted || e is java.nio.channels.ClosedByInterruptException))throw e
            }
            return result
        }catch(t:Throwable){releaseSpool();throw t}
        finally{try{release()}finally{trial147?.close();if(trial147!=null)pass195?.report(trial147)}}
    }
    // Only the original guide owner can supply its own sealed pre-Basic rows.
    fun matchesJpeg17(prefix:ColorLayer)=memoJpeg15&&!rawSource&&spool!=null&&
        beforeColor==prefix&&JpegLook15.eligible(beforeColor)
    fun discardJpeg17(){if(memoJpeg15)releaseSpool()}
    fun jpegRows17(top:Int,n:Int,w:Int,fail:Boolean,trace:ExportPerf.Trace,checkpoint:()->Unit,ahead75:JpegSpool75?=null):IntArray? {
        val saved=spool?:return null
        check(memoJpeg15&&!rawSource&&scratch?.size==w)
        val serial=if(ahead75==null)IntArray(Math.multiplyExact(w,n)) else null
        val pixels=try {
            ExportPerf.measure(trace,"jpegSpool17Read"){
                val result=ahead75?.read(saved,top,n)?:checkNotNull(serial).also{saved.read(top,n,it)}
                if(fail){
                    trace.count("jpegSpool17InjectedFailure",1)
                    throw IOException("discard completed band for JPEG spool fallback test")
                }
                result
            }
        }catch(e:IOException){
            releaseSpool()
            checkpoint()
            if(Thread.currentThread().isInterrupted||e is java.nio.channels.ClosedByInterruptException)throw e
            trace.count("jpegSpool17ReadFailed",1)
            return null
        }
        if(ahead75!=null)ExportPerf.measure(trace,"spool75Queue"){ahead75.next(saved,top,n)}
        trace.count("jpegSpool17Pixels",pixels.size.toLong())
        return pixels
    }
    internal fun packed192(pass:RawTail192,top:Int,n:Int,w:Int,checkpoint:()->Unit,recycled239:IntArray?=null,meter242:PackedMeter242?=null):IntArray? {
        val saved=spool?:return null
        val meter=trial145?:return null
        val fast=exact191?:return null
        val result=pass.render(top,n,checkpoint){
            val count=Math.multiplyExact(n,w)
            val data=recycled239?.takeIf{it.size==count}?:IntArray(count)
            meter242?.selected(data,recycled239)
            try{saved.read(top,n,data);data}
            catch(e:IOException){
                meter.failed++
                releaseSpool()
                if(Thread.currentThread().isInterrupted || e is java.nio.channels.ClosedByInterruptException)throw e
                null
            }
        }?:return null
        meter.skipped+=w.toLong()*n
        fast.packed192(n)
        return result
    }
    private fun spoolBand(top:Int,n:Int,w:Int,trace:ExportPerf.Trace?):Bitmap? = try{
        spool?.let { saved ->
            val line=requireNotNull(scratch)
            if(n<=0||line.size!=w)null else {
                val bitmap=Bitmap.createBitmap(w,n,Bitmap.Config.ARGB_8888)
                try {
                    ExportPerf.measure(trace,"aesLookSpoolRead"){
                        saved.readRows(top,n,line){y,row->bitmap.setPixels(row,0,w,0,y,w,1)}
                    }
                    trace?.count("aesFinalSpoolPixels",w.toLong()*n)
                    bitmap
                }catch(t:Throwable){bitmap.recycle();throw t}
            }
        }
    }catch(e:IOException){
        trial145?.let{it.failed++}
        trace?.count("aesLookSpoolReadFailed",1);releaseSpool()
        if(trial145!=null && (Thread.currentThread().isInterrupted || e is java.nio.channels.ClosedByInterruptException))throw e
        null
    }

    // Called only with no downstream source/reference dependency. No placeholder original.
    fun withoutSource(top:Int,n:Int,w:Int,guide:BasicTone.Guide,ahead18:Boolean=false):Bitmap? {
        val trace=ExportPerf.current()
        val raw=packed12
        val saved=spool
        if(trace!=null&&(packedContract and 2)!=0&&canonicalUntilEnd12&&raw!=null&&saved!=null&&
            n>0&&w.toLong()*n<=raw.size&&(ordinary12||trace.aesRawGuideUse)){
            val prefetched=try{
                val start=if(ahead18)System.nanoTime()else 0L
                val ready=if(ahead18)saved.take18(top,n,raw)else null
                if(ready==null)ExportPerf.measure(trace,"aesLookSpoolRead"){saved.read(top,n,raw)}
                else {
                    trace.count("rawSpool18WaitNs",System.nanoTime()-start)
                    trace.count("rawSpool18Taken",1)
                }
                ready
            }catch(e:IOException){
                trace.count("aesLookSpoolReadFailed",1);releaseSpool()
                if(ahead18&&(Thread.currentThread().isInterrupted||e is java.nio.channels.ClosedByInterruptException))throw e
                return null
            }
            val pixels=w.toLong()*n
            trace.count("aesFinalSpoolPixels",pixels)
            trace.count("aesFinalSourcePixelsNotDecoded",pixels)
            // Premultiplied Android Bitmap is an identity bridge for the fully
            // opaque pixels only. Preserve old conversion for any nonopaque word.
            val opaque=prefetched?:ExportPerf.measure(trace,"raw12FinalPackedOpaqueValidation"){
                LookSpool.opaque18(raw,pixels.toInt())
            }
            if(!opaque){
                trace.count("raw12FinalPackedNonopaqueOldPath",1)
                return tone(Bitmap.createBitmap(raw,w,n,Bitmap.Config.ARGB_8888),null,top,guide,trace)
            }
            val candidate=ExportPerf.measure(trace,"rawGuideGpuAuditOverall"){
                baseRuntime?.auditionPackedGuide(raw,w,n,top,guide,settings,trace)
            }
            if(candidate!=null){
                trace.count("raw12FinalDirectPackedBands",1)
                trace.count("raw12FinalDirectPackedPixels",pixels)
                if(trace.value("parallelRepair14")>0&&ordinary12&&!exactGamut25&&
                    BasicTone.SelectiveScalar12.supports(settings)&&n>=8&&
                    ExportPressure.publicationSlots(2)>1){
                    val image=parallelRepair14(candidate,raw,w,n,top,guide,trace)
                    // Both CPU lanes joined and Bitmap.createBitmap copied the result.
                    // The post graph only sees image. No worker may touch GL here.
                    try {
                        val next=top+n
                        if(ahead18&&next<guide.sourceHeight&&ExportPressure.allowRawOverlap101()){
                            val route=ExportPressure.readyAesDecision()
                            if(route.backlog==0L&&(route.pressure==QueuedMonitorPressure.READY||
                                route.pressure==QueuedMonitorPressure.PASSIVE)&&ExportPressure.publicationSlots(2)>1){
                                saved.queue18(checkNotNull(helper14),next,minOf(n,guide.sourceHeight-next),raw){read,validation->
                                    trace.time("aesLookSpoolRead",read)
                                    trace.time("raw12FinalPackedOpaqueValidation",validation)
                                }
                                trace.count("rawSpool18Issued",1)
                            }else trace.count("rawSpool18Denied",1)
                        }
                        return image
                    }catch(t:Throwable){image.recycle();throw t}
                }
                return selective(candidate,w,n,top,guide,operator(guide),trace){ index,_,_ -> raw[index] }
            }
            trace.count("raw12FinalPackedStockBands",1)
            val fallback=Bitmap.createBitmap(raw,w,n,Bitmap.Config.ARGB_8888)
            // Same CRC-protected pixels; do not submit a second dispatch for a rejected band.
            return tone(fallback,null,top,guide,trace,skipAudit12=true)
        }
        val colored=spoolBand(top,n,w,trace)?:return null
        trace?.count("aesFinalSourcePixelsNotDecoded",w.toLong()*n)
        trial145?.let{it.skipped+=w.toLong()*n}
        val started192=trial145?.span192?.clock()?:0L
        return tone(colored,null,top,guide,trace).also{trial145?.span192?.basic(started192,n)}
    }
    fun render(src:Bitmap,top:Int,guide:BasicTone.Guide,w:Int,h:Int):Bitmap {
        val trace=ExportPerf.current()
        val pre=if(src.width==w)spoolBand(top,src.height,w,trace) else null
        val colored=pre?:run{
            trial145?.let{it.repeated+=src.width.toLong()*src.height}
            trace?.count("finalGuideLookPixels",src.width.toLong()*src.height)
            if(aesPrefix)trace?.count("aesFinalPassPixels",src.width.toLong()*src.height)
            ExportPerf.aesPhase(trace,"Final"){
                ExportPerf.wallAndOwnerCpu(trace,"r04BandLookCpu"){before(src,0,top,w,h)}
            }
        }
        // Never combine CPU fallback rows with a guide fitted to different GPU rows.
        if(pre==null && witness148!=null)try {
            if(!canonical12(colored) || colored.width!=w || colored.height!=src.height)
                throw AesRetryWholeImage()
            witness148?.verify(w,h,top,colored.height,requireNotNull(baseRuntime).checkpoint){y,line->
                colored.getPixels(line,0,w,0,y,w,1)
            }
        }catch(t:Throwable){
            if(colored!==src&&!colored.isRecycled)colored.recycle()
            throw t
        }
        return tone(colored,src,top,guide,trace)
    }
    private fun operator(guide:BasicTone.Guide):BasicTone.Operator? {
        if(!exactFast&&!exactRows)return null
        if(sharedGuide!==guide){
            sharedOperator=BasicTone.Operator(settings,prepared=guide,exactFast=exactFast,cachedRows=exactRows)
            sharedGuide=guide
        }
        return sharedOperator
    }
    private inline fun selective(candidate:IntArray,w:Int,n:Int,top:Int,guide:BasicTone.Guide,
        op:BasicTone.Operator?,trace:ExportPerf.Trace,source:(Int,Int,Int)->Int):Bitmap {
        val cpu=op?:BasicTone.Operator(settings,prepared=guide)
        val gamut25=rawSource&&exactGamut25
        val scalar=if((trace.raw12SelectiveScalar||gamut25||ordinary12&&trace.value("disableScalar14")==0L)&&BasicTone.SelectiveScalar12.supports(settings)){
            if(selectiveScalarGuide12!==guide){
                selectiveScalarGuide12=guide
                selectiveScalar12=BasicTone.SelectiveScalar12(settings,guide,finishExactGamut25=gamut25)
            }
            selectiveScalar12
        }else null
        val gamutBefore=if(gamut25)scalar?.exactGamutPixels25?:0L else 0L
        var routed=0L
        var scalarExact=0L
        val exact=ExportPerf.wallAndOwnerCpu(trace,"rawGuideSelectiveCpu"){
            for(y in 0 until n){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                for(x in 0 until w){
                    val i=y*w+x
                    if(candidate[i]!=0)continue
                    val orig=source(i,x,y)
                    val hit=scalar?.opaqueOrStock(orig,x,top+y)?:0
                    if(hit!=0){candidate[i]=hit;scalarExact++}
                    else candidate[i]=cpu.pixel(orig,x,top+y)
                    routed++
                }
            }
            ExportPerf.measure(trace,"raw12BasicFinalBitmapCreate"){
                Bitmap.createBitmap(candidate,w,n,Bitmap.Config.ARGB_8888)
            }
        }
        trace.count("rawGuideSelectiveUsedBands",1)
        trace.count("rawGuideSelectiveCpuPixels",routed)
        trace.count("rawGuideSelectiveGpuPixels",candidate.size-routed)
        if(scalar!=null){
            trace.count("raw12BasicSelectiveScalarExactPixels",scalarExact)
            trace.count("raw12BasicSelectiveStockPixels",routed-scalarExact)
            if(gamut25){
                val fixed=scalar.exactGamutPixels25-gamutBefore
                check(fixed in 0L..scalarExact)
                trace.count("raw25BasicSparseGamutPixels",fixed)
                trace.count("raw25BasicSparseInGamutPixels",scalarExact-fixed)
                trace.count("raw25BasicSparseOldFallbackPixels",routed-scalarExact)
            }
        }else if(gamut25)trace.count("raw25BasicSparseIneligiblePixels",routed)
        return exact
    }
    private fun tone(colored:Bitmap,src:Bitmap?,top:Int,guide:BasicTone.Guide,trace:ExportPerf.Trace?,skipAudit12:Boolean=false):Bitmap {
        return try{
            if(rawSource && trace==null)
                exact191?.apply(colored,colored!==src,guide,top,settings)?.let{return it}
            val op=operator(guide)
            val candidate=if(!skipAudit12&&trace!=null&&(ordinary12||trace.aesRawGuideAudit))ExportPerf.measure(trace,"rawGuideGpuAuditOverall"){baseRuntime?.auditionGuide(colored,top,guide,settings,trace)}else null
            if(trace!=null&&(ordinary12||trace.aesRawGuideUse)&&candidate!=null){
                val row=IntArray(colored.width)
                var last=-1
                val exact=selective(candidate,colored.width,colored.height,top,guide,op,trace){ _,x,y ->
                    if(last!=y){
                        colored.getPixels(row,0,row.size,0,y,row.size,1)
                        last=y
                    }
                    row[x]
                }
                if(colored!==src&&!colored.isRecycled)colored.recycle()
                exact
            }else ExportPerf.wallAndOwnerCpu(trace,"r04BandBasicGuideCpu"){BasicTone.apply(colored,settings,colored!==src,guide,top,operator=op)}.also{exact->
                if(trace!=null&&candidate!=null)ExportPerf.wallAndOwnerCpu(trace,"rawGuideGpuAuditCompare"){
                    val row=IntArray(exact.width)
                    var routed=0L;var mismatched=0L;var maxDiff=0L
                    for(j in 0 until exact.height){
                        exact.getPixels(row,0,row.size,0,j,row.size,1)
                        for(i in row.indices){
                            val p=candidate[j*row.size+i]
                            if(p==0){routed++;continue}
                            if(p!=row[i]){
                                mismatched++
                                for(k in 0..16 step 8)maxDiff=maxOf(maxDiff,kotlin.math.abs(((p ushr k) and 255)-((row[i] ushr k) and 255)).toLong())
                            }
                        }
                    }
                    trace.count("rawGuideGpuAuditRouted",routed)
                    trace.count("rawGuideGpuAuditMismatch",mismatched)
                    trace.maximum("rawGuideGpuAuditMaxDiff",maxDiff)
                }
            }
        }
        catch(t:Throwable){if(colored!==src&&!colored.isRecycled)colored.recycle();throw t}
    }
    companion object {
        private var ownedDisk=0L
        @Synchronized private fun claim(bytes:Long,dir:File,reserve:Long):Boolean {
            if(bytes<=0L||bytes>192L*1024*1024||dir.usableSpace-ownedDisk-bytes<512L*1024*1024+reserve)return false
            ownedDisk+=bytes+reserve;return true
        }
        @Synchronized private fun unclaim(bytes:Long){ownedDisk-=bytes}

        // Same volume and same in-process accounting as a full-resolution export.
        // Only future output bytes need a reservation. The previous unbuffered writes
        // are included in usableSpace when renewing this bounded window.
        @Synchronized internal fun reserveShare156(cache:File,minimum:Int):Long {
            val room=cache.usableSpace-ownedDisk-(512L shl 20)
            if(minimum<=0||room<minimum)throw java.io.IOException("存储空间不足，请释放空间后重新分享。")
            val reserved=minOf(room,4L shl 20)
            ownedDisk+=reserved
            return reserved
        }
        internal fun releaseShare156(bytes:Long)=unclaim(bytes)

        @Synchronized internal fun rawRoom157(cache:File)=cache.usableSpace-ownedDisk-(560L shl 20)
        @Synchronized internal fun claimRaw157(cache:File,bytes:Int) {
            if(bytes<=0 || rawRoom157(cache)<bytes)throw java.io.IOException("insufficient RAW reserve")
            ownedDisk+=bytes
        }

        // Full fields at 512 x 512 plus accumulation, reflection workspace,
        // row coordinates, and a margin for temporary allocations.
        const val WORKING_BYTES=26L*1024*1024
    }
}

/** One synchronous encoder, one owner. Never pool across tickets or attempts. */
internal class Packed239 private constructor() {
    companion object {
        fun open(packed:Boolean,slots:Int,png:Boolean):Packed239? =
            if(packed && slots==0 && !png)Packed239() else null

        // Only the final synchronous PNG sink consumes every pixel inline. A queue or
        // wrapper could still own the submitted band even after write() has returned.
        fun forEncoder246(packed:Boolean,slots:Int,png:Boolean,sink:ExportBandSink):Packed239? =
            if(png){
                if(packed && slots==0 && sink is PngBandSink97)Packed239() else null
            }else open(packed,slots,false)
    }
    private val owner=Thread.currentThread()
    private var free:IntArray?=null

    fun take():IntArray? {
        check(owner===Thread.currentThread())
        return free.also { free=null }
    }

    // Only after the sink has consumed every row synchronously.
    fun written(pixels:IntArray) {
        check(owner===Thread.currentThread() && free==null)
        free=pixels
    }
}
