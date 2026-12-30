package com.nikonlink.app.camera.liveview.video

/**
 * Per-decoder handoff. Both callbacks just enqueue a UI post. Serialize the post and
 * its decision together so an old direct-frame notification cannot hide a newer GL frame.
 */
internal data class MonitorVisibility95(val visible:Boolean,val lookEpoch94:Long)

internal class MonitorLayer48 private constructor(private val emit:(Boolean,Long)->Unit) {
    constructor(post: (Boolean) -> Unit): this({ visible,_ -> post(visible) })
    companion object {
        fun scoped(post:(MonitorVisibility95)->Unit)=MonitorLayer48 { shown, revision ->
            post(MonitorVisibility95(shown,revision))
        }
    }
    private var directChoice:Long?=null
    private var epoch = 0L
    private var waitingForFirst = false
    private var hideAt: Long? = null

    @Synchronized fun newEffect(): Long = ++epoch

    @Synchronized fun firstEffect(id: Long, choice:Long=0L) {
        if (id != epoch) return
        waitingForFirst = false
        hideAt = null
        directChoice=null
        emit(true,choice)
    }

    @Synchronized fun direct() {
        epoch++
        directChoice=null
        waitingForFirst = true
        hideAt = null
    }

    @Synchronized fun submittedDirect(pts: Long, choice:Long=0L) {
        // A hide already queued for an older choice may have been ignored on the UI.
        if (waitingForFirst || (directChoice!=null && choice!=directChoice)) {
            directChoice=choice
            hideAt = pts
            waitingForFirst = false
        }
    }

    @Synchronized fun rendered(pts: Long) {
        val target = hideAt ?: return
        if (pts >= target) {
            hideAt = null
            emit(false,checkNotNull(directChoice))
        }
    }

    @Synchronized fun invalidate(choice:Long=0L) {
        epoch++
        waitingForFirst = false
        hideAt = null
        directChoice=null
        emit(false,choice)
    }
}
