package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class P0MaskCoverageMatrixTest {
    private val width=41
    private val height=25
    private val original=IntArray(width*height) { i ->
        val x=i%width
        0xff000000.toInt() or ((34+4*x) shl 16) or ((47+3*x) shl 8) or (56+2*x)
    }

    private fun bitmap(pixels:IntArray,rows:Int=height)=Bitmap.createBitmap(pixels,width,rows,Bitmap.Config.ARGB_8888)
    private fun mask(kind:LocalMaskKind)=LocalMask(kind,exposure=.50f,whites=38f,blacks=-55f,tint=17f,
        contrast=35f,hue=43f,feather=70f,low=43f,high=69f,falloff=19f,
        raster=if(kind.requiresRaster)LocalRaster.of(width,height,ByteArray(original.size){i ->
            when(val x=i%width){in 0..10->0;in 31..40->255.toByte();else->((x-10)*255/21).toByte()}
        })else null,
        strokes=if(kind==LocalMaskKind.BRUSH)listOf(LocalStroke(listOf(LocalPoint(.3f,.36f),LocalPoint(.62f,.58f)),.17f)) else emptyList())

    private fun full(masks:List<LocalMask>):IntArray {
        val ref=bitmap(original)
        val out=LocalDevelop.mask(ref,ref,masks)
        return try {IntArray(original.size).also { out.getPixels(it,0,width,0,0,width,height) }}
        finally {if(out!==ref)out.recycle();ref.recycle()}
    }

    private fun band(masks:List<LocalMask>,rows:Int):IntArray {
        val out=original.copyOf()
        val adjust=LocalDevelop.maskRows(masks,width,height)
        for(y in 0 until height step rows){
            val n=minOf(rows,height-y)
            val p=original.copyOfRange(y*width,(y+n)*width)
            val ref=bitmap(p,n)
            try {adjust(p,ref,y);p.copyInto(out,y*width)}
            finally {ref.recycle()}
        }
        return out
    }

    @Test fun everyMaskKindUsesControlsAndBandCoordinates() {
        for(kind in LocalMaskKind.entries){
            val m=mask(kind)
            val forward=full(listOf(m))
            val reverse=full(listOf(m.copy(invert=true)))
            assertTrue("$kind missing adjustment",forward.indices.any{forward[it]!=original[it]})
            assertTrue("$kind missing inverted adjustment",reverse.indices.any{reverse[it]!=original[it]})
            assertTrue("$kind missing uncovered pixels",forward.indices.any{forward[it]==original[it]&&reverse[it]!=original[it]})
            assertTrue("$kind missing overlapping soft coverage",forward.indices.any{forward[it]!=original[it]&&reverse[it]!=original[it]})
            assertArrayEquals("$kind zero-strength coverage",original,full(listOf(m.copy(opacity=0f))))
            assertArrayEquals("$kind full vs 3-row stream",forward,band(listOf(m),3))
            assertArrayEquals("$kind inverted vs 7-row stream",reverse,band(listOf(m.copy(invert=true)),7))
        }
    }

    @Test fun emptyFullAndOverlappingOrderedMasksAreNotInterchangeable() {
        val m=mask(LocalMaskKind.SKY)
        val zero=LocalRaster.of(width,height,ByteArray(original.size))
        val max=LocalRaster.of(width,height,ByteArray(original.size){-1})
        assertArrayEquals(original,full(listOf(m.copy(raster=zero))))
        assertArrayEquals(full(listOf(m.copy(raster=max))),full(listOf(m.copy(raster=zero,invert=true))))
        val second=mask(LocalMaskKind.LINEAR).copy(exposure=-.95f,tint=-30f,hue=-55f)
        val layered=full(listOf(m,second))
        val order=full(listOf(second,m))
        assertTrue(layered.indices.any{layered[it]!=order[it]})
        assertTrue(layered.indices.any{layered[it]!=original[it]})
        assertTrue(layered.indices.any{layered[it]==original[it]})
        assertArrayEquals(layered,band(listOf(m,second),3))
        assertArrayEquals(layered,band(listOf(m,second),11))
    }
}
