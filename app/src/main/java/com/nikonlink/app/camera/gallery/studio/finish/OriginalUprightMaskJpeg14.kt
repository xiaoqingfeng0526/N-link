package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect

/** Scan in effective-output band order but apply point colour and geometric masks in original
 * EXIF-upright coordinates. Rotation only permutes verified, already masked RGB words.
 */
internal class OriginalUprightMaskJpeg14(
    private val decoder:BitmapRegionDecoder,
    private val options:BitmapFactory.Options,
    private val sourceExif:Int,
    private val turns:Int,
    private val masks:List<LocalMask>,
    private val checkpoint:()->Unit,
    private val trace:ExportPerf.Trace?,
    private val preMaskColor:OriginalSdrPointColor21?=null,
    private val contextRows:Int=32
) {
    private val rw=decoder.width
    private val rh=decoder.height
    private val uw=if(sourceExif in 5..8)rh else rw
    private val uh=if(sourceExif in 5..8)rw else rh
    private val effective=ExactExifQuarterTurn14.compose(sourceExif,turns)
    private val ow=if(effective in 5..8)rh else rw
    private val oh=if(effective in 5..8)rw else rh
    private val points=LocalDevelop.originalGeometricMaskTile14(masks,uw,uh)
    private val owner=Thread.currentThread()

    init { require(sourceExif==1 && turns==1 && contextRows in 0..32 && masks.isNotEmpty()) }

    private fun originalUp(x:Int,y:Int):Pair<Int,Int> = when(sourceExif) {
        1 -> x to y
        2 -> rw-1-x to y
        3 -> rw-1-x to rh-1-y
        4 -> x to rh-1-y
        5 -> y to x
        6 -> rh-1-y to x
        7 -> rh-1-y to rw-1-x
        8 -> y to rw-1-x
        else -> error("Bad original JPEG orientation")
    }
    fun read(top:Int,bottom:Int):Bitmap {
        check(Thread.currentThread()===owner){"Manual mask row source must stay on its decoder owner"}
        require(top in 0 until oh && bottom in (top+1)..oh && bottom-top<=128)
        checkpoint()
        val start=maxOf(0,top-contextRows)
        val end=minOf(oh,bottom+contextRows)
        val raw=JpegStreaming.sourceRows(rw,rh,start,end,effective)
        val p=originalUp(raw[0],raw[1])
        val q=originalUp(raw[2]-1,raw[3]-1)
        val l=minOf(p.first,q.first); val t=minOf(p.second,q.second)
        val w=kotlin.math.abs(p.first-q.first)+1;val h=kotlin.math.abs(p.second-q.second)+1
        check(l>=0&&t>=0&&l+w<=uw&&t+h<=uh)
        val decoded=checkNotNull(ExportPerf.measure(trace,"manualMask14DecodeRegion"){
            decoder.decodeRegion(Rect(raw[0],raw[1],raw[2],raw[3]),options)
        })
        var dest:Bitmap?=null
        var success=false
        try {
            check(decoded.config==Bitmap.Config.ARGB_8888&&decoded.colorSpace?.isSrgb==true)
            // This candidate admits only actual original EXIF 1; keep the exact original
            // upright frame values. No Android bilinear transform is applied to RGB.
            check(decoded.width==w&&decoded.height==h&&h==ow&&w==end-start)
            // JPEG still decodes the expanded rectangle for chroma context. These
            // extra columns never enter the output, and no admitted edit samples
            // neighbors. Carry only the core columns in the pixel/alpha work slabs.
            val core=bottom-top
            val clip=top-start
            check(clip>=0&&clip+core<=w)
            val codes=IntArray(Math.multiplyExact(core,h))
            decoded.getPixels(codes,0,core,clip,0,core,h)
            if(preMaskColor!=null){
                ExportPerf.measure(trace,"manualTurn21OriginalPointColor"){preMaskColor.apply(codes,core,h,checkpoint)}
                trace?.count("manualTurn21OriginalPointColorPixels",core.toLong()*h)
                trace?.count("manualTurn22PointColorContextSkipped",(w-core).toLong()*h)
            }
            trace?.maximum("manualTurn22ArgbCoreBytes",codes.size*4L)
            ExportPerf.measure(trace,"manualMask14OriginalCoordinateTone"){points(codes,l+clip,t,core,h,checkpoint)}
            val output=Bitmap.createBitmap(ow,bottom-top,Bitmap.Config.ARGB_8888).apply{setHasAlpha(false)}
            dest=output
            ExportPerf.measure(trace,"manualMask14UserTurn"){
                val block=16
                val row=IntArray(ow*minOf(block,bottom-top))
                for(yy in top until bottom step block){
                    checkpoint()
                    val n=minOf(block,bottom-yy)
                    for(dy in 0 until n){
                        val originalColumn=yy-top+dy
                        val rowBase=dy*ow
                        for(xx in 0 until ow)row[rowBase+xx]=codes[(h-1-xx)*core+originalColumn]
                    }
                    output.setPixels(row,0,ow,0,yy-top,ow,n)
                }
            }
            trace?.count("manualMask14PublishedCandidateSourcePixels",ow.toLong()*(bottom-top))
            trace?.count("manualMask14DecodedWithContextPixels",w.toLong()*h)
            success=true
            return output
        }finally{
            decoded.recycle()
            if(!success)dest?.recycle()
        }
    }
}
