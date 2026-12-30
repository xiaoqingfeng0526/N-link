package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nikonlink.app.BuildConfig
import org.nlink.portrait.YuNet185

/** One private hand-off per FinishIo. No Bitmap, input, provider, model or Activity in this slot.
 * A synchronous deadline check is required even while the app looper is asleep. */
internal class Pickup198 {
    data class Proof(val source:String,val sha:String,val recipe:String,val epoch:Long,val detector:String)
    companion object {
        internal const val TTL=15_000L
        internal const val LIMIT=8L shl 20
        internal fun proof(c:Context,source:String,sha:String,r:FinishRecipe,epoch:Long):Proof? {
            if(BuildConfig.BUILD_TYPE!="preview" || BuildConfig.NLINK_HTP14 || BuildConfig.NLINK_RGB_HTP190 ||
                !source.startsWith("content://") || !sha.matches(Regex("[0-9a-f]{64}")) ||
                !RawSpool145.hotEligible149(r,ExportPerf.current()!=null) ||
                PortraitHost.reuse120()!=PortraitHost.Reuse120.WARN ||
                epoch!=PortraitHost.exportModelGeneration12())return null
            val layer=r.color.portrait?:return null
            // A MAIN_FACE-only optimization is export-specific. A seed computed
            // with another face catalogue is never a substitutable field.
            if(!layer.combined || PortraitHost.rankMain59(layer,"FinalBinder",false,false))return null
            val p=ExportPressure.packetPressure76()
            if(p.backlog!=0L || !RawSpool145.idle187(p,RenderMemory.remainingHeap()))return null
            return Proof(source,sha,FinishJson.fingerprintSha256(r),epoch,YuNet185.preferred(PortraitHost.root(c)))
        }
    }

    @Volatile private var held:Entry?=null
    fun checkPressure(){
        val entry=held?:return
        val p=ExportPressure.packetPressure76()
        if(p.backlog!=0L || !RawSpool145.idle187(p,RenderMemory.remainingHeap()) ||
            entry.proof.epoch!=PortraitHost.exportModelGeneration12() ||
            SystemClock.elapsedRealtime()>=entry.expires)entry.run()
    }
    private inner class Entry(val context:Context,var proof:Proof,val prediction:AesCoefficients,
                              val value:PortraitHost.Session,val owner:Any?):ComponentCallbacks2,Runnable {
        var staged=owner!=null
        val expires=SystemClock.elapsedRealtime()+TTL
        val main=Handler(Looper.getMainLooper())
        override fun onTrimMemory(level:Int)=run()
        @Suppress("OVERRIDE_DEPRECATION") override fun onLowMemory()=run()
        override fun onConfigurationChanged(newConfig:Configuration) {}
        override fun run()=synchronized(this@Pickup198){if(held===this)discard()}
        fun disarm(){
            main.removeCallbacks(this)
            try{context.unregisterComponentCallbacks(this)}catch(_:RuntimeException){}
        }
    }

    @Synchronized fun discard(){
        val old=held?:return
        held=null
        try{old.disarm()}finally{old.value.close()}
    }

    /** Always takes ownership, including rejection and scheduling errors. */
    @Synchronized fun offer(context:Context,proof:Proof,prediction:AesCoefficients,value:PortraitHost.Session,bytes:Long,owner:Any?=null):Boolean {
        var accepted=false
        var entry:Entry?=null
        try{
            discard()
            if(bytes !in 1L..LIMIT || value.frame.sourceSha256!=proof.sha ||
                !value.ready149(proof.epoch))return false
            val app=context.applicationContext?:return false
            val e=Entry(app,proof,prediction,value,owner)
            entry=e
            app.registerComponentCallbacks(e)
            if(!e.main.postDelayed(e,TTL))return false
            held=e
            accepted=true
            return true
        }catch(e:java.util.concurrent.CancellationException){throw e
        }catch(_:RuntimeException){
            return false
        }finally{
            if(!accepted)try{entry?.disarm()}finally{value.close()}
        }
    }

    /** Never refresh the deadline. A worker can only move the exact same
     * unconsumed seed, not recreate it after eviction, a take or a trim. */
    @Synchronized fun current205(owner:Any,prior:Proof):Boolean {
        checkPressure()
        val e=held?:return false
        return e.owner===owner && !e.staged && e.proof==prior && e.value.ready149(prior.epoch)
    }
    @Synchronized fun stage205(owner:Any,prior:Proof,next:Proof,prediction:AesCoefficients):Boolean {
        if(prior.copy(recipe=next.recipe)!=next || !current205(owner,prior))return false
        val e=held?:return false
        if(e.prediction!==prediction)return false
        e.proof=next;e.staged=true
        return true
    }

    @Synchronized fun finish205(owner:Any,accept:Boolean):Boolean {
        val e=held?:return false
        if(!e.staged || e.owner!==owner)return false
        if(!accept || SystemClock.elapsedRealtime()>=e.expires ||
            e.proof.epoch!=PortraitHost.exportModelGeneration12()){
            discard();return false
        }
        e.staged=false
        return true
    }

    /** The existing export preflight still verifies every model and the final
     * binder verifies the actual ticket bytes, dimensions, orientation and epoch. */
    @Synchronized fun take(proof:Proof?,prediction:AesCoefficients):PortraitHost.Session? {
        val entry=held?:return null
        held=null
        var transferred=false
        try{
            entry.disarm()
            if(entry.staged || proof==null || proof!=entry.proof || prediction!==entry.prediction ||
                !entry.value.ready149(proof.epoch) || SystemClock.elapsedRealtime()>=entry.expires)
                return null
            transferred=true
            return entry.value
        }finally{if(!transferred)entry.value.close()}
    }
}
