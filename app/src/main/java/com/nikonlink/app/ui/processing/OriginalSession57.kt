package com.nikonlink.app.ui.processing

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One lifetime per source, reader, mode and recipe. Deliver on the owner dispatcher.
 * A late provider failure is subject to the same cancellation and ABA fence as a tile. */
internal class OriginalSession57 {
    suspend fun publish(current:OriginalSession57?, deliver:()->Unit) {
        currentCoroutineContext().ensureActive()
        if(this===current)deliver()
    }
}
