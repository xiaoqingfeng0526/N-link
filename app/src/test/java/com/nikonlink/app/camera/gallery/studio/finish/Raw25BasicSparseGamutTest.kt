package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Raw25BasicSparseGamutTest {
    @Test fun allTrialArithmeticKeepsExactStockDoubleBits(){
        val rng=Random(512655)
        data class Pick(val r:Double,val g:Double,val b:Double)
        val specials=listOf(-0.0,0.0,1.0,-1e-6,Math.nextDown(-1e-6),Math.nextUp(-1e-6),
            1.0+1e-6,Math.nextUp(1.0+1e-6),1.8,-.2)
        fun same(x:Double,y:Double,z:Double){
            val rgb=BasicTone.Rgb(x,y,z)
            val a=BasicTone.gamut(rgb)
            val b=BasicTone.gamutSparse25(rgb)
            assertEquals(a.r.toRawBits(),b.r.toRawBits())
            assertEquals(a.g.toRawBits(),b.g.toRawBits())
            assertEquals(a.b.toRawBits(),b.b.toRawBits())
        }
        for(x in specials)for(y in specials)for(z in specials)same(x,y,z)
        repeat(21_000){same(rng.nextDouble(-1.0,4.0),rng.nextDouble(-1.0,4.0),rng.nextDouble(-1.0,4.0))}
    }
    @Test fun exactOwnerReceivesExistingFinalBytesIncludingFormerGamutFallback(){
        val w=147;val h=97
        val rng=Random(50995821)
        val a=DoubleArray(143){rng.nextDouble(.58,1.25)}
        val b=DoubleArray(143){rng.nextDouble(-.58,.49)}
        val guide=BasicTone.Guide(w,h,13,11,a,b)
        val settings=listOf(BasicAdjust(shadows=30f,highlights=-45f),
            BasicAdjust(temperature=24f,tint=-15f,exposure=.44f,highlights=-38f,shadows=28f),
            BasicAdjust(temperature=74f,tint=-84f,exposure=2.8f,highlights=59f,shadows=-67f,blacks=-73f,whites=49f),
            BasicAdjust(temperature=-47f,tint=65f,exposure=-1.33f,highlights=-2f,shadows=55f,blacks=34f))
        var guarded=0L
        for(setting in settings){
            val off=BasicTone.SelectiveScalar12(setting,guide)
            val on=BasicTone.SelectiveScalar12(setting,guide,finishExactGamut25=true)
            val stock=BasicTone.Operator(setting,prepared=guide)
            val cached=BasicTone.Operator(setting,prepared=guide,exactFast=true,cachedRows=true)
            var previouslySkipped=0L
            for(y in 0 until h)for(x in 0 until w){
                val rgb=if(x%7==0)0xffffff else rng.nextInt(0x1000000)
                val word=0xff000000.toInt() or rgb
                if(off.opaqueOrStock(word,x,y)==0)previouslySkipped++
                val n=on.opaqueOrStock(word,x,y)
                assertNotEquals(0,n)
                assertEquals(stock.pixel(word,x,y),n)
                assertEquals(cached.pixel(word,x,y),n)
            }
            assertEquals(previouslySkipped,on.exactGamutPixels25)
            guarded+=previouslySkipped
            assertEquals(0,on.opaqueOrStock(0x777fffff,0,0))
            assertEquals(0,on.opaqueOrStock(0xff000000.toInt(),-1,0))
            assertEquals(0,on.opaqueOrStock(0xff000000.toInt(),0,h))
        }
        assertTrue(guarded>1000)
        assertFalse(BasicTone.SelectiveScalar12.supports(BasicAdjust(highlights=15f,contrast=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(BasicAdjust(highlights=15f,saturation=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(BasicAdjust(highlights=15f,vibrance=1f)))
        assertFalse(BasicTone.SelectiveScalar12.supports(BasicAdjust(highlights=0f,exposure=.1f)))
    }
}
