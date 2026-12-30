package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class OwnedPointMemo24Test {
    @Test fun eligibilityUsesPointSemanticsAndBudget() {
        val c=ColorLayer(adjust=Adjust(brightness=.25f))
        val r=FinishRecipe(color=c,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=87))
        assertTrue(OwnedPointMemo24.eligible(r))
        assertTrue(OwnedPointMemo24.eligible(r.copy(color=ColorLayer(source=ColorSource.CUBE,
            cubePath="other.cube",cubeSha256="bc".repeat(32)))))
        assertFalse(OwnedPointMemo24.eligible(r.copy(export=r.export.copy(ultraHdr=true))))
        assertFalse(OwnedPointMemo24.eligible(r.copy(color=ColorLayer())))
        assertFalse(OwnedPointMemo24.eligible(r.copy(color=c.copy(
            adjust=Adjust(basic=BasicAdjust(shadows=1f))))))
        assertFalse(OriginalSdrPointColor21.canReserveMemo(64L shl 20))
        assertTrue(OriginalSdrPointColor21.canReserveMemo(67L shl 20))
    }

    @Test fun oneByteBelowReserveSkipsTableAndPreservesPixels() {
        val c=ColorLayer(adjust=Adjust(brightness=.25f))
        val bytes=(66L shl 20)+256L
        val stock=checkNotNull(OriginalSdrPointColor21.prepare(c))
        val low=checkNotNull(OriginalSdrPointColor21.prepareWithMemoBudgetForTest(c,bytes-1))
        val pixels=intArrayOf(-1,-1,0x7f010203,0xff010203.toInt())
        val expected=IntArray(pixels.size){stock.pixel(pixels[it])}
        assertEquals(0L,low.memoReservedBytes)
        assertEquals(stock.retainedBytes,low.retainedBytes)
        low.apply(pixels,2,2){}
        assertArrayEquals(expected,pixels)
        assertNull(low.memoCounts())
    }

    @Test fun collisionsAlphaAndRecipeChangesRemainExact() {
        // The first and third RGB keys have identical high 18 multiplicative hash bits.
        val black=0xff000000.toInt()
        val samples=intArrayOf(black,black,black+75025,black,0x7f000000,-1,-1,0)
        val seen=mutableListOf<Int>()
        for(adjust in listOf(Adjust(brightness=.25f),Adjust(basic=BasicAdjust(exposure=-.75f)))) {
            val c=ColorLayer(adjust=adjust)
            val stock=checkNotNull(OriginalSdrPointColor21.prepare(c))
            val point=checkNotNull(OriginalSdrPointColor21.prepareWithMemoBudgetForTest(c,(66L shl 20)+256L))
            assertNull(point.memoCounts())
            assertEquals((2L shl 20)+256L,point.retainedBytes-stock.retainedBytes)
            val actual=samples.copyOf()
            point.apply(actual,4,2){}
            assertArrayEquals(IntArray(samples.size){stock.pixel(samples[it])},actual)
            assertArrayEquals(longArrayOf(8,4,2),point.memoCounts())
            seen.add(actual[0])
        }
        assertNotEquals(seen[0],seen[1])
    }
}
