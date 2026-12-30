package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** Per-export ordered GL stencil graph. Valid only on the render thread and its own EGL lease. */
internal object ExportResidentGpu {
    private external fun nativeOpen(context:Long,w:Int,h:Int,rows:Int,ring:Int,clarity:Float,sharpen:Float,fft:Boolean):Long
    private external fun nativeOpenReduced(context:Long,w:Int,h:Int,rows:Int,ring:Int,clarity:Float,sharpen:Float,factor:Int):Long
    private external fun nativeOpenGrouped(context:Long,w:Int,h:Int,rows:Int,ring:Int,clarity:Float,sharpen:Float,mode:Int):Long
    private external fun nativeOpenV19(context:Long,w:Int,h:Int,rows:Int,ring:Int,clarity:Float,sharpen:Float):Long
    private external fun nativeOpenCoalesced(context:Long,w:Int,h:Int,rows:Int,ring:Int,clarity:Float,sharpen:Float):Long
    private external fun nativeFeed(token:Long,source:Bitmap,top:Int):Boolean
    private external fun nativeFeedBase(token:Long,color:Long,source:Bitmap,top:Int):Boolean
    private external fun nativeBitmap(token:Long,y:Int,n:Int,dst:Bitmap):Boolean
    private external fun nativePost(token:Long,color:Long,ref:Bitmap?,y:Int,n:Int,out:IntArray):Boolean
    private external fun nativeClose(token:Long):LongArray
    fun open(context:Long,w:Int,h:Int,rows:Int,ring:Int,d:DevelopDetail,fft:Boolean=false,coalesced:Boolean=false,reduction:Int=1,vertical19:Boolean=false,group22:Int=0):Session? {
        if(context==0L||d.clarity==0f||d.texture!=0f||d.denoise!=0f||d.colorNoise!=0f||d.dehaze!=0f)return null
        val token=try { if(group22 in 1..8||group22==16||group22==24)nativeOpenGrouped(context,w,h,rows,ring,d.clarity,d.sharpness,group22) else if(vertical19)nativeOpenV19(context,w,h,rows,ring,d.clarity,d.sharpness) else if(reduction>1)nativeOpenReduced(context,w,h,rows,ring,d.clarity,d.sharpness,reduction) else if(coalesced)nativeOpenCoalesced(context,w,h,rows,ring,d.clarity,d.sharpness) else nativeOpen(context,w,h,rows,ring,d.clarity,d.sharpness,fft) } catch(_:UnsatisfiedLinkError){0L}
        return if(token==0L)null else Session(token,w)
    }
    class Session(private var token:Long,private val w:Int) {
        private var enabled=true
        fun feed(primary:Bitmap,top:Int){if(enabled&&!nativeFeed(token,primary,top))enabled=false}
        fun feedBase(color:ExportColorGpu.Session?,source:Bitmap,top:Int):Boolean {
            val h=color?.baseGraphHandle?:0L
            if(!enabled||h==0L)return false
            return nativeFeedBase(token,h,source,top).also{enabled=it}
        }
        fun bitmap(y:Int,n:Int):Bitmap? {
            if(!enabled)return null
            val dst=Bitmap.createBitmap(w,n,Bitmap.Config.ARGB_8888)
            if(nativeBitmap(token,y,n,dst))return dst
            dst.recycle();enabled=false;return null
        }
        fun post(color:ExportColorGpu.Session,ref:Bitmap?,y:Int,n:Int,out:IntArray):Boolean {
            val graph=color.graphHandle
            if(!enabled||graph==0L)return false
            if(nativePost(token,graph,ref,y,n,out))return true
            enabled=false;return false
        }
        fun stop():LongArray {
            val h=token;token=0;enabled=false
            return if(h==0L)LongArray(12) else nativeClose(h)
        }
    }
}
