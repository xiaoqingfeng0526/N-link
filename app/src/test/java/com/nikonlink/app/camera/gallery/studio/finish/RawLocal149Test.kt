package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import com.nikonlink.portrait.api.*
import org.junit.Assert.*
import org.junit.Test

class RawLocal149Test {
    private val layer=PortraitLayer("textured","r","b".repeat(64),.65f)
    private val look=AesLook(AesStyle.FLUX.wireId,.7f,.85f)
    private val color=ColorLayer(portrait=layer,aes=look,
        adjust=Adjust(basic=BasicAdjust(highlights=-21f)))
    private val recipe=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE))
    @Test fun samePhysicalContractOnly(){
        val preview=BuildConfig.BUILD_TYPE=="preview" && !BuildConfig.NLINK_HTP14 && RawSpool145.ARM in 1..2
        assertEquals(preview,RawSpool145.hotEligible149(recipe,false))
        assertEquals(preview,RawSpool145.hotEligible149(recipe.copy(export=recipe.export.copy(format=StillFormat129.PNG)),false))
        assertFalse(RawSpool145.hotEligible149(recipe,true))
        assertFalse(RawSpool145.hotEligible149(recipe.copy(color=color.copy(aes=null)),false))
        assertFalse(RawSpool145.hotEligible149(recipe.copy(color=color.copy(portrait=null)),false))
        assertFalse(RawSpool145.hotEligible149(recipe.copy(color=color.copy(adjust=Adjust())),false))
        assertFalse(RawSpool145.hotEligible149(recipe.copy(export=recipe.export.copy(ultraHdr=true)),false))
        assertFalse(RawSpool145.hotEligible149(recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOCIAL)),false))
    }
    @Test fun onlyReadyIndependentCurrentExportSession(){
        val key=FrameKey("a".repeat(64),64,48,1,"none","neutral")
        val epoch=PortraitHost.exportModelGeneration12()
        val p=object:PreparedPortrait {
            override val frame=key
            override val algorithm=Algorithm(layer.algorithm,layer.revision,layer.models,0)
            override val faces=emptyList<Face>()
            override fun render(request:RenderRequest): Status=error("eligibility cannot render")
            override fun close()=Unit
        }
        val own=PortraitHost.Session(null,p,key,Outcome.READY,modelEpoch12=epoch)
        val empty=PortraitHost.Session(null,null,key,Outcome.NO_FACE,modelEpoch12=epoch)
        val borrowed=PortraitHost.Session(null,null,key,Outcome.READY,own,epoch)
        assertTrue(own.ready149(epoch))
        assertFalse(own.ready149(epoch+1))
        assertFalse(empty.ready149(epoch))
        assertFalse(borrowed.ready149(epoch))
        empty.close();borrowed.close()
        assertTrue(own.ready149(epoch))
        own.close()
        assertFalse(own.ready149(epoch))
    }
}
