package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CancellationException

/** One controller per open photo. The owner is an opaque token for a single
 * immutable decoder/worker, never its Bitmap, model, Activity or Session.
 * Epoch + analysisKey include every selected step and source-bound face id.
 * Exact strengths, downstream looks and Aes prediction are not PixelMaster inputs. */
internal class PortraitGate202(private val epoch:()->Long={PortraitHost.modelGeneration.value}) {
    class Pending:Exception("人像设置已变更，请点击重新计算")
    class Stale:CancellationException("人像请求已更新")
    private val wait=MutableStateFlow(false)
    private val ok=MutableStateFlow(true)
    val pending:StateFlow<Boolean> get()=wait
    val ready:StateFlow<Boolean> get()=ok
    private data class Key(val steps:PortraitLayer,val epoch:Long)
    private fun key(r:FinishRecipe)=r.color.portrait?.takeIf{it.active}?.let{Key(it.analysisKey(),epoch())}
    private var owner:Any?=null
    // Admission count for this controller, not a model or successful render count.
    @Volatile internal var approvedCount202=0L
        private set
    private var painted=false
    private var seen=false
    private var latest:Key?=null
    private var done:Key?=null
    private var used=false
    private var next=0L
    private var version=0L
    private var armed=false
    private var running:Turn?=null

    private var subsets256=false
    private fun covered(k:Key?)=k!=null && done?.let{
        it==k || subsets256 && it.epoch==k.epoch && it.steps.covers256(k.steps)
    }==true

    private fun notifyState(){
        val cached=covered(latest)
        ok.value=latest==null || (cached && painted)
        wait.value=latest!=null && !cached && used && !armed && running==null
    }
    @Synchronized fun observe(recipe:FinishRecipe,restore:Boolean=false){
        val latestKey=key(recipe)
        if(!seen||latest!=latestKey){
            if(seen || restore || latestKey==null)used=true
            painted=false;seen=true;latest=latestKey
            version++;armed=false;running=null
            notifyState()
        }
    }
    @Synchronized fun ready(recipe:FinishRecipe):Boolean {
        val k=key(recipe)?:return true
        return seen && painted && latest==k && covered(k) && owner!=null
    }
    /** Read only. Do not invalidate a ready frame on same-frame edit/undo.
     * Only a committed, new analysis is relevant. A strength change, a rating
     * or going back to the worker's last completed field needs no new hold. */
    @Synchronized internal fun needsHold203(previous:FinishRecipe,next:FinishRecipe):Boolean {
        if(previous.color.portrait==next.color.portrait)return false
        val k=key(next)?:return false
        return k!=key(previous) && !covered(k)
    }
    @Synchronized fun request(recipe:FinishRecipe):Long {
        if(!seen)observe(recipe)
        if(latest!=key(recipe)||!wait.value)return 0L
        armed=true;notifyState()
        return ++next
    }
    @Synchronized fun reset(){
        version++;owner=null;painted=false;seen=false;done=null;latest=null
        armed=false;used=false;running=null
        notifyState()
    }
    @Synchronized internal fun attach(token:Any){
        if(owner===token)return
        if(owner!=null)armed=false
        version++;owner=token;done=null;running=null
        notifyState()
    }
    @Synchronized internal fun detach(token:Any){
        if(owner!==token)return
        version++;owner=null;done=null;running=null;armed=false
        notifyState()
    }

    /** No background inference is scheduled here. The sole consumer is the
     * existing serialized editor render. A stale worker cannot release a later turn. */
    internal inner class Turn(private val v:Long,private val fast:Boolean){
        private var allowed=false
        private var entered=false
        fun enterAnalysis(){
            synchronized(this@PortraitGate202){
                requireAnalysis()
                if(entered)throw Pending()
                entered=true
            }
        }
        fun check(){
            synchronized(this@PortraitGate202){
                if(v!=version || latest?.let{it.epoch!=epoch()}==true)throw Stale()
            }
        }
        fun requireAnalysis(){
            synchronized(this@PortraitGate202){
                check()
                if(allowed)return
                if(latest==null)throw Stale()
                if(running!=null)throw Pending()
                if(used && (!armed || fast)){
                    if(covered(latest))done=null
                    notifyState()
                    throw Pending()
                }
                done=null
                used=true;armed=false;allowed=true;running=this;approvedCount202++
                notifyState()
            }
        }
        fun finish(resident:Boolean,subsets:Boolean=false){
            synchronized(this@PortraitGate202){
                check()
                if(running!=null && running!==this)throw Stale()
                if(latest!=null){
                    if(!resident)throw Stale()
                    // Keep the complete resident set across a zeroed slider.
                    if(!covered(latest))done=latest
                    subsets256=subsets
                    painted=true
                }else if(!resident)done=null
                running=null;armed=false;notifyState()
            }
        }
        fun failed(){
            synchronized(this@PortraitGate202){
                if(running===this){running=null;done=null;notifyState()}
            }
        }
    }
    @Synchronized internal fun begin(token:Any,r:FinishRecipe,dragging:Boolean,reusable:Boolean):Turn{
        if(owner!==token)throw Stale()
        if(!seen)observe(r)
        if(latest!=key(r))throw Stale()
        val t=Turn(version,dragging)
        // A partial field left by a cancelled/failed turn is not an approval.
        if(latest!=null && (!reusable || !covered(latest)))t.requireAnalysis()
        return t
    }
}
