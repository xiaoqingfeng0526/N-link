package com.nikonlink.app.camera.liveview.video

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Selection-time preparation only. No URI access from codec or EGL workers. */
internal class MonitorLut47 private constructor(val edge:Int, private val rgb:FloatBuffer) {
    /** A fresh view is available if the display or the EGL context is recreated. */
    fun uploadView():FloatBuffer=rgb.asReadOnlyBuffer()
    companion object {
        fun prepare(edge:Int, values:FloatArray):MonitorLut47 {
            require(edge in 2..128&&values.size==edge*edge*edge*3){"监看 LUT 尺寸无效"}
            require(values.all{it.isFinite()&&it in -65504f..65504f}){"监看 LUT 包含无效或超范围的颜色"}
            // .cube uses R-fastest. Preserve entries outside [0,1] until interpolation.
            val buffer=ByteBuffer.allocateDirect(values.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(values).rewind()
            return MonitorLut47(edge,buffer)
        }

        // A codec may advertise SDR after tone mapping HDR; that branch is deliberately excluded.
        // Direct IP video and unspecified camera colorimetry do not feed the effect Surface.
        fun allowed(output:String?,frames:Long,raw:Boolean,hdr:Boolean):Boolean =
            !raw&&!hdr&&frames>0&&output!=null&&output.startsWith("SDR Surface")&&
                !output.contains("GPU 效果不可用")
    }
}
