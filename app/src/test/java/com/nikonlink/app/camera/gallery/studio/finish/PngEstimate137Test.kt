package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import org.junit.Test

class PngEstimate137Test {
    private val original=ExportLayer(sizeMode=SizeMode.SOURCE)
    private val jpeg=FinishRecipe(export=original)
    private val png=jpeg.copy(export=original.copy(format=StillFormat129.PNG))
    private val ample=192L shl 20
    private fun estimate(r:FinishRecipe=png,w:Int=8280,h:Int=5520,m:Long=ample)=
        requireNotNull(PngEstimate137.estimate(w,h,true,r,m,{true},{true}))

    @Test fun onlyActualPngSinkSkipsJpegCapability(){
        for(r in listOf(jpeg,png)){
            check(rawGraphIssue137(r,true,true){error("PNG must not load JPEG")}==null)
            check(rawGraphIssue137(r,true,false){error("missing RAW")}!=null)
            check(rawGraphIssue137(r,false,false){error("missing RAW")}!=null)
            check(rawGraphIssue137(r,false,true){false}!=null)
            check(rawGraphIssue137(r,false,true){true}==null)
        }
        for(r in listOf(jpeg,FinishRecipe())){
            check(PngEstimate137.estimate(6000,4000,false,r,ample,{error("JPEG")},{error("JPEG")})==null)
            r.checkStill129("image.jpeg",true,false)
        }
    }

    @Test fun noJpegEdgeOrSocialFallbackAtNeutralOrGuided(){
        val guided=png.copy(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(highlights=-20f))))
        for((w,h) in listOf(8280 to 5520,8288 to 5520,5520 to 8288,12000 to 5400,6500 to 10000)){
            check(estimate(w=w,h=h)==PngEstimate137(w,h,null))
            check(estimate(guided,w,h)==PngEstimate137(w,h,null))
            val blocked=estimate(w=w,h=h,m=1L)
            check(blocked.issue!=null && blocked.width==w && blocked.height==h)
        }
        // No phantom guide overhead for a neutral PNG.
        val floor=JpegStreaming.planned(8280,5520,png,ample,8,exactRows=true)!!.peakBytes
        check(estimate(m=floor).issue==null)
        check(estimate(m=floor-1).issue!=null)
        check(estimate(guided,m=floor).issue!=null)
    }

    @Test fun usesOriginalCropAndNormalizedOrientationThenFrame(){
        val b=PhotoCrop(.02f,.09f,.95f,.98f,flipX=true)
        val r=png.copy(photoCrop=b,layout=LayoutLayer(formatId="WHITE_BORDER"))
        val bounds=b.bounds(5520,8288)
        val plan=FrameCompiler.compile(r.layout.frameSpec(false),bounds.width,bounds.height)
        check(estimate(r,5520,8288)==PngEstimate137(plan.width,plan.height,null))
        check(estimate(r.copy(layout=LayoutLayer()),5520,8288)==PngEstimate137(bounds.width,bounds.height,null))
    }

    @Test fun rejectsWrongSourceModeGeometryAndUnavailableNative(){
        val decode={true}
        check(PngEstimate137.estimate(8280,5520,false,png,ample,{error("not NEF")},decode)!!.issue!=null)
        check(PngEstimate137.estimate(8280,5520,true,png,ample,{false},decode)!!.issue!=null)
        val detail=png.copy(color=ColorLayer(detail=DevelopDetail(clarity=1f)))
        check(PngEstimate137.estimate(8280,5520,true,detail,ample,decode,{false})!!.issue!=null)
        for(r in listOf(png.copy(export=png.export.copy(sizeMode=SizeMode.SOCIAL)),
            png.copy(export=png.export.copy(ultraHdr=true)),png.copy(color=ColorLayer(reshape="trial")))){
            val reason=estimate(r).issue
            check(reason!=null && runCatching{r.checkStill129("test.NEF",false,false)}.exceptionOrNull()?.message==reason)
        }
        for(r in listOf(png.copy(color=ColorLayer(rawDevelop=RawDevelopMode.CAMERA_REFERENCE)),
            png.copy(photoCrop=PhotoCrop(turns=1)),png.copy(photoCrop=PhotoCrop(straighten=2f)),
            png.copy(color=ColorLayer(detail=DevelopDetail(dehaze=1f)))))check(estimate(r).issue!=null)
        for((w,h) in listOf(2560 to 1706,12001 to 5000,6501 to 10000,Int.MAX_VALUE to Int.MAX_VALUE))
            check(estimate(w=w,h=h).issue!=null)
    }
}
