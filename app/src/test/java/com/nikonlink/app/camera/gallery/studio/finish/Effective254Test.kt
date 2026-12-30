package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class Effective254Test {
    private val face=PortraitLayer("textured","1","0".repeat(64),0f)
    private val ai=AesLook("firered_edit_v1p1",0f,.8f)
    private val off=ColorLayer(portrait=face,aes=ai,skinGuard=SkinProtection(0f),
        staticBase=StaticColorBase("absent","0".repeat(64),"",0f,StaticBaseScope.PORTABLE))
    private val mask=LocalMask(LocalMaskKind.PERSON,opacity=0f,exposure=1f)
    @Test fun neutralIsIdentity(){
        val r=FinishRecipe(color=off)
        val v=r.effective254()
        assertEquals(FinishRecipe(),v)
        assertSame(v,v.effective254())
        assertSame(off,r.color)
        assertFalse(BaseColorRuntime.needs(v.color))
    }
    @Test fun keepsActiveOperators(){
        val look=ai.copy(strength=.1f,localStrength=0f)
        val real=off.copy(aes=look,source=ColorSource.CUBE,filterIntensity=0f,finishing=DevelopFinish(bloom=22f))
        val c=FinishRecipe(color=real).effective254().color
        assertEquals(look,c.aes)
        assertEquals(ColorSource.CUBE,c.source)
        assertEquals(22f,c.finishing.bloom,0f)
        assertNull(c.portrait)
        assertTrue(BaseColorRuntime.needs(c))
    }
    @Test fun inactiveControlsDoNotChangeRouting(){
        val r=FinishRecipe(color=off.copy(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,filterIntensity=0f,
            finishing=DevelopFinish(midpoint=22f,grainSize=12f,highlightProtection=93f)),
            photoLocal=PhotoLocal(masks=listOf(mask)),automaticMasks=listOf(AutoMaskCommand(mask)))
        assertEquals(FinishRecipe(),r.effective254())
        assertEquals(1,r.automaticMasks.size)
        assertEquals(1,r.photoLocal.masks.size)
    }
    @Test fun activeMaskIsPreserved(){
        val m=mask.copy(opacity=83f)
        val r=FinishRecipe(photoLocal=PhotoLocal(masks=listOf(mask,m)),automaticMasks=listOf(AutoMaskCommand(m)))
        val v=r.effective254()
        assertEquals(listOf(m),v.photoLocal.masks)
        assertEquals(r.automaticMasks,v.automaticMasks)
        assertThrows(IllegalArgumentException::class.java){AutoMaskResolver.requireRenderable178(v)}
    }
    @Test fun nativeEdgeInBothOrientations(){
        assertFalse(exceedsBitmap254(8256,5504))
        assertTrue(exceedsBitmap254(8257,5520))
        assertTrue(exceedsBitmap254(5520,8280))
        assertTrue(exceedsBitmap254(8288,5520))
    }
}
