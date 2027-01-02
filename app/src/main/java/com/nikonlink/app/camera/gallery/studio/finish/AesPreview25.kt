package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.nikonlink.app.BuildConfig
import com.nikonlink.portrait.pixelmaster.StackRows37

/** Device-scoped preview experiment only. No preview object crosses an editor worker.
 * Exact renders redo source verification and lookup as before. While moving ONLY
 * portrait intensities on this input, hold the previous settled Aes parameters.
 * Draft colours are never published to the exact bitmap or prediction cache. */
internal object AesPreview25 {
    fun enabled(c:Context)=BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 &&
        c.packageName=="com.nikonlink.app.p12raw42051" && Build.MODEL=="TB324ZC" &&
        Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true)

    data class Key(val recipe:FinishRecipe,val epoch:Long,val generation:Int)
    data class Anchor(val key:Key,val prediction:AesCoefficients,val sparse:SparseAes25?,val fullGen:Int?,
                      val scratch37:StackRows37?=null)
    fun plain(r:FinishRecipe)=r.color.copy(aes=null,portrait=null)==ColorLayer()
    fun key(input:FinishIo.Decoded,r:FinishRecipe,epoch:Long):Key? {
        val p=r.color.portrait?.takeIf{it.active&&!it.nativeTexture}?:return null
        if(r.color.aes?.isFormer==true||r.color.aes?.active!=true||r.color.skinGuard?.active==true||r.color.staticBase!=null||r.export.ultraHdr||
            input.rawPreview!=null||input.rawDeveloped||input.editorOffline||input.sourceUri==null||
            !r.photoCrop.isIdentity||!r.photoLocal.neutral||r.automaticMasks.isNotEmpty()||
            r.color.finishing!=DevelopFinish()||r.layout!=LayoutLayer()||r.marks!=MarksLayer())return null
        val f=input.photo.filename
        if(!f.endsWith(".jpg",true)&&!f.endsWith(".jpeg",true))return null
        val b=input.bitmap
        if(b.config!=Bitmap.Config.ARGB_8888||b.colorSpace?.isSrgb!=true||
            (Build.VERSION.SDK_INT>=34&&b.hasGainmap())||b.width.toLong()*b.height>1_500_000L)return null
        return Key(r.copy(color=r.color.copy(portrait=p.analysisKey())),epoch,b.generationId)
    }

    // Fields are written only by this worker, after the GPU owner has returned.
    class Measure(val draft:Boolean) {
        var prepareNs=0L
        var sparseCells=-1
        var gpuNs=0L
        var cpuNs=0L
        var gpuCells=0L
        var cpuCells=0L
        var rows37=0
        var readRows37=-1
        fun report()=(if(draft)"held" else "exact")+",prepareUs="+prepareNs/1000+
            ",sparseCells="+sparseCells+",gpuUs="+gpuNs/1000+",gpuCells="+gpuCells+",cpuUs="+cpuNs/1000+",cpuCells="+cpuCells+
            ",readRows37="+readRows37+",rows37="+rows37
    }
}
