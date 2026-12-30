package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.app.BuildConfig

/** Opt-in only on the isolated lab package. The export path never reads these preview switches. */
internal object RapidPreviewLab {
    // Test-process only. Ordinary builds and sessions retain the original queue.
    @Volatile internal var directDispatch15=false
    @Volatile internal var stageObserver15:((String,Long,Long)->Unit)?=null
    @Volatile var p4SwapIntervalExperiment:Boolean=false
    @Volatile internal var review04ExactGuide=false
    internal inline fun <T> measure(label:String,block:()->T):T {
        if(!profiling)return block()
        val started=System.nanoTime()
        try{return block()}finally{record(label,System.nanoTime()-started)}
    }
    const val KEY="rapid_preview_draft"
    fun available(context:Context)=BuildConfig.NLINK_GPU_CANDIDATE&&context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")
    fun prefs(context:Context)=context.getSharedPreferences("nlink_rapid_lab",Context.MODE_PRIVATE)
    fun enabled(context:Context)=available(context)&&prefs(context).getBoolean(KEY,false)

    data class Frame(val kind:String,val origin:String,val route:String,val width:Int,val height:Int,val eventNs:Long,val nowNs:Long,
        val observedRecipe:FinishRecipe?=null)
    data class Edits(val kind:String,val origin:String?,val value:()->FinishRecipe,
        val change:(FinishRecipe,String?)->Unit,val drag:(Boolean)->Unit)
    /** The companion drives callbacks used by the real slider UI, never a second render graph. */
    @Volatile var edits:Edits?=null
    @Volatile var eventNs=0L
    @Volatile var probe:((Frame)->Unit)?=null
    // Enabled only by the companion in the isolated APK. No private image identifier in logs.
    @Volatile var profiling=false
    @Volatile var legacyHdrProfile=false
    @Volatile var legacyDecodedKeyProfile=false
    @Volatile var fenceProfile=false
    @Volatile var p3ResidentGuide=true
    private val counts=java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.ConcurrentLinkedQueue<Long>>()
    fun record(name:String,elapsed:Long) {
        if(profiling&&elapsed>=0)counts.computeIfAbsent(name){java.util.concurrent.ConcurrentLinkedQueue()}.add(elapsed)
    }
    fun takeProfile():String {
        val values=counts.toSortedMap().map { (k,v)->
            val a=v.toList().sorted()
            v.clear()
            val p=(kotlin.math.ceil(a.size*.95).toInt()-1).coerceAtLeast(0)
            "$k:n=${a.size},p95ms=${(a.getOrNull(p)?:0)/1e6},maxMs=${(a.lastOrNull()?:0)/1e6},totalMs=${a.sum()/1e6}"
        }
        return values.joinToString("|")
    }
}
