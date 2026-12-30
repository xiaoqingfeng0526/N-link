package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect

/** Called only in the UI scope. Do not turn a drag into an unbounded render queue.
 * A superseding operation (including null, the GPU hand-off) interrupts and joins
 * the old render before using its worker. Same-gesture changes may replace only
 * the waiting slot. Child completion and slot replacement share the main thread. */
internal suspend fun <T:Any> Flow<T?>.collectDrag249(
    merge:(T,T)->Boolean, block:suspend (T)->Unit
) = coroutineScope {
    var job:Job?=null
    var painting:T?=null
    var queued:T?=null
    collect { item ->
        val active=painting
        if(item!=null && active!=null && merge(active,item) &&
            (queued?.let { merge(it,item) }!=false)){
            queued=item
        }else{
            queued=null
            job?.cancelAndJoin()
            ensureActive()
            job=if(item==null)null else launch(start=CoroutineStart.UNDISPATCHED){
                try{
                    var next:T?=item
                    while(next!=null){
                        ensureActive()
                        val current=next
                        painting=current
                        block(current)
                        next=queued
                        queued=null
                    }
                }finally{
                    painting=null
                    queued=null
                }
            }
        }
    }
}

/** 0 disallows a provisional frame. A single gesture can change exposure or
 * exactly one portrait strength. A changed target, mix, crop or source is a barrier. */
private fun axis249(a:FinishRecipe,b:FinishRecipe):Int {
    val c=a.color
    if(a.export.ultraHdr || c.rawDevelop!=RawDevelopMode.LINEAR || c.reshape!=null ||
        c.skinGuard?.active==true || c.aes?.active==true || c.staticBase?.active==true ||
        c.source!=ColorSource.NONE || !a.photoLocal.neutral || a.automaticMasks.isNotEmpty())return 0
    val ev=b.color.adjust.basic.exposure
    if(ev!=c.adjust.basic.exposure){
        if(!ev.isFinite() || ev !in -5f..5f)return 0
        return if(a.copy(color=c.copy(adjust=c.adjust.copy(basic=c.adjust.basic.copy(exposure=ev))))==b)1 else 0
    }
    val before=c.portrait?.takeIf { it.active }?:return 0
    val after=b.color.portrait?.takeIf { it.active }?:return 0
    if(a.copy(color=c.copy(portrait=after))!=b || before.analysisKey()!=after.analysisKey())return 0
    val left=before.steps
    val right=after.steps
    if(left.size!=right.size)return 0
    var changed=0
    for(i in left.indices)if(left[i].strength!=right[i].strength){
        if(changed!=0)return 0
        changed=i+2
    }
    return changed
}

internal fun EditorPreviewRequest.mergeRaw249(next:EditorPreviewRequest):Boolean =
    dragging && fit && next.dragging && next.fit && next.epoch==epoch && next.clock>clock &&
        axis249(recipe,next.recipe)!=0

/** Keep the exact 162 ownership check separate. These pixels are display-only,
 * never a settled result, a handoff to export, or the source of a detail tile. */
internal fun StudioImage.interimRaw249(owner:FinishIo.Decoded,frame:EditorPreviewRequest,
                                      result:Bitmap):Boolean {
    val wanted=previewRequest?:return false
    if(input!==owner || !dragging || previewEpoch!=frame.epoch || recipe!=wanted.recipe ||
        !frame.mergeRaw249(wanted) || liveVisible || livePrimed)return false
    output=result
    cpuOutputRecipe=frame.recipe
    settledColorRequest=null
    return true
}
