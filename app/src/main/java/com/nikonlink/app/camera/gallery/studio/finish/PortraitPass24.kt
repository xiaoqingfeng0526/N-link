package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine

/** Frame and selection are checked before narrowing any strip. A different step can
 * target a different face, so the bounds must be the union, never the first step. */
internal class PortraitPass24(
    val prepared:PreparedPortrait,val layer:PortraitLayer,val selection:Selection,val faces:List<Face>,val filtered208:Boolean=false
) {
    companion object {
        fun plan(frame:FrameKey,fields:List<PreparedPortrait>,layer:PortraitLayer):List<PortraitPass24>{
            val steps=layer.steps
            require(steps.size==fields.size){"不完整的人像分析，需重新处理"}
            (fields.lastOrNull() as? BodyStep46)?.requireTargets(steps.map { Selection(it.target,it.selected) })
            return fields.mapIndexed { i,p->
                val step=steps[i]
                require(frame==p.frame&&step.selects(p.algorithm)&&p.algorithm.minimumHaloPx==0){"人像模型或照片已变化"}
                val selection=Selection(step.target,step.selected)
                val faces=when(step.target){
                    Target.ALL_RELIABLE->p.faces
                    Target.MAIN_FACE->listOfNotNull(p.faces.maxByOrNull{it.bounds.width.toLong()*it.bounds.height})
                    Target.SELECTED_THIS_IMAGE->{
                        require(step.selectedSource==frame.sourceSha256){"人脸选择属于另一张照片"}
                        step.checkFaces183(frame.sourceSha256,p.faces)
                        p.faces.filter{it.id in step.selected}.also{
                            require(it.size==step.selected.size){"可用人脸已变化，请重新选择"}
                        }
                    }
                }
                // Validate selection and persisted identity on the complete catalogue first.
                val blocked=PixelMasterEngine.blocked208(p,step.minFacePercent)
                val allowed=if(blocked.isEmpty())faces else faces.filterNot{it.id in blocked}
                if(allowed.size==faces.size) PortraitPass24(p,step,selection,faces)
                else PortraitPass24(p,step,Selection(Target.SELECTED_THIS_IMAGE,allowed.map{it.id}),allowed,true)
            }
        }

        /** One read, an alternating pair of writable RGB buffers and one write-back.
         * Each stage receives the preceding rounded RGB8 result. The immutable sparse
         * deltas were all inferred from the same neutral frame. No network in this loop. */
        fun render(frame:FrameKey,rect:RectPx,input:Rgb8,passes:List<PortraitPass24>,
                   cancel:CancelSignal,failed:(Outcome)->Nothing):Rgb8 {
            var current=input
            var free:Rgb8?=null
            for(p in passes){
                if(cancel.isCanceled())failed(Outcome.CANCELED)
                if(p.filtered208 && p.faces.isEmpty())continue
                val dest=free?:Rgb8(ByteArray(input.data.size),input.width,input.height,input.rowStride,input.offset)
                val request=RenderRequest(frame,MappedRgb8(current,rect),rect,dest,p.layer.strength,p.selection,cancel)
                val result=if(!p.layer.personBound282)p.prepared.render(request) else {
                    // The minimum-size filter may remove faces but must never shift strengths by ordinal.
                    val weights=FloatArray(16)
                    p.layer.selected.forEachIndexed { index,id->weights[id]=p.layer.faceStrengths282[index] }
                    PixelMasterEngine.renderPeople282(p.prepared,request,weights)
                }
                // Timed render never opts in. Only re-rendered prepared fields are audited.
                if(com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14){
                    val audit=ExportPerf.current()
                    if(audit!=null && audit.value("observe110")==1L){
                        val label="step110"+p.layer.algorithm
                        if(result.outcome==Outcome.READY){
                            var changes=0L
                            val a=current.data;val b=dest.data
                            for(y in 0 until current.height){
                                var j=current.offset+y*current.rowStride
                                var k=dest.offset+y*dest.rowStride
                                repeat(current.width){
                                    if(a[j]!=b[k] || a[j+1]!=b[k+1] || a[j+2]!=b[k+2])changes++
                                    j+=3;k+=3
                                }
                            }
                            audit.count(label+"Ready",1);audit.count(label+"Changes",changes)
                        }else if(result.outcome==Outcome.BYPASS)audit.count(label+"Bypass",1)
                    }
                }
                when(result.outcome){
                    Outcome.BYPASS -> free=dest
                    Outcome.READY -> {
                        free=current.takeUnless{it===input}
                        current=dest
                    }
                    else -> failed(result.outcome)
                }
            }
            if(cancel.isCanceled())failed(Outcome.CANCELED)
            return current
        }
    }
}
