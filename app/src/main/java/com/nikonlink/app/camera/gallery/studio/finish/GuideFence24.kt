package com.nikonlink.app.camera.gallery.studio.finish

/**
 * Render-owner only. A deferred fence pins the whole guide session (including
 * uniforms and SSBOs) until a successful zero-time poll. No second in-flight
 * dispatch and no deadline extension. One recovery attempt per session.
 */
internal class GuideFence24(private val inject:Boolean=false) {
    enum class Policy { DISABLED, RECOVER, INJECT }
    companion object {
        /** Enabling normal recovery must never activate a stale fault-injection flag. */
        fun policy(isJpegTrial:Boolean, flag:(String)->Boolean):Policy = when {
            !isJpegTrial || flag("guide-recover24-off") -> Policy.DISABLED
            flag("guide-recover24") && flag("guide-timeout24") -> Policy.INJECT
            else -> Policy.RECOVER
        }
    }
    enum class Result { READY, SCALAR, STOP }
    enum class Wait { SIGNAL, PENDING, ERROR }
    private var fence=0L
    private var stopped=false
    private var used=false
    private var deferredAt=0L
    val pinned get()=fence!=0L
    val injectOnce get()=inject&&!used&&!stopped

    /** Ownership transfers only on true. Caller still deletes every other fence. */
    fun defer(handle:Long,now:Long):Boolean {
        require(handle!=0L)
        check(!pinned)
        if(stopped||used){stopped=true;return false}
        fence=handle
        deferredAt=now
        used=true
        return true
    }

    fun beforeUpload(now:Long,poll:(Long)->Wait,release:(Long)->Unit):Result {
        if(stopped)return Result.STOP
        if(!pinned)return Result.READY
        return when(poll(fence)){
            Wait.SIGNAL -> {
                releaseOwned(release)
                Result.READY
            }
            Wait.PENDING -> if(now-deferredAt<500_000_000L)Result.SCALAR else {
                stopped=true
                Result.STOP
            }
            Wait.ERROR -> {
                stopped=true
                error("GL wait failed for quarantined guide buffers")
            }
        }
    }

    private fun releaseOwned(release:(Long)->Unit){
        val handle=fence
        fence=0L
        if(handle!=0L)release(handle)
    }

    fun close(release:(Long)->Unit){
        stopped=true
        releaseOwned(release)
    }
}
