package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.liveview.video.SystemCoop

/** One ticket owns its one fenced in-flight GPU piece. Hard admission is separate and always wins. */
internal class ReadyWorkBudget(val mode:SystemCoop.Mode,private val streaming14:Boolean=false,
                               private val wide15:Boolean=false,private val paced15:Boolean=false) {
    data class Constraint(val limitCpu:Boolean=false,val limitGpu:Boolean=false)
    private var pixels=if(streaming14)MAX else if(mode==SystemCoop.Mode.FIXED)MAX else 32_768
    private var windowSamples=0
    private var longSamples=0
    private var workSum=0L
    private var recovering=0
    private var stableSmall=0
    private var legacyMean=0L
    private var legacyStable=0

    fun rows(width:Int,backlog:Long,system:Constraint):Int{
        check(width in 1..MAX){ "row wider than bounded work" }
        return maxOf(1,targetPixels(backlog,system)/width)
    }
    fun targetPixels(backlog:Long,system:Constraint):Int=when {
        streaming14&&(recovering>0||backlog>=2||system.limitGpu)->minOf(pixels,24_576)
        streaming14->pixels
        mode==SystemCoop.Mode.FIXED->MAX
        backlog>=3||system.limitGpu||recovering>0->minOf(pixels,24_576)
        else->pixels
    }
    fun paceNs(backlog:Long,system:Constraint):Long=if(streaming14&&backlog<2&&!system.limitGpu&&recovering==0)0L
        else if(mode==SystemCoop.Mode.FIXED)2_000_000L
        else if(backlog>=3||system.limitGpu||recovering>0)5_000_000L else 2_000_000L
    fun late(){
        if(!streaming14&&mode==SystemCoop.Mode.FIXED)return
        windowSamples=0;longSamples=0;workSum=0;legacyStable=0
        stableSmall=0
        pixels=maxOf(MIN,pixels*3/4);recovering=8
    }
    // The monitored Aes shader uses 8x8 workgroups. A fence can take 5–8 ms
    // even for a single row. Requiring three sub-4 ms fences then traps a
    // perfectly healthy stream at one row. Probe another row group gradually,
    // only after two good dispatches without video or system pressure.
    // The final recovery sample may count as the first one. A larger dispatch
    // can never be issued within the recovery window itself.
    fun completeAes(occupiedNs:Long,backlog:Long,system:Constraint):Boolean {
        val healthy = streaming14 && !wide15 && !paced15 && recovering<=1 &&
            backlog < 2 && !system.limitGpu && !system.limitCpu &&
            pixels < MAX && occupiedNs in 1..8_500_000L
        val before=pixels
        complete(occupiedNs)
        if(!healthy || pixels!=before){
            stableSmall=0
            return false
        }
        if(++stableSmall<2)return false
        stableSmall=0
        pixels=minOf(MAX,pixels+minOf(pixels,2*MIN))
        return true
    }
    fun complete(occupiedNs:Long){
        if(occupiedNs<=0)return
        if(streaming14){
            // Per-dispatch elapsed time includes fence and readback. No accumulation of future credits.
            if(recovering>0)recovering--
            if(paced15){
                // Measure envelope including fence and map. A single 9 ms draw
                // is not the same signal as a missed video deadline. Backlog,
                // actual late frames, thermal and lease checks stay independent.
                when {
                    occupiedNs>=16_000_000L -> {
                        pixels=maxOf(MIN,pixels/2); recovering=4; windowSamples=0
                    }
                    occupiedNs>=10_000_000L -> {
                        pixels=maxOf(MIN,pixels*3/4);windowSamples=0
                    }
                    occupiedNs<=6_000_000L&&recovering==0 -> {
                        if(++windowSamples>=2){
                            pixels=minOf(851_968,pixels+65_536);windowSamples=0
                        }
                    }
                    else -> windowSamples=0
                }
                return
            }
            if(occupiedNs>9_000_000L){
                pixels=maxOf(MIN,pixels/2);recovering=4;windowSamples=0
            }else if(occupiedNs<=4_000_000L&&recovering==0){
                // Growth is bounded by both the already leased strip and a hard cap.
                // A slow dispatch, missed frame or decoder backlog still wins immediately.
                if(++windowSamples>=3){
                    pixels=if(wide15)minOf(524_288,pixels+65_536) else minOf(262_144,pixels+32_768)
                    windowSamples=0
                }
            }else windowSamples=0
            return
        }
        if(mode==SystemCoop.Mode.FIXED)return
        if(recovering>0)recovering--
        if(mode==SystemCoop.Mode.LOCAL_CONSERVATIVE){
            // Preserve exact frozen-v2 soft-controller math. Hard thermal/memory/deadline
            // gates, absolute coordinates, precision and RAW strip admission are untouched.
            legacyMean=if(legacyMean==0L)occupiedNs else (legacyMean*7+occupiedNs)/8
            if(occupiedNs>12_000_000L||legacyMean>8_000_000L){
                pixels=maxOf(MIN,pixels*3/4);legacyStable=0
            }else if(recovering==0&&legacyMean<=6_000_000L){
                if(++legacyStable>=20){pixels=minOf(MAX,pixels+8192);legacyStable=0}
            }else legacyStable=0
            return
        }
        // A single wall-time outlier (descheduling, allocation or a completed codec frame)
        // may tell us nothing about steady GPU throughput. Avoid the v2 permanent one-row
        // collapse. Real late/backlog/thermal/memory decisions and hardware fence timeout
        // still take effect immediately, outside this advisory adaptation.
        workSum+=occupiedNs.coerceAtMost(12_000_000L)
        if(occupiedNs>=16_000_000L)longSamples++
        if(++windowSamples<8)return
        if(longSamples>=3||workSum>8L*9_000_000L){
            pixels=maxOf(MIN,pixels*3/4)
        }else if(recovering==0&&longSamples<=1&&workSum<=8L*8_000_000L){
            pixels=minOf(MAX,pixels+8192)
        }
        windowSamples=0;longSamples=0;workSum=0
    }
    companion object{
        private const val MAX=65_536
        private const val MIN=8192
        /** Only advisory reductions. Unknown, invalid and stale never become fake system pressure. */
        fun system(mode:SystemCoop.Mode,reading:SystemCoop.Reading,now:Long):Constraint{
            if(mode!=SystemCoop.Mode.SYSTEM)return Constraint()
            val thermal=reading.thermal.at(now)?.let{it>=.80f}==true
            return Constraint(thermal||reading.cpu.at(now)?.let{it<=12f}==true,
                thermal||reading.gpu.at(now)?.let{it<=15f}==true)
        }
    }
}
