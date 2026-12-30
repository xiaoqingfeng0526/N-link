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
class Fixed200Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val prefs=ctx.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
        adjust=Adjust(brightness=.24f),rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"fixed200.db").allowMainThreadQueries().build()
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

    private fun legacy(source:String):String {
        active(source)
        val old=FinishJson.toJson(recipe).put("version",1).put("extension200","retained")
        old.remove("jpegTone")
        val raw=old.toString(2)
        check(prefs.edit().putString("studio_fixed",raw).commit())
        return raw
    }
    private fun raw()=prefs.getString("studio_fixed",null)

    @Test fun parkedLegacySurvivesTogglesSourceDeliveryAndReopen()=runBlocking {
        val old=legacy("CURRENT")
        withStore { s ->
            check(s.autoStudio.value.fixed==recipe)
            s.configureAuto(s.autoStudio.value.copy(enabled=false))
            check(raw()==old)
            s.pickStudioSource(StudioSource.ORIGINAL)
            s.configureAuto(s.autoStudio.value.copy(delivery=AutoDelivery11.FULL))
            check(raw()==old)
        }
        withStore { s ->
            val cfg=s.autoStudio.value
            check(!cfg.enabled && cfg.fixed==recipe && cfg.source==StudioSource.ORIGINAL)
            check(cfg.delivery==AutoDelivery11.FULL && raw()==old)
        }
    }
    @Test fun selectedLegacySurvivesOutputChangeButExplicitReplacementSticks()=runBlocking {
        val old=legacy("FIXED")
        val replacement=recipe.copy(color=recipe.color.copy(adjust=Adjust(brightness=.57f)))
        withStore { s ->
            val cfg=s.autoStudio.value
            check(s.automaticRecipe()?.color==recipe.color)
            val change=cfg.output.copy(sizeMode=if(cfg.output.sizeMode==SizeMode.SOURCE) SizeMode.SOCIAL else SizeMode.SOURCE)
            s.configureAuto(cfg.copy(output=change))
            check(s.autoStudio.value.output==change && raw()==old)
            s.pickStudioSource(StudioSource.FIXED,replacement)
            check(raw()!=old)
            check(FinishJson.fromJson(org.json.JSONObject(checkNotNull(raw())))==replacement)
        }
        withStore { s ->
            check(s.autoStudio.value.fixed==replacement && s.automaticRecipe()?.color==replacement.color)
        }
    }
    @Test fun unreadableFixedNotSilentlyResetAndExplicitReplacementReopens()=runBlocking {
        active("FIXED")
        val broken=FinishJson.toJson(recipe).put("jpegTone","INVALID").toString()
        check(prefs.edit().putString("studio_fixed",broken).commit())
        withStore { s ->
            check(s.automaticRecipe()==null && s.autoStudio.value.fixed==null)
            s.configureAuto(s.autoStudio.value.copy(enabled=false))
            s.configureAuto(s.autoStudio.value.copy(enabled=true))
            check(raw()==broken && s.automaticRecipe()==null)
            s.pickStudioSource(StudioSource.FIXED,recipe)
            check(raw()!=broken)
        }
        withStore { s -> check(s.automaticRecipe()?.color==recipe.color) }
    }
}
