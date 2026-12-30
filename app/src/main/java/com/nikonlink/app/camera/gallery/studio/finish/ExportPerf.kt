package com.nikonlink.app.camera.gallery.studio.finish

/** Per-render opt-in from internal instrumentation, not persisted or settable via production IPC. */
internal object ExportPerf {
    private val local = ThreadLocal<Trace>()
    class Trace(val variant: String, val scanline: ((IntArray,Int,Int)->Unit)? = null, val bandRows:Int?=null,val slots:Int=0,val disableP4MixerMemo:Boolean=false) {
        /** BR12 exact reference A/B only until real Android pixel and memory qualification. */
        @Volatile var portraitBoundSeg12:Boolean=false
        @Volatile var portraitNarrowBands12:Boolean=false
        @Volatile var portraitNeutralReuse12:Boolean=false
        @Volatile var portraitNeutralProof12:Boolean=false
        @Volatile var portraitLockedDraft12:Boolean=false
        private val portraitNonce12 by lazy { java.util.UUID.randomUUID().toString().replace("-","") }
        internal fun portraitProofKey12():String?=if(portraitNeutralProof12)portraitNonce12 else null

        // An internal companion can opt in per ticket, never a persisted or default capability.
        internal var review04ExactCpuMask = false
        internal var review04ExactRawGuide = false
        internal var review04CachedGuideRows = false
        internal var review04SameCpuMixed = false
        @Volatile internal var audit79:AesGuard79?=null
        internal var aesBandGpu = false
        internal var aes11OwnerOverride:Boolean? = null
        internal var aes11DualSlot=false
        internal var aesReadyOverride:Boolean?=null
        internal var aesReadyQuantMilliCode = -1
        internal var aesForceCpu=false
        internal var aesReusePortraitField=false
        internal var aesGpuPass = "Standalone"
        internal var aesReadyTestLowMemoryAfter = 0
        internal var aesMonitorJoinLease = true
        internal var aesReadyFaultAfter = 0
        internal var aesReadyLateAfter = 0
        internal var discardScanlineAttempt:(()->Unit)?=null
        internal var aesRawSpool = false
        internal var aesRawGuideAudit = false
        internal var aesRawGuideUse = false
        // S1 isolated A/B: none of these diagnostics are recipe or fixture identity checks.
        internal var raw12ReuseGuideBuffers = false
        internal var raw12KeepGuideProgress = false
        internal var raw12FusePhotographyCube = false
        internal var raw12GuardBitset = false
        internal var raw12NativeSparseGuard = false
        internal var raw18DirectPrefix = false // same package opt-in only; never a preview/default route
        internal var portrait512ShadowApkPin19:String?=null // explicit photo-lab shadow; no replay opt in
        internal var raw12NativeGuideStats = false
        internal var raw12SelectiveScalar = false
    internal var raw25BasicSparseGamut = false  // isolated true-RAW diagnostic only
        internal var raw12VerifiedPhotoDecimal = false
        internal var raw12BandsPacked = 0 // 0=old, 1=guide+spool share, 2=packed final, 3=both
        // Experiment only. Nonzero model budget is explicit for the qualified CPU portrait route.
        internal var raw12AheadPortraitNativeBytes = 0L
        internal var suppressOrdinaryRaw12 = false
        internal var aesRawGuardLinearLsb = 1
        internal var aesInjectGpuFailure = false
        @Volatile internal var clock124:RawClock124?=null
        internal fun timed124(label:String,start:Long,end:Long=System.nanoTime()){
            time(label,end-start)
            clock124?.add(label,start,end)
        }
        @Synchronized internal fun elapsed125(key:String):Long=ns[key]?:-1L
        @Synchronized internal fun summary124():String=RawClock124.metrics.joinToString(" "){
            it+"="+(ns[it]?:-1L)
        }
        private val ns = LinkedHashMap<String, Long>()
        private val counts = LinkedHashMap<String, Long>()
        init { require(variant in setOf("A", "B", "C", "C-fail", "D", "D-fail", "E", "E-fail", "F", "F-fail", "F-fft", "F-pair","F-coal", "F-resume","F-resume-fail", "F-lut","F-mip2","F-mip4","F-local","F-local-nomemo","F-local-gpu","F-local-gpu-fail") && slots in 0..3 && (bandRows==null||bandRows in 8..128)) }
        @Synchronized internal fun time(label: String, delta: Long) { ns[label] = (ns[label] ?: 0L) + delta }
        @Synchronized internal fun count(label: String, delta: Long) { counts[label] = (counts[label] ?: 0L) + delta }
        @Synchronized internal fun measuredNanos(label:String):Long?=ns[label]
        @Synchronized internal fun value(label:String)=counts[label]?:0L
        @Synchronized internal fun maximum(label:String,value:Long){ counts[label]=maxOf(counts[label]?:0L,value) }
        @Synchronized fun describe(): String =
            "variant=$variant stageNs=$ns counts=$counts"+(portraitProofKey12()?.let{" portraitProofKey12="+it}?:"")
    }
    fun current(): Trace? = local.get()
    inline fun <T> aesPhase(trace:Trace?,label:String,run:()->T):T {
        if(trace==null)return run()
        val old=trace.aesGpuPass
        trace.aesGpuPass=label
        try{return run()}finally{trace.aesGpuPass=old}
    }
    fun <T> record(trace: Trace, run: () -> T): T {
        val before=local.get(); local.set(trace)
        try { return run() } finally { if(before==null) local.remove() else local.set(before) }
    }
    inline fun <T> wallAndOwnerCpu(trace:Trace?,label:String,run:()->T):T{
        if(trace==null)return run()
        val wall=System.nanoTime();val cpu=android.os.Debug.threadCpuTimeNanos()
        try{return run()}finally{
            trace.timed124(label,wall)
            val end=android.os.Debug.threadCpuTimeNanos()
            if(cpu>=0&&end>=cpu)trace.time(label+"OwnerCpu",end-cpu)
        }
    }
    inline fun <T> measure(trace: Trace?, label: String, run: () -> T): T {
        if(trace==null) return run()
        val start=System.nanoTime()
        try { return run() } finally { trace.timed124(label,start) }
    }
}
