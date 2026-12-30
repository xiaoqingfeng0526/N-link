package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Test

class PngNativeBudget137Test {
    private val native=PortraitLayer("textured","1","a".repeat(64),1f,nativeTexture=true)
    private val png=FinishRecipe(color=ColorLayer(portrait=native),
        export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
    private fun estimate(r:FinishRecipe,bytes:Long,spatial:()->Boolean)=
        requireNotNull(PngEstimate137.estimate(8280,5520,true,r,bytes,{true},spatial))
    private val gate=70L shl 20

    @Test fun nativePortraitNeedsStrictHeapHeadroom(){
        for(bytes in listOf(64L shl 20,gate-1,gate)){
            val v=estimate(png,bytes){true}
            check(v.issue!=null && v.width==8280 && v.height==5520)
        }
        check(estimate(png,gate+1){true}.issue==null)
        check(estimate(png,gate+1){false}.issue!=null)
        val standard=png.copy(color=ColorLayer(portrait=native.copy(nativeTexture=false)))
        check(estimate(standard,64L shl 20){error("ordinary portrait")}.issue==null)
        val jpeg=png.copy(export=png.export.copy(format=StillFormat129.JPEG))
        check(PngEstimate137.estimate(8280,5520,true,jpeg,0,{error("JPEG")},{error("JPEG")})==null)
    }

    @Test fun zeroStrengthKeepsSpatialDetailIndependent(){
        val off=png.copy(color=ColorLayer(portrait=native.copy(strength=0f)))
        check(estimate(off,64L shl 20){error("disabled portrait")}.issue==null)
        val detail=off.copy(color=off.color.copy(detail=DevelopDetail(clarity=1f)))
        check(estimate(detail,192L shl 20){false}.issue!=null)
        check(estimate(detail,192L shl 20){true}.issue==null)
    }
}
