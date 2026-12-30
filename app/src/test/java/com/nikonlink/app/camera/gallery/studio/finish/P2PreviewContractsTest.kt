package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class P2PreviewContractsTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun hdrTopEightMatchesFullScanAcrossThresholds() {
        val random=Random(1918)
        val edge=FloatArray(120){ i -> listOf(-1f,0f,.99f,1f,1.005f,1.009f,1.01f,1.02f)[i%8] }
        val samples=ArrayList<FloatArray>()
        samples+=edge
        // Seven boosted RGB pixels must not be counted 21 times.
        samples+=FloatArray(18*3){if(it<21)1.1f else .2f}
        // Eight distinct boosted pixels split over three nonoverlapping channels.
        samples+=FloatArray(18*3){ i-> if(i/3<8&&i%3==(i/3)%3)1.1f else .2f}
        samples+=FloatArray(18*3){i->when(i%5){0->Float.NEGATIVE_INFINITY;1->Float.NaN;2->Float.POSITIVE_INFINITY;else->1.1f}}
        repeat(80) {
            samples+=FloatArray(random.nextInt(5,250)*3){.64f+random.nextFloat()*.81f}
        }
        for(rgb in samples) {
            val index=RawHdrIndex.build(rgb)
            val gains=mutableListOf(doubleArrayOf(1.0,1.0,1.0),doubleArrayOf(.11,1.0,.25))
            repeat(80){gains+=DoubleArray(3){.36+random.nextDouble()*.68}}
            gains.forEach{(r,g,b)->
                val ref=HdrLinearEvidence.of(rgb,r,g,b)
                assertEquals(ref.maximum,index.maximum(r,g,b),0.0)
                assertEquals(ref.overWhite>=8&&ref.maximum>=1.01,index.eligible(r,g,b))
            }
        }
    }
    @Test fun integerSurfaceMappingHasSamePixelOrderAsCpuCrop() {
        for(w in listOf(7,34,1201))for(h in listOf(5,23,853))
        for(n in 0..3)for(fx in listOf(false,true))for(fy in listOf(false,true)){
            val crop=PhotoCrop(.11f,.17f,.86f,.91f,n,0f,fx,fy)
            val b=crop.bounds(w,h);val (cw,ch)=crop.size(w,h)
            val m=LiveColorPreview.cropMapping(crop,w,h)
            for(y in setOf(0,ch/3,ch/2,ch-1))for(x in setOf(0,cw/3,cw/2,cw-1)){
                val u=(x+.5f)/cw;val v=(y+.5f)/ch
                val mappedX=((u*m[0]+v*m[1]+m[2]).coerceIn(m[6],m[8])*w)
                val mappedY=((u*m[3]+v*m[4]+m[5]).coerceIn(m[7],m[9])*h)
                val(refX,refY)=crop.sourcePixel(x,y,b.width,b.height)
                assertEquals(b.x+refX,floor(mappedX).toInt())
                assertEquals(b.y+refY,floor(mappedY).toInt())
                assertTrue(abs(mappedX-(b.x+refX+.5f))<.001f)
                assertTrue(abs(mappedY-(b.y+refY+.5f))<.001f)
            }
        }
        assertFalse(LiveColorPreview.liveGeometry(PhotoCrop(straighten=.1f)))
    }
    @Test fun wrongOrCancelledUpdatePreservesModelAndCleansTemporaryBytes() {
        val dir=temporary.newFolder()
        val f=dir.resolve("model.onnx")
        val first=byteArrayOf(3,1,4,1,5)
        val next=byteArrayOf(2,7,1,8,2)
        fun install(b:ByteArray,reference:ByteArray,cp:()->Unit={}){
            val hash=VerifiedModelFile.digest(ByteArrayInputStream(reference))
            VerifiedModelFile.install(f,reference.size.toLong(),hash,ByteArrayInputStream(b),cp,{})
        }
        install(first,first);assertArrayEquals(first,f.readBytes())
        listOf(next.copyOf(3),next.copyOf(6),byteArrayOf(3,1,4,1,6)).forEach { bad->
            assertTrue(runCatching{install(bad,next)}.isFailure)
            assertArrayEquals(first,f.readBytes());assertEquals(listOf("model.onnx"),dir.list()?.toList())
        }
        var checks=0
        assertTrue(runCatching{install(next,next){if(++checks==3)error("cancel before commit")}}.isFailure)
        assertArrayEquals(first,f.readBytes());assertEquals(listOf("model.onnx"),dir.list()?.toList())
        install(next,next)
        assertArrayEquals(next,f.readBytes());assertEquals(listOf("model.onnx"),dir.list()?.toList())
    }
}
