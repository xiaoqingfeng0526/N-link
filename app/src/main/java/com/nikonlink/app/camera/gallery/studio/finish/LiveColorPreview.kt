package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.view.Surface
import androidx.annotation.Keep
import java.util.concurrent.Executors
import kotlin.math.pow
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * The existing editor's conflate() is the only recipe queue. This private owner pins
 * EGL and resource teardown to one worker; it does not buffer a second update stream.
 */
@Keep
internal object LiveColorPreview {
    val owner=Executors.newSingleThreadExecutor { r->Thread(r,"NLinkLiveGpu").apply{isDaemon=true} }.asCoroutineDispatcher()
    const val KEY="live_gpu_color"
    // Eligible editors default to GPU unless the user turned it off. A request does not guarantee
    // execution: the EGL opener checks the actual ES version, renderer and presentation
    // clock. Keep benchmark preferences (including legacy defaults) entirely separate.
    internal fun canOffer83(abi:String?,process64:Boolean,lowRam:Boolean,gles:Int):Boolean =
        abi=="arm64-v8a" && process64 && !lowRam && gles>=0x30001
    fun available(context:android.content.Context):Boolean {
        if(RapidPreviewLab.available(context))return true
        return try {
            val manager=context.getSystemService(android.app.ActivityManager::class.java) ?: return false
            canOffer83(android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull(),android.os.Process.is64Bit(),
                manager.isLowRamDevice,manager.deviceConfigurationInfo?.reqGlEsVersion ?: 0)
        } catch(_:RuntimeException){false}
    }
    fun prefs(context:android.content.Context)=if(RapidPreviewLab.available(context))
        RapidPreviewLab.prefs(context) else context.getSharedPreferences("editor_render",android.content.Context.MODE_PRIVATE)
    fun enabled(context:android.content.Context)=available(context)&&prefs(context).getBoolean(KEY,
        default253(RapidPreviewLab.available(context),com.nikonlink.app.BuildConfig.NLINK_GPU_LIVE_DEFAULT))
    internal fun default253(lab:Boolean,experiment:Boolean)=!lab || experiment
    private external fun nativeOpen(surface:Surface,bitmap:Bitmap,linear:FloatArray?,curve:FloatArray?,chroma:Float,scale:Float,swapInterval:Int):Long
    private external fun nativeDraw(handle:Long,base:FloatArray?,baseMode:Int,post:FloatArray?,postMode:Int,
        rawGain:FloatArray?,local:FloatArray?,alpha:Array<FloatArray?>?,clarity:Float,texture:Float,sharpness:Float,pts:Long,profile:LongArray?,mapping:FloatArray?,measureFence:Boolean,guideEpoch:Long,preLook:Boolean):Boolean
    private external fun nativeClose(handle:Long)
    private external fun nativeFirst123(handle:Long):Boolean
    private external fun nativePortrait109(handle:Long,words:IntArray?,counts:IntArray?,gains:FloatArray?):Boolean
    private external fun nativeAes(handle:Long,params:FloatArray?,validation:IntArray?,strength:Float,local:Float):Int

    /** Integer-aligned, compositor-only crop/quarter-turn. Exact export implementation remains independent. */
    fun liveGeometry(c:PhotoCrop)=c.straighten==0f&&c.perspective.isIdentity
    internal fun cropMapping(c:PhotoCrop,w:Int,h:Int):FloatArray {
        val b=c.bounds(w,h)
        val ix=if(c.flipX)-1f else 1f;val iy=if(c.flipY)-1f else 1f
        val tx=if(c.flipX)1f else 0f;val ty=if(c.flipY)1f else 0f
        val m=when(c.turns){
            1->floatArrayOf(0f,iy,ty,-ix,0f,1f-tx)
            2->floatArrayOf(-ix,0f,1f-tx,0f,-iy,1f-ty)
            3->floatArrayOf(0f,-iy,1f-ty,ix,0f,tx)
            else->floatArrayOf(ix,0f,tx,0f,iy,ty)
        }
        val bx=b.x.toFloat()/w;val by=b.y.toFloat()/h
        val sx=b.width.toFloat()/w;val sy=b.height.toFloat()/h
        return floatArrayOf(m[0]*sx,m[1]*sx,bx+m[2]*sx,m[3]*sy,m[4]*sy,by+m[5]*sy,
            (b.x+.5f)/w,(b.y+.5f)/h,(b.x+b.width-.5f)/w,(b.y+b.height-.5f)/h)
    }
    fun supported(d:FinishIo.Decoded,r:FinishRecipe):Boolean{
        if(r.color.reshape!=null||r.color.portrait?.active==true||r.color.staticBase?.active==true||r.color.skinGuard?.active==true)return false
        val predicts=r.color.aes?.active==true
        // The resident global guide requires the styled prefix. Until that exact GPU path
        // is qualified, use the absolute-coordinate preview worker for these combinations.
        if(predicts&&(BasicTone.needsGuide(r.color.adjust.basic)||d.bitmap.hasAlpha()||
            d.bitmap.width.toLong()*d.bitmap.height>1_500_000L))return false
        val c=r.color
        val detail=c.detail
        val masks=r.photoLocal.masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
        val pixels=d.bitmap.width.toLong()*d.bitmap.height
        val spatialBudget=(112L shl 20)-6160
        fun spatialFits(c:Float,t:Float,s:Float):Boolean {
            if(c==0f&&t==0f&&s<=0f)return true
            val slots=4+(if(c!=0f||t!=0f)1 else 0)+(if(c!=0f)1 else 0)+
                (if(t!=0f)3 else 0)+(if(s>0f)6 else 0)
            return pixels*slots*4<=spatialBudget
        }
        return SpatialNative.available&&spatialFits(detail.clarity,detail.texture,detail.sharpness)&&
            masks.all{spatialFits(it.clarity,it.texture,it.sharpness)}&&d.bitmap.config==Bitmap.Config.ARGB_8888&&
            (d.rawPreview!=null||!d.rawDeveloped)&&
            (d.rawPreview==null||d.rawPreview.width==d.bitmap.width&&d.rawPreview.height==d.bitmap.height)&&
            d.bitmap.colorSpace?.isSrgb==true&&
            !(android.os.Build.VERSION.SDK_INT>=34&&d.bitmap.hasGainmap())&&
            !r.export.ultraHdr&&liveGeometry(r.photoCrop)&&r.photoLocal.optics.neutral&&r.photoLocal.repairs.isEmpty()&&
            masks.size<=8&&masks.none{it.dehaze!=0f||it.denoise!=0f}&&
            masks.count{it.spatial}*d.bitmap.width.toLong()*d.bitmap.height<=4_500_000L&&
            masks.sumOf{(it.raster?.let{r->r.w*r.h}?:0).toLong()}<=2_000_000&&
            r.layout.formatId in setOf("NONE","CLEAN_CANVAS")&&r.layout.ratio==OutputRatio.ORIGINAL&&
            !r.layout.rounded&&r.layout.privateParams.isEmpty()&&r.marks==MarksLayer()&&
            detail.denoise==0f&&detail.colorNoise==0f&&detail.dehaze==0f&&c.finishing==DevelopFinish()
    }
    /** Resident FP32 guide is only offered during a RAW drag; exact settled output is independent. */
    internal fun usesResidentGuide(d:FinishIo.Decoded,r:FinishRecipe):Boolean {
        val b=r.color.adjust.basic
        return d.rawPreview!=null&&RapidPreviewLab.p3ResidentGuide&&(b.shadows!=0f||b.highlights!=0f)
    }
    fun open(surface:Surface,d:FinishIo.Decoded,isolate109:Boolean=false,first122:Boolean=false):Session?{
        if(!surface.isValid||!SpatialNative.available)return null
        val raw=d.rawPreview
        // The NDK lock/unlock cycle may advance generationId, even if the native
        // call only reads pixels. Keep the identity-checked source out of this path.
        val upload=if(isolate109){
            if(d.bitmap.isRecycled || d.bitmap.width.toLong()*d.bitmap.height>2097152L ||
                RenderMemory.remainingHeap()<(56L shl 20))return null
            try { d.bitmap.copy(Bitmap.Config.ARGB_8888,false)?:return null }
            catch(_:OutOfMemoryError){return null}
        }else d.bitmap
        val uploadStamp=upload.generationId
        val t=try{nativeOpen(surface,upload,raw?.rgb,raw?.camera?.table,raw?.camera?.chroma?:0f,d.scale,if(RapidPreviewLab.p4SwapIntervalExperiment)0 else 1)}
            catch(_:UnsatisfiedLinkError){0L}
            finally{if(upload!==d.bitmap){
                android.util.Log.i("NLinkPortrait109","isolated read generation changed="+(uploadStamp!=upload.generationId))
                upload.recycle()
            }}
        if(t!=0L && first122){
            val selected=com.nikonlink.app.BuildConfig.DEBUG && isolate109 && RapidPreviewLab.stageObserver15!=null &&
                try{nativeFirst123(t)}catch(_:UnsatisfiedLinkError){false}
            if(!selected){nativeClose(t);return null}
        }
        return if(t==0L)null else Session(t,d.bitmap,raw)
    }
    class Session(private var token:Long,private val bitmap:Bitmap,private val raw:NikonRaw.Preview?):AutoCloseable{
        private val width=bitmap.width
        private val height=bitmap.height
        private data class GuideKey(val pre:ColorLayer,val wb:BasicAdjust,val rawControls:BasicAdjust?)
        private var guideKey:GuideKey?=null // the exact guide currently resident on the GPU
        private val guideCache=object:LinkedHashMap<GuideKey,FloatArray>(4,.75f,true){
            override fun removeEldestEntry(eldest:MutableMap.MutableEntry<GuideKey,FloatArray>?)=size>3
        }
        private var lastCrop:PhotoCrop?=null
        private var lastDisplay18:Pair<Float,Float>?=null
        private var lastBase:ColorLayer?=null
        private var lastLook:ColorLayer?=null
        private var table:FloatArray?=null
        private var lastPost:DevelopColor?=null
        private var lastMasks:List<LocalMask>?=null
        private val localPlan=LocalDevelop.LiveLocalPlan(bitmap)
        private var lastRawControls:BasicAdjust?=null
        private var perfPacket:LongArray?=null
        private var liveGuideEpoch=0L
        private var lastResidentGuide:GuideKey?=null
        private var lastGuideGpu=false
        private var lastAes:AesCoefficients?=null
        private var aesLease:AutoCloseable?=null
        private var lastAesSettings:AesLook?=null
        private var field109:PortraitLive109?=null
        private var lease109:AutoCloseable?=null
        internal fun dropPortrait109():Boolean {
            if(field109==null)return true
            return try { nativePortrait109(token,null,null,null) }
            catch(_:UnsatisfiedLinkError){false}
            finally{field109=null;lease109?.close();lease109=null}
        }
        private fun configure109(r:FinishRecipe,field:PortraitLive109?):Boolean {
            if(field==null)return r.color.portrait?.active!=true && dropPortrait109()
            if(!field.accepts(bitmap,r)){android.util.Log.w("NLinkPortrait109","input changed before submit");return false}
            val changed=field!==field109
            if(changed){
                if(!dropPortrait109())return false
                val bytes=field.words.size*4L+16384L
                lease109=ExportPressure.reserveGraph(ExportPressure.RenderBudget(bytes*2+1048576L,
                    width.toLong()*height*4L+bytes),route="Portrait109")?:run{android.util.Log.w("NLinkPortrait109","no lease");return false}
            }
            val ok=try {nativePortrait109(token,field.words.takeIf{changed},field.counts.takeIf{changed},
                field.gains(requireNotNull(r.color.portrait)))}
                catch(e:UnsatisfiedLinkError){android.util.Log.w("NLinkPortrait109","unavailable",e);false}
                catch(_:OutOfMemoryError){false}
            if(ok){
                field109=field
                RapidPreviewLab.record(if(changed)"portrait109-upload" else "portrait109-uniform",0)
            }
            return ok
        }

        private fun configureAes(style:AesLook?,encoded:AesCoefficients?):Boolean{
            val active=style?.takeIf{it.active}
            if(active==null&&lastAesSettings==null)return true
            if(active!=null&&encoded==null)return false
            if(active==lastAesSettings&&(active==null||lastAes===encoded))return true
            if(active!=null&&aesLease==null)
                aesLease=ExportPressure.reserveGraph(ExportPressure.RenderBudget(1024L*1024,previewAesBytes()))?:return false
            val change=active!=null&&encoded!==lastAes
            val config=if(change){
                val a=requireNotNull(encoded)
                require(a.knots==33&&a.depth==8&&a.width==16&&a.height==16)
                a.curves+a.affine+a.grid
            }else null
            val proof=if(change){
                val a=requireNotNull(encoded)
                val sample=IntArray(35){i->
                    0xff000000.toInt() or (((i*47+11)%256) shl 16) or (((i*97+55)%256) shl 8) or ((i*37+1)%256)
                }
                for(j in 0..4){
                    val row=sample.copyOfRange(j*7,(j+1)*7)
                    AesRender.row(row,a,requireNotNull(active).copy(strength=.57f,localStrength=.83f),2,3+j,19,13)
                    row.copyInto(sample,j*7)
                }
                sample
            }else null
            val path=try{nativeAes(token,config,proof,active?.strength?:0f,active?.localStrength?:0f)}
                catch(_:UnsatisfiedLinkError){0}
            if(path==0)return false
            if(change){
                lastAes=encoded
                RapidPreviewLab.record(if(path==2)"aes-live-fp32-3d-texture" else "aes-live-manual-volume",0)
            }else if(active!=null)RapidPreviewLab.record("aes-live-strength-uniform",0)
            lastAesSettings=active
            return true
        }
        private fun previewAesBytes()=width.toLong()*height*4L+4L*1024*1024

        fun draw(recipe:FinishRecipe,frameNs:Long,dragging:Boolean=false,aes:AesCoefficients?=null,
                 display18:Pair<Float,Float>?=null, timing91:LongArray?=null,portrait109:PortraitLive109?=null):Boolean{
            if(token==0L||!configureAes(recipe.color.aes,aes))return false
            if((portrait109!=null&&!dragging)||!configure109(recipe,portrait109))return false
            val trace=RapidPreviewLab.profiling
            val begin=if(trace)System.nanoTime() else 0L
            val original=recipe.color.copy(aes=null,portrait=null)
            val c=if(raw==null)original else original.afterRawExposureAndBalance()
            val rb=original.adjust.basic
            val rawControls=raw?.let { BasicAdjust(exposure=rb.exposure,temperature=rb.temperature,tint=rb.tint,sample=rb.sample) }
            val changedRaw=rawControls!=null&&rawControls!=lastRawControls
            val gain=if(changedRaw){
                val a=requireNotNull(rawControls)
                val g=BasicTone.gains(a).scale(2.0.pow(a.exposure.toDouble().coerceIn(-5.0,5.0)))
                floatArrayOf(g.r.toFloat(),g.g.toFloat(),g.b.toFloat())
            }else null
            val main=c.copy(develop=DevelopColor(),detail=DevelopDetail(),finishing=DevelopFinish())
            // LUT strength is a small header update. It must not trigger reparse or re-upload.
            val look=main.copy(adjust=Adjust(),filterIntensity=1f)
            val changed=look!=lastLook
            if(changed)table=ExportColorGpu.baseConfig(look,ColorPipeline.previewCube(look))
            val settings=main.adjust.basic
            val needGuide=settings.shadows!=0f||settings.highlights!=0f
            val pre=main.copy(adjust=main.adjust.copy(
                basic=BasicAdjust(),
                contrast=main.adjust.contrast.takeIf{settings.contrast==0f}?:0f,
                saturation=main.adjust.saturation.takeIf{settings.saturation==0f}?:0f))
            val wanted=if(needGuide)GuideKey(pre,BasicAdjust(temperature=settings.temperature,tint=settings.tint,sample=settings.sample),rawControls)else null
            val useGpu=dragging&&raw!=null&&wanted!=null&&RapidPreviewLab.p3ResidentGuide
            val changedResident=useGpu&&wanted!=lastResidentGuide
            val switchGuide=useGpu!=lastGuideGpu
            if(changedResident)liveGuideEpoch++
            val cached=if(useGpu)null else wanted?.let{guideCache[it]}
            val refresh=if(useGpu)changedResident||switchGuide else wanted!=null&&(wanted!=guideKey||cached==null||switchGuide)
            val preLook=useGpu&&requireNotNull(wanted).pre.copy(rawDevelop=RawDevelopMode.LINEAR)!=ColorLayer()

            if(trace)RapidPreviewLab.record(when{useGpu->"resident-guide-request";wanted==null->"guide-unused";cached!=null->"guide-cache-hit";else->"guide-cache-miss"},0)
            val guide=if(useGpu||wanted==null||cached!=null)cached else {
                val tick=if(trace)System.nanoTime()else 0L
                val reference=if(raw!=null)raw.render(requireNotNull(rawControls)) else bitmap
                try {
                    val source=ColorPipeline.baseTransform(pre,ColorPipeline.previewCube(pre))(reference)
                    try{BasicTone.liveGuide(source,wanted.wb).also{guideCache[wanted]=it}}
                    finally{if(source!==reference)source.recycle()}
                }finally{if(reference!==bitmap)reference.recycle();if(trace)RapidPreviewLab.record("guide-build",System.nanoTime()-tick)}
            }
            val neutralBase=main.copy(rawDevelop=RawDevelopMode.LINEAR)==ColorLayer()
            val base=if(neutralBase||(lastBase==main&&!refresh&&!changed&&!switchGuide))null else {
                val header=ExportColorGpu.liveBaseHeader(main,table)
                header[3]=main.filterIntensity.coerceIn(0f,1f)
                if(header[0]==3f&&header[3]==0f)header[0]=0f
                val blob=table
                val textureEnd=blob?.size?:header.size
                val q=guide
                if(useGpu){
                    val k=minOf(1.0,512.0/maxOf(width,height))
                    header[16]=-1f
                    header[17]=kotlin.math.floor(width*k+.5).toFloat().coerceAtLeast(1f)
                    header[18]=kotlin.math.floor(height*k+.5).toFloat().coerceAtLeast(1f)
                    header[19]=settings.exposure.coerceIn(-5f,5f)
                    header[20]=settings.shadows.coerceIn(-100f,100f)/65f
                    header[21]=settings.highlights.coerceIn(-100f,100f)/65f
                } else if(q!=null){
                    header[16]=textureEnd.toFloat()
                    header[17]=q[0];header[18]=q[1]
                    header[19]=settings.exposure.coerceIn(-5f,5f)
                    header[20]=settings.shadows.coerceIn(-100f,100f)/65f
                    header[21]=settings.highlights.coerceIn(-100f,100f)/65f
                }
                if(changed||(refresh&&!useGpu)){
                    val packet=FloatArray(textureEnd+(if(q!=null)q.size-2 else 0))
                    blob?.copyInto(packet)
                    header.copyInto(packet)
                    q?.copyInto(packet,textureEnd,2)
                    packet
                }else header
            }
            val postKey=c.develop
            val newPost=postKey!=lastPost
            val post=if(newPost)ExportColorGpu.livePost(c.develop,PhotoLocal(),width,height)else null
            if(newPost&&post==null&&!c.develop.neutral)return false
            val masks=recipe.photoLocal.masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
            val local=if(masks==lastMasks)null else localPlan.prepare(masks)
            val observe123=portrait109!=null && timing91!=null && timing91.size>=9
            val packet=when {
                observe123 -> LongArray(if(trace)18 else 17)
                trace -> perfPacket?:LongArray(12).also{perfPacket=it}
                else -> null
            }
            if(trace) {
                RapidPreviewLab.record("gl-kotlin-params",System.nanoTime()-begin)
                RapidPreviewLab.record(if(changedRaw)"raw-gain-changed" else if(raw!=null)"raw-resident-hit" else "jpeg-source",0)
            }
            val uv18=display18?.takeIf{recipe.photoCrop.isIdentity && raw==null}
            val mapping=recipe.photoCrop.takeIf{it!=lastCrop || uv18!=lastDisplay18}?.let{
                cropMapping(it,width,height).apply{
                    // Only the last display shader reads roiX/roiY. Preserve clamping and crop behavior.
                    if(uv18!=null){this[0]*=uv18.first;this[4]*=uv18.second}
                }
            }
            // Opt-in per-frame host markers only. No query/fence, no change to the native packet.
            if(timing91!=null)timing91[1]=System.nanoTime()
            val ok=try {nativeDraw(token,base,if(lastBase==main)-1 else if(neutralBase)0 else 1,post,if(!newPost)-1 else if(post==null)0 else 1,gain,local?.args,local?.alpha,
                c.detail.clarity,c.detail.texture,c.detail.sharpness,frameNs,packet,mapping,trace&&RapidPreviewLab.fenceProfile,if(useGpu)liveGuideEpoch else -1L,preLook)}
                catch(_:UnsatisfiedLinkError){false}
            if(timing91!=null)timing91[2]=System.nanoTime()
            if(ok && observe123)requireNotNull(packet).copyInto(requireNotNull(timing91),4,12,17)
            if(trace&&ok&&packet!=null){
                RapidPreviewLab.record("gl-upload-params-wall",packet[1])
                RapidPreviewLab.record("gl-shader-submit-wall",packet[2])
                if(packet[3]>0)RapidPreviewLab.record("gl-preview-texture-update-wall",packet[3])
                RapidPreviewLab.record("gl-display-submit-wall",packet[4])
                RapidPreviewLab.record("egl-swap-wall",packet[5])
                RapidPreviewLab.record("gpu-shader-query",packet[6]);RapidPreviewLab.record("gpu-texture-query",packet[7])
                RapidPreviewLab.record("gpu-shader-fence-wall",packet[9]);RapidPreviewLab.record("gpu-texture-fence-wall",packet[10])
                if(packet[11]>0)RapidPreviewLab.record("resident-guide-dispatch-wall",packet[11])
            }
            if(ok){
                if(useGpu)lastResidentGuide=wanted
                else if(wanted!=null)guideKey=wanted else if(changed)guideKey=null
                lastGuideGpu=useGpu
                lastLook=look;lastBase=main;lastPost=postKey;lastRawControls=rawControls;lastMasks=masks;lastCrop=recipe.photoCrop;lastDisplay18=uv18
            }
            return ok
        }
        override fun close(){
            val x=token;token=0L
            try{if(x!=0L)nativeClose(x)}catch(_:UnsatisfiedLinkError){/* CPU fallback */}
            finally{lease109?.close();lease109=null;field109=null;aesLease?.close();aesLease=null;lastAes=null}
        }
    }
}
