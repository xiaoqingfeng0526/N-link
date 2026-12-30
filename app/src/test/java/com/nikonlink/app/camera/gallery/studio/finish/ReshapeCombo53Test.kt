package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test

class ReshapeCombo53Test {
    private val face=Reshape24.Face(.22f,.09f,.58f,.54f,Reshape24.Point(.32f,.25f),Reshape24.Point(.48f,.25f),
        Reshape24.Point(.4f,.324f),Reshape24.Point(.34f,.401f),Reshape24.Point(.46f,.401f),.97f)
    private val sha="a".repeat(64)
    private val shape=ReshapeHistory48.capture(listOf(Reshape24.Edit(slim=45,chin=100)),listOf(face),null,sha)
    private val guard=SkinProtection(.65f)
    private val look=AesLook(AesStyle.FLUX.wireId,.7f,.8f)
    private val cube=ColorLayer(ColorSource.CUBE,cubePath="film.cube",cubeSha256="b".repeat(64),reshape=shape,skinGuard=guard)
    private val aes=ColorLayer(reshape=shape,skinGuard=guard,aes=look)
    private val output=ExportLayer(sizeMode=SizeMode.SOURCE)
    private fun accepts(c:ColorLayer,operator:Boolean=true)=
        ReshapeJpeg31.acceptsStage52(FinishRecipe(color=c,export=output),operator)

    @Test fun protectionRequiresGradeOperatorAndCompatibleGeometry(){
        val texture=PortraitLayer("textured","rev",sha,.5f,nativeTexture=true)
        for(c in listOf(cube,aes,cube.copy(aes=look),cube.copy(aes=look.copy(strength=0f)))){
            assertTrue(ReshapeJpeg31.acceptsColor52(c.copy(reshape=null)))
            assertTrue(accepts(c))
            assertFalse(accepts(c,false))
            assertFalse(accepts(c.copy(reshape=null)))
            assertFalse(accepts(c.copy(portrait=texture)))
            assertFalse(accepts(c.copy(reshape="corrupt")))
        }
        assertFalse(accepts(aes.copy(aes=null)))
        assertFalse(accepts(aes.copy(aes=look.copy(strength=0f))))
        assertFalse(accepts(cube.copy(cubeSha256="")))
        assertFalse(accepts(cube.copy(cubePath=null)))
        val chosen=guard.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(0))
        assertTrue(accepts(cube.copy(skinGuard=chosen)))
        assertFalse(accepts(cube.copy(skinGuard=chosen.copy(selectedSource="b".repeat(64)))))
    }

    @Test fun inputAndOutputRowsRemainCompleteAcrossHaloAndInactiveCells(){
        for((w,h) in listOf(64 to 64,257 to 257,1021 to 1021)){
            val m=Reshape24.build(500,500,listOf(face),Reshape24.Edit(chin=100))
            for(n in listOf(8,37,96,128)){
                val op=ReshapeRows31(m,w,h,n)
                val unguarded=op.preprocessBytes52(true,true)
                val guarded=op.preprocessBytes52(true,true,true)
                assertEquals(8L*131072+(h+7L)/8+128L,guarded-unguarded)
                val seen=IntArray(h);val emitted=IntArray(h)
                var next=0
                op.runPrepared53(op.scratchBytes,{}, {a,top,count->
                    assertEquals(next,top)
                    assertEquals(w*count,a.size)
                    for(y in top until top+count){
                        assertEquals(y,a[(y-top)*w])
                        seen[y]++
                    }
                    a.fill(0xff347621.toInt())
                    next+=count
                }, {a,b,dst,offset->
                    for(y in a until b)dst.fill(y,offset+(y-a)*w,offset+(y-a+1)*w)
                }, {top,a->
                    for(y in top until top+a.size/w)emitted[y]++
                    assertTrue(a.all{it==0xff347621.toInt()})
                })
                assertTrue(seen.all{it==1} && emitted.all{it==1})
            }
        }
    }

    @Test fun canceledLastPrefixAndInsufficientScratchCannotFinish(){
        val op=ReshapeRows31(Reshape24.build(320,320,listOf(face),Reshape24.Edit(chin=80)),293,293,96)
        var canceled=false
        var written=0
        assertThrows(InterruptedException::class.java){
            op.runPrepared53(op.scratchBytes,{if(canceled)throw InterruptedException()},
                {_,top,n->canceled=top+n==293},{_,_,_,_->},{_,p->written+=p.size/293})
        }
        assertTrue(canceled && written<293)
        assertThrows(IllegalArgumentException::class.java){
            op.runPrepared53(op.scratchBytes-1,{}, {_,_,_->fail()}, {_,_,_,_->fail()}, {_,_->fail()})
        }
    }
}
