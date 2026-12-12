package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class FinishPipelineTest : FinishPipeline.Listener {
    private val reasons = CopyOnWriteArrayList<FinishPipeline.SkipReason>()
    private val done = CountDownLatch(1)
    private val completedOne = CountDownLatch(1)
    private val uri = Uri.parse("content://sample/photo")
    private var counts = emptyList<Int>()
    private var enabled = true
    private var raw = false
    private val release = CountDownLatch(1)
    private fun worker() = FinishPipeline(RuntimeEnvironment.getApplication(), { FinishRecipe() },
        { enabled }, { raw }, this, { true }) { input, name, _, _, _, checkActive ->
        check(release.await(10, TimeUnit.SECONDS))
        checkActive()
        check(name != "broken.jpg")
        input
    }
    override fun onQueued(total: Int) {}
    override fun onStarted(name: String) {}
    override fun onFinished(name: String, outputUri: Uri) { completedOne.countDown() }
    override fun onFailed(name: String, error: Throwable) {}
    override fun onSkipped(name: String, reason: FinishPipeline.SkipReason) { reasons.add(reason) }
    override fun onBatchDone(ok: Int, skipped: Int, failed: Int) {
        counts = listOf(ok, skipped, failed)
        if (ok + failed > 0 || skipped > 1) done.countDown()
    }

    @Test fun gateOrderBurstDedupAndFailureIsolation() {
        val q = worker()
        enabled = false
        q.onPhotoDownloaded(uri, "a.mov")
        enabled = true
        q.onPhotoDownloaded(uri, "a.mov")
        q.onPhotoDownloaded(uri, "a.nef")
        raw = true
        q.onPhotoDownloaded(uri, "broken.jpg", 1L)
        q.onPhotoDownloaded(uri, "b.jpg", 1L)
        q.onPhotoDownloaded(uri, "b.nef", 1L)
        repeat(22) { q.onPhotoDownloaded(uri, "$it.jpg", 1L) }
        q.onPhotoDownloaded(uri, "full.jpg", 1L)
        release.countDown()
        assertTrue(done.await(12, TimeUnit.SECONDS))
        q.shutdown()
        assertEquals(listOf(23, 2, 1), counts)
        val next = worker()
        next.onPhotoDownloaded(uri, "b.jpg", 1L)
        next.shutdown()
        assertEquals(listOf("DISABLED", "EXTENSION_NOT_ALLOWED", "NEF_NOT_ENABLED", "DUPLICATE",
            "QUEUE_FULL", "DUPLICATE"), reasons.map { it.name })
    }

    @Test fun cancellationDoesNotPublishOrMarkDone() {
        val q = worker()
        repeat(2) { q.onPhotoDownloaded(uri, "test$it.jpg", 2L) }
        q.cancel()
        release.countDown()
        assertTrue(done.await(12, TimeUnit.SECONDS))
        assertEquals(listOf(0, 2, 0), counts)
        assertTrue(reasons.all { it == FinishPipeline.SkipReason.CANCELLED })
        q.shutdown()
    }

    @Test fun idleGapDoesNotSplitCameraBatchAndCancelCoversLaterDownloads() {
        val q = worker()
        release.countDown()
        q.onPhotoDownloaded(uri, "first.jpg", 42L, batched = true)
        assertTrue(completedOne.await(10, TimeUnit.SECONDS))
        assertTrue(counts.isEmpty())
        q.cancel()
        q.onPhotoDownloaded(uri, "second.jpg", 42L, batched = true)
        q.endTransferBatch()
        assertEquals(listOf(1, 1, 0), counts)
        assertEquals(FinishPipeline.SkipReason.CANCELLED, reasons.single())
        q.shutdown()
    }
}
