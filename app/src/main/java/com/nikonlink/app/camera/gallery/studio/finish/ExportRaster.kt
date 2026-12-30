package com.nikonlink.app.camera.gallery.studio.finish

import java.io.BufferedInputStream
import java.io.InputStream

/** Positive geometry admission only; path-specific memory, effects and decoder remain checked separately. */
internal object ExportRaster {
    private const val JPEG_MAX_EDGE=65_500
    private const val MAX_SOURCE=100_000_000L
    private const val MAX_OUTPUT=128_000_000L // source and framed canvas have independent limits
    fun pixels(width:Int,height:Int):Long=if(width>0&&height>0)width.toLong()*height else -1
    private fun bounded(w:Int,h:Int,limit:Long)=w in 1..JPEG_MAX_EDGE&&h in 1..JPEG_MAX_EDGE&&pixels(w,h)<=limit
    fun source(w:Int,h:Int)=bounded(w,h,MAX_SOURCE)
    fun output(w:Int,h:Int)=bounded(w,h,MAX_OUTPUT)
    fun beyondJpeg(w:Int,h:Int)=maxOf(w,h)>8256||pixels(w,h)>65_000_000L
    fun beyondRaw(w:Int,h:Int)=maxOf(w,h)>12000||pixels(w,h)>65_000_000L
    data class JpegHeader(val width:Int,val height:Int,val baseline:Boolean)
    // Bound marker scanning and validate SOF before decoder allocation; heap planning is separate.
    fun jpegHeader(input:InputStream):JpegHeader? {
        val source=BufferedInputStream(input,4096)
        if(source.read()!=255||source.read()!=216)return null
        var remaining=1 shl 20
        fun byte():Int=if(remaining--<=0)-1 else source.read()
        while(remaining>8){
            if(byte()!=255)return null
            var type=byte()
            while(type==255)type=byte()
            if(type<0||type==0xda||type==0xd9||type==0)return null
            if(type==1||type in 0xd0..0xd8)continue
            val a=byte();val b=byte()
            if(a<0||b<0)return null
            val size=(a shl 8 or b)-2
            if(size<0||size>remaining)return null
            if(type in intArrayOf(0xc0,0xc1,0xc2,0xc3,0xc5,0xc6,0xc7,0xc9,0xca,0xcb,0xcd,0xce,0xcf)){
                if(size<6)return null
                val depth=byte()
                val hi=byte();val lo=byte();val wi=byte();val wo=byte()
                if(minOf(hi,lo,wi,wo)<0)return null
                val h=hi shl 8 or lo;val w=wi shl 8 or wo
                if(w<=0||h<=0)return null
                return JpegHeader(w,h,depth==8&&(type==0xc0||type==0xc1))
            }
            var skip=size.toLong()
            while(skip>0){
                val used=source.skip(skip)
                if(used<=0){if(source.read()<0)return null;skip--}else skip-=used
            }
            remaining-=size
        }
        return null
    }
}
