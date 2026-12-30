package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** A single, already decoded SDR draft. Its lifetime never exceeds the open
 * RAW snapshot. The layer that owns the snapshot must verify file bytes again
 * before handing the draft to a new analysis. No model state is retained. */
internal class RawNeutral123 private constructor(
    private var image:Bitmap?, private val pixelsGeneration:Int,
    private val key:Key
):AutoCloseable {
    data class Key(val sha:String,val w:Int,val h:Int,val orientation:Int,val epoch:Long,val layer:PortraitLayer)

    companion object {
        internal const val MAX_BYTES=1280*1280*4L

        private fun valid(b:Bitmap,g:Int)= !b.isRecycled && b.generationId==g &&
            b.width in 1..1280 && b.height in 1..1280 && !b.hasAlpha() &&
            b.config==Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb==true &&
            b.allocationByteCount.toLong() in 1..MAX_BYTES

        // Ownership moves only on success. The caller must establish exclusive
        // provenance from the LINEAR neutral decode and reject aliases.
        fun retain(b:Bitmap, generation:Int, key:Key, admit:(Long)->Boolean):RawNeutral123? {
            if(!valid(b,generation)||!admit(b.allocationByteCount.toLong()))return null
            return RawNeutral123(b,generation,key)
        }
    }

    @Synchronized fun <T:Any> useOnce(expected:Key, verify:()->Unit, consume:(Bitmap)->T):T? {
        val b=image?:return null
        image=null
        try {
            check(expected.sha==key.sha && expected.epoch==key.epoch && expected.layer==key.layer){
                "人像来源或模型已变化，请重试。"
            }
            if(expected!=key || !valid(b,pixelsGeneration))return null
            verify()
            if(!valid(b,pixelsGeneration))return null
            return consume(b)
        }finally{ if(!b.isRecycled)b.recycle() }
    }

    @Synchronized override fun close(){
        val b=image?:return
        image=null
        if(!b.isRecycled)b.recycle()
    }
}
