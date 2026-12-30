package com.nikonlink.app.capture

import com.nikonlink.app.camera.gallery.IntakeWire

/** Distinguishes statements from the body from the Android app's command acknowledgement. */
internal enum class BodyMovieState { UNKNOWN, STOPPED, RECORDING, WRITING_CARD }
internal enum class MovieCommand { START, STOP }

internal data class BodyMovieReadback(val session:IntakeWire,val revision:Long,val state:BodyMovieState)
internal class MovieReadback(private val session:IntakeWire,private var verifyAvailable:Boolean) {
    var latest:BodyMovieReadback?=null
        private set
    var pending:MovieCommand?=null
        private set
    private var blockedUntilReadRevision:Long?=null
    @Synchronized fun observe(value:BodyMovieReadback):Boolean {
        if(value.session!=session||value.revision<=(latest?.revision?:-1))return false
        latest=value
        verifyAvailable=true
        val barrier=blockedUntilReadRevision
        if(barrier!=null&&value.revision>barrier&&value.state!=BodyMovieState.UNKNOWN)blockedUntilReadRevision=null
        return true
    }
    @Synchronized fun awaitingReadback():Boolean = blockedUntilReadRevision!=null
    @Synchronized fun begin(explicit:MovieCommand,legacyCommandAllowed:Boolean):Boolean {
        if(pending!=null||blockedUntilReadRevision!=null)return false
        val state=latest?.state?:BodyMovieState.UNKNOWN
        val allowed=when(state) {
            BodyMovieState.RECORDING -> explicit==MovieCommand.STOP
            BodyMovieState.STOPPED -> explicit==MovieCommand.START
            BodyMovieState.WRITING_CARD -> false
            BodyMovieState.UNKNOWN -> !verifyAvailable&&legacyCommandAllowed
        }
        if(allowed)pending=explicit
        return allowed
    }
    // An ambiguous reply or timeout never synthesizes a body state and blocks retransmission.
    @Synchronized fun finish(uncertain:Boolean){
        if(pending!=null&&uncertain)blockedUntilReadRevision=latest?.revision?:-1
        pending=null
    }
}
