package com.nikonlink.app.camera.params

import com.nikonlink.app.device.ptp.PtpConstants

internal enum class MonitorCameraChoice(val code:Int,val title:String,val verified:Map<Int,String>) {
    FOCUS(PtpConstants.PROP_FOCUS_MODE,"机身对焦模式",
        mapOf(1 to "MF",0x8010 to "AF-S",0x8011 to "AF-C",0x8012 to "AF-A",0x8013 to "AF-F")),
    METER(PtpConstants.PROP_EXPOSURE_METERING_MODE,"机身测光",
        mapOf(2 to "中央重点",3 to "矩阵",4 to "点测光",0x8010 to "高光重点")),
    WHITE_BALANCE(PtpConstants.PROP_WHITE_BALANCE,"机身白平衡",
        mapOf(2 to "自动",4 to "晴天",5 to "荧光灯",6 to "白炽灯",7 to "闪光灯",
            0x8010 to "阴天",0x8011 to "背阴",0x8012 to "色温模式",0x8013 to "手动预设",0x8016 to "自然光自动适应"))
}
internal data class CameraEnum16(val current:Int,val writable:Boolean,val values:Set<Int>) {
    companion object {
        fun parse(code:Int,b:ByteArray?):CameraEnum16? {
            if(b==null||b.size<10)return null
            fun u16(i:Int)=(b[i].toInt() and 255) or ((b[i+1].toInt() and 255) shl 8)
            if(u16(0)!=code||u16(2)!=4)return null
            val writable=(b[4].toInt() and 1)!=0
            if(b[9].toInt()!=2)return CameraEnum16(u16(7),false,emptySet())
            if(b.size<12)return null
            val n=u16(10)
            if(n !in 1..128||b.size<12+n*2)return null
            return CameraEnum16(u16(7),writable,List(n){u16(12+it*2)}.toSet())
        }
    }
}
internal data class MonitorCameraOptions(val kind:MonitorCameraChoice,val session:Any?,
    val read:Int?,val selectable:Map<Int,String>) {
    val current get()=read?.let { kind.verified[it] ?: "机身未识别值 "+it.toString() } ?: "暂不可读"
}
