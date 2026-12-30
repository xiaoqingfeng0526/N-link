package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Regenerate from the destination source, keeping the frozen ticket immutable. */
internal object AutoMaskResolver {
    // Only the transient resolved copy may discard command templates. A no-detection
    // result already emitted a warning. The frozen ticket remains unchanged for retry.
    internal fun resolved178(request: FinishRecipe, local: PhotoLocal): FinishRecipe =
        request.copy(photoLocal = local, automaticMasks = emptyList())

    internal fun requireRenderable178(recipe: FinishRecipe) {
        require(recipe.automaticMasks.none { it.parameters.affectsPixels }) {
            "此照片的自动蒙版尚未完成，请在出片任务中重试或重新确认照片调整。"
        }
        require(recipe.photoLocal.masks.none {
            it.affectsPixels && it.kind.requiresRaster && it.kind != LocalMaskKind.COLOR && it.raster == null
        }) { "已保存的 AI 蒙版缺少选区，请重新选择或移除该蒙版。" }
    }

    private class Failed(message:String,cause:Throwable?=null):IllegalStateException(message,cause)
    internal fun stale12(e:MaskEpochGuard12.Changed):IllegalStateException =
        Failed("Automatic masks paused: "+MaskModel.entries[e.slot].label+
            " model changed during this attempt. The original is kept; verify the model and retry.",e)
    internal fun checkLease12(lease:MaskEpochGuard12.Lease?) {
        try{lease?.check()}catch(e:MaskEpochGuard12.Changed){throw stale12(e)}
    }
    internal suspend fun resolve(context:Context,io:FinishIo,photo:StudioPhoto,snapshot:FinishRecipe,
        warn:(String)->Unit,requireRaw47:Boolean=false,onResolved:((MaskEpochGuard12.Lease)->Unit)?=null):FinishRecipe {
        val commands=snapshot.automaticMasks.filter { it.parameters.affectsPixels }
        val base=snapshot.photoLocal.copy(masks=snapshot.photoLocal.masks.filterNot { it.kind.requiresRaster||it.kind==LocalMaskKind.BRUSH },
            repairs=emptyList())
        if(commands.isEmpty())return resolved178(snapshot,base)
        fun mode(kind:LocalMaskKind)=when(kind) {
            LocalMaskKind.PERSON -> LocalSemanticSelection.Mode.PERSON
            LocalMaskKind.SKY -> LocalSemanticSelection.Mode.SKY
            else -> null
        }
        fun unavailable(label:String,cause:Throwable?=null):Nothing =
            throw Failed("自动出片暂停：$label 模型缺失、已停用或校验失败。原片已保留；请在 AI 模型管理安装或启用后重试。",cause)
        val used=commands.map{mode(it.parameters.kind)?.model?:MaskModel.SUBJECT}.distinct()
        val modelLease=try{MaskModels.lease12(*used.toTypedArray())}
            catch(e:MaskEpochGuard12.Changed){unavailable(MaskModel.entries[e.slot].label,e)}
        fun requireSameModels() {
            try{modelLease.check()}catch(e:MaskEpochGuard12.Changed){unavailable(MaskModel.entries[e.slot].label,e)}
        }
        // Preflight before decoding, GPU lease, or MediaStore reservation.
        for(command in commands) {
            currentCoroutineContext().ensureActive()
            val m=command.parameters
            val mode=mode(m.kind)
            val model=mode?.model?:MaskModel.SUBJECT
            val tag=if(mode==null)"u2netp."+SubjectSelection.modelSha else mode.id+"."+mode.hash
            if(m.modelTag!=null&&m.modelTag!=tag)
                throw Failed("自动出片暂停：${model.label} 模型版本和此配方不匹配，原片已保留。")
            try{MaskModels.verifiedSelectedFile(context,model)}
            catch(e:CancellationException){throw e}
            catch(e:Exception){unavailable(model.label,e)}
        }
        val render=snapshot.copy(photoLocal=base)
        val seed=try {
            io.previewSource(photo.uri,photo.name,render.copy(photoCrop=PhotoCrop(), layout=LayoutLayer(),
                marks=MarksLayer(),export=render.export.copy(sizeMode=SizeMode.SOCIAL)))
        }catch(e:CancellationException){throw e}
        catch(e:Exception){throw Failed("自动出片暂停：无法读取原片进行自动蒙版，原片已保留。",e)}
        val original=seed.bitmap
        if(requireRaw47&&seed.rawPreview==null){
            original.recycle()
            throw Failed("无法用原始 RAW 显影生成蒙版，未使用机内预览")
        }
        var rectified:Bitmap=original
        val resolved=ArrayList<LocalMask>()
        var subject:LocalRaster?=null
        var triedSubject=false
        fun skip(reason:String){warn("自动蒙版已跳过："+reason);Log.i("NLinkAutoMask","skip="+reason)}
        try {
            rectified=io.corrected(original,seed,render)
            for(command in commands){
                currentCoroutineContext().ensureActive()
                val m=command.parameters
                if(resolved.size+base.masks.size>=12){skip("已达到局部蒙版上限");break}
                try {
                    val mode=mode(m.kind)
                    val model=mode?.model?:MaskModel.SUBJECT
                    val tag=if(mode==null)"u2netp."+SubjectSelection.modelSha else mode.id+"."+mode.hash
                    // A model can be deleted after preflight. Never publish a silently incomplete effect.
                    try{MaskModels.verifiedSelectedFile(context,model)}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){unavailable(model.label,e)}
                    fun owned()=requireNotNull(rectified.copy(Bitmap.Config.ARGB_8888,false))
                    val mask=if(mode!=null)LocalSemanticSelection.detectOwned(context,mode,owned()).raster else {
                        if(!triedSubject){subject=SubjectSelection.detectOwned(context,owned());triedSubject=true}
                        if(m.kind==LocalMaskKind.BACKGROUND)LocalRaster.background(subject) else subject
                    }
                    requireSameModels()
                    if(mask==null){skip(m.kind.name+" 无可信区域");continue}
                    resolved.add(m.copy(raster=mask,modelTag=tag))
                    Log.i("NLinkAutoMask","resolved="+m.kind.name+" mask="+mask.w+"x"+mask.h)
                }catch(e:CancellationException){throw e}
                 catch(e:MaskEpochGuard12.Changed){unavailable(MaskModel.entries[e.slot].label,e)}
                 catch(e:Failed){throw e}
                 catch(e:LinkageError){throw Failed("自动出片暂停：此设备的 AI 运行库不可用，原片已保留。",e)}
                 catch(e:OutOfMemoryError){throw Failed("自动出片暂停：自动蒙版超出本机内存预算，原片已保留。",e)}
                 catch(e:Exception){throw Failed("自动出片暂停：自动蒙版推理失败，原片已保留。",e)}
            }
        }catch(e:CancellationException){throw e}
         catch(e:Failed){throw e}
         catch(e:Exception){throw Failed("自动出片暂停：蒙版坐标预处理失败，原片已保留。",e)}
        finally {if(rectified!==original)rectified.recycle();original.recycle()}
        requireSameModels()
        onResolved?.invoke(modelLease)
        return resolved178(render,base.copy(masks=base.masks+resolved))
    }
}
