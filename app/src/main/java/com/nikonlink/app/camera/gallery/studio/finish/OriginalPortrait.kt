package com.nikonlink.app.camera.gallery.studio.finish

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.Selection
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.PreparedPortrait
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import kotlinx.coroutines.CancellationException
import org.nlink.portrait.Faces
import org.nlink.portrait.NativePhoto
import org.nlink.portrait.OrtOps
import org.nlink.portrait.PortraitCore
import java.util.concurrent.atomic.AtomicBoolean

/** Opt-in: actual 832px inferences, not scaled proxy deltas. Proxy supplies geometry/skin only. */
internal object OriginalPortrait {
    private val leased=AtomicBoolean()
    internal const val REQUIRES_HEAP=70L*1024*1024
    private const val MAX_FIELD=64L*1024*1024

    internal fun excluded209(selected:List<Faces.Region>,remaining:List<Faces.Region>,w:Int,h:Int,percent:Int):Boolean =
        remaining.isEmpty() && selected.isNotEmpty() && selected.all{it.confirmedSmall209(w,h,percent)}

    internal data class TargetPlan24(val catalog:List<Face>,val steps:List<List<Faces.Region>>)
    /** Preserve the historic v1 proxy-area rule for single native smoothing. New
     * combinations and skin-protected frames rank on exactly the same projected boxes as PreviewLayers. */
    internal fun plan24(layer:PortraitLayer,frame:FrameKey?,pw:Int,ph:Int,found:List<Faces.Region>,
                        sourceWidth:Int=pw,sourceHeight:Int=ph):TargetPlan24 {
        for(step in layer.steps)if(step.target==Target.SELECTED_THIS_IMAGE){
            require(step.selected.all{id->found.any{it.id==id}}){"可用人脸集合已改变，请重新选脸"}
            require(step.anchor183==null || frame!=null){"请重新选择本张照片的人脸"}
            if(frame!=null)require(frame.sourceSha256==step.selectedSource){"请重新选择本张照片的人脸"}
        }
        if((!layer.combined&&frame==null)||found.isEmpty()){
            val chosen=when(layer.target){
                Target.ALL_RELIABLE->found
                Target.MAIN_FACE->if((layer.projectedMain243 || layer.minFacePercent>0) && found.isNotEmpty()){
                    // A proxy tie can reverse after outward rounding on the full image.
                    // Resolve with Preview's projection, before applying the threshold.
                    val roster=PixelMasterEngine.project209(sourceWidth,sourceHeight,pw,ph,found)
                    PixelMasterEngine.targets24(roster,found,Selection(Target.MAIN_FACE))
                }else listOfNotNull(found.maxByOrNull{it.rect.width().toLong()*it.rect.height()})
                Target.SELECTED_THIS_IMAGE->found.filter{it.id in layer.selected}.also {
                    require(it.size==layer.selected.size){"可用人脸集合已改变，请重新选脸"}
                }
            }
            return TargetPlan24(emptyList(),listOf(chosen))
        }
        val catalog=PixelMasterEngine.catalog24(requireNotNull(frame),pw,ph,found)
        return TargetPlan24(catalog,layer.steps.map{step->
            step.checkFaces183(frame.sourceSha256,catalog)
            PixelMasterEngine.targets24(catalog,found,Selection(step.target,step.selected))
        })
    }

    internal class Band(
        private var field:NativePhoto.Field?, private val release:Boolean,
        private val extra:PortraitHost.Session?=null, private val tail:PortraitLayer?=null,
        private val extraBytes:Long=0, private val epoch:Long=PortraitHost.exportModelGeneration12(),
        private val protectedFrame:FrameKey?=null,
    ):AutoCloseable {
        val workingBytes get()=(field?.bytes?:0L)+extraBytes
        private var closed=false
        @Synchronized fun render(bitmap:Bitmap,top:Int,strength:Float,checkpoint:()->Unit):Bitmap {
            check(!closed)
            fun verifyModel(){
                checkpoint()
                check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试"}
            }
            verifyModel()
            val w=bitmap.width;val h=bitmap.height
            require(strength.isFinite() && strength in 0f..1f && top>=0 && top<=Int.MAX_VALUE-h)
            protectedFrame?.let { frame->
                require(w==frame.width && top+h<=frame.height &&
                    bitmap.colorSpace?.isSrgb==true && bitmap.config==Bitmap.Config.ARGB_8888){
                    "肤色保护需要原片坐标下的不透明 sRGB 图带"
                }
                require(extra==null || extra.frame==frame){"精修与肤色保护的原片不一致"}
            }
            val v=field?.takeIf{strength!=0f && NativePhoto.intersectsRows49(it,top,top+h)}
            // The decoder owns bitmap. With protection enabled the caller gets an
            // independent, immutable post-retouch reference even for a bypassed band.
            var smooth:Bitmap=bitmap
            var posed:Bitmap?=null
            var frozen:Bitmap?=null
            var delivered:Bitmap?=null
            try {
                if(v!=null || (protectedFrame!=null && bitmap.hasAlpha())){
                    val pixels=IntArray(Math.multiplyExact(w,h))
                    bitmap.getPixels(pixels,0,w,0,0,w,h)
                    // EXIF rotation can set the alpha flag even on opaque JPEG data.
                    // Validate the original codes before the smoother can flatten them.
                    if(bitmap.hasAlpha()){
                        for(i in pixels.indices){
                            if((i and 0xffff)==0)checkpoint()
                            require(pixels[i] ushr 24 == 255){"原尺度磨皮暂只接受不透明原片"}
                        }
                    }
                    if(v!=null)NativePhoto.render(pixels,Rect(0,top,w,top+h),v,strength*100f){checkpoint()}
                    verifyModel()
                    if(protectedFrame==null && bitmap.isMutable){
                        bitmap.setPixels(pixels,0,w,0,0,w,h)
                    }else{
                        smooth=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
                        smooth.setHasAlpha(false)
                    }
                }
                val result=extra?.render(smooth,RectPx(0,top,w,h),requireNotNull(tail),checkpoint)?:smooth
                posed=result
                verifyModel()
                val output=if(protectedFrame!=null && (result===bitmap || result.isMutable)){
                    requireNotNull(result.copy(Bitmap.Config.ARGB_8888,false)).also{
                        frozen=it
                        it.setHasAlpha(false)
                    }
                }else result
                verifyModel()
                delivered=output
                return output
            } finally {
                if(smooth!==bitmap && smooth!==delivered)smooth.recycle()
                posed?.takeIf{it!==bitmap && it!==smooth && it!==delivered}?.recycle()
                frozen?.takeIf{it!==delivered}?.recycle()
            }
        }
        @Synchronized override fun close(){
            if(!closed){
                closed=true;field=null
                try{extra?.close()}finally{if(release)leased.set(false)}
            }
        }
    }
    internal fun prepare(context:Context,uri:Uri,source:NativePhoto.Source,layer:PortraitLayer,
                        neutral:()->Bitmap,warning:(String)->Unit,checkpoint:()->Unit,orientation:Int=1,
                        skin44:SkinGrade44?=null,shapeSha54:String?=null,borrowed54:Bitmap?=null):Band {
        require(borrowed54==null || shapeSha54!=null)
        require(layer.algorithm in setOf("textured","neutral_gray")){"仅两种磨皮提供原像素推理"}
        val epoch=PortraitHost.exportModelGeneration12()
        PortraitHost.preflight(context,layer)
        val available=ActivityManager.MemoryInfo().apply{
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(this)
        }
        require(!available.lowMemory&&available.availMem>=512L*1024*1024&&RenderMemory.remainingHeap()>REQUIRES_HEAP){
            "原尺度磨皮超出当前内存预算。请选择普通人像导出，原件未修改。"
        }
        if(android.os.Build.VERSION.SDK_INT>=29){
            val heat=context.getSystemService(android.os.PowerManager::class.java).currentThermalStatus
            require(heat<android.os.PowerManager.THERMAL_STATUS_SEVERE){"设备温度过高，原尺度磨皮未启动"}
        }
        val cutoff=android.os.SystemClock.uptimeMillis()+3500L
        while(!leased.compareAndSet(false,true)){
            checkpoint()
            require(android.os.SystemClock.uptimeMillis()<cutoff){"另一原尺度磨皮任务正在处理，请保留票据并重试"}
            Thread.sleep(25)
        }
        val stop=Faces.Stop {
            try{
                checkpoint()
                check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试"}
                Thread.currentThread().isInterrupted
            }
            catch(_:CancellationException){true}
            catch(_:InterruptedException){true}
        }
        try {
            val hash=if(shapeSha54!=null||skin44!=null||layer.combined||layer.target==Target.SELECTED_THIS_IMAGE)PortraitHost.digest(context,uri,checkpoint)else null
            require(layer.steps.all{it.target!=Target.SELECTED_THIS_IMAGE||hash==it.selectedSource}){"本张照片的人像选择已失效，请重新选脸"}
            require(shapeSha54==null || hash==shapeSha54){"原片与塑形来源不同，请重新打开"}
            val image=borrowed54?:neutral()
            try{
                OrtOps(PortraitHost.root(context)).use{ops->
                    Faces.check(stop)
                    val joinedFrame=if(shapeSha54!=null||layer.combined||skin44!=null||layer.anchor183!=null)FrameKey(requireNotNull(hash),source.width(),source.height(),
                        orientation,"optics-off",PortraitHost.ANALYSIS) else null
                    val protectedFrame=joinedFrame?.takeIf{skin44!=null}
                    val found=if(skin44==null)Faces.detect(ops,image,stop) else {
                        val shared=skin44.borrow(requireNotNull(protectedFrame),epoch,image.width,image.height)
                        ExportPerf.current()?.count("portrait52NativeSharedGeometry",1)
                        shared
                    }
                    ops.releaseGeometry49()
                    Faces.check(stop)
                    val rawPlan=plan24(layer,joinedFrame,image.width,image.height,found,source.width(),source.height())
                    val blocked=if(layer.minFacePercent==0)emptySet() else found.filterNot {
                        it.permits208(source.width(),source.height(),layer.minFacePercent)
                    }.map{it.id}.toSet()
                    val plan=if(blocked.isEmpty())rawPlan else rawPlan.copy(steps=rawPlan.steps.map{step->step.filterNot{it.id in blocked}})
                    if(plan.steps.first().size<rawPlan.steps.first().size)warning("原尺度磨皮已跳过小于设定尺寸的人脸，未更换目标。")
                    val chosen=plan.steps.first()
                    FinishProgress47.current()?.shot244?.observedFaces(chosen.size)
                    if(chosen.isEmpty() && rawPlan.steps.first().isEmpty()){
                        require(shapeSha54==null){"没有可确认的肤区，未生成缺少原尺度磨皮的塑形副本"}
                        warning("未确认面部肤区，已跳过原尺度磨皮和其他脸部调整。")
                        val step=layer.steps.drop(1).lastOrNull()?.takeIf{org.nlink.portrait.Body46.isBody(it.algorithm)}
                        if(step!=null) {
                            val key=requireNotNull(joinedFrame)
                            val effect=PortraitHost.algorithms.single(step::selects)
                            val body=BodyStep46.prepare(PortraitHost.root(context),key,effect,image,emptyList(),stop,
                                listOf(Selection(step.target,step.selected)),minFacePercent208=layer.minFacePercent)
                            try {
                                body.warning?.let(warning)
                                checkpoint()
                                check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试"}
                                val session=PortraitHost.Session(null,body,key,Outcome.READY,modelEpoch12=epoch)
                                return Band(null,true,session,step,body.bytes,epoch,protectedFrame)
                            } catch(t:Throwable){body.close();throw t}
                        }
                        leased.set(false)
                        return Band(null,false,epoch=epoch,protectedFrame=protectedFrame)
                    }
                    val w=source.width();val h=source.height()
                    val bound=chosen.sumOf { r->
                        val span=(r.rect.width().toLong()*w+image.width-1)/image.width+2
                        val tall=(r.rect.height().toLong()*h+image.height-1)/image.height+2
                        span*tall*6L
                    }
                    // The 832 model runs on original tiles only. Other effects reuse the very
                    // same detector/skin alpha, with their own 512 model and independent targets.
                    val extraBytes=layer.additional.indices.sumOf { i->
                        val step=layer.additional[i]
                        if(step.algorithm==org.nlink.portrait.Body257.ID)org.nlink.portrait.Body46.FIELD_BYTES.toLong()*plan.steps[i+1].size
                        else if(step.algorithm==org.nlink.portrait.Body46.EFFECT)org.nlink.portrait.Body46.FIELD_BYTES.toLong() else plan.steps[i+1].sumOf{r->r.rect.width().toLong()*r.rect.height()*
                            (if(org.nlink.portrait.Blemish231.supports(step.algorithm))10L else 7L)+256L}
                    }
                    val packBytes=if(layer.combined)4L*image.width*image.height else 0L
                    require(bound+extraBytes<=MAX_FIELD&&RenderMemory.remainingHeap()>REQUIRES_HEAP+bound+extraBytes+packBytes){
                        "原尺度磨皮的保留区域超出内存预算。未采用代理计算。"
                    }
                    val actual=NativePhoto.prepare(source,image.width,image.height,chosen,ops,layer.algorithm,0,stop)
                    require(actual.bytes<=bound&&actual.bytes<=MAX_FIELD)
                    checkpoint()
                    require(shapeSha54==null || actual.calls>0 ||
                        excluded209(rawPlan.steps.first(),chosen,w,h,layer.minFacePercent)){"原尺度磨皮未完成推理，未生成塑形副本"}
                    if(actual.calls==0 && chosen.isNotEmpty())warning("原尺度磨皮：肤区置信度不足，明确跳过。")
                    Log.i("NLinkPortraitNative","source="+w+"x"+h+" faces="+chosen.size+
                        " proxy="+image.width+"x"+image.height+" real832Calls="+actual.calls+" bytes="+actual.bytes+" ms="+actual.ms)
                    ExportPerf.current()?.count("portraitNative832Calls",actual.calls.toLong())
                    ExportPerf.current()?.count("portraitNativeFieldBytes",actual.bytes)
                    ExportPerf.current()?.time("portraitNativeAnalysis",actual.ms*1_000_000L)
                    check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试"}
                    if(!layer.combined)return Band(actual,true,epoch=epoch,protectedFrame=protectedFrame)
                    ops.releasePortraitModel(layer.algorithm)
                    val frame=requireNotNull(joinedFrame)
                    check(frame.width==w&&frame.height==h)
                    checkpoint()
                    val px=IntArray(Math.multiplyExact(image.width,image.height))
                    image.getPixels(px,0,image.width,0,0,image.width,image.height)
                    val tail=requireNotNull(PortraitLayer.combine(layer.steps.drop(1)))
                    val fields=mutableListOf<PreparedPortrait>()
                    val supported=PortraitHost.algorithms
                    try {
                        for((i,step) in layer.steps.drop(1).withIndex()){
                            checkpoint()
                            val algorithm=supported.single(step::selects)
                            if(org.nlink.portrait.Body46.isBody(step.algorithm)){
                                val body=BodyStep46.prepare(PortraitHost.root(context),frame,algorithm,image,plan.catalog,stop,
                                    layer.steps.map{Selection(it.target,it.selected)},nativeHead=true,minFacePercent208=layer.minFacePercent,
                                    allowed257=plan.steps[i+1].map{it.id}.toSet())
                                fields.add(body)
                                body.warning?.let(warning)
                                continue
                            }
                            val regions=plan.steps[i+1]
                            val field=if(regions.isEmpty()) PortraitCore.Field(image.width,image.height) else try{PortraitCore.preparePacked(ops,px,image.width,image.height,regions,
                                found.size,algorithm.id,stop)}
                                finally{ops.releasePortraitModel(algorithm.id)}
                            if(regions.size<rawPlan.steps[i+1].size)warning("已跳过小于设定尺寸的人脸，未更换目标。")
                            fields.add(PixelMasterEngine.preparedField(frame,algorithm,field,plan.catalog,
                                min208=layer.minFacePercent,blocked208=blocked))
                            ExportPerf.current()?.count("portrait24NativeFaces_"+algorithm.id,regions.size.toLong())
                        }
                        checkpoint()
                        check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试"}
                        PortraitPass24.plan(frame,fields,tail)
                        ExportPerf.current()?.count("portrait24NativeExtraSteps",fields.size.toLong())
                        val session=PortraitHost.Session(null,fields.first(),frame,Outcome.READY,
                            modelEpoch12=epoch,peers=fields.drop(1))
                        return Band(actual,true,session,tail,extraBytes,epoch,protectedFrame)
                    } catch(t:Throwable){fields.forEach{it.close()};throw t}
                }
            } finally{if(borrowed54==null)image.recycle()}
        } catch(e:Throwable){
            leased.set(false);checkpoint()
            if(e is InterruptedException)throw CancellationException("原尺度磨皮已取消",e)
            throw e
        }
    }
}
