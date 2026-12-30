package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import android.os.PowerManager

/** A planning hint only, before the decoder owns any window.  Never renders,
 * reserves a lease, overrides a caller's bandRows or retries a partial file. */
internal object JpegPacket76 {
    private const val M=1048576L
    data class Pressure(val available:Long,val low:Boolean,val thermal:Int,val held:Long,
                        val status:QueuedMonitorPressure,val backlog:Long,val slots:Int)
    data class Cost(val graph:ExportPressure.RenderBudget,val heap:Long,val spool:Long)
    enum class Decision { WIDE, STANDARD, ORIGINAL }
    data class Choice(val rows:Int,val decision:Decision)

    private fun eligible(w:Int,h:Int,orientation:Int,r:FinishRecipe,t:ExportPerf.Trace):Boolean {
        if(orientation !in 0..1 || w !in 1..8256 || h !in 1..8256 ||
            maxOf(w,h)<=2560 || w.toLong()*h>192*M/4 || ExportRaster.beyondJpeg(w,h) ||
            !GlobalJpeg56.active(r) || t.variant!="F" || t.bandRows!=null ||
            t.value("jpegPersisted56")!=1L || t.value("pair50Prepare")!=1L ||
            t.value("pair49Depth")!=2L || t.value("jpegLookSpool17")!=1L ||
            t.review04SameCpuMixed)return false
        val c=r.color
        val v=c.detail
        if(c.source!=ColorSource.CUBE || !c.cubeSha256.matches(Regex("[a-fA-F0-9]{64}")) ||
            !JpegLook15.eligible(c.copy(adjust=c.adjust.copy(basic=BasicAdjust()))) ||
            v.clarity==0f || v.texture!=0f || v.denoise!=0f || v.colorNoise!=0f || v.dehaze!=0f ||
            !r.photoLocal.optics.neutral || r.photoLocal.repairs.isNotEmpty())return false
        val masks=r.photoLocal.masks
        if(masks.any{it.kind!=LocalMaskKind.LINEAR || it.spatial || it.raster!=null || it.strokes.isNotEmpty()})return false
        // Must have a real post pass; avoid constructing its tables just to test this.
        return !c.develop.neutral || !c.finishing.neutral || masks.any{it.affectsPixels}
    }

    /** Conservative ceiling for the normal planner at its first (largest tile)
     * choice.  Includes decoder context in extra, temporary disk exact size,
     * actual pair/repair reserves and the supported post shader's table cap. */
    fun cost(w:Int,h:Int,rows:Int,r:FinishRecipe,t:ExportPerf.Trace,extra:Long):Cost? {
        if(w !in 1..8256 || h !in 1..8256 || rows !in listOf(96,112) ||
            h<=rows || extra !in 0L..(1024*M) || w.toLong()*h>192*M/4)return null
        val cells=w.toLong()*rows
        val peak=JpegStreaming.planned(w,h,r,Long.MAX_VALUE,rows,"F",exactGuidedRolling=true)?:return null
        if(!peak.rolling || peak.rows!=rows)return null
        val window=WindowPlan15.plan(w,h,rows,Long.MAX_VALUE)?:return null
        if(t.value("guideSchedule51")!=0L && GuideAhead51.plan(w,h,rows,32,peak.peakBytes)==null)return null
        val mixer=if(!t.disableP4MixerMemo&&!r.color.develop.neutral)LumenColor.EXACT_MIXER_BYTES else 0L
        val guide=GuidedBandTone.WORKING_BYTES + JpegLook15.BYTES
        val spoolScratch=4L*w*(rows+1L)+4L*h+(64L shl 10)
        var managed=peak.peakBytes+extra+window.reserve+guide+mixer+spoolScratch+
            PairColor48.workingExtra(w,rows)+guide+12L*cells+4*M
        val repair=12L*cells+4*M
        if(t.value("jpegRepair20")==1L){
            if(repair>32*M)return null
            managed+=repair
            if(t.value("repair54Request")==1L){
                val next=RepairQueue54.extraBytes(cells)
                if(!RepairQueue54.fits(managed,next,Long.MAX_VALUE))return null
                managed+=next
                if(t.value("spool75Request")==1L){
                    val reserve=JpegSpool75.extra(cells)
                    if(!JpegSpool75.fits(managed,reserve,Long.MAX_VALUE))return null
                    managed+=reserve
                }
            }
        }
        val detail=r.color.detail
        val pad=detail.margin(minOf(w,h),1f)
        val stencil=ExportPressure.stencilBytes(w,h,rows,pad,detail.sharpness>0f)
        val tile=16L*minOf(w,peak.columns+2*pad)*minOf(h,rows+2*pad)
        val gpu=8L*cells + 4L*4_000_000 + maxOf(stencil,tile) + PairColor48.gpuExtra(w,rows)+8L*cells+4*M
        val graph=ExportPressure.RenderBudget(managed,gpu)
        return Cost(graph,managed+24*M,4L*w*h)
    }

    private fun fits(cost:Cost,heap:Long,freeDisk:Long,s:Pressure):Boolean {
        val g=cost.graph
        return heap>=cost.heap && freeDisk>=cost.spool+512*M &&
            s.thermal in 0 until PowerManager.THERMAL_STATUS_MODERATE &&
            !s.low && s.slots>=2 && s.backlog==0L &&
            (s.status==QueuedMonitorPressure.PASSIVE || s.status==QueuedMonitorPressure.READY) &&
            s.available>=g.total+384*M && ExportPressure.fitsGraph(s.available,s.held,g,s.low,s.thermal)
    }

    fun choose(requested:Int,original:Int,w:Int,h:Int,orientation:Int,recipe:FinishRecipe,
               trace:ExportPerf.Trace,extra:Long,heap:Long,freeDisk:Long,s:Pressure):Choice {
        val ordinary=Choice(original,Decision.ORIGINAL)
        if(requested!=112 || original!=96 || !eligible(w,h,orientation,recipe,trace))return ordinary
        for(n in intArrayOf(112,96)){
            val cost=cost(w,h,n,recipe,trace,extra)?:continue
            if(fits(cost,heap,freeDisk,s))return Choice(n,if(n==112)Decision.WIDE else Decision.STANDARD)
        }
        return ordinary
    }

    fun select(file:File,t:ExportPerf.Trace,original:Int,w:Int,h:Int,orientation:Int,
               r:FinishRecipe,extra:Long):Int{
        val dir=file.parentFile?:return original
        val disk=try{dir.usableSpace}catch(_:SecurityException){0L}
        val selected=choose(112,original,w,h,orientation,r,t,extra,RenderMemory.remainingHeap(),
            disk,ExportPressure.packetPressure76())
        t.count("packet76"+selected.decision.name,1L)
        return selected.rows
    }
}
