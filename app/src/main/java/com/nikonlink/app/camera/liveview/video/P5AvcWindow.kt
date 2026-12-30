package com.nikonlink.app.camera.liveview.video

/** Exact diagnostics for the already negotiated AVC replay. Default has no trace owner. */
internal object P5AvcWindow {
    @Volatile private var current:Window?=null
    fun begin() {
        check(current==null)
        current=Window(System.nanoTime())
    }
    fun end():String {
        val w=current?:return "no-window"
        current=null
        return w.close()
    }
    fun cancel(){current=null}
    fun offered(pts:Long){current?.offered(pts,System.nanoTime())}
    fun accepted(pts:Long,nanos:Long){current?.accepted(pts,nanos)}
    fun rendered(pts:Long,acceptNs:Long,now:Long){current?.rendered(pts,acceptNs,now)}
    private class Window(private val first:Long) {
        private val offered=HashSet<Long>()
        private val accepted=HashSet<Long>()
        private val observed=HashSet<Long>()
        private val samples=LongArray(65_536)
        private var n=0;private var callbacks=0;private var noClock=0
        private var previous=0L;private var worst=0L;private var closed=false
        @Synchronized fun offered(pts:Long,t:Long){if(!closed&&t>=first)offered.add(pts)}
        @Synchronized fun accepted(pts:Long,t:Long){if(!closed&&t>=first)accepted.add(pts)}
        @Synchronized fun rendered(pts:Long,arrival:Long,t:Long){
            if(closed||t<first)return
            callbacks++
            observed.add(pts)
            if(previous>0&&t>previous)worst=maxOf(worst,t-previous)
            previous=t
            if(arrival in 1..t){
                if(n<samples.size)samples[n]=t-arrival
                n++
            }else noClock++
        }
        @Synchronized fun close():String{
            val t=System.nanoTime()
            closed=true
            val sorted=samples.copyOf(minOf(n,samples.size)).sortedArray()
            fun at(q:Double)=if(sorted.isEmpty())0.0 else sorted[(sorted.lastIndex*q).toInt()]/1e6
            return "wallMs="+(t-first)/1e6+" uniqueParserOffered="+offered.size+
                " uniqueCodecAccepted="+accepted.size+" uniqueRendered="+observed.size+" callbacks="+callbacks+
                " offeredNotAcceptedInWindow="+offered.count{it !in accepted}+
                " acceptedNotRenderedByWindowEnd="+accepted.count{it !in observed}+
                " renderedNotOfferedInWindow="+observed.count{it !in offered}+
                " acceptedToCallbackN="+n+" latencyOverflow="+(n-sorted.size)+" unmatchedCallback="+noClock+
                " windowP95Ms="+at(.95)+" windowP99Ms="+at(.99)+" windowMaxGapMs="+worst/1e6
        }
    }
}
