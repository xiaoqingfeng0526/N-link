package com.nikonlink.app.camera.liveview.video

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Only selected by an explicitly supplied NLV1 descriptor. No USB detection or protocol guesses. */
internal class Nlv1(
    private val session:Int,
    private val epoch:Int,
    maxSubmit:Int,
    private val sink:(ByteArray,Int,Long,Boolean)->Boolean,
) {
    private val header=ByteArray(36)
    private val fields=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    private val payload=ByteArray(2*1024*1024)
    private val limit=min(65536,maxSubmit)
    private var headerUsed=0;private var remaining=0;private var used=0;private var frameSize=0
    private var seq=0L;private var stamp=0;private var pts=0L;private var idr=false
    private var needIdr=true;private var closed=false
    var frames=0L;private set
    var dropped=0L;private set
    var droppedMissing=0L;private set
    var damaged=0L;private set
    internal var diagnosticDrop:((Long,Long,String)->Unit)?=null
    init {require(session!=0&&epoch!=0&&limit>36)}
    fun close(){closed=true}
    fun finish(){if(headerUsed!=0||remaining!=0||used!=0){closed=true;throw EOFException("NLV1 partial end")};closed=true}
    private fun valid(ok:Boolean){if(!ok){closed=true;throw IOException("NLV1 invalid or stale input")}}
    private fun parse(){
        val incoming=fields.getInt(12).toLong() and 0xffffffffL
        val time=fields.getInt(16);val total=fields.getInt(20);val off=fields.getInt(24)
        val len=fields.getInt(28);val flag=fields.getInt(32)
        valid(fields.getInt(0)==0x31564c4e&&fields.getInt(4)==session&&fields.getInt(8)==epoch)
        valid(incoming>0&&total in 1..payload.size&&off in 0 until total&&len in 1..(limit-36)&&len<=total-off&&flag in 0..1)
        if(off==0){
            valid(incoming>seq)
            if(used!=0){damaged++;needIdr=true}
            if(incoming!=seq+1){droppedMissing+=incoming-seq-1;needIdr=true}
            if(seq==0L)pts=time.toLong() and 0xffffffffL
            else {val dt=time-stamp; valid(dt>0);pts+=dt}
            seq=incoming;stamp=time;frameSize=total;idr=flag==1;used=0
        } else valid(used>0&&off==used&&incoming==seq&&stamp==time&&frameSize==total&&idr==(flag==1))
        remaining=len
    }
    fun feed(bytes:ByteArray,offset:Int=0,length:Int=bytes.size-offset){
        valid(!closed&&offset>=0&&length>=0&&offset<=bytes.size-length)
        var at=offset
        val end=offset+length
        while(at<end){
            if(headerUsed<36){
                val n=min(end-at,36-headerUsed)
                bytes.copyInto(header,headerUsed,at,at+n);at+=n;headerUsed+=n
                if(headerUsed<36)break
                parse()
            }
            val n=min(end-at,remaining)
            bytes.copyInto(payload,used,at,at+n);at+=n;used+=n;remaining-=n
            if(remaining==0){
                headerUsed=0
                if(used==frameSize){
                    val mask=annexAvcTypes(payload,frameSize)
                    val hasIdr=mask and (1 shl 5)!=0
                    // Header flags never override bitstream dependencies. An IDR lacking parameter sets
                    // can neither start the stream nor repair a dropped reference picture.
                    val usable=mask!=0&&hasIdr==idr&&(!idr||(mask and 0x180)==0x180)
                    if(!usable){damaged++;dropped++;needIdr=true;diagnosticDrop?.invoke(pts,seq,"parser-invalid")}
                    else if(needIdr&&!idr){dropped++;diagnosticDrop?.invoke(pts,seq,"parser-wait-idr")}
                    else {
                        frames++
                        needIdr=true
                        needIdr=!sink(payload,frameSize,pts,idr)
                        if(needIdr)dropped++
                    }
                    used=0
                }
            }
        }
    }
    companion object {
        internal fun annexAvcTypes(a:ByteArray,length:Int):Int {
            var i=0;var zeros=0;var mask=0
            while(i<length){
                val b=a[i++].toInt() and 255
                if(b==1&&zeros>=2&&i<length){mask=mask or (1 shl (a[i].toInt() and 31));zeros=0}
                else zeros=if(b==0)zeros+1 else 0
            }
            return mask
        }
    }
}

/** This input is already owned by the authorised caller. No activation/claims/commands here. */
internal fun interface ByteInput { fun open():InputStream }
internal data class Nlv1Descriptor(val session:Int,val epoch:Int,val maxSubmit:Int){
    init {require(session!=0&&epoch!=0&&maxSubmit in 37..65536)}
}

internal enum class MonitorTransfer { UNKNOWN, SDR, HLG, PQ, VENDOR_LOG }
internal enum class MonitorPrimaries { UNKNOWN, BT709, BT2020 }
internal enum class MonitorMatrix { UNKNOWN, BT709, BT2020_NCL }
internal enum class MonitorRange { UNKNOWN, LIMITED, FULL }
internal data class MonitorColor(val transfer:MonitorTransfer=MonitorTransfer.UNKNOWN,
    val primaries:MonitorPrimaries=MonitorPrimaries.UNKNOWN,val matrix:MonitorMatrix=MonitorMatrix.UNKNOWN,
    val range:MonitorRange=MonitorRange.UNKNOWN)
internal enum class VideoCodec { AVC, HEVC, HEVC_MAIN10 }
internal enum class YuvFormat(val bytes:Int) { NV12(1), NV21(1), P010(2) }
internal data class Plane(val offset:Int,val rowStride:Int,val pixelStride:Int)
internal data class VisibleCrop(val x:Int,val y:Int,val width:Int,val height:Int)
internal data class YuvSpec(val width:Int,val height:Int,val format:YuvFormat,val y:Plane,val uv:Plane,
    val crop:VisibleCrop,val byteSize:Int,val color:MonitorColor,val turns:Int=0,val mirrorX:Boolean=false){
    init {
        require(width in 1..4096&&height in 1..4096&&byteSize in 1..(12*1024*1024)&&turns in 0..3)
        require(crop.x>=0&&crop.y>=0&&crop.width in 1..width&&crop.height in 1..height&&
            crop.x<=width-crop.width&&crop.y<=height-crop.height)
        require(y.pixelStride==format.bytes&&uv.pixelStride==2*format.bytes)
        require(color.matrix!=MonitorMatrix.UNKNOWN&&color.range!=MonitorRange.UNKNOWN) // no policy guessing for raw conversion
        val endY=plane(y,width,height)
        val endUv=plane(uv,(width+1)/2,(height+1)/2)
        require(endY<=uv.offset.toLong()||endUv<=y.offset.toLong())
    }
    private fun plane(p:Plane,w:Int,h:Int):Long {
        require(p.offset>=0&&p.rowStride>=w*p.pixelStride&&p.rowStride%p.pixelStride==0)
        val end=p.offset.toLong()+p.rowStride.toLong()*(h-1)+w.toLong()*p.pixelStride
        require(end<=byteSize.toLong())
        return end
    }
}
internal sealed class ShootingVideoSource(val description:String,val size:Pair<Int,Int>) {
    /** No camera commands accompany this source. Binding owner is responsible for prior consent/handshake. */
    class Nlv1Stream(val input:ByteInput,val wire:Nlv1Descriptor,width:Int,height:Int,val replay:Boolean,
        val color:MonitorColor=MonitorColor(),label:String=if(replay)"AVC 夹具回放" else "AVC 专用监看"):
        ShootingVideoSource(label,width to height)
    class RawFrames(val input:ByteInput,val format:YuvSpec,val fps:Int,val loop:Boolean,val replay:Boolean):
        ShootingVideoSource(if(replay)"${format.format} · 文件回放" else "${format.format} 专用监看",if(format.turns%2==0)format.crop.width to format.crop.height else format.crop.height to format.crop.width){
        init{require(fps in 1..60)}
    }
    class EncodedLive(val access:HevcAccessUnits,val codec:VideoCodec,width:Int,height:Int,val color:MonitorColor):
        ShootingVideoSource("HEVC AU · 实时通道",width to height){
        init {require(codec in setOf(VideoCodec.HEVC,VideoCodec.HEVC_MAIN10))}
    }
    class Managed(val provider:CameraMonitorProvider,width:Int,height:Int,label:String):
        ShootingVideoSource(label,width to height)
    /** Explicit synthetic cycle only; uses the original LvFrameDecoder and canvas. */
    class JpegCycle(val path:java.io.File,width:Int,height:Int,val fps:Int):
        ShootingVideoSource("JPEG · 文件回放",width to height){init{require(fps in 1..60)}}
    class EncodedFile(val path:java.io.File,val codec:VideoCodec,width:Int,height:Int,val color:MonitorColor,val loop:Boolean):
        ShootingVideoSource("${codec} 本地回放",width to height)
    init { require(size.first in 1..4096&&size.second in 1..4096) }
}

/** Provider registration is under the caller's existing negotiated authorization, not discovery. */
internal object ShootingVideoInput {
    private data class Binding(val generation:Long,val source:ShootingVideoSource)
    private val shown=kotlinx.coroutines.flow.MutableStateFlow<ShootingVideoSource?>(null)
    val state:kotlinx.coroutines.flow.StateFlow<ShootingVideoSource?> = shown
    // An A → detached → A rebind can be conflated by the source-only StateFlow.
    // Keep that API for existing consumers, but bind the monitor to each ownership lifetime.
    class Route95 internal constructor(val source:ShootingVideoSource?)
    private val routes=kotlinx.coroutines.flow.MutableStateFlow(Route95(null))
    val route:kotlinx.coroutines.flow.StateFlow<Route95> = routes
    private fun publish(source:ShootingVideoSource?){
        if(source!=null||routes.value.source!=null)routes.value=Route95(source)
        shown.value=source
    }
    private var binding:Binding?=null
    private var high=0L
    @Synchronized fun bind(generation:Long,source:ShootingVideoSource){
        require(generation>0&&binding==null)
        binding=Binding(generation,source);high=maxOf(high,generation);publish(source)
    }
    @Synchronized fun select(source:ShootingVideoSource):Long{
        val g=++high
        binding=Binding(g,source);publish(source);return g
    }
    /** A local file copy that completes late must not displace a newer camera lease. */
    @Synchronized fun selectIfCurrent96(expected:Route95,source:ShootingVideoSource):Boolean{
        if(routes.value!==expected)return false
        select(source)
        return true
    }
    @Synchronized fun revoke(generation:Long){
        if(binding?.generation==generation){binding=null;publish(null)}
        else MonitorOwnership.stale.incrementAndGet()
    }
    /** Explicit user return ends the active preview, regardless of who provided it. */
    @Synchronized fun resetIfCurrent62(expected:Route95):Boolean{
        if(routes.value!==expected)return false
        resetLocal()
        return true
    }
    @Synchronized fun resetLocal(){binding=null;publish(null)}
    fun source()=routes.value.source
}
