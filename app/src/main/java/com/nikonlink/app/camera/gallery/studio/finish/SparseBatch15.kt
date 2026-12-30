package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Single ticket. Only the pure CPU repair of boundary pixels crosses threads.
 * No GL calls, bitmap state, LUT cache or producer-owned position is shared. */
internal class SparseBatch15:Closeable {
    private val lane = Executors.newSingleThreadExecutor { task ->
        Thread(task, "nlink-sparse").apply { isDaemon=true }
    }
    private fun slice(data:ByteBuffer,first:Int,last:Int):ByteBuffer {
        require(data.isDirect && last <= data.capacity()/4)
        val view=data.duplicate()
        view.clear()
        view.position(first*4)
        view.limit(last*4)
        return view.slice().order(data.order())
    }
    fun repair(indices:ByteBuffer,output:ByteBuffer,n:Int,
               part:(ByteBuffer,ByteBuffer,Int)->Int):Int {
        require(n in 2..8192)
        val k=n/2
        val upperIn=slice(indices,k,n)
        val upperOut=slice(output,k,n)
        val firstIn=slice(indices,0,k)
        val firstOut=slice(output,0,k)
        val other=lane.submit(Callable { part(upperIn,upperOut,n-k) })
        val second:Int
        val first=try { part(firstIn,firstOut,k) } finally {
            // Do not release or recycle the direct buffers until both lanes have stopped.
            var interrupted=false
            var result:Int
            try {
                while(true) {
                    try { result=other.get();break }
                    catch(_:InterruptedException){ interrupted=true }
                }
            }finally{if(interrupted)Thread.currentThread().interrupt()}
            second=result
        }
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
        return if(first==k && second==n-k)n else -1
    }
    override fun close(){lane.shutdown()}
}
