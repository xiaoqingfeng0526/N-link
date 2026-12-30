package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.ByteArrayInputStream

class Reshape31Test {
    private fun face()=Reshape24.Face(.22f,.09f,.58f,.54f,Reshape24.Point(.32f,.25f),Reshape24.Point(.48f,.25f),
        Reshape24.Point(.4f,.324f),Reshape24.Point(.34f,.401f),Reshape24.Point(.46f,.401f),.97f)
    private fun body()=requireNotNull(Reshape24.Body.fromPerson(
        ByteArray(128*128){if(it%128 in 38..89)255.toByte() else 0},128,128,.5f,.82f))
    private fun render(w:Int,h:Int,lines:Int,m:Reshape24.Mesh,src:IntArray):IntArray {
        val plan=ReshapeRows31(m,w,h,lines)
        val out=IntArray(w*h)
        var read=0;var wrote=0
        plan.run(plan.scratchBytes,{}, {a,b,dst,at->
            assertEquals(read,a);assertTrue(b>a)
            src.copyInto(dst,at,a*w,b*w)
            read=b
        },{top,pixels->
            assertEquals(wrote,top)
            pixels.copyInto(out,top*w)
            wrote+=pixels.size/w
        })
        assertEquals(h,read);assertEquals(h,wrote)
        return out
    }
    @Test fun samePixelsAcrossPartitionsAndOriginalScale() {
        val w=1333;val h=1335
        val src=IntArray(w*h){0xff000000.toInt() or (it*2317437 and 0xffffff)}
        for(s in listOf(-100,100)) {
            val mesh=Reshape24.build(640,641,listOf(face()),Reshape24.Edit(slim=s,eyes=s,chin=s,waist=s),body())
            val expected=IntArray(w*h)
            mesh.renderRows(src,w,h,0,0,expected)
            assertFalse(src.contentEquals(expected))
            for(lines in listOf(8,29,64,96,128))assertArrayEquals(expected,render(w,h,lines,mesh,src))
            val xy=FloatArray(2)
            var untouched=0
            for(i in src.indices) {
                mesh.displacement((i%w+.5f)/w,(i/w+.5f)/h,xy)
                if(xy[0]==0f && xy[1]==0f) {
                    assertEquals(src[i],expected[i])
                    untouched++
                }
            }
            assertTrue(untouched>w*h/2)
        }
    }
    @Test fun waistNeedsOnlyOneExtraRowAndNoMutationOnDisabled() {
        val w=515;val h=515
        val m=Reshape24.build(256,256,emptyList(),Reshape24.Edit(waist=91),body())
        assertEquals(1,ReshapeRows31(m,w,h,64).halo)
        val src=IntArray(w*h){it*7}
        val expected=IntArray(w*h)
        m.renderRows(src,w,h,0,0,expected)
        assertFalse(src.contentEquals(expected))
        assertArrayEquals(expected,render(w,h,64,m,src))
        val zero=Reshape24.build(256,256,emptyList(),Reshape24.Edit())
        assertArrayEquals(src,render(w,h,96,zero,src))
    }
    @Test fun originalAspectBudgetAndCancellationAreStrict() {
        val mesh=Reshape24.build(500,500,listOf(face()),Reshape24.Edit(slim=65,eyes=60,chin=85))
        assertThrows(IllegalArgumentException::class.java){ReshapeRows31(mesh,500,700,64)}
        assertThrows(IllegalArgumentException::class.java){ReshapeRows31(mesh,10001,10001,64)}
        val p=ReshapeRows31(mesh,500,500,64)
        assertThrows(IllegalArgumentException::class.java){p.run(p.scratchBytes-1,{}, {_,_,_,_->fail()}, {_,_->fail()})}
        var written=0
        assertThrows(InterruptedException::class.java) {
            p.run(p.scratchBytes,{if(written>0)throw InterruptedException()},{_,_,_,_->},{_,_->written++})
        }
        assertEquals(1,written)
    }
    @Test fun stripDecodeRejectsHdrAndMultiPictureMarkers() {
        fun header(v:String) {
            val bytes=byteArrayOf(-1,-40,-1,-30,0,(v.length+2).toByte())+v.toByteArray()+byteArrayOf(-1,-38)
            ReshapeJpeg31.checkSdrHeader(DataInputStream(ByteArrayInputStream(bytes)))
        }
        header("Exif 21496")
        for(tag in listOf("MPF\u0000","hdrgm:Version","urn:iso:std:iso:ts:21496:-1"))
            assertThrows(IllegalArgumentException::class.java){header(tag)}
    }
}
