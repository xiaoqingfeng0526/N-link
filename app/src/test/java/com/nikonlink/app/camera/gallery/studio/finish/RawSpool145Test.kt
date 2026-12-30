package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawSpool145Test {
    private val layer=PortraitLayer("textured","r","b".repeat(64),.65f)
    private val look=AesLook(AesStyle.FLUX.wireId,.7f,.85f)
    private val color=ColorLayer(portrait=layer,aes=look,
        adjust=Adjust(basic=BasicAdjust(highlights=-38f,shadows=28f)))
    private fun accepts(c:ColorLayer=color,physical:Boolean=true,route:AesColorRoute?=AesColorRoute())=
        RawSpool145.supports(FinishRecipe(color=c,export=ExportLayer(sizeMode=SizeMode.SOURCE)),physical,route)
    @Test fun capabilityNotRecipeOrFileIdentity(){
        assertTrue(accepts())
        assertTrue(accepts(color.copy(source=ColorSource.CUBE,cubePath="a.cube",cubeSha256="c".repeat(64))))
        assertTrue(accepts(color.copy(portrait=layer.copy(algorithm="wrinkles_v2",strength=.33f),
            adjust=Adjust(basic=BasicAdjust(shadows=-16f)))))
        assertFalse(accepts(physical=false))
        assertFalse(accepts(route=null))
        assertFalse(accepts(route=AesColorRoute(gpu=true)))
        assertFalse(accepts(route=AesColorRoute(raw12Product=true)))
        assertFalse(accepts(color.copy(adjust=Adjust())))
        assertFalse(accepts(color.copy(aes=null)))
        assertTrue(accepts(color.copy(portrait=null)))
        assertFalse(RawSpool145.hotEligible149(FinishRecipe(color=color.copy(portrait=null),
            export=ExportLayer(sizeMode=SizeMode.SOURCE)),false))
        assertFalse(accepts(color.copy(portrait=layer.copy(nativeTexture=true))))
        assertFalse(accepts(color.copy(portrait=layer.copy(strength=0f))))
        val social=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOCIAL))
        assertFalse(RawSpool145.supports(social,true,AesColorRoute()))
        assertFalse(RawSpool145.supports(social.copy(export=ExportLayer(sizeMode=SizeMode.SOURCE,ultraHdr=true)),true,AesColorRoute()))
        assertNull(RawSpool145.begin(null,color))
    }
    @Test fun trialNotDiagnosticTrace(){
        val a=RawSpool145(1)
        val b=RawSpool145(2)
        assertFalse(a.request(true))
        assertTrue(b.request(true))
        assertFalse(b.request(false))
        assertFalse(RawSpool145(0).request(true))
        assertEquals(8L*1000*3000+(2L shl 20),b.reserve(4L*1000*3000))
    }
}
