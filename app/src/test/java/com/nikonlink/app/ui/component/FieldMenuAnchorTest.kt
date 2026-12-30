package com.nikonlink.app.ui.component

import androidx.compose.ui.unit.*
import org.junit.Assert.*
import org.junit.Test

class FieldMenuAnchorTest {
    @Test fun portraitAndLandscapeFollowTheAnchorAndAvoidInsets() {
        val edges=IntRect(32,24,18,36)
        val provider=FieldMenuAnchor(edges,8)
        for(window in listOf(IntSize(384,853),IntSize(853,384),IntSize(1067,667))) {
            val size=IntSize(200,170)
            val upper=IntRect(45,44,89,88)
            val lower=IntRect(window.width-86,window.height-96,window.width-42,window.height-52)
            for(direction in listOf(LayoutDirection.Ltr,LayoutDirection.Rtl)) {
                val a=provider.calculatePosition(upper,window,direction,size)
                val b=provider.calculatePosition(lower,window,direction,size)
                assertEquals(IntOffset(upper.left,upper.bottom+8),a)
                assertEquals(IntOffset(lower.right-size.width,lower.top-size.height-8),b)
            }
        }
    }
    @Test fun centeredRtlAnchorAndTallMenuAreClippedToSafeWindow() {
        val provider=FieldMenuAnchor(IntRect(30,20,30,50),8)
        val size=IntSize(260,290)
        val anchor=IntRect(378,156,422,200)
        val window=IntSize(800,380)
        val rtl=provider.calculatePosition(anchor,window,LayoutDirection.Rtl,size)
        val ltr=provider.calculatePosition(anchor,window,LayoutDirection.Ltr,size)
        assertEquals(anchor.right-size.width,rtl.x)
        assertEquals(anchor.left,ltr.x)
        for(p in listOf(ltr,rtl)){
            assertTrue(p.y>=20 && p.y+size.height<=330)
            assertTrue(p.x>=30 && p.x+size.width<=770)
        }
    }
}
