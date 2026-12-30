package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** Small, reversible Posed-vs-Neutral difference. No geometry, landmarks, thresholds
 * or bounding-box assumptions. Only for an otherwise unmodified sRGB JPEG. */
internal class SparseAes25 private constructor(
    private val idx:IntArray, private val rgba:IntArray, private val count:Int
) {
    companion object {
        private const val CAP=65536
        private const val ROWS=16
        private fun compatible(src:Bitmap,b:Bitmap,opaqueInput:Boolean=true)=
            !b.isRecycled&&src.width==b.width&&src.height==b.height&&
            b.config==Bitmap.Config.ARGB_8888&&b.colorSpace?.isSrgb==true&&(!opaqueInput||!b.hasAlpha())
        fun capture(neutral:Bitmap,posed:Bitmap,check:()->Unit):SparseAes25? {
            if(!compatible(neutral,posed)||!compatible(neutral,neutral))return null
            val w=neutral.width
            val a=IntArray(w*ROWS)
            val b=IntArray(w*ROWS)
            val pos=IntArray(CAP)
            val values=IntArray(CAP)
            var used=0
            for(y in 0 until neutral.height step ROWS){
                check()
                val span=minOf(ROWS,neutral.height-y)
                neutral.getPixels(a,0,w,0,y,w,span)
                posed.getPixels(b,0,w,0,y,w,span)
                if(a.contentEquals(b))continue
                for(i in 0 until w*span){
                    if(a[i]==b[i])continue
                    if(used==CAP)return null
                    pos[used]=w*y+i
                    values[used++]=b[i]
                }
            }
            return SparseAes25(pos,values,used)
        }
    }

    /** The frozen prediction is valid only during drag. For each touched sample
     * evaluate the current posed RGB at its absolute pixel centre. The previous
     * colour is copied only where the new and anchor posed RGB are identical. */
    fun patch(neutral:Bitmap,posed:Bitmap,base:Bitmap,p:AesCoefficients,look:AesLook,
              check:()->Unit,stackPixels:IntArray?=null,stackRows:IntArray?=null,
              onCount:(Int)->Unit):Bitmap? {
        if(!compatible(neutral,posed)||!compatible(neutral,base,false)||!look.active)return null
        val w=neutral.width
        val h=neutral.height
        // The eligible stack renderer supplies the exact rows for the NEW posed
        // image. Include every row touched by the settled OLD image as well,
        // even when a slider was moved to zero. Otherwise use the full scan.
        if(stackPixels!=null&&stackPixels.size!=w*h)return null
        val active=if(stackPixels!=null && stackRows!=null)
            OverlayRows30.union(h,w,ROWS,stackRows,idx,count) else null
        val pixel=AesRender.QuantizedBoundaryRepair(p,look,0,w,h,w)
        val a=IntArray(w*ROWS)
        val b=IntArray(w*ROWS)
        val dst=IntArray(w*ROWS)
        val out=base.copy(Bitmap.Config.ARGB_8888,true)?:return null
        var owned=true
        var at=0
        var changed=0
        try {
            for(y in 0 until h step ROWS){
                check()
                if(active!=null&&!active[y/ROWS])continue
                val span=minOf(ROWS,h-y)
                neutral.getPixels(a,0,w,0,y,w,span)
                if(stackPixels!=null)stackPixels.copyInto(b,0,y*w,(y+span)*w)
                else posed.getPixels(b,0,w,0,y,w,span)
                while(at<count&&idx[at]<(y+span)*w){
                    a[idx[at]-y*w]=rgba[at]
                    at++
                }
                if(a.contentEquals(b))continue
                base.getPixels(dst,0,w,0,y,w,span)
                for(i in 0 until span*w){
                    if(a[i]==b[i])continue
                    if(++changed>CAP)return null
                    dst[i]=pixel.pixelAt(b[i],i%w,y+i/w)
                }
                out.setPixels(dst,0,w,0,y,w,span)
            }
            check()
            check(at==count)
            onCount(changed)
            owned=false
            return out
        }finally{if(owned)out.recycle()}
    }
}
