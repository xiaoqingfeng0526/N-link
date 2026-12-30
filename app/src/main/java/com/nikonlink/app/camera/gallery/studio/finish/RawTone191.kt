package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** One full-size LINEAR RAW guide. Reuse the exact FP64 scalar/gamut implementation
 * already exercised by the selective repair route. Zero means "use stock", never black. */
internal class RawTone191 private constructor(private val settings:BasicAdjust,
    private val width:Int,private val height:Int,val bytes:Long) {
    companion object {
        fun plan(rawFull:Boolean,exact:Boolean,traced:Boolean,w:Int,h:Int,a:BasicAdjust,spare:Long):RawTone191? {
            if(!RawSpool145.ordinary255 || !rawFull || !exact || traced ||
                w<=0 || h<=0 || !BasicTone.SelectiveScalar12.supports(a))return null
            // Two exact coordinate lattices + channel tables, same accounting as gamut25.
            val cost=16L*(w.toLong()+h)+3L*256*8+65536
            return if(spare>=cost)RawTone191(a,w,h,cost) else null
        }
    }

    private var hitRows=0L
    @Synchronized fun packed192(rows:Int){hitRows+=rows}
    private var stockRows=0L
    // Counts completed or declined band rows, including halos if any, not distinct output rows.
    @Synchronized fun report()="RAW191 input="+width+"x"+height+" hitRows="+hitRows+
        " stockBandRows="+stockRows+" budget="+bytes

    private var bound:BasicTone.Guide?=null
    private var scalar:BasicTone.SelectiveScalar12?=null
    private var stock:BasicTone.Operator?=null

    // A scalar owns a diagnostic counter. One borrower per band and no cross-guide reuse.
    @Synchronized fun apply(src:Bitmap,reuse:Boolean,guide:BasicTone.Guide,top:Int,a:BasicAdjust):Bitmap? {
        if(a!=settings || src.width!=width || top<0 || src.height>height-top ||
            guide.sourceWidth!=width || guide.sourceHeight!=height || src.config!=Bitmap.Config.ARGB_8888 ||
            (bound!=null && bound!==guide)){stockRows+=src.height;return null}
        val exact=scalar?:BasicTone.SelectiveScalar12(a,guide,finishExactGamut25=true).also{scalar=it;bound=guide}
        val fallback=stock?:BasicTone.Operator(a,prepared=guide).also{stock=it}
        var x=0;var y=top
        val transformed=ColorPipeline.transform(src,reuse){ pixel->
            val value=exact.opaqueOrStock(pixel,x,y)
            val result=if(value!=0)value else fallback.pixel(pixel,x,y)
            if(++x==width){x=0;y++}
            result
        }
        hitRows+=transformed.height
        return transformed
    }
}
