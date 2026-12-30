package com.nikonlink.app.camera.gallery.studio.finish

import androidx.annotation.Keep
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

@Keep
internal object Raw12PrefixNative18 {
    val available by lazy { runCatching{System.loadLibrary("nlinkrawprefix18")}.isSuccess }
    @JvmStatic private external fun convertNative(src:ByteBuffer,w:Int,h:Int,stride:Int,dst:ByteBuffer,
        matrix:ByteBuffer?,gain:ByteBuffer,gamma:ByteBuffer):Int

    class Reader private constructor(
        private val fd:FileChannel,private val layout:RawSpool09.Layout,
        private val rows:Int,private val matrix:ByteBuffer?,private val gain:ByteBuffer,private val gamma:ByteBuffer
    ):AutoCloseable {
        private val thread=Thread.currentThread()
        // Both slabs are bounded to one producer band; no distinct copies overlap on read.
        private val input=direct(Math.multiplyExact(Math.multiplyExact(layout.width,rows),6))
        private val output=direct(Math.multiplyExact(Math.multiplyExact(layout.width,rows),4))
        private var open=true
        fun read(top:Int,bottom:Int,checkpoint:()->Unit):Raw12PrefixBand18? {
            check(open&&Thread.currentThread()===thread)
            require(top>=0&&bottom<=layout.height&&bottom>top&&bottom-top<=rows)
            val w=layout.width;val h=bottom-top
            input.clear();input.limit(w*h*6)
            output.clear();output.limit(w*h*4)
            var pos=layout.rowOffset(top)
            try{
                while(input.hasRemaining()){
                    checkpoint()
                    val n=fd.read(input,pos)
                    if(n<=0)return null
                    pos+=n
                }
                input.flip()
                check(input.position()==0&&output.position()==0)
                if(convertNative(input,w,h,w*6,output,matrix,gain,gamma)!=w*h)return null
                checkpoint()
                return Raw12PrefixBand18.fromOwnedNativeArgb(w,h,output)
            }catch(expected:IOException){return null}
        }
        override fun close(){check(Thread.currentThread()===thread);if(open){open=false;fd.close()}}
        companion object {
            private fun direct(bytes:Int)=ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            fun open(file:File,layout:RawSpool09.Layout,rows:Int,curve:IntArray,cam:FloatArray?,gains:DoubleArray):Reader? {
                if(!available||rows !in 1..128||layout.width !in 1..12000||curve.size!=65537||
                    (cam!=null&&cam.size!=9)||gains.size!=4)return null
                val f=try{FileChannel.open(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)}
                    catch(expected:IOException){return null}
                var ok=false
                try{
                    if(f.size()!=layout.bytes)return null
                    val g=direct(32).also{it.asDoubleBuffer().put(gains)}
                    val t=direct(4*curve.size).also{it.asIntBuffer().put(curve)}
                    val m=cam?.let{data->direct(36).also{it.asFloatBuffer().put(data)}}
                    return Reader(f,layout,rows,m,g,t).also{ok=true}
                }catch(expected:IOException){return null}
                finally{if(!ok)f.close()}
            }
        }
    }
}
