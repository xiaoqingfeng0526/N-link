package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.portrait.api.Target
import org.nlink.portrait.Blemish231
import java.io.File
import java.io.InputStream

/** Call only on explicit version selection. Import never edits a stored recipe. */
internal object PortraitBlemish231 {
    fun choose(current:PortraitLayer?,id:String):PortraitLayer {
        require(Blemish231.supports(id))
        val catalog=PortraitHost.algorithms
        require(current?.incompatible199(catalog)==null){"请先检查现有人像配方版本"}
        val next=catalog.single{it.id==id}
        val steps=current?.steps.orEmpty()
        val old=steps.singleOrNull{Blemish231.supports(it.algorithm)}
        val replacement=old?.copy(algorithm=id,revision=next.revision,models=next.modelPackSha256,
            strength=old.strength.takeIf{it>0f}?:1f)
            ?:PortraitLayer(id,next.revision,next.modelPackSha256,1f,Target.MAIN_FACE)
        return requireNotNull(PortraitLayer.combine(steps+replacement))
    }

    /** Caller owns the input and dispatches the I/O off the UI thread. */
    fun install(context:Context,filename:String,input:InputStream,checkActive:()->Unit,progress:(Long)->Unit={}) {
        require(filename==Blemish231.ID+".onnx")
        val epoch=PortraitHost.modelGeneration.value
        val dst=File(File(context.noBackupFilesDir,"portrait-models-v01"),filename)
        VerifiedModelFile.install(dst,Blemish231.BYTES.toLong(),Blemish231.SHA,input,checkActive,progress,
            commit={activate->PortraitHost.withModelMutation12 {
                check(PortraitHost.modelGeneration.value==epoch){"模型已更改，请重试"}
                checkActive()
                activate()
                PortraitHost.modelFilesChanged()
            }})
    }
}
