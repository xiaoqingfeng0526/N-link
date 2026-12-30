package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File

/** Optional owner-thread counters for one packed RAW encoder attempt. No pixel references retained. */
internal class PackedMeter242 private constructor(
    private val packed:Boolean, private val allowed:Boolean, private val slots:Int, private val png:Boolean
) {
    companion object {
        fun observePng(packed:Boolean,pool:Packed239?,slots:Int)=
            PackedMeter242(packed,pool!=null,slots,true)
        fun open(output:File, packed:Boolean, pool:Packed239?, slots:Int, png:Boolean):PackedMeter242? {
            if(!output.name.startsWith("finish-raw-graph-"))return null
            val dir=output.parentFile?:return null
            return try {
                if(File(dir,"raw-packed242").isFile)PackedMeter242(packed,pool!=null,slots,png) else null
            } catch(_:SecurityException){null}
        }
    }

    private var freshBands=0L
    private var reusedBands=0L
    private var freshBytes=0L
    private var reusedBytes=0L
    private var sentBands=0L
    private var sentBytes=0L

    // Count payload at the actual allocation decision, even if the ensuing CRC rejects this band.
    fun selected(actual:IntArray,offered:IntArray?){
        if(actual===offered){reusedBands++;reusedBytes+=4L*actual.size}
        else {freshBands++;freshBytes+=4L*actual.size}
    }
    fun sent(actual:IntArray){sentBands++;sentBytes+=4L*actual.size}

    fun summary()="PACKED242 packed="+(if(packed)1 else 0)+" allowed="+(if(allowed)1 else 0)+
        " slots=$slots png="+(if(png)1 else 0)+" freshBands=$freshBands freshBytes=$freshBytes"+
        " reusedBands=$reusedBands reusedBytes=$reusedBytes sentBands=$sentBands sentBytes=$sentBytes"

    fun report(){
        try { android.util.Log.i("NLinkNikonRaw",summary()) }
        catch(_:RuntimeException){ /* Diagnostics must not affect delivery. */ }
    }
}
