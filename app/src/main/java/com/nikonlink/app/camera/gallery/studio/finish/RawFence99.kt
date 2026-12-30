package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer

/**
 * One owner, one RAW guide band, one outstanding *CPU* tail, never an extra GL submit.
 * Source upload, not shader output. Absolute (left,top+row) is kept by the caller.
 * Abandoning the band discards this entire state. Only the backing bytes are reused.
 */
internal class RawFence99(private val width:Int,private val rows:Int,private val storage:ByteBuffer){
    companion object {
        const val MAX_PIXELS=81920
        const val STORAGE_BYTES=MAX_PIXELS*4
        const val RESERVE_BYTES=STORAGE_BYTES+4096L

        fun tail(width:Int,height:Int,remaining:Int,healthy:Boolean):Int {
            if(!healthy || width !in 1..65536 || height<=0 || remaining<=0)return 0
            // A tiny next submit cannot hide a long correction. Use conservative, bounded work.
            val n=minOf(MAX_PIXELS/width,height,remaining)
            return if(n*width>=16384)n else 0
        }
    }
    init{
        require(width in 1..65536&&rows>0&&rows.toLong()*width<=1500000L)
        require(storage.isDirect&&!storage.isReadOnly&&storage.capacity()>=STORAGE_BYTES)
    }
    private val words=storage.duplicate().order(ByteOrder.nativeOrder()).also{it.clear()}.asIntBuffer()
    private var first=0
    private var count=0
    val pending get()=count!=0
    var lastPixels=0L
        private set

    fun keep(original:IntBuffer,top:Int,height:Int,tail:Int){
        check(!pending)
        require(top>=0&&height>0&&top<=rows-height&&tail in 1..minOf(height,MAX_PIXELS/width))
        require(top+height<rows && original.limit()>=height*width)
        val skip=(height-tail)*width
        val copy=original.duplicate()
        copy.limit(height*width)
        copy.position(skip)
        words.clear()
        words.put(copy)
        words.flip()
        first=top+height-tail
        count=tail
    }

    /** The caller must retire a kept tail before handling another GPU output. */
    fun drain(nextTop:Int,consume:(ByteBuffer,IntBuffer,Int,Int)->Long):Long{
        val n=count
        check(n>0&&first+n==nextTop)
        lastPixels=n.toLong()*width
        count=0
        val changed=consume(storage,words,first,n)
        check(changed in 0L..(n.toLong()*width))
        return changed
    }
}
