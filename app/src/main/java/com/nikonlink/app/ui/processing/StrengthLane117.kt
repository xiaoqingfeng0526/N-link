package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.camera.gallery.studio.finish.PortraitLive109
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlin.coroutines.CoroutineContext

/**
 * A single editor source / single render owner. Only the main thread writes these values.
 * The consumer may only observe the immutable pair, never mutable state from the GL worker.
 * The first event and every non-strength change still need a committed composition.
 */
internal class StrengthLane117<T:Any>(val commit:Boolean, private val inline120:Boolean=true) {
    // Allow only a validated strength update to resume an idle collector in this input turn.
    // Do not run Compose effects, surface lifecycle, GL completions or cancellation inline.
    // When the collector is busy the one StateFlow slot still contains the newest value.
    @Volatile private var writer120:Thread?=null
    // Instrument the actual delivery, independently of the requested mode or scheduler time.
    val mode121:String get()=when{!commit->"M";inline120->"D";else->"Q"}
    fun deliveredInline121(r:EditorPreviewRequest):Boolean =
        inline120 && writer120===Thread.currentThread() && mailbox.value.first===r
    fun dispatcher120(main:MainCoroutineDispatcher=Dispatchers.Main):CoroutineDispatcher {
        if(!inline120)return main
        return object:CoroutineDispatcher(){
            override fun isDispatchNeeded(context:CoroutineContext):Boolean =
                writer120!==Thread.currentThread() || main.immediate.isDispatchNeeded(context)
            override fun dispatch(context:CoroutineContext,block:Runnable)=main.dispatch(context,block)
        }
    }
    val mailbox=MutableStateFlow<Pair<EditorPreviewRequest?,T?>>(null to null)
    private var early:EditorPreviewRequest?=null
    private var retired=false
    fun publish(r:EditorPreviewRequest?,target:T?){
        if(retired)return
        if(r!=early || target!==mailbox.value.second)early=null
        mailbox.value=r to target
    }
    fun offer(prior:EditorPreviewRequest, next:FinishRecipe, clock:Long, epoch:Long, target:T,
              install:(EditorPreviewRequest)->Unit):Boolean {
        if(retired||clock<=prior.clock||!prior.dragging||!prior.fit||prior.epoch!=epoch||
            prior!=mailbox.value.first||target!==mailbox.value.second||prior.recipe==next||
            !PortraitLive109.equalExceptStrength(prior.recipe,next))return false
        val r=prior.copy(recipe=next,clock=clock)
        early=r
        install(r) // StateFlow must never run a collector before the UI owner knows the matching recipe.
        if(inline120){
            val outer=writer120
            writer120=Thread.currentThread()
            try{mailbox.value=r to target}finally{writer120=outer}
        }else mailbox.value=r to target
        return true
    }
    fun acknowledge(next:FinishRecipe,epoch:Long,target:T?):EditorPreviewRequest?=
        early?.takeIf{ !retired&&target!=null&&target===mailbox.value.second&&
            it.epoch==epoch&&it.recipe==next&&mailbox.value.first==it }
    fun close(){
        retired=true;early=null
        mailbox.value=null to null
    }
}
