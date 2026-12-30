package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.Closeable

/** One optional, detachable, CPU-side preview seed per tentative ticket.
 * No Room claim, output row, GPU owner, provider or original bitmap enters this slot.
 * The drain owns the slot until commit, then only that worker may consume it. */
internal class Stage94<T:AutoCloseable>:Closeable {
    private val color=CompletableDeferred<Boolean>()
    private var slot:T?=null
    @Volatile private var closed=false
    fun ready(){color.complete(true)}
    suspend fun waitForColor()=color.await() && !closed
    @Synchronized fun transfer(seed:T) {
        if(closed || slot!=null)seed.close() else slot=seed
    }
    @Synchronized fun take():T?=slot.also { slot=null }
    @Synchronized override fun close() {
        closed=true
        color.complete(false)
        take()?.close()
    }
}

/** One render permit even on a paired device. While the previous owner colors,
 * allow one speculative field. Await its cleanup before the actual Room commit.
 * A changed selection displaces the tentative row without cancelling a ticket. */
internal suspend fun <T:AutoCloseable> PhotoAdmission16.awaitStage94(
    preceding:Stage94<T>?, slot:Stage94<T>, allowed:()->Boolean,
    prepare:(()->Unit)->T?, confirm:suspend()->Boolean
):PhotoAdmission16.Grant? {
    var retained=false
    var lease:PhotoAdmission16.Grant?=null
    try {
        coroutineScope {
            val worker=if(preceding==null)null else launch(Dispatchers.IO) {
                if(!preceding.waitForColor() || !allowed())return@launch
                try {
                    prepare {
                        ensureActive()
                        check(allowed()){"speculative JPEG no longer eligible"}
                    }?.let(slot::transfer)
                }catch(e:Exception){
                    ensureActive() // original ticket still receives all normal checks and diagnostics
                }
            }
            lease=acquireFor92(false,{false}){
                worker?.join()
                confirm()
            }
        }
        retained=lease!=null
        return lease
    } finally {
        if(!retained) {
            lease?.close()
            slot.close()
        }
    }
}
