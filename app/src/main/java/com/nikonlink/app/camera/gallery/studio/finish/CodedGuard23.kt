package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer

internal object CodedGuard23 {
    val available by lazy {
        try { System.loadLibrary("nlinkguard23"); true }
        catch (_: UnsatisfiedLinkError) { false }
    }

    external fun repair(dst:IntArray,src:IntArray,width:Int,height:Int,top:Int,rows:Int,parity:Int,
                        gw:Int,gh:Int,ga:DoubleArray,gb:DoubleArray,params:DoubleArray,encoding:ByteBuffer,meter:LongArray):Long
}
