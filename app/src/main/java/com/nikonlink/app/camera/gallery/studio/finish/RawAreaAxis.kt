package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.*

/** Precomputed overlap table for one horizontal downsample. Owned by the resampler. */
internal class RawAreaAxis(width:Int,out:Int){
    init { require(out in 1..width && width<=65535) }
    private val dx=width.toDouble()/out
    val starts=IntArray(out){(dx*it).toInt()}
    val offsets=IntArray(out+1)
    val weights:DoubleArray
    init {
        for (x in 0 until out) {
            val end=ceil(dx*(x+1)).toInt().coerceAtMost(width)
            offsets[x+1]=offsets[x]+end-starts[x]
        }
        weights=DoubleArray(offsets.last())
        for (x in 0 until out) {
            val left=dx*x
            val right=dx*(x+1)
            var n=starts[x]
            for(i in offsets[x] until offsets[x+1]){
                weights[i]=min(n+1.0,right)-max(n.toDouble(),left)
                n++
            }
        }
    }
}
