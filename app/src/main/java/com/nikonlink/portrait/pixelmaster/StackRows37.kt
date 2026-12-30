package com.nikonlink.portrait.pixelmaster

import android.graphics.Bitmap
import java.lang.ref.WeakReference

/**
 * Only the serial sparse Aes drag owns this scratch. The consumer borrows packed
 * pixels through patch() and never publishes or keeps them. No Bitmap is retained.
 */
internal class StackRows37 {
    private class Saved(val source:WeakReference<Bitmap>,val id:Int,val data:IntArray,val rows:IntArray)
    private var idle:Saved?=null

    inner class Borrow : (IntArray,IntArray)->Unit {
        var pixels:IntArray?=null; private set
        var spans:IntArray?=null; private set
        var readRows=-1; private set
        var reused=false; private set
        private var id=0
        private var owner:Bitmap?=null
        private var acquired:IntArray?=null

        // Discard the old entry BEFORE modifying the array. If cancellation, a
        // generation mismatch or a sparse miss interrupts this frame, it stays empty.
        fun take(source:Bitmap,generation:Int):IntArray {
            check(readRows<0)
            val old=idle
            idle=null
            owner=source
            id=generation
            val w=source.width
            val h=source.height
            val data=if(old!=null&&old.source.get()===source&&old.id==id&&old.data.size==w*h) {
                // compose30 writes only these rows. Restore their entire width,
                // including all prior rounded values used by neighbouring half ties.
                // Merge vertically into a single read even for disconnected faces.
                val top=old.rows.first()
                val n=old.rows.last()-top
                source.getPixels(old.data,top*w,w,0,top,w,n)
                readRows=n
                reused=true
                old.data
            }else {
                readRows=h
                IntArray(w*h).also { source.getPixels(it,0,w,0,0,w,h) }
            }
            acquired=data
            return data
        }

        override fun invoke(buf:IntArray,rows:IntArray) {
            check(pixels==null&&buf===acquired)
            pixels=buf
            spans=rows
        }

        /** Called only after synchronous patch successfully made its own private output. */
        fun release(free:Long) {
            val src=owner?:return
            val p=pixels
            val r=spans
            owner=null
            acquired=null
            pixels=null
            spans=null
            if(p==null||r==null||r.isEmpty()||free<56L shl 20||p.size*4L>6L shl 20||
                src.isRecycled||src.generationId!=id||idle!=null)return
            idle=Saved(WeakReference(src),id,p,r)
        }
    }
}
