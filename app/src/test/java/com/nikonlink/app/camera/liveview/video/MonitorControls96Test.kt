package com.nikonlink.app.camera.liveview.video

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class MonitorControls96Test {
    private val hlg=MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED)
    private val pq=hlg.copy(transfer=MonitorTransfer.PQ)
    private val fake=File("never-opened")
    private fun clip(c:MonitorColor)=ShootingVideoSource.EncodedFile(fake,VideoCodec.HEVC_MAIN10,16,16,c,false)
    private fun yuv(c:MonitorColor,f:YuvFormat=YuvFormat.P010):ShootingVideoSource.RawFrames {
        val n=f.bytes
        val spec=YuvSpec(16,16,f,Plane(0,16*n,n),Plane(256*n,16*n,2*n),VisibleCrop(0,0,16,16),384*n,c)
        return ShootingVideoSource.RawFrames(ByteInput{error("no file reads")},spec,30,false,true)
    }
    private fun options(src:ShootingVideoSource,out:String?,hlg:Boolean=true,pq:Boolean=true,variant:String="AUTO",frames:Long=1)=
        MonitorControls96.resolve(src,variant,hlg,pq,out,null,frames)
    @Test fun directJpegAndUnknownNeverOfferDecodedVideoControls(){
        for((s,out) in listOf(ShootingVideoSource.JpegCycle(fake,16,16,30) to "SDR",
            clip(MonitorColor()) to "Surface output; source transfer unknown",
            clip(hlg) to "AVC IP · Surface")){
            val c=options(s,out)
            assertTrue(c.choices.isEmpty())
            assertFalse(c.assist||c.lut)
        }
    }
    @Test fun ordinaryAvcNeedsConfirmedSdrAndFrames(){
        val s=ShootingVideoSource.Nlv1Stream(ByteInput{error("no file reads")},Nlv1Descriptor(1,1,128),16,16,true,
            MonitorColor(transfer=MonitorTransfer.SDR))
        val c=options(s,"SDR Surface")
        assertTrue(c.assist&&c.lut)
        assertFalse(c.hdr||MonitorChoice96.AUTO in c.choices)
        assertFalse(options(s,"SDR Surface",frames=0).lut)
        assertFalse(options(s,"SDR codec tone map requested").lut)
        assertFalse(options(s,"视频信号不匹配").assist)
    }
    @Test fun p010DoesNotImplyHdrOrIllustrateRawSensorData(){
        val s=yuv(hlg)
        val c=options(s,"BT.2020 HLG EGL tagged RGB10A2 Surface")
        assertTrue(c.hdr&&c.assist&&!c.lut&&MonitorChoice96.AUTO in c.choices)
        val fallback="High-precision YUV, experimental SDR tone map to RGB8"
        val glMiss=options(s,fallback)
        assertTrue(glMiss.assist&&!glMiss.lut&&MonitorChoice96.AUTO !in glMiss.choices)
        val forced=options(s,fallback,variant="SDR")
        assertTrue(!forced.hdr&&MonitorChoice96.AUTO in forced.choices)
        assertFalse(options(s,fallback,hlg=false).hdr)
        for(source in listOf(yuv(pq),yuv(hlg,YuvFormat.NV12),yuv(hlg,YuvFormat.NV21),yuv(hlg.copy(transfer=MonitorTransfer.SDR)))){
            val r=options(source,fallback)
            assertTrue(!r.hdr&&!r.lut&&r.assist&&MonitorChoice96.AUTO !in r.choices)
        }
    }
    @Test fun encodedPqRequiresHdr10RatherThanHlgOnly(){
        val m="HDR Surface requested; presentation depends on actual display"
        assertFalse(options(clip(pq),m,pq=false).hdr)
        assertTrue(options(clip(pq),m,hlg=false).hdr)
        assertFalse(options(clip(hlg),m,hlg=false).hdr)
        assertFalse(options(clip(hlg),m).assist)
        val mapped=options(clip(pq),"SDR codec tone map requested",variant="SDR")
        assertTrue(mapped.assist&&!mapped.lut)
        assertFalse(MonitorChoice96.AUTO.label.contains("已"))
    }
}
