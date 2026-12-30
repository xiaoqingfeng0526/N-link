package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test

class ReshapeNative54Test {
    private val sha="a".repeat(64)
    private val face=Reshape24.Face(.22f,.09f,.58f,.54f,Reshape24.Point(.32f,.25f),Reshape24.Point(.48f,.25f),
        Reshape24.Point(.4f,.324f),Reshape24.Point(.34f,.401f),Reshape24.Point(.46f,.401f),.97f)
    private val shape=ReshapeHistory48.capture(listOf(Reshape24.Edit(slim=45)),listOf(face),null,sha)
    private val output=ExportLayer(sizeMode=SizeMode.SOURCE)
    private val texture=PortraitLayer("textured","test","c".repeat(64),.64f,nativeTexture=true)
    private val gray=texture.copy(algorithm="neutral_gray")
    private val base=ColorLayer(reshape=shape,portrait=texture)
    private val cube=base.copy(source=ColorSource.CUBE,cubePath="film.cube",cubeSha256="d".repeat(64))
    private val aes=AesLook(AesStyle.FLUX.wireId,.75f,.5f)
    private fun recipe(c:ColorLayer)=FinishRecipe(color=c,export=output)

    @Test fun nativeLayerRequiresItsOwnSourceProviderAndOriginalSize(){
        for(smoother in listOf(texture,gray))for(c in listOf(base,cube,base.copy(aes=aes),cube.copy(aes=aes),
                cube.copy(skinGuard=SkinProtection(.68f)),base.copy(aes=aes,skinGuard=SkinProtection(.72f)))){
            val r=recipe(c.copy(portrait=smoother))
            assertTrue(ReshapeJpeg31.acceptsNative54(r))
            assertFalse(ReshapeJpeg31.acceptsStage52(r,true))
            assertFalse(ReshapeJpeg31.acceptsStage52(r,false))
            assertFalse(ReshapeJpeg31.acceptsColor52(r.color))
            assertFalse(ReshapeJpeg31.acceptsColor54(r.color,SizeMode.SOCIAL))
            assertFalse(ReshapeJpeg31.acceptsNative54(r.copy(export=output.copy(sizeMode=SizeMode.SOCIAL))))
            assertFalse(ReshapeJpeg31.acceptsNative54(r.copy(export=output.copy(ultraHdr=true))))
        }
    }

    @Test fun rejectedNativeCombinationsCannotSilentlyUseAnotherImageOrAProxy(){
        val selected=texture.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(0))
        assertTrue(ReshapeJpeg31.acceptsNative54(recipe(base.copy(portrait=selected))))
        for(c in listOf(base.copy(portrait=selected.copy(selectedSource="b".repeat(64))),
                base.copy(portrait=null),base.copy(portrait=texture.copy(nativeTexture=false)),
                base.copy(portrait=texture.copy(strength=0f)),base.copy(reshape=null),base.copy(reshape="R48;blocked"),
                base.copy(reshape="malformed"),base.copy(skinGuard=SkinProtection(.5f)),
                cube.copy(cubeSha256="bad"),cube.copy(adjust=Adjust(brightness=.03f)))){
            assertFalse(ReshapeJpeg31.acceptsNative54(recipe(c)))
        }
    }

    @Test fun nativeBudgetCountsTheRetainedFieldOnceAndFailsBeforeOutput(){
        val w=7200;val h=6000
        val mesh=Reshape24.build(1200,1000,listOf(face),Reshape24.Edit(chin=100))
        val op=ReshapeRows31(mesh,w,h,96)
        val before=op.preprocessBytes52(true,true,true)
        assertEquals(12L*w*96+6L*w,op.preprocessBytes52(true,true,true,true)-before)
        val field=16L shl 20
        val min=op.scratchBytes
        assertEquals(min,op.admitNative54(min+field,min,field))
        assertEquals(min,op.admitNative54(min+field,Long.MAX_VALUE,field))
        for((initial,left,held) in listOf(Triple(min+field,min-1,field),Triple(min+field-1,min,field),
                Triple(min,min,-1L),Triple(min,min,Long.MAX_VALUE))){
            assertThrows(IllegalArgumentException::class.java){op.admitNative54(initial,left,held)}
        }
    }
}
