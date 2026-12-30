package org.nlink.portrait

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class BodyIntegration46Test {
    private val frame=FrameKey("9".repeat(64),256,256,6,"off","body46")
    private val algorithms=PixelMasterEngine().use{it.capabilities()}
    private val alg=algorithms.single{it.id==Body46.EFFECT}
    private fun layer(id:String):PortraitLayer {
        val a=algorithms.single{it.id==id}
        return PortraitLayer(id,a.revision,a.modelPackSha256,1f,Target.MAIN_FACE)
    }
    private val layer=layer(Body46.EFFECT)
    private fun prepared():BodyStep46 {
        val mask=ByteArray(256*256)
        for(y in 160..210)for(x in 100..140)mask[y*256+x]=-1
        val field=Body46.Prepared(frame,Body46.State.READY,mask,BodySkin46.Window(mask,256,256),
            ShortArray(3*512*512){1280})
        return BodyStep46(alg,emptyList(),field)
    }
    @Test fun fiveSlotsPersistAndAutoRetainsTheBodyStep(){
        val old=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead").map(::layer)
        val all=requireNotNull(PortraitLayer.combine(listOf(layer)+old))
        assertEquals(5,all.steps.size)
        assertEquals(layer,all.steps.last())
        val recipe=FinishRecipe(color=ColorLayer(portrait=all))
        assertEquals(recipe,FinishJson.fromJson(FinishJson.toJson(recipe)))
        assertEquals(all,all.forAuto())
        assertEquals(old,PortraitLayer.combine(all.steps+layer.copy(strength=0f))!!.steps)
        assertTrue(runCatching{layer.copy(target=Target.ALL_RELIABLE)}.isFailure)
        assertEquals(all.analysisKey(),all.copy(additional=all.additional.dropLast(1)+layer.copy(strength=.3f)).analysisKey())
    }
    @Test fun stripeBelowFaceAndIndependentOfFaceList(){
        val prepared=prepared()
        val session=PortraitHost.Session(null,prepared,frame,Outcome.READY,modelEpoch12=PortraitHost.exportModelGeneration12())
        session.use {
            assertFalse(it.noPortraitWorkInRawRows18(160,210,layer))
            val src=Bitmap.createBitmap(256,16,Bitmap.Config.ARGB_8888)
            src.eraseColor(0xff303030.toInt());src.setHasAlpha(false)
            assertSame(src,it.render(src,RectPx(0,0,256,16),layer) {})
            val out=it.render(src,RectPx(0,160,256,16),layer) {}
            assertEquals(0xff3a3a3a.toInt(),out.getPixel(120,6))
            assertEquals(src.getPixel(20,6),out.getPixel(20,6))
            assertEquals(0xff303030.toInt(),src.getPixel(120,6))
            assertEquals(0xff353535.toInt(),it.render(src,RectPx(0,160,256,16),layer.copy(strength=.5f)){}.getPixel(120,6))
        }
        assertTrue(runCatching{prepared.intersects(frame.bounds)}.isFailure)
    }
    @Test fun missingFaceSupportDoesNotDropIndependentBodyOrDependOnNativeTexture(){
        val bitmap=Bitmap.createBitmap(256,16,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff303030.toInt());bitmap.setHasAlpha(false)
        val head=layer("textured")
        val stack=requireNotNull(PortraitLayer.combine(listOf(head,layer)))
        val empty=PixelMasterEngine.preparedField(frame,algorithms.single(head::selects),PortraitCore.Field(256,256))
        PortraitHost.Session(null,empty,frame,Outcome.READY,peers=listOf(prepared())).use {
            val rendered=it.render(bitmap,RectPx(0,160,256,16),stack){}
            assertEquals(0xff3a3a3a.toInt(),rendered.getPixel(120,6))
        }
        val tail=PortraitHost.Session(null,prepared(),frame,Outcome.READY)
        OriginalPortrait.Band(null,false,tail,layer).use{
            val rendered=it.render(bitmap,160,1f){}
            assertEquals(0xff3a3a3a.toInt(),rendered.getPixel(120,6))
            assertEquals(bitmap.getPixel(20,6),rendered.getPixel(20,6))
        }
    }
    @Test fun missingResourcesNotConfusedWithFaceSkinModel(){
        val tmp=java.nio.file.Files.createTempDirectory("body46").toFile()
        try {
            PixelMasterEngine().use {
                val r=it.probe(tmp,alg)
                assertEquals(Outcome.MODEL_MISSING,r.result)
                val input=MappedRgb8(Rgb8(ByteArray(12),2,2,6),frame.bounds)
                val request=AnalysisRequest(frame,input,alg,CancelSignal {false})
                assertEquals(Outcome.MODEL_MISSING,it.prepare(tmp,request).outcome)
                assertEquals(setOf("selfie6_v1","body_skin_unify","yunet_2023mar"),r.missingIds.toSet())
                assertEquals(Outcome.UNSUPPORTED,it.probe(tmp,alg.copy(revision="foreign")).result)
            }
        }finally{tmp.delete()}
    }
    @Test fun rejectedBodyKeepsInputAndReportsReason(){
        for(s in Body46.State.values().filterNot{it==Body46.State.READY}){
            val b=BodyStep46(alg,emptyList(),Body46.Prepared(frame,s,null,null,null))
            assertTrue(b.warning!!.contains("已跳过"))
            val pass=PortraitPass24.plan(frame,listOf(b),layer)
            val src=Rgb8(ByteArray(12){23},2,2,6)
            assertSame(src,PortraitPass24.render(frame,frame.bounds,src,pass,CancelSignal{false}){error("unexpected $it")})
            b.close()
        }
    }
    @Test fun wrongPhotoOrCanceledNeverPublishes(){
        val b=prepared()
        val input=MappedRgb8(Rgb8(ByteArray(12),2,2,6),frame.bounds)
        val request=RenderRequest(frame,input,frame.bounds,Rgb8(ByteArray(12),2,2,6),1f,
            Selection(Target.MAIN_FACE),CancelSignal{true})
        assertEquals(Outcome.CANCELED,b.render(request).outcome)
        assertTrue(runCatching{b.render(request.copy(frame=frame.copy(originalExifOrientation=1)))}.isFailure)
        b.close()
    }

    @Test fun detachedBodyCannotFollowChangedFaceOrBecomeStandalone() {
        val ids=mutableListOf(0)
        val selection=Selection(Target.SELECTED_THIS_IMAGE,ids)
        val main=Selection(Target.MAIN_FACE)
        val head=layer("face_skin_unify").copy(target=Target.SELECTED_THIS_IMAGE,
            selectedSource=frame.sourceSha256,selected=listOf(0))
        val catalog=listOf(Face(0,RectPx(0,0,112,120),.98f),Face(1,RectPx(152,8,80,96),.98f))
        val face=PixelMasterEngine.preparedField(frame,algorithms.single(head::selects),
            PortraitCore.Field(256,256),catalog)
        val body=BodyStep46(alg,catalog,Body46.Prepared.rejected(frame,Body46.State.UNSAFE_MASK),listOf(selection,main))
        ids[0]=1
        try {
            val steps=listOf(face,body)
            val combined=requireNotNull(PortraitLayer.combine(listOf(head,layer)))
            assertEquals(2,PortraitPass24.plan(frame,steps,combined.copy(strength=.2f)).size)
            assertThrows(IllegalArgumentException::class.java) {
                PortraitPass24.plan(frame,steps,combined.copy(selected=ids))
            }
            assertThrows(IllegalArgumentException::class.java) {
                PortraitPass24.plan(frame,listOf(body),layer)
            }
            assertNotEquals(combined.analysisKey(),combined.copy(selected=ids).analysisKey())
            assertNotEquals(combined.analysisKey(),layer.analysisKey())
        } finally { face.close();body.close() }
    }
}
