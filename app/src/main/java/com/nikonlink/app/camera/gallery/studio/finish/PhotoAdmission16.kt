package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** At most two independent writers. The acquisition mutex stops a pair of
 * exclusive tickets each holding a token and waiting on the other. */
internal class PhotoAdmission16(private val paired:Boolean) {
    private val capacity=if(paired) 2 else 1
    private val tokens=Semaphore(capacity)
    private val fifo=Mutex()
    internal class Grant(private val pool:Semaphore,val count:Int):Closeable {
        private val released=AtomicBoolean()
        override fun close(){
            if(released.compareAndSet(false,true))repeat(count){pool.release()}
        }
    }
    /** A peek is not a Room claim. A later tap or source replacement can
     * displace it while suspended. Never lend the old grant to another job. */
    suspend fun acquireFor92(eligible:Boolean, headroom:()->Boolean,
                             confirm:suspend()->Boolean):Grant? {
        val grant=acquire(eligible,headroom)
        var keep=false
        try {
            keep=confirm()
            return if(keep)grant else null
        } finally {
            if(!keep)grant.close()
        }
    }

    suspend fun acquire(eligible:Boolean,headroom:()->Boolean):Grant = fifo.withLock {
        var acquired=0
        try{
            tokens.acquire()
            acquired++
            if(paired&&(!eligible||!headroom())){
                tokens.acquire()
                acquired++
            }
            Grant(tokens,acquired)
        }catch(t:Throwable){
            repeat(acquired){tokens.release()}
            throw t
        }
    }
}
