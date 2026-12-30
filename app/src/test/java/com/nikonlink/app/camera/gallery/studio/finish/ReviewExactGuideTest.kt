package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ReviewExactGuideTest {
    @Test fun horizontalRowReusePreservesOperationOrderAcrossBandAndCropCoordinates() {
        val rng=Random(433)
        for((w,h) in listOf(1 to 1,11 to 7,8288 to 5520)) {
            val gw=minOf(512,w);val gh=minOf(341,h)
            val g=BasicTone.Guide(w,h,gw,gh,DoubleArray(gw*gh){rng.nextDouble()},
                DoubleArray(gw*gh){rng.nextDouble(-3.0,0.0)})
            val a=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)
            val c=g.ScanRows()
            val reference=BasicTone.Operator(a,prepared=g)
            val revised=BasicTone.Operator(a,prepared=g,cachedRows=true)
            val y=listOf(0,1,2,95,96,97,h-1,h-2,1,2).map{it.coerceIn(0,h-1)}
            for(row in y)for(x in (-1..w)) {
                val z=rng.nextDouble(-16.0,2.0)
                val ev=a.exposure.toDouble()
                val wanted=g.base((x+.5)/w,(row+.5)/h,z,ev)
                assertEquals(wanted.toRawBits(),c.pixel(x,row,z,ev).toRawBits())
                val argb=rng.nextInt()
                assertEquals(reference.pixel(argb,x,row),revised.pixel(argb,x,row))
            }
        }
    }

    @Test fun guideCoordinatesAndQuantizedOperatorAreExactlyStable() {
        val r=Random(40296)
        for((w,h) in listOf(1 to 1,11 to 7,7 to 11,1600 to 1065,8288 to 5520)) {
            val gw=minOf(w,127);val gh=minOf(h,83)
            val g=BasicTone.Guide(w,h,gw,gh,DoubleArray(gw*gh){r.nextDouble()},DoubleArray(gw*gh){r.nextDouble(-3.0,0.0)})
            val palette=IntArray(512){r.nextInt()}
            for(a in listOf(
                BasicAdjust(exposure=.18f, temperature=14f, tint=-9f, shadows=28f,highlights=-38f),
                BasicAdjust(exposure=-1.3f, temperature=-44f, tint=5f, shadows=-10f,highlights=20f,
                    whites=-12f,blacks=20f,contrast=15f,vibrance=10f,saturation=12f)
            )){
                val old=BasicTone.Operator(a,prepared=g)
                val fast=BasicTone.Operator(a,prepared=g,exactFast=true)
                repeat(20_000) {i->
                    val x=when(i%20){0->0;1->w-1;else->r.nextInt(w)}
                    val y=when(i%20){0->0;1->h-1;else->r.nextInt(h)}
                    val px=palette[r.nextInt(palette.size)]
                    val z=r.nextDouble(-16.0,2.0)
                    val ev=a.exposure.toDouble()
                    assertEquals(g.base((x+.5)/w,(y+.5)/h,z,ev).toRawBits(),g.pixelBase(x,y,z,ev).toRawBits())
                    assertEquals(old.pixel(px,x,y),fast.pixel(px,x,y))
                }
            }
        }
    }
}
