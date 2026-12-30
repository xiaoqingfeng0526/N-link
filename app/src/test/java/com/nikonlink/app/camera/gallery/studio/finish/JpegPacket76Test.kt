package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Test

class JpegPacket76Test {
    private val color=ColorLayer(source=ColorSource.CUBE,cubePath="test",cubeSha256="a".repeat(64),
        adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
        develop=DevelopColor(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),CurvePoint(.28f,.18f),CurvePoint(.72f,.81f),CurvePoint(1f,1f))))
            .with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)),
        detail=DevelopDetail(clarity=18f,sharpness=22f),finishing=DevelopFinish(vignette=-15f,grain=12f))
    private val recipe=FinishRecipe.fresh63().copy(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94),
        photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
    private val ok=JpegPacket76.Pressure(4L shl 30,false,0,0,QueuedMonitorPressure.READY,0,2)
    private val wide=JpegPacket76.Choice(112,JpegPacket76.Decision.WIDE)
    private val standard=JpegPacket76.Choice(96,JpegPacket76.Decision.STANDARD)
    private val ordinary=JpegPacket76.Choice(96,JpegPacket76.Decision.ORIGINAL)
    private fun trace(recipe:FinishRecipe=this.recipe,variant:String="F",band:Int?=null)=
        ExportPerf.Trace(variant,bandRows=band).also {
            GlobalJpeg56.schedule(it,recipe)
            it.maximum("guideSchedule51",2)
            it.maximum("repair54Request",1)
        }
    private fun extra(w:Int,h:Int)=8L*w*minOf(h,64)
    private fun pick(heap:Long=1L shl 30,disk:Long=4L shl 30,pressure:JpegPacket76.Pressure=ok,
                     w:Int=5504,h:Int=8256,exif:Int=1,request:Int=112,old:Int=96,
                     r:FinishRecipe=recipe,t:ExportPerf.Trace=trace(r))=
        JpegPacket76.choose(request,old,w,h,exif,r,t,extra(w,h),heap,disk,pressure)
    private fun cost(w:Int,h:Int,n:Int,t:ExportPerf.Trace=trace())=
        checkNotNull(JpegPacket76.cost(w,h,n,recipe,t,extra(w,h)))

    @Test fun unchangedWhenNotRequested(){
        check(pick(request=96)==ordinary)
        check(pick(t=trace(band=96))==ordinary)
        check(pick(t=trace(variant="F-resume"))==ordinary)
        check(pick(request=64,old=64)==ordinary.copy(rows=64))
        check(pick(t=ExportPerf.Trace("F"))==ordinary)
    }
    @Test fun budgetOnlyFallsBackBeforeWork(){
        for((w,h) in listOf(5504 to 8256,6000 to 4000,8256 to 5504,3727 to 5601)){
            val a=cost(w,h,96)
            val b=cost(w,h,112)
            println("packet76 "+w+"x"+h+" standard="+a+" wide="+b)
            check(b.heap>a.heap)
            check(pick(heap=b.heap,w=w,h=h)==wide)
            check(pick(heap=b.heap-1,w=w,h=h)==standard)
            check(pick(heap=a.heap,w=w,h=h)==standard)
            check(pick(heap=a.heap-1,w=w,h=h)==ordinary)
            check(pick(heap=0,w=w,h=h)==ordinary)
            check(pick(disk=b.spool+(512L shl 20)-1,w=w,h=h)==ordinary)
            check(pick(disk=b.spool+(512L shl 20),w=w,h=h)==wide)
            if(b.graph.total>a.graph.total){
                val lower=ok.copy(available=b.graph.total+(384L shl 20)-1)
                check(pick(w=w,h=h,pressure=lower)==standard)
            }
        }
    }
    @Test fun realNarrowWindowPreserved(){
        val budget=96_721_952L
        fun with(n:Int)=JpegStreaming.planned(5504,8256,recipe,budget,n,"F",exactGuidedRolling=true)
        check(with(96)?.rows==96&&with(112)==null)
        check(pick(heap=budget)==ordinary)
    }
    @Test fun rejectsPressureWithoutChangingLegacyRows(){
        check(pick(pressure=ok.copy(status=QueuedMonitorPressure.PASSIVE))==wide)
        for(p in listOf(ok.copy(low=true),ok.copy(thermal=2),ok.copy(thermal=3),ok.copy(thermal=-1),
            ok.copy(available=1),ok.copy(backlog=-1),ok.copy(backlog=1),ok.copy(held=1),
            ok.copy(status=QueuedMonitorPressure.LATE),ok.copy(status=QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED),
            ok.copy(slots=1)))check(pick(pressure=p)==ordinary)
    }
    @Test fun exifSizeAndFormat(){
        check(pick(exif=0)==wide)
        for(o in listOf(-1,2,3,4,5,6,7,8,9))check(pick(exif=o)==ordinary)
        check(pick(w=8256,h=6100)==ordinary)
        check(pick(w=8280,h=5520)==ordinary)
        check(pick(w=2048,h=1536)==ordinary)
        check(pick(w=8192,h=8)==ordinary)
        check(pick(w=0,h=4000)==ordinary)
        check(pick(w=Int.MAX_VALUE,h=Int.MAX_VALUE)==ordinary)
        check(pick(r=recipe.copy(export=recipe.export.copy(ultraHdr=true)))==ordinary)
        check(pick(r=recipe.copy(color=color.copy(adjust=Adjust())))==ordinary)
    }
    @Test fun noPostOrUnrelatedDetail(){
        val none=recipe.copy(color=color.copy(develop=DevelopColor(),finishing=DevelopFinish()),photoLocal=PhotoLocal())
        check(pick(r=none)==ordinary)
        check(pick(r=recipe.copy(color=color.copy(cubeSha256="incomplete")))==ordinary)
        for(v in listOf(color.detail.copy(denoise=3f),color.detail.copy(texture=3f),color.detail.copy(colorNoise=2f))){
            val r=recipe.copy(color=color.copy(detail=v))
            check(trace(r).value("pair50Prepare")==1L)
            check(pick(r=r)==ordinary)
        }
    }
    @Test fun optionalReadIsChargedBeforeApproving(){
        val t=trace().also{it.maximum("spool75Request",1)}
        val old=cost(5504,8256,112)
        val next=cost(5504,8256,112,t)
        check(next.heap-old.heap==JpegSpool75.extra(5504L*112))
        check(pick(heap=old.heap,t=t)!=wide)
        check(pick(heap=next.heap,t=t)==wide)
    }
}
