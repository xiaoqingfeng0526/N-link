package com.nikonlink.app.camera.gallery.studio.finish

/** Private render-thread handle; no old band or per-stage result can be published. */
internal const val ALPHA_WINDOW_BUDGET=16L shl 20
internal object LocalBandGpu {
    const val OPT_IN="live_local_gpu_separate"
    const val REVIEW_EXACT_45_JPEG="review04_exact45jpeg_cpu"
    fun reviewExact45Jpeg(context:android.content.Context)=RapidPreviewLab.available(context)&&
        RapidPreviewLab.prefs(context).getBoolean(REVIEW_EXACT_45_JPEG,false)
    fun enabled(context:android.content.Context):Boolean {
        if(!RapidPreviewLab.available(context))return com.nikonlink.app.BuildConfig.NLINK_GPU_LOCAL_QUALIFIED
        val p=RapidPreviewLab.prefs(context)
        return if(p.contains(OPT_IN))p.getBoolean(OPT_IN,false)
        else com.nikonlink.app.BuildConfig.NLINK_GPU_LOCAL_QUALIFIED&&!p.getBoolean("rapid_bounded_local",false)
    }
    fun cpuCandidate(context:android.content.Context)=RapidPreviewLab.available(context)&&
        (com.nikonlink.app.BuildConfig.NLINK_GPU_LOCAL_QUALIFIED||
            RapidPreviewLab.prefs(context).getBoolean("rapid_bounded_local",false))
    external fun open(w:Int,h:Int,stages:FloatArray,inject:Boolean):Long
    external fun begin(handle:Long,pixels:IntArray):Boolean
    external fun stage(handle:Long,i:Int,alpha:FloatArray?,absoluteTop:Int,start:Int,end:Int,top:Int,bottom:Int,halo:Int,texture:Float,sharp:Float):Boolean
    external fun end(handle:Long,y:Int,rows:Int,out:IntArray):Boolean
    external fun close(handle:Long,metrics:LongArray)
    fun stop(handle:Long,trace:ExportPerf.Trace?) {
        if(handle==0L)return
        val m=LongArray(12)
        close(handle,m)
        arrayOf("localGpuInit","localGpuInput","localGpuMaskTransfer","localGpuToneSubmit","localGpuTextureSubmit",
            "localGpuSharpenSubmit","localGpuBlendSubmit","localGpuFence","localGpuRead").forEachIndexed { i,k->trace?.time(k,m[i]) }
        arrayOf("localGpuOrderedStages","localGpuTexturePixels","localGpuSharpenPixels").forEachIndexed { i,k->trace?.count(k,m[9+i]) }
    }
}
