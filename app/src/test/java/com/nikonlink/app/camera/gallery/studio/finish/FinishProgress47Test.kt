package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class FinishProgress47Test {
    private fun row(name:String)=FinishPending47(name,"content://source/$name","$name.JPG",false)

    @Test fun progressIsMeasuredRowsAndNeverMarksAnUnpublishedFileDone() {
        val p=FinishLedger47()
        p.enqueue(listOf(row("1"),row("2"),row("1")))
        val t=p.begin(row("1"))
        t.stage("人像分析")
        assertNull(p.state.value.current!!.fraction)
        t.rows(257,514)
        assertEquals(.5f,p.state.value.current!!.fraction!!,0f)
        assertEquals(1,p.state.value.running)
        assertEquals(1,p.state.value.queued)
        t.rows(514,514)
        assertEquals(0,p.state.value.done)
        t.stage("写入相册")
        assertNull(p.state.value.current!!.fraction)
        t.saved()
        assertEquals("2",p.state.value.current!!.ticket)
        assertEquals(1,p.state.value.done)
        p.begin(row("2")).cancel()
        assertEquals(1,p.state.value.cancelled)
        assertFalse(p.state.value.active)
    }

    @Test fun moreThanOneHundredAndOutOfOrderCompletions() {
        val p=FinishLedger47()
        val queue=List(130){row(it.toString())}
        p.enqueue(queue)
        val a=p.begin(queue[0]);val b=p.begin(queue[1])
        a.rows(19,100)
        p.enqueue(queue)
        b.failed(true)
        assertEquals(19,p.state.value.current!!.completed)
        assertEquals(130,p.state.value.total)
        assertEquals(128,p.state.value.queued)
        assertEquals(1,p.state.value.paused)
        assertEquals(0,p.state.value.failed)
        p.enqueue(listOf(queue[1]))
        val retry=p.begin(queue[1])
        b.saved()
        assertEquals(2,p.state.value.running)
        retry.saved()
        a.failed()
        assertEquals(1,p.state.value.failed)
        assertEquals(1,p.state.value.done)
    }

    @Test fun retryNeverInheritsFractionOrPreviousCompletion() {
        val p=FinishLedger47()
        val a=p.begin(row("A"))
        a.rows(123,200);a.failed()
        val b=p.begin(row("A"))
        a.saved()
        assertNull(p.state.value.current!!.fraction)
        b.rows(101,100)
        assertNull(p.state.value.current!!.fraction)
        b.saved()
        p.enqueue(listOf(row("B")))
        assertEquals(listOf("B"),p.state.value.items.map{it.ticket})
    }

    @Test fun disappearanceOfQueuedEntriesPreservesOnlyActiveAndIndependentLegacyWork() {
        val p=FinishLedger47()
        p.reconcile(listOf(row("moving"),row("removed")),true)
        p.enqueue(listOf(row("legacy:work")))
        val active=p.begin(row("moving"))
        p.reconcile(emptyList(),false)
        assertEquals(listOf("moving","legacy:work"),p.state.value.items.map{it.ticket})
        active.cancel()
        p.reconcile(listOf(row("moving")),false)
        assertEquals(1,p.state.value.cancelled)
        assertEquals(1,p.state.value.queued)
        assertEquals("legacy:work",p.state.value.current!!.ticket)
    }

    @Test fun pairedWaitHasNoSpinningWorkAndResumesOnce() {
        val p=FinishLedger47()
        val q=row("q")
        val full=row("p")
        p.reconcile(listOf(full.copy(hold="waiting_pair")),true)
        assertFalse(p.state.value.active)
        assertEquals(1,p.state.value.paused)
        p.reconcile(listOf(full,q),true)
        p.begin(q).failed(true)
        p.reconcile(listOf(full.copy(hold="blocked_pair")),false)
        assertFalse(p.state.value.active)
        assertNull(p.state.value.current)
        assertEquals(2,p.state.value.paused)
        assertEquals(0,p.state.value.failed)
        p.reconcile(listOf(full,q),true)
        assertEquals(2,p.state.value.queued)
        p.begin(q).saved()
        p.begin(full).saved()
        assertEquals(2,p.state.value.done)
        assertFalse(p.state.value.active)
    }

    @Test fun renderScopeDoesNotLeakAcrossThreadsOrExceptions() {
        val p=FinishLedger47()
        val a=p.begin(row("A"))
        val b=p.begin(row("B"))
        assertNull(FinishProgress47.current())
        val failure=runCatching {
            FinishProgress47.rendering(a) {
                assertSame(a,FinishProgress47.current())
                val other=java.util.concurrent.FutureTask<Boolean>{ FinishProgress47.current()==null }
                Thread(other).start()
                assertTrue(other.get())
                FinishProgress47.rendering(b) { assertSame(b,FinishProgress47.current()) }
                assertSame(a,FinishProgress47.current())
                error("stop")
            }
        }
        assertEquals("stop",failure.exceptionOrNull()?.message)
        assertNull(FinishProgress47.current())
    }
}
