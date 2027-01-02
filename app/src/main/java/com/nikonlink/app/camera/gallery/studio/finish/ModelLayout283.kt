package com.nikonlink.app.camera.gallery.studio.finish

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream

/**
 * Rebuild a pinned graph from a verified upstream file. Only the packaged
 * layout supplies offsets. Never interpret Python, pickle or remote code.
 */
internal object ModelLayout283 {
    private val halves by lazy {
        FloatArray(65536) { bits ->
            val e=(bits ushr 10) and 31
            val m=bits and 1023
            val v=when(e) {
                0 -> m * (1f / 16777216f)
                31 -> Float.NaN
                else -> Float.fromBits(((e+112) shl 23) or (m shl 13))
            }
            if(bits and 32768 == 0)v else -v
        }
    }

    fun rebuild(source:File, layout:InputStream, size:Int, checkpoint:()->Unit):ByteArray {
        require(size in 1..50_000_000)
        val input=FileInputStream(source).use {
            it.channel.map(FileChannel.MapMode.READ_ONLY,0,source.length()).order(ByteOrder.LITTLE_ENDIAN)
        }
        val bytes=ByteArray(size)
        val operations=DataInputStream(BufferedInputStream(GZIPInputStream(layout))).use { data ->
            val count=data.readInt()
            check(count in 1..1024 && data.readInt()==size)
            val rows=List(count) { IntArray(6) { data.readInt() } }
            data.readFully(bytes)
            check(data.read()==-1)
            rows
        }
        val output=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for(row in operations) {
            checkpoint()
            val (mode,from,to,n,x)=row
            val y=row[5]
            when(mode) {
                0 -> { input.position(from);input.get(bytes,to,n) }
                1 -> quantize(input,output,from,to,n,x,y,checkpoint)
                2 -> {
                    // Transpose a fixed number of matrices of raw FP32 words.
                    check(x>0 && y>0 && n%(4*x*y)==0)
                    val w=n/4/x/y
                    var pos=to
                    for(i in 0 until x)for(j in 0 until y)for(k in 0 until w) {
                        output.putInt(pos,input.getInt(from+4*((i*w+k)*y+j)))
                        pos+=4
                    }
                }
                else -> error("未知转换步骤")
            }
        }
        return bytes
    }

    // Same per-output-channel scale and ties-to-even rounding as the local ORT conversion.
    private fun quantize(src:ByteBuffer,dst:ByteBuffer,from:Int,to:Int,n:Int,channels:Int,
                         scales:Int,checkpoint:()->Unit) {
        val half=halves
        check(channels>0 && n%channels==0)
        val width=n/channels
        for(c in 0 until channels) {
            if(c%64==0)checkpoint()
            val start=c*width
            var peak=0f
            for(i in start until start+width)
                peak=maxOf(peak,kotlin.math.abs(half[src.getShort(from+2*i).toInt() and 65535]))
            val scale=if(peak==0f)1f else peak/127f
            dst.putFloat(scales+4*c,scale)
            for(i in start until start+width) {
                val f=half[src.getShort(from+2*i).toInt() and 65535]
                dst.put(to+i,Math.rint((f/scale).toDouble()).toInt().toByte())
            }
        }
    }
}
