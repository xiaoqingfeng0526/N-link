package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

/** Pure ticket/gate tests. No Android, file, model, credentials, or network needed. */
class ColorOriginal55Test {
    private val sha="7f".repeat(32)
    private val uri="content://local.fixture/a.jpg"
    private val aes=AesLook(AesStyle.FLUX.wireId,.7f,.53f)
    private val recipe=FinishRecipe(color=ColorLayer(aes=aes))
    private fun request(r:FinishRecipe=recipe)=ColorOriginal55.Request(uri,sha,751,997,7,r)

    @Test fun cannotReusePreviousWindowAfterAtoBtoA(){
        val a=request()
        val b=request(recipe.copy(color=ColorLayer(aes=aes.copy(localStrength=.07f))))
        val back=request()
        a.requireCurrent(a)
        listOf(b,back,null).forEach { newer ->
            assertThrows(CancellationException::class.java){a.resolve({newer}){error("no late analysis")}}
        }
        var active=a
        assertThrows(CancellationException::class.java){
            a.resolve({active}){
                active=back
                AesCoefficients(FloatArray(99),FloatArray(12),FloatArray(96),33,2,2,2)
            }
        }
    }

    @Test fun noUncoloredFallbackIfWholeImagePredictionMissing(){
        val a=request()
        var count=0
        assertThrows(IllegalArgumentException::class.java){a.resolve({a}){count++;null}}
        assertEquals(1,count)
    }

    @Test fun sourceAndPhysicalDimensionsMustAgree(){
        val a=request()
        a.requireSource(uri,sha,751,997,7)
        assertThrows(IllegalArgumentException::class.java){a.requireSource(uri,"14".repeat(32),751,997,7)}
        assertThrows(IllegalArgumentException::class.java){a.requireSource(uri,null,751,997,7)}
        assertThrows(IllegalArgumentException::class.java){a.requireSource(uri,sha,997,751,7)}
        assertThrows(IllegalArgumentException::class.java){a.requireSource(uri,sha,751,997,5)}
        assertThrows(IllegalArgumentException::class.java){a.requireSource(uri+"2",sha,751,997,7)}
    }

    @Test fun onlySupportedUncroppedSdrCombinations(){
        val c=ColorLayer(ColorSource.CUBE,cubePath="example.cube",cubeSha256=sha)
        val effects=listOf(c,c.copy(aes=aes),recipe.color)
        effects.forEach{
            assertTrue(ColorOriginal55.accepts(recipe.copy(color=it)))
            assertFalse(ColorOriginal55.accepts(recipe.copy(color=it,export=ExportLayer(ultraHdr=true))))
            assertFalse(ColorOriginal55.accepts(recipe.copy(color=it.copy(reshape="x"))))
            assertFalse(ColorOriginal55.accepts(recipe.copy(color=it.copy(skinGuard=SkinProtection(.5f)))))
            assertFalse(ColorOriginal55.accepts(recipe.copy(color=it.copy(portrait=PortraitLayer("textured","r1",sha,.8f)))))
            val exposed=it.copy(adjust=Adjust(basic=BasicAdjust(exposure=.5f)))
            assertEquals(it==c,ColorOriginal55.accepts(recipe.copy(color=exposed)))
        }
        listOf(ColorLayer(),ColorLayer(aes=aes.copy(strength=0f)),c.copy(cubePath=null),
            c.copy(cubeSha256=""),c.copy(aes=aes.copy(localStrength=Float.NaN)),c.copy(aes=aes.copy(styleId="?")),
            c.copy(aes=aes.copy(strength=1.1f))).forEach{assertFalse(ColorOriginal55.accepts(recipe.copy(color=it)))}
    }
}
