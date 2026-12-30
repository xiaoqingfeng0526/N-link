package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.app.shared.common.AppSettings
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk=[34], application=android.app.Application::class)
class OutputPreferences129Test {
    private val app = RuntimeEnvironment.getApplication()
    private val png = ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG,jpegQuality=81)
    private val jpeg = png.copy(format=StillFormat129.JPEG)
    private fun open() = FinishStore(app,AppSettings(app))
    private fun FinishStore.stop(){ editorScope.cancel(); pipeline.shutdown() }

    @Test fun absentLegacyAutoSettingDoesNotTurnGenericPngIntoAutomaticPng() {
        val prefs = app.getSharedPreferences("studio",Context.MODE_PRIVATE)
        val old=FinishRecipe(export=png)
        check(prefs.edit().putBoolean("studio_enabled",true).remove("studio_output")
            .putString("recipe",FinishJson.toJson(old).toString()).commit())
        val store=open()
        try {
            assertEquals(png,store.recipe.value.export)
            assertEquals(StillFormat129.JPEG,store.autoStudio.value.output.format)
            assertEquals(81,store.autoStudio.value.output.jpegQuality)
        }finally{store.stop()}
    }

    @Test fun explicitAutoFormatWinsOverEveryRecipeSourceAfterReopen() {
        for((saved,other) in listOf(png to jpeg,jpeg to png)){
            val draft=FinishRecipe(export=other)
            val store=open()
            try {
                store.save(draft)
                store.configureAuto(AutoStudio(true,StudioSource.FIXED,draft,saved,AutoDelivery11.BOTH))
            } finally {store.stop()}
            val again=open()
            try {
                assertEquals(other,again.recipe.value.export)
                val config=again.autoStudio.value
                assertEquals(saved,config.output)
                assertEquals(AutoDelivery11.BOTH,config.delivery)
                for(src in StudioSource.entries){
                    assertEquals(saved,config.copy(source=src).recipe(again.recipe.value,draft)!!.export)
                }
            } finally {again.stop()}
        }
    }
}
