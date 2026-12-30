package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class LumenToneTest {
    private fun code(rgb: JSONArray) = Color.rgb(rgb.getInt(0), rgb.getInt(1), rgb.getInt(2))
    @Test fun pinnedThreeChannelReferenceAtJpegInput() {
        val path="/fixtures/lumenraw-basic-ebe7a8a.json"
        val fixture=JSONObject(requireNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readText() })
        val samples=fixture.getJSONArray("input")
        val cases=fixture.getJSONObject("cases")
        for(key in cases.keys()) {
            val case=cases.getJSONObject(key); val gold=case.getJSONArray("rgb")
            val p=case.getJSONObject("params")
            fun f(name: String)=p.optDouble(name,0.0).toFloat()
            val operator=BasicTone.Operator(BasicAdjust(f("temperature"),f("tint"), exposure=f("exposure"),
                contrast=f("contrast"),highlights=f("highlights"),shadows=f("shadows"),whites=f("whites"),
                blacks=f("blacks"),saturation=f("saturation"),vibrance=f("vibrance")))
            val errors=ArrayList<Int>()
            for(i in 0 until samples.length()) {
                val expected=code(gold.getJSONArray(i)); val actual=operator.pixel(code(samples.getJSONArray(i)))
                for(shift in listOf(0,8,16)) errors+=abs((expected ushr shift and 255)-(actual ushr shift and 255))
            }
            println("LUMEN reference $key: max=${errors.max()} mean=${errors.average()} (8-bit pre-JPEG)")
            assertTrue("$key errors $errors",errors.max()<=1)
        }
    }

    @Test fun noOpIsExactAndOldRecipeRoundTripsWithoutDuplicateAdjustments() {
        val bmp=Bitmap.createBitmap(31,9,Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(128,112,100))
        assertSame(bmp,ColorPipeline.apply(bmp, ColorLayer()))
        val legacy=FinishRecipe(color=ColorLayer(adjust=Adjust(.1f,.2f,.3f)))
        assertEquals(legacy,FinishJson.fromJson(FinishJson.toJson(legacy)))
        val both=ColorLayer(adjust=Adjust(contrast=.8f,saturation=.5f,
            basic=BasicAdjust(contrast=60f,saturation=12f)))
        assertEquals(ColorPipeline.apply(bmp,both.copy(adjust=both.adjust.copy(contrast=0f,saturation=0f))).getPixel(0,0),
            ColorPipeline.apply(bmp,both).getPixel(0,0))
        val sample=BasicTone.sample(bmp,.5f,.5f)
        assertEquals(.79206872f,sample.red,1e-6f)
        assertEquals(1.05521822f,sample.green,1e-6f)
        assertEquals(1.34164679f,sample.blue,1e-6f)
        val gray=ColorPipeline.apply(bmp,ColorLayer(adjust=Adjust(basic=BasicAdjust(sample=sample)))).getPixel(0,0)
        assertEquals(Color.red(gray),Color.blue(gray))
        assertEquals(Color.red(gray),Color.green(gray))
        bmp.eraseColor(Color.WHITE)
        assertThrows(IllegalArgumentException::class.java) { BasicTone.sample(bmp,.1f,.1f) }
        bmp.eraseColor(Color.BLACK)
        assertThrows(IllegalArgumentException::class.java) { BasicTone.sample(bmp,.1f,.1f) }
        val config=FinishRecipe(color=both.copy(adjust=both.adjust.copy(basic=both.adjust.basic.copy(sample=sample,exposure=1.18f))))
        assertEquals(config,FinishJson.fromJson(FinishJson.toJson(config)))
        assertNotEquals(FinishJson.fingerprint(FinishRecipe()),FinishJson.fingerprint(config))
    }

    @Test fun wholeFrameGuidedContextMatchesIndependentCoordinateBlocks() {
        val bmp=Bitmap.createBitmap(513,31,Bitmap.Config.ARGB_8888)
        for(y in 0 until bmp.height) for(x in 0 until bmp.width) bmp.setPixel(x,y,
            if(x<270) Color.rgb(18+y,25,32) else Color.rgb(215,213-y,170))
        val adjust=BasicAdjust(shadows=60f, highlights=-36f, exposure=.21f)
        val full=BasicTone.apply(bmp,adjust,false)
        val op=BasicTone.Operator(adjust,bmp)
        for(y in 0 until bmp.height) for(x in 0 until bmp.width step 17) {
            assertEquals("pixel $x,$y",full.getPixel(x,y),op.pixel(bmp.getPixel(x,y),x,y))
        }
        assertNotEquals(bmp.getPixel(13,17), full.getPixel(13,17))
        assertNotEquals(bmp.getPixel(400,17), full.getPixel(400,17))
    }
}
