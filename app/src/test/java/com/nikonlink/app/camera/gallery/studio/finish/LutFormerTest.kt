package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut
import com.nikonlink.app.shared.data.StudioJob
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],
    application=android.app.Application::class)
class LutFormerTest {
    private val look=AesLook.former(.65f)
    private val recipe=FinishRecipe(color=ColorLayer(aes=look))
    private val old=recipe.copy(color=ColorLayer(aes=AesLook(AesStyle.FLUX.wireId,.8f,.3f)))
    private fun swap()=CubeLut.fromPlanarRgb(17,FloatArray(3*4913) { i->
        val axis=i/4913
        val j=i%4913
        when(axis){0->j/289;1->j/17%17;else->j%17}/16f
    })
    @Test fun preservesLegacyAndSeparatesGlobalModel() {
        assertEquals(4,AesStyle.entries.size)
        for(style in AesStyle.entries){
            val color=ColorLayer(aes=AesLook(style.wireId,.6f,.34f))
            val doc=FinishJson.toJson(color)
            val aes=doc.getJSONObject("aes")
            assertEquals(1,aes.getInt("schema"))
            assertFalse(aes.has("model"))
            assertEquals(color,FinishJson.readColorLayer(doc))
        }
        val doc=FinishJson.toJson(recipe.color)
        val aes=doc.getJSONObject("aes")
        assertEquals(2,aes.getInt("schema"))
        assertEquals(AesLook.LUT_FORMER,aes.getString("model"))
        assertFalse(aes.has("localStrength")||aes.has("style"))
        assertEquals(recipe.color,FinishJson.readColorLayer(doc))
        assertNotEquals(FinishJson.fingerprint(recipe),FinishJson.fingerprint(old))
        for((key,value) in listOf("style" to "flux2_dev","model" to "PPR10K","localStrength" to 1,"strength" to 2)){
            val bad=JSONObject(doc.toString())
            bad.getJSONObject("aes").put(key,value)
            assertTrue(runCatching{FinishJson.readColorLayer(bad)}.isFailure)
        }
    }
    @Test fun retiredRecipesBlockedBeforeInferenceAndNeverReinterpreted(){
        val ctx=org.robolectric.RuntimeEnvironment.getApplication()
        val io=FinishIo(ctx)
        for(style in AesStyle.entries){
            val previous=AesLook(style.wireId,.45f,.55f)
            val r=recipe.copy(color=ColorLayer(aes=previous))
            val frozen=FinishJson.toJson(r).toString()
            val job=StudioJob("old","file:///shot.nef","shot.nef",7,frozen,true,9)
            assertEquals(previous,job.value().color.aes)
            val e=assertThrows(BaseColorUnavailable::class.java){io.checkBaseAdmission(job.value())}
            assertEquals(BaseColorUnavailable.Reason.STYLE,e.reason)
            assertTrue(e.message!!.contains("LUTFormer"))
            assertFalse(RawAes139.accepts(r))
            assertFalse(ColorOriginal55.accepts(r))
            assertThrows(BaseColorUnavailable::class.java){
                BaseColorRuntime.Prepared(null,null){}.also{it.former=swap()}
                    .apply(r.color,Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888),0,0,1,1)
            }
            io.checkBaseAdmission(r.copy(color=r.color.copy(aes=previous.copy(strength=0f))))
            assertEquals(previous,job.value().color.aes)
        }
    }
    @Test fun originalPixelsUseOneFullImagePredictionAtEveryStrength(){
        val cube=swap()
        val data=IntArray(8*7){0xff000000.toInt() or (it*71981 and 0xffffff)}
        for(s in listOf(.01f,.55f,1f)){
            val img=Bitmap.createBitmap(8,7,Bitmap.Config.ARGB_8888)
            img.setHasAlpha(false)
            img.setPixels(data,0,8,0,0,8,7)
            RawAes139.applyOwned(img,170,230,6000,4000,cube,AesLook.former(s)){}
            val result=IntArray(data.size)
            img.getPixels(result,0,8,0,0,8,7)
            assertArrayEquals(data.map{cube.packedExact(it,s)}.toIntArray(),result)
        }
    }
    @Test fun autoSourcesPresetAndEnqueuedJobHaveOwnSelection(){
        val preset=recipe.portablePreset24("FiveK",123L)
        val restored=FinishJson.fromJson(JSONObject(FinishJson.toJson(preset).toString()))
        assertEquals(look,restored.color.aes)
        val auto=AutoStudio(true)
        for(snapshot in listOf(auto.recipe(recipe,null),auto.choose(StudioSource.FIXED,restored).recipe(old,null),
            auto.choose(StudioSource.PREVIOUS).recipe(old,recipe))){
            val job=StudioJob("a","source","a.nef",7,FinishJson.toJson(requireNotNull(snapshot)).toString(),true,9)
            assertEquals(old.color.aes,auto.recipe(old,null)!!.color.aes)
            assertEquals(look,job.value().color.aes)
        }
        assertNull(auto.choose(StudioSource.ORIGINAL).recipe(recipe,null)!!.color.aes)
        assertNull(auto.copy(enabled=false).recipe(recipe,null))
    }
    @Test fun inactiveIsIdenticalToOffAndActiveFailsClosed(){
        val off=ColorLayer(aes=AesLook.former(0f))
        assertFalse(BaseColorRuntime.needs(off))
        assertEquals(FinishJson.fingerprint(FinishRecipe()),FinishJson.fingerprint(FinishRecipe(color=off)))
        assertThrows(BaseColorUnavailable::class.java){BaseColorRuntime.current(recipe.color)}
        val ctx=org.robolectric.RuntimeEnvironment.getApplication()
        val expected=ctx.assets.open(LutFormer.ASSET).use { it.readBytes() }
        assertEquals(LutFormer.SHA,FinishJson.sha256(expected))
        assertArrayEquals(expected,LutFormer.modelBytes(ctx))
        for(size in listOf(0,1293449,2689633,2689634)) {
            assertThrows(BaseColorUnavailable::class.java){ LutFormer.importVerified(ctx,ByteArray(size).inputStream()) }
        }
        assertArrayEquals(expected,LutFormer.modelBytes(ctx))
    }
    @Test fun damagedLegacyFileCannotShadowBundledModel(){
        val ctx=org.robolectric.RuntimeEnvironment.getApplication()
        val file=java.io.File(ctx.noBackupFilesDir,"lutformer-fivek-${LutFormer.SHA}.onnx")
        file.writeBytes(ByteArray(2689633))
        try { assertEquals(LutFormer.SHA,FinishJson.sha256(LutFormer.modelBytes(ctx))) }
        finally { file.delete() }
    }
    @Test fun preprocessRgbHalfPixelAndCubeAxes(){
        val input=LutFormer.resize(intArrayOf(0xffff0000.toInt(),0xff0000ff.toInt()),2,1)
        assertEquals(1f,input[0],0f)
        assertEquals(0f,input[65536],0f)
        assertEquals(.50390625f,input[131072+128],1e-6f)
        assertEquals(1f,input.last(),0f)
        val lut=swap()
        assertEquals(0xff3c0210.toInt(),lut.packedExact(0xff10023c.toInt()))
        assertThrows(IllegalArgumentException::class.java){CubeLut.fromPlanarRgb(17,FloatArray(14739){Float.NaN})}
    }
    @Test fun previewAndStripExportMatchWithAndWithoutPhotography(){
        val w=57
        val h=201
        val rgb=IntArray(w*h){0xff000000.toInt() or (it*72821 and 0xffffff)}
        fun bitmap(data:IntArray)=Bitmap.createBitmap(data,w,data.size/w,Bitmap.Config.ARGB_8888)
        fun pixels(b:Bitmap)=IntArray(w*b.height).also{ b.getPixels(it,0,w,0,0,w,b.height) }
        val photo=CubeLut.fromPlanarRgb(2,floatArrayOf(0f,1f,0f,1f,0f,1f,0f,1f,0f,0f,1f,1f,0f,0f,1f,1f,0f,0f,0f,0f,0f,0f,0f,0f))
        val global=swap()
        for(fixed in listOf(null,photo)){
            val color=recipe.color.copy(source=if(fixed==null)ColorSource.NONE else ColorSource.CUBE)
            fun prepared()=BaseColorRuntime.Prepared(null,null){}.also { it.former=global }
            val whole=BaseColorRuntime.use(prepared()){
                pixels(ColorPipeline.scaled(bitmap(rgb),color,1f,fixed))
            }
            val expected=rgb.map{v->global.packedExact(v,.65f).let{fixed?.packedExact(it)?:it}}.toIntArray()
            assertArrayEquals(expected,whole)
            for(step in listOf(64,96))BaseColorRuntime.use(prepared()){
                val render=ColorPipeline.baseTransformAt(color,fixed,fixed)
                for(y in 0 until h step step){
                    val end=minOf(h,y+step)*w
                    val strip=render(bitmap(rgb.copyOfRange(w*y,end)),0,y,w,h)
                    assertArrayEquals(whole.copyOfRange(w*y,end),pixels(strip))
                }
            }
        }
    }
    @Test fun guardedReadbackRepairsOnlyMarkersAndRejectsFaults() {
        val table=swap()
        val rgb=IntArray(1234){0xff000000.toInt() or (it*1237)}
        val expected=IntArray(rgb.size){table.packedExact(rgb[it],.61f)}
        val out=expected.clone()
        out[110]=0;out[902]=0
        assertEquals(2,FormerGpu279.validate(table,.61f,rgb,out,100,1000,4) {})
        assertArrayEquals(expected,out)
        out[1099]=out[1099] xor 1
        assertEquals(-1,FormerGpu279.validate(table,.61f,rgb,out,100,1000,4) {})
        assertThrows(java.util.concurrent.CancellationException::class.java){
            FormerGpu279.validate(table,.61f,rgb,out,0,rgb.size,0){throw java.util.concurrent.CancellationException()}
        }
    }
    @Test fun productLocalIsIndependentFromLabAndFormerSupportsGuidedChannel() {
        assertTrue(com.nikonlink.app.BuildConfig.NLINK_GPU_LOCAL_QUALIFIED)
        val r=FinishRecipe(color=ColorLayer(aes=AesLook.former(),adjust=Adjust(basic=BasicAdjust(shadows=12f))),
            export=FinishRecipe().export.copy(sizeMode=SizeMode.SOURCE,format=StillFormat129.JPEG))
        assertTrue(RawSpool145.channelScope248(r,r,true))
        assertFalse(RawSpool145.channelScope248(r,r,false))
        assertFalse(JpegStreaming.ordinaryLocal279("DSC.NEF",r))
    }
}
