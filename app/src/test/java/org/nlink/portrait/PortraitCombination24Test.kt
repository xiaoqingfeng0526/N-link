package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

/** Synthetic Q7 inputs exercise the real sparse renderer without shipping model weights. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitCombination24Test {
    private val frame=FrameKey("f".repeat(64),8,6,1,"off","neutral")
    private val algorithms=PixelMasterEngine().use{it.capabilities()}
    private fun step(id:String,s:Float=.5f,t:Target=Target.ALL_RELIABLE):PortraitLayer{
        val a=algorithms.single{it.id==id}
        return if(t==Target.SELECTED_THIS_IMAGE)
            PortraitLayer(id,a.revision,a.modelPackSha256,s,t,frame.sourceSha256,listOf(1))
        else PortraitLayer(id,a.revision,a.modelPackSha256,s,t)
    }
    private val smooth=step("textured",.5f,Target.MAIN_FACE)
    private val unify=step("face_skin_unify",.25f)
    private val repair=step("blemish_multihead",.75f,Target.SELECTED_THIS_IMAGE)
    private val joined=requireNotNull(PortraitLayer.combine(listOf(unify,repair,smooth)))
    private fun recipe(p:PortraitLayer)=FinishRecipe(color=ColorLayer(portrait=p))

    @Test fun nativeV1KeepsOriginalWinnerButCombinationsUseProjectedMainAndDistinctTargets(){
        val found=listOf(Rect(0,0,1,1),Rect(1,1,2,2),Rect(3,1,4,2))
            .mapIndexed{i,r->Faces.Region(r,byteArrayOf(-1),.9f,i)}
        val native=smooth.copy(nativeTexture=true)
        assertEquals(0,OriginalPortrait.plan24(native,null,5,5,found).steps.single().single().id)
        val steps=joined.copy(nativeTexture=true,additional=listOf(unify,repair.copy(selected=listOf(2))))
        val p=OriginalPortrait.plan24(steps,frame,5,5,found)
        assertEquals(listOf(0,1,2),p.catalog.map{it.id})
        assertEquals(listOf(listOf(1),listOf(0,1,2),listOf(2)),p.steps.map{step->step.map{it.id}})
        assertTrue(runCatching{OriginalPortrait.plan24(steps,frame,5,5,found.take(2))}.isFailure)
        assertTrue(runCatching{OriginalPortrait.plan24(steps,frame.copy(sourceSha256="0".repeat(64)),5,5,found)}.isFailure)
        val main=steps.copy(additional=steps.additional.map{it.forAuto().copy(target=Target.MAIN_FACE)})
        assertTrue(OriginalPortrait.plan24(main,frame,5,5,found).steps.all{it.single().id==1})
        assertTrue(OriginalPortrait.plan24(main,frame,5,5,emptyList()).steps.first().isEmpty())
    }
    @Test fun oldWireShapeRetainedAndCombinedRoundTrips(){
        val old=JSONObject().put("schema",1).put("algorithm",smooth.algorithm)
            .put("revision",smooth.revision).put("models",smooth.models)
            .put("strength",.5).put("target","MAIN_FACE")
        val c=FinishJson.readColorLayer(JSONObject().put("portrait",old))
        assertEquals(smooth,c.portrait)
        assertEquals(old.toString(),FinishJson.toJson(c).getJSONObject("portrait").toString())
        val x=recipe(joined.copy(nativeTexture=true))
        val wire=FinishJson.toJson(x)
        assertEquals(2,wire.getJSONObject("color").getJSONObject("portrait").getInt("schema"))
        assertEquals(x,FinishJson.fromJson(JSONObject(wire.toString())))
        assertEquals(FinishJson.fingerprintSha256(x),FinishJson.fingerprintSha256(FinishJson.fromJson(wire)))
        assertNotEquals(FinishJson.fingerprintSha256(x),FinishJson.fingerprintSha256(recipe(joined)))
        val changed=requireNotNull(PortraitLayer.combine(joined.steps+repair.copy(strength=.2f)))
        assertEquals(joined.analysisKey(),changed.analysisKey())
        assertNotEquals(FinishJson.fingerprintSha256(recipe(joined)),FinishJson.fingerprintSha256(recipe(changed)))
    }
    @Test fun duplicateOrMissingPersistedStepsCannotSilentlyCollapse(){
        for(which in 0..4){
            val body=FinishJson.toJson(recipe(joined).color)
            val array=body.getJSONObject("portrait").getJSONArray("steps")
            when(which){
                0->array.put(1,array.getJSONObject(0))
                1->array.put(2,JSONObject())
                2->array.getJSONObject(2).put("source","bad")
                3->array.getJSONObject(1).put("strength",0)
                4->array.getJSONObject(1).put("algorithm","unknown_algorithm")
            }
            assertTrue(runCatching{FinishJson.readColorLayer(body)}.isFailure)
        }
    }
    @Test fun smootherReplacementDoesNotReplaceOtherStrengths(){
        val gray=step("neutral_gray",.6f)
        assertEquals(listOf(gray,unify,repair),PortraitLayer.combine(joined.steps+gray)?.steps)
        assertEquals(listOf(smooth,repair),PortraitLayer.combine(joined.steps+unify.copy(strength=0f))?.steps)
        assertEquals(smooth,PortraitLayer.combine(listOf(smooth)))
        assertNull(PortraitLayer.combine(emptyList()))
        assertEquals(listOf(1f,1f,1f),joined.atFullStrength().steps.map{it.strength})
    }
    @Test fun automaticRebindsEachFaceWithoutLosingAnyEffects(){
        val input=recipe(joined)
        for(s in listOf(StudioSource.CURRENT,StudioSource.PREVIOUS,StudioSource.FIXED)){
            val c=AutoStudio(true,s,input)
            val p=requireNotNull(c.recipe(input,input)?.color?.portrait)
            assertEquals(listOf(Target.MAIN_FACE,Target.ALL_RELIABLE,Target.MAIN_FACE),p.steps.map{it.target})
            assertEquals(joined.steps.map{it.strength},p.steps.map{it.strength})
            assertTrue(p.steps.all{it.selected.isEmpty()&&it.selectedSource.isEmpty()})
            assertNull(c.copy(enabled=false).recipe(input,input))
        }
        assertNull(AutoStudio(true,StudioSource.ORIGINAL).recipe(input,input)?.color?.portrait)
        assertEquals(listOf(smooth,unify),joined.forOtherPhoto()?.steps)
        assertEquals(listOf(1),joined.steps.last().selected)
    }
    @Test fun fixedPresetRebindsEachSelectedStepAndNeverStoresItsSourceIdentity(){
        for(layer in listOf(repair,joined,joined.copy(nativeTexture=true))){
            val original=recipe(layer)
            val preset=original.portablePreset24("saved",123L)
            val json=FinishJson.toJson(preset).toString()
            assertFalse(json.contains(frame.sourceSha256))
            val reopened=FinishJson.fromJson(JSONObject(json))
            val shot=requireNotNull(AutoStudio(true,StudioSource.FIXED,reopened).recipe(FinishRecipe(),null))
            assertEquals(layer.forAuto(),shot.color.portrait)
            assertEquals(layer.steps.size,requireNotNull(shot.color.portrait).steps.size)
            assertEquals("saved",reopened.meta.displayName)
            assertEquals(123L,reopened.meta.createdAt)
            assertEquals(Target.SELECTED_THIS_IMAGE,requireNotNull(original.color.portrait).steps.last().target)
        }
    }
    @Test fun absentAllOrAnyModelIsRejectedBeforeInference(){
        PixelMasterEngine().use { e->
            val required=joined.steps.map{s->algorithms.single{s.selects(it)}}
            val state=e.probeAll(File("build/nonexistent-portrait24"),required)
            assertEquals(Outcome.MODEL_MISSING,state.result)
            assertEquals(listOf("textured","face_skin_unify","blemish_multihead","segformer_b0","yunet_2023mar"),state.missingIds)
            assertEquals(Outcome.UNSUPPORTED,e.probeAll(File("."),required+required.first().copy(revision="other")).result)
            val req=AnalysisRequest(frame,MappedRgb8(Rgb8(ByteArray(3),1,1,3),frame.bounds),required.first(),CancelSignal{true})
            val peers=mutableListOf<PreparedPortrait>()
            assertEquals(Outcome.CANCELED,e.prepareTogether(File("."),req,required.drop(1),peers).outcome)
            assertTrue(peers.isEmpty())
        }
    }

    @Test fun sparseAnalysisKeepsTheCompletePickerAndMatchesAllFaceEvaluation(){
        val layers=joined.steps
        val sparse=layers.zip(listOf(40f,-20f,16f)){p,d->field(p,d,true)}
        val all=fields()
        val src=source()
        PortraitHost.Session(null,sparse.first(),frame,Outcome.READY,peers=sparse.drop(1)).use{session->
            assertEquals(listOf(0,1),session.faces.map{it.id})
            PortraitHost.Session(null,all.first(),frame,Outcome.READY,peers=all.drop(1)).use{ref->
                val expected=pixels(ref.render(src,frame.bounds,joined){})
                assertArrayEquals(expected,pixels(session.render(src,frame.bounds,joined){}))
                assertArrayEquals(expected,pixels(session.renderPreview(src,frame.bounds,joined){}))
                // Unprepared patches cannot silently pass through, even in a disjoint band.
                val changed=requireNotNull(PortraitLayer.combine(layers+repair.copy(selected=listOf(0))))
                assertNotEquals(changed.analysisKey(),joined.analysisKey())
                assertTrue(runCatching{session.render(source(1),RectPx(0,5,8,1),changed){}}.isFailure)
                assertTrue(runCatching{session.renderPreview(src,frame.bounds,changed){}}.isFailure)
                val recomputed=changed.steps.zip(listOf(40f,-20f,16f)){p,d->field(p,d,true)}
                PortraitHost.Session(null,recomputed.first(),frame,Outcome.READY,peers=recomputed.drop(1)).use{other->
                    val next=pixels(other.render(src,frame.bounds,changed){})
                    assertArrayEquals(pixels(ref.render(src,frame.bounds,changed){}),next)
                    assertFalse(expected.contentEquals(next))
                }
            }
        }
    }
    @Test fun usingTheSameFieldsForAesAndBitmapPreviewPreservesBothPaths(){
        fun session():PortraitHost.Session {
            val f=joined.steps.zip(listOf(40f,-20f,16f)){p,d->field(p,d,true)}
            return PortraitHost.Session(null,f.first(),frame,Outcome.READY,peers=f.drop(1))
        }
        val source=source()
        val preview=Bitmap.createBitmap(6,4,Bitmap.Config.ARGB_8888).apply{
            setHasAlpha(false);eraseColor(0xffd0e0f0.toInt())
        }
        session().use{worker->
            for(strength in listOf(.5f,.14f,.9f,.35f,.5f)){
                val layer=joined.copy(strength=strength)
                assertEquals(joined.analysisKey(),layer.analysisKey())
                val seed=pixels(worker.render(source,frame.bounds,layer){})
                val shown=pixels(worker.renderPreview(preview,frame.bounds,layer){})
                session().use{fresh->assertArrayEquals(pixels(fresh.render(source,frame.bounds,layer){}),seed)}
                session().use{fresh->assertArrayEquals(pixels(fresh.renderPreview(preview,frame.bounds,layer){}),shown)}
            }
        }
        assertTrue(pixels(source).all{it==0xfff0f0f0.toInt()})
        assertTrue(pixels(preview).all{it==0xffd0e0f0.toInt()})
    }
    @Test fun targetKeysIncludeFaceIdentityButNotStrength(){
        assertNotEquals(smooth.analysisKey(),smooth.copy(target=Target.ALL_RELIABLE).analysisKey())
        assertNotEquals(repair.analysisKey(),repair.copy(selectedSource="c".repeat(64)).analysisKey())
        assertEquals(joined.analysisKey(),joined.atFullStrength().analysisKey())
        val ids=mutableListOf(1)
        val k=repair.copy(selected=ids).analysisKey()
        ids[0]=0
        assertEquals(listOf(1),k.selected)
    }
    @Test fun mainIsFirstMaxProjectedAreaAndSpecifiedFacesKeepDetectorOrder(){
        val proxy=listOf(Rect(0,0,1,1),Rect(1,1,2,2),Rect(3,1,4,2),
            Rect(4,0,5,1),Rect(0,4,1,5),Rect(4,4,5,5))
            .mapIndexed{i,r->Faces.Region(r,byteArrayOf(-1),.99f-i*.05f,i)}
        val catalog=PixelMasterEngine.catalog24(frame,5,5,proxy)
        // 8/5 scaling: projected width 2,3,3 at x=0,1,3; ties keep original order.
        assertEquals(listOf(2,3,3),catalog.take(3).map{it.bounds.width})
        val chosen=PixelMasterEngine.targets24(catalog,proxy,Selection(Target.MAIN_FACE))
        assertEquals(listOf(1),chosen.map{it.id})
        assertEquals(proxy,PixelMasterEngine.targets24(catalog,proxy,Selection(Target.ALL_RELIABLE)))
        assertEquals(listOf(0,2,5),PixelMasterEngine.targets24(catalog,proxy,Selection(
            Target.SELECTED_THIS_IMAGE,listOf(5,2,0))).map{it.id})
        assertTrue(runCatching{PixelMasterEngine.targets24(catalog,proxy,Selection(
            Target.SELECTED_THIS_IMAGE,listOf(6)))}.isFailure)
    }
    private fun field(p:PortraitLayer,codes:Float,sparse:Boolean=false):PreparedPortrait {
        val f=PortraitCore.Field(frame.width,frame.height)
        for((id,r) in listOf(Rect(1,0,5,4),Rect(5,3,8,6)).withIndex()){
            val n=r.width()*r.height()
            val face=Faces.Region(r,ByteArray(n){-1},.95f,id)
            f.patches.add(PortraitCore.Patch(face,ShortArray(n*3){PortraitCore.quant(codes)}))
        }
        val regions=f.patches.map{it.face}
        val catalog=PixelMasterEngine.catalog24(frame,f.w,f.h,regions)
        if(sparse){
            val keep=PixelMasterEngine.targets24(catalog,regions,Selection(p.target,p.selected))
            f.patches.removeAll{it.face !in keep}
        }
        return PixelMasterEngine.preparedField(frame,algorithms.single{p.selects(it)},f,catalog)
    }
    private fun fields()=listOf(field(smooth,40f),field(unify,-20f),field(repair,16f))
    private fun source(height:Int=6)=Bitmap.createBitmap(8,height,Bitmap.Config.ARGB_8888).apply{
        setHasAlpha(false);eraseColor(0xfff0f0f0.toInt())
    }
    private fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
    @Test fun fullAndBandedSparseFieldsShareNeutralAndApplyEachStageExactlyOnce(){
        val f=fields()
        val session=PortraitHost.Session(null,f.first(),frame,Outcome.READY,
            modelEpoch12=PortraitHost.exportModelGeneration12(),peers=f.drop(1))
        val b=source()
        val full=pixels(session.render(b,frame.bounds,joined) {})
        assertEquals(250,full[1] and 255) // clamp(240 + 20) - 5
        assertEquals(247,full[5*8+6] and 255) // 240 - 5 + 12
        assertEquals(240,full[5*8] and 255)
        assertTrue(pixels(b).all{(it and 255)==240})
        assertArrayEquals(full,pixels(session.renderPreview(b,frame.bounds,joined){}))
        val (detached,n)=requireNotNull(session.detachSparse())
        assertTrue(n>0)
        session.close()
        detached.use { owner->
            owner.borrowSparse().use{ ticket->
                val rows=(0..5 step 2).flatMap{y->
                    pixels(ticket.render(source(2),RectPx(0,y,8,2),joined){}).toList()
                }
                assertArrayEquals(full,rows.toIntArray())
                assertFalse(ticket.noPortraitWorkInRawRows18(4,6,joined))
                val other=requireNotNull(PortraitLayer.combine(joined.steps+repair.copy(selectedSource="1".repeat(64))))
                assertTrue(runCatching{ticket.render(b,frame.bounds,other){}}.isFailure)
            }
        }
    }
    @Test fun cancelAfterAnIntermediateStepDoesNotPublishPartialPixels(){
        val f=fields()
        val seen=mutableListOf<String>()
        var canceled=false
        val watched=f.map { p->object:PreparedPortrait by p {
            override fun render(request:RenderRequest):Status{
                seen+=p.algorithm.id
                return p.render(request).also{canceled=true}
            }
        }}
        val src=Rgb8(ByteArray(8*6*3){10},8,6,24)
        val r=runCatching{
            PortraitPass24.render(frame,frame.bounds,src,PortraitPass24.plan(frame,watched,joined),CancelSignal{canceled})
                {throw CancellationException()}
        }
        assertTrue(r.exceptionOrNull() is CancellationException)
        assertEquals(listOf("textured"),seen)
        assertTrue(src.data.all{it.toInt()==10})
        assertTrue(runCatching{PortraitPass24.plan(frame,f.dropLast(1),joined)}.isFailure)
        assertTrue(runCatching{PortraitPass24.plan(frame,f.reversed(),joined)}.isFailure)
        f.forEach{it.close()}
    }
}
