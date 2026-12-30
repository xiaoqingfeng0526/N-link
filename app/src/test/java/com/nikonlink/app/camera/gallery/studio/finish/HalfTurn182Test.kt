package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class HalfTurn182Test {
    private val source=FinishRecipe(photoCrop=PhotoCrop(turns=2),
        export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
    @Test fun uprightIntegerHalfTurnReversesBothBeforeWriting() {
        for((w,h) in listOf(19 to 16,16 to 19,15 to 3,1 to 1)){
            for(fx in listOf(false,true))for(fy in listOf(false,true)){
                val old=PhotoCrop(.062f,.12f,.93f,.94f,2,flipX=fx,flipY=fy)
                val r=source.copy(photoCrop=old)
                val view=r.pngBands182(true)
                assertEquals(r.copy(photoCrop=old.copy(turns=0,flipX=!fx,flipY=!fy)),view)
                assertEquals(2,r.photoCrop.turns)
                val b=old.bounds(w,h)
                assertEquals(old.size(w,h),view.photoCrop.size(w,h))
                val rgb=IntArray(w*h){it}
                for(step in listOf(1,4,9)){
                    for(y in 0 until b.height step step){
                        val n=minOf(step,b.height-y)
                        val start=b.y+if(!fy)b.height-y-n else y
                        val rows=rgb.copyOfRange(start*w,(start+n)*w)
                        val band=JpegStreaming.cropBand(rows,w,n,b.x,b.width,view.photoCrop.flipX,view.photoCrop.flipY)
                        for(i in 0 until n*b.width) {
                            val (x0,y0)=old.sourcePixel(i%b.width,y+i/b.width,b.width,b.height)
                            assertEquals((y0+b.y)*w+x0+b.x,band[i])
                        }
                    }
                }
            }
        }
    }
    @Test fun noRelabelOfJpegOrUnsupportedGeometry() {
        val c=source.photoCrop
        assertSame(source,source.pngBands182(false))
        assertNotNull(rawGraphIssue137(source,false,true){true})
        assertNotNull(JpegStreaming.unsupported(source))
        assertNull(rawGraphIssue137(source,true,true){false})
        assertNotNull(rawGraphIssue137(source,true,false){false})
        val estimate=PngEstimate137.estimate(2616,3899,true,source,Long.MAX_VALUE,{true},{true})!!
        assertEquals(PngEstimate137(2616,3899,null),estimate)
        assertNotNull(PngEstimate137.estimate(2616,3899,true,source,0,{true},{true})!!.issue)
        for(r in listOf(
            source.copy(photoCrop=c.copy(turns=1)),
            source.copy(photoCrop=c.copy(turns=3)),
            source.copy(photoCrop=c.copy(straighten=1f)),
            source.copy(photoLocal=PhotoLocal(optics=OpticsChoice(chromatic=true))),
            source.copy(photoLocal=PhotoLocal(optics=OpticsChoice(distortion=70f))),
            source.copy(photoLocal=PhotoLocal(optics=OpticsChoice(vignette=60f))),
            source.copy(marks=MarksLayer(watermark=WatermarkMark("keep me"))),
            source.copy(marks=MarksLayer(signature=SignatureMark("do not discard"))),
            source.copy(marks=MarksLayer(exifPlate=true)),
            source.copy(color=ColorLayer(finishing=DevelopFinish(halation=13f))),
            source.copy(export=source.export.copy(ultraHdr=true)),
            source.copy(export=source.export.copy(sizeMode=SizeMode.SOCIAL)),
            source.copy(export=source.export.copy(format=StillFormat129.JPEG)))){
            assertSame(r,r.pngBands182(true))
            assertNotNull(rawGraphIssue137(r,true,true){true})
        }
    }
}
