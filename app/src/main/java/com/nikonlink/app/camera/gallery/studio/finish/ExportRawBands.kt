package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import java.io.File

/** Read only the full-resolution LibRaw linear PPM that this export created. */
internal object ExportRawBands {
    private external fun nativeOpen(path:String,w:Int,h:Int,gamma:IntArray,matrix:FloatArray?,gains:DoubleArray):Long
    private external fun nativeRead(token:Long,top:Int,band:Bitmap):Boolean
    private external fun nativeClose(token:Long)
    fun open(path:File,w:Int,h:Int,gamma:IntArray,matrix:FloatArray?,gains:DoubleArray):Reader? {
        if(!SpatialNative.available)return null
        val v=try{nativeOpen(path.absolutePath,w,h,gamma,matrix,gains)}catch(_:UnsatisfiedLinkError){0L}
        return if(v==0L)null else Reader(v)
    }
    class Reader(private var token:Long):java.io.Closeable{
        private var usable=true
        fun read(top:Int,band:Bitmap):Boolean {
            if(!usable||token==0L)return false
            return nativeRead(token,top,band).also{usable=it}
        }
        override fun close(){val t=token;token=0;if(t!=0L)nativeClose(t)}
    }
}
