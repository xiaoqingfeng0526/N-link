package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Test
import org.junit.Assert.*
import java.util.Random

class Raw12SelectiveScalarTest {
    @Test fun strictFiniteOrdinaryAndOutOfRangeMatchStock() {
        val w=137;val h=83;val gw=11;val gh=13
        val rng=Random(91872914L)
        val guide=BasicTone.Guide(w,h,gw,gh,DoubleArray(gw*gh){.7+rng.nextDouble()*.7},
            DoubleArray(gw*gh){-.55+rng.nextDouble()*.8})
        val settings=listOf(
            BasicAdjust(temperature=14f,tint=-9f,exposure=.18f,highlights=-38f,shadows=28f),
            BasicAdjust(temperature=71f,tint=-88f,exposure=3f,highlights=65f,shadows=-67f,blacks=-73f,whites=49f),
            BasicAdjust(temperature=-47f,tint=65f,exposure=-1.33f,highlights=-2f,shadows=55f,blacks=34f),
        )
        var fast=0;var guarded=0
        for(a in settings){
            assertTrue(BasicTone.SelectiveScalar12.supports(a))
            val scalar=BasicTone.SelectiveScalar12(a,guide)
            val stock=BasicTone.Operator(a,prepared=guide)
            for(y in 0 until h)for(x in 0 until w){
                val code=0xff000000.toInt() or if((x+y)%11==0)0xffffff else rng.nextInt(0x1000000)
                val actual=scalar.opaqueOrStock(code,x,y)
                if(actual==0)guarded++ else {
                    fast++;assertEquals("x=$x y=$y",stock.pixel(code,x,y),actual)
                }
            }
            assertEquals(0,scalar.opaqueOrStock(0x7f7f7f7f,0,0))
            assertEquals(0,scalar.opaqueOrStock(0xff000000.toInt(),-1,3))
        }
        assertTrue("must not be an always-fallback test",fast>8000)
        assertTrue("out-of-gamut must really visit stock",guarded>200)
        val base=settings[0]
        assertFalse(BasicTone.SelectiveScalar12.supports(base.copy(contrast=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(base.copy(saturation=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(base.copy(vibrance=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(BasicAdjust(exposure=.2f)))
    }
}