package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.processing.PortraitControls
import com.nikonlink.app.ui.processing.RecipeHistory
import com.nikonlink.app.ui.theme.NLinkTheme
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.Target
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Offline inspection. Only a known public photo can enter. No MediaStore or capture changes. */
internal object PortraitProof24 {
    private fun hash(f:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        f.inputStream().use{input->
            val b=ByteArray(131072)
            while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
    private fun diff(a:IntArray,b:IntArray):Int {
        check(a.size==b.size)
        return a.indices.count{a[it]!=b[it]}
    }
    fun run(host:Instrumentation,store:FinishStore,args:Bundle,result:Bundle){
        val context=host.targetContext
        check(BuildConfig.DEBUG&&context.packageName=="com.nikonlink.app.p12raw42051")
        val mode=args.getString("portrait24")
        val algorithms=PortraitHost.algorithms.associateBy{it.id}
        fun step(id:String,x:Float)=algorithms.getValue(id).let{PortraitLayer(it.id,it.revision,it.modelPackSha256,x,Target.MAIN_FACE)}
        val one=step("textured",.55f)
        val two=step("face_skin_unify",.72f)
        val three=step("blemish_multihead",.85f)
        val group=requireNotNull(PortraitLayer.combine(listOf(two,three,one)))
        val recipe=FinishRecipe(color=ColorLayer(portrait=group),export=ExportLayer(sizeMode=SizeMode.SOURCE))
        val json=FinishJson.toJson(recipe).toString()
        val loaded=FinishJson.fromJson(JSONObject(json))
        check(loaded==recipe){"stack roundtrip"}
        val auto=requireNotNull(AutoStudio(enabled=true,output=recipe.export).recipe(loaded,null))
        check(auto==recipe)
        result.putString("recipe24",FinishJson.fingerprint(recipe))
        if(mode=="missing"){
            val ex=runCatching{PortraitHost.preflight(context,requireNotNull(auto.color.portrait))}.exceptionOrNull()
            check(ex is PortraitHost.Unavailable && ex.outcome==Outcome.MODEL_MISSING)
            result.putString("missing24","blocked")
            return
        }
        if(mode=="sparse109"){
            val id=args.getString("layers109","3")
            check(id in setOf("1","3"))
            val initial=if(id=="1")recipe.copy(color=recipe.color.copy(portrait=one)) else recipe
            PortraitHost.preflight(context,requireNotNull(initial.color.portrait))
            val file=File(context.filesDir,"nlink-gpu-fixtures/z24-koch.jpg")
            val pin="11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1"
            check(hash(file)==pin)
            val flag=File(context.cacheDir,"portrait109")
            val gpu=args.getString("gpu109")=="1"
            val prefs=LiveColorPreview.prefs(context)
            val key=LiveColorPreview.KEY
            val saved=if(prefs.contains(key))prefs.getBoolean(key,false)else null
            check(!flag.exists()){"Refuse existing preview flag"}
            if(gpu)check(flag.createNewFile())
            try{
                check(prefs.edit().putBoolean(key,true).commit())
                ActualAes27.run(host,store,args,result,file,initial)
                check(hash(file)==pin)
                result.putString("verified24",mode)
            }finally{
                if(gpu)check(flag.delete()||!flag.exists())
                check(prefs.edit().apply{if(saved==null)remove(key)else putBoolean(key,saved)}.commit())
            }
            return
        }
        PortraitHost.preflight(context,group)
        if(mode=="ui"){ui(host,store,result);return}
        check(mode in listOf("full","gray","view","aes","aesui","native","shape31"))
        val file=File(context.filesDir,"nlink-gpu-fixtures/z24-koch.jpg")
        val pin="11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1"
        check(hash(file)==pin)
        if(mode=="aesui"){
            val initial=recipe.copy(color=recipe.color.copy(aes=AesLook("firered_edit_v1p1",.66f,.72f)))
            ActualAes27.run(host,store,args,result,file,initial)
            check(hash(file)==pin)
            result.putString("verified24",mode)
            return
        }
        val uri=Uri.fromFile(file)
        val io=store.io
        if(mode=="shape31"){
            val plain=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE))
            val localSource=io.editorPreviewSource(uri,file.name,plain){}
            val d=ReshapeJpeg31.bind32(context,localSource,plain){}
            check(d.editorSourceSha==pin)
            result.putString("fileBinding32","ok")
            val shared=File(context.cacheDir,"share").also{it.mkdirs()}
            val sampleFile=File.createTempFile("shape32-", ".jpg",shared)
            try{
                file.copyTo(sampleFile,true)
                val sharedUri=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".fileprovider",sampleFile)
                val other=io.editorPreviewSource(sharedUri,file.name,plain){}
                try{
                    val normal=ReshapeJpeg31.bind32(context,other,plain){}
                    check(normal.editorSourceSha==pin&&normal.bitmap.sameAs(d.bitmap))
                    result.putString("contentBinding32",if(other.editorSourceSha==null)"isolated" else "proxy")
                }finally{other.bitmap.recycle()}
            }finally{sampleFile.delete()}
            val bmp=d.bitmap
            try{
                check(d.sourceWidth==7200 && d.sourceHeight==6000 && d.editorSourceSha==pin){"identity: ${d.sourceWidth}x${d.sourceHeight} ${d.editorSourceSha}"}
                val detected=ReshapeBitmap24.detect(context,bmp)
                check(detected.size==6)
                val a=Reshape24.build(bmp.width,bmp.height,detected,Reshape24.Edit(slim=65,eyes=45,chin=30))
                val off=Reshape24.build(bmp.width,bmp.height,detected,Reshape24.Edit())
                fun render(mesh:Reshape24.Mesh,lines:Int,name:String):Pair<String,IntArray>{
                    val t=System.nanoTime()
                    val output=ReshapeJpeg31.stage(context,d,plain,mesh,lines){}
                    try{
                        result.putLong(name+"Ms",(System.nanoTime()-t)/1000000)
                        val hash=hash(output)
                        result.putString(name+"SHA",hash)
                        val sample=android.graphics.BitmapFactory.decodeFile(output.path,android.graphics.BitmapFactory.Options().apply{inSampleSize=4})
                        try{
                            check(sample.width==1800 && sample.height==1500)
                            return hash to pixels(sample)
                        }finally{sample.recycle()}
                    }finally{check(output.delete())}
                }
                val on=render(a,64,"small31")
                val other=render(a,96,"normal31")
                check(on.first==other.first && on.second.contentEquals(other.second))
                val reference=render(off,96,"identity31")
                val changed=diff(on.second,reference.second)
                check(changed>0 && hash(file)==pin)
                result.putInt("changed31",changed)
                check(runCatching{ReshapeJpeg31.stage(context,d.copy(editorSourceSha="bad"),plain,a){}}
                      .exceptionOrNull()?.message=="原片发生变化，请重新分析")
                var checks=0
                check(runCatching{ReshapeJpeg31.stage(context,d,plain,a){if(++checks==50)throw InterruptedException()}}
                      .exceptionOrNull() is InterruptedException)
                check(context.cacheDir.listFiles()?.none{it.name.startsWith("shape31-")}==true)
                result.putString("verified24",mode)
                return
            }finally{bmp.recycle()}
        }
        val base=if(mode=="gray")requireNotNull(PortraitLayer.combine(group.steps+step("neutral_gray",.55f)))else group
        val r=recipe.copy(color=recipe.color.copy(portrait=base))
        if(mode=="native"){
            val high=group.copy(nativeTexture=true)
            val native=recipe.copy(color=recipe.color.copy(portrait=high))
            val t=System.nanoTime()
            val jpeg=io.renderJpeg(uri,file.name,native,null,{result.putString("warn24",it)},{})
            try {
                result.putLong("nativeMs",(System.nanoTime()-t)/1000000)
                val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeFile(jpeg.absolutePath,o)
                check(o.outWidth==7200&&o.outHeight==6000)
                result.putString("nativeHash",hash(jpeg))
                result.putString("verified24",mode)
            }finally{if(jpeg.canonicalPath!=file.canonicalPath)jpeg.delete()}
            return
        }
        val decoded=io.previewSource(uri,file.name,r)
        if(mode=="aes"){
            try {
                val versions=listOf(.55f,.27f,.55f).map{
                    r.copy(color=r.color.copy(portrait=group.copy(strength=it),aes=AesLook("firered_edit_v1p1",.66f,.72f)))
                }
                val sparse=args.getString("aes25")=="2"
                val enabled=sparse||args.getString("aes25")=="1"
                if(enabled)check(AesPreview25.enabled(context))
                result.putString("aes25Dimensions",""+decoded.bitmap.width+"x"+decoded.bitmap.height)
                val actual=io.PreviewLayers(decoded).use{w->
                    w.trial25=enabled
                    w.sparseTrial25=sparse
                    fun read(tag:String,v:FinishRecipe,drag:Boolean):IntArray {
                        val analyses=AesStudent.analyses.get()
                        val t=System.nanoTime()
                        val image=w.render(v,drag)
                        result.putLong(tag+"Ms",(System.nanoTime()-t)/1000000)
                        result.putLong(tag+"Predictions",AesStudent.analyses.get()-analyses)
                        result.putString(tag+"Path",w.measurement25?.report()?:w.lastRoute)
                        return try{pixels(image)}finally{if(image!==decoded.bitmap)image.recycle()}
                    }
                    val exact=versions.mapIndexed{i,v->read("aes"+i,v,false)}
                    if(enabled) {
                        val steps=listOf(.48f,.38f,.27f)
                        val drafts=steps.mapIndexed { i,x ->
                            val v=versions[0].copy(color=versions[0].color.copy(portrait=group.copy(strength=x)))
                            read("move"+i,v,true).also{
                                check(w.measurement25?.draft==true)
                                if(sparse) check(requireNotNull(w.measurement25).sparseCells>=0)
                                check(result.getLong("move"+i+"Predictions")==0L)
                            }
                        }
                        result.putInt("moveChanged25",diff(drafts.first(),drafts.last()))
                        check(result.getInt("moveChanged25")>0)
                        result.putInt("draftVsFinal25",diff(drafts.last(),exact[1]))
                        if(sparse){
                            val old=com.nikonlink.portrait.pixelmaster.PixelMasterEngine.previewStackDisabled30
                            try{
                                com.nikonlink.portrait.pixelmaster.PixelMasterEngine.previewStackDisabled30=true
                                var different=0
                                for((i,x) in steps.withIndex()){
                                    val v=versions[0].copy(color=versions[0].color.copy(portrait=group.copy(strength=x)))
                                    different+=diff(drafts[i],read("reference30"+i,v,true))
                                    check(w.measurement25?.draft==true)
                                }
                                result.putInt("stack30Diff",different)
                                check(different==0)
                            }finally{
                                com.nikonlink.portrait.pixelmaster.PixelMasterEngine.previewStackDisabled30=old
                            }
                        }
                        // Deliberately choose a key not seen by an earlier exact call.
                        val fresh=versions[0].copy(color=versions[0].color.copy(portrait=group.copy(strength=.31f)))
                        read("moveFresh",fresh,true)
                        check(w.measurement25?.draft==true)
                        val terminal=read("releaseFresh",fresh,false)
                        check(w.measurement25?.draft==false)
                        val baseline=io.preview(decoded,fresh)
                        try{
                            result.putInt("diffFresh25",diff(terminal,pixels(baseline)))
                            check(result.getInt("diffFresh25")==0)
                        }finally{if(baseline!==decoded.bitmap)baseline.recycle()}
                        val back=read("releaseOld",versions[1],false)
                        check(back.contentEquals(exact[1]))
                        // A different look cannot reuse this anchor across an effect change.
                        val switched=versions[1].copy(color=versions[1].color.copy(
                            aes=AesLook("firered_edit_v1p1",.50f,.72f)))
                        read("switch",switched,true)
                        check(w.measurement25?.draft==false)
                    }
                    exact
                }
                val altered=diff(actual[0],actual[1])
                check(altered>0&&actual[0].contentEquals(actual[2]))
                result.putInt("aesEdited24",altered)
                // Independent session and unshared output. No borrowed model or draft references.
                for(i in 0..1){
                    val independent=io.preview(decoded,versions[i])
                    try{
                        val delta=diff(actual[i],pixels(independent))
                        result.putInt("diff"+i,delta)
                        check(delta==0){"Independent preview differs by "+delta+" pixels"}
                    }finally{if(independent!==decoded.bitmap)independent.recycle()}
                }
                check(hash(file)==pin)
                result.putString("verified24",mode)
            }finally{decoded.bitmap.recycle()}
            return
        }
        try{
            var verification25:Pair<PortraitLayer,IntArray>?=null
            io.PreviewLayers(decoded).use{worker->
                fun sample(layer:PortraitLayer?,label:String):IntArray {
                    val t=System.nanoTime()
                    val b=worker.render(r.copy(color=r.color.copy(portrait=layer)),false)
                    result.putLong(label+"Ms",(System.nanoTime()-t)/1000000)
                    return pixels(b)
                }
                val zero=sample(null,"neutral")
                val full=sample(base,"full")
                val face=requireNotNull(worker.portraitInfo)
                result.putInt("faces24",face.second.size)
                result.putInt("edited24",diff(full,zero))
                check(face.first==pin && face.second.isNotEmpty() && !full.contentEquals(zero))
                for(s in base.steps){
                    val v=requireNotNull(PortraitLayer.combine(base.steps+s.copy(strength=.001f)))
                    val delta=diff(sample(v,s.algorithm),full)
                    result.putInt(s.algorithm+"Changed",delta)
                    check(delta>0){"No independent response "+s.algorithm}
                }
                check(sample(base,"undo").contentEquals(full))
                val picked=two.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=pin,selected=listOf(face.second.first().id))
                val custom=requireNotNull(PortraitLayer.combine(base.steps+picked))
                check(custom.forAuto()==base && custom.forOtherPhoto()?.steps?.size==2)
                check(diff(sample(custom,"selected"),zero)>0)
                if(mode=="full"){
                    // Require a genuinely new target even when first() happens to be MAIN.
                    val main=face.second.maxBy{it.bounds.width.toLong()*it.bounds.height}
                    val other=face.second.first{it.id!=main.id&&it.id !in picked.selected}
                    result.putInt("main25",main.id)
                    result.putInt("other25",other.id)
                    val next=requireNotNull(PortraitLayer.combine(base.steps+picked.copy(selected=listOf(other.id))))
                    val pixels25=sample(next,"newFace25")
                    val change=diff(full,pixels25)
                    result.putInt("changedFace25",change)
                    check(change>0&&worker.portraitInfo==face)
                    check(sample(base,"returnMain25").contentEquals(full))
                    check(sample(next,"returnOther25").contentEquals(pixels25))
                    val fewer=requireNotNull(PortraitLayer.combine(next.steps.dropLast(1)))
                    check(diff(sample(fewer,"dropBlemish25"),pixels25)>0)
                    check(sample(next,"addBlemish25").contentEquals(pixels25))
                    check(sample(fewer,"removeAgain27").contentEquals(sample(fewer,"unchanged27")))
                    check(sample(next,"restoreAgain27").contentEquals(pixels25))
                    check(worker.portraitInfo==face)
                    verification25=next to pixels25
                }
                check(sample(null,"off").contentEquals(zero))
            }
            verification25?.let{(layer,expected)->
                io.PreviewLayers(decoded).use{cold->
                    val before=System.nanoTime()
                    val b=cold.render(r.copy(color=r.color.copy(portrait=layer)),false)
                    result.putLong("coldFace25Ms",(System.nanoTime()-before)/1_000_000L)
                    val n=diff(expected,pixels(b))
                    result.putInt("diffColdFace25",n)
                    check(n==0){"Changed target differs from new worker by "+n+" pixels"}
                }
            }
        }finally{decoded.bitmap.recycle()}
        if(mode=="full"){
            fun export(label:String,parameter:FinishRecipe):String {
                val t=System.nanoTime()
                val out=io.renderJpeg(uri,file.name,parameter,null,{result.putString(label+"Warn",it)},{})
                try {
                    result.putLong(label+"Ms",(System.nanoTime()-t)/1000000)
                    val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeFile(out.absolutePath,o)
                    check(o.outWidth==7200&&o.outHeight==6000)
                    result.putString(label+"Dim",""+o.outWidth+"x"+o.outHeight)
                    return hash(out).also{result.putString(label+"Hash",it)}
                }finally{if(out.canonicalPath!=file.canonicalPath)out.delete()}
            }
            check(export("manual",loaded)==export("autoRecipe",auto))
        }
        check(hash(file)==pin)
        result.putString("verified24",mode)
    }

    private fun ui(host:Instrumentation,store:FinishStore,out:Bundle){
        var panel:PrivateMonitorDisplay?=null
        lateinit var view:ComposeView
        var history by mutableStateOf(RecipeHistory(FinishRecipe()))
        fun main(block:()->Unit){
            var failure:Throwable?=null
            host.runOnMainSync {try{block()}catch(e:Throwable){failure=e}}
            failure?.let{throw it}
        }
        fun tap(x:Int,y:Int){
            main{
                val tick=SystemClock.uptimeMillis()
                for(a in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                    val ev=MotionEvent.obtain(tick,tick+a*22L,a,x*2f,y*2f,0)
                    try{view.dispatchTouchEvent(ev)}finally{ev.recycle()}
                }
            }
        }
        fun waitFor(ids:List<String>){
            repeat(100){
                Thread.sleep(50)
                if(history.current.color.portrait?.steps.orEmpty().map{it.algorithm}==ids){Thread.sleep(140);return}
            }
            error("Expected "+ids+" got "+history.current.color.portrait?.steps?.map{it.algorithm})
        }
        try{
            main {
                val m=PrivateMonitorDisplay(host.targetContext){_,_->}
                panel=m
                view=ComposeView(m.presenter.context)
                val owner=object:androidx.activity.result.ActivityResultRegistryOwner {
                    override val activityResultRegistry=object:androidx.activity.result.ActivityResultRegistry(){
                        override fun <I,O> onLaunch(requestCode:Int,contract:androidx.activity.result.contract.ActivityResultContract<I,O>,
                            input:I,options:androidx.core.app.ActivityOptionsCompat?)=error("No external picker on private display")
                    }
                }
                view.setContent{
                  CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner){
                    NLinkTheme(darkTheme=true){
                        Column(Modifier.fillMaxSize()){
                            PortraitControls("z24",store,history.current,null,null,
                                {p->history=history.edit(history.current.copy(color=history.current.color.copy(portrait=p)),SystemClock.uptimeMillis())},{})
                        }
                    }
                }
                }
                m.show(view)
            }
            Thread.sleep(1300)
            tap(30,71);waitFor(listOf("textured"))
            tap(25,120);waitFor(listOf("textured","face_skin_unify"))
            tap(139,120);waitFor(listOf("textured","face_skin_unify","blemish_multihead"))
            tap(210,71);waitFor(listOf("neutral_gray","face_skin_unify","blemish_multihead"))
            tap(350,166);waitFor(listOf("face_skin_unify","blemish_multihead"))
            main{history=history.undo()}
            waitFor(listOf("neutral_gray","face_skin_unify","blemish_multihead"))
            tap(350,25);waitFor(emptyList())
            out.putString("controls24","add3-swap-remove-undo-clear")
        }finally{main{panel?.close()}}
    }
}
