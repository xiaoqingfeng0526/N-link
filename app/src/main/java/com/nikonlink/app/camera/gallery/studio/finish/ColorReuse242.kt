package com.nikonlink.app.camera.gallery.studio.finish

import android.os.Handler
import android.os.Looper

/** Single borrower under RawTail192.leased. Only an exact point transform on post-Basic RGB.
 * No coordinate, image, guide, pose or model state may travel between requests. */
internal class ColorReuse242 private constructor(val edit:DevelopColor, val tables:Array<LongArray>, val warm:Boolean) {
    class Counts {
        private val visited=LongArray(4096)
        var hits=0L
        var misses=0L
        var inherited=0L
        fun record(slot:Int,hit:Boolean){
            val k=slot ushr 6
            val bit=1L shl (slot and 63)
            if(hit){
                hits++
                if(visited[k] and bit==0L) inherited++
            }else misses++
            visited[k]=visited[k] or bit
        }
    }
    val lanes=Array(3){ Counts() }
    fun summary()="RAW243 warm="+(if(warm)1 else 0)+" hits="+lanes.sumOf{it.hits}+
        " misses="+lanes.sumOf{it.misses}+" inherited="+lanes.sumOf{it.inherited}

    internal class Cache {
        private var last:ColorReuse242?=null
        private var epoch=0L
        private var released=0L
        @Synchronized fun take(edit:DevelopColor,now:Long):ColorReuse242? {
            val old=last
            last=null
            if(edit.neutral || edit.monochrome || !edit.curves.neutral || !edit.grading.neutral)return null
            val c=edit.curves
            val fixed=edit.copy(mixer=edit.mixer.toList(),curves=c.copy(master=c.master.toList(),
                red=c.red.toList(),blue=c.blue.toList(),green=c.green.toList()))
            val reusable=old!=null && fixed==old.edit && now-released in 0L until TIMEOUT
            return ColorReuse242(fixed,if(reusable)requireNotNull(old).tables else Array(3){LongArray(1 shl 18)},reusable)
        }
        @Synchronized fun put(value:ColorReuse242,now:Long):Long {
            released=now
            last=value
            return ++epoch
        }
        @Synchronized fun expire(id:Long) { if(epoch==id)last=null }
    }
    companion object {
        const val TIMEOUT=8000L
        private val cache=Cache()
        fun borrow(edit:DevelopColor)=cache.take(edit,android.os.SystemClock.elapsedRealtime())
        fun recycle(value:ColorReuse242){
            val token=cache.put(value,android.os.SystemClock.elapsedRealtime())
            // Delayed cleanup only captures the generation number, not the arrays.
            try {
                if(!Handler(Looper.getMainLooper()).postDelayed({cache.expire(token)},TIMEOUT))cache.expire(token)
            }catch(_:RuntimeException){cache.expire(token)}
        }
    }
}
