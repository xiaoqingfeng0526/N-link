package com.nikonlink.app.camera.liveview

import com.nikonlink.app.capture.BodyMovieState
import com.nikonlink.app.capture.MovieCommand
import com.nikonlink.app.capture.MoviePresentation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AfterB14ControlTest {
    private fun fixture(generation:Long=1)=VerifiedFocusLease(generation,"lens:fixture","MF",
        FocusStep.entries.associateWith { (it.ordinal+7) to (it.ordinal+88) })
    @Test fun unavailable_sends_nothing()=runBlocking {
        var attempted=0
        val q=FocusStepQueue({null},{_,_->attempted++;FocusStepReply.ACKNOWLEDGED})
        assertEquals(FocusStepReply.UNAVAILABLE,q.run(FocusStep.NEAR_SMALL,true))
        assertEquals(0,attempted)
    }
    @Test fun exact_calibration_and_ack_is_not_motion()=runBlocking {
        val sent=ArrayList<Pair<Int,Int>>()
        val verified=fixture()
        val q=FocusStepQueue({verified},{scope,arg->
            assertEquals(verified,scope);sent.add(arg);FocusStepReply.ACKNOWLEDGED
        })
        for(s in FocusStep.entries)assertEquals(FocusStepReply.ACKNOWLEDGED,q.run(s,true))
        assertEquals(FocusStep.entries.map{verified.payloads.getValue(it)},sent)
    }
    @Test fun release_or_changed_session_prevents_next_step()=runBlocking {
        val sent=ArrayList<Long>()
        var verified=fixture();lateinit var q:FocusStepQueue
        q=FocusStepQueue({verified},{lease,_->
            sent.add(lease.session)
            if(sent.size==1)q.stop() else verified=fixture(2)
            FocusStepReply.COMPLETED
        })
        assertEquals(FocusStepReply.STOPPED,q.run(FocusStep.NEAR_LARGE,true))
        assertEquals(FocusStepReply.STOPPED,q.run(FocusStep.FAR_LARGE,true))
        assertEquals(listOf(1L,1L),sent)
    }
    @Test fun timeout_or_rejection_do_not_repeat()=runBlocking {
        var sent=0;var refuse=false
        val q=FocusStepQueue({fixture()},{_,_->sent++;if(refuse)FocusStepReply.REFUSED else {delay(70);FocusStepReply.COMPLETED}},15)
        assertEquals(FocusStepReply.TIMED_OUT,q.run(FocusStep.FAR_SMALL,true))
        refuse=true
        assertEquals(FocusStepReply.REFUSED,q.run(FocusStep.FAR_SMALL,true))
        assertEquals(2,sent)
    }
    @Test fun accepted_recorder_request_is_not_a_body_fact() {
        val start=MoviePresentation(acknowledged=MovieCommand.START)
        assertTrue(start.offersStop);assertFalse(start.actualRecording)
        assertTrue(start.status().contains("机身状态未知"))
        val stop=MoviePresentation(acknowledged=MovieCommand.STOP)
        assertFalse(stop.offersStop);assertFalse(stop.actualRecording)
        assertFalse(stop.status().contains("机身已停止"))
        val actual=MoviePresentation(body=BodyMovieState.RECORDING)
        assertTrue(actual.actualRecording);assertTrue(actual.offersStop)
        val writing=MoviePresentation(body=BodyMovieState.WRITING_CARD)
        assertTrue(writing.busy);assertFalse(writing.actualRecording)
        assertTrue(MoviePresentation(needsReadback=true).busy)
    }
}
