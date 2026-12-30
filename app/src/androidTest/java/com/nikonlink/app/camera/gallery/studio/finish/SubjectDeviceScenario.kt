package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import java.io.File
import kotlinx.coroutines.*

internal object SubjectDeviceScenario {
    suspend fun run(tests:Context,target:Context)=coroutineScope {
        val src=tests.assets.open("subject-fixture/NASA-Eileen-Collins.jpg").use {it.readBytes()}
        val identity=FinishJson.sha256(src)
        check(identity=="f886429caa83900a227ccdfd560c69bbb82c28abc61b532d4d9c742e7f81d3d4")
        fun source()=checkNotNull(BitmapFactory.decodeByteArray(src,0,src.size))
        val mask=checkNotNull(SubjectSelection.detectOwned(target,source())){"public subject returned empty"}
        val bytes=mask.decode()
        File(target.filesDir,"nlink50-subject-alpha.u8").writeBytes(bytes)
        val selected=bytes.count{(it.toInt() and 255)>128}
        val background=bytes.count{(it.toInt() and 255)<7}
        check(selected in bytes.size/20..bytes.size*9/10&&background>bytes.size/20){
            "not a partial credible mask selected="+selected+" background="+background
        }
        val blank=Bitmap.createBitmap(384,384,Bitmap.Config.ARGB_8888).apply {eraseColor(0xff373737.toInt())}
        check(SubjectSelection.detectOwned(target,blank)==null){"uniform frame should not persist a subject mask"}
        val latch=CompletableDeferred<Unit>()
        val owned=source()
        var accepted=false
        val cancel=launch {
            SubjectSelection.detectOwned(target,owned) { latch.complete(Unit) }
            accepted=true
        }
        withTimeout(18_000){latch.await()}
        cancel.cancelAndJoin()
        check(!accepted){"cancelled result was committed"}
        withTimeout(15_000){while(!owned.isRecycled)delay(20)}
        val io=FinishIo(target)
        val base=File(target.cacheDir,"NASA-Eileen-Collins-fixture.jpg").apply {writeBytes(src)}
        val baseUri=Uri.fromFile(base)
        val recipe=FinishRecipe(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.SUBJECT,raster=mask,exposure=1.15f))))
        val frozen=FinishJson.fromJson(org.json.JSONObject(FinishJson.toJson(recipe).toString()))
        check(frozen==recipe)
        val original=io.renderJpeg(baseUri,base.name,FinishRecipe(),null,{error(it)},{})
        val edited=io.renderJpeg(baseUri,base.name,frozen,null,{error(it)},{})
        try {
            val a=checkNotNull(BitmapFactory.decodeFile(original.path));val b=checkNotNull(BitmapFactory.decodeFile(edited.path))
            try{
                check(a.width==512&&a.height==512&&b.width==512&&b.height==512)
                var brightDiff=0L;var outsideDiff=0L;var brightN=0;var outsideN=0
                for(y in 0 until 512 step 2)for(x in 0 until 512 step 2){
                    val m=bytes[y*512+x].toInt() and 255
                    val av=a.getPixel(x,y);val bv=b.getPixel(x,y)
                    var sum=0
                    for(shift in listOf(0,8,16))sum+=kotlin.math.abs((av ushr shift and 255)-(bv ushr shift and 255))
                    if(m>=250){brightDiff+=sum;brightN++}
                    if(m<=3){outsideDiff+=sum;outsideN++}
                }
                val fg=brightDiff.toDouble()/brightN;val bg=outsideDiff.toDouble()/outsideN
                check(fg>10&&bg<fg*.26){"foreground/background JPEG contrast inconclusive "+fg+"/"+bg}
                check(FinishJson.sha256(base.readBytes())==identity){"source was modified"}
                val hash=FinishJson.sha256(edited.readBytes())
                File(target.filesDir,"nlink50-subject-device-example.jpg").writeBytes(edited.readBytes())
                Log.i("NLinkSubjectTest","real NASA fixture="+identity+" mask="+FinishJson.sha256(bytes)+
                    " selected="+selected+" background="+background+" noSubject=PASS cancel=PASS"+
                    " exactInputUnchanged=PASS localJPEG512sha="+hash+" MAEforegroundSum="+fg+" MAEbackgroundSum="+bg)
            }finally{a.recycle();b.recycle()}
        }finally{original.delete();edited.delete();base.delete()}
    }
}