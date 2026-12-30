package com.nikonlink.app.camera.gallery.studio.finish

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import java.util.concurrent.Executors

/** One worker. Admissions, completion and cancellation share one lock. */
class FinishPipeline(
    context: Context,
    private val recipeProvider: () -> FinishRecipe?,
    private val enabledProvider: () -> Boolean,
    private val includeNefProvider: () -> Boolean,
    private val listener: Listener,
    private val active: () -> Boolean = {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    },
    private val publish: (Uri, String, FinishRecipe, Long?, (String) -> Unit, () -> Unit) -> Uri =
        FinishIo(context)::publish,
) {
    interface Listener {
        fun onQueued(total: Int)
        fun onStarted(name: String)
        fun onFinished(name: String, outputUri: Uri)
        fun onSkipped(name: String, reason: SkipReason)
        fun onFailed(name: String, error: Throwable)
        fun onBatchDone(ok: Int, skipped: Int, failed: Int)
        fun onWarning(message: String) {}
    }

    enum class SkipReason(val label: String) {
        DISABLED("自动出片未开启"), RECIPE_MISSING("配方缺失"),
        EXTENSION_NOT_ALLOWED("格式不支持"), NEF_NOT_ENABLED("未启用 NEF"),
        DUPLICATE("已处理或正在处理"), QUEUE_FULL("队列已满"),
        INACTIVE("不在前台或保活传输中"), CANCELLED("已取消"),
    }

    companion object { const val MAX_QUEUE = 24 }

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "finish-pipeline") }
    private val inFlight = mutableSetOf<String>()
    private val history = context.getSharedPreferences("finish-history", Context.MODE_PRIVATE)
    private var generation = 0L
    private var ok = 0
    private var skipped = 0
    private var failed = 0
    private var downloading = false
    private var batchCancelled = false

    /** The CPU worker can go idle several times within one camera transfer batch. */
    @Synchronized fun endTransferBatch() {
        downloading = false
        batchCancelled = false
        finishIfIdle()
    }

    private fun finishIfIdle() {
        if (downloading || inFlight.isNotEmpty() || ok + skipped + failed == 0) return
        listener.onBatchDone(ok, skipped, failed)
        ok = 0
        skipped = 0
        failed = 0
    }

    @Synchronized
    fun onPhotoDownloaded(uri: Uri, displayName: String, captured: Long? = null, batched: Boolean = false) {
        fun skip(reason: SkipReason) {
            skipped++
            listener.onSkipped(displayName, reason)
            finishIfIdle()
        }
        if (!enabledProvider()) return skip(SkipReason.DISABLED)
        if (batched) downloading = true
        if (batched && batchCancelled) return skip(SkipReason.CANCELLED)
        when (displayName.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> Unit
            "nef" -> if (!includeNefProvider()) return skip(SkipReason.NEF_NOT_ENABLED)
            else -> return skip(SkipReason.EXTENSION_NOT_ALLOWED)
        }
        val recipe = recipeProvider() ?: return skip(SkipReason.RECIPE_MISSING)
        // RAW+JPEG share a stem, but different frames of a burst can share a timestamp.
        val identity = captured?.let { "$it|${displayName.substringBeforeLast('.').lowercase()}" } ?: uri.toString()
        val key = "p=${FinishJson.fingerprint(recipe)}|f=${recipe.layout.formatId}|dt=$identity"
        if (key in inFlight || history.contains(key)) return skip(SkipReason.DUPLICATE)
        if (inFlight.size >= MAX_QUEUE) return skip(SkipReason.QUEUE_FULL)
        if (executor.isShutdown || !active()) return skip(SkipReason.INACTIVE)
        val ticket = generation
        val report47=FinishPending47("legacy:"+java.util.UUID.randomUUID(),uri.toString(),displayName,true)
        FinishProgress47.enqueue(listOf(report47))
        inFlight.add(key)
        listener.onQueued(inFlight.size)
        executor.execute {
            fun checkpoint() = synchronized(this) {
                when {
                    ticket != generation || !enabledProvider() -> throw Stop(SkipReason.CANCELLED)
                    !active() -> throw Stop(SkipReason.INACTIVE)
                    else -> Unit
                }
            }
            val meter47=FinishProgress47.begin(report47)
            val result = runCatching {
                checkpoint()
                listener.onStarted(displayName)
                FinishProgress47.rendering(meter47){
                    publish(uri, displayName, recipe, captured, listener::onWarning, ::checkpoint)
                }
            }
            synchronized(this) {
                inFlight.remove(key)
                result.fold({ dest ->
                    history.edit().putBoolean(key, true).apply()
                    ok++
                    meter47.saved()
                    listener.onFinished(displayName, dest)
                }, { error ->
                    if (error is Stop) {
                        meter47.cancel()
                        skipped++
                        listener.onSkipped(displayName, error.reason)
                    } else {
                        failed++
                        meter47.failed()
                        listener.onFailed(displayName, error)
                    }
                })
                listener.onQueued(inFlight.size)
                finishIfIdle()
            }
        }
    }

    private class Stop(val reason: SkipReason) : Exception()
    @Synchronized fun cancel() {
        generation++
        batchCancelled = downloading
    }
    @Synchronized fun shutdown() { executor.shutdown() }
}
