package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException

/** Local opt-in only. A scope is synchronous, from before Aes analysis through
 * the final portrait field. It never owns media, source files or retry policy. */
internal object PortraitRoute190 {
    fun eligible(name:String,recipe:FinishRecipe):Boolean {
        if(!name.endsWith(".nef",true) || recipe.export.ultraHdr || recipe.color.reshape!=null)return false
        val p=recipe.color.portrait?:return false
        return p.active && p.steps.any{it.active &&
            (it.algorithm=="textured" || it.algorithm=="neutral_gray" || it.algorithm=="face_skin_unify")}
    }

    // Independent opt-in for the four-input / six-output private Preview probe.
    fun blemish216(name:String,recipe:FinishRecipe):Boolean {
        if(!name.endsWith(".nef",true) || recipe.export.ultraHdr || recipe.color.reshape!=null)return false
        val p=recipe.color.portrait?:return false
        return p.active && p.steps.any{it.active && it.algorithm=="blemish_multihead"}
    }

    // Only AesStudent's process-local precursor key. Never change recipes, export
    // receipts, source SHA, model epochs or persistent cache versions.
    fun revision(strict:Boolean)=if(strict)2 else 1
    private const val FAILURE="人像加速失败，照片未发布。请在设置中关闭「自动使用 NPU 加速人像」后重试。"
    fun requireHealthy(active:Boolean,failed:Boolean) {
        check(active && !failed){FAILURE}
    }

    fun run(checkpoint:()->Unit,enter:()->Closeable,active:()->Boolean,failed:()->Boolean,
            render:()->File):File {
        checkpoint()
        check(!active()){FAILURE}
        var staged:File?=null
        var accepted=false
        try {
            enter().use {
                requireHealthy(active(),failed())
                try {
                    staged=render()
                    checkpoint()
                    requireHealthy(active(),failed())
                }catch(cancel:CancellationException){throw cancel}
                 catch(stop:InterruptedException){throw stop}
                 catch(link:LinkageError){
                    checkpoint()
                    if(failed())throw IllegalStateException(FAILURE,link)
                    throw link
                }
                 catch(problem:Exception){
                    // An ORT error can be wrapped as Preparation(FAILED) by the engine.
                    // Check the Java failure bit while the owner still exists.
                    checkpoint()
                    if(failed())throw IllegalStateException(FAILURE,problem)
                    throw problem
                }
            }
            check(!active()){FAILURE}
            val ready=checkNotNull(staged)
            accepted=true
            return ready
        }finally{
            // Only a newly returned private staging file can be here. Inner
            // unwind already owns all preceding failures and abandoned strips.
            if(!accepted)staged?.delete()
        }
    }
}
