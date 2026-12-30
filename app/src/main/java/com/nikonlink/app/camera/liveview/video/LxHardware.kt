package com.nikonlink.app.camera.liveview.video

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecProfileLevel as AVC
import android.media.MediaCodecList
import android.media.MediaFormat
import android.view.Surface
import java.io.IOException

/** null capacity means declarations only. A descriptor never implies an opened decoder. */
internal data class LxAvailability(val mode:LxMode,val decoders:List<String>,val lower:List<LxMode>,
                                   val capacity:Int?,val reason:String?,val slotBytes:Int?=null) {
    // Null until the current decoder actually returns an input slot. A smaller
    // slot is a refusal to start this binding, not permission to truncate the AU.
    fun observed(slot:Int?,failure:String?=null):LxAvailability {
        require(slot==null || slot>=0)
        val why=failure ?: if(slot!=null && slot<mode.maxAu)"解码输入槽小于协商上限" else reason
        return copy(capacity=slot?.let{minOf(it,mode.maxAu)},reason=why,slotBytes=slot)
    }
}
internal class Lx65Source(val binding:LxBinding,val mode:LxMode,val input:ByteInput?,
                          val files:LxFile,val report:(LxAvailability)->Unit,
                          val event:(String)->Unit,val live:LxLive87?):
    ShootingVideoSource(if(live==null)"LX65 · AVC IP 本地回放" else "LX65 · AVC IP USB",mode.width to mode.height) {
    init { require((input==null) != (live==null)) }
    constructor(binding:LxBinding,mode:LxMode,input:ByteInput,files:LxFile,
                report:(LxAvailability)->Unit={},event:(String)->Unit={}):
        this(binding,mode,input,files,report,event,null)
}

internal object LxHardware {
    private const val MIME=MediaFormat.MIMETYPE_VIDEO_AVC
    private fun level(m:LxMode)=when(m.levelIdc){
        30->AVC.AVCLevel3;31->AVC.AVCLevel31;32->AVC.AVCLevel32
        40->AVC.AVCLevel4;41->AVC.AVCLevel41;42->AVC.AVCLevel42
        50->AVC.AVCLevel5;51->AVC.AVCLevel51;52->AVC.AVCLevel52
        else->error("invalid level")
    }
    private fun format(m:LxMode)=MediaFormat.createVideoFormat(MIME,m.width,m.height).apply {
        setFloat(MediaFormat.KEY_FRAME_RATE,m.rate.toFloat())
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,m.maxAu)
    }
    private fun candidates(m:LxMode):List<String>{
        if(android.os.Build.VERSION.SDK_INT<29)return emptyList()
        return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { i ->
            !i.isEncoder && !i.isAlias && i.isHardwareAccelerated && !i.isSoftwareOnly &&
            i.supportedTypes.any{it.equals(MIME,true)} && runCatching{
                val c=i.getCapabilitiesForType(MIME)
                val vc=checkNotNull(c.videoCapabilities)
                vc.areSizeAndRateSupported(m.width,m.height,m.rate) &&
                    vc.areSizeAndRateSupported(m.codedWidth,m.codedHeight,m.rate) &&
                    c.profileLevels.any { p ->
                        (p.profile==AVC.AVCProfileConstrainedBaseline || p.profile==AVC.AVCProfileBaseline) &&
                            p.level>=level(m) && c.isFormatSupported(format(m).apply{
                                setInteger(MediaFormat.KEY_PROFILE,p.profile)
                                setInteger(MediaFormat.KEY_LEVEL,level(m))
                            })
                    }
            }.getOrDefault(false)
        }.map{it.name}
    }
    fun probe(m:LxMode):LxAvailability {
        val codecs=candidates(m)
        val lower=LxMode.targets().filter {
            it.width <= m.width && it.height <= m.height &&
                (it.width<m.width || it.height<m.height || it.rate<m.rate) && candidates(it).isNotEmpty()
        }
        return LxAvailability(m,codecs,lower,null,if(codecs.isEmpty())"无匹配 AVC 硬解尺寸、帧率或等级" else null)
    }
    fun open(cap:LxAvailability,surface:Surface):MediaCodec{
        var last:Exception?=null
        for(name in cap.decoders) {
            val d=try{MediaCodec.createByCodecName(name)}catch(e:Exception){last=e;continue}
            try {
                check(d.codecInfo.isHardwareAccelerated && !d.codecInfo.isSoftwareOnly)
                d.configure(format(cap.mode),surface,null,0)
                d.start()
                return d
            }catch(e:Exception){last=e;runCatching{d.release()}}
        }
        throw IOException(cap.reason?:"AVC 硬解未能连接 Surface",last)
    }
    fun verifyOutput(m:LxMode,f:MediaFormat){
        val w=f.getInteger(MediaFormat.KEY_WIDTH)
        val h=f.getInteger(MediaFormat.KEY_HEIGHT)
        val crop=listOf("crop-left","crop-top","crop-right","crop-bottom")
        require(w in m.width..m.codedWidth && h in m.height..m.codedHeight)
        if(crop.any(f::containsKey)){
            require(crop.all(f::containsKey))
            require(f.getInteger(crop[0])==0 && f.getInteger(crop[1])==0 &&
                f.getInteger(crop[2])==m.width-1 && f.getInteger(crop[3])==m.height-1){"AVC 输出裁切不匹配"}
        }else require(w==m.width && h==m.height){"AVC 输出尺寸不匹配"}
    }
}
