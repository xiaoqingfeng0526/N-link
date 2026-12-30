package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** One diagnostic per trace. Read the marker once before the first render lease. */
internal class AesGuard79(val mode:Int){
    private val audit=mode==REFERENCE || mode==SHADOW
    private val indices=if(audit) MessageDigest.getInstance("SHA-256") else null
    private val partition=if(audit) MessageDigest.getInstance("SHA-256") else null
    private val pixels=if(audit) MessageDigest.getInstance("SHA-256") else null
    private val block=if(audit) ByteBuffer.allocate(8192*4).order(ByteOrder.LITTLE_ENDIAN) else null
    private val words=block?.asIntBuffer()
    private var finished=false
    private val counts=LongArray(8)
    private var mismatch=0L
    private var refused=0L
    private var checked=0L
    private var selected=0L
    private var full=0L
    private var fused=0L

    init { require(mode in REFERENCE..ACTIVE) }

    @Synchronized fun observeBatch(index:java.nio.IntBuffer,n:Int,x:Int,y:Int,width:Int,
                                   proposed:java.nio.IntBuffer?,compared:Int,different:Int,failed:Boolean){
        check(!finished)
        require(n in 1..8192 && compared in 0..n && different in 0..compared)
        if(failed)refused+=n
        checked+=compared
        mismatch+=different
        full+=n
        if(!audit)return
        val dst=requireNotNull(words)
        val buf=requireNotNull(block)
        dst.clear()
        dst.put(x).put(y).put(width).put(n)
        partition!!.update(buf.array(),0,16)
        dst.clear()
        for(i in 0 until n){
            dst.put(index[i])
            if(proposed!=null){
                val word=proposed[i]
                counts[if(word==0)0 else (word ushr 24) and 7]++
            }
        }
        partition.update(buf.array(),0,n*4)
        // READY changes the dispatch height while exporting. Compare the exact stream
        // of absolute image coordinates without hashing those incidental boundaries.
        dst.clear()
        val digest=requireNotNull(indices)
        for(i in 0 until n){
            val k=index[i]
            val row=k/width
            if(dst.remaining()<2){
                digest.update(buf.array(),0,dst.position()*4)
                dst.clear()
            }
            dst.put(x+k-row*width).put(y+row)
        }
        digest.update(buf.array(),0,dst.position()*4)
    }

    @Synchronized fun admitted(n:Int){selected+=n}
    @Synchronized fun observeBand(data:IntArray,offset:Int,count:Int){
        check(!finished)
        fused+=count
        if(!audit)return
        val dst=requireNotNull(words)
        val buf=requireNotNull(block)
        var done=0
        while(done<count){
            val size=minOf(8192,count-done)
            dst.clear()
            dst.put(data,offset+done,size)
            pixels!!.update(buf.array(),0,size*4)
            done+=size
        }
    }

    @Synchronized fun summary():String{
        check(!finished)
        finished=true
        fun digest(d:MessageDigest?)=d?.digest()?.joinToString(""){"%02x".format(it)}?:"none"
        val channels=counts.indices.sumOf{counts[it]*(if(it==0)3 else Integer.bitCount(it))}
        return "mode=$mode risk=$full selected=$selected checked=$checked diff=$mismatch failed=$refused "+
            "fused=$fused channels=$channels masks="+counts.joinToString(",")+
            " partition="+digest(partition)+" order="+digest(indices)+" pixels="+digest(pixels)
    }

    companion object {
        const val REFERENCE=1
        const val SHADOW=2
        const val ACTIVE=3
        fun request(present:(String)->Boolean):AesGuard79?{
            val markers=listOf("aes79-reference","aes79-shadow","aes79-active")
            val index=markers.indices.singleOrNull{present(markers[it])}?:return null
            return AesGuard79(index+1)
        }
        fun enabled(mode:Int,conflict:Boolean,probe:()->Int):Boolean {
            if(conflict || mode!=SHADOW && mode!=ACTIVE)return false
            return try{probe()==79}catch(_:UnsatisfiedLinkError){false}
        }
        fun isCandidate(word:Int)=word ushr 24 in 9..15
    }
}
