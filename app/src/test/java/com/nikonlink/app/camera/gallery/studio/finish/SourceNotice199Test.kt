package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import com.nikonlink.app.ui.processing.saveAutoBase83
import com.nikonlink.app.ui.processing.syncNotice83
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
class SourceNotice199Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val prefs=ctx.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
        adjust=Adjust(brightness=.24f),rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"notice199.db").allowMainThreadQueries().build()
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

    @Test fun noFalseSuccessOnRemovedSourceAndExplicitRecovery()=runBlocking {
        active("RETIRED_SOURCE")
        withStore { s ->
            check(s.automaticRecipe()==null)
            val saved=s.saveAutoBase83(AesLook(AesStyle.STEP.wireId))
            check(s.recipe.value.color.aes?.style==AesStyle.STEP)
            val actual=s.automaticRecipe()
            println("NOTICE199 held="+s.autoStudio.value.unresolvedSource197+" actual="+actual+" message="+saved)
            check(actual==null && prefs.getString("studio_source",null)=="RETIRED_SOURCE")
            check("尚未确认" in saved && "只保留原片" in saved && "后续照片使用" !in saved)
            s.configureAuto(s.autoStudio.value.copy(enabled=false))
            val disabled=s.autoStudio.value.syncNotice83("已保存逐张识别的蒙版指令")
            check("已关闭" in disabled && "尚未确认" in disabled && "已选" !in disabled)
            s.pickStudioSource(StudioSource.CURRENT)
            s.configureAuto(s.autoStudio.value.copy(enabled=true))
            check(s.automaticRecipe()!!.color.aes?.style==AesStyle.STEP)
            check("后续照片使用" in s.autoStudio.value.syncNotice83("已保存"))
        }
    }
}
