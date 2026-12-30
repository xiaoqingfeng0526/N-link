package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.Target
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class PortraitIntegration48Test {
    private val sha="a".repeat(64)
    private val single="R48;$sha;1;-;0,0.4,0.5,0.1;0,28,11,2,0,8,4,0"
    private val original=FinishRecipe(color=ColorLayer(reshape=single))
    private fun restore(r:FinishRecipe)=FinishJson.fromJson(JSONObject(FinishJson.toJson(r).toString()))

    @Test fun oldPayloadKeepsItsShapeAndGeometryParticipatesInIdentity(){
        val legacy=FinishRecipe(color=ColorLayer(portrait=PortraitLayer("textured","1",sha,.6f)))
        val json=FinishJson.toJson(legacy)
        assertFalse(json.getJSONObject("color").has("reshape48"))
        assertEquals(legacy,restore(legacy))
        assertEquals(original,restore(original))
        assertNotEquals(FinishJson.fingerprintSha256(original),FinishJson.fingerprintSha256(FinishRecipe()))
        assertNotEquals(FinishJson.fingerprintSha256(original),FinishJson.fingerprintSha256(
            original.copy(color=ColorLayer(reshape=single.replace(",28,",",29,")))))
        for(bad in listOf("R48;auto",single.replace(",28,",",101,"),single.replace("0.4","NaN"),"x".repeat(5000))){
            val obj=FinishJson.toJson(original)
            obj.getJSONObject("color").put("reshape48",bad)
            assertTrue(runCatching{FinishJson.fromJson(obj)}.isFailure)
        }
    }

    @Test fun portableFaceOnlyUsesFreshDetectionAndRejectsAmbiguity(){
        val shape=original.color.reshape!!
        val moved=original.color.portableColor44()
        assertFalse(moved.reshape!!.contains(sha))
        assertEquals(moved,moved.portableColor44())
        for(source in listOf(StudioSource.CURRENT,StudioSource.FIXED,StudioSource.PREVIOUS)){
            val ticket=AutoStudio(true,source,original).recipe(original,original)!!
            assertEquals(moved,restore(ticket).color)
            assertEquals(moved.reshape,ShapeRender48.validate(ticket))
        }
        val multi=original.copy(color=ColorLayer(reshape=shape.replace(";1;",";2;")))
        val refused=restore(multi.copy(color=multi.color.portableColor44()))
        assertTrue(runCatching { ShapeRender48.validate(refused) }.isFailure)
        assertTrue(runCatching { ShapeRender48.validate(original.copy(export=ExportLayer(ultraHdr=true))) }.isFailure)
    }

    @Test fun fiveStepsRebindWithSkinProtectionAndKeepStrengths(){
        val ids=listOf("neutral_gray","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
        val effects=ids.mapIndexed { i,id ->
            if(i==4)PortraitLayer(id,"1",sha,.8f,Target.MAIN_FACE)
            else PortraitLayer(id,"1",sha,(i+1)/10f,Target.SELECTED_THIS_IMAGE,sha,listOf(2))
        }
        val r=FinishRecipe(color=ColorLayer(portrait=PortraitLayer.combine(effects),
            skinGuard=SkinProtection(.72f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,sha,listOf(2))))
        assertEquals(r,restore(r))
        val auto=restore(AutoStudio(true).recipe(r,null)!!)
        assertEquals(effects.map{it.strength},auto.color.portrait!!.steps.map{it.strength})
        assertTrue(auto.color.portrait!!.steps.all{it.target==Target.MAIN_FACE && it.selected.isEmpty() && it.selectedSource.isEmpty()})
        assertEquals(SkinProtection(.72f,SkinProtectionMode.RESTORE),auto.color.skinGuard)
    }

    @Test fun missingAndCorruptWeightsPauseBeforePixelsOrPublication(){
        val context=RuntimeEnvironment.getApplication()
        val root=PortraitHost.root(context)
        val file=java.io.File(root,"yunet_2023mar.onnx")
        assertFalse(file.exists())
        fun hold():String {
            val failure=runCatching{ ShapeRender48.preflight(context,original) }.exceptionOrNull()
            return requireNotNull(PortraitQueue48.reason(failure as PortraitHost.Unavailable))
        }
        assertTrue(hold().contains("yunet_2023mar.onnx"))
        root.mkdirs()
        try {
            file.writeBytes(byteArrayOf(1,2,3))
            assertTrue(hold().contains("重新导入"))
        } finally {file.delete()}
        assertEquals("render-15",FinishRecipe().manualEpoch48())
        assertNotEquals(FinishRecipe().manualEpoch48(),original.manualEpoch48())
    }

    @Test fun pausedQuickRetainsFullAndDoesNotWakeUnrelatedTickets(){
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            val q=StudioJob("auto11:id:q:hash","file:///test.jpg","test.jpg",3,
                FinishJson.toJson(original).toString(),true,1)
            val full=q.copy(ticket="auto11:id:f:hash")
            val hold=PortraitQueue48.reason(PortraitHost.Unavailable(Outcome.MODEL_MISSING,"YuNet"))!!
            dao.insert(q);dao.insert(full)
            dao.insert(q.copy(ticket="other",state="blocked_base",failure="AesDistill"))
            dao.insert(q.copy(ticket="published",state="done",failure=hold))
            dao.blockedBase(q.ticket,hold)
            assertNull(dao.next())
            val projection=dao.pendingProgress47()
            assertEquals(3,projection.size)
            assertEquals("blocked_pair",projection.single{it.ticket==full.ticket}.hold)
            assertEquals("blocked_base",projection.single{it.ticket==q.ticket}.hold)
            val cold=FinishLedger47()
            cold.reconcile(projection,true)
            assertEquals(3,cold.state.value.paused)
            assertFalse(cold.state.value.active)
            assertNull(cold.state.value.current)
            assertNull(dao.next())
            assertEquals(1,dao.resumePortrait48(PortraitQueue48.PREFIX+"%"))
            assertEquals(0,dao.resumePortrait48(PortraitQueue48.PREFIX+"%"))
            cold.reconcile(dao.pendingProgress47(),true)
            assertEquals(1,cold.state.value.paused)
            assertEquals(2,cold.state.value.queued)
            assertEquals(q,dao.next())
            dao.finish(q,"content://completed")
            assertEquals(full,dao.next())
            assertEquals("blocked_base",dao.job("other")!!.state)
            assertEquals("done",dao.job("published")!!.state)
        }finally{db.close()}
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun maskedPortraitCoordinatesMatchBetweenFullPreviewAndShortLastStripe(){
        val w=288
        val h=269
        val face=Reshape24.Face(.3f,.08f,.7f,.59f,Reshape24.Point(.42f,.23f),Reshape24.Point(.58f,.23f),
            Reshape24.Point(.5f,.31f),Reshape24.Point(.43f,.40f),Reshape24.Point(.57f,.40f),.96f)
        val mesh=Reshape24.combine(w,h,listOf(face),listOf(Reshape24.Edit(slim=80,eyes=85)),null)
        val alpha=ByteArray(48*40){if(it%48 in 18..30 && it/48 in 4..18)255.toByte() else 0}
        val mask=LocalMask(LocalMaskKind.PERSON,exposure=1f,raster=LocalRaster.of(48,40,alpha))
        val r=original.copy(photoLocal=PhotoLocal(masks=listOf(mask)))
        assertEquals(single,ShapeRender48.validate(r))
        val raw=IntArray(w*h){0xff614232.toInt()}
        val src=android.graphics.Bitmap.createBitmap(raw,w,h,android.graphics.Bitmap.Config.ARGB_8888)
        val preview=ShapeRender48.apply(src,mesh,null,r){}
        val full=IntArray(w*h)
        preview.getPixels(full,0,w,0,0,w,h)
        assertTrue(full.indices.any{full[it]!=raw[it]})
        assertEquals(raw.last(),full.last())
        val rows=ReshapeRows31(mesh,w,h,96)
        val result=IntArray(w*h)
        val read=rows.portraitReader({},ShapeRender48.stripes(null,r,w,h){}){y,end,dst,i->
            raw.copyInto(dst,i,y*w,end*w)
        }
        rows.run(rows.scratchBytes,{},read){y,data->data.copyInto(result,y*w)}
        assertArrayEquals(full,result)
        assertEquals(raw.first(),src.getPixel(w/2,h/4))
        preview.recycle()
        src.recycle()
    }

    @Test fun failuresAndCancellationAreNotMisclassifiedAsMissingWeights(){
        assertNull(PortraitQueue48.reason(PortraitHost.Unavailable(Outcome.UNSUPPORTED,"format")))
        assertNull(PortraitQueue48.reason(kotlinx.coroutines.CancellationException()))
        assertNotNull(PortraitQueue48.reason(PortraitHost.Unavailable(Outcome.MODEL_CORRUPT,"corrupt")))
        val ledger=FinishLedger47()
        val row=FinishPending47("t","uri","photo",false)
        val task=ledger.begin(row)
        task.rows(2,3)
        task.failed(true,"人像待处理")
        task.failed()
        assertEquals("人像待处理",ledger.state.value.items.single().label)
        ledger.begin(row)
        assertNull(ledger.state.value.items.single().fraction)
    }
}
