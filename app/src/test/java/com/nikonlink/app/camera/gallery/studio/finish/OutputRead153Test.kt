package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class OutputRead153Test {
    private val p=RuntimeEnvironment.getApplication().getSharedPreferences("studio",Context.MODE_PRIVATE)
    private val key="studio_output"
    private fun put(text:String):OutputRead153 {
        check(p.edit().putString(key,text).commit())
        return OutputRead153.from(p).also {check(p.getString(key,null)==text)}
    }
    @Test fun missingIsDistinctAndValidFormatsAreUnchanged() {
        check(p.edit().remove(key).commit())
        check(OutputRead153.from(p)===OutputRead153.Absent)
        val legacy=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=81)
        for (f in listOf(StillFormat129.PNG,StillFormat129.JPEG)){
            val e=legacy.copy(format=f)
            val json=FinishJson.toJson(e)
            check(put(json.toString())==OutputRead153.Configured(e))
            check(put(json.put("format",f.name).toString())==OutputRead153.Configured(e))
        }
    }
    @Test fun invalidNeverRewritesOrConfusesWithAbsence() {
        for (s in listOf("", "{", "null", "[]", "{} xxx", "{\"format\":\"TIFF\"}",
            "{\"format\":null}", "{\"format\":1}", "{\"format\":\"PNG\",\"format\":\"JPEG\"}")){
            check(put(s)===OutputRead153.NeedsChoice) {s}
        }
        check(p.edit().putInt(key,1).commit())
        check(OutputRead153.from(p)===OutputRead153.NeedsChoice && p.getInt(key,0)==1)
        val fix=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
        check(put(FinishJson.toJson(fix).toString())==OutputRead153.Configured(fix))
    }
}
