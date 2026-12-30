package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlin.math.abs

class SpatialStageDeviceTest : Instrumentation() {
    private var testArgs:Bundle?=null
    override fun onCreate(arguments:Bundle?) {
        testArgs=arguments
        super.onCreate(arguments)
        start()
    }
    override fun onStart() {
        val result=Bundle()
        val status=try {
            paddedTwoAxisAndInPlaceRowsMatchFullNativeFrame()
            manualEditsAreLocalAndLensTermsLoad()
            connectedColorSelectionDoesNotJump()
            localToneAndSpatialControlsMatchReference()
            if (testArgs?.getString("subject")=="1") kotlinx.coroutines.runBlocking { SubjectDeviceScenario.run(context,targetContext) }
            if (testArgs?.getString("replay")=="1") kotlinx.coroutines.runBlocking { MonitorReplayDevice.run() }
            if (testArgs?.getString("sustained")=="1") kotlinx.coroutines.runBlocking { MonitorReplayDevice.sustained(targetContext.cacheDir,testArgs?.getString("sustainedRequests")?.toIntOrNull() ?: 440) }
            result.putString("result","PASS detail tile parity; clone, heal, explicit/connected-color masks and Lensfun in Android")
            Activity.RESULT_OK
        } catch(t:Throwable) {
            result.putString("result","FAIL "+android.util.Log.getStackTraceString(t))
            Activity.RESULT_CANCELED
        }
        finish(status,result)
    }
    private fun manualEditsAreLocalAndLensTermsLoad() {
        val w=256;val h=160
        val original=IntArray(w*h){0xff444444.toInt()}
        for(y in 40..75)for(x in 162..196)original[y*w+x]=0xffda4d8a.toInt()
        for(y in 75..83)for(x in 70..78)original[y*w+x]=0xff080808.toInt()
        val base=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{setPixels(original,0,w,0,0,w,h)}
        val cloneAt=LocalPoint(105f/255,60f/159)
        val clone=LocalRepair(LocalRepairKind.CLONE,LocalStroke(listOf(cloneAt),.050f),LocalPoint(179f/255,56f/159))
        val heal=LocalRepair(LocalRepairKind.HEAL,LocalStroke(listOf(LocalPoint(74f/255,79f/159)),.072f))
        val out=LocalDevelop.repair(base,listOf(clone,heal))
        check(out.getPixel(105,60)==base.getPixel(179,56)){"clone missed registered source"}
        check(out.getPixel(74,79)!=base.getPixel(74,79)){"heal did not alter spot"}
        check(out.getPixel(1,1)==base.getPixel(1,1)){"out-of-stroke RGB mutated"}
        check(base.getPixel(74,79)==original[79*w+74]){"repair mutated original"}
        val mask=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(listOf(LocalPoint(80f/255,135f/159)),.075f)),exposure=.5f)
        val after=LocalDevelop.mask(out,base,listOf(mask))
        check(after.getPixel(80,135)!=out.getPixel(80,135)&&after.getPixel(1,1)==out.getPixel(1,1))
        NikonOptics.register(targetContext.assets)
        val terms=requireNotNull(NikonOptics.find(OpticsFacts("NIKON CORPORATION","NIKON Z 6_2",
            "NIKKOR Z 24-70mm f/4 S",31.0,4.0,10.0))) { "bundled Android XML calibration did not load" }
        val fixed=LensWarp.apply(base,terms,OpticsChoice(100f,true,65f))
        check(fixed!==base&&fixed.width==w&&fixed.height==h&&fixed.getPixel(5,5)!=base.getPixel(5,5))
        android.util.Log.i("NLinkSpatialTest","clone output="+out.getPixel(105,60)+" source="+base.getPixel(179,56)+
            " heal before="+base.getPixel(74,79)+" after="+out.getPixel(74,79)+" calibration="+terms.label)
        listOf(base,out,after,fixed).forEach(Bitmap::recycle)
    }
    private fun connectedColorSelectionDoesNotJump() {
        val w=144;val h=90
        val src=IntArray(w*h){0xff114471.toInt()}
        for(y in 10..60)for(x in 10..40)src[y*w+x]=0xffc63951.toInt()
        for(y in 10..60)for(x in 90..130)src[y*w+x]=0xffc63951.toInt()
        val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{setPixels(src,0,w,0,0,w,h)}
        val raster=LocalDevelop.colorRegion(b,LocalPoint(20f/143,20f/89),12f)
        try {
            val mask=raster.decode()
            check(mask.count{it!=0.toByte()}==31*51)
            check(mask[20*w+20].toInt()!=0&&mask[20*w+110].toInt()==0)
            val set=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.COLOR,raster=raster,exposure=.5f)))
            val recipe=FinishRecipe(photoLocal=set)
            check(FinishJson.fromJson(org.json.JSONObject(FinishJson.toJson(recipe).toString()))==recipe)
            val out=LocalDevelop.mask(b,b,set.masks)
            check(out.getPixel(20,20)!=b.getPixel(20,20)&&out.getPixel(110,20)==b.getPixel(110,20))
            out.recycle()
            android.util.Log.i("NLinkSpatialTest","fixed-seed Lab connected gate; selected="+mask.count{it!=0.toByte()})
        }finally {b.recycle()}
    }

    private fun localToneAndSpatialControlsMatchReference() {
        fun rgb(r:Int,g:Int,b:Int)=(255 shl 24) or (r shl 16) or (g shl 8) or b
        val input=intArrayOf(rgb(44,120,199),rgb(200,104,80),rgb(20,30,38),rgb(230,220,212))
        val expected=intArrayOf(rgb(81,145,210),rgb(232,133,107),rgb(34,42,48),rgb(243,225,210))
        val src=Bitmap.createBitmap(input,4,1,Bitmap.Config.ARGB_8888)
        val mask=LocalMask(LocalMaskKind.LUMINANCE,low=0f,high=100f,exposure=.6f,shadows=25f,highlights=-35f,temperature=42f,saturation=-20f)
        val out=LocalDevelop.mask(src,src,listOf(mask))
        var peak=0
        try {
            for(i in input.indices)for(k in listOf(0,8,16))
                peak=maxOf(peak,abs((out.getPixel(i,0) ushr k and 255)-(expected[i] ushr k and 255)))
            check(peak<=1){"local tone fixed upstream RGB absolute delta "+peak}
            check(LocalDevelop.mask(src,src,listOf(mask.copy(enabled=false)))===src){"disabled mask changed photo"}
        }finally{out.recycle();src.recycle()}
        val w=242; val h=185
        val codes=IntArray(w*h){i->val x=i%w;val y=i/w;val step=if(x<125)35 else 152
            val v=step+(x*13+y*17)%41;rgb(v,v/2+21,v/3+11)}
        val photo=Bitmap.createBitmap(codes,w,h,Bitmap.Config.ARGB_8888)
        val stamp=LocalStroke(listOf(LocalPoint(.5f,.5f)),.13f)
        val detail=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(stamp),exposure=0f,clarity=54f,sharpness=63f)
        val raster=LocalDevelop.mask(photo,photo,listOf(detail))
        var changed=0
        try {
            val outCodes=IntArray(w*h).also{raster.getPixels(it,0,w,0,0,w,h)}
            val alpha=LocalCoverage.stamps(detail,w,h,0,h)
            for(i in codes.indices)if(outCodes[i]!=codes[i]){
                check(alpha[i]>0f){"local detail escaped the mask"};changed++
            }
            check(changed>150){"detail shader/mix not invoked"}
        }finally{raster.recycle();photo.recycle()}
        android.util.Log.i("NLinkSpatialTest","local five tone color values vs fixed Lumen PC RGB max="+peak+
            " local clarity/sharpness changed="+changed+" outside unchanged")
    }

    private fun paddedTwoAxisAndInPlaceRowsMatchFullNativeFrame() {
        val w=733; val h=311
        val original=IntArray(w*h){ i ->
            val x=i%w; val y=i/w
            (255 shl 24) or (((x*11+y*3) and 255) shl 16) or
                (((x+y*7+(if(x<390) 17 else 83)) and 255) shl 8) or ((x*3+y*13) and 255)
        }
        val d=DevelopDetail(dehaze=38f,clarity=67f,texture=42f,sharpness=31f,denoise=28f,colorNoise=39f)
        check(SpatialNative.available) { "must load packaged Android OpenCV" }
        val ctx=SpatialNative.atmosphere(original,w,h,d.dehaze)
        val whole=SpatialNative.neighborhood(original,w,h,w,h,0,0,0,0,w,h,d.denoise,d.colorNoise,
            d.dehaze,d.clarity,d.texture,d.sharpness,1f,ctx)
        val bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply {setPixels(original,0,w,0,0,w,h)}
        try {
            val result=SpatialDevelop.details(bmp,d,true)
            check(bmp===result) { "in-place was not used" }
            val actual=IntArray(w*h)
            result.getPixels(actual,0,w,0,0,w,h)
            var peak=0; var differently=0; var pixelsChanged=0
            for (i in actual.indices) {
                if (actual[i]!=original[i]) pixelsChanged++
                for (shift in listOf(0,8,16)) {
                    val delta=abs((actual[i] ushr shift and 255)-(whole[i] ushr shift and 255))
                    if(delta>0) differently++
                    peak=maxOf(peak,delta)
                }
            }
            check(pixelsChanged>actual.size/2) { "real spatial effects must change pixels" }
            check(peak<=1) { "padded in-place vs whole peak=$peak changed=$differently" }
            android.util.Log.i("NLinkSpatialTest","same preview/full native primitives, tile-in-place vs whole RGB peak="+peak+" diffs="+differently+" changed="+pixelsChanged)
        } finally { bmp.recycle() }
    }
}