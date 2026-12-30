package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.camera.gallery.*
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Source197Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val prefs=ctx.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
        adjust=Adjust(brightness=.24f),rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"source197.db").allowMainThreadQueries().build()
    private fun store(db:NLinkDatabase)=FinishStore(ctx,AppSettings(ctx)).apply{database=db}
    private fun active(value:Any?){
        val p=prefs.edit().clear().putBoolean("studio_enabled",true)
            .putString("recipe",FinishJson.toJson(recipe).toString())
            .putString("studio_fixed",FinishJson.toJson(recipe.copy(color=ColorLayer())).toString())
        if(value is String)p.putString("studio_source",value)
        if(value is Int)p.putInt("studio_source",value)
        check(p.commit())
    }
    private suspend fun withStore(action:suspend (FinishStore)->Unit){
        val db=database()
        val s=store(db)
        try{ action(s) }finally{s.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }
    @Test fun unknownNeverUsesCurrentAcrossToggleRestartAndStaleChoice()=runBlocking {
        active("REMOVED")
        withStore { s ->
            val stored=prefs.all.toMap()
            val config=s.autoStudio.value
            val snapshot=checkNotNull(s.captureSnapshot11().second)
            val next=s.automaticRecipe()
            println("SOURCE197 invalid currentBrightness="+next?.color?.adjust?.brightness+" usb="+snapshot.first?.color?.adjust?.brightness)
            check(next==null && snapshot.first==null && config.preview(s.recipe.value,recipe)==null)
            check(s.status.value.warning.contains("来源"))
            val file=CameraFile(handle=42,storageId=65537,fileName="DSC_0001.NEF",formatCode=0xb103,format=CameraFileFormat.RAW,size=2048L)
            val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(file),true,true,AutoOutput.Mode.JPEG,snapshot.first,"dcim","usb:test")
            val item=plan.outputs.getValue(42)
            check(item.preserveOriginal&&!item.studioQueue&&item.recipe==null)
            s.configureAuto(config.copy(enabled=false))
            s.configureAuto(config.copy(enabled=true))
            s.pickStudioSource(StudioSource.FIXED)
            check(s.automaticRecipe()==null)
            for(key in listOf("studio_source","recipe","studio_fixed"))check(prefs.all[key]==stored[key])
        }
        withStore { s ->
            check(s.automaticRecipe()==null)
            val stale=s.autoStudio.value
            s.pickStudioSource(StudioSource.ORIGINAL)
            check(s.automaticRecipe()!!.color==ColorLayer())
            s.configureAuto(stale.copy(delivery=AutoDelivery11.LEGACY))
            check(s.automaticRecipe()!!.color==ColorLayer() && prefs.getString("studio_source",null)=="ORIGINAL")
            check(!s.status.value.warning.contains("来源"))
        }
    }
    @Test fun emptyAndWrongTypeRejectUntilCurrentIsExplicitlyChosen()=runBlocking {
        for(value in listOf("",7)){
            active(value)
            withStore { s ->
                check(s.automaticRecipe()==null)
                val stale=s.autoStudio.value
                s.configureAuto(stale.copy(enabled=true))
                check(prefs.all["studio_source"]==value)
                s.pickStudioSource(StudioSource.CURRENT)
                check(s.automaticRecipe()!!.color==recipe.color)
                check(s.automaticRecipe(stale)==null)
                check(prefs.getString("studio_source",null)=="CURRENT")
            }
            withStore { s -> check(s.automaticRecipe()!!.color==recipe.color) }
        }
    }
    @Test fun absentKeyKeepsCurrentAndDraftCanResolveInvalidSource()=runBlocking {
        active(null)
        withStore { s -> check(s.automaticRecipe()!!.color==recipe.color) }
        active("unknown")
        withStore { s ->
            check(s.automaticRecipe()==null)
            s.applyDraft(recipe)
            check(s.automaticRecipe()!!.color==recipe.color)
            check(prefs.getString("studio_source",null)=="CURRENT")
        }
    }
}
