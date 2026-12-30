package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Selection
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import com.nikonlink.portrait.pixelmaster.PortraitDelta25
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitOwner53Test {
    private fun face(left:Int,top:Int,id:Int)=Faces.Region(Rect(left,top,left+40,top+40),
        ByteArray(1600){-1},.98f,id)
    private val frame=FrameKey("c".repeat(64),480,480,1,"optics-off","neutral")

    @Test fun excludesOtherCropAndInterpolationMarginWithoutReassigningEitherId(){
        val a=face(4,4,0)
        val b=face(30,14,1)
        b.alpha[10*40+5]=0
        val regions=listOf(a,b)
        val catalog=PixelMasterEngine.catalog24(frame,80,80,regions)
        Faces.separateOwners53(regions,null)
        assertEquals(catalog,PixelMasterEngine.catalog24(frame,80,80,regions))
        assertSame(a,PixelMasterEngine.targets24(catalog,regions,Selection(Target.MAIN_FACE)).single())
        assertSame(b,PixelMasterEngine.targets24(catalog,regions,Selection(Target.SELECTED_THIS_IMAGE,listOf(1))).single())
        assertTrue(runCatching{PixelMasterEngine.targets24(catalog,regions,Selection(Target.SELECTED_THIS_IMAGE,listOf(2)))}.isFailure)
        for((target,other) in listOf(a to b,b to a)){
            assertTrue(target.alpha.any{it.toInt()!=0})
            for(y in other.rect.top*6 until other.rect.bottom*6)
                for(x in other.rect.left*6 until other.rect.right*6)
                    assertEquals(0f,NativePhoto.mask(target,x,y,480,480,80,80),0f)
        }
    }

    @Test fun disjointOrTouchingFacesAndSinglePortraitAreBitExact(){
        val a=face(3,0,0)
        val b=face(43,4,1)
        val c=face(96,90,2)
        val all=listOf(a,b,c)
        val before=all.map{it.alpha.clone()}
        Faces.separateOwners53(listOf(a),null)
        Faces.separateOwners53(all,null)
        all.forEachIndexed{i,r->assertArrayEquals(before[i],r.alpha)}
    }

    @Test fun cancellationAndCompleteOcclusionDoNotCreateFalseOwnership(){
        val all=listOf(face(0,0,0),face(0,0,1))
        assertThrows(InterruptedException::class.java){Faces.separateOwners53(all){true}}
        Faces.separateOwners53(all,null)
        assertEquals(listOf(0,1),all.map{it.id})
        assertTrue(all.all{r->r.alpha.all{it.toInt()==0}})
    }

    private fun occluded():List<Faces.Region>{
        val main=face(3,3,0).apply{alpha[0]=0}
        val hidden=Faces.Region(Rect(10,10,26,26),ByteArray(256){-1}.apply{this[0]=0},.9f,1)
        return listOf(main,hidden).also{Faces.separateOwners53(it,null)}
    }

    @Test fun lostWrinkleSupportOnlyDefersToAnotherSuccessfullyInferredFace(){
        val pair=occluded()
        assertTrue(pair[1].lostWrinkleSupport53)
        var runs=0
        val predict=Wrinkle44.Model{input->runs++;input.copyOf(3*512*512)}
        val failure=assertThrows(IllegalStateException::class.java){
            WrinkleField44.prepareWithModel53(IntArray(64*64),64,64,pair.drop(1),false,null,predict)
        }
        assertEquals("LOW_CONFIDENCE",failure.message)
        assertEquals(0,runs)
        val result=WrinkleField44.prepareWithModel53(IntArray(64*64),64,64,pair.reversed(),false,null,predict)
        assertEquals(1,runs)
        assertSame(pair[1],result.patches[0].face)
        assertTrue(result.patches[0].delta.all{it.toInt()==0})
        assertSame(pair[0],result.patches[1].face)
        val bad=assertThrows(java.io.IOException::class.java){
            WrinkleField44.prepareWithModel53(IntArray(64*64),64,64,pair.reversed(),false,null){
                throw java.io.IOException("model failed")
            }
        }
        assertEquals("model failed",bad.message)
    }

    @Test fun priorInvalidMasksAreNotClassifiedAsOverlapLoss(){
        val regions=listOf(face(0,0,0),face(0,0,1))
        Faces.separateOwners53(regions,null)
        assertFalse(regions.any{it.lostWrinkleSupport53})
        assertThrows(IllegalArgumentException::class.java){
            WrinkleField44.prepareWithModel53(IntArray(64*64),64,64,regions,false,null){error("unreachable")}
        }
    }

    @Test fun wrinkleCacheRechecksHiddenOnlyAndPendingOnlyButReusesValidStacks(){
        val faces=occluded()
        val free=128L shl 20
        val seed=requireNotNull(PortraitDelta25.create(frame,64,64,faces,IntArray(4096),0,free))
        val algorithms=PixelMasterEngine().use{it.capabilities()}
        val wrinkle=algorithms.single{it.id==Wrinkle44.MODEL}
        val tone=algorithms.single{it.id=="face_skin_unify"}
        fun cached(n:Int)=PortraitCore.Field(64,64).apply{
            for(f in faces.take(n))patches.add(PortraitCore.Patch(f,ShortArray(3*f.alpha.size)))
        }
        fun attempt(n:Int,choice:Selection,alg:com.nikonlink.portrait.api.Algorithm=wrinkle)=
            seed.build(frame,0,mapOf(alg to cached(n)),listOf(alg to choice),free,{}){
                _,_->error("this case should reuse or fall back before inference")
            }
        val hidden=Selection(Target.SELECTED_THIS_IMAGE,listOf(1))
        val all=Selection(Target.ALL_RELIABLE)
        assertNull(attempt(2,hidden))
        assertNull(attempt(1,all))
        assertEquals(2,requireNotNull(attempt(2,all)).reused)
        assertEquals(1,requireNotNull(attempt(1,Selection(Target.MAIN_FACE))).reused)
        assertEquals(1,requireNotNull(attempt(2,hidden,tone)).reused)
    }

    @Test fun adjacentCropsRemainSeparateAtFractionalProjectionOnBothRenderers(){
        for(gap in listOf(-1,0,1,2))for(axis in 0..2){
            val first=face(3,3,0)
            val next=face(if(axis==1)3 else 43+gap,if(axis==0)3 else 43+gap,1)
            Faces.separateOwners53(listOf(first,next),null)
            for((target,other) in listOf(first to next,next to first)){
                val patch=PortraitCore.Patch(target,ShortArray(target.alpha.size*3){i->
                    if(target.alpha[i/3].toInt()==0)0 else 32640
                })
                for(width in listOf(54,96,97,149,327,3008,8256)){
                    val height=width+1
                    val projected=NativePhoto.up(other.rect,width,height,96,96)
                    for(x in listOf(projected.left,projected.left+1,projected.centerX(),projected.right-2,projected.right-1))
                        for(y in listOf(projected.top,projected.top+1,projected.centerY(),projected.bottom-2,projected.bottom-1)){
                            val centerX=(x+.5)*96/width
                            val centerY=(y+.5)*96/height
                            // Downsampling can put adjacent outward-rounded boxes on a common
                            // output column. Classify this case by the actual sample center.
                            if(width<96 && (centerX<other.rect.left || centerX>=other.rect.right ||
                                centerY<other.rect.top || centerY>=other.rect.bottom))continue
                            assertEquals(0f,NativePhoto.mask(target,x,y,width,height,96,96),0f)
                            assertEquals(0f,PortraitCore.dx(patch,(centerX-.5).toFloat(),(centerY-.5).toFloat(),0),0f)
                        }
                }
            }
        }
    }

    @Test fun crowdedSmallFaceKeepsItsIdentityEvenWhenOnlyOneSupportColumnRemains(){
        val central=face(0,0,0).apply{alpha[0]=0}
        val small=Faces.Region(Rect(30,12,42,24),ByteArray(144){-1}.apply{this[0]=0},.96f,1)
        val faces=listOf(central,small)
        Faces.separateOwners53(faces,null)
        assertEquals(12,small.alpha.count{it.toInt()!=0})
        assertTrue(small.lostWrinkleSupport53())
        assertFalse(central.lostWrinkleSupport53())
        val catalog=PixelMasterEngine.catalog24(frame,64,64,faces)
        assertSame(small,PixelMasterEngine.targets24(catalog,faces,Selection(Target.SELECTED_THIS_IMAGE,listOf(1))).single())
        assertSame(central,PixelMasterEngine.targets24(catalog,faces,Selection(Target.MAIN_FACE)).single())
    }
}
