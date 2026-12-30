package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.util.concurrent.Executors

class Exposure89Test {
    @Test fun collector91UsesOptInMainAndRestoresParent() = runBlocking {
        val caller=Thread.currentThread()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { handler ->
            val ui=withContext(handler){Thread.currentThread()}
            assertNotSame(ui,caller)
            flowOf(1).collectPreview91(false,handler){ assertSame(caller,Thread.currentThread()) }
            flowOf(2).collectPreview91(true,handler){
                assertEquals(2,it)
                assertSame(ui,Thread.currentThread())
                withContext(Dispatchers.Default){yield()}
                assertSame(ui,Thread.currentThread())
            }
            assertSame(caller,Thread.currentThread())
        }
        Unit
    }

    @Test fun collector91ConflatesDuringDrawAndDoesNotSurviveCancellation() = runBlocking {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { handler ->
            val flow=MutableStateFlow(0)
            val wait=CompletableDeferred<Unit>()
            val release=CompletableDeferred<Unit>()
            val last=CompletableDeferred<Unit>()
            val received=mutableListOf<Int>()
            val job=launch {
                flow.collectPreview91(true,handler){value->
                    received.add(value)
                    if(value==0){wait.complete(Unit);release.await()}
                    if(value==3)last.complete(Unit)
                }
            }
            withTimeout(5000){
                wait.await()
                flow.value=1;flow.value=2;flow.value=3
                release.complete(Unit)
                last.await()
                job.cancelAndJoin()
            }
            flow.value=4
            withContext(handler){assertEquals(listOf(0,3),received)}
        }
        Unit
    }


    private fun full(ev: Float) = FinishRecipe(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(exposure = ev))))
    private val start = EditorPreviewRequest(full(0f), true, true, 10L, 1L)
    private val lane = Exposure89<Any>()
    private val surface = Any()
    private fun arm(q: EditorPreviewRequest = start) {
        lane.publish(q, surface)
        lane.presented(surface)
    }
    private fun reject(old: EditorPreviewRequest = start, next: FinishRecipe = full(1f), target: Any = surface, t: Long = 20, epoch: Long = 1) {
        val pair = lane.mailbox.value
        assertFalse(lane.offer(old, next, t, epoch, target) { fail("stale install") })
        assertSame(pair, lane.mailbox.value)
    }
    @Test fun firstLatchAndExactClock() {
        lane.publish(start, surface)
        reject()
        lane.presented(surface)
        val old = lane.mailbox.value
        var installed: EditorPreviewRequest? = null
        assertTrue(lane.offer(start, full(1f), 20, 1, surface) {
            assertSame(old, lane.mailbox.value)
            installed = it
        })
        val q = requireNotNull(installed)
        assertSame(q, lane.mailbox.value.first)
        assertEquals(start.copy(recipe = full(1f), clock = 20), q)
        val published = lane.mailbox.value
        val ack = lane.acknowledge(q.recipe, q.epoch, surface)
        assertSame(q, ack)
        lane.publish(ack, surface)
        assertSame(published, lane.mailbox.value)
    }
    @Test fun latestABACoalescesAndRejectsStale() {
        arm()
        val initial = lane.mailbox.value
        assertTrue(lane.offer(start, full(1f), 20, 1, surface) {})
        val b = requireNotNull(lane.mailbox.value.first)
        reject()
        assertTrue(lane.offer(b, full(0f), 30, 1, surface) {})
        assertNotSame(initial, lane.mailbox.value)
        assertNull(lane.acknowledge(b.recipe, 1, surface))
        assertEquals(30L, lane.acknowledge(start.recipe, 1, surface)?.clock)
        reject(b, full(0.5f), t = 40)
        reject(start, full(0.5f), t = 45)
    }
    @Test fun releaseAndUndoRevokeOldDraft() {
        arm()
        assertFalse(lane.cancel())
        assertTrue(lane.offer(start, full(1f), 20, 1, surface) {})
        assertTrue(lane.cancel())
        assertNull(lane.mailbox.value.first)
        reject()
        val undo = start.copy(dragging = false, epoch = 2, clock = 30)
        arm(undo)
        assertNull(lane.acknowledge(full(1f), 1, surface))
        reject(undo, t = 50, epoch = 2)
        reject(start, t = 50)
    }
    @Test fun targetChangeRearmRequiresItsOwnLatch() {
        arm()
        assertTrue(lane.offer(start, full(1f), 20, 1, surface) {})
        val nextSurface = Any()
        lane.publish(start, null)
        assertNull(lane.acknowledge(full(1f), 1, surface))
        lane.publish(start, nextSurface)
        lane.presented(surface)
        reject(target = nextSurface)
        lane.presented(nextSurface)
        reject()
        assertTrue(lane.offer(start, full(1f), 21, 1, nextSurface) {})
    }
    @Test fun sourceDisposalCannotRepublish() {
        arm()
        assertTrue(lane.offer(start, full(1f), 20, 1, surface) {})
        assertTrue(lane.cancel(true))
        arm()
        reject()
        assertNull(lane.mailbox.value.first)
        val side = Exposure89<Any>()
        side.publish(start, surface)
        assertFalse(side.offer(start, full(1f), 30, 1, surface) {})
    }
    @Test fun onlyNeutralFittedPureExposure() {
        arm()
        reject(next = full(0f))
        reject(next = full(Float.NaN))
        reject(next = full(7f))
        reject(t = 10)
        reject(epoch = 2)
        reject(next = full(1f).copy(meta = RecipeMeta(displayName = "x")))
        val nontrivial = start.copy(recipe = full(0f).copy(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(highlights = 20f)))))
        arm(nontrivial)
        reject(nontrivial)
        val zoomed = start.copy(fit = false)
        arm(zoomed)
        reject(zoomed)
    }
}
