package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.nlink.portrait.Htp14

/** Model IDs only. The compiler never receives a Uri, bitmap, image tensor or face. */
internal object PortraitDaily249 {
    private val supported=setOf("textured","neutral_gray","face_skin_unify","wrinkles_v2","body_skin_unify","blemish_multihead")
    internal fun ids(recipe:FinishRecipe?):List<String>{
        if(recipe==null || recipe.export.ultraHdr || recipe.color.reshape!=null)return emptyList()
        val p=recipe.color.portrait?.takeIf{it.active} ?: return emptyList()
        return p.steps.filter{it.active && it.algorithm in supported}.map{it.algorithm}.distinct()
    }
    internal fun eligible(name:String,recipe:FinishRecipe)=
        name.endsWith(".nef",true) && ids(recipe).isNotEmpty()

    fun safe():Boolean {
        val p=ExportPressure.packetPressure76()
        val heap=RenderMemory.remainingHeap()
        val overlap=ExportPressure.allowRawOverlap101()
        val result=p.status==QueuedMonitorPressure.PASSIVE && PortraitHost.fits125(heap,p,overlap)
        if(!result)android.util.Log.i("NLinkHTP251","state=policy status="+p.status+
            " availableB="+p.available+" heldB="+p.held+" heapB="+heap+
            " backlog="+p.backlog+" slots="+p.slots+" thermal="+p.thermal+
            " low="+(if(p.low)1 else 0)+" overlap="+(if(overlap)1 else 0)+" eligible=0")
        return result
    }

    // Never speculate from a saved but disabled auto recipe. An explicit manual
    // export still performs its own admission against its actual recipe.
    internal fun wanted253(enabled:Boolean,current:FinishRecipe,auto:AutoStudio,last:List<String>):List<String> = when {
        !enabled || !auto.enabled || auto.unresolvedSource197 || auto.output.ultraHdr -> emptyList()
        auto.source==StudioSource.PREVIOUS -> last
        else -> ids(auto.recipe(current,null))
    }

    fun watch(scope:CoroutineScope,context:Context,current:StateFlow<FinishRecipe>,
              auto:StateFlow<AutoStudio>,previous:StateFlow<List<String>>) {
        val app=context.applicationContext
        scope.launch(Dispatchers.IO) {
            val generation=PortraitHost.modelGeneration
            var requested=false
            combine(current,auto,previous,generation,NpuPolicy253.revision){r,a,last,epoch,rev->
                val ids=wanted253(NpuPolicy253.auto(app),r,a,last)
                Triple(ids,epoch,rev)
            }.distinctUntilChanged().collectLatest{(models,epoch,rev)->
                if(models.isEmpty() || !NpuPolicy253.allowed(app)){
                    if(requested)Htp14.releaseIdle253()
                    requested=false
                    return@collectLatest
                }
                requested=true
                delay(600)
                val owner=currentCoroutineContext().job
                for(pause in longArrayOf(0,3000,12000,32000)){
                    delay(pause)
                    if(!owner.isActive || generation.value!=epoch || rev!=NpuPolicy253.revision.value)return@collectLatest
                    val result=Htp14.prewarm249(app,models.toTypedArray()){
                        owner.isActive && generation.value==epoch && rev==NpuPolicy253.revision.value && safe()
                    }
                    if(result!="deferred")return@collectLatest
                }
            }
        }
    }
}
