package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

/** Per remembered source. UI thread writes; the GL thread
 * only checks the identity of the latest immutable pair, as in dispatch15. */
internal class Exposure89<T : Any>(
    // The ordinary RAW path must use the same single-slot stream for gestures,
    // composition, surface changes and CPU fallback. Never replay two queues.
    val mailbox:MutableStateFlow<Pair<EditorPreviewRequest?, T?>> = MutableStateFlow(null to null)
) {
    private var presented: T? = null
    private var proposed: EditorPreviewRequest? = null
    private var retired = false

    fun publish(request: EditorPreviewRequest?, target: T?) {
        if (retired) return
        if (target !== mailbox.value.second) presented = null
        if (request != proposed || target !== presented) proposed = null
        mailbox.value = request to target
    }

    fun presented(target: T) {
        if (!retired && target === mailbox.value.second) presented = target
    }

    // Caller must clear the visible epoch and old waits on release/disposal.
    fun cancel(dispose: Boolean = false): Boolean {
        val touched = proposed != null
        if (!dispose && !touched) return false
        if (dispose) retired = true
        proposed = null
        presented = null
        mailbox.value = null to null
        return touched
    }

    fun acknowledge(recipe: FinishRecipe, epoch: Long, target: T?): EditorPreviewRequest? =
        proposed?.takeIf { !retired && target === presented && it.epoch == epoch && it.recipe == recipe }

    /** The first drag value enters via ordinary composition. Only subsequent
     * pure EV changes in this same live, fitted gesture can arrive early. */
    fun offer(
        prior: EditorPreviewRequest, next: FinishRecipe, clock: Long,
        epoch: Long, target: T, install: (EditorPreviewRequest) -> Unit
    ): Boolean {
        val pair = mailbox.value
        if (retired || target !== presented || target !== pair.second || pair.first != prior ||
            prior.epoch != epoch || !prior.dragging || !prior.fit || clock <= prior.clock) return false
        val before = prior.recipe
        val adjust = before.color.adjust
        val ev = next.color.adjust.basic.exposure
        if (!ev.isFinite() || ev !in -5f..5f || ev == adjust.basic.exposure) return false
        if (before.export.ultraHdr || before.automaticMasks.isNotEmpty() ||
            before.photoLocal != PhotoLocal() || before.photoCrop != PhotoCrop() ||
            before.layout != LayoutLayer() || before.marks != MarksLayer()) return false
        val expected = ColorLayer(rawDevelop = before.color.rawDevelop,
            adjust = Adjust(basic = BasicAdjust(exposure = adjust.basic.exposure)))
        if (before.color != expected ||
            next != before.copy(color = expected.copy(adjust = Adjust(basic = BasicAdjust(exposure = ev))))) return false
        val request = prior.copy(recipe = next, clock = clock)
        // Install the same full snapshot first. An immediate main collector
        // must never see a request before its recipe / epoch are coherent.
        proposed = request
        install(request)
        mailbox.value = request to target
        return true
    }
}

// Experiment D: keep the collector on Android's main looper, but use the
// non-immediate Main Handler instead of Compose's shared per-frame queue.
// This preserves cancellation, source ownership and StateFlow conflation.
// A, B and C keep the original collecting context (no extra dispatch).
internal suspend fun <T> Flow<T>.collectPreview91(
    handler91:Boolean,
    main:CoroutineDispatcher?=null,
    consume:suspend(T)->Unit
) {
    if(handler91)withContext(main ?: Dispatchers.Main){collect(consume)}
    else collect(consume)
}
