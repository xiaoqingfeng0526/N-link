package com.nikonlink.app.ui.processing

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.BuildConfig
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Exercises the same actions and persisted tickets used by the editor, with no model files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
class ProductEditor83Test {
    private val sha="4".repeat(64)
    private val style=AesLook(AesStyle.STEP.wireId,.64f,.37f)
    private val ev=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.11f)))
    private val fixed=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.23f)))
    private val output=ExportLayer(jpegQuality=88)

    @Test fun productHasNoLabDependencyOrInheritedExperiment() {
        if(!BuildConfig.DEBUG) {
            assertTrue(BuildConfig.NLINK_JPEG_CUBE_ONE_READ)
            assertFalse(BuildConfig.NLINK_HTP14)
            assertFalse(BuildConfig.NLINK_GPU_DEFER_ADMISSION)
            assertFalse(BuildConfig.NLINK_11_GPU_OWNER)
        }
        val context=RuntimeEnvironment.getApplication()
        if(!RapidPreviewLab.available(context)) {
            RapidPreviewLab.prefs(context).edit().putBoolean(LiveColorPreview.KEY,true).apply()
            assertFalse(LiveColorPreview.prefs(context).contains(LiveColorPreview.KEY))
            assertFalse(LiveColorPreview.enabled(context))
        }
        assertTrue(LiveColorPreview.canOffer83("arm64-v8a",true,false,0x30001))
        assertFalse(LiveColorPreview.canOffer83("arm64-v8a",true,false,0x30000))
        assertFalse(LiveColorPreview.canOffer83("arm64-v8a",true,true,0x30002))
        assertFalse(LiveColorPreview.canOffer83("arm64-v8a",false,false,0x30002))
        assertFalse(LiveColorPreview.canOffer83("x86_64",true,false,0x30002))
        val effects=PortraitHost.algorithms
        assertTrue(effects.map{it.id}.containsAll(listOf("textured","neutral_gray","wrinkles_v2",
            "face_skin_unify","blemish_multihead","body_skin_unify")))
        val sm=effects.first{it.id=="textured"}
        val missing=assertThrows(PortraitHost.Unavailable::class.java) {
            PortraitHost.preflight(context, PortraitLayer(sm.id,sm.revision,sm.modelPackSha256,.5f))
        }
        assertEquals(com.nikonlink.portrait.api.Outcome.MODEL_MISSING,missing.outcome)
    }

    @Test fun fixedPresetStaysSelectedUntilPortraitSwitchesSourceAndNeverPowersOn() {
        val context=RuntimeEnvironment.getApplication()
        val store=FinishStore(context,AppSettings(context))
        try {
            val parked=AutoStudio(false,StudioSource.FIXED,fixed,output,AutoDelivery11.BOTH)
            store.configureAuto(parked)
            store.save(ev)
            val hint=store.saveAutoBase83(style)
            assertTrue(hint.contains("固定预设")&&hint.contains("已关闭"))
            val mask=LocalMask(LocalMaskKind.PERSON,exposure=.7f)
            store.setAutomaticMask(mask,false)
            assertEquals(parked,store.autoStudio.value)
            assertEquals(fixed.copy(export=output),parked.preview(store.recipe.value,null))
            assertNull(parked.recipe(store.recipe.value,null))
            val obsolete=PortraitLayer("textured","1",sha,.5f,Target.SELECTED_THIS_IMAGE,sha,listOf(2))
            assertNotNull(store.updateAutoPortrait(ColorLayer(portrait=obsolete)))
            assertEquals(parked,store.autoStudio.value)
            val descriptor=PortraitHost.algorithms.single { it.id=="textured" }
            val selected=obsolete.copy(revision=descriptor.revision,models=descriptor.modelPackSha256)
            val guard=SkinProtection(.55f,target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(2))
            assertNull(store.updateAutoPortrait(ColorLayer(portrait=selected,skinGuard=guard)))
            val current=store.autoStudio.value
            assertEquals(parked.copy(source=StudioSource.CURRENT),current)
            assertTrue(current.syncNotice83("同步").contains("仍关闭"))
            assertNull(current.recipe(store.recipe.value,null))
            val reapplied=current.copy(enabled=true).recipe(store.recipe.value,null)!!
            assertEquals(style,reapplied.color.aes)
            assertEquals(ev.color.adjust,reapplied.color.adjust)
            assertEquals(listOf(AutoMaskCommand.from(mask)),reapplied.automaticMasks)
            assertEquals(selected.forAuto(),reapplied.color.portrait)
            assertEquals(guard.forAuto(),reapplied.color.skinGuard)
            assertEquals(output,reapplied.export)
            store.setAutomaticMask(mask,true)
            assertTrue(store.recipe.value.automaticMasks.isEmpty())
            assertEquals(1,reapplied.automaticMasks.size)
        } finally { store.editorScope.cancel() }
    }

    @Test fun allFourSourcesFreezeOnArrivalAndDuplicateTicketsKeepTheirOriginalAdjustment() {
        val context=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(context,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(context,AppSettings(context)).also{it.database=db}
        try {
            val dao=db.studioDao()
            val previous=ev.copy(color=ev.color.copy(aes=style))
            dao.insert(StudioJob("old","before","before.jpg",1,FinishJson.toJson(previous).toString(),
                true,1L,state="done",destination="content://test/before"))
            for ((source,want) in listOf(StudioSource.FIXED to fixed,StudioSource.CURRENT to ev,
                StudioSource.PREVIOUS to previous,StudioSource.ORIGINAL to FinishRecipe())) {
                val cfg=AutoStudio(true,source,fixed,output)
                store.save(ev)
                store.configureAuto(cfg)
                assertTrue(cfg.syncNotice83("同步").contains(source.label))
                val snapshot=runBlocking { requireNotNull(store.automaticRecipe()) }
                val uri="content://test/"+source.name
                val first=dao.enqueue(uri,"test.jpg",snapshot,true)
                val changed=fixed.copy(color=ColorLayer(adjust=Adjust(contrast=.31f)))
                store.configureAuto(cfg.choose(StudioSource.FIXED,changed))
                val next=runBlocking { requireNotNull(store.automaticRecipe()) }
                assertEquals(changed.copy(export=output),next)
                assertEquals(want.copy(export=output),first.value())
                assertEquals(first,dao.enqueue(uri,"test.jpg",next,true))
                assertEquals(next,dao.enqueue(uri+"2","next.jpg",next,true).value())
            }
        } finally { store.editorScope.cancel();db.close() }
    }
}
