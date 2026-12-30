package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.portrait.pixelmaster.BodyStep46
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import com.nikonlink.portrait.pixelmaster.Dx3Portrait77
import org.nlink.portrait.PortraitMetrics12
import org.nlink.portrait.Htp14
import kotlinx.coroutines.CancellationException
import java.io.File
import java.security.MessageDigest

/** B is a borrowed SDR RGB graph, before the creative look. The APK includes pinned weights, never user photos. */
internal object PortraitHost {
    internal const val ANALYSIS="oriented-srgb-neutral-1280-v1"
    private fun installed117(context:Context)=File(context.noBackupFilesDir,"portrait-models-v01")
    internal fun root(context:Context):File {
        // Do not redirect the model installer or the editor into the fixture tree.
        val trial=trial117
        return if(trial!=null && trial.autoRaw()) trial.models else installed117(context)
    }
    @Volatile private var trial117:Trial117?=null

    // A bounded diagnostic. Read the tensors already produced by the automatic experiment.
    // Never re-run inference, serialize the tensors, or substitute a prediction here.
    internal fun tracePrediction119(source:String, view:AesPreprocess.View, v:AesCoefficients){
        val t=trial117?:return
        if(!com.nikonlink.app.BuildConfig.DEBUG || !source.matches(Regex("[0-9a-f]{64}")))return
        fun sha119(arr:FloatArray):String {
            val b=java.nio.ByteBuffer.allocate(8192).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val h=java.security.MessageDigest.getInstance("SHA-256")
            var i=0
            while(i<arr.size){
                val n=minOf(arr.size-i,b.capacity()/4)
                b.asFloatBuffer().put(arr,i,n)
                h.update(b.array(),0,n*4)
                i+=n
            }
            return h.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        }
        Log.i("NLinkHTP117","AES119 src="+source.take(16)+" mode="+t.loaded+
            " encoder="+sha119(view.nchw)+" summary="+sha119(view.summary)+
            " curves="+sha119(v.curves)+" affine="+sha119(v.affine)+" grid="+sha119(v.grid))
    }
    /** Instrumentation only. One explicit process lease; all inference scopes are synchronous
     * and owned by the actual export worker. Keep alive until the queue is drained. */
    // Only a test lease can opt into the larger, pressure-checked retention cap.
    internal enum class Reuse120 { LEGACY, WARN, BUDGET }
    internal fun reuse120()=trial117?.reuse ?: Reuse120.WARN
    @Synchronized internal fun open117(base:Context,token:String,loaded:Boolean=true,
                                       reuse:Reuse120=Reuse120.WARN):java.io.Closeable {
        check(com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
            base.packageName=="com.nikonlink.app.p12raw42051" && trial117==null)
        require(token.matches(Regex("[a-f0-9]{20}")))
        val app=base.applicationContext
        val cache=app.cacheDir.canonicalFile
        val owner=File(cache,"ai103-$token")
        val models=File(owner,"portrait-models-v01")
        check(owner.canonicalFile==owner && models.canonicalFile==models && models.isDirectory)
        for(id in Trial117.ids+listOf("segformer_b0",org.nlink.portrait.YuNet185.preferred(models),"selfie6_v1")){
            val file=File(models,"$id.onnx")
            check(file.isFile && file.canonicalFile==file){"Z117 missing or linked $id"}
        }
        // Actual model bytes are still verified by probeAll and each native loader.
        val lease=Trial117(app,token,models,loaded,reuse)
        Htp14.configure(app)
        Htp14.prewarmLease117(installed117(app),models)
        trial117=lease
        return java.io.Closeable {
            synchronized(PortraitHost){
                if(trial117===lease){
                    trial117=null
                    Htp14.endPrewarm117(models)
                }
            }
        }
    }

    private class Trial117(val app:Context,val token:String,val models:File,val loaded:Boolean,val reuse:Reuse120){
        companion object {
            val ids=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
        }
        fun matches(layer:PortraitLayer)=!layer.nativeTexture && layer.steps.map{it.algorithm}==ids &&
            layer.steps.all{it.active && it.target==Target.MAIN_FACE}
        fun autoRaw():Boolean {
            val task=FinishProgress47.current()?:return false
            return FinishProgress47.state.value.items.any {
                it.ticket==task.ticket && it.automatic && it.name.endsWith(".nef",true)
            }
        }
        fun accepts(layer:PortraitLayer,phase:String?,uri:Uri,locked:Boolean):Boolean {
            if(phase!="AesSeed" && phase!="FinalBinder" && phase!="Shape48")return false
            if(!matches(layer))return false
            // A private NEF snapshot carries an identity checked against the live owner.
            return autoRaw() || (locked && uri.scheme=="file" && uri.lastPathSegment?.endsWith(".nef",true)==true)
        }
        fun report(trace:ExportPerf.Trace,phase:String,source:String,probe:Htp14.Probe104?,elapsed:Long){
            val tag="NLinkHTP117"
            val key="source="+source.take(16)+" phase="+phase+" loaded="+loaded
            trace.count(if(loaded)"portrait117Loaded" else "portrait117Ordinary",1)
            trace.time("portrait117Scoped",elapsed)
            val tally=probe?.stats().orEmpty()
            for((k,v) in tally){
                if(k.endsWith("Ns"))trace.time("portrait117"+k,v) else trace.count("portrait117"+k,v)
            }
            val contexts=probe?.contexts110().orEmpty()
            val first="portrait12"+phase
            val msg=ids.take(2).joinToString(" "){id->
                val m=first+id
                fun n(k:String)=trace.value(m+k)
                id+"="+n("HtpReturned")+"/"+n("InferenceSuccess")+" open="+n("HtpSessionOpened")+
                    " warm="+n("HtpWarmHit")+" prefetch="+n("HtpPrefetchHit")+
                    " cpu="+(n("HtpCpuFallback")+n("HtpReferenceCpu"))
            }
            Log.i(tag,"$key totalNs=$elapsed $msg"+
                " guide122="+trace.value("guide122")+" reused122="+trace.value(first+"Body108YuNetReused")+
                " detected122="+trace.value(first+"Body108YuNetRun")+" avoided122="+trace.value(first+"Body108ReadBytesAvoided"))
            if(trace.value("guide122")==1L){
                val stem=first+"Body108"
                val counts=listOf("Requested125","Admitted125","HeapMiB125","FreeMiB125","Slots125",
                    "Thermal125","Started125","Joined125","WorkNs125","WaitNs125","OverlapNs125")
                val times=listOf("Selfie","SelfiePack","SupportAndPack","Verify","Forward","DeltaAndReference")
                Log.i(tag,"FRONT125 $key "+counts.joinToString(" "){it+"="+trace.value(stem+it)}+" "+
                    times.joinToString(" "){it+"="+trace.elapsed125(stem+it)})
            }
            if(probe==null)return
            for(id in ids.drop(2)){
                val c=contexts[id].orEmpty()
                val prefix=id+"Htp"
                fun n(k:String)=tally[prefix+k]?:0L
                val validated=c["validated"]=="true"
                if(validated)trace.count("portrait117"+id+"Validated",1)
                val planes=if(id=="blemish_multihead")6 else 3
                val opened=n("SessionOpened")
                val borrowed=n("SessionBorrowed122")
                val retained=n("SessionRetained122")
                val closed=n("SessionClosed")
                val ok=validated && opened+borrowed==1L && retained+closed==1L &&
                    listOf("Requested","RunAttempt",
                    "RunCompleted","Returned").all{n(it)==1L} && n("Failed")==0L &&
                    (0 until planes).all{n("FiniteC"+it)==262144L}
                if(ok)trace.count("portrait117"+id+"Complete",1)
                Log.i(tag,"$key id=$id valid=$validated complete=$ok actual="+n("Returned")+
                    " failed="+n("Failed")+" cpu="+(tally[id+"CpuReturned107"]?:0L)+
                    " openNs="+n("OpenNs")+" runNs="+n("RunNs")+" totalNs="+n("TotalNs")+
                    " keep="+n("KeepTextured113")+" evicted="+n("NormalEvicted")+
                    " context="+(c["contextSHA256"]?:"-")+" key="+(c["key"]?:"-")+
                    " opened122=$opened borrowed122=$borrowed retained122=$retained closed122=$closed"+
                    " budget122="+n("Budget122")+" verifyNs122="+(c["cacheBeforeNs"]?:"0")+
                    " sampled122="+n("Sampled122")+" spareMiB122="+n("SpareMiB122")+" thermal122="+n("Thermal122")+
                    " post122="+n("AfterSampled122")+" postMiB122="+n("AfterSpareMiB122")+" postThermal122="+n("AfterThermal122"))
            }
        }
    }
    private val modelVersion=kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val modelGeneration:kotlinx.coroutines.flow.StateFlow<Long> get()=modelVersion
    @Synchronized internal fun modelFilesChanged(){
        org.nlink.portrait.DetectorIdleP1.invalidate()
        modelVersion.value=modelVersion.value+1L
        if(Htp14.rgbEnabled()) Htp14.invalidate()
    }
    // The model installer keeps only its completed rename/delete and epoch publication
    // inside this monitor. SAF reads, hashing, FS staging and user interaction remain outside.
    @Synchronized internal fun <T> withModelMutation12(commit:()->T):T=commit()
    @Synchronized internal fun exportModelGeneration12():Long=modelVersion.value
    internal val algorithms:List<Algorithm> get()=PixelMasterEngine().use { it.capabilities() }
    internal class Unavailable(val outcome:Outcome,message:String):IllegalStateException(message)
    private fun unavailable(status:Outcome):Nothing {
        if(status==Outcome.CANCELED)throw CancellationException("Portrait interrupted")
        val msg=when(status){
            Outcome.MODEL_MISSING->"缺少人像模型，请导入对应模型后重试"
            Outcome.MODEL_CORRUPT->"人像模型损坏，请重新导入后重试"
            Outcome.UNSUPPORTED->"portrait: algorithm, optics, or geometry not supported"
            else->"portrait: inference or source-aligned render failed"
        }
        throw Unavailable(status,msg)
    }
    internal fun digest(context:Context,uri:Uri,checkpoint:()->Unit):String {
        val hash=MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { f ->
            val b=ByteArray(128*1024)
            while(true){
                checkpoint()
                val n=f.read(b)
                if(n<0)break
                hash.update(b,0,n)
            }
        }
        return hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun cancellation(checkpoint:()->Unit)=CancelSignal {
        try { checkpoint();Thread.currentThread().isInterrupted }
        catch(_:CancellationException){true}
        catch(_:InterruptedException){true}
    }
    private inline fun <T> verification123(trace:ExportPerf.Trace?,phase:String,run:()->T):T {
        val mode=trace?.value("check123")?.toInt()?:0
        if(mode==0)return run()
        val scope=org.nlink.portrait.ModelCheck123.begin(mode)
        try{return run()}finally{
            scope.close()
            Log.i("NLinkHTP117","CHECK123 ticket="+(FinishProgress47.current()?.ticket?:"manual")+
                " phase="+phase+" "+scope.stats())
        }
    }
    internal fun preflight(context:Context,layer:PortraitLayer) {
        if(!layer.active)return
        PixelMasterEngine().use { engine ->
            val effects=layer.steps.map{step->engine.capabilities().singleOrNull(step::selects)?:unavailable(Outcome.UNSUPPORTED)}
            val trial=trial117?.takeIf{it.matches(layer)}
            val state=verification123(ExportPerf.current(),"Preflight"){
                engine.probeAll(trial?.models?:root(context),effects)
            }
            if(state.result==Outcome.MODEL_MISSING)throw Unavailable(state.result,
                "请导入 "+state.missingIds.joinToString("、"){it+".onnx"}+" 后重试")
            if(state.result!=Outcome.READY)unavailable(state.result)
        }
    }
    private fun read(b:Bitmap,checkpoint:()->Unit):Rgb8 = read(b,0,0,b.width,b.height,checkpoint)
    private fun read(b:Bitmap,x:Int,y0:Int,w:Int,h:Int,checkpoint:()->Unit):Rgb8 {
        val row=IntArray(w)
        val out=ByteArray(Math.multiplyExact(Math.multiplyExact(w,h),3))
        var k=0
        for(y in 0 until h) {
            checkpoint()
            b.getPixels(row,0,w,x,y+y0,w,1)
            for(c in row){
                out[k++]=(c ushr 16).toByte()
                out[k++]=(c ushr 8).toByte()
                out[k++]=c.toByte()
            }
        }
        return Rgb8(out,w,h,w*3)
    }
    /** Only PreviewLayers opts in. Reopen the editor between lab A/B runs. */
    private fun previewPolicy25(context:Context):Int {
        if(!com.nikonlink.app.BuildConfig.DEBUG||!com.nikonlink.app.BuildConfig.NLINK_HTP14)return 0
        val cache=context.cacheDir
        if(File(cache,"portrait-cold25").isFile)return -1
        return if(File(cache,"htp14-force-cpu").isFile)1 else 0
    }

    // One policy per ordinary export ticket. A detached or borrowed field keeps its owner's mode.
    internal fun legacy79(trace:ExportPerf.Trace?, read:()->Boolean):Boolean {
        if(trace==null)return read()
        return synchronized(trace){
            val mode=trace.value("portrait79Mode")
            if(mode!=0L) mode==1L else read().also { trace.maximum("portrait79Mode",if(it)1L else 2L) }
        }
    }

    internal fun fits125(heap:Long,p:JpegPacket76.Pressure,allow:Boolean):Boolean =
        allow && heap>=(128L shl 20) && !p.low && p.thermal in 0..1 && p.held>=0 &&
            p.available>=p.held && p.available-p.held>=(1024L shl 20) && p.slots>=2 && p.backlog==0L &&
            (p.status==QueuedMonitorPressure.READY || p.status==QueuedMonitorPressure.PASSIVE)

    internal fun fits120(bytes:Long,heap:Long,pressure:JpegPacket76.Pressure):Boolean {
        val mib=1048576L
        return bytes in 1..(12*mib) && heap>64*mib+bytes && !pressure.low &&
            pressure.thermal in 0..1 && pressure.held>=0 &&
            pressure.available>=pressure.held && pressure.available-pressure.held>=512*mib+bytes
    }

    // The seed has no UI sink. Freeze the exact same messages for the final
    // binder, including the case where the body is valid but the face is empty.
    private fun stepWarnings120(layer:PortraitLayer,first:PreparedPortrait,rest:List<PreparedPortrait>) =
        buildList<String> {
            if(layer.combined && first.faces.isEmpty() && rest.any{it is BodyStep46})
                add("未确认面部肤区，已跳过脸部调整。身体匀肤单独判断。")
            if(layer.minFacePercent>0 && PortraitPass24.plan(first.frame,listOf(first)+rest,layer).any{it.filtered208})
                add("已跳过小于设定尺寸的人脸，未更换目标。")
            (first as? BodyStep46)?.warning?.let { add(it) }
            for(p in rest) (p as? BodyStep46)?.warning?.let { add(it) }
        }

    internal class Session(
        private val engine:PortraitEngine?,
        private var prepared:PreparedPortrait?,
        val frame:FrameKey,
        val outcome:Outcome,
        private val detachedOwner:Session?=null,
        private val modelEpoch12:Long?=null,
        private var peers:List<PreparedPortrait> = emptyList(),
        private val useLegacy79:Boolean=false,
        private var proof111:PortraitProof111?=null,
        private val empty210:Pair<FinishLedger47.Task,PortraitLayer>?=null,
        private var editorKey256:PortraitLayer?=null,
    ):AutoCloseable {
        private var closed=false
        private val dx79=Dx3Portrait77(!useLegacy79)
        private var pass79Ns=0L
        private fun requireModelEpoch12(){
            if(modelEpoch12!=null&&exportModelGeneration12()!=modelEpoch12)
                throw Unavailable(Outcome.MODEL_CORRUPT,"portrait: model installation changed during this photo. Reopen and retry.")
        }
        val faces:List<Face> get()=synchronized(this){if(closed)emptyList()else detachedOwner?.faces?:prepared?.faces.orEmpty()}
        /** Only immutable neutral per-face fields in an editor. No ownership
         * transfer, no new analysis and no looser matching on export tickets. */
        @Synchronized internal fun supportsSubset256(key:PortraitLayer):Boolean =
            !closed && outcome==Outcome.READY && prepared!=null && engine!=null && detachedOwner==null &&
                modelEpoch12==modelGeneration.value && editorKey256?.covers256(key)==true

        private fun fields256(first:PreparedPortrait,layer:PortraitLayer):List<PreparedPortrait> {
            val all=listOf(first)+peers
            if(all.size==layer.additional.size+1)return all
            val wanted=layer.analysisKey()
            require(supportsSubset256(wanted)){"人像步骤已变化，请重新计算"}
            val keys=checkNotNull(editorKey256).steps
            require(keys.size==all.size)
            return wanted.steps.map{all[keys.indexOf(it)]}
        }
        /** No mutation on miss/failure. Drop all old strength grids only on a full commit.
         * Reuse lives exactly as long as the editor worker. Ticket owners cannot opt in. */
        @Synchronized fun retarget25(context:Context,uri:Uri,layer:PortraitLayer,check:()->Unit):Boolean {
            if(layer.minFacePercent!=0 || closed||detachedOwner!=null||outcome!=Outcome.READY||modelEpoch12==null)return false
            val first=prepared?:return false
            val live=engine as? PixelMasterEngine?:return false
            val root=root(context)
            val policy=previewPolicy25(context)
            if(policy<0||!live.canUpdate25(root,frame,policy)||RenderMemory.remainingHeap()<(56L shl 20))return false
            check()
            requireModelEpoch12()
            val start=System.nanoTime()
            val steps=layer.steps.map{s->
                if(s.target==Target.SELECTED_THIS_IMAGE&&s.selectedSource!=frame.sourceSha256)
                    unavailable(Outcome.UNSUPPORTED)
                val alg=live.capabilities().singleOrNull(s::selects)?:unavailable(Outcome.UNSUPPORTED)
                alg to Selection(s.target,s.selected)
            }
            val state=live.probeAll(root,steps.map{it.first})
            if(state.result!=Outcome.READY)unavailable(state.result)
            // Selection may change, not the preview source, model installation or ticket identity.
            val proof=proof111
            val hit111=proof!=null && proof.matches(PortraitRead111.stamp(context,uri),frame.sourceSha256,modelEpoch12)
            if(!hit111){
                proof111=null
                if(digest(context,uri,check)!=frame.sourceSha256)unavailable(Outcome.UNSUPPORTED)
            }
            val old=listOf(first)+peers
            val guarded:()->Unit={check();requireModelEpoch12()}
            guarded()
            val update=try{
                live.update25(root,frame,policy,old,steps,RenderMemory.remainingHeap(),guarded)
            }catch(e:InterruptedException){unavailable(Outcome.CANCELED)}?:return false
            var committed=false
            try {
                PortraitPass24.plan(frame,update.prepared,layer).forEach{
                    PixelMasterEngine.requireCoverage24(it.prepared,it.faces)
                }
                val rest=update.prepared.drop(1)
                guarded()
                if(previewPolicy25(context)!=policy)return false
                var reused111=hit111
                if(hit111 && proof?.matches(PortraitRead111.stamp(context,uri),frame.sourceSha256,modelEpoch12)!=true){
                    // A write, unmount or provider change during update invalidates the pin.
                    proof111=null;reused111=false
                    if(digest(context,uri,check)!=frame.sourceSha256)unavailable(Outcome.UNSUPPORTED)
                }
                guarded()
                val nextKey256=editorKey256?.let{layer.analysisKey()}
                update.commitIdle()
                prepared=update.prepared.first()
                peers=rest
                editorKey256=nextKey256
                committed=true
                old.forEach{it.close()}
                if(com.nikonlink.app.BuildConfig.DEBUG)Log.i("NLinkPortrait","delta25 reused="+update.reused+" sourceMeta111="+reused111+
                    " added="+update.added+" idleBytes="+update.idle+" faces="+faces.size+
                    " ms="+(System.nanoTime()-start)/1_000_000L)
                return true
            }finally{if(!committed)update.prepared.forEach{it.close()}}
        }

        @Synchronized internal fun cachedRasters109(source:Bitmap,layer:PortraitLayer):
            List<org.nlink.portrait.StrengthRaster>? {
            if(closed||detachedOwner!=null||engine==null||modelEpoch12==null||outcome!=Outcome.READY)return null
            requireModelEpoch12()
            val all=fields256(prepared?:return null,layer)
            return PortraitPass24.plan(frame,all,layer).map { pass->
                if(pass.prepared is BodyStep46 || pass.faces.isEmpty())return null
                PixelMasterEngine.cachedRaster109(pass.prepared,source,pass.faces.map{it.id})?:return null
            }
        }

        /** Only a verified, nonempty MAIN_FACE sample can prove a band has no face effect.
         * Uses the same conservative authored face bounds as the current render path. */
        @Synchronized fun noPortraitWorkInRawRows18(top:Int,bottom:Int,layer:PortraitLayer):Boolean {
            check(!closed)
            requireModelEpoch12()
            if(detachedOwner!=null)return detachedOwner.noPortraitWorkInRawRows18(top,bottom,layer)
            if(modelEpoch12==null||prepared==null||outcome!=Outcome.READY||layer.steps.any{it.target!=Target.MAIN_FACE||org.nlink.portrait.Body46.isBody(it.algorithm)}||
                top<0||top>=bottom)return false
            val f=faces.maxByOrNull{it.bounds.width.toLong()*it.bounds.height}?:return false
            val b=f.bounds
            return b.bottom<=top.toLong()||b.top>=bottom
        }
        fun render(source:Bitmap,rect:RectPx,layer:PortraitLayer,checkpoint:()->Unit):Bitmap =
            renderOwned121(source,rect,layer,false,checkpoint)

        /** Consumes only the newly allocated, unshared NikonRaw.resolve band. On any
         * failure the caller must recycle it and, if retrying, decode a fresh strip. */
        internal fun renderFreshRaw121(source:Bitmap,rect:RectPx,layer:PortraitLayer,checkpoint:()->Unit):Bitmap =
            renderOwned121(source,rect,layer,true,checkpoint)

        @Synchronized private fun renderOwned121(source:Bitmap,rect:RectPx,layer:PortraitLayer,
                                                  fresh121:Boolean,checkpoint:()->Unit):Bitmap {
            check(!closed){"portrait analysis handle is already closed"}
            requireModelEpoch12()
            val out=detachedOwner?.renderOwned121(source,rect,layer,fresh121,checkpoint)
                ?:renderInternal(source,rect,layer,checkpoint,false,fresh121=fresh121)
            try {requireModelEpoch12();return out}
            catch(t:Throwable){if(out!==source&&!out.isRecycled)out.recycle();throw t}
        }
        fun renderPreview(source:Bitmap,rect:RectPx,layer:PortraitLayer,checkpoint:()->Unit):Bitmap =
            renderPreview(source,rect,layer,checkpoint,false,null)

        // Optional synchronous handoff of a fully rounded independent ARGB buffer and sorted
        // [top,bottom) pairs covering rows touched by the SDR stack. No callback on fallback.
        @Synchronized fun renderPreview(source:Bitmap,rect:RectPx,layer:PortraitLayer,checkpoint:()->Unit,
                                         pixelsOnly31:Boolean=false,
                                         onStack30:((IntArray,IntArray)->Unit)?):Bitmap {
            check(!closed){"portrait analysis handle is already closed"}
            requireModelEpoch12()
            // Keep the original stack consumer (and its buffer borrowing contract).
            val guarded:()->Unit={
                checkpoint()
                if(modelEpoch12!=null && modelGeneration.value!=modelEpoch12)requireModelEpoch12()
            }
            val out=detachedOwner?.renderPreview(source,rect,layer,guarded,pixelsOnly31,onStack30)
                ?:renderInternal(source,rect,layer,guarded,true,onStack30,pixelsOnly31)
            try {requireModelEpoch12();return out}
            catch(t:Throwable){if(out!==source&&!out.isRecycled)out.recycle();throw t}
        }
        // An explicit negative export result owns no engine, pixels or sparse field.
        // Return a standalone no-op session so a null binder cannot trigger reanalysis.
        @Synchronized fun copyNoFaceForTicket(epoch:Long,checkpoint:()->Unit,warning:((String)->Unit)?=null):Session? {
            check(!closed)
            if(outcome!=Outcome.NO_FACE||prepared!=null||engine!=null||detachedOwner!=null||modelEpoch12!=epoch)return null
            checkpoint()
            requireModelEpoch12()
            warning?.invoke("portrait skipped: no reliable face")
            checkpoint()
            requireModelEpoch12()
            return Session(null,null,frame,Outcome.NO_FACE,modelEpoch12=epoch,useLegacy79=useLegacy79)
        }
        private var pending120:List<String> = emptyList()
        private var delivered120=0
        private var delivering120=false

        @Synchronized fun detachSparse():Pair<Session,Long>? = move120(null)

        /** Only used on a verified export. Keep old consumers fail-closed if
         * they cannot carry warnings. Never share a live preview or engine. */
        @Synchronized fun detachExport120(layer:PortraitLayer,packExport252:Boolean=false):Pair<Session,Long>? {
            check(engine==null && modelEpoch12!=null)
            return move120(layer,packExport252)
        }

        /** Single-ticket only. The caller has verified the private capture and feature gates. */
        @Synchronized internal fun detachCapture150(layer:PortraitLayer):Pair<Session,Long>? {
            check(engine==null && modelEpoch12!=null)
            return move120(layer,RawSpool145.ordinary255 && ExportPerf.current()==null)
        }

        /** Worker-only source stays valid. Bitmap caches, proofs, callbacks and
         * engine state are never carried into the independent export owner. */
        @Synchronized internal fun copyEditor199(layer:PortraitLayer,sha:String,epoch:Long):Pair<Session,Long>? {
            if(closed || detachedOwner!=null || engine !is PixelMasterEngine || modelEpoch12!=epoch ||
                frame.sourceSha256!=sha || epoch!=exportModelGeneration12() || outcome!=Outcome.READY)return null
            val all=listOf(prepared?:return null)+peers
            if(all.size!=layer.steps.size || all.any{it.frame!=frame})return null
            val copies=PixelMasterEngine.snapshot199(all,Pickup198.LIMIT)?:return null
            return Session(null,copies.first(),frame,outcome,modelEpoch12=epoch,
                peers=copies.drop(1),useLegacy79=useLegacy79).use{it.detachExport120(layer)}
        }

        private fun move120(layer:PortraitLayer?,packExact:Boolean=false):Pair<Session,Long>? {
            check(!closed && detachedOwner==null && pending120.isEmpty())
            requireModelEpoch12()
            fun miss(key:String):Pair<Session,Long>? {
                ExportPerf.current()?.count("miss120"+key,1)
                return null
            }
            if(outcome!=Outcome.READY)return miss("Outcome")
            val own=prepared?:return miss("Field")
            val body=layer!=null && layer.combined && peers.lastOrNull() is BodyStep46
            val messages=if(layer!=null){
                PortraitPass24.plan(frame,listOf(own)+peers,layer)
                stepWarnings120(layer,own,peers)
            }else{
                if(own is BodyStep46 && own.warning!=null ||
                   peers.any { it is BodyStep46 && (it.warning!=null || own.faces.isEmpty()) })
                    return miss("NoSink")
                emptyList()
            }
            var bytes=if(empty210!=null){
                if(layer==null || layer!=empty210.second || FinishProgress47.current()!==empty210.first ||
                    modelEpoch12==null || messages.isEmpty())return miss("EmptyOwner210")
                PixelMasterEngine.emptyBytes210(listOf(own)+peers,layer.minFacePercent)?:return miss("EmptyProof210")
            }else{
                var charge=PixelMasterEngine.retainOnlySparseField(own,body)?:return miss("Field")
                for(peer in peers)charge+=PixelMasterEngine.retainOnlySparseField(peer,body)?:return miss("Peer")
                charge
            }
            val trace124=ExportPerf.current()
            if(body && (packExact || trace124?.value("compact124")==1L) &&
                bytes>(if(reuse120()==Reuse120.BUDGET)(12L shl 20) else (8L shl 20))){
                trace124?.count("compact124Before",bytes)
                if(RenderMemory.remainingHeap()>(80L shl 20) &&
                    fits120(8L shl 20,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())){
                    val compact=ExportPerf.measure(trace124,"compact124Wall"){
                        PixelMasterEngine.compact124(listOf(own)+peers)
                    }
                    requireModelEpoch12()
                    if(compact!=null){
                        check(compact in 1..(8L shl 20) && compact<bytes)
                        trace124?.count("compact124After",compact)
                        if(packExact && com.nikonlink.app.BuildConfig.NLINK_DAILY_HTP249 && com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview")
                            Log.i("NLinkNikonRaw","FACE252 packed before=$bytes after=$compact")
                        bytes=compact
                    }else trace124?.count("compact124Unfit",1)
                }else trace124?.count("compact124Pressure",1)
            }
            ExportPerf.current()?.count("ticket120Bytes",bytes)
            if(bytes>(8L shl 20)){
                if(!body || bytes>(12L shl 20) || reuse120()!=Reuse120.BUDGET)return miss("Size")
                if(!fits120(bytes,RenderMemory.remainingHeap(),ExportPressure.packetPressure76()))return miss("Pressure")
                ExportPerf.current()?.count("ticket120Wide",1)
            }
            val moved=Session(null,own,frame,outcome,modelEpoch12=modelEpoch12,peers=peers,useLegacy79=useLegacy79,empty210=empty210)
            moved.pending120=messages
            prepared=null
            peers=emptyList()
            return moved to bytes
        }

        @Synchronized fun borrowSparse():Session {
            check(pending120.isEmpty())
            return borrow120()
        }

        @Synchronized fun borrowExport120(checkpoint:()->Unit,warning:(String)->Unit):Session {
            check(!closed && engine==null && detachedOwner==null && prepared!=null && !delivering120)
            check(modelEpoch12!=null)
            check(empty210==null || FinishProgress47.current()===empty210.first)
            // A retry of the same ticket after a GPU failure shares this owner.
            // Report each skipped step once, even if canceled between messages.
            delivering120=true
            try{
                while(delivered120<pending120.size){
                    checkpoint()
                    requireModelEpoch12()
                    check(!closed)
                    warning(pending120[delivered120])
                    delivered120++
                    ExportPerf.current()?.count("ticket120Warning",1)
                }
                checkpoint()
                return borrow120()
            }finally{delivering120=false}
        }
        private fun borrow120():Session {
            check(!closed&&engine==null&&detachedOwner==null&&prepared!=null)
            requireModelEpoch12()
            check(empty210==null || FinishProgress47.current()===empty210.first)
            return Session(null,null,frame,outcome,this,modelEpoch12,useLegacy79=useLegacy79)
        }
        @Synchronized fun canReadSparseAhead15():Boolean =
            !closed && detachedOwner!=null && engine==null && prepared==null && modelEpoch12!=null
        @Synchronized internal fun borrows158(owner:Session,epoch:Long):Boolean =
            canReadSparseAhead15() && detachedOwner===owner && frame===owner.frame &&
                modelEpoch12==epoch && owner.ready149(epoch)
        // A completed local FinalBinder. No external lease, mutable engine or held field.
        @Synchronized internal fun current149(epoch:Long):Boolean =
            !closed && detachedOwner==null && engine==null &&
                modelEpoch12==epoch && epoch==exportModelGeneration12()
        @Synchronized internal fun ready149(epoch:Long):Boolean =
            current149(epoch) && prepared!=null && outcome==Outcome.READY
        // Only a synchronized, fresh opaque RAW export may borrow these rows.
        // Remove the reference while in use, including callbacks; never share with a preview.
        private var rows122:IntArray?=null
        private fun renderInternal(source:Bitmap,rect:RectPx,layer:PortraitLayer,checkpoint:()->Unit,preview:Boolean,
                                   onStack30:((IntArray,IntArray)->Unit)?=null,pixelsOnly31:Boolean=false,fresh121:Boolean=false):Bitmap {
            val prepared=prepared
            check(empty210==null || empty210.second==layer){"美颜参数已变，请重新分析"}
            if(!layer.active||prepared==null)return source
            val passes=PortraitPass24.plan(frame,fields256(prepared,layer),layer).filter { p->
                PixelMasterEngine.requireCoverage24(p.prepared,p.faces)
                if(p.prepared is BodyStep46) p.prepared.intersects(rect) else p.faces.any { f->f.bounds.let { a->
                    a.left<rect.right&&rect.left<a.right&&a.top<rect.bottom&&rect.top<a.bottom } }
            }
            if(passes.isEmpty())return source
            val includesBody=passes.any{it.prepared is BodyStep46}
            if(preview&&!includesBody&&(android.os.Build.VERSION.SDK_INT<34||!source.hasGainmap())) {
                if(passes.size>1 && !PixelMasterEngine.previewStackDisabled30) {
                    checkpoint()
                    val out=PixelMasterEngine.trySdrStack30(source,rect,passes.map{it.prepared to it.selection},
                        FloatArray(passes.size){passes[it].layer.strength},cancellation(checkpoint),onStack30,pixelsOnly31)
                    if(out!=null)return out
                } else {
                    var current=source
                    var delivered=false
                    try{
                        for(pass in passes){
                            checkpoint()
                            val next=PixelMasterEngine.trySdrStrengthRaster(pass.prepared,current,rect,pass.layer.strength,
                                pass.selection,cancellation(checkpoint))?:break
                            if(current!==source&&current!==next)current.recycle()
                            current=next
                            if(pass===passes.last()){
                                checkpoint()
                                delivered=true
                                return current
                            }
                        }
                    } finally { if(!delivered&&current!==source)current.recycle() }
                }
                checkpoint()
            }
            val trace12=ExportPerf.current()
            val alignedOpaque = !preview && source.width==rect.width && source.height==rect.height &&
                !source.hasAlpha() && source.config==Bitmap.Config.ARGB_8888 && source.colorSpace?.isSrgb==true
            val compact121=alignedOpaque && layer.combined && trace12?.value("portrait121")==1L &&
                frame.bounds.contains(rect)
            val applied12=if(compact121 || (alignedOpaque && !includesBody &&
                (trace12?.portraitNarrowBands12==true||layer.combined))){
                // A body mask is independent of every face. Union it with the selected face
                // supports, retaining global coordinates for interpolation and neighbour vetoes.
                if(compact121){
                    checkpoint()
                    trace12?.count("portrait121OriginalPixels",rect.width.toLong()*rect.height)
                }
                val limited=buildList {
                    for(pass in passes){
                        val body=pass.prepared as? BodyStep46
                        if(body!=null) body.supportInBand121(rect)?.let{add(it)}
                        else for(face in pass.faces) intersect12(rect,face.bounds)?.let{add(it)}
                    }
                }
                if(limited.isEmpty()){
                    if(compact121)trace12?.count("portrait121SkippedBands",1L)
                    return source
                }
                val left=limited.minOf{it.left}
                val top=limited.minOf{it.top}
                val right=limited.maxOf{it.right}
                val bottom=limited.maxOf{it.bottom}
                RectPx(left,top,Math.toIntExact(right-left),Math.toIntExact(bottom-top))
            }else rect
            if(compact121)trace12?.count("portrait121PackedPixels",applied12.width.toLong()*applied12.height)
            val narrower12=applied12!=rect
            val left12=applied12.left-rect.left
            val top12=applied12.top-rect.top
            val inplace121=fresh121 && compact121 && source.isMutable && trace12?.value("owned121")==1L
            val slab122=if(inplace121 && trace12?.value("write122")==1L && applied12.width<=32768){
                val buf=rows122?:IntArray(32768)
                rows122=null
                buf
            }else null
            val src=if(slab122!=null) read122(source,left12,top12,applied12.width,applied12.height,slab122,checkpoint)
                else if(narrower12)read(source,left12,top12,applied12.width,applied12.height,checkpoint)else read(source,checkpoint)
            if(narrower12){
                trace12?.count("portrait12NarrowRgbPixels",src.width.toLong()*src.height)
                trace12?.count("portrait12OriginalEquivalentPixels",rect.width.toLong()*rect.height)
                trace12?.count("portrait12AlignedNarrowCalls",1)
            }
            val out=if(preview)PortraitPass24.render(frame,applied12,src,passes,cancellation(checkpoint),::unavailable)
            else {
                val rows=dx79.fastRows
                val pixels=dx79.fastPixels
                val start=if(trace12!=null)System.nanoTime()else 0L
                val result=Dx3Portrait77.scoped(dx79){
                    PortraitPass24.render(frame,applied12,src,passes,cancellation(checkpoint),::unavailable)
                }
                if(trace12!=null){
                    val elapsed=System.nanoTime()-start
                    pass79Ns+=elapsed
                    trace12.time("portrait79Pass",elapsed)
                    trace12.count("portrait79Rows",dx79.fastRows-rows)
                    trace12.count("portrait79Pixels",dx79.fastPixels-pixels)
                }
                result
            }
            if(out===src){
                if(slab122!=null && !closed)rows122=slab122
                return source
            }
            if(layer.combined)trace12?.count("portrait24RenderedSteps",passes.size.toLong())
            // Compare the exact model input/output while transferring RGB to ARGB.
            // No independent full-buffer pass, no claim for incomplete transfers.
            var changed=0L
            val rendered=if(inplace121) source else (if(narrower12)requireNotNull(source.copy(Bitmap.Config.ARGB_8888,true))
                 else Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888)).also { it.setHasAlpha(source.hasAlpha()) }
            try{
                if(slab122!=null){
                    var writes=0L
                    var pixels=0L
                    changed=writeRows122(src.data,out.data,src.width,src.height,slab122,checkpoint){offset,x,y,w,h->
                        rendered.setPixels(slab122,offset,src.width,left12+x,top12+y,w,h)
                        writes++
                        pixels+=w.toLong()*h
                    }
                    if(!closed)rows122=slab122
                    val step=minOf(8,slab122.size/src.width)
                    trace12?.count("write122Reads",(src.height-1L)/step+1)
                    trace12?.count("write122Writes",writes)
                    trace12?.count("write122Rows",src.height.toLong())
                    trace12?.count("write122Pixels",pixels)
                    trace12?.count("write122Bands",1L)
                    trace12?.maximum("write122ScratchInts",slab122.size.toLong())
                }else{
                    val row=IntArray(src.width);var k=0
                    for(y in 0 until src.height){
                        checkpoint()
                        if(!compact121)source.getPixels(row,0,src.width,left12,y+top12,src.width,1)
                        for(x in row.indices){
                            if(trace12!=null){
                                if(src.data[k]!=out.data[k])changed++
                                if(src.data[k+1]!=out.data[k+1])changed++
                                if(src.data[k+2]!=out.data[k+2])changed++
                            }
                            row[x]=(if(compact121) -0x1000000 else row[x] and -0x1000000) or
                                ((out.data[k++].toInt() and 255) shl 16) or
                                ((out.data[k++].toInt() and 255) shl 8) or (out.data[k++].toInt() and 255)
                        }
                        rendered.setPixels(row,0,row.size,left12,y+top12,row.size,1)
                    }
                }
                if(inplace121){
                    trace12?.count("owned121Bands",1L)
                    trace12?.count("owned121Pixels",source.width.toLong()*source.height)
                }
                if(compact121)trace12?.count("portrait121ReadbackSaved",src.width.toLong()*src.height)
                trace12?.count("portraitActualRenderCalls",1)
                trace12?.count("portraitChangedRgbChannels",changed)
                return rendered
            }catch(e:Throwable){if(rendered!==source)rendered.recycle();throw e}
        }
        private fun read122(b:Bitmap,x:Int,y0:Int,w:Int,h:Int,buf:IntArray,checkpoint:()->Unit):Rgb8 {
            val out=ByteArray(Math.multiplyExact(Math.multiplyExact(w,h),3))
            val step=minOf(8,buf.size/w)
            var k=0
            for(y in 0 until h step step){
                checkpoint()
                val n=minOf(step,h-y)
                b.getPixels(buf,0,w,x,y0+y,w,n)
                for(j in 0 until n){
                    if(j!=0)checkpoint()
                    for(i in j*w until (j+1)*w){
                        val c=buf[i]
                        out[k++]=(c ushr 16).toByte()
                        out[k++]=(c ushr 8).toByte()
                        out[k++]=c.toByte()
                    }
                }
            }
            return Rgb8(out,w,h,w*3)
        }
        @Synchronized override fun close(){
            if(closed)return
            rows122=null
            closed=true;val prior=prepared;prepared=null
            if(pass79Ns>0L&&com.nikonlink.app.BuildConfig.DEBUG&&com.nikonlink.app.BuildConfig.NLINK_HTP14){
                runCatching { Log.i("NLinkPortrait","DX79 key="+frame.sourceSha256.take(12)+
                    " legacy="+useLegacy79+" aligned="+dx79.aligned+" multi="+dx79.overlap+" resized="+dx79.resized+
                    " rows="+dx79.fastRows+" pixels="+dx79.fastPixels+" passNs="+pass79Ns) }
            }
            try{prior?.close()}finally{
                try{peers.forEach{it.close()}}finally{peers=emptyList();engine?.close()}
            }
        }
    }

    private fun intersect12(a:RectPx,b:RectPx):RectPx?{
        val l=maxOf(a.left,b.left);val r=minOf(a.right,b.right)
        val t=maxOf(a.top,b.top);val d=minOf(a.bottom,b.bottom)
        return if(l<r&&t<d)RectPx(l,t,Math.toIntExact(r-l),Math.toIntExact(d-t))else null
    }

    // BodyStep46 needs every accepted face to veto arms/neck over another person.
    internal fun rankMain59(layer:PortraitLayer, phase:String?, previewReuse:Boolean, sharedSkin:Boolean) =
        !sharedSkin && phase!=null && !previewReuse &&
            layer.steps.all { it.target==Target.MAIN_FACE && !org.nlink.portrait.Body46.isBody(it.algorithm) }

    internal fun prepare(context:Context,uri:Uri,w:Int,h:Int,orientation:Int,layer:PortraitLayer,
                        neutral:()->Bitmap,warning:(String)->Unit,checkpoint:()->Unit,
                        exportPhase12:String?=null,privateDigest12:String?=null,
                        boundSeg12:Boolean=false,borrowedNeutral12:Bitmap?=null,
                        @Suppress("UNUSED_PARAMETER") proofRecipe19:String?=null, // legacy callers, no photo-specific path
                        previewReuse25:Boolean=false,skin44:SkinGrade44?=null):Session {
        val trial=trial117?.takeIf{it.accepts(layer,exportPhase12,uri,privateDigest12!=null)}
        val selectedRoot=trial?.models?:root(context)
        // The fallback trace is local to this analysis and never selects a different export branch.
        val trace12=ExportPerf.current()?:if(trial!=null)ExportPerf.Trace("htp117")else null
        val useLegacy79=com.nikonlink.app.BuildConfig.DEBUG&&com.nikonlink.app.BuildConfig.NLINK_HTP14&&
            legacy79(trace12){File(context.cacheDir,"portrait79-legacy").isFile}
        if(Htp14.rgbEnabled() && !Htp14.daily249()) Htp14.configure(context)
        val prefix12="portrait12"+(exportPhase12?:"Interactive")
        val profile195=if(com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview" && trial==null && trace12==null &&
            (exportPhase12=="AesSeed"||exportPhase12=="FinalBinder") &&
            File(context.cacheDir,"portrait195-metrics").isFile)
            org.nlink.portrait.Portrait195(exportPhase12,File(context.cacheDir,"portrait195-four").isFile){
                val p=ExportPressure.packetPressure76()
                p.status==QueuedMonitorPressure.PASSIVE &&
                    fits125(RenderMemory.remainingHeap(),p,ExportPressure.allowRawOverlap101())
            } else null
        val tap12:PortraitMetrics12?=profile195?:if(trace12==null||exportPhase12==null)null else object:PortraitMetrics12{
            override fun add(name:String,value:Long){trace12.count(prefix12+name,value)}
            override fun time(name:String,ns:Long){trace12.time(prefix12+name,ns)}
        }
        val engine=PixelMasterEngine(boundSeg12,tap12)
        if(profile195!=null && !Htp14.rgbEnabled() && !Htp14.strictActive190() &&
            !File(context.cacheDir,"portrait195-four").isFile && File(context.cacheDir,"portrait201-pair").isFile)
            engine.pair201=true
        val started12=if(tap12!=null)System.nanoTime()else 0L
        val generation12=if(exportPhase12!=null)exportModelGeneration12() else modelGeneration.value
        try{
            val steps=layer.steps
            val ranked25=rankMain59(layer,exportPhase12,previewReuse25,skin44!=null) &&
                !(com.nikonlink.app.BuildConfig.DEBUG && File(context.cacheDir,"all-seg25").exists())
            if(exportPhase12==null&&com.nikonlink.app.BuildConfig.NLINK_HTP14){
                Htp14.prewarm(context,root(context),*steps.map{it.algorithm}.toTypedArray())
            }
            val effects=steps.map{step->engine.capabilities().singleOrNull(step::selects)?:unavailable(Outcome.UNSUPPORTED)}
            val algorithm=effects.first()
            // prepareTogether rechecks presence and SHA-256 after neutral decoding, before any inference.
            val missing103=engine.missingBeforeAnalysis103(selectedRoot,effects)
            if(missing103.isNotEmpty())throw Unavailable(Outcome.MODEL_MISSING,
                "请导入 "+missing103.joinToString("、"){it+".onnx"}+" 后重试")
            // Only FinishIo's locked private ticket snapshot caller can supply this identity.
            // Normal/provider URI still hashes actual bytes.
            require(privateDigest12==null||(exportPhase12!=null&&uri.scheme=="file"))
            val sourceStart12=if(tap12!=null)System.nanoTime()else 0L
            val start111=if(previewReuse25 && exportPhase12==null && privateDigest12==null)
                PortraitRead111.stamp(context,uri) else null
            val identity12=privateDigest12?:digest(context,uri,checkpoint)
            val proof111=if(start111==null)null else PortraitProof111.pin(
                start111,PortraitRead111.stamp(context,uri),identity12,generation12)
            tap12?.add(if(privateDigest12==null)"ContentHashRuns" else "OwnedSourceHashReused",1)
            tap12?.time("SourceIdentityWall",System.nanoTime()-sourceStart12)
            val frame=FrameKey(identity12,w,h,orientation,"optics-off",ANALYSIS)
            if(steps.any{it.target==Target.SELECTED_THIS_IMAGE&&frame.sourceSha256!=it.selectedSource})
                unavailable(Outcome.UNSUPPORTED)
            val neutralStart12=if(tap12!=null)System.nanoTime()else 0L
            val b=borrowedNeutral12?:neutral()
            if(borrowedNeutral12==null){
                tap12?.time("NeutralDecodeWall",System.nanoTime()-neutralStart12)
                tap12?.add("NeutralDecodeCalls",1)
            }else{
                check((privateDigest12!=null&&exportPhase12=="AesSeed" || exportPhase12=="Shape48") &&
                    !b.isRecycled&&b.colorSpace?.isSrgb==true){"wrong borrowed neutral analysis raster"}
                tap12?.add("NeutralDraftBorrowed",1)
            }
            val peers=mutableListOf<PreparedPortrait>()
            val p=try{
                val packStart12=if(tap12!=null)System.nanoTime()else 0L
                val rgb=read(b,checkpoint)
                tap12?.time("NeutralPackWall",System.nanoTime()-packStart12)
                tap12?.add("NeutralPixels",rgb.width.toLong()*rgb.height)
                if(exportPhase12!=null&&trace12?.portraitNeutralProof12==true){
                    // Proof group only; no additional packing or raster to compute the same SHA.
                    val packedHash12=MessageDigest.getInstance("SHA-256").digest(rgb.data).joinToString(""){"%02x".format(it.toInt() and 255)}
                    Log.i("NLinkPortrait12","neutral proof="+requireNotNull(trace12.portraitProofKey12())+
                        " phase=$exportPhase12 source="+frame.sourceSha256+
                        " original="+w+"x"+h+" exif="+orientation+" raster="+rgb.width+"x"+rgb.height+
                        " rowStride="+rgb.rowStride+" domain=RGB8-sRGB-NEUTRAL packedSHA="+packedHash12+
                        " reusedDraft="+(borrowedNeutral12!=null)+" model="+algorithm.id+
                        " modelSHA="+algorithm.modelPackSha256+" modelEpoch="+generation12)
                }
                val observe189=exportPhase12!=null && com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview"
                val prepareStart12=if(tap12!=null || observe189)System.nanoTime()else 0L
                val probe=if(trial?.loaded==true)Htp14.begin110(trial.app,trial.token) else null
                val race125=probe!=null && trace12?.value("guide122")==1L && trace12.value("front125")==1L &&
                    (exportPhase12=="AesSeed" || exportPhase12=="FinalBinder")
                if(race125)tap12?.add("Body108Requested125",1)
                fun analyze122()=engine.prepareTogether(selectedRoot,AnalysisRequest(frame,MappedRgb8(rgb,frame.bounds),algorithm,cancellation(checkpoint)),
                    effects.drop(1),peers,steps.map{Selection(it.target,it.selected)},
                    if(previewReuse25&&exportPhase12==null&&borrowedNeutral12==null)previewPolicy25(context)else -1,
                    mainExport25=ranked25,detachGeometry49=true,sharedRegions44=skin44?.borrow(frame,generation12,rgb.width,rgb.height),
                    min208=layer.minFacePercent,admit125=if(!race125)null else ({
                        val heap=RenderMemory.remainingHeap()
                        val p=ExportPressure.packetPressure76()
                        tap12?.add("Body108HeapMiB125",heap shr 20)
                        tap12?.add("Body108FreeMiB125",((p.available-p.held).coerceAtLeast(0L)) shr 20)
                        tap12?.add("Body108Slots125",p.slots.toLong())
                        tap12?.add("Body108Thermal125",p.thermal.toLong())
                        fits125(heap,p,ExportPressure.allowRawOverlap101()).also{
                            if(it)tap12?.add("Body108Admitted125",1)
                        }
                    }))
                try{
                    // Only this analysis may reuse its unchanged, opaque RGB and unfiltered YuNet output.
                    profile195?.enter()
                    verification123(trace12,exportPhase12?:"Interactive"){
                        if(probe!=null && trace12?.value("guide122")==1L)
                            PixelMasterEngine.experiment108(if(race125)"overlap125" else "reuse"){analyze122()}
                        else analyze122()
                    }
                }finally{
                    profile195?.leave()
                    probe?.close()
                    val elapsed=System.nanoTime()-prepareStart12
                    if(observe189)Log.i("NLinkNikonRaw","FACE189 phase=$exportPhase12 borrowed=${borrowedNeutral12!=null} modelFieldNs=$elapsed")
                    tap12?.time("ModelAndFieldWall",elapsed)
                    if(trial!=null)trial.report(requireNotNull(trace12),requireNotNull(exportPhase12),identity12,probe,elapsed)
                }
            }finally{if(borrowedNeutral12==null)b.recycle()}
            val prepared=p.prepared
            ExportPerf.current()?.apply{
                count("portraitAnalysisInvocations",1)
                count("portraitOutcome_"+p.outcome.name,1)
                count(if(ranked25)"portraitSelectedMainCount25" else "portraitReliableFaces",(prepared?.faces?.size?:0).toLong())
            }
            try {
                when(p.outcome){
                    Outcome.READY->{
                        checkNotNull(prepared);check(prepared.frame==frame&&prepared.algorithm==algorithm)
                        PortraitPass24.plan(frame,listOf(prepared)+peers,layer)
                        stepWarnings120(layer,prepared,peers).forEach(warning)
                        if(layer.combined)trace12?.count("portrait24PreparedSteps",effects.size.toLong())
                    }
                    Outcome.NO_FACE->{
                        steps.forEach { it.checkFaces183(frame.sourceSha256,emptyList()) }
                        warning("portrait skipped: no reliable face")
                    }
                    Outcome.LOW_CONFIDENCE->warning("portrait skipped: low skin confidence")
                    else->unavailable(p.outcome)
                }
                checkpoint()
                if(generation12!=exportModelGeneration12())
                    unavailable(Outcome.MODEL_CORRUPT)
                Log.i("NLinkPortrait","prepare="+p.outcome+" faces="+(prepared?.faces?.size?:0)+" geometry="+w+"x"+h+" engine="+algorithm.id+" phase="+(exportPhase12?:"interactive"))
                if(exportPhase12!=null){
                    // This adapter's Prepared is a detached RGB field, never stores a provider/input tensor.
                    // Do not retain model sessions next to full RAW buffers.
                    engine.close()
                    tap12?.add("ProviderClosedBeforeUse",1)
                    profile195?.add("Prepared"+p.outcome.name,1)
                    val owner210=if(exportPhase12=="AesSeed" && prepared!=null && !previewReuse25 &&
                        !layer.nativeTexture && layer.minFacePercent>0 && skin44==null && trial==null &&
                        PixelMasterEngine.emptyBytes210(listOf(prepared)+peers,layer.minFacePercent)!=null)
                        FinishProgress47.current()?.let{it to layer.copy(additional=layer.additional.toList())}
                        else null
                    if(owner210!=null)tap12?.add("EmptyTicket210",1)
                    return Session(null,prepared,frame,p.outcome,modelEpoch12=generation12,peers=peers,useLegacy79=useLegacy79,empty210=owner210)
                }
                return Session(engine,prepared,frame,p.outcome,modelEpoch12=generation12,peers=peers,useLegacy79=useLegacy79,proof111=proof111,
                    editorKey256=if(previewReuse25 && p.outcome==Outcome.READY)layer.analysisKey() else null)
            } catch(e:Throwable){peers.forEach{it.close()};prepared?.close();throw e}
        }catch(e:Throwable){engine.close();throw e}
        finally{
            if(tap12!=null)trace12?.timed124(prefix12+"PrepareWall",started12)
            if(profile195!=null){
                profile195.time("PrepareWall",System.nanoTime()-started12)
                profile195.flush()
            }
        }
    }
    // Source and destination are the tightly packed RGB8 from the same portrait pass.
    // Fill even the gaps inside each changed rectangle because the scratch is reused.
    internal fun writeRows122(src:ByteArray,out:ByteArray,w:Int,h:Int,buf:IntArray,checkpoint:()->Unit,
                              emit:(Int,Int,Int,Int,Int)->Unit):Long {
        require(w in 1..buf.size && h>0 && src.size==Math.multiplyExact(Math.multiplyExact(w,h),3) && out.size==src.size)
        val step=minOf(8,buf.size/w)
        var k=0
        var changed=0L
        for(y in 0 until h step step){
            val rows=minOf(step,h-y)
            var l=w;var r=-1;var t=rows;var b=-1
            for(j in 0 until rows){
                checkpoint()
                for(x in 0 until w){
                    val before=changed
                    if(src[k]!=out[k])changed++
                    if(src[k+1]!=out[k+1])changed++
                    if(src[k+2]!=out[k+2])changed++
                    if(before!=changed){
                        if(x<l)l=x
                        if(x>r)r=x
                        if(j<t)t=j
                        b=j
                    }
                    buf[j*w+x]=-0x1000000 or ((out[k++].toInt() and 255) shl 16) or
                        ((out[k++].toInt() and 255) shl 8) or (out[k++].toInt() and 255)
                }
            }
            if(r>=l){
                checkpoint()
                emit(t*w+l,l,y+t,r-l+1,b-t+1)
            }
        }
        return changed
    }
}
