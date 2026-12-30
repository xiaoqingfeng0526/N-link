package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.camera.gallery.export.LutStore
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Lut197Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val prefs=ctx.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
        adjust=Adjust(brightness=.24f),rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"lut197.db").allowMainThreadQueries().build()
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
    private val lut get()=LutStore.activeFile(ctx.filesDir)
    private val cube="LUT_3D_SIZE 2\n1 0 0\n0 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n"
    private fun legacy(){
        active("CURRENT")
        check(prefs.edit().remove("recipe").commit())
        AppSettings(ctx).apply { autoApplyLut=true;autoFinishEnabled=true }
    }
    private suspend fun rejected(label:String){
        withStore { s ->
            val auto=s.automaticRecipe()
            val usb=checkNotNull(s.captureSnapshot11().second)
            println("LUT197 "+label+" auto="+auto?.color?.source+" usb="+usb.first?.color?.source)
            check(auto==null && usb.first==null)
            check(s.unreadableRecipe196()!=null && !s.settings.autoFinishEnabled)
            check(s.status.value.failure.contains("LUT"))
            s.save(s.recipe.value)
            check(!prefs.contains("recipe") && s.settings.autoApplyLut)
            s.pickStudioSource(StudioSource.ORIGINAL)
            check(s.automaticRecipe()!!.color==ColorLayer())
            s.pickStudioSource(StudioSource.CURRENT)
            check(s.automaticRecipe()==null)
            s.applyDraft(recipe)
            check(s.automaticRecipe()!!.color==recipe.color)
        }
        withStore { s -> check(s.automaticRecipe()!!.color==recipe.color) }
    }
    @Test fun absentLegacyLutDoesNotDefaultToBlank()=runBlocking {
        legacy()
        check(!lut.exists())
        rejected("missing")
        check(!lut.exists())
    }
    @Test fun truncatedLegacyLutIsNotReplacedByBlank()=runBlocking {
        legacy()
        lut.parentFile!!.mkdirs()
        val bad=cube.take(25)
        lut.writeText(bad)
        rejected("truncated")
        check(lut.readText()==bad)
    }
    @Test fun validLegacyLutHasItsOwnAssetAndDigest()=runBlocking {
        legacy()
        lut.parentFile!!.mkdirs()
        lut.writeText(cube)
        withStore { s ->
            val current=checkNotNull(s.automaticRecipe()).color
            check(current.source==ColorSource.CUBE)
            check(current.cubeSha256==FinishJson.sha256(cube.toByteArray()))
            val cached=java.io.File(checkNotNull(current.cubePath))
            check(cached!=lut && cached.readText()==cube)
            check(s.captureSnapshot11().second?.first?.color==current)
            check(s.unreadableRecipe196()==null && s.settings.autoFinishEnabled)
        }
    }
    @Test fun disabledOldLutAndExistingRecipeKeepTheirMeaning()=runBlocking {
        legacy()
        AppSettings(ctx).autoApplyLut=false
        withStore { s ->
            check(s.automaticRecipe()!!.color==ColorLayer())
            check(s.unreadableRecipe196()==null)
        }
        active("CURRENT")
        AppSettings(ctx).autoApplyLut=true
        withStore { s -> check(s.automaticRecipe()!!.color==recipe.color) }
    }
}
