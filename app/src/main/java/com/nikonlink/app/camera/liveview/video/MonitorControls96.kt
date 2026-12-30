package com.nikonlink.app.camera.liveview.video

/** Menu entries, never a claim about luminance on the display. */
internal enum class MonitorChoice96(val label:String){
    AUTO("自动（支持时请求 HDR）"), SDR("SDR"),
    SOURCE_WAVE("源亮度波形"), VIDEO_WAVE("解码后/LUT前波形"),
    ZEBRA("斑马 90"), PEAK("峰值"), LUT("选择监看 LUT")
}

internal data class MonitorControls96(
    val hdr:Boolean, val raw:Boolean, val assist:Boolean, val lut:Boolean,
    val choices:List<MonitorChoice96>
) {
    companion object {
        fun resolve(src:ShootingVideoSource,variant:String,screenHlg:Boolean,screenPq:Boolean,
                    output:String?,backend:String?,frames:Long):MonitorControls96 {
            val direct=src is Lx65Source||output=="AVC IP · Surface"
            val managed=src is ShootingVideoSource.Managed
            val raw=src is ShootingVideoSource.RawFrames||(managed&&backend?.startsWith("GLES3 ")==true)
            val color=when(src){
                is ShootingVideoSource.Nlv1Stream -> src.color
                is ShootingVideoSource.EncodedFile -> src.color
                is ShootingVideoSource.EncodedLive -> src.color
                is ShootingVideoSource.RawFrames -> src.format.color
                else -> null
            }
            // A managed lease is acquired by the worker. Do not reopen it when statistics change.
            val requested=when {
                managed -> screenHlg
                color?.primaries!=MonitorPrimaries.BT2020||color.matrix!=MonitorMatrix.BT2020_NCL -> false
                src is ShootingVideoSource.RawFrames -> screenHlg&&src.format.format==YuvFormat.P010&&color.transfer==MonitorTransfer.HLG
                color.transfer==MonitorTransfer.HLG -> screenHlg
                color.transfer==MonitorTransfer.PQ -> screenPq
                else -> false
            }
            val hdr=variant!="SDR"&&requested
            val mapped=output?.startsWith("High-precision YUV, experimental SDR")==true
            val ready=frames>0L&&!direct&&src !is ShootingVideoSource.JpegCycle
            val managedHdr=output?.startsWith("HDR Surface")==true||
                output?.startsWith("SDR codec")==true||output?.startsWith("BT.2020 HLG EGL")==true
            val display=requested&&!direct&&(!managed||managedHdr)&&!(raw&&hdr&&mapped)
            val assist=ready&&(raw||(!hdr&&output?.startsWith("SDR")==true))
            val lut=assist&&MonitorLut47.allowed(output,frames,raw,hdr)
            val choices=buildList {
                if(display){
                    add(MonitorChoice96.AUTO);add(MonitorChoice96.SDR)
                }else if(managed&&ready&&requested&&output?.startsWith("SDR Surface")==true) {
                    // Managed native SDR may require an explicit SDR override before auxiliary output.
                    add(MonitorChoice96.AUTO);add(MonitorChoice96.SDR)
                }
                if(assist){
                    add(if(raw)MonitorChoice96.SOURCE_WAVE else MonitorChoice96.VIDEO_WAVE)
                    add(MonitorChoice96.ZEBRA);add(MonitorChoice96.PEAK)
                }
                if(lut)add(MonitorChoice96.LUT)
            }
            return MonitorControls96(hdr,raw,assist,lut,choices)
        }
    }
}
