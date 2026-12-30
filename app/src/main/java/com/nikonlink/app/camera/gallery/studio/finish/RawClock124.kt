package com.nikonlink.app.camera.gallery.studio.finish

/** Sparse per-ticket intervals in the same monotonic clock, never a sum of nested timers.
 * A retry has its own interval. Oversize logs explicitly invalidate timing. */
internal class RawClock124 {
    private val spans=ArrayList<String>(7)
    private var lost=0
    fun add(name:String,begin:Long,end:Long){
        val stage=when(name){
            "raw12AheadDecodeAndSpool"->"ahead"
            "raw12DraftReadWall"->"draft"
            "portrait12AesSeedPrepareWall"->"seed"
            "portrait12FinalBinderPrepareWall"->"binder"
            "rawGlobalGuide"->"guide"
            "renderAndEncodeLoopWall"->"encode"
            "compact124Wall"->"trim"
            else->return
        }
        synchronized(this){
            if(spans.size>=16||end<begin)lost++ else spans.add("$stage:$begin:$end")
        }
    }
    @Synchronized fun report()="lost=$lost intervals="+spans.joinToString(",")
    companion object {
        val metrics=listOf("raw12DraftReadWall","raw26HalfReadAndDecode","raw12AheadDecodeAndSpool",
            "portrait12AesSeedPrepareWall","portrait12FinalBinderPrepareWall","compact124Wall",
            "portrait12AesSeedModelAndFieldWall","portrait12FinalBinderModelAndFieldWall",
            "portrait12FinalBinderNeutralDecodeWall","draft123VerifyWall",
            "rawGlobalGuide","r04GuideLookCpu","aesQuantGuardCpu","raw12NativeExactSparse",
            "raw12GuideOwnedSourceRead","aesGpuRead","aesGpuFence","raw15PrefetchWait","raw12NativeGuideAccumulate",
            "renderAndEncodeLoopWall","rawGuideGpuAuditOverall","rawGuideSelectiveCpu",
            "raw12FinalPackedOpaqueValidation","encodeRows","aesLookSpoolRead","aesLookSpoolWrite")
    }
}
