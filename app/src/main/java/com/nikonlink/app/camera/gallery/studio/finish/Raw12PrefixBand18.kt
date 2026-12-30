package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Controller-owned opaque sRGB ARGB. Never mutable/returned over the synchronous GPU call. */
internal class Raw12PrefixBand18 private constructor(val width:Int,val rows:Int,private val input:ByteBuffer) {
    val pixels:Int get()=width*rows
    fun chunk(offset:Int,count:Int):ByteBuffer {
        require(offset>=0&&count>0&&offset.toLong()+count<=pixels)
        return input.duplicate().order(ByteOrder.nativeOrder()).let {
            it.position(offset*4);it.limit((offset+count)*4)
            it.slice().order(ByteOrder.nativeOrder())
        }
    }
    companion object {
        // This stage is internal only. Native converters may only make opaque ARGB from verified raw rows.
        fun fromOwnedNativeArgb(width:Int,rows:Int,src:ByteBuffer):Raw12PrefixBand18 {
            require(width in 1..12000&&rows in 1..128&&src.isDirect&&src.order()==ByteOrder.nativeOrder()&&
                src.remaining().toLong()==width.toLong()*rows*4)
            return Raw12PrefixBand18(width,rows,src.slice().order(ByteOrder.nativeOrder()).asReadOnlyBuffer().order(ByteOrder.nativeOrder()))
        }
    }
}
