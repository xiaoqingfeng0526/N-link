package com.nikonlink.app.camera.liveview.video

import com.nikonlink.app.camera.liveview.PeakingMask
import com.nikonlink.app.camera.liveview.ZebraMask
import com.nikonlink.app.ui.component.HistogramSampler
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal data class VideoAux(val histogram:Boolean=false,val waveform:Boolean=false,
    val zebraIre:Int?=null,val peaking:Boolean=false,val look:Boolean=false,
    val photoLut47:MonitorLut47?=null, val lookEpoch94:Long=0L,val assistEpoch83:Long=0L) {
    // A sample can be waiting on the UI thread across A→B→A tool changes with
    // an unchanged LUT. Keep a separate sequence, without retiring a valid GL image.
    fun presented83(previous:VideoAux):VideoAux {
        val changed=histogram!=previous.histogram || waveform!=previous.waveform ||
            zebraIre!=previous.zebraIre || peaking!=previous.peaking
        val epoch=previous.assistEpoch83 + if(changed)1L else 0L
        return if(assistEpoch83==epoch)this else copy(assistEpoch83=epoch)
    }
    val measure get()=histogram||waveform||zebraIre!=null||peaking
    val active get()=measure||look
    fun stillApplies94(now:VideoAux)=now.active && lookEpoch94==now.lookEpoch94 &&
        look==now.look && photoLut47===now.photoLut47
}
internal data class VideoAuxSample(val bins:FloatArray?,val overlay:IntArray?,val waveform:IntArray?,
    val width:Int,val height:Int,val lookEpoch94:Long=0L,val assistEpoch83:Long=0L) {
    fun applies83(active:VideoAux) = active.measure && lookEpoch94==active.lookEpoch94 &&
        assistEpoch83==active.assistEpoch83
}

/** Sparse source Y' only. No GPU readback, RGB conversion, LUT or SDR/HDR mapping. */
internal object RawVideoAssist {
    fun sample(b:ByteBuffer,fmt:YuvSpec,req:VideoAux):VideoAuxSample {
        val w=96;val h=54
        val pixels=IntArray(w*h)
        val ten=fmt.format==YuvFormat.P010
        val limited=fmt.color.range==MonitorRange.LIMITED
        val lo=if(limited)if(ten)64 else 16 else 0
        val range=if(limited)if(ten)876 else 219 else if(ten)1023 else 255
        for(j in 0 until h)for(i in 0 until w){
            val u=(i+.5f)/w;val v=(j+.5f)/h
            val x=when(fmt.turns){1->v;2->1-u;3->1-v;else->u}.let{if(fmt.mirrorX)1-it else it}
            val y=when(fmt.turns){1->1-u;2->1-v;3->u;else->v}
            val xx=fmt.crop.x+(x*fmt.crop.width).toInt().coerceIn(0,fmt.crop.width-1)
            val yy=fmt.crop.y+(y*fmt.crop.height).toInt().coerceIn(0,fmt.crop.height-1)
            val idx=fmt.y.offset+yy*fmt.y.rowStride+xx*fmt.y.pixelStride
            val first=b.get(idx).toInt() and 255
            val code=if(ten)(first or ((b.get(idx+1).toInt() and 255) shl 8)) ushr 6 else first
            val gray=((code-lo).toFloat()/range*255).roundToInt().coerceIn(0,255)
            pixels[j*w+i]=0xff000000.toInt() or (gray*0x00010101)
        }
        return analyze(pixels,w,h,req)
    }
    fun analyze(pixels:IntArray,w:Int,h:Int,req:VideoAux):VideoAuxSample {
        val bins=if(req.histogram)HistogramSampler.sample(pixels,pixels.size,false) else null
        val wave=if(req.waveform)IntArray(w*64).also{masked->
            for(i in pixels.indices){val j=(63-(com.nikonlink.app.camera.liveview.PseudoColorLut.lumaOf(pixels[i]) shr 2))*w+(i%w);masked[j]=(masked[j]+1).coerceAtMost(14)}
            for(i in masked.indices)if(masked[i]!=0)masked[i]=((40+masked[i]*14) shl 24) or 0x00ddf3ff
        }else null
        val overlay=req.zebraIre?.let{ZebraMask.overlay(pixels,w,h,it)}
            ?:if(req.peaking)IntArray(pixels.size) else null
        if(req.peaking&&overlay!=null){
            val peak=PeakingMask(w,h);peak.mark(pixels)
            for(i in pixels.indices)if(pixels[i]==PeakingMask.DEFAULT_COLOR&&overlay[i]==0)overlay[i]=0xbbff3b30.toInt()
        }
        return VideoAuxSample(bins,overlay,wave,w,h,req.lookEpoch94,req.assistEpoch83)
    }
}

