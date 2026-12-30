package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class ReshapeBoundaryP1Test {
    private fun face(x:Float,y:Float=.25f)=Reshape24.Face(x-.18f,y-.16f,x+.18f,y+.37f,
        Reshape24.Point(x-.08f,y),Reshape24.Point(x+.08f,y),Reshape24.Point(x,y+.074f),
        Reshape24.Point(x-.06f,y+.151f),Reshape24.Point(x+.06f,y+.151f),.97f)

    // A protected face can be pixel-exact inside its box while a bilinear tap
    // still duplicates its edge colours onto a neighbouring output pixel.
    private fun checkBoundary(target:Reshape24.Face,other:Reshape24.Face,edit:Reshape24.Edit) {
        val m=Reshape24.build(320,320,listOf(target,other),edit)
        for(n in listOf(320,160,641)){
            val matte=ByteArray(n*n){k->
                val u=(k%n+.5f)/n;val v=(k/n+.5f)/n
                if(u in other.left..other.right && v in other.top..other.bottom) (-1).toByte() else 0
            }
            val warped=m.reproject(matte,n,n)
            val leaks=matte.indices.count{matte[it]!=warped[it]}
            assertEquals("matte spill at $n",0,leaks)
            val rgb=IntArray(n*n){k->(0xff000000.toInt() or ((k%n and 255) shl 8) or ((k/n and 255) shl 16)) or (matte[k].toInt() and 255)}
            val out=IntArray(rgb.size)
            m.renderRows(rgb,n,n,0,0,out)
            var moved=0
            for(k in rgb.indices){
                if(matte[k].toInt()!=0)assertEquals(rgb[k],out[k])
                assertEquals(rgb[k] and 255,out[k] and 255)
                if(rgb[k]!=out[k])moved++
            }
            assertTrue("edit silently lost at $n",moved>50)
        }
    }

    @Test fun rightFaceDoesNotBleedIntoJaw()=
        checkBoundary(face(.4f),face(.731f),Reshape24.Edit(slim=100))
    @Test fun leftFaceDoesNotBleedIntoJaw()=
        checkBoundary(face(.6f),face(.269f),Reshape24.Edit(slim=100))
    @Test fun lowerFaceDoesNotBleedIntoChin()=
        checkBoundary(face(.5f),face(.5f,.661f),Reshape24.Edit(chin=100))
}
