package com.nikonlink.app.camera.liveview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** No numerical mapping follows from the button names. A backend must supply a verified lease. */
internal enum class FocusStep(val title:String) {
    NEAR_SMALL("近小"), NEAR_MEDIUM("近中"), NEAR_LARGE("近大"),
    FAR_SMALL("远小"), FAR_MEDIUM("远中"), FAR_LARGE("远大")
}
internal data class VerifiedFocusLease(val session:Long,val lens:String,val mode:String,
    val payloads:Map<FocusStep,Pair<Int,Int>>) {
    init { require(lens.isNotBlank()&&mode.isNotBlank()&&payloads.keys==FocusStep.entries.toSet()) }
}
internal enum class FocusStepReply { COMPLETED, ACKNOWLEDGED, REFUSED, TIMED_OUT, UNAVAILABLE, STOPPED }
internal class FocusStepQueue(private val lease:()->VerifiedFocusLease?,
    private val send:suspend (VerifiedFocusLease,Pair<Int,Int>)->FocusStepReply,
    private val maxWaitMs:Long=1200) {
    private val lock=Mutex()
    private val generation=AtomicLong()
    fun stop(){generation.incrementAndGet()}
    suspend fun run(step:FocusStep,held:Boolean=false):FocusStepReply {
        val epoch=generation.incrementAndGet()
        val accepted=lease() ?: return FocusStepReply.UNAVAILABLE
        return lock.withLock {
            var reply:FocusStepReply
            do {
                if(epoch!=generation.get()||lease()!=accepted)return@withLock FocusStepReply.STOPPED
                reply=try {
                    withTimeoutOrNull(maxWaitMs){send(accepted,accepted.payloads.getValue(step))}
                        ?:FocusStepReply.TIMED_OUT
                }catch(t:CancellationException){throw t} catch(_:Exception){FocusStepReply.TIMED_OUT}
                // A bare command acknowledgement is not lens movement completion.
            } while(held&&reply==FocusStepReply.COMPLETED)
            reply
        }
    }
}
