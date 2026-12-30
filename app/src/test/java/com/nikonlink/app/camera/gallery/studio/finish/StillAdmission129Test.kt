package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class StillAdmission129Test {
    private val png=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
    @Test fun legacyFormatOmittedAndExplicitFormatSurvives() {
        val old=FinishJson.toJson(ExportLayer())
        assertFalse(old.has("format"))
        assertEquals(ExportLayer(),FinishJson.readExportLayer(old))
        val round=FinishJson.toJson(png)
        assertEquals("PNG",round.getJSONObject("export").getString("format"))
        assertEquals(png,FinishJson.fromJson(JSONObject(round.toString())))
    }

    @Test fun unknownFormatNeverSilentlyExportsJpeg(){
        for(bad in listOf("png","WEBP",false,JSONObject.NULL,3)){
            val json=FinishJson.toJson(png)
            json.getJSONObject("export").put("format",bad)
            assertThrows(IllegalArgumentException::class.java){ FinishJson.fromJson(json) }
        }
    }

    @Test fun sourceSdrNefOnly(){
        for(automatic in listOf(false,true)){
            png.checkStill129("x.NEf",false,automatic)
            FinishRecipe().checkStill129("x.jpg",true,automatic)
            for((recipe,name,quick) in listOf(
                Triple(png,"x.nef.jpg",false),
                Triple(png,"x.nef",true),
                Triple(png.copy(export=png.export.copy(ultraHdr=true)),"x.nef",false),
                Triple(png.copy(export=png.export.copy(sizeMode=SizeMode.SOCIAL)),"x.nef",false)
            )){
                val e=assertThrows(BaseColorUnavailable::class.java){recipe.checkStill129(name,quick,automatic)}
                assertEquals(BaseColorUnavailable.Reason.UNSUPPORTED,e.reason)
                assertEquals(e.message,PortraitQueue48.reason(e))
            }
        }
    }
}
