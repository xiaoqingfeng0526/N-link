package com.nikonlink.portrait.pixelmaster
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import org.nlink.portrait.OrtOps
import org.nlink.portrait.ModelCheck123
import org.nlink.portrait.Body46
import org.nlink.portrait.PortraitMetrics12
import org.nlink.portrait.Faces
import org.nlink.portrait.PortraitCore
import org.nlink.portrait.StrengthRaster
import android.graphics.Bitmap
import java.io.File
import java.io.FileNotFoundException
import kotlin.math.*

/** Canonical v0.1 adapter. External model files only. Single worker per engine. No global ORT shutdown. */
class PixelMasterEngine @JvmOverloads constructor(
    private val boundAlpha12:Boolean=false,
    private val metrics12:PortraitMetrics12?=null
) : PortraitEngine {
    internal var pair201=false
    companion object {
        private val arm108=ThreadLocal<String>()
        /** Instrumentation on the same owner thread only; no preferences or global flags. */
        internal fun <T> experiment108(arm:String, action:()->T):T {
            check(com.nikonlink.app.BuildConfig.DEBUG && arm108.get()==null)
            require(arm in listOf("base","reuse","four","arena","fourArena","poll","parallel","overlap125"))
            arm108.set(arm)
            return try{action()}finally{arm108.remove()}
        }
        // Direct engine callers may request ranked detection without going through PortraitHost.
        internal fun mainOnly59(requested:Boolean, previewPolicy:Int, withBody:Boolean, targets:List<Selection>) =
            requested && previewPolicy<0 && !withBody && targets.all{it.strategy==Target.MAIN_FACE}

        @Volatile internal var previewReferenceCopyDisabled=false
        @Volatile internal var previewFieldMemoDisabled=false
        /** Only its original synchronized owner can detach the sparse immutable field.
         * The Android ORT session, rendered preview and dense grids are never retained by a ticket. */
        internal fun retainOnlySparseField(p:PreparedPortrait,withBody120:Boolean=false):Long? =
            if(p is BodyStep46) p.bytes + (if(withBody120) 256L else 0L)
            else (p as? Prepared)?.retainOnlyField(withBody120)
        /** After retainOnlySparseField, with the export owner locked and no engine.
         * Keep the full-frame catalogue and selection intact. No raster allocation
         * until every patch is sized and the original 8 MiB policy can be met. */
        internal fun compact124(fields:List<PreparedPortrait>):Long? {
            if(fields.size !in 2..5)return null
            val body=fields.last() as? BodyStep46 ?:return null
            if(fields.any{it.frame!=body.frame})return null
            val layers=fields.dropLast(1).map{it as? Prepared?:return null}
            if(layers.distinct().size!=layers.size)return null
            val limit=8L shl 20
            var bytes=body.bytes + 256L
            var original=bytes
            val plans=layers.map{p->
                val f=p.field?:return null
                if(f.patches.isEmpty()){
                    if(p.faces.isNotEmpty())return null
                    bytes+=256L
                    original+=256L
                }
                f.patches.map{q->
                    val plan=org.nlink.portrait.TicketPatch124.plan(q)?:return null
                    original+=q.delta.size.toLong()*2+q.face.alpha.size+(q.blemishHeads?.size?:0)+256L
                    bytes+=plan.bytes()
                    if(bytes>limit)return null
                    plan
                }
            }
            if(bytes>limit || bytes>=original)return null
            val runtime=Runtime.getRuntime()
            if(runtime.maxMemory()-runtime.totalMemory()+runtime.freeMemory()<=(64L shl 20)+bytes)return null
            val replacement=layers.mapIndexed{i,p->
                val f=p.field?:return null
                PortraitCore.Field(f.w,f.h).also{next->
                    for(plan in plans[i]){
                        if(Thread.currentThread().isInterrupted)return null
                        next.patches.add(plan.materialize())
                    }
                }
            }
            if(Thread.currentThread().isInterrupted)return null
            // Commit together. The discarded analysis masks and previews are not
            // needed for rendering. Every selected ID still has a valid patch.
            for(i in layers.indices)layers[i].field=replacement[i]
            return bytes
        }
        /** Snapshot each mutable patch under the editor lock. Keep the same geometry
         * and catalogue. Never include the engine, raw inputs or cached preview planes. */
        internal fun snapshot199(fields:List<PreparedPortrait>,limit:Long):List<PreparedPortrait>? {
            if(fields.size !in 2..5 || fields.last() !is BodyStep46)return null
            var bytes=0L
            for(p in fields){
                if(p is BodyStep46){bytes+=256L+p.bytes;continue}
                val f=(p as? Prepared)?.field?:return null
                if(f.patches.isEmpty())bytes+=256L
                for(q in f.patches)bytes+=q.delta.size*2L+q.face.alpha.size+(q.blemishHeads?.size?:0)+256L
            }
            if(bytes !in 1L..limit)return null
            val result=mutableListOf<PreparedPortrait>()
            var ok=false
            try{
                for(p in fields){
                    if(Thread.currentThread().isInterrupted)return null
                    result+=if(p is BodyStep46)p.snapshot199() else {
                        val old=(p as Prepared).field?:return null
                        val next=PortraitCore.Field(old.w,old.h)
                        for(q in old.patches)next.patches.add(org.nlink.portrait.snapshotPatch199(q))
                        Prepared(p.frame,p.algorithm,next,p.faces.toList(),min208=p.min208,blocked208=p.blocked208)
                    }
                }
                ok=true
                return result
            }finally{if(!ok)result.forEach{it.close()}}
        }

        internal fun preparedField(frame:FrameKey,algorithm:Algorithm,field:PortraitCore.Field,
                                   catalog:List<Face>?=null,previewBudget:java.util.function.LongSupplier?=null,
                                   min208:Int=0,blocked208:Set<Int> = emptySet()):PreparedPortrait=
            Prepared(frame,algorithm,field,catalog,previewBudget,min208,blocked208)
        /** Keep exactly the old outward-rounded full-resolution bounds and stable order.
         * The widest proxy rectangle need not yield the largest projected rectangle. */
        internal fun catalog24(frame:FrameKey,w:Int,h:Int,regions:List<Faces.Region>):List<Face> =
            project209(frame.width,frame.height,w,h,regions)
        internal fun project209(sourceWidth:Int,sourceHeight:Int,w:Int,h:Int,regions:List<Faces.Region>):List<Face> =
            regions.map{q->
                val r=q.rect
                val l=floor(r.left.toDouble()*sourceWidth/w).toInt()
                val t=floor(r.top.toDouble()*sourceHeight/h).toInt()
                val rr=ceil(r.right.toDouble()*sourceWidth/w).toInt().coerceAtMost(sourceWidth)
                val bb=ceil(r.bottom.toDouble()*sourceHeight/h).toInt().coerceAtMost(sourceHeight)
                Face(q.id,RectPx(l,t,rr-l,bb-t),q.conf)
            }
        internal fun targets24(faces:List<Face>,regions:List<Faces.Region>,selection:Selection):List<Faces.Region> {
            require(faces.size==regions.size&&faces.indices.all{faces[it].id==regions[it].id})
            return when(selection.strategy){
                Target.ALL_RELIABLE->regions
                Target.MAIN_FACE->listOf(regions[faces.indices.maxByOrNull{
                    val box=faces[it].bounds
                    box.width.toLong()*box.height
                }?:error("no accepted face")])
                Target.SELECTED_THIS_IMAGE->regions.filter{it.id in selection.faceIds}.also{
                    require(it.isNotEmpty()&&it.size==selection.faceIds.size){"可用人脸已变化，请重新选择"}
                }
            }
        }
        /** No positive effect may be discarded. Only a complete, certified detector
         * catalogue can authorize an empty transfer; an absent field is never proof. */
        internal fun emptyBytes210(fields:List<PreparedPortrait>,minimum:Int):Long?{
            val first=fields.firstOrNull() as? Prepared?:return null
            if(!first.proved210||minimum !in 1..30||first.faces.size !in 1..16)return null
            val ids=first.faces.map{it.id}.toSet()
            if(ids.size!=first.faces.size)return null
            for(p in fields){
                if(p.frame!=first.frame || p.faces!=first.faces)return null
                when(p){
                    is BodyStep46->if(p.minFacePercent208!=minimum||!p.confirmedSmall210()||p.bytes!=0L)return null
                    is Prepared->if(!p.proved210||p.min208!=minimum||p.blocked208!=ids||
                        p.field?.patches?.isEmpty()!=true)return null
                    else->return null
                }
            }
            // A capped metadata allowance. No model session, dense raster, thumbnail or field data.
            return 4096L + fields.size*1024L + first.faces.size*512L
        }
        internal fun blocked208(p:PreparedPortrait,minimum:Int):Set<Int>{
            val actual=when(p){
                is BodyStep46->p.minFacePercent208
                is Prepared->p.min208
                else->0
            }
            require(actual==minimum){"最小美颜人脸已变化，请重新分析"}
            return (p as? Prepared)?.blocked208.orEmpty()
        }
        internal fun requireCoverage24(p:PreparedPortrait,requested:List<Face>){
            if(p is Prepared)require(requested.all{it.id in p.readyIds}){"人脸目标已变化，需要重新分析"}
        }
        /** Personal amounts are applied after field preparation on each source strip.
         * Only our own face fields support this. Never silently use a global scalar. */
        internal fun renderPeople282(p:PreparedPortrait,request:RenderRequest,weights:FloatArray):Status {
            require(request.selection.strategy==Target.SELECTED_THIS_IMAGE && weights.size==16 &&
                request.selection.faceIds.isNotEmpty() && request.selection.faceIds.all{
                    it in weights.indices && weights[it]>0f && weights[it]<=1f
                }){"人物强度与人脸选择不符"}
            return (p as? Prepared)?.renderField(request,weights) ?: Status(Outcome.UNSUPPORTED)
        }
        // Do not create another grid or run another inference for the GL side channel.
        internal fun cachedRaster109(p:PreparedPortrait, source:Bitmap, ids:List<Int>):StrengthRaster? =
            if(sdrStrengthRasterDisabled||previewReferenceCopyDisabled||previewFieldMemoDisabled)null
            else (p as? Prepared)?.cached109(source,ids)
        @Volatile internal var sdrStrengthRasterDisabled=false
        @Volatile internal var previewStackDisabled30=false

        // No caller, preview cache or ticket owns the working pixels. Read the neutral
        // bitmap once; do not hold a full input snapshot for each later layer.
        internal fun trySdrStack30(source:Bitmap,rect:RectPx,steps:List<Pair<PreparedPortrait,Selection>>,
                                   amounts:FloatArray,cancel:CancelSignal,
                                   onStack30:((IntArray,IntArray)->Unit)?,pixelsOnly31:Boolean):Bitmap? {
            if(sdrStrengthRasterDisabled||previewReferenceCopyDisabled||previewFieldMemoDisabled||
                !StrengthRaster.supported(source))return null
            require(steps.size in 2..4 && steps.size==amounts.size)
            val id=source.generationId
            val stop=Faces.Stop{cancel.isCanceled()}
            val rasters=steps.map{(p,s)->
                (p as? Prepared)?.raster30(source,rect,s,cancel)?:return null
            }
            Faces.check(stop)
            if(source.isRecycled||id!=source.generationId)return null
            if(rasters.indices.none{amounts[it]!=0f && rasters[it].affectedPixels!=0})return source
            val w=source.width
            val h=source.height
            val borrow=if(pixelsOnly31)onStack30 as? StackRows37.Borrow else null
            val pixels=borrow?.take(source,id)?:IntArray(w*h)
            val pending=IntArray(2*w)
            val rows=if(onStack30==null)null else BooleanArray(h)
            if(borrow==null)source.getPixels(pixels,0,w,0,0,w,h)
            Faces.check(stop)
            if(source.isRecycled||id!=source.generationId)return null
            for(i in rasters.indices) {
                rasters[i].compose30(pixels,pending,rows,amounts[i],stop)
            }
            Faces.check(stop)
            if(source.isRecycled||id!=source.generationId)return null
            fun handoff(){
                if(onStack30!=null && rows!=null) {
                    val ranges=IntArray(h+1)
                    var n=0
                    var inside=false
                    for(y in rows.indices)if(rows[y]!=inside) {
                        ranges[n++]=y
                        inside=rows[y]
                    }
                    if(inside)ranges[n++]=h
                    onStack30(pixels,ranges.copyOf(n))
                }
            }
            // The sole sparse consumer reads the complete rounded raster. Avoid allocating
            // a second 5 MiB posed bitmap only to recycle it before presentation.
            if(pixelsOnly31 && onStack30!=null){
                handoff()
                return source
            }
            val result=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
            var delivered=false
            try {
                result.setHasAlpha(false)
                Faces.check(stop)
                if(source.isRecycled||id!=source.generationId)return null
                handoff()
                delivered=true
                return result
            }finally{if(!delivered)result.recycle()}
        }


        // Source already normalized and neutral. Only the ordinary PreviewLayers worker calls
        // this bridge. Null preserves the reference API, all band exports and HDR policies.
        internal fun trySdrStrengthRaster(prepared:PreparedPortrait, source:Bitmap,
                                          rect:RectPx, amount:Float, selection:Selection,
                                          cancel:CancelSignal):Bitmap? =
            if(sdrStrengthRasterDisabled||previewReferenceCopyDisabled||previewFieldMemoDisabled) null
            else (prepared as? Prepared)?.raster30(source,rect,selection,cancel)
                ?.draw(source,amount,Faces.Stop{cancel.isCanceled()})
    }
    private var closed=false
    private var openedRoot:File?=null
    private var openedDetector185:String?=null
    private var ops:OrtOps?=null
    // The parser's own geometry depends on immutable neutral source + optics + proxy, not on per-effect strength.
    private var cachedKey:FrameKey?=null; private var cw=0;private var ch=0
    private var cacheFaces:List<Faces.Region>?=null
    private var seed25:PortraitDelta25?=null
    private val ids=listOf("textured","neutral_gray","face_skin_unify","wrinkles_v2","blemish_multihead")
    // Stable 640px detector contract. Detector package digest is separately bound to each session.
    private val algorithms=ids.map { Algorithm(it,"pm-hf-d5d755b-yunet2023-b0-r3",OrtOps.HASH[OrtOps.id(it)],0) } +
        Algorithm(Body46.EFFECT,"pm-d5d755b-selfie6-627b6003-yunet-v1",OrtOps.HASH[OrtOps.id(Body46.EFFECT)],0) +
        Algorithm("face_skin_affine187","pm-affine-a1788388-balance186-r1",OrtOps.HASH[OrtOps.id("face_skin_affine187")],0) +
        Algorithm(org.nlink.portrait.Blemish231.ID,org.nlink.portrait.Blemish231.REV,org.nlink.portrait.Blemish231.SHA,0) +
        Algorithm(org.nlink.portrait.Textured257.ID,org.nlink.portrait.Textured257.REV,org.nlink.portrait.Textured257.SHA,0) +
        Algorithm(org.nlink.portrait.Wrinkles257.ID,org.nlink.portrait.Wrinkles257.REV,org.nlink.portrait.Wrinkles257.SHA,0) +
        Algorithm(org.nlink.portrait.Body257.ID,org.nlink.portrait.Body257.REV,org.nlink.portrait.Body257.SHA,0)
    override fun capabilities()=if(closed) emptyList() else algorithms
    override fun probe(modelRoot:File,algorithm:Algorithm):ModelState=probeAll(modelRoot,listOf(algorithm))
    private fun required103(effects:List<Algorithm>,detector:String):List<String> {
        val body=effects.any{Body46.isBody(it.id)}
        return buildList{
            addAll(effects.map{it.id})
            if(effects.any{it.id!=Body46.EFFECT})add("segformer_b0")
            add(detector)
            if(body)add("selfie6_v1")
        }.distinct()
    }
    // Presence only. Never report READY or authorize loading without the full probe in prepareTogether.
    internal fun missingBeforeAnalysis103(modelRoot:File,effects:List<Algorithm>):List<String> =
        required103(effects,org.nlink.portrait.YuNet185.preferred(modelRoot)).filter{!File(modelRoot,it+".onnx").isFile}

    internal fun probeAll(modelRoot:File,effects:List<Algorithm>):ModelState = probe108(modelRoot,effects,null)
    private fun probe108(modelRoot:File,effects:List<Algorithm>,call:Body46.Call108?):ModelState {
        if(closed||effects.isEmpty()||effects.any{it !in algorithms})return ModelState(Outcome.UNSUPPORTED)
        val body=effects.any{Body46.isBody(it.id)}
        val detector=org.nlink.portrait.YuNet185.preferred(modelRoot)
        val required=required103(effects,detector)
        val missing=required.filter{!File(modelRoot,it+".onnx").isFile}
        if(missing.isNotEmpty())return ModelState(Outcome.MODEL_MISSING,missing)
        return try{
            val bodyId=effects.firstOrNull { Body46.isBody(it.id) }?.id
            val bodyIds=setOf("selfie6_v1",detector,bodyId ?: Body46.EFFECT)
            val others=required.filterNot{body && it in bodyIds}
            val scope=ModelCheck123.active()
            fun verifyBody() {
                if (bodyId != null) {
                    if(call!=null)call.verifyOnce(modelRoot,bodyId) else Body46.verify(modelRoot,bodyId)
                }
            }
            if(scope==null){
                verifyBody()
                others.forEach{OrtOps.verify(modelRoot,it)}
            }else{
                fun cost(id:String)=File(modelRoot,"$id.onnx").length().coerceIn(1L,256L shl 20)
                val jobs=buildList {
                    if(body)add(ModelCheck123.Work(bodyIds.sumOf{cost(it)}){verifyBody()})
                    for(id in others)add(ModelCheck123.Work(cost(id)){OrtOps.verify(modelRoot,id)})
                }
                scope.verify(jobs)
            }
            ModelState(Outcome.READY)
        }catch(e:Exception){ModelState(Outcome.MODEL_CORRUPT,diagnostic=e.toString())}
    }
    override fun prepare(modelRoot:File,request:AnalysisRequest):Preparation =
        prepareTogether(modelRoot,request,emptyList(),mutableListOf(),
            listOf(Selection(if(request.algorithm.id==Body46.EFFECT)Target.MAIN_FACE else Target.ALL_RELIABLE)))
    /** All effect fields refer to the same unedited pixels, face IDs and skin alpha.
     * Ownership transfers to the caller only on complete success. */
    internal fun prepareTogether(modelRoot:File,request:AnalysisRequest,others:List<Algorithm>,
                                 peers:MutableList<PreparedPortrait>,
                                 targets:List<Selection> = List(1+others.size){Selection(Target.ALL_RELIABLE)},
                                 previewPolicy25:Int=-1, mainExport25:Boolean=false,
                                 sharedRegions44:List<Faces.Region>?=null, detachGeometry49:Boolean=false,
                                 admit125:(()->Boolean)?=null,min208:Int=0):Preparation {
        require(min208 in 0..30)
        metrics12?.add("MinFacePercent208",min208.toLong())
        seed25=null
        require(peers.isEmpty()&&others.size<=8)
        if(request.cancel.isCanceled())return Preparation(Outcome.CANCELED)
        val effects=listOf(request.algorithm)+others
        require(targets.size==effects.size)
        val withBody=Body46.isBody(effects.last().id)
        require(effects.dropLast(1).none{Body46.isBody(it.id)})
        if(effects.last().id==Body46.EFFECT)require(targets.last().strategy==Target.MAIN_FACE)
        val arm=if(withBody&&com.nikonlink.app.BuildConfig.DEBUG)arm108.get() else null
        val call=arm?.let{Body46.Call108(metrics12,it!="base",if(it=="four"||it=="fourArena")4 else 2,
            it=="arena"||it=="fourArena",it=="poll")}
            // Reuse only this analysis' raw YuNet guides. Shared regions, cached
            // catalogues and the separate experiment worker do not own those guides.
            ?:if(withBody && effects.size>1 && sharedRegions44==null && !pair201)
                Body46.Call108.guideOnly207(metrics12) else null
        val state=probe108(modelRoot,effects,call)
        if(state.result!=Outcome.READY)return Preparation(state.result,diagnostic=state.missingIds.joinToString()+state.diagnostic)
        if(request.neutral.sourceRect!=request.frame.bounds)return Preparation(Outcome.UNSUPPORTED,diagnostic="v0.1 needs complete neutral analysis proxy")
        val p=request.neutral.pixels
        if(max(p.width,p.height)>2048)return Preparation(Outcome.UNSUPPORTED,diagnostic="analysis proxy long edge exceeds 2048; use full source mapping")
        return try{
            val detector185=org.nlink.portrait.YuNet185.preferred(modelRoot)
            if(openedRoot!=modelRoot||ops==null||openedDetector185!=detector185){
                ops?.close();ops=null;cachedKey=null;cacheFaces=null
                ops=OrtOps(modelRoot,boundAlpha12,metrics12)
                openedRoot=modelRoot;openedDetector185=detector185
            }
            val ar=IntArray(p.width*p.height)
            for(y in 0 until p.height){if(request.cancel.isCanceled())return Preparation(Outcome.CANCELED)
              var off=p.offset+y*p.rowStride
              for(x in 0 until p.width){ar[y*p.width+x]=(0xff shl 24) or ((p.data[off++].toInt() and 255) shl 16) or ((p.data[off++].toInt() and 255) shl 8) or (p.data[off++].toInt() and 255)}}
            // The ARGB array is private, opaque, and read-only for this entire analysis.
            val bm=if(call!=null && arm==null)call.createPacked215(ar,p.width,p.height)
                else Bitmap.createBitmap(ar,p.width,p.height,Bitmap.Config.ARGB_8888)
            try{
                val stop=Faces.Stop{request.cancel.isCanceled()}
                if(arm!=null)call?.bind(bm,ar)
                if(request.algorithm.id==Body46.EFFECT && effects.size==1){
                    ops?.close();ops=null
                    val body=BodyStep46.prepare(modelRoot,request.frame,request.algorithm,bm,emptyList(),stop,call108=call,minFacePercent208=min208)
                    return Preparation(Outcome.READY,body)
                }
                val mainOnly=mainOnly59(mainExport25,previewPolicy25,withBody,targets)
                val faces=if(sharedRegions44!=null){
                    check(!mainOnly)
                    metrics12?.add("GeometrySharedSkin44",1)
                    sharedRegions44
                } else if(mainOnly) {
                    val t=if(metrics12==null)0L else System.nanoTime()
                    // No editor face catalog, no named IDs or 512 diagnostic permitted on this path.
                    try{Faces.detectPacked49(ops!!,bm,stop,request.frame.width,request.frame.height,ar)}
                    finally{metrics12?.time("FaceGeometryWall",System.nanoTime()-t)}
                }else if(cachedKey==request.frame && cw==p.width && ch==p.height && cacheFaces!=null){
                    metrics12?.add("GeometryCacheHit",1);cacheFaces!!
                }else{
                    val detectStart=if(metrics12==null)0L else System.nanoTime()
                    try{Faces.detectPacked108(ops!!,bm,stop,0,0,ar,call).also{if(!request.cancel.isCanceled()){cachedKey=request.frame;cw=p.width;ch=p.height;cacheFaces=it.toList()}}}
                    finally{metrics12?.time("FaceGeometryWall",System.nanoTime()-detectStart)}
                }
                if(detachGeometry49 || mainOnly || previewPolicy25>=0 || others.isNotEmpty())ops?.releaseGeometry49()
                Faces.check(stop)
                if(faces.isEmpty()){
                    if(!withBody || effects.last().id==org.nlink.portrait.Body257.ID)return Preparation(Outcome.NO_FACE,diagnostic="no accepted bitmap face")
                    // Face segmentation and the body model have independent confidence gates.
                    // An empty face field has no support. Never invent a face ID to unlock the body.
                    require(targets.none{it.strategy==Target.SELECTED_THIS_IMAGE}){"当前照片无法确认点选人脸"}
                    ops?.close();ops=null
                    val fields=effects.dropLast(1).map{Prepared(request.frame,it,PortraitCore.Field(p.width,p.height),emptyList(),min208=min208)}
                    val body=BodyStep46.prepare(modelRoot,request.frame,effects.last(),bm,emptyList(),stop,targets,call108=call,minFacePercent208=min208)
                    peers.addAll(fields.drop(1))
                    peers.add(body)
                    return Preparation(Outcome.READY,fields.first())
                }
                val catalog=catalog24(request.frame,p.width,p.height,faces)
                // Resolve on the unchanged catalogue. Never rerank or renumber a filtered face.
                val selected208=targets.map{targets24(catalog,faces,it)}
                val blocked=if(min208==0)emptySet() else faces.filterNot{
                    it.permits208(request.frame.width,request.frame.height,min208)
                }.map{it.id}.toSet()
                metrics12?.add("CatalogFaces208",faces.size.toLong())
                metrics12?.add("BelowMinimum208",blocked.size.toLong())
                val needed=if(blocked.isEmpty())selected208 else selected208.map{step->step.filterNot{it.id in blocked}}
                // A ranked one-face output can mask a larger roster. Only the original
                // unpruned YuNet result may prove the full roster really had one candidate.
                val proved210=min208>0 && (!mainOnly || faces.singleOrNull()?.soleCandidate211()==true) &&
                    sharedRegions44==null && previewPolicy25<0 &&
                    targets.none{it.strategy==Target.SELECTED_THIS_IMAGE} && blocked.size==faces.size &&
                    faces.all{it.confirmedSmall209(request.frame.width,request.frame.height,min208)}
                val fieldStart = if(metrics12==null)0L else System.nanoTime()
                val fields=ArrayList<PreparedPortrait>(effects.size)
                var committed=false
                try {
                    val provider=requireNotNull(ops)
                    // Fields depend only on the shared neutral frame and their own target.
                    // Keep one inference owner. Let CPU blemish overlap the async HTP loader,
                    // then restore recipe order before publishing any fields.
                    val order=PortraitOrder26.prepare(effects.map{it.id}, mainOnly &&
                        org.nlink.portrait.Htp14.overlap26())
                    if(order.first()!=0)metrics12?.add("ColdOverlapOrder26",1)
                    // Speculatively prepare only a detached blemish field. Publish in the original
                    // recipe order. The CPU barrier joins before wrinkles or a failed HTP fallback.
                    val five108=arm=="parallel" && targets.all{it.strategy==Target.MAIN_FACE} &&
                        effects.map{it.id}==listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead",Body46.EFFECT)
                    val workerIndex=if(five108)3 else order.first()
                    val branch31=if(needed[workerIndex].isNotEmpty() && (five108 || (order.first()!=0 && effects.dropLast(1).all{
                            it.id=="textured" || it.id=="face_skin_unify"
                        })) && org.nlink.portrait.Htp14.parallel31() &&
                        com.nikonlink.app.camera.gallery.studio.finish.RenderMemory.remainingHeap()>=128L*1024*1024 &&
                        com.nikonlink.app.camera.gallery.studio.finish.ExportPressure.residentAllowed() &&
                        !request.cancel.isCanceled()){
                        Blemish31.start(modelRoot,ar,p.width,p.height,needed[workerIndex])
                    }else null
                    var cpu201:CpuPair201<BodyStep46>?=null
                    var report201:org.nlink.portrait.Portrait195?=null
                    try {
                        // The original face catalogue and neutral pixels stay owned by this call.
                        // Only CPU support analysis overlaps. HTP runs in normal order on the owner.
                        if(arm=="overlap125" && effects.last().id==Body46.EFFECT && branch31==null && sharedRegions44==null &&
                            targets.all{it.strategy==Target.MAIN_FACE} && order.last()==effects.lastIndex &&
                            effects.size>1 && !request.cancel.isCanceled()){
                            val main=catalog.maxByOrNull{it.bounds.width.toLong()*it.bounds.height}
                            if(main!=null && admit125?.invoke()!=false)call?.start208(modelRoot,request.frame,bm,main.bounds,min208)
                        }
                        if(branch31!=null){
                            provider.cpuBarrier31{branch31.result(stop);Faces.check(stop)}
                            metrics12?.add("ParallelStarted31",1)
                            if(five108)metrics12?.add("Body108ParallelStarted",1)
                        }
                        for(i in if(branch31==null || five108)order else order.drop(1)+order.first()){
                            val effect=effects[i]
                            if((min208==0 || blocked.isEmpty()) && pair201 && effect.id=="wrinkles_v2" && arm==null && effects.last().id==Body46.EFFECT &&
                                branch31==null && sharedRegions44==null && previewPolicy25<0 &&
                                catalog.size==1 && targets.all{it.strategy==Target.MAIN_FACE} &&
                                order.last()==effects.lastIndex && !org.nlink.portrait.Htp14.rgbEnabled() &&
                                !request.cancel.isCanceled()){
                                val body=effects.last()
                                val frame=request.frame
                                val selection=targets.toList()
                                val roster=catalog.toList()
                                val child201=org.nlink.portrait.Portrait195("Body201",false){false}
                                cpu201=CpuPair201.start{ canceled->
                                    val metric=child201
                                    metric.enter()
                                    try{BodyStep46.prepare(modelRoot,frame,body,bm,roster,Faces.Stop{canceled()},selection,minFacePercent208=min208)}
                                    finally{metric.leave()}
                                }
                                if(cpu201!=null)report201=child201
                                metrics12?.add(if(cpu201!=null)"Body201Started" else "Body201Denied",1)
                            }
                            if(Body46.isBody(effect.id)){
                                check(i==order.last() && (branch31==null || five108 && fields.size==i))
                                ops?.close();ops=null
                                val ahead=cpu201
                                if(ahead==null) {
                                    fields.add(BodyStep46.prepare(modelRoot,request.frame,effect,bm,catalog,stop,targets,call108=call,minFacePercent208=min208,
                                        allowed257=needed[i].map{it.id}.toSet()))
                                }else{
                                    // No cross-thread transfer of an open ORT session or mutable selection.
                                    val prepared=ahead.take{Faces.check(stop)}
                                    try{
                                        Body46.verify(modelRoot,effect.id)
                                        Faces.check(stop)
                                        fields.add(prepared)
                                    }catch(e:Throwable){prepared.close();throw e}
                                    metrics12?.time("Body201Wall",ahead.elapsedNs)
                                    metrics12?.time("Body201Join",ahead.joinNs)
                                    if(ahead.parked)metrics12?.add("Body201Parked",1)
                                    metrics12?.add("Body201Joined",1)
                                }
                                continue
                            }
                            if(request.cancel.isCanceled())return Preparation(Outcome.CANCELED)
                            val f=if(min208>0 && needed[i].isEmpty())PortraitCore.Field(p.width,p.height)
                                else if(branch31!=null && i==workerIndex)branch31.result(stop)
                                else try{PortraitCore.preparePacked(provider,ar,p.width,p.height,needed[i],if(mainOnly)PortraitCore.UNCOUNTED_25 else faces.size,effect.id,stop)}
                                finally{if(detachGeometry49 || others.isNotEmpty())provider.releasePortraitModel(effect.id)}
                            fields.add(Prepared(request.frame,effect,f,catalog,min208=min208,blocked208=blocked,proved210=proved210))
                            metrics12?.add("PreparedFaces_"+effect.id,needed[i].size.toLong())
                            metrics12?.add("Prepared_"+effect.id,1)
                        }
                        if(request.cancel.isCanceled())return Preparation(Outcome.CANCELED)
                    }finally{
                        cpu201?.close()
                        report201?.let{(metrics12 as? org.nlink.portrait.Portrait195)?.merge201(it)}
                        call?.close125()
                        if(branch31!=null){
                            provider.cpuBarrier31(null)
                            branch31.drain(metrics12)
                        }
                    }
                    if(min208==0 && !withBody && previewPolicy25>=0){
                        val free=Runtime.getRuntime().let{it.maxMemory()-it.totalMemory()+it.freeMemory()}
                        seed25=PortraitDelta25.create(request.frame,p.width,p.height,faces,ar,previewPolicy25,free)
                        // This worker only reads sparse deltas from now on. Never retain
                        // detection/segmentation sessions beside the additional neutral pixels.
                        ops?.close();ops=null
                    }
                    if(order.first()!=0)fields.sortBy{effects.indexOf(it.algorithm)}
                    val ready=Preparation(Outcome.READY,fields.first())
                    peers.addAll(fields.drop(1))
                    committed=true
                    ready
                }finally{
                    if(!committed)fields.forEach{it.close()}
                    metrics12?.time("FieldWall",System.nanoTime()-fieldStart)
                }
            }finally{bm.recycle()}
        }catch(e:InterruptedException){Preparation(Outcome.CANCELED)}catch(e:Exception){Preparation(if(e.message=="LOW_CONFIDENCE")Outcome.LOW_CONFIDENCE else Outcome.FAILED,diagnostic=e.toString())}
    }
    // Only the immutable neutral raster and geometry cross the thread boundary.
    // No callback to the export owner, model store or shared metrics from this worker.
    private class Blemish31 private constructor(root:File,ar:IntArray,w:Int,h:Int,regions:List<Faces.Region>):PortraitMetrics12 {
        private val counts=linkedMapOf<String,Long>()
        private val times=linkedMapOf<String,Long>()
        override fun add(name:String,value:Long){counts[name]=(counts[name]?:0L)+value}
        override fun time(name:String,ns:Long){times[name]=(times[name]?:0L)+ns}
        @Volatile private var stopping=false
        private val task=java.util.concurrent.FutureTask<PortraitCore.Field>{
            val start=System.nanoTime()
            try{
                val threads=org.nlink.portrait.Htp14.parallelThreads35()
                OrtOps(root,false,this,threads).use { cpu ->
                    val id="blemish_multihead"
                    try{PortraitCore.preparePacked(cpu,ar,w,h,regions,PortraitCore.UNCOUNTED_25,id,Faces.Stop{stopping})}
                    finally{cpu.releasePortraitModel(id)}
                }.also{
                    add("ParallelThreads35",threads.toLong())
                    val ok=counts["blemish_multiheadInferenceSuccess"]?:0L
                    android.util.Log.i("NLinkHTP14","parallel35 threads=$threads success=$ok ParallelThreads35=$threads blemish_multiheadInferenceSuccess=$ok")
                }
            }finally{time("ParallelWorkerWall31",System.nanoTime()-start)}
        }
        private val worker=Thread(task,"nlink-blemish31")
        private var waited=0L
        fun result(stop:Faces.Stop):PortraitCore.Field{
            val t=System.nanoTime()
            try{
                while(true){
                    Faces.check(stop)
                    try{return task.get(32,java.util.concurrent.TimeUnit.MILLISECONDS)}
                    catch(_:java.util.concurrent.TimeoutException){}
                    catch(e:java.util.concurrent.ExecutionException){throw e.cause?:e}
                }
            }finally{waited+=System.nanoTime()-t}
        }
        fun drain(log:PortraitMetrics12?){
            val drainStart=System.nanoTime()
            stopping=true
            var interrupted=false
            while(worker.isAlive){
                try{worker.join()}catch(_:InterruptedException){interrupted=true}
            }
            if(interrupted)Thread.currentThread().interrupt()
            if(log!=null){
                counts.forEach{(k,v)->log.add(k,v)}
                times.forEach{(k,v)->log.time(if(k=="ProviderCloseWall")"ParallelCloseWall31" else k,v)}
                log.time("ParallelJoinWall31",waited)
                log.time("ParallelDrainWall31",System.nanoTime()-drainStart)
            }
        }
        companion object {
            fun start(root:File,ar:IntArray,w:Int,h:Int,regions:List<Faces.Region>):Blemish31?=
                try{Blemish31(root,ar,w,h,regions).also{it.worker.start()}}
                catch(_:OutOfMemoryError){null}
                catch(_:SecurityException){null}
        }
    }
    internal class Update25(val prepared:List<PreparedPortrait>,val reused:Int,val added:Int,val idle:Long,val commitIdle:()->Unit)
    internal fun canUpdate25(root:File,frame:FrameKey,policy:Int):Boolean =
        !closed&&root==openedRoot&&frame==cachedKey&&seed25?.owner==frame&&seed25?.policy==policy

    /** The caller owns the synchronized session, verifies the files/epoch/source before
     * entry and publishes only after the generation and selection checks pass. */
    internal fun update25(root:File,frame:FrameKey,policy:Int,old:List<PreparedPortrait>,
                          steps:List<Pair<Algorithm,Selection>>,free:Long,checkpoint:()->Unit):Update25?{
        if(steps.any{Body46.isBody(it.first.id)}||!canUpdate25(root,frame,policy))return null
        val seed=seed25?:return null
        val prior=old.associate{p->
            require(p is Prepared&&p.frame==frame&&p.faces==seed.catalog)
            p.algorithm to requireNotNull(p.field)
        }
        require(prior.size==old.size&&steps.all{it.first in algorithms})
        val stop=Faces.Stop{
            try{checkpoint();Thread.currentThread().isInterrupted}
            catch(_:InterruptedException){true}
            catch(_:java.util.concurrent.CancellationException){true}
        }
        val active=steps.map{it.first}.toSet()
        val usable=prior.toMutableMap()
        active.forEach { alg ->
            if(alg !in usable)seed.previous27(alg)?.let{usable[alg]=it}
        }
        val delta=seed.build(frame,policy,usable,steps,free,checkpoint){algorithm,missing->
            checkpoint()
            // Open only a missing model. Do not retain a graph if interrupted or replaced.
            OrtOps(root,boundAlpha12,metrics12).use{provider->
                PortraitCore.preparePacked(provider,seed.opaque,seed.w,seed.h,missing,
                    seed.count,algorithm.id,stop)
            }
        }?:return null
        val fields=delta.fields.mapIndexed{i,f->Prepared(frame,steps[i].first,f,seed.catalog)}
        val stash=seed.stash27(prior,active,delta.remaining)
        val retained=stash?.second?.patches?.sumOf{seed.size27(it)}?:0L
        return Update25(fields,delta.reused,delta.added,delta.idleBytes+retained){seed.remember27(stash)}
    }
    override fun close(){if(!closed){closed=true;seed25=null;cacheFaces=null;cachedKey=null;ops?.close();ops=null}}
    private class Prepared(override val frame:FrameKey,override val algorithm:Algorithm,var field:PortraitCore.Field?,
                           catalog:List<Face>?=null,
                           private val previewBudget:java.util.function.LongSupplier?=null,
                           val min208:Int=0,val blocked208:Set<Int> = emptySet(),val proved210:Boolean=false):PreparedPortrait {
        override val faces:List<Face> = catalog?:field!!.let{f->catalog24(frame,f.w,f.h,f.patches.map{it.face})}
        val readyIds=field!!.patches.map{it.face.id}.toSet()
        private data class GridKey(val w:Int,val h:Int,val rect:RectPx,val faceIds:List<Int>)
        private data class GridField(val key:GridKey,val codes:FloatArray)
        private var previousGrid:GridField?=null
        private var bitmapKey:GridKey?=null
        private var bitmapRaster:StrengthRaster?=null

        fun cached109(source:Bitmap,ids:List<Int>):StrengthRaster? {
            val k=bitmapKey?:return null
            if(field==null||k.rect!=frame.bounds||k.w!=source.width||k.h!=source.height||
                k.faceIds.size!=ids.size||k.faceIds.toSet()!=ids.toSet())return null
            return bitmapRaster
        }
        fun raster30(source:Bitmap, rect:RectPx, selection:Selection, cancel:CancelSignal):StrengthRaster? {
            if(rect!=frame.bounds||!StrengthRaster.supported(source))return null
            val f=field?:return null
            val known=faces.map{it.id}.toSet()
            val use=when(selection.strategy){
                Target.ALL_RELIABLE->known
                Target.MAIN_FACE->faces.maxByOrNull{it.bounds.width.toLong()*it.bounds.height}?.let{setOf(it.id)}?:emptySet()
                Target.SELECTED_THIS_IMAGE->selection.faceIds.toSet()
            }
            if(!known.containsAll(use)||!readyIds.containsAll(use))return null
            val selected=f.patches.filter{it.face.id in use}
            val k=GridKey(source.width,source.height,rect,selected.map{it.face.id})
            val stop=Faces.Stop{cancel.isCanceled()}
            if(cancel.isCanceled())return null
            if(bitmapKey!=k){
                bitmapRaster=null;bitmapKey=null
                val b=StrengthRaster.create(source.width,source.height,frame.width,frame.height,f,selected,false,stop,previewBudget)?:return null
                bitmapRaster=b;bitmapKey=k
            }
            return bitmapRaster
        }
        private fun gridField(request:RenderRequest,w:Int,h:Int,selected:List<PortraitCore.Patch>,f:PortraitCore.Field):FloatArray? {
            if(previewFieldMemoDisabled||w.toLong()*h>1_450_000L)return null
            val bounds=request.outputSourceRect
            val key=GridKey(w,h,bounds,selected.map{it.face.id})
            previousGrid?.takeIf{it.key==key}?.let{return it.codes}
            previousGrid=null
            val bytes=w.toLong()*h*12L
            val runtime=Runtime.getRuntime()
            if(runtime.maxMemory()-runtime.totalMemory()+runtime.freeMemory()<bytes+(48L shl 20))return null
            val codes=FloatArray(w*h*3)
            val xs=FloatArray(w){x->
                val sx=bounds.left+(x+.5)*bounds.width/w
                (sx*f.w/frame.width-.5).toFloat()
            }
            for(y in 0 until h){
                if(request.cancel.isCanceled())return null
                val sy=bounds.top+(y+.5)*bounds.height/h
                val fy=(sy*f.h/frame.height-.5).toFloat()
                val row=selected.filter{fy>=it.face.rect.top&&fy<=it.face.rect.bottom-1}
                if(row.isEmpty())continue
                for(x in 0 until w){
                    val fx=xs[x]
                    if(row.none{fx>=it.face.rect.left&&fx<=it.face.rect.right-1})continue
                    for(c in 0..2){
                        var d=0f
                        for(q in row){val v=PortraitCore.dx(q,fx,fy,c);if(abs(v)>abs(d))d=v}
                        codes[(y*w+x)*3+c]=d
                    }
                }
            }
            previousGrid=GridField(key,codes)
            return codes
        }
        override fun render(request:RenderRequest):Status = renderField(request,null)
        fun renderField(request:RenderRequest,weights:FloatArray?):Status {
            val f=field?:return Status(Outcome.FAILED,"prepared object closed")
            if(frame!=request.frame)return Status(Outcome.FAILED,"stale frame")
            if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
            val known=faces.map{it.id}.toSet()
            val use=when(request.selection.strategy){Target.ALL_RELIABLE->known;Target.MAIN_FACE->faces.maxByOrNull{it.bounds.width.toLong()*it.bounds.height}?.let{setOf(it.id)}?:emptySet();Target.SELECTED_THIS_IMAGE->request.selection.faceIds.toSet()}
            if(!known.containsAll(use)||!readyIds.containsAll(use))return Status(Outcome.FAILED,"face ID not prepared for this frame")
            val selected=f.patches.filter{it.face.id in use}
            val out=request.output;val src=request.input.pixels;val ir=request.input.sourceRect;val or=request.outputSourceRect
            val aligned=src.width==ir.width && src.height==ir.height && out.width==or.width && out.height==or.height
            // A whole SDR editor proxy maps identical input and output raster centres.
            // Pixels outside the exact model support had zero delta; their old
            // bilinear round-trip therefore returns the input byte. Preserve the
            // original source sampling, delta interpolation and rounding *inside*
            // the support to keep numerical parity with the reference path.
            val sameGrid=!aligned&&!previewReferenceCopyDisabled&&ir==or&&
                src.width==out.width&&src.height==out.height
            // Strength rasters and the grid memo collapse all patches into a single delta.
            // Personal settings need the source patch id until the final weighted sample.
            val field=if(weights==null&&sameGrid&&request.strength>0f&&selected.isNotEmpty())gridField(request,out.width,out.height,selected,f)else null
            val stats77=Dx3Portrait77.current()
            if(stats77!=null)when{
                request.strength==0f||selected.isEmpty()->stats77.bypass++
                !aligned->stats77.resized++
                selected.size!=1->stats77.overlap++
                else->stats77.aligned++
            }
            val use77=stats77?.enabled==true&&aligned&&selected.size==1&&request.strength>0f
            val single=if(use77&&weights!=null)weights[selected[0].face.id]*request.strength else request.strength
            if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
            for(y in 0 until out.height){
                if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
                val sy=or.top+(y+.5)*or.height/out.height
                var dst=out.offset+y*out.rowStride
                if(aligned)System.arraycopy(src.data,src.offset+(or.top-ir.top+y)*src.rowStride+(or.left-ir.left)*3,out.data,dst,out.width*3)
                if(sameGrid)System.arraycopy(src.data,src.offset+y*src.rowStride,out.data,dst,out.width*3)
                val fy=(sy*f.h/frame.height-.5).toFloat()
                val scan=selected.filter {fy>=it.face.rect.top && fy<=it.face.rect.bottom-1}
                if((aligned||sameGrid)&&(scan.isEmpty()||request.strength==0f))continue
                if(use77){
                    stats77!!.row(scan[0],fy,f.w,frame.width,or.left,out.width,out.data,dst,single)
                    continue
                }
                for(x in 0 until out.width){
                    val sx=or.left+(x+.5)*or.width/out.width;val fx=(sx*f.w/frame.width-.5).toFloat()
                    val at=(y*out.width+x)*3
                    if(field!=null){
                        if(field[at]==0f&&field[at+1]==0f&&field[at+2]==0f){dst+=3;continue}
                    }else if((aligned||sameGrid) && scan.none{fx>=it.face.rect.left && fx<=it.face.rect.right-1}){
                        dst+=3;continue
                    }
                    val ix=(sx-ir.left)*src.width/ir.width-.5;val iy=(sy-ir.top)*src.height/ir.height-.5
                    val x0=floor(ix).toInt();val y0=floor(iy).toInt();val ux=ix-x0;val uy=iy-y0
                    for(c in 0..2){
                       fun sample(xx:Int,yy:Int):Int=src.data[src.offset+yy.coerceIn(0,src.height-1)*src.rowStride+xx.coerceIn(0,src.width-1)*3+c].toInt() and 255
                       // Keep the exact old base computation even at rounding ties.
                       val base=if(aligned) (out.data[dst].toInt() and 255).toDouble() else
                         (sample(x0,y0)*(1-ux)+sample(x0+1,y0)*ux)*(1-uy)+(sample(x0,y0+1)*(1-ux)+sample(x0+1,y0+1)*ux)*uy
                       var delta=field?.get(at+c)?:0f
                       if(field==null)for(q in scan){
                           // Faces.separateOwners53 already excludes neighbours (including
                           // unmatched people). Retain the strongest absolute delta rule.
                           val raw=PortraitCore.dx(q,fx,fy,c)
                           val d=if(weights==null)raw else raw*weights[q.face.id]
                           if(abs(d)>abs(delta))delta=d
                       }
                       out.data[dst++]=(base+delta*request.strength).roundToInt().coerceIn(0,255).toByte()
                    }
                }
            }
            return Status(if(request.strength==0f || selected.isEmpty())Outcome.BYPASS else Outcome.READY)
        }
        fun retainOnlyField(withBody120:Boolean):Long?{
            val f=field?:return null
            val bytes=f.patches.sumOf{q->q.delta.size.toLong()*2+q.face.alpha.size+(q.blemishHeads?.size?:0)+256}
            // A confirmed empty face layer is meaningful in a body composition.
            // A missing field or an empty field with a live face must still miss.
            val charged=if(withBody120 && faces.isEmpty() && f.patches.isEmpty())256L else bytes
            if(charged !in 1..(8L shl 20))return null
            previousGrid=null;bitmapRaster=null;bitmapKey=null
            return charged
        }
        override fun close(){field=null;previousGrid=null;bitmapRaster=null;bitmapKey=null}
    }
}
