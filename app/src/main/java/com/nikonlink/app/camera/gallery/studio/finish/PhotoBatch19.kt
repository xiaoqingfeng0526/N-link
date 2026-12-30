package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One session, one immutable normalized LUT, synchronous and transactional per GL chunk. */
internal class PhotoBatch19(cube:CubeLut,capacity:Int) {
    companion object {
        const val MAX=8192
        val available by lazy {
            try { System.loadLibrary("nlinkphoto19");true } catch(_:UnsatisfiedLinkError){false}
        }
    }
    private val grid=cube.size
    private fun buffer(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    private val cache=buffer(65536*8)
    private val work=buffer(4*capacity)
    private val words=work.asIntBuffer()
    private val table=buffer(4*(256+grid*grid*grid*3)).also {
        require(cube.raw12FusionEligible())
        val f=it.asFloatBuffer()
        for(k in 0..255)f.put(k/255f*(grid-1).toFloat())
        f.put(cube.gpuEntries())
    }
    private external fun step19(image:ByteBuffer,count:Int,indices:ByteBuffer,computed:ByteBuffer,
        table:ByteBuffer,cache:ByteBuffer,grid:Int,start:Int,pending:Int,scatter:Boolean):Long

    var aes=0
        private set
    var only=0
        private set
    var hits=0
        private set

    // The GL view is valid only until unmap. Copy now, without retaining the
    // view or changing its cursor. One readback can feed only one attempt.
    private var stagedCount121=0
    fun stage121(read:java.nio.IntBuffer,count:Int) {
        stagedCount121=0
        require(count in 1..words.capacity() && read.remaining()>=count)
        val view=read.duplicate()
        view.limit(view.position()+count)
        words.clear()
        words.put(view)
        stagedCount121=count
    }

    fun run(data:IntArray,offset:Int,count:Int,indices:ByteBuffer,computed:ByteBuffer,
            staged121:Boolean=false,checkpoint:()->Unit,repair:(Int)->Boolean):Boolean {
        val prior=stagedCount121
        stagedCount121=0
        if(count !in 1..words.capacity()||offset<0||offset>data.size-count)return false
        if(staged121){if(prior!=count)return false}
        else {words.clear();words.put(data,offset,count)}
        aes=0;only=0;hits=0
        var at=0
        var pending=0
        while(at<count){
            checkpoint()
            val rc=step19(work,count,indices,computed,table,cache,grid,at,pending,false)
            if(rc<0)return false
            val n=(rc ushr 48).toInt()
            if(n !in 1..minOf(MAX,count-at))return false
            at+=n
            pending=(rc ushr 32).toInt() and 65535
            only+=(rc ushr 16).toInt() and 65535
            hits+=rc.toInt() and 65535
            if(pending>0&&(pending==MAX||at==count)){
                checkpoint()
                if(!repair(pending))return false
                val match=step19(work,count,indices,computed,table,cache,grid,0,pending,true)
                if(match<0)return false
                hits+=match.toInt()
                aes+=pending
                pending=0
            }
        }
        return pending==0&&aes+only<=count
    }
    fun commit(data:IntArray,offset:Int,count:Int){words.rewind();words.get(data,offset,count)}
    fun differences(data:IntArray,offset:Int,count:Int):Long{
        var diff=0L
        for(i in 0 until count)if(data[offset+i]!=words[i])diff++
        return diff
    }
}
