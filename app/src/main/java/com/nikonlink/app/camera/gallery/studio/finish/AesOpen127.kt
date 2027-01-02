package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CancellationException

/** Process-local, one optional student open. No ticket, photo, URI or prediction is stored.
 * Synchronous verification under the LUTFormer session lock remains authoritative. */
internal class AesOpen127 {
    private val claimed = AtomicBoolean()
    @Volatile private var state = "idle"
    @Volatile private var request = 0L
    @Volatile private var worker = 0L
    @Volatile private var finished = 0L
    @Volatile private var first = "origin=none"
    fun opened(ahead:Boolean,locked:Long,read:Long,verified:Long,ort:Long,created:Long,ready:Long) {
        first = "origin=" + (if(ahead) "intake" else "demand") +
            " locked=$locked read=$read verified=$verified ort=$ort created=$created ready=$ready"
    }
    fun receipt() = "state=$state request=$request worker=$worker finished=$finished $first"

    fun submit(loaded:()->Boolean, admit:()->Boolean, schedule:(()->Unit)->Unit, load:()->Unit) {
        if(!claimed.compareAndSet(false,true)) return
        request=System.nanoTime()
        try {
            if(loaded()){state="already";return}
            if(!admit()){state="pressure";return}
            state="queued"
            schedule {
                worker=System.nanoTime()
                state="running"
                try {
                    if(loaded())state="claimed"
                    else if(!admit())state="late"
                    else { load(); state="done" }
                } catch (cancel:CancellationException) { state="cancel";throw cancel }
                  catch (e:InterruptedException) { Thread.currentThread().interrupt();state="interrupt" }
                  catch (_:Exception) { state="failed" }
                  catch (_:LinkageError) { state="link" }
                  // This speculative task must never bypass normal per-ticket OOM handling.
                  catch (_:OutOfMemoryError) { state="oom" }
                finally { finished=System.nanoTime() }
            }
        } catch(cancel:CancellationException) {state="cancel";throw cancel}
          catch(_:RuntimeException) {state="rejected"}
          catch(_:LinkageError) {state="link"}
          catch(_:OutOfMemoryError) {state="oom"}
    }
}
