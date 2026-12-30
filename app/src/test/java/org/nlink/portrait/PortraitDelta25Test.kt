package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import com.nikonlink.portrait.pixelmaster.PortraitDelta25
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

/** Pure planning and real Q7 render checks. No bundled model files or model substitutes. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitDelta25Test {
    private val frame=FrameKey("2".repeat(64),24,18,1,"off","test")
    private val box=listOf(Rect(0,0,3,3),Rect(3,0,7,4),Rect(5,1,8,4),Rect(0,3,2,5),Rect(2,3,4,5),Rect(6,4,8,6))
    private val faces=box.mapIndexed{i,r->Faces.Region(r,ByteArray(r.width()*r.height()){-1},.95f,i)}
    private val neutral=IntArray(8*6){0xff808080.toInt()}
    private val free=100L shl 20
    private val seed=requireNotNull(PortraitDelta25.create(frame,8,6,faces,neutral,0,free))
    private val algorithms=PixelMasterEngine().use{it.capabilities()}
    private val smooth=algorithms.single{it.id=="textured"}
    private val gray=algorithms.single{it.id=="neutral_gray"}
    private val tone=algorithms.single{it.id=="face_skin_unify"}
    private val blem=algorithms.single{it.id=="blemish_multihead"}
    private val main=Selection(Target.MAIN_FACE)
    private val all=Selection(Target.ALL_RELIABLE)
    private fun pick(vararg ids:Int)=Selection(Target.SELECTED_THIS_IMAGE,ids.toList())
    private fun field(a:Algorithm,subset:List<Faces.Region>):PortraitCore.Field{
        val f=PortraitCore.Field(8,6)
        subset.forEach{r->
            val n=r.rect.width()*r.rect.height()*3
            val q=PortraitCore.Patch(r,ShortArray(n){PortraitCore.quant(5f*(r.id+1)*(if(a==tone)-1 else 1))})
            if(a==blem)q.blemishHeads=ByteArray(n)
            f.patches.add(q)
        }
        return f
    }
    private val calls=mutableListOf<Pair<Algorithm,List<Int>>>()
    private fun infer(a:Algorithm,subset:List<Faces.Region>):PortraitCore.Field{
        calls.add(a to subset.map{it.id})
        return field(a,subset)
    }
    private fun render(a:Algorithm,f:PortraitCore.Field,t:Selection):ByteArray{
        val size=frame.width*frame.height*3
        val src=Rgb8(ByteArray(size){110},frame.width,frame.height,frame.width*3)
        val dst=Rgb8(ByteArray(size),frame.width,frame.height,frame.width*3)
        PixelMasterEngine.preparedField(frame,a,f,seed.catalog).use{p->
            assertEquals(6,p.faces.size)
            val status=p.render(RenderRequest(frame,MappedRgb8(src,frame.bounds),frame.bounds,dst,.88f,t,CancelSignal{false}))
            assertEquals(Outcome.READY,status.outcome)
        }
        return dst.data
    }
    @Test fun selectAnotherFaceAddEffectsUndoAndSwitchSmoother(){
        var old=mapOf(smooth to field(smooth,listOf(faces[1])))
        fun step(want:List<Pair<Algorithm,Selection>>,vararg expected:Pair<Algorithm,List<Int>>){
            calls.clear()
            val result=requireNotNull(seed.build(frame,0,old,want,free,{},::infer))
            assertEquals(expected.toList(),calls)
            assertEquals(expected.sumOf{it.second.size},result.added)
            old=want.indices.associate{i->
                val (a,selection)=want[i]
                val next=result.fields[i]
                assertArrayEquals(render(a,field(a,faces),selection),render(a,next,selection))
                a to next
            }
        }
        step(listOf(smooth to pick(1)))
        step(listOf(smooth to main,tone to main),tone to listOf(1))
        step(listOf(smooth to main,tone to pick(0),blem to pick(5,2)),tone to listOf(0),blem to listOf(2,5))
        step(listOf(smooth to main,tone to main,blem to pick(2)))
        step(listOf(gray to main,tone to main,blem to pick(2)),gray to listOf(1))
        step(listOf(gray to main,tone to all),tone to listOf(2,3,4,5))
        step(listOf(tone to pick(5,0,1)))
    }
    @Test fun cancelledOrInvalidUpdatesDoNotMutatePublishedFields(){
        val first=field(smooth,listOf(faces[1]))
        val old=mapOf(smooth to first)
        val golden=render(smooth,first,main)
        var cancelled=false
        val result=runCatching{
            seed.build(frame,0,old,listOf(smooth to pick(2),tone to main),free,
                {if(cancelled)throw CancellationException()}){a,r->
                cancelled=true
                infer(a,r)
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(listOf(smooth to listOf(2)),calls)
        assertEquals(listOf(1),first.patches.map{it.face.id})
        assertArrayEquals(golden,render(smooth,first,main))
        assertTrue(runCatching{seed.build(frame,0,old,listOf(smooth to pick(44)),free,{},::infer)}.isFailure)
        assertTrue(runCatching{seed.build(frame,0,old,listOf(smooth to pick(2)),free,{}){a,_->field(a,listOf(faces[0]))}}.isFailure)
        val stale=mapOf(smooth to field(smooth,listOf(Faces.Region(box[1],ByteArray(16),.95f,1))))
        assertTrue(runCatching{seed.build(frame,0,stale,listOf(smooth to main),free,{},::infer)}.isFailure)
        assertArrayEquals(golden,render(smooth,first,main))
    }
    @Test fun sourceEpochPolicyAndHeapGuardsCannotReuseMissingPixels(){
        val old=mapOf(smooth to field(smooth,listOf(faces[1])))
        val want=listOf(smooth to pick(0))
        for(other in listOf(frame.copy(sourceSha256="0".repeat(64)),frame.copy(width=25),
            frame.copy(originalExifOrientation=6),frame.copy(analysisPreprocess="other"))){
            assertNull(seed.build(other,0,old,want,free,{},::infer))
        }
        assertNull(seed.build(frame,1,old,want,free,{},::infer))
        assertNull(seed.build(frame,0,old,want,PortraitDelta25.RESERVE,{},::infer))
        assertNull(PortraitDelta25.create(frame,8,6,faces,neutral,-1,free))
        assertNull(PortraitDelta25.create(frame,8,6,faces,neutral,0,1024))
        assertTrue(calls.isEmpty())
        val budget=PortraitDelta25.RESERVE+256L+9L*6L
        val tight=requireNotNull(seed.build(frame,0,old,want,budget,{},::infer))
        assertEquals(0L,tight.idleBytes)
        assertEquals(listOf(0),tight.fields.single().patches.map{it.face.id})
        val changed=smooth.copy(revision="new")
        val fresh=requireNotNull(seed.build(frame,0,old,listOf(changed to main),free,{},::infer))
        assertEquals(0,fresh.reused)
        assertEquals(changed to listOf(1),calls.last())
    }
}
