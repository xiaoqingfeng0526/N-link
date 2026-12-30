package com.nikonlink.app.camera.gallery.studio.finish

import java.util.Random
import org.junit.Test
import org.junit.Assert.assertEquals

class GuideWindow16Test {
    @Test fun retainsBothCoefficientFieldsBitForBit() {
        val random = Random(731237)
        val sample=BasicAdjust(temperature=24f,tint=-10f,shadows=17f,highlights=-28f,
            sample=BalanceSample(.75f,1.25f,2f))
        for ((w,h) in listOf(1 to 1, 2 to 19, 13 to 5, 511 to 3, 512 to 8,
            513 to 15, 1001 to 71, 4001 to 29, 8280 to 27)) {
            val pixels=IntArray(w*h){ random.nextInt() }
            for (setting in listOf(BasicAdjust(),sample)) {
                val normal=BasicTone.guide(w,h,setting){y,row->pixels.copyInto(row,0,y*w,(y+1)*w)}
                val window=BasicTone.windowGuide16(w,h,setting,pixels)
                assertEquals(normal.w,window.w)
                assertEquals(normal.h,window.h)
                for(i in normal.a.indices) {
                    assertEquals(normal.a[i].toRawBits(),window.a[i].toRawBits())
                    assertEquals(normal.b[i].toRawBits(),window.b[i].toRawBits())
                }
            }
        }
    }
}
