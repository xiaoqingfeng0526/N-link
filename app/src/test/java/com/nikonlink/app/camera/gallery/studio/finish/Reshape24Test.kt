package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class Reshape24Test {
    private fun face(cx:Float)=Reshape24.Face(cx-.18f,.09f,cx+.18f,.62f,
        Reshape24.Point(cx-.08f,.25f),Reshape24.Point(cx+.08f,.25f),
        Reshape24.Point(cx,.324f),Reshape24.Point(cx-.06f,.401f),
        Reshape24.Point(cx+.06f,.401f),.97f)
    private val faces=listOf(face(.4f))
    private val body=ByteArray(128*128){if(it%128 in 38..89)255.toByte()else 0}
    private fun band(mask:ByteArray=body)=Reshape24.Body.fromPerson(mask,128,128,.5f,.73f)

    @Test fun blankZeroPixelExactAndNoAlias(){
        val src=IntArray(257*189){it*173}
        val out=IntArray(src.size)
        val m=Reshape24.build(257,189,emptyList(),Reshape24.Edit())
        m.renderRows(src,257,189,0,0,out)
        assertArrayEquals(src,out)
        assertThrows(IllegalArgumentException::class.java){m.renderRows(src,257,189,0,0,src)}
    }

    @Test fun reliableTwoWaySampling(){
        val positive=Reshape24.build(400,400,faces,Reshape24.Edit(slim=75,eyes=60,chin=40))
        val negative=Reshape24.build(400,400,faces,Reshape24.Edit(slim=-75,eyes=-60,chin=-40))
        val p=FloatArray(2);val q=FloatArray(2)
        for((x,y) in listOf(.55f to .35f,.34f to .25f,.4f to .49f)){
            positive.displacement(x,y,p);negative.displacement(x,y,q)
            assertTrue(p[0]*q[0]+p[1]*q[1]<0f)
        }
        positive.displacement(.34f,.25f,p);assertTrue(p[0]<0)
        positive.displacement(.55f,.35f,p);assertTrue(p[0]>0)
        positive.displacement(.4f,.49f,p);assertTrue(p[1]>0)
    }

    @Test fun noAmbiguousSelectionAndNoUnstablePose(){
        fun reject(fs:List<Reshape24.Face>,edit:Reshape24.Edit=Reshape24.Edit(eyes=90)){
            assertThrows(IllegalArgumentException::class.java){Reshape24.build(512,512,fs,edit)}
        }
        reject(emptyList());reject(faces,Reshape24.Edit(face=1,eyes=10))
        reject(listOf(face(.4f).copy(nose=Reshape24.Point(.65f,.33f))))
        reject(listOf(face(.4f).copy(confidence=.45f)))
        reject(listOf(face(.4f).copy(eyeL=face(.4f).eyeR)))
        reject(faces,Reshape24.Edit(waist=35))
        assertThrows(IllegalArgumentException::class.java){Reshape24.Edit(eyes=101)}
        assertThrows(IllegalArgumentException::class.java){Reshape24.Point(Float.NaN,.4f)}
    }

    @Test fun neighboringFaceAndOuterFrameAreFixed(){
        val close=listOf(face(.4f),face(.68f))
        val grid=Reshape24.build(500,500,close,Reshape24.Edit(eyes=100,slim=100,chin=-100))
        val uv=FloatArray(2)
        for(y in 0..500)for(x in 0..500){
            val u=x/500f;val v=y/500f
            if(x in 1..499 && y in 1..499 && !(u in .501f.. .859f && v in .091f.. .619f))continue
            grid.displacement(u,v,uv)
            assertEquals(0f,uv[0],1e-7f);assertEquals(0f,uv[1],1e-7f)
        }
    }

    @Test fun everyBilinearCornerHasPositiveJacobian(){
        // For a bilinear map the determinant is affine within a cell.
        val d=FloatArray(2)
        for(s in listOf(-100,100))for(e in listOf(-100,100))for(c in listOf(-100,100)) {
            val m=Reshape24.build(320,320,faces,Reshape24.Edit(eyes=e,slim=s,chin=c))
            val corners=Array(4){FloatArray(2)}
            for(y in 0 until m.ny)for(x in 0 until m.nx) {
                for(i in 0..3){
                    val u=(x+i%2).toFloat()/m.nx;val v=(y+i/2).toFloat()/m.ny
                    m.displacement(u,v,d);corners[i][0]=u+d[0];corners[i][1]=v+d[1]
                }
                for(j in 0..1)for(i in 0..1){
                    val a=corners[j*2];val b=corners[j*2+1];val k=corners[i];val z=corners[i+2]
                    val det=((b[0]-a[0])*(z[1]-k[1])-(b[1]-a[1])*(z[0]-k[0]))*m.nx*m.ny
                    assertTrue(det>.15f)
                }
            }
        }
    }

    @Test fun rejectTruncatedMaskNoSubjectAndWrongAnchor(){
        assertNull(band(ByteArray(body.size)))
        assertNull(band(ByteArray(body.size){255.toByte()}))
        assertNull(Reshape24.Body.fromPerson(body,128,128,.07f,.73f))
        val valid=checkNotNull(band())
        val grid=Reshape24.build(500,500,emptyList(),Reshape24.Edit(waist=100),valid)
        val xy=FloatArray(2)
        grid.displacement(.69f,.73f,xy);assertTrue(xy[0]>0f)
        grid.displacement(.76f,.73f,xy);assertEquals(0f,xy[0],1e-7f)
        grid.displacement(.5f,.73f,xy);assertEquals(0f,xy[0],1e-7f)
        assertThrows(IllegalArgumentException::class.java){
            Reshape24.build(500,500,faces,Reshape24.Edit(waist=75),valid)
        }
    }

    @Test fun bodyLimitDoesNotWeakenExistingFace() {
        val f=face(.4f).copy(bottom=.54f)
        val chosen=checkNotNull(Reshape24.Body.fromPerson(body,128,128,.5f,.82f))
        val edit=Reshape24.Edit(slim=70,eyes=45,chin=25)
        val a=Reshape24.build(500,500,listOf(f),edit)
        val b=Reshape24.build(500,500,listOf(f),edit.copy(waist=100),chosen)
        val p=FloatArray(2);val q=FloatArray(2)
        for(y in 0..300)for(x in 0..500){
            a.displacement(x/500f,y/500f,p)
            b.displacement(x/500f,y/500f,q)
            assertArrayEquals(p,q,0f)
        }
    }

    @Test fun cancellationAndAspectMismatchAreNotSuccess(){
        assertThrows(InterruptedException::class.java){
            Reshape24.build(400,400,faces,Reshape24.Edit(eyes=85)){throw InterruptedException()}
        }
        val m=Reshape24.build(400,400,faces,Reshape24.Edit(eyes=85))
        val a=IntArray(80*100)
        assertThrows(IllegalArgumentException::class.java){m.renderRows(a,80,100,0,0,a.copyOf())}
        assertThrows(InterruptedException::class.java){
            m.renderRows(IntArray(80*80),80,80,0,0,IntArray(80*80)){throw InterruptedException()}
        }
    }
}
