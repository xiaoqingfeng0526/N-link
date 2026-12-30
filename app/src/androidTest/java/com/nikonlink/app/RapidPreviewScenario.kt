package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil

class RapidPreviewScenario:Instrumentation(){
    private var args=Bundle()
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);args=arguments?:Bundle();start()}
    private fun await(why:String,ms:Long=9000,block:()->Boolean):Long{
        val t=SystemClock.elapsedRealtime();while(SystemClock.elapsedRealtime()-t<ms){
            dismissPermission();if(block())return SystemClock.elapsedRealtime()-t
            Thread.sleep(17)
        }
        error(why)
    }
    private var permissionDone=false
    private fun dismissPermission(){
        if(permissionDone)return
        val root=runCatching{uiAutomation.rootInActiveWindow}.getOrNull()?:return
        if(!root.packageName.toString().contains("permissioncontroller"))return
        val prefix="com.android.permissioncontroller:id/"
        for(id in arrayOf("permission_deny_button","permission_deny_and_dont_ask_again_button")){
            val candidate=root.findAccessibilityNodeInfosByViewId(prefix+id).firstOrNull()?:continue
            if(candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
        }
    }

    private fun input(name:String,fixtureFolder:String?=null):Uri {
        val sample=File(targetContext.filesDir,"rapid-fixtures/"+name)
        check(sample.exists()){name}
        val raw=name.endsWith(".NEF",true)
        val v=ContentValues().apply{
            put(MediaStore.Images.Media.DISPLAY_NAME,"rapid-"+System.nanoTime()+"-"+name)
            put(MediaStore.Images.Media.MIME_TYPE,if(raw)"image/x-nikon-nef" else if(name.endsWith(".png"))"image/png" else "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH,fixtureFolder?:"Pictures/NlinkRapidLab")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val resolver=targetContext.contentResolver
        val uri=checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v))
        resolver.openOutputStream(uri)?.use{out->sample.inputStream().use{it.copyTo(out)}} ?: error("output unavailable")
        v.clear();v.put(MediaStore.Images.Media.IS_PENDING,0);resolver.update(uri,v,null,null)
        return uri
    }
    private fun digest(p:Bitmap):String{
        val result=MessageDigest.getInstance("SHA-256")
        val row=IntArray(p.width)
        val bytes=java.nio.ByteBuffer.allocate(row.size*4)
        for(y in 0 until p.height){
            p.getPixels(row,0,p.width,0,y,p.width,1)
            bytes.rewind();bytes.asIntBuffer().put(row);result.update(bytes.array())
        }
        return result.digest().joinToString(""){"%02x".format(it)}
    }
    private fun build(kind:String,at:Float,recipe:FinishRecipe):FinishRecipe {
        val c=recipe.color
        return when(kind){
            "ev"->recipe.copy(color=c.copy(adjust=c.adjust.copy(basic=c.adjust.basic.copy(exposure=at))))
            "wb"->recipe.copy(color=c.copy(adjust=c.adjust.copy(basic=c.adjust.basic.copy(temperature=35f*at,tint=15f*at))))
            "clarity"->recipe.copy(color=c.copy(detail=c.detail.copy(clarity=68f*at)))
            "texture"->recipe.copy(color=c.copy(detail=DevelopDetail(texture=68f*at)))
            "sharp","sharpen"->recipe.copy(color=c.copy(detail=DevelopDetail(sharpness=78f*kotlin.math.abs(at))))
            "cropMix"->recipe.copy(photoCrop=PhotoCrop(.13f,.07f,.9f,.81f,1,0f,true,false),
                photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,exposure=.18f,clarity=21f))),
                color=c.copy(source=ColorSource.CUBE,cubePath=java.io.File(targetContext.filesDir,"live-preview-nonidentity.cube").absolutePath,
                    develop=c.develop.with(MixerColor.BLUE,DevelopHsl(hue=15f,chroma=22f)).copy(
                        curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),CurvePoint(.5f,.52f),CurvePoint(1f,1f))),
                        grading=DevelopGrading(midtones=DevelopWheel(189f,20f))),
                    adjust=c.adjust.copy(basic=BasicAdjust(exposure=at,temperature=18f,tint=-6f)),
                    detail=DevelopDetail(clarity=24f,texture=11f,sharpness=19f)))
            "local-spatial"->recipe.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,
                exposure=.24f,clarity=65f*at,texture=19f,sharpness=23f))))
            "brush"->recipe.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.BRUSH,
                exposure=at,strokes=listOf(LocalStroke(listOf(LocalPoint(.22f,.21f),LocalPoint(.62f,.73f)),.092f))))))
            "guide"->recipe.copy(color=c.copy(adjust=c.adjust.copy(basic=c.adjust.basic.copy(highlights=at*49f,shadows=at*-21f))))
            "curve"->recipe.copy(color=c.copy(develop=c.develop.copy(curves=DevelopCurves(master=listOf(
                CurvePoint(0f,0f),CurvePoint(.28f,.28f+at*.17f),CurvePoint(.72f,.72f+at*.17f),CurvePoint(1f,1f))))))
            "grade"->recipe.copy(color=c.copy(develop=c.develop.copy(grading=DevelopGrading(
                midtones=DevelopWheel(180f+90*at,34f+20*at)))))
            "lut"->recipe.copy(color=c.copy(adjust=c.adjust.copy(basic=c.adjust.basic.copy(exposure=at))))
            "local"->recipe.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,exposure=at))))
            else->recipe.copy(color=c.copy(develop=c.develop.with(MixerColor.BLUE,DevelopHsl(hue=38f*at,chroma=55f*at))))
        }
    }
    private fun <T> inst(name:String,type:Class<T>):T{
        val comp=(targetContext.applicationContext as dagger.hilt.internal.GeneratedComponentManager<*>).generatedComponent()
        val f=comp.javaClass.getDeclaredField(name).apply{isAccessible=true}
        return type.cast((f.get(comp) as javax.inject.Provider<*>).get())!!
    }
    private fun photoLook():ColorLayer {
        val lut=File(targetContext.filesDir,"rapid-fixtures/slay-04-film.cube")
        require(lut.isFile){"Missing actual photography LUT fixture"}
        return ColorLayer(source=ColorSource.CUBE,cubePath=lut.absolutePath,cubeSha256=FinishJson.sha256(lut.readBytes()),
            adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
            develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)))
    }
    private fun portraitProof(b:Bundle) {
        val io=FinishIo(targetContext)
        val file=args.getString("fixture")?:"portrait-collins.png"
        val u=input(file)
        val neutral=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val a=PortraitHost.algorithms.single{it.id==(args.getString("algorithm")?:"textured")}
        val chosen=PortraitLayer(a.id,a.revision,a.modelPackSha256,args.getString("strength")?.toFloatOrNull()?:1f,
            target=if(args.getString("target")=="main")com.nikonlink.portrait.api.Target.MAIN_FACE else com.nikonlink.portrait.api.Target.ALL_RELIABLE,
            nativeTexture=args.getString("nativePortrait")=="1")
        val spec=neutral.copy(color=neutral.color.copy(portrait=chosen))
        val entry=args.getString("entry")
        if(entry=="p4-portrait-ui-ready"){
            b.putString("sourceUri",u.toString())
            return
        }
        val d=io.previewSource(u,file,spec)
        if(entry=="p4-portrait-missing"){
            try {
                io.preview(d,spec).takeIf{it!==d.bitmap}?.recycle()
                error("Portrait model required, not silently bypassed")
            }catch(e:PortraitHost.Unavailable){check(e.outcome.name==args.getString("outcome","MODEL_MISSING"));b.putString("outcome",e.outcome.name)}
            finally{d.bitmap.recycle()}
            return
        }
        val job=io.PreviewLayers(d,true)
        try {
            val rendered=job.render(spec,false)
            val f=File(targetContext.filesDir,"p4-portrait-preview.png")
            try{
                b.putString("previewActualSHA",digest(rendered))
                f.outputStream().use{check(rendered.compress(Bitmap.CompressFormat.PNG,100,it))}
            }finally{if(rendered!==d.bitmap)rendered.recycle()}
            b.putString("preview","inputSHA="+digest(d.bitmap)+" faces="+(job.portraitInfo?.second?.size?:0)+" status="+job.portraitStatus)
        }finally{job.close();d.bitmap.recycle()}
        if(args.getString("previewOnly")=="1")return
        val src=PortraitHost.digest(targetContext,u){}
        val off=io.publish(u,file,neutral,null,{},{})
        val rows=args.getString("portraitRows")?.toIntOrNull()?:96
        val tap=MessageDigest.getInstance("SHA-256")
        val bytes=ByteArray(8*1024*1024)
        val trace=ExportPerf.Trace("F",bandRows=rows,scanline={pixels,w,n->
            var z=0;for(i in 0 until w*n){val v=pixels[i];bytes[z++]=(v ushr 16).toByte();bytes[z++]=(v ushr 8).toByte();bytes[z++]=v.toByte()}
            tap.update(bytes,0,z)
        })
        val on=ExportPerf.record(trace) {io.publish(u,file,spec,null,{b.putString("warning",it)},{})}
        b.putString("portraitPublishTrace",trace.describe())
        b.putString("portraitPreencode",tap.digest().joinToString(""){"%02x".format(it)})
        check(PortraitHost.digest(targetContext,u){}==src)
        b.putString("sourceUri",u.toString());b.putString("offUri",off.toString());b.putString("onUri",on.toString())
        b.putString("digests","src="+src+" off="+PortraitHost.digest(targetContext,off){}+" on="+PortraitHost.digest(targetContext,on){})
    }
    private fun p4ColorAndHdr(b:Bundle,entry:String){
        val io=FinishIo(targetContext)
        val fixture=args.getString("fixture")?:"z7ii-4213.NEF"
        val u=input(fixture)
        val digest=PortraitHost.digest(targetContext,u){}

        check(android.os.Build.VERSION.SDK_INT>=34)
        val p=entry=="p4-portrait-hdr-ab"
        val strength=args.getString("strength")?.toFloatOrNull()?:1f
        val a=PortraitHost.algorithms.single{it.id=="textured"}
        val layer=PortraitLayer(a.id,a.revision,a.modelPackSha256,strength)
        val export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94,ultraHdr=true,hdrHighlights=16f)
        val ev=args.getString("p4hdrExposure")?.toFloatOrNull()?:if(p)2.20f else 2.85f
        val look=photoLook()
        // At the original A1 .18 EV, the measured scene lacks HDR headroom. The HDR-only
        // control matches P3's actual extended-scene exposure rather than forcing gain metadata.
        val color=if(p)ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=ev)),portrait=layer)
            else look.copy(adjust=look.adjust.copy(basic=look.adjust.basic.copy(exposure=ev)),
                develop=look.develop.copy(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),
                    CurvePoint(.26f,.24f),CurvePoint(.65f,.71f),CurvePoint(1f,1f)))))
        b.putString("p4HdrExposure",ev.toString())
        val recipe=FinishRecipe(color=color,export=export)
        val pair=if(p)recipe.copy(color=color.copy(portrait=null))else recipe.copy(color=color.copy(adjust=color.adjust.copy(
            basic=color.adjust.basic.copy(highlights=0f,shadows=0f))))
        if(p)check(HdrEditor.reason(recipe)!=null){"Experimental combination must remain disabled by default"}
        val off=io.publish(u,fixture,pair,null,{},{})
        HdrEditor.p4ExperimentalPortrait=p
        val on=try{io.publish(u,fixture,recipe,null,{b.putString("warning",it)},{})}
            finally{HdrEditor.p4ExperimentalPortrait=false}
        val record=if(p) {
            val d=io.previewSource(u,fixture,recipe)
            try{
                io.portraitSession(u,fixture,recipe,d.sourceWidth,d.sourceHeight,d.originalOrientation,{},{})?.use {
                    it.faces.joinToString(";"){q->q.bounds.toString()}
                }
            }finally{d.bitmap.recycle()}
        } else null
        check(PortraitHost.digest(targetContext,u){}==digest)
        b.putString("sourceUri",u.toString());b.putString("offUri",off.toString());b.putString("onUri",on.toString())
        b.putString("fixed","original="+digest+" experimentalPortrait="+p+" faces="+record+" camera=real-NEF")
    }
    private fun portraitModelLifecycle(b:Bundle,entry:String) {
        val store=inst("finishStoreProvider",FinishStore::class.java)
        val resolver=targetContext.contentResolver
        val marker=File(targetContext.filesDir,"p4-ordinary-model-lifecycle.txt")
        val algo=PortraitHost.algorithms.single{it.id=="textured"}
        val layer=PortraitLayer(algo.id,algo.revision,algo.modelPackSha256,1f,com.nikonlink.portrait.api.Target.MAIN_FACE)
        val pid=android.os.Process.myPid()
        fun published():Int=resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,arrayOf("_id"),
            "relative_path LIKE ? AND is_pending=0",arrayOf("%NLinkStudio%"),null)!!.use{it.count}
        when(entry){
            "p4-model-ordinary-hold"->{
                val status=runCatching{PortraitHost.preflight(targetContext,layer)}.exceptionOrNull()
                check(status is PortraitHost.Unavailable&&status.outcome==com.nikonlink.portrait.api.Outcome.MODEL_MISSING)
                val u=input("Glover.jpg")
                val original=PortraitHost.digest(targetContext,u){}
                val n=published()
                val r=FinishRecipe(color=ColorLayer(portrait=layer),export=ExportLayer(sizeMode=SizeMode.SOURCE))
                val ticket=store.studio.enqueue(u.toString(),"Glover.jpg",r,true).ticket
                store.resumeJobs()
                await("missing portrait model did not hold the real job",21000){store.studio.job(ticket)?.state=="failed"}
                val failed=checkNotNull(store.studio.job(ticket))
                check(failed.destination.isBlank()&&published()==n&&failed.failure.contains("required models missing"))
                marker.writeText(listOf(ticket,u.toString(),original,pid.toString()).joinToString("\n"))
                b.putString("modelLifecycle","cold hold ticket="+ticket+" only required model missing; zero publication pid="+pid)
            }
            "p4-model-ordinary-retry"->{
                val saved=marker.readLines();val ticket=saved[0];val u=Uri.parse(saved[1])
                check(saved[3].toInt()!=pid)
                PortraitHost.preflight(targetContext,layer)
                val n=published()
                store.retryJob(ticket)
                await("valid normally installed portrait model did not resume the same ticket",95000){store.studio.job(ticket)?.state=="done"}
                val done=checkNotNull(store.studio.job(ticket));check(published()==n+1&&done.failure.isBlank()&&done.destination.isNotBlank())
                check(PortraitHost.digest(targetContext,u){}==saved[2])
                store.retryJob(ticket)
                Thread.sleep(500)
                check(published()==n+1)
                marker.appendText("\n"+done.destination+"\n"+pid)
                b.putString("modelLifecycle","cold different pid="+pid+" original="+saved[2]+" ticket="+ticket+" exactly one result; duplicate retry ignored")
                b.putString("onUri",done.destination)
            }
            "p4-model-ordinary-cold-missing"->{
                val saved=marker.readLines();check(saved.size>=6&&saved[5].toInt()!=pid)
                val status=runCatching{PortraitHost.preflight(targetContext,layer)}.exceptionOrNull()
                check(status is PortraitHost.Unavailable&&status.outcome==com.nikonlink.portrait.api.Outcome.MODEL_MISSING)
                val final=checkNotNull(store.studio.job(saved[0]));check(final.state=="done"&&final.destination==saved[4])
                check(PortraitHost.digest(targetContext,Uri.parse(saved[1])){}==saved[2])
                check(resolver.openInputStream(Uri.parse(saved[4]))!!.use{it.read()}>=0)
                b.putString("modelLifecycle","verified absent after ordinary UI deletion and cold process="+pid+
                    "; prior exact ticket, source and published JPEG retained")
            }
            else->error("Unexpected lifecycle entry")
        }
    }
    private fun proof(b:Bundle){
        com.nikonlink.portrait.pixelmaster.PixelMasterEngine.previewReferenceCopyDisabled=args.getString("p4PreviewClassic")=="1"
        com.nikonlink.portrait.pixelmaster.PixelMasterEngine.previewFieldMemoDisabled=args.getString("p4NoPreviewField")=="1"
        val p4entry=args.getString("entry")
        if(p4entry?.startsWith("p4-model-ordinary-")==true){portraitModelLifecycle(b,p4entry);return}
        if(p4entry in setOf("p4-raw-hdr","p4-portrait-hdr-ab")){p4ColorAndHdr(b,requireNotNull(p4entry));return}
        if(args.getString("entry")?.startsWith("p4-portrait")==true){portraitProof(b);return}
        val io=FinishIo(targetContext)
        val first by lazy { input("r2-24-exif1.jpg") }; val second by lazy { input("r2-45-exif8.jpg") }
        val entry=args.getString("entry")
        if(entry=="p4-guided-reference"){
            // An independently rendered whole public proxy with high-contrast edges.
            val bmp=checkNotNull(android.graphics.BitmapFactory.decodeFile(
                File(targetContext.filesDir,"rapid-fixtures/r2-24-exif1.jpg").absolutePath,
                android.graphics.BitmapFactory.Options().apply{inSampleSize=4}))
            val c=photoLook()
            val control=GuidedBandTone(c)
            val full=ColorPipeline.base(bmp,c)
            val expected=digest(full);var maxDifference=0
            try {
                for(rows in intArrayOf(47,96,128)){
                    val guide=control.prepare(bmp.width,bmp.height,rows,{}){t,q->Bitmap.createBitmap(bmp,0,t,bmp.width,q-t)}
                    val entire=Bitmap.createBitmap(bmp.width,bmp.height,Bitmap.Config.ARGB_8888)
                    try{
                        for(top in 0 until bmp.height step rows) {
                            val h=minOf(rows,bmp.height-top)
                            val band=Bitmap.createBitmap(bmp,0,top,bmp.width,h)
                            val rendered=control.render(band,top,guide,bmp.width,bmp.height)
                            try{
                                val row=IntArray(bmp.width*h)
                                rendered.getPixels(row,0,bmp.width,0,0,bmp.width,h)
                                val old=IntArray(row.size)
                                full.getPixels(old,0,bmp.width,0,top,bmp.width,h)
                                for(i in row.indices)for(i2 in intArrayOf(0,8,16)){
                                    maxDifference=maxOf(maxDifference,kotlin.math.abs((row[i] ushr i2 and 255)-(old[i] ushr i2 and 255)))
                                }
                                entire.setPixels(row,0,bmp.width,0,top,bmp.width,h)
                            }finally{if(rendered!==band)rendered.recycle();band.recycle()}
                        }
                        check(digest(entire)==expected){"Banded output disagrees with the independent whole-frame tone reference"}
                    }finally{entire.recycle()}
                }
                b.putString("stream","P4 WHOLE REFERENCE PASS ${bmp.width}x${bmp.height}, rows=47,96,128, max=$maxDifference sha=$expected")
            }finally{full.recycle();bmp.recycle()}
            return
        }
        if(entry=="p4-raw-source"||entry=="p4-raw-ui-ready"){
            val f=input("z7ii-4213.NEF");val name=io.contextNameForTest(f)
            val resolver=targetContext.contentResolver
            fun hex(d:ByteArray)=d.joinToString(""){"%02x".format(it)}
            fun sha(u:Uri):String=resolver.openInputStream(u)!!.use{
                val dig=MessageDigest.getInstance("SHA-256")
                val row=ByteArray(128*1024)
                while(true){val n=it.read(row);if(n<0)break;dig.update(row,0,n)}
                hex(dig.digest())
            }
            val look=photoLook()
            val b0=look.adjust.basic
            val basic=ColorLayer(adjust=Adjust(basic=BasicAdjust()))
            val which=args.getString("variant")?:"full"
            fun plain(a:BasicAdjust)=basic.copy(adjust=Adjust(basic=a))
            val c=when(which){
                "lut"->look.copy(adjust=Adjust(),develop=DevelopColor())
                "high"->plain(BasicAdjust(highlights=b0.highlights))
                "shadow"->plain(BasicAdjust(shadows=b0.shadows))
                "hi-sh"->plain(BasicAdjust(highlights=b0.highlights,shadows=b0.shadows))
                "hsl"->plain(BasicAdjust(highlights=b0.highlights,shadows=b0.shadows)).copy(develop=look.develop)
                "full-no-high"->look.copy(adjust=Adjust(basic=b0.copy(highlights=0f)))
                "full-no-shadow"->look.copy(adjust=Adjust(basic=b0.copy(shadows=0f)))
                "full-no-hsl"->look.copy(develop=DevelopColor())
                "full-no-lut"->look.copy(source=ColorSource.NONE,cubePath=null,cubeSha256="")
                "full"->look
                else->error("unknown A1 variant")
            }
            val recipe=FinishRecipe(color=c,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            if(entry=="p4-raw-ui-ready"){
                val store=inst("finishStoreProvider",FinishStore::class.java)
                store.studio.save(sourceUri(f.toString()),recipe)
                b.putString("sourceUri",f.toString())
                b.putString("sourceOriginalSha",sha(f))
                b.putString("stream","P4 manual ordinary UI fixture seeded in Gallery journal")
                return
            }
            val rows=args.getString("rows")?.toIntOrNull()?:96
            val scan=MessageDigest.getInstance("SHA-256")
            val rawDump=if(args.getString("dump")=="1")File(targetContext.filesDir,"p4-a1-$which-$rows.rgb").outputStream().buffered()else null
            val scanBuffer=ByteArray(8288*rows*3)
            var seen=0L
            val trace=ExportPerf.Trace("F",disableP4MixerMemo=args.getString("p4memo")=="0",scanline={values,w,h->
                check(w==8288&&3*w*h<=scanBuffer.size)
                var o=0
                for(i in 0 until w*h){
                    val x=values[i]
                    scanBuffer[o++]=(x ushr 16).toByte();scanBuffer[o++]=(x ushr 8).toByte();scanBuffer[o++]=x.toByte()
                }
                scan.update(scanBuffer,0,o);rawDump?.write(scanBuffer,0,o);seen+=w.toLong()*h
            },bandRows=rows)
            val input=sha(f);val warn=mutableListOf<String>()
            val started=System.nanoTime()
            b.putString("recipe",FinishJson.toJson(recipe).toString())
            val u=try{ExportPerf.record(trace){io.publish(f,name,recipe,null,{warn.add(it)},{})}}finally{rawDump?.close()}
            val width=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            resolver.openInputStream(u)!!.use{android.graphics.BitmapFactory.decodeStream(it,null,width)}
            check(width.outWidth==8288&&width.outHeight==5520){"RAW output ${width.outWidth}x${width.outHeight} $warn"}
            check(warn.isEmpty()&&seen==8288L*5520&&sha(f)==input)
            val exif=resolver.openInputStream(u)!!.use{androidx.exifinterface.media.ExifInterface(it)}
            check(exif.getAttribute("Model")!=null&&exif.getAttribute("LensModel")!=null&&exif.getAttribute("GPSLatitude")==null)
            val output=sha(u);val pre=hex(scan.digest())
            b.putString("uri",u.toString())
            b.putString("stream","P4 RAW SOURCE PASS case=$which rows=$rows ${width.outWidth}x${width.outHeight} preencode=$pre JPEG=$output original=$input warnings=$warn elapsedMs=${(System.nanoTime()-started)/1e6} pssKiB=${android.os.Debug.getPss()} exif=${exif.getAttribute("Model")}|${exif.getAttribute("LensModel")}")
            b.putString("perf",trace.describe())
            return
        }
        if(entry=="p3-source-hdr"){
            val raw=args.getString("case")!="jpeg"
            val f=input(if(raw)"z7ii-4213.NEF" else "seine-gainmap.jpg")
            val name=io.contextNameForTest(f)
            fun bytes(u:Uri)=targetContext.contentResolver.openInputStream(u)!!.use {it.readBytes()}
            val original=FinishJson.sha256(bytes(f))
            val look=photoLook()
            val color=look.copy(adjust=Adjust(basic=BasicAdjust(exposure=if(raw)2.85f else .56f,temperature=17f,tint=-11f)),
                develop=look.develop.copy(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),
                    CurvePoint(.26f,.24f),CurvePoint(.65f,.71f),CurvePoint(1f,1f)))))
            val r=FinishRecipe(color=color,photoLocal=PhotoLocal(masks=listOf(
                LocalMask(LocalMaskKind.RADIAL,start=LocalPoint(.42f,.35f),end=LocalPoint(.65f,.52f),exposure=.22f,temperature=8f,opacity=63f))),
                export=ExportLayer(sizeMode=SizeMode.SOURCE,ultraHdr=true,jpegQuality=94,hdrHighlights=16f))
            val start=System.nanoTime()
            val u=io.publish(f,name,r,null,{},{});val wallMs=(System.nanoTime()-start)/1e6
            val file=File(targetContext.filesDir,if(raw)"p3-hdr-full-nef.jpg"else "p3-hdr-source-jpeg.jpg")
            file.writeBytes(bytes(u))
            val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            android.graphics.BitmapFactory.decodeFile(file.absolutePath,bounds)
            if(raw)check(bounds.outWidth==8288&&bounds.outHeight==5520)
            val opt=android.graphics.BitmapFactory.Options().apply{inSampleSize=if(raw)8 else 1}
            val decoded=checkNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath,opt))
            try{
                val meta=checkNotNull(UltraHdrCodec.inspect(decoded))
                b.putString("hdr","${bounds.outWidth}x${bounds.outHeight}, map=${meta.mapW}x${meta.mapH}, max=${meta.max.contentToString()}, ratio=${meta.ratio}, ms=$wallMs, uri=$u")
                check(meta.ratio>1f)
            }finally{decoded.recycle()}
            val bad=r.copy(color=color.copy(detail=DevelopDetail(clarity=15f)))
            val rejected=runCatching{io.publish(f,name,bad,null,{},{})}.exceptionOrNull()
            check(rejected?.message?.contains("清晰度")==true)
            check(FinishJson.sha256(bytes(f))==original)
            b.putString("stream","P3 ORIGINAL COMPLEX HDR PASS originalSHA=$original file=${file.name} rejected=${rejected?.message}")
            return
        }
        if(entry=="p3-semantic"){
            val mode=if(args.getString("kind")=="sky")LocalSemanticSelection.Mode.SKY else LocalSemanticSelection.Mode.PERSON
            val name=checkNotNull(args.getString("photo"))
            val file=File(targetContext.filesDir,"rapid-fixtures/"+name)
            fun load()=checkNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath))
            val info=ArrayList<String>()
            for(legacy in listOf(true,false)){
                val a=kotlinx.coroutines.runBlocking{LocalSemanticSelection.detectOwned(targetContext,mode,load(),legacy=legacy)}
                val r=a.raster
                if(r!=null)File(targetContext.filesDir,"p3-mask-${mode.id}-$name-$legacy.u8").writeBytes(r.decode())
                info+="legacy=$legacy raster=${r?.w}x${r?.h} peak=${a.confidence} fraction=${a.fraction} timing=${a.timing}"
                if(args.getString("negative")=="1")check(r==null){"Mask false positive: "+info}
            }
            b.putString("stream","P3 SEMANTIC PRODUCTION ONNX $name ${mode.id} "+info.joinToString("; "))
            return
        }
        if(entry=="p3-auto-model"||entry=="p3-auto-model-retry"){
            val store=inst("finishStoreProvider",FinishStore::class.java)
            val resolver=targetContext.contentResolver
            val mark=File(targetContext.filesDir,"p3-model-auto-ticket")
            fun outputCount()=resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,arrayOf("_id"),
                "relative_path LIKE ? AND is_pending=0",arrayOf("%NLinkStudio%"),null)!!.use{it.count}
            val before=outputCount()
            val photo:Uri;val ticket:String
            if(entry=="p3-auto-model") {
                photo=input("p3-collins.jpg")
                val name=io.contextNameForTest(photo)
                val r=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL),
                    automaticMasks=listOf(AutoMaskCommand.from(LocalMask(LocalMaskKind.PERSON,exposure=.9f))))
                ticket=store.studio.enqueue(photo.toString(),name,r,true).ticket
                val sha=FinishJson.sha256(resolver.openInputStream(photo)!!.use{it.readBytes()})
                mark.writeText(listOf(ticket,photo.toString(),sha).joinToString("\n"))
                store.resumeJobs()
                await("missing model did not fail",15000){store.studio.job(ticket)?.state=="failed"}
                val failed=checkNotNull(store.studio.job(ticket))
                check(failed.destination.isBlank()&&outputCount()==before&&"AI 模型管理" in failed.failure)
                b.putString("stream","P3 AUTO BLOCKED MISSING MODEL ${failed.failure}; ticket=$ticket; newPublicFiles=0")
            }else {
                val saved=mark.readLines();ticket=saved[0];photo=Uri.parse(saved[1])
                check(MaskModels.state(targetContext,MaskModel.PERSON,true)==ModelState.INSTALLED)
                store.retryJob(ticket)
                await("installed model retry did not publish",50000){store.studio.job(ticket)?.state=="done"}
                val after=checkNotNull(store.studio.job(ticket));check(after.failure.isBlank()&&outputCount()==before+1)
                val original=FinishJson.sha256(resolver.openInputStream(photo)!!.use{it.readBytes()})
                check(original==saved[2])
                val bmp=checkNotNull(android.graphics.BitmapFactory.decodeStream(resolver.openInputStream(Uri.parse(after.destination))!!))
                val width=bmp.width;val height=bmp.height;bmp.recycle()
                b.putString("stream","P3 AUTO RETRY PUBLISHED ticket=$ticket output=${after.destination} ${width}x$height original=$original newPublicFiles=1")
            }
            return
        }
        if(entry=="mask-persist-create"||entry=="mask-persist-reopen"){
            fun bytes(u:Uri)=targetContext.contentResolver.openInputStream(u)!!.use {it.readBytes()}
            fun sha(u:Uri)=FinishJson.sha256(bytes(u))
            val store=inst("finishStoreProvider",FinishStore::class.java)
            val marker=File(targetContext.filesDir,"p2-model-persistence-probe.txt")
            if(entry=="mask-persist-create"){
                val u=input("p2-public-nasa.jpg");val original=sha(u);val name=io.contextNameForTest(u)
                val decoded=io.previewSource(u,name,FinishRecipe())
                val raster=checkNotNull(kotlinx.coroutines.runBlocking{
                    SubjectSelection.detectOwned(targetContext,decoded.bitmap)
                }){"Public NASA positive had no subject"}
                val count=raster.decode().count{(it.toInt() and 255)>=64}
                check(count in 1 until raster.w*raster.h)
                val r=FinishRecipe(photoLocal=PhotoLocal(masks=listOf(LocalMask(
                    LocalMaskKind.SUBJECT,exposure=.72f,raster=raster,modelTag="u2netp."+SubjectSelection.modelSha))))
                store.studio.save(sourceUri(u.toString()),r)
                val applied=io.publish(u,name,r,null,{error(it)},{})
                val plain=io.publish(u,name,FinishRecipe(),null,{error(it)},{})
                check(sha(applied)!=sha(plain));check(sha(u)==original)
                val before=MaskModels.state(targetContext,MaskModel.SUBJECT,true)
                check(before==ModelState.INSTALLED||before==ModelState.BUILT_IN)
                val rejected=kotlinx.coroutines.runBlocking{
                    runCatching{MaskModels.import(targetContext,MaskModel.SUBJECT,u)}.isFailure
                }
                check(rejected&&MaskModels.state(targetContext,MaskModel.SUBJECT,true)==before)
                check(store.studio.get(u.toString())!!.value().photoLocal.masks.single().raster==raster)
                val afterBad=io.publish(u,name,store.studio.get(u.toString())!!.value(),null,{error(it)},{})
                check(sha(afterBad)==sha(applied))
                kotlinx.coroutines.runBlocking{MaskModels.delete(targetContext,MaskModel.SUBJECT)}
                check(MaskModels.state(targetContext,MaskModel.SUBJECT,true)==ModelState.DISABLED)
                marker.writeText(listOf(u.toString(),name,original,sha(applied),FinishJson.sha256(raster.decode())).joinToString("\n"))
                b.putString("saved-mask","valid NASA raster ${raster.w}x${raster.h} coverage=$count; wrong update kept model and JPEG; disabled after save; sourceSHA=$original renderedSHA="+sha(applied))
            }else{
                val (uri,name,original,expected,maskSha)=marker.readLines()
                val u=Uri.parse(uri)
                check(MaskModels.state(targetContext,MaskModel.SUBJECT,true)==ModelState.DISABLED)
                val r=checkNotNull(store.studio.get(uri)).value()
                check(FinishJson.sha256(r.photoLocal.masks.single().raster!!.decode())==maskSha)
                val frames=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
                RapidPreviewLab.probe={frames.add(it)}
                val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
                try{
                    RapidPreviewLab.eventNs=System.nanoTime()
                    runOnMainSync{host.openEditor(u)}
                    val journalInEditor=runCatching{
                        await("Saved-mask journal did not load in the gallery",12000){
                            RapidPreviewLab.edits?.origin==uri&&RapidPreviewLab.edits?.value()?.photoLocal?.masks?.singleOrNull()?.raster!=null
                        }
                    }.isSuccess
                    val out=io.publish(u,name,r,null,{error(it)},{})
                    check(sha(out)==expected&&sha(u)==original)
                    check(MaskModels.state(targetContext,MaskModel.SUBJECT,true)==ModelState.DISABLED)
                    val painted=frames.count{it.origin==uri}
                    b.putString("saved-mask","cold process persisted NASA raster and no model; JPEG byte-identical URI=$out SHA=$expected rasterSHA=$maskSha editorJournal=$journalInEditor presentedFrames=$painted")
                }finally{
                    RapidPreviewLab.probe=null;runOnMainSync{host.finish()}
                    kotlinx.coroutines.runBlocking{MaskModels.restoreBuiltIn(targetContext)}
                }
            }
            return
        }
        if(entry=="dual-nef-race"){
            val a=input("z7ii-4213.NEF");val other=input("p2-z6ii-4160.NEF")
            val names=listOf(a,other).map{it.toString()}
            val frames=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
            RapidPreviewLab.probe={frames.add(it)};RapidPreviewLab.profiling=true
            val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
            fun firstOf(u:Uri,after:Long)=frames.first{it.origin==u.toString()&&it.nowNs>=after}
            fun waitFor(u:Uri,after:Long){
                await("No latest RAW gallery frame for "+u,14000){frames.any{it.origin==u.toString()&&it.nowNs>=after}}
            }
            fun swap(u:Uri):Long{
                var t=0L
                runOnMainSync {t=System.nanoTime();host.openEditor(u)}
                return t
            }
            fun change(value:Float,mode:RawDevelopMode?=null):Long{
                var t=0L
                runOnMainSync{
                    val e=checkNotNull(RapidPreviewLab.edits)
                    val k=e.value()
                    val changed=build("ev",value,k)
                    val request=if(mode!=null)changed.copy(color=changed.color.copy(rawDevelop=mode))else changed
                    e.drag(false);e.change(request,"dual-nef-real")
                    t=RapidPreviewLab.eventNs
                }
                return t
            }
            try{
                waitFor(a,swap(a))
                change(.91f);Thread.sleep(8)
                val bStart=swap(other);waitFor(other,bStart)
                val bPaint=firstOf(other,bStart)
                change(-.68f);Thread.sleep(8)
                val aStart=swap(a);waitFor(a,aStart)
                val aPaint=firstOf(a,aStart)
                val prevToB=frames.count{it.origin==names[0]&&it.nowNs in bPaint.nowNs until aStart}
                val prevToA=frames.count{it.origin==names[1]&&it.nowNs>=aPaint.nowNs}
                check(prevToB==0&&prevToA==0)
                val aFirstChange=change(.41f,RawDevelopMode.CAMERA_REFERENCE)
                await("same URI did not complete its reference-mode decode",14000){
                    frames.any{it.origin==names[0]&&it.eventNs>=aFirstChange&&it.route=="full"}
                }
                val at=change(.66f,RawDevelopMode.LINEAR)
                Thread.sleep(7)
                val last=change(-.32f,RawDevelopMode.LINEAR)
                await("latest same URI linear decode did not present",14000){
                    frames.any{it.origin==names[0]&&it.eventNs>=last&&it.route=="full"}
                }
                val current=checkNotNull(RapidPreviewLab.edits).value()
                val latestFrame=frames.first{it.origin==names[0]&&it.eventNs>=last&&it.route=="full"}
                Thread.sleep(400)
                check(current.color.rawDevelop==RawDevelopMode.LINEAR&&current.color.adjust.basic.exposure==-.32f)
                check(frames.none{it.nowNs>latestFrame.nowNs&&it.eventNs in at until last})
                check(frames.none{it.nowNs>=aPaint.nowNs&&it.origin!=names[0]})
                b.putString("dual-raw","A->B->A real gallery frames, stale after replacement=$prevToB/$prevToA; same URI CAMERA_REFERENCE->LINEAR re-decode while input in flight, latest exposure=-.32, no obsolete latch after latest. AWidth=${aPaint.width}, BWidth=${bPaint.width}")
                b.putString("trace-dual-raw",RapidPreviewLab.takeProfile())
            }finally{RapidPreviewLab.probe=null;RapidPreviewLab.profiling=false;runOnMainSync{host.finish()}}
            return
        }
        if(args.getString("entry")=="export-equivalence"){
            val name=io.contextNameForTest(first)
            val resolver=targetContext.contentResolver
            val prefs=RapidPreviewLab.prefs(targetContext)
            val prior=prefs.getBoolean(LiveColorPreview.KEY,false)
            fun hash(stream:java.io.InputStream):String {
                val digest=MessageDigest.getInstance("SHA-256")
                val a=ByteArray(127*1024)
                stream.use { src->
                    while(true) { val n=src.read(a);if(n<0)break;if(n>0)digest.update(a,0,n) }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            }
            val before=hash(checkNotNull(resolver.openInputStream(first)))
            val settled=build("ev",.28f,FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE)))
            val hashes=mutableListOf<String>()
            try{
                for(on in listOf(false,true)){
                    prefs.edit().putBoolean(LiveColorPreview.KEY,on).commit()
                    val u=io.publish(first,name,settled,null,{error(it)}, {})
                    val flags=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    resolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it,null,flags) }
                    check(flags.outWidth==6000&&flags.outHeight==4000)
                    hashes+=hash(checkNotNull(resolver.openInputStream(u)))
                    check(before==hash(checkNotNull(resolver.openInputStream(first))))
                }
                check(hashes[0]==hashes[1])
                b.putString("stream","LIVE GPU PREVIEW SWITCH EXPORT EXACT PASS 6000x4000 jpegSHA=${hashes[0]} originalSHA=$before")
                return
            }finally{prefs.edit().putBoolean(LiveColorPreview.KEY,prior).commit()}
        }
        if(args.getString("entry")=="p3-guide-export"){
            val f=input("z7ii-4213.NEF");val n=io.contextNameForTest(f)
            fun sha(u:Uri)=FinishJson.sha256(targetContext.contentResolver.openInputStream(u)!!.use{it.readBytes()})
            val original=sha(f)
            val r=FinishRecipe(color=photoLook(),export=ExportLayer(sizeMode=SizeMode.SOURCE))
            val outputs=ArrayList<String>();val sizes=ArrayList<String>();val notices=ArrayList<String>()
            for(enabled in listOf(false,true)){
                RapidPreviewLab.p3ResidentGuide=enabled
                val u=io.publish(f,n,r,null,{notices.add(it)},{})
                val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                targetContext.contentResolver.openInputStream(u)!!.use{android.graphics.BitmapFactory.decodeStream(it,null,opts)}
                sizes.add("${opts.outWidth}x${opts.outHeight}")
                outputs.add(sha(u))
                b.putString("output-"+enabled,u.toString())
            }
            check(outputs[0]==outputs[1]&&sizes.distinct().size==1&&original==sha(f))
            b.putString("production-complex-export","Actual dimensions=$sizes warnings=$notices; exact export SHA=${outputs[0]} unchanged by preview, NEF SHA=$original")
            RapidPreviewLab.p3ResidentGuide=true
            return
        }
        if(args.getString("entry")=="hdr-raw"){
            check(android.os.Build.VERSION.SDK_INT>=34)
            val f=input("z7ii-4213.NEF")
            val stale=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=-.7f,temperature=-28f))))
            val actual=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=3.8f,temperature=22f,tint=-13f))),
                export=ExportLayer(sizeMode=SizeMode.SOCIAL,ultraHdr=true,hdrHighlights=15f))
            val d=io.previewSource(f,io.contextNameForTest(f),stale)
            val fresh=io.previewSource(f,io.contextNameForTest(f),actual)
            val raw=checkNotNull(d.rawPreview)
            val independent=raw.render(actual.color.adjust.basic)
            val display=io.previewHdr(d,actual)
            val same=io.previewHdr(fresh,actual)
            try{
                check(display.hasGainmap()&&same.hasGainmap())
                check(digest(display)==digest(independent)){"RAW HDR SDR base does not match exact latest controls"}
                check(digest(display)==digest(same)){"RAW HDR base depends on decode-time controls"}
                check(digest(display)!=digest(d.bitmap))
                val u=io.publish(f,io.contextNameForTest(f),actual,null,{error(it)},{})
                val target=targetContext.contentResolver.openInputStream(u)?.use{android.graphics.BitmapFactory.decodeStream(it)}
                val opened=checkNotNull(target)
                try{
                    check(opened.hasGainmap()&&opened.width==display.width&&opened.height==display.height)
                    b.putString("hdr-raw","RAW HDR latest exposure/WB base exact; stale-decode parity; media URI " + u +
                        " " + display.width+"x"+display.height+" previewSHA="+digest(display)+" reopenGainmap=true")
                }finally{opened.recycle()}
            }finally{listOf(display,same,independent,d.bitmap,fresh.bitmap).forEach(Bitmap::recycle)}
            return
        }
        RapidPreviewLab.profiling=args.getString("profile")!=null
        RapidPreviewLab.legacyHdrProfile=args.getString("profile")=="legacy"
        RapidPreviewLab.legacyDecodedKeyProfile=args.getString("keyHash")=="legacy"
        RapidPreviewLab.fenceProfile=args.getString("gpuFence")=="1"
        RapidPreviewLab.p3ResidentGuide=args.getString("p3Guide")!="off"
        val chooser=args.getString("entry")?: "gallery"
        val portraitTouch=args.getString("touch")=="portrait"
        val portraitName=args.getString("portraitFixture")?:"portrait-glover.jpg"
        val mode=args.getString("draft")=="1"
        val gpuMode=args.getString("gpu")=="1"
        val softPace=args.getString("pace")?.toLongOrNull()?.coerceIn(10,45)?:24
        val gp=RapidPreviewLab.prefs(targetContext)
        val priorGpu=gp.getBoolean(LiveColorPreview.KEY,false)
        val hadGpu=gp.contains(LiveColorPreview.KEY)
        gp.edit().putBoolean(LiveColorPreview.KEY,gpuMode).commit()
        val cube=File(targetContext.filesDir,"live-preview-nonidentity.cube").apply {
            writeText("LUT_3D_SIZE 2\n0 .02 .05\n.92 .02 .05\n0 .95 .05\n.92 .95 .05\n0 .02 .84\n.92 .02 .84\n0 .95 .84\n.92 .95 .84\n")
        }
        val f=if(portraitTouch)input(portraitName) else if(args.getString("raw")=="1")input("z7ii-4213.NEF") else first
        val recipe=if(portraitTouch){
            val a=PortraitHost.algorithms.single{it.id=="textured"}
            FinishRecipe(color=ColorLayer(portrait=PortraitLayer(a.id,a.revision,a.modelPackSha256,.6f,
                target=com.nikonlink.portrait.api.Target.MAIN_FACE)))
        }else if(args.getString("p3Combo")=="1")FinishRecipe(color=photoLook())else FinishRecipe()
        val d=io.previewSource(f,io.contextNameForTest(f),recipe)
        if(args.getString("raw")=="1")check(d.rawPreview!=null){"NEF did not use actual LibRaw preview: "+d.warning}
        val old=io.PreviewLayers(d,false);val next=io.PreviewLayers(d,true)
        val compare=(if(args.getString("fastTrace")=="1")emptyList()else listOf("ev","wb","clarity","local","hsl")).map { kind ->
            val x=build(kind,.41f,recipe)
            next.render(x,true).recycle()
            val a=old.render(x,false);val z=next.render(x,false)
            try { check(digest(a)==digest(z)){"Settled preview differs "+kind};kind+":"+digest(a) }
            finally{a.recycle();z.recycle()}
        }
        old.close();next.close();d.bitmap.recycle()
        RapidPreviewLab.prefs(targetContext).edit().putBoolean(RapidPreviewLab.KEY,mode).commit()
        val seen=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        RapidPreviewLab.probe={frame->seen.add(frame)}
        val store=inst("finishStoreProvider",FinishStore::class.java)
        if(chooser=="gallery"&&(portraitTouch||args.getString("p3Combo")=="1"))store.studio.save(sourceUri(f.toString()),recipe)
        if(chooser=="sample"){store.saveSampleUri(f);store.saveDraft(null)}
        val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_TAB,if(chooser=="sample")MainActivity.TAB_PROCESSING else MainActivity.TAB_ALBUM)) as MainActivity
        try{
            if(chooser=="gallery")runOnMainSync{host.openEditor(f)}
            val beforeKib=android.os.Debug.getPss()
            val firstMs=await("No painted "+chooser+" frames"){seen.any{it.kind==chooser&&it.origin==f.toString()}}
            permissionDone=true
            if(portraitTouch||args.getString("p3Combo")=="1"){
                val key=checkNotNull(RapidPreviewLab.edits)
                if(key.value().color!=recipe.color)runOnMainSync { key.change(recipe,"fixture") }
                await("The ordinary editor did not receive the matched fixed recipe"){
                    RapidPreviewLab.edits?.value()?.color==recipe.color
                }
                await("Fixed recipe exact frame did not prime") {
                    seen.any{it.kind==chooser&&it.origin==f.toString()&&it.route=="full"}
                }
                b.putString("initialFixedRecipe","${recipe.color.adjust.basic}|${recipe.color.cubeSha256}|${recipe.color.develop.mixer}")
            }
            if(args.getString("touch")!=null){
                val ui=uiAutomation
                fun all(n:android.view.accessibility.AccessibilityNodeInfo?):Sequence<android.view.accessibility.AccessibilityNodeInfo> = sequence{
                    if(n!=null){yield(n);for(k in 0 until n.childCount)yieldAll(all(n.getChild(k)))}
                }
                fun matching(q:String):Sequence<android.view.accessibility.AccessibilityNodeInfo> {
                    val visible=all(ui.rootInActiveWindow).filter{it.isVisibleToUser}.toList()
                    val exact=visible.filter{it.text?.toString()==q||it.contentDescription?.toString()==q}
                    // Do not match the toolbar's "编辑帮助" when looking for the "编辑" rail.
                    return if(exact.isNotEmpty())exact.asSequence()
                    else if(q in setOf("编辑","亮度","颜色","曝光度滑杆","色温滑杆"))emptySequence()
                    else visible.asSequence().filter{it.text?.toString()?.startsWith(q)==true||
                        it.contentDescription?.toString()?.startsWith(q)==true}
                }
                fun select(q:String):android.graphics.Rect {
                    await("No visible ordinary control: "+q,4500){
                        if(matching(q).any())true else {
                            val visible=all(ui.rootInActiveWindow).mapNotNull{it.text?.toString()?:it.contentDescription?.toString()}.take(24).toList()
                            b.putString("touch-visible-controls",visible.joinToString("|"))
                            false
                        }
                    }
                    return android.graphics.Rect().also{matching(q).first().getBoundsInScreen(it)}
                }
                fun tap(box:android.graphics.Rect) {
                    val time=android.os.SystemClock.uptimeMillis()
                    for(k in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
                        val ev=android.view.MotionEvent.obtain(time,android.os.SystemClock.uptimeMillis(),k,box.exactCenterX(),box.exactCenterY(),0)
                        ev.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                        try{check(ui.injectInputEvent(ev,true))}finally{ev.recycle()}
                        if(k==android.view.MotionEvent.ACTION_DOWN)Thread.sleep(34)
                    }
                    Thread.sleep(230)
                }
                fun click(q:String){
                    val box=select(q)
                    var n:android.view.accessibility.AccessibilityNodeInfo?=matching(q).first()
                    while(n!=null&&!n.isClickable)n=n.parent
                    if(n?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)!=true)tap(box)
                    Thread.sleep(260)
                }
                fun tip(){
                    val ok=listOf("Got it","知道了","确定").firstOrNull{matching(it).any()}
                    if(ok!=null)click(ok)
                }
                tip()
                val control=args.getString("touch")
                val wbControl=control=="wb"
                val hslControl=control=="hsl"
                require(portraitTouch||control in setOf("ev","wb","hsl")){"Unexpected ordinary touch control "+control}
                val page=if(portraitTouch)"细节" else if(wbControl||hslControl)"颜色" else "亮度"
                val slider=if(portraitTouch)"人像强度" else if(wbControl)"色温滑杆" else if(hslControl)"色相滑杆" else "曝光度滑杆"
                if(!matching(page).any())click("编辑")
                tip()
                if(!matching(slider).any())click(page)
                if(portraitTouch&&!matching(slider).any())click("人像")
                if(hslControl&&!matching(slider).any()){
                    val target="色彩混合"
                    for(i in 0 until 8){
                        if(matching(target).any())break
                        val usable=all(ui.rootInActiveWindow).filter{node->
                            node.isVisibleToUser&&node.isScrollable
                        }.map { node->android.graphics.Rect().also{node.getBoundsInScreen(it)} to node }
                            .filter{(rect,_) -> rect.height()>85 && rect.width()>160}
                            .sortedByDescending{(rect,_) -> rect.width()*rect.height()}.toList()
                        val scrolled=usable.any{(_,node)->
                            node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        }
                        if(!scrolled){
                            val d=host.resources.displayMetrics
                            val panel=usable.firstOrNull()?.first ?: android.graphics.Rect(
                                0,(d.heightPixels*.68f).toInt(),d.widthPixels,(d.heightPixels*.90f).toInt())
                            val x=panel.left+maxOf(4,panel.width()/28)
                            val y1=panel.top+(panel.height()*.82f).toInt()
                            val y2=panel.top+(panel.height()*.20f).toInt()
                            ui.executeShellCommand("input swipe "+x+" "+y1+" "+x+" "+y2+" 260").close()
                        }
                        Thread.sleep(260)
                    }
                    click(target)
                }
                b.putString("ordinaryTouchControl","control="+control+" page="+page+" actualSlider="+slider)
                if(wbControl&&matching(slider).none()){
                    // Use the real color drawer containing the tint slider, not horizontally-scrolled tabs.
                    repeat(2) {
                        if(matching(slider).any())return@repeat
                        val tint=matching("\u8272\u8c03\u6ed1\u6746").firstOrNull() ?: return@repeat
                        var scrolled=false
                        var ancestor=tint.parent
                        while(ancestor!=null&&!scrolled){
                            if(ancestor.isVisibleToUser&&ancestor.isScrollable)
                                scrolled=ancestor.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                            ancestor=ancestor.parent
                        }
                        if(!scrolled){
                            val footer=matching(page).firstOrNull()?:return@repeat
                            val device=host.resources.displayMetrics
                            val foot=reviewBounds(footer)
                            val y1=minOf(reviewBounds(tint).exactCenterY(),foot.top-.17f*device.heightPixels)
                            val y2=minOf(foot.top-14f,y1+.22f*device.heightPixels)
                            if(y1>0&&y2>y1+28){
                                val x=(device.widthPixels*.015f).coerceAtLeast(2f)
                                val down=SystemClock.uptimeMillis()
                                for(n in 0..14){
                                    reviewSend(down,if(n==0)0 else if(n==14)1 else 2,x,y1+(y2-y1)*n/14f)
                                    Thread.sleep(25)
                                }
                            }
                        }
                        Thread.sleep(320)
                    }
                }
                for(i in 0 until 7){
                    if(matching(slider).any())break
                    val containers=all(ui.rootInActiveWindow).filter{it.isVisibleToUser&&it.isScrollable}.toList()
                    val direction=if(i<4)android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    if(containers.any{it.performAction(direction)}){Thread.sleep(210);continue}
                    val label=matching(page).firstOrNull()?:break
                    val panelArea=android.graphics.Rect().also{label.getBoundsInScreen(it)}
                    val d=host.resources.displayMetrics
                    val startY=minOf(d.heightPixels*.86f,panelArea.top-26f)
                    val at=android.os.SystemClock.uptimeMillis()
                    for(k in 0..10){
                        val dy=(if(i<4)-1 else 1)*(.11f*d.heightPixels)*(1f-k/10f)
                        val event=android.view.MotionEvent.obtain(at,android.os.SystemClock.uptimeMillis(),
                            if(k==0)0 else if(k==10)1 else 2,d.widthPixels*.045f,startY+dy,0)
                        event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                        try{ui.injectInputEvent(event,true)}finally{event.recycle()}
                        Thread.sleep(18)
                    }
                    Thread.sleep(230)
                }
                val area=select(slider)
                check(area.width()>30)
                Thread.sleep(350)
                val realSweeps=if(hslControl)(args.getString("p5HslSweeps")?.toIntOrNull()?:1).coerceIn(1,3) else 1
                repeat(realSweeps){sweep->
                val redBefore=checkNotNull(RapidPreviewLab.edits).value().color.develop.mixer[MixerColor.RED.ordinal].hue
                val before=seen.size
                RapidPreviewLab.takeProfile()
                val w=area.width();val y=area.exactCenterY()
                val n=args.getString("touchSteps")?.toIntOrNull()?.coerceIn(18,160)?:24
                fun position(i:Int):Float {
                    val cycle=i%44
                    val v=.43f+(if(cycle<=22)cycle else 44-cycle)*.013f
                    return area.left+w*(if(sweep%2==0)v else 1f-v)
                }
                val down=android.os.SystemClock.uptimeMillis()
                val start=System.nanoTime()
                fun inject(action:Int,x:Float) {
                    val ev=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,x,y,0)
                    ev.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try{check(ui.injectInputEvent(ev,false))}finally{ev.recycle()}
                }
                inject(android.view.MotionEvent.ACTION_DOWN,area.left+w*.42f)
                repeat(n){i->
                    val delay=20L*(i+1)-(android.os.SystemClock.uptimeMillis()-down)
                    if(delay>0)Thread.sleep(delay)
                    inject(android.view.MotionEvent.ACTION_MOVE,position(i))
                }
                val release=System.nanoTime()
                inject(android.view.MotionEvent.ACTION_UP,position(n-1))
                try {
                    await("Ordinary slider did not paint the exact released recipe"){
                        val final=RapidPreviewLab.edits?.value()
                        final!=null&&seen.drop(before).any{
                            it.route=="full"&&it.origin==f.toString()&&it.eventNs>=release&&it.observedRecipe==final
                        }
                    }
                } catch(e:IllegalStateException){
                    val wanted=RapidPreviewLab.edits?.value()
                    b.putString("exactFailureRequested","wb="+wanted?.color?.adjust?.basic?.temperature+
                        " EV="+wanted?.color?.adjust?.basic?.exposure+" releaseNs="+release)
                    val actual=seen.drop(before)
                    b.putString("exactFailureDraws",actual.takeLast(24).joinToString(";"){frame->
                        listOf(frame.route,(frame.nowNs-release)/1e6,(frame.eventNs-release)/1e6,
                            frame.origin==f.toString(),frame.observedRecipe==wanted,
                            frame.observedRecipe?.color?.adjust?.basic?.temperature).joinToString("/")
                    })
                    b.putString("exactFailureDrawCount",actual.size.toString())
                    throw e
                }
                val window=seen.drop(before)
                val during=window.filter{it.route==(if(portraitTouch)"full" else "gpu-live")&&it.nowNs in start..release}
                val sorted=during.map{(it.nowNs-it.eventNs)/1e6}.sorted()
                val times=during.map{it.nowNs}.distinct().sorted()
                val gaps=times.zipWithNext { x,y->(y-x)/1e6 }.sorted()
                fun quantile(v:List<Double>,frac:Double)=v.getOrNull((kotlin.math.ceil(v.size*frac).toInt()-1).coerceAtLeast(0))
                b.putString("p4TouchEndpoints","gesture-uptime scheduling, raw latencies System.nanoTime editor event to TextureView latch;" +
                    " exact endpoint Compose draw; unique="+times.size+" P95Gap="+quantile(gaps,.95)+" maxGap="+gaps.lastOrNull()+
                    " latencyP99="+quantile(sorted,.99)+" above100="+sorted.count{it>100}+" above200="+sorted.count{it>200}+
                    " swapExperiment="+RapidPreviewLab.p4SwapIntervalExperiment)
                val v=checkNotNull(RapidPreviewLab.edits).value()
                fun matchesReleased(fm:RapidPreviewLab.Frame)=fm.origin==f.toString()&&fm.eventNs>=release&&fm.observedRecipe==v
                val full=window.first{it.route=="full"&&matchesReleased(it)}
                val finalMatch=window.firstOrNull{matchesReleased(it)&&it.route in setOf("gpu-release","full")}
                b.putString("releasedRecipeMatchesActualDraw","true")
                b.putString("firstMatch","route=${finalMatch?.route},latencyMs=${finalMatch?.let{(it.nowNs-release)/1e6}}")
                b.putString("trace-ordinary",RapidPreviewLab.takeProfile())
                b.putString("ordinaryTouch"+(if(realSweeps>1)"-sweep"+sweep else ""),"source=${if(args.getString("raw")=="1")"NEF" else "JPEG"},p3Guide=${RapidPreviewLab.p3ResidentGuide},offered=$n,visible=${during.size},windowMs=${(release-start)/1e6},fps=${during.size*1e9/(release-start)},latencyP95=${sorted.getOrNull((kotlin.math.ceil(sorted.size*.95).toInt()-1).coerceAtLeast(0))},settledMs=${(full.nowNs-release)/1e6},finalExposure=${v.color.adjust.basic.exposure},finalWB=${v.color.adjust.basic.temperature},LUT=${v.color.cubeSha256},HSL=${v.color.develop.mixer},stale=${window.count{it.origin!=f.toString()}}")
                if(portraitTouch){
                    val after=requireNotNull(v.color.portrait)
                    check(after.algorithm=="textured"&&after.strength!=.6f)
                    b.putString("portraitOrdinaryTouch","strength="+after.strength+" actualComposeDraws="+during.size+
                        " lastReleaseMs="+((full.nowNs-release)/1e6)+" exactEditorCanvas="+full.width+"x"+full.height)
                }else{
                    if(hslControl){
                        val changed=v.color.develop.mixer[MixerColor.RED.ordinal].hue
                        check(changed!=redBefore&&v.color.adjust.basic==recipe.color.adjust.basic&&
                            v.color.develop.mixer[MixerColor.BLUE.ordinal]==recipe.color.develop.mixer[MixerColor.BLUE.ordinal]){
                            "Expected only the actual Red HSL slider to change: before="+redBefore+" now="+changed+
                                " basic="+v.color.adjust.basic
                        }
                        b.putString("hslControlProof-"+sweep,"redHueBefore="+redBefore+" redHueAfter="+changed+" EV/WB/blue unchanged")
                    }else check(if(wbControl)v.color.adjust.basic.temperature!=14f else v.color.adjust.basic.exposure!=.18f)
                    check(v.color.adjust.basic.highlights==-38f&&v.color.adjust.basic.shadows==28f&&v.color.cubeSha256==recipe.color.cubeSha256)
                }
                }
                return
            }
            if(RapidPreviewLab.profiling)b.putString("trace-open",RapidPreviewLab.takeProfile())
            val marks=mutableListOf<String>()
            val cases=args.getString("only")?.split(",") ?: if(gpuMode) listOf("ev","wb","hsl","curve","grade","guide","lut","clarity") else listOf("ev","wb","clarity","local","hsl")
            val steps=args.getString("steps")?.toIntOrNull()?.coerceIn(18,96)?:18
            for(t in cases){
                val before=seen.size
                val incoming=checkNotNull(RapidPreviewLab.edits).value()
                val k=if(t=="lut")incoming.copy(color=incoming.color.copy(source=ColorSource.CUBE,cubePath=cube.absolutePath)) else incoming
                runOnMainSync{RapidPreviewLab.edits?.drag?.invoke(true)}
                val started=System.nanoTime()
                if(RapidPreviewLab.profiling)RapidPreviewLab.takeProfile()
                var lastInput=started
                repeat(steps){i->
                    val d=(i%18+1)/20f
                    val intent=build(t,if(i%2==0)d else -d,k)
                    val posted=System.nanoTime()
                    runOnMainSync{
                        val entry=System.nanoTime()
                        RapidPreviewLab.record("instrument-queue-to-main",entry-posted)
                        RapidPreviewLab.edits?.change?.invoke(intent,t);lastInput=RapidPreviewLab.eventNs
                        RapidPreviewLab.record("main-edit",System.nanoTime()-entry)
                    }
                    val atSleep=System.nanoTime()
                    Thread.sleep(softPace)
                    RapidPreviewLab.record("harness-timer-observed",System.nanoTime()-atSleep)
                }
                val released=System.nanoTime()
                runOnMainSync { RapidPreviewLab.edits?.drag?.invoke(false) }
                await("Release didn't present full "+t){seen.drop(before).any{it.route=="full"&&it.eventNs>=released}}
                if(RapidPreviewLab.profiling)b.putString("trace-"+t,RapidPreviewLab.takeProfile())
                val all=seen.drop(before).filter{it.origin==f.toString()&&it.kind==chooser}
                val after=all.first{it.route=="full"&&it.eventNs>=released}
                val live=all.filter{it.route!="full"&&it.eventNs in started..released&&it.nowNs in started..released}
                val slow=live.map{(it.nowNs-it.eventNs)/1e6}.sorted()
                fun p(q:Double)=if(slow.isEmpty())0.0 else slow[(ceil(q*slow.size).toInt()-1).coerceAtLeast(0)]
                val known=live.filter { it.route=="gpu-live" }
                val frames=if(gpuMode)known else live
                val ms=(released-started)/1e6
                val gaps=frames.zipWithNext{a,b->(b.nowNs-a.nowNs)/1e6}.sorted()
                val gap95=gaps.getOrNull((ceil(gaps.size*.95).toInt()-1).coerceAtLeast(0))
                val firstLast=all.firstOrNull { it.eventNs==lastInput || (it.route=="full"&&it.eventNs>=released) }
                val inputToLastMs=firstLast?.let{(it.nowNs-lastInput)/1e6}
                val postInputToFullMs=(after.nowNs-lastInput)/1e6
                marks.add("$t:offered=$steps:windowMs=$ms:painted=${frames.size}:fps=${frames.size*1000/ms}:P50=${p(.5)}:P95=${p(.95)}:gapP95=$gap95:gapMax=${gaps.lastOrNull()}:after=${(after.nowNs-released)/1e6}:lastInputFirstMs=$inputToLastMs:lastInputSettledMs=$postInputToFullMs:route=${live.map{it.route}.distinct()}:staleOrigin=${seen.drop(before).count{it.kind==chooser&&it.origin!=f.toString()}}")
                if(gpuMode&&t in setOf("ev","wb","hsl","curve","grade","guide","lut")&&known.isEmpty())android.util.Log.w("NLinkLiveVerify","No GPU latched frame: "+t)
            }
            b.putString("dragTimingCases",marks.joinToString(";"))
            val interactiveParity=if(gpuMode&&args.getString("parity")=="1"){
                if(chooser=="gallery"){
                    runOnMainSync { host.openEditor(second) }
                    await("Parity second source not painted"){seen.any{it.kind==chooser&&it.origin==second.toString()}}
                    val t=System.nanoTime()
                    runOnMainSync { host.openEditor(f) }
                    await("Parity target source not painted"){seen.any{it.kind==chooser&&it.origin==f.toString()&&it.nowNs>=t}}
                }
                val r=checkNotNull(RapidPreviewLab.edits).value().copy(
                    color=if(args.getString("p3Combo")=="1")photoLook()else ColorLayer(),photoLocal=PhotoLocal())
                val parityKind=args.getString("parityKind")?:"ev"
                val x=build(parityKind,.42f,r)
                runOnMainSync { RapidPreviewLab.edits?.drag?.invoke(true) }
                val at=System.nanoTime()
                repeat(9){i->
                    val k=if(i%2==0)x else build(parityKind,.41f,r)
                    runOnMainSync {RapidPreviewLab.edits?.change?.invoke(k,"parity-plateau")}
                    Thread.sleep(45)
                }
                await("No actual resident presentation for parity"){seen.any{it.kind==chooser&&it.route=="gpu-live"&&it.nowNs>=at}}
                Thread.sleep(240)
                fun tex(view:android.view.View):android.view.TextureView?{
                    if(view is android.view.TextureView)return view.takeIf { it.isAvailable }
                    if(view is android.view.ViewGroup) for(i in 0 until view.childCount){
                        tex(view.getChildAt(i))?.let { return it }
                    }
                    return null
                }
                var live:Bitmap?=null
                runOnMainSync {live=tex(host.window.decorView)?.bitmap}
                val gpu=checkNotNull(live){"No actual TextureView photo"}
                val releasedAt=System.nanoTime()
                runOnMainSync{RapidPreviewLab.edits?.drag?.invoke(false)}
                await("No exact settled frame for parity"){seen.any { it.route=="full"&&it.nowNs>=releasedAt }}
                val source=io.previewSource(f,io.contextNameForTest(f),x)
                val real=io.PreviewLayers(source,false)
                try{
                    val cpu=real.render(x,false)
                    try{
                        val ref=Bitmap.createScaledBitmap(cpu,gpu.width,gpu.height,true)
                        try {
                            var worst=0;var n=0;var total=0L
                            // Use patch interiors; parent Surface sampler/layout transforms can
                            // differ by one scaling phase at single-pixel JPEG geometry lines.
                            for(y in 12 until gpu.height-12 step 5)for(x0 in 12 until gpu.width-12 step 5){
                                val pc=ref.getPixel(x0,y)
                                fun stable(shift:Int)=intArrayOf(ref.getPixel(x0-2,y),ref.getPixel(x0+2,y),
                                    ref.getPixel(x0,y-2),ref.getPixel(x0,y+2)).all{ kotlin.math.abs((it ushr shift and 255)-(pc ushr shift and 255))<=2 }
                                if(listOf(0,8,16).any{!stable(it)})continue
                                val a=gpu.getPixel(x0,y)
                                for(d in listOf(0,8,16)){
                                    val e=kotlin.math.abs((a ushr d and 255)-(pc ushr d and 255))
                                    n++;worst=maxOf(worst,e);total+=e
                                }
                            }
                            "GPU interactive vs independent complete CPU ($parityKind): tests="+n+" max="+worst+" mae="+total.toDouble()/n.coerceAtLeast(1)+" rendered="+gpu.width+"x"+gpu.height
                        }finally{if(ref!==cpu)ref.recycle()}
                    }finally{cpu.recycle()}
                }finally{real.close();source.bitmap.recycle();gpu.recycle()}
            }else "not sampled"
            var rotated=false
            if(args.getString("rotate")=="1"){
                val old=host.requestedOrientation
                try{
                    val k=checkNotNull(RapidPreviewLab.edits).value()
                    runOnMainSync{
                        RapidPreviewLab.edits?.drag?.invoke(true)
                        RapidPreviewLab.edits?.change?.invoke(build("ev",.77f,k),"test-rotation")
                        host.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    }
                    await("Missing actual landscape after rotation"){
                        host.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    }
                    val end=System.nanoTime()
                    runOnMainSync{RapidPreviewLab.edits?.drag?.invoke(false)}
                    await("Release after rotation did not draw current photo"){
                        seen.any{it.origin==f.toString()&&it.kind==chooser&&it.eventNs>=end&&it.route=="full"}
                    }
                    check(seen.none{it.nowNs>end&&it.kind==chooser&&it.origin!=f.toString()})
                    rotated=true
                }finally{runOnMainSync{host.requestedOrientation=old}}
            }
            var race="not requested"
            if(gpuMode&&chooser=="gallery"&&args.getString("races")=="1"){
                checkNotNull(RapidPreviewLab.edits)
                val prior=checkNotNull(RapidPreviewLab.edits).value()
                var firstReleased=0L
                runOnMainSync{
                    RapidPreviewLab.edits?.drag?.invoke(true)
                    RapidPreviewLab.edits?.change?.invoke(build("clarity",.91f,prior),"race/old-clarity")
                    RapidPreviewLab.edits?.drag?.invoke(false)
                    firstReleased=RapidPreviewLab.eventNs
                }
                Thread.sleep(7)
                var secondStarted=0L
                var latestReleased=0L
                runOnMainSync{
                    RapidPreviewLab.edits?.drag?.invoke(true)
                    RapidPreviewLab.edits?.change?.invoke(build("texture",.79f,prior),"race/new-texture")
                    secondStarted=RapidPreviewLab.eventNs
                    RapidPreviewLab.edits?.drag?.invoke(false)
                    latestReleased=RapidPreviewLab.eventNs
                }
                val done=await("Latest tool input blocked by prior settlement"){
                    seen.any{it.origin==f.toString()&&it.route=="full"&&it.eventNs>=latestReleased}
                }
                check(seen.none { it.origin==f.toString()&&it.route=="full"&&
                    it.eventNs in firstReleased until secondStarted&&it.nowNs>=latestReleased })
                val off=seen.size
                runOnMainSync {
                    RapidPreviewLab.edits?.drag?.invoke(true)
                    RapidPreviewLab.edits?.change?.invoke(build("clarity",-.97f,prior),"race/replaced-photo")
                }
                Thread.sleep(7)
                val replaced=System.nanoTime()
                runOnMainSync {host.openEditor(second)}
                val openMs=await("Replacement photo never reached actual preview"){
                    seen.drop(off).any{it.origin==second.toString()&&it.nowNs>=replaced}
                }
                val shown=seen.drop(off).first{it.origin==second.toString()&&it.nowNs>=replaced}
                Thread.sleep(215)
                check(seen.drop(off).none{it.origin==f.toString()&&it.nowNs>shown.nowNs})
                race="replace-and-new-tool passed; final-control wait=${done}ms fresh-photo wait=${openMs}ms old-tool/photo suppression passed"
            }
            b.putString("races",race)
            var swaps=0
            if(chooser=="gallery")for(uri in if(gpuMode&&args.getString("races")=="1") listOf(first,second,first,second) else listOf(second,first,second,first)){
                val index=seen.size
                runOnMainSync {host.openEditor(uri)}
                await("Replaced photo didn't reach the real editor"){seen.drop(index).any{it.kind=="gallery"&&it.origin==uri.toString()}}
                val fresh=seen.drop(index).first{it.kind=="gallery"&&it.origin==uri.toString()}
                check(seen.none{it.kind=="gallery"&&it.nowNs>fresh.nowNs&&it.origin!=uri.toString()})
                swaps++
            }
            b.putString("parity",interactiveParity)
            b.putString("stream","RAPID PREVIEW PASS entry=$chooser draft=$mode raw=${args.getString("raw")} firstMs=$firstMs swaps=$swaps rotated=$rotated pssKiB=$beforeKib/${android.os.Debug.getPss()} ${marks.joinToString(";")} highQuality=${compare.joinToString(",")}")
        }finally{
            gp.edit().apply{if(hadGpu)putBoolean(LiveColorPreview.KEY,priorGpu) else remove(LiveColorPreview.KEY)}.commit()
            RapidPreviewLab.probe=null;RapidPreviewLab.edits=null;RapidPreviewLab.profiling=false
            RapidPreviewLab.p3ResidentGuide=true;RapidPreviewLab.legacyHdrProfile=false;RapidPreviewLab.legacyDecodedKeyProfile=false;RapidPreviewLab.fenceProfile=false;runOnMainSync{host.finish()}
        }
    }
    private fun p5Signature(decoded:FinishIo.Decoded):String {
        val raw=decoded.rawPreview
        val linear=if(raw==null)"jpeg" else {
            val md=MessageDigest.getInstance("SHA-256")
            val buf=java.nio.ByteBuffer.allocate(32768)
            fun add(x:FloatArray){
                var i=0
                while(i<x.size){
                    val n=minOf(x.size-i,buf.capacity()/4)
                    buf.asFloatBuffer().put(x,i,n);md.update(buf.array(),0,n*4);i+=n
                }
            }
            add(raw.rgb);raw.camera?.let{add(it.table);md.update(it.source.toByteArray())}
            raw.width.toString()+"x"+raw.height+":"+md.digest().joinToString(""){"%02x".format(it)}
        }
        return listOf(decoded.bitmap.width,decoded.bitmap.height,digest(decoded.bitmap),linear,decoded.originalOrientation,
            decoded.sourceWidth,decoded.sourceHeight,decoded.photo.exif,decoded.optics,decoded.sourceDescription).joinToString("|")
    }
    private fun p5AliasAndWriterProof(b:Bundle){
        val root=File(targetContext.cacheDir,"share/p5-identity-"+System.nanoTime())
        check(root.mkdirs())
        val fixture=File(targetContext.filesDir,"rapid-fixtures")
        val original=File(fixture,"r2-24-exif1.jpg")
        val replacement=File(fixture,"r2-45-exif8.jpg")
        check(original.isFile&&replacement.isFile&&original.length()!=replacement.length())
        fun local(leaf:String)=File(root,leaf)
        fun uri(f:File)=androidx.core.content.FileProvider.getUriForFile(targetContext,
            targetContext.packageName+".fileprovider",f)
        fun put(input:File,target:File){
            val tmp=File(root,"staged-"+System.nanoTime()+".part")
            input.copyTo(tmp,overwrite=false)
            android.system.Os.rename(tmp.path,target.path)
        }
        fun gone(file:File):File=local("absent-"+System.nanoTime()).also{android.system.Os.rename(file.path,it.path)}
        val io=FinishIo(targetContext);val tabs=io.editorProxy;tabs.setEnabled(true)
        val recipe=FinishRecipe()
        fun prime(file:File):String{
            val u=uri(file)
            val before=tabs.usage().first
            val d=io.editorPreviewSource(u,file.name,recipe){}
            val x=try{p5Signature(d)}finally{d.bitmap.recycle()}
            await("Editor did not publish verified original",16000){tabs.usage().first>before}
            return x
        }
        fun cached(file:File):Pair<String,Boolean>{
            val d=tabs.open(uri(file),file.name,recipe,{}){error("Unexpected original decode or invalid offline identity")}
            return try{p5Signature(d) to d.editorOffline}finally{d.bitmap.recycle()}
        }
        val a=local("opened.jpg");val fresh=local("dedup.jpg")
        tabs.clearOrdinary()
        put(replacement,fresh)
        val newSignature=prime(fresh)
        put(original,a)
        val oldSignature=prime(a)
        check(oldSignature!=newSignature)
        val av=uri(a)
        tabs.setPinned(av,true)
        check(tabs.pinStatus(av)==EditorProxyStore.Pin.AVAILABLE)
        val offline=gone(a)
        check(cached(a)==(oldSignature to true))
        check(runCatching{tabs.requirePinnedOriginal(av){}}.isFailure)
        android.system.Os.rename(offline.path,a.path)
        tabs.requirePinnedOriginal(av){}

        // A different snapshot already has a valid ordinary content-addressed entry.
        check(cached(fresh)==(newSignature to false))
        put(replacement,a)
        check(runCatching{cached(a)}.exceptionOrNull()?.message.orEmpty().contains("已替换"))
        check(tabs.pinStatus(av)==EditorProxyStore.Pin.ORIGINAL_CHANGED)
        val wrong=gone(a)
        check(runCatching{cached(a)}.isFailure)
        put(original,a)
        check(cached(a)==(oldSignature to false))
        val oldAgain=gone(a)
        check(cached(a)==(oldSignature to true))
        android.system.Os.rename(oldAgain.path,a.path)
        wrong.delete()

        fun staleWriter(observed:Boolean){
            tabs.clearOrdinary()
            check(prime(fresh)==newSignature)
            val file=local(if(observed)"new-reader.jpg" else "commit-revision.jpg")
            put(original,file);val u=uri(file)
            val hold=java.util.concurrent.CountDownLatch(1)
            val entered=java.util.concurrent.CountDownLatch(1)
            val complete=java.util.concurrent.CountDownLatch(1)
            val accepted=java.util.concurrent.atomic.AtomicReference<Boolean>()
            EditorProxyLab.beforeAliasPublish={key->
                if(key==u){entered.countDown();check(hold.await(20,java.util.concurrent.TimeUnit.SECONDS))}
            }
            EditorProxyLab.aliasResult={key,ok->
                if(key==u){accepted.set(ok);complete.countDown()}
            }
            try{
                io.editorPreviewSource(u,file.name,recipe){}.bitmap.recycle()
                check(entered.await(20,java.util.concurrent.TimeUnit.SECONDS)){"Writer never reached post-deflate barrier"}
                put(replacement,file)
                if(observed)check(cached(file)==(newSignature to false))
                hold.countDown()
                check(complete.await(20,java.util.concurrent.TimeUnit.SECONDS)){"No writer commit result"}
                check(accepted.get()==false){"Old writer unexpectedly published its alias"}
                check(cached(file)==(newSignature to false))
                tabs.setPinned(u,true)
                check(tabs.pinStatus(u)==EditorProxyStore.Pin.AVAILABLE)
                val absent=gone(file)
                check(cached(file)==(newSignature to true))
                android.system.Os.rename(absent.path,file.path)
            }finally{
                hold.countDown();EditorProxyLab.beforeAliasPublish=null;EditorProxyLab.aliasResult=null
            }
        }
        staleWriter(true)
        staleWriter(false)
        val size=tabs.usage()
        tabs.clearOrdinary()
        check(tabs.usage()==(0L to size.second)){"Ordinary clear deleted retained work"}
        b.putString("stream","P5 ALIAS PASS exact originals, offline blocked on change then restored, existing-new proxy, after-deflate stale-lookup and revision-only rejection, retained bytes="+size.second)
    }
    private fun p5OriginalProof(b:Bundle){
        val tiny=Bitmap.createBitmap(11,7,Bitmap.Config.ARGB_8888)
        tiny.eraseColor(android.graphics.Color.BLACK)
        tiny.setPixel(2,1,android.graphics.Color.RED);tiny.setPixel(8,5,android.graphics.Color.GREEN)
        for(code in listOf(5,7,6,8)){
            val out=com.nikonlink.app.camera.gallery.PhotoOrientation.apply(tiny,code)
            val sub=Bitmap.createBitmap(out,1,1,5,8)
            try{
                for((x,y,color) in listOf(Triple(2,1,android.graphics.Color.RED),Triple(8,5,android.graphics.Color.GREEN))){
                    val spot=EditorRegionGeometry.pixel(11,7,code,x,y)
                    check(sub.getPixel(spot.first-1,spot.second-1)==color){"Wrong landmark seam for EXIF$code"}
                }
            }finally{sub.recycle();out.recycle()}
        }
        tiny.recycle()
        val io=FinishIo(targetContext)
        val raw=input("z7ii-4213.NEF")
        NikonRaw.openEditorOriginal(targetContext,raw,null){}.use{source->
            check(source.width==8288&&source.height==5520)
            val a=EditorRegionGeometry.Box(1200,1320,1592,1640)
            val z=EditorRegionGeometry.Box(1488,1520,1896,1888)
            source.read(a,8){}.use{one->source.read(z,12){}.use{two->
                for(y in 1520 until 1640)for(x in 1488 until 1592){
                    val p=one.plan.uprightHalo;val q=two.plan.uprightHalo
                    check(one.bitmap.getPixel(x-p.l,y-p.t)==two.bitmap.getPixel(x-q.l,y-q.t))
                }
            }}
        }
        val jpeg=input("r2-45-exif8.jpg")
        val d=io.previewSource(jpeg,io.contextNameForTest(jpeg),FinishRecipe())
        try{
            check(d.originalOrientation==8)
            EditorJpegOriginal.open(targetContext.contentResolver,jpeg,d.originalOrientation).use{source->
                val a=EditorRegionGeometry.Box(1540,1660,1920,2020)
                val z=EditorRegionGeometry.Box(1880,1940,2230,2160)
                source.read(a,8){}.use{one->source.read(z,12){}.use{two->
                    var diff=0;var max=0
                    for(y in 1940 until 2020)for(x in 1880 until 1920){
                        val p=one.plan.uprightHalo;val q=two.plan.uprightHalo
                        val u=one.bitmap.getPixel(x-p.l,y-p.t);val v=two.bitmap.getPixel(x-q.l,y-q.t)
                        if(u!=v){diff++;for(shift in listOf(0,8,16)){
                            max=maxOf(max,kotlin.math.abs((u ushr shift and 255)-(v ushr shift and 255)))
                        }}
                    }
                    check(max<=2){"JPEG local decode shifted orientation or has a seam: "+max}
                    b.putString("overlap","JPEG overlap 3200 pixels, changed=$diff max=$max; RAW overlap 12480 pixels exact")
                }}
            }
        }finally{d.bitmap.recycle()}
        b.putString("stream","P5 REGION PASS Android EXIF5/7 landmarks, actual EXIF8 JPEG regional decode and original LibRaw spool stable overlap")
    }

    private fun p5RawPrefixKeyProof(b:Bundle){
        val name="z7ii-4213.NEF"
        val uri=input(name)
        val io=FinishIo(targetContext)
        val base=FinishRecipe(color=photoLook(),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val d=io.editorPreviewSource(uri,name,base){}
        val stock=io.PreviewLayers(d,true)
        val fast=io.PreviewLayers(d,true)
        val relut=File(targetContext.cacheDir,"p5-prefix-key-other.cube")
        relut.writeText("LUT_3D_SIZE 2\n0 0 0\n.81 .08 .01\n.02 .93 .05\n.94 .97 .04\n.04 .03 .84\n.86 .03 .93\n.08 .92 .96\n.98 1.0 .97\n")
        fun red(a:FinishRecipe,value:Float)=a.copy(color=a.color.copy(develop=a.color.develop.with(
            MixerColor.RED,DevelopHsl(hue=value))))
        val ev=build("ev",.37f,base)
        val wb=build("wb",.49f,ev)
        val lut=wb.copy(color=wb.color.copy(cubePath=relut.absolutePath,cubeSha256=FinishJson.sha256(relut.readBytes())))
        val crop=base.copy(photoCrop=PhotoCrop(.04f,.05f,.92f,.93f))
        val stages=listOf(
            Triple("seed",base,"build"),
            Triple("red-only",red(base,14f),"hit"),
            Triple("ev-changed",red(ev,-9f),"build"),
            Triple("ev-fixed",red(ev,22f),"hit"),
            Triple("wb-changed",red(wb,25f),"build"),
            Triple("wb-fixed",red(wb,-17f),"hit"),
            Triple("LUT-changed",red(lut,29f),"build"),
            Triple("LUT-fixed",red(lut,-9f),"hit"),
            Triple("undo-to-old-tone",red(base,22f),"build"),
            Triple("cropped-bypasses",red(crop,-14f),"bypass"),
            Triple("return-after-crop",red(base,23f),"build"))
        val logs=ArrayList<String>()
        RapidPreviewLab.profiling=true
        try{
            for((name,recipe,expected) in stages){
                P5PreviewExperiment.forceClassicRawPrefix=true
                val a=stock.render(recipe,false)
                RapidPreviewLab.takeProfile()
                P5PreviewExperiment.forceClassicRawPrefix=false
                val z=fast.render(recipe,false)
                val p=RapidPreviewLab.takeProfile()
                try{
                    val h=digest(a)
                    check(h==digest(z)){"Settled bitmap diverged "+name}
                    val hit=Regex("p5-raw-style-prefix-hit:n=1(?:,|$)").containsMatchIn(p)
                    val built=Regex("p5-raw-style-prefix-build:n=1(?:,|$)").containsMatchIn(p)
                    check(when(expected){"hit"->hit&&!built;"build"->built&&!hit;else->!hit&&!built}){
                        "Wrong exact prefix transition "+name+" expected="+expected+" trace="+p
                    }
                    logs.add(name+"/"+expected+" SHA="+h)
                }finally{a.recycle();z.recycle()}
            }
        }finally{
            RapidPreviewLab.profiling=false;P5PreviewExperiment.forceClassicRawPrefix=false
            stock.close();fast.close();d.bitmap.recycle()
        }
        val after=red(base,23f)
        val src=PortraitHost.digest(targetContext,uri){}
        P5PreviewExperiment.forceClassicRawPrefix=true
        val off=io.publish(uri,name,after,null,{},{})
        P5PreviewExperiment.forceClassicRawPrefix=false
        val on=io.publish(uri,name,after,null,{},{})
        check(PortraitHost.digest(targetContext,off){}==PortraitHost.digest(targetContext,on){}&&PortraitHost.digest(targetContext,uri){}==src)
        b.putString("offUri",off.toString());b.putString("onUri",on.toString())
        b.putString("stream","P5 QUALIFIED PREFIX KEY PASS "+logs.joinToString("; ")+" exactExport="+PortraitHost.digest(targetContext,on){})
    }

    private fun p5RawExactCompare(b:Bundle){
        val name="z7ii-4213.NEF"
        val u=input(name)
        val io=FinishIo(targetContext)
        val recipe=FinishRecipe(color=photoLook())
        val d=io.editorPreviewSource(u,name,recipe){}
        val serial=io.PreviewLayers(d,true)
        val candidate=io.PreviewLayers(d,true)
        val cases=listOf(
            build("ev",.42f,recipe),
            build("ev",-.21f,recipe),
            build("wb",.73f,recipe),
            build("hsl",.11f,recipe),
            build("hsl",.67f,recipe),
            build("hsl",-.29f,recipe),
            recipe.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,exposure=.23f)))),
            recipe.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,shadows=9f)))))
        val rows=ArrayList<String>()
        RapidPreviewLab.profiling=true
        try{
            for((i,rc) in cases.withIndex()){
                P5PreviewExperiment.rawParallel=false;P5PreviewExperiment.rawPrefix=false;P5PreviewExperiment.forceClassicRawPrefix=true
                var start=System.nanoTime()
                val expected=serial.render(rc,false)
                val stock=System.nanoTime()-start
                P5PreviewExperiment.rawParallel=true;P5PreviewExperiment.rawPrefix=true;P5PreviewExperiment.forceClassicRawPrefix=false
                start=System.nanoTime()
                val actual=candidate.render(rc,false)
                val revised=System.nanoTime()-start
                try{
                    val a=digest(expected);val z=digest(actual)
                    check(a==z){"Exact RAW release differed at case "+i+" "+a+" / "+z}
                    rows.add("case="+i+" sha="+z+" beforeMs="+stock/1e6+" afterMs="+revised/1e6)
                }finally{expected.recycle();actual.recycle()}
            }
        }finally{
            RapidPreviewLab.profiling=false;P5PreviewExperiment.rawParallel=false;P5PreviewExperiment.rawPrefix=false;P5PreviewExperiment.forceClassicRawPrefix=false
            serial.close();candidate.close();d.bitmap.recycle()
        }
        b.putString("stream","P5 RAW EXACT PARITY PASS "+rows.joinToString("; "))
    }

    private fun p5MixedOriginalParity(b:Bundle){
        val u=Uri.parse(requireNotNull(args.getString("fixtureUri")))
        val ex6=args.getString("reviewCpuExif6")=="1"
        val name=if(ex6)"NASA-Glover-EXIF6-fixture.jpg" else "NASA-Koch-existing.jpg"
        val backend=args.getString("p5MixedReference")?:"gpu"
        require(backend in setOf("gpu","cpu"))
        val useGpu=backend=="gpu"
        val cropOnly=args.getString("reviewCpuIntegerCrop")=="1"
        val doubleRadial=args.getString("reviewCpuDoubleRadial")=="1"
        require(listOf(ex6,cropOnly,doubleRadial).count{it}<=1)
        require(!(cropOnly||doubleRadial)||!useGpu)
        val resolver=targetContext.contentResolver
        val sourceSha=PortraitHost.digest(targetContext,u){}
        val wanted=requireNotNull(args.getString("fixtureSha"))
        check(sourceSha==wanted)
        if(cropOnly||doubleRadial)check(sourceSha=="11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1")
        if(ex6)check(!useGpu&&sourceSha=="6e259e4347c74e257ac3a5e5f6898281c3887d8077efb045be94149080e29d2c")
        val ex=resolver.openInputStream(u)!!.use{androidx.exifinterface.media.ExifInterface(it).
            getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,1)}
        check(ex==(if(ex6)6 else 1))
        val io=FinishIo(targetContext)
        var neutralTarget:IntArray?=null;var neutralControl:IntArray?=null;var personTarget:IntArray?=null
        var shared=0;var people=0;var tonePixels=0;var changedControl=0;var exact=true
        val summaries=ArrayList<String>()
        val reports=ArrayList<String>()
        fun packed(box:EditorRegionGeometry.Box,halo:EditorRegionGeometry.Box,bitmap:Bitmap):IntArray=
            IntArray(box.width*box.height).also{bitmap.getPixels(it,0,box.width,box.l-halo.l,box.t-halo.t,box.width,box.height)}
        EditorJpegOriginal.open(resolver,u,ex).use{reader->
            val w=reader.width;val h=reader.height
            check(if(ex6)w==6434&&h==4021 else w==7200&&h==6000){"This test requires the pinned original-resolution fixture"}
            val alg=PortraitHost.algorithms.single{it.id=="textured"}
            val discovery=FinishRecipe(color=ColorLayer(portrait=PortraitLayer(alg.id,alg.revision,alg.modelPackSha256,1f,
                com.nikonlink.portrait.api.Target.ALL_RELIABLE)),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            val session=checkNotNull(io.portraitSession(u,name,discovery,w,h,ex,{},{}))
            session.use {
                val faces=session.faces
                check(if(ex6)faces.size==1 else faces.size>=4){"Unexpected qualified-face count "+faces.size}
                val right=faces.maxBy{it.bounds.left+it.bounds.width/2}
                val far=faces.filter{it.id!=right.id}.minByOrNull{it.bounds.left+it.bounds.width/2}
                val q=right.bounds;val f=far?.bounds
                val layer=checkNotNull(discovery.color.portrait).copy(target=com.nikonlink.portrait.api.Target.SELECTED_THIS_IMAGE,
                    selected=listOf(right.id),selectedSource=sourceSha)
                val mask=LocalMask(LocalMaskKind.RADIAL,
                    start=LocalPoint((q.left-30).coerceAtLeast(0).toFloat()/(w-1),(q.top-30).coerceAtLeast(0).toFloat()/(h-1)),
                    end=LocalPoint((q.right.toInt()+30).coerceAtMost(w-1).toFloat()/(w-1),(q.bottom.toInt()+30).coerceAtMost(h-1).toFloat()/(h-1)),
                    exposure=.22f,feather=45f)
                val n=discovery.copy(color=ColorLayer())
                val posed=n.copy(color=ColorLayer(portrait=layer))
                val second=mask.copy(exposure=-.14f,opacity=62f,
                    start=LocalPoint(mask.start.x+(mask.end.x-mask.start.x)*.37f,mask.start.y+(mask.end.y-mask.start.y)*.12f),
                    end=LocalPoint(mask.end.x,mask.end.y-(mask.end.y-mask.start.y)*.17f))
                val tone=n.copy(photoLocal=PhotoLocal(masks=if(doubleRadial)listOf(mask,second)else listOf(mask)))
                val mixed=posed.copy(photoLocal=tone.photoLocal)
                check(MixedOriginalRegion.supports(mixed)==!doubleRadial)
                check(!MixedOriginalRegion.supports(posed)&&!MixedOriginalRegion.supports(tone))
                check(!MixedOriginalRegion.supports(mixed.copy(photoCrop=PhotoCrop(.1f,.1f,.9f,.9f))))
                check(!MixedOriginalRegion.supports(mixed.copy(export=mixed.export.copy(ultraHdr=true))))
                fun region(l:Int,t:Int,r:Int,bot:Int)=EditorRegionGeometry.Box(l.coerceAtLeast(0),t.coerceAtLeast(0),r.coerceAtMost(w),bot.coerceAtMost(h))
                val cases=listOf("neutral" to n,"person" to posed,"local" to tone,"combined" to mixed)
                val rois=if(ex6)listOf(region(2603,610,2987,994),region(3092,610,3476,994),
                    region(6050,3637,6434,4021)) else {
                    val c=requireNotNull(f)
                    listOf(region(q.left-40,q.top-40,q.right.toInt()+40,q.bottom.toInt()+40),
                        region((q.left+q.right.toInt())/2-23,q.top-17,q.right.toInt()+68,q.bottom.toInt()+11),
                        region(c.left-8,c.top-8,c.right.toInt()+8,c.bottom.toInt()+8))
                }
                b.putString("qualifiedUprightWindows",rois.joinToString("|"){it.l.toString()+","+it.t+","+it.width+"x"+it.height})
                val crop=if(cropOnly)PhotoCrop(
                    minOf(12,rois.minOf{it.l}/2).toFloat()/w,
                    minOf(10,rois.minOf{it.t}/2).toFloat()/h,
                    1f-minOf(12,(w-rois.maxOf{it.r})/2).toFloat()/w,
                    1f-minOf(10,(h-rois.maxOf{it.b})/2).toFloat()/h
                )else PhotoCrop()
                val oc=crop.bounds(w,h)
                if(cropOnly)check(!crop.isIdentity&&crop.turns==0&&!crop.flipX&&!crop.flipY)
                require(rois.all{it.l>=oc.x&&it.t>=oc.y&&it.r<=oc.x+oc.width&&it.b<=oc.y+oc.height})
                b.putString("mixedOracleCrop",oc.x.toString()+","+oc.y+","+oc.width+","+oc.height)
                for((key,recipe) in cases){
                    val collected=rois.map{IntArray(it.width*it.height)}
                    val count=IntArray(rois.size);var activeY=0
                    val perf=ExportPerf.Trace(if(useGpu)"F-local" else "A",scanline={ pixels,columns,rows->
                        check(columns==oc.width)
                        for((i,roi) in rois.withIndex()){
                            val roiTop=roi.t-oc.y;val roiBottom=roi.b-oc.y
                            val top=maxOf(activeY,roiTop);val bottom=minOf(activeY+rows,roiBottom)
                            for(y in top until bottom){
                                System.arraycopy(pixels,(y-activeY)*columns+roi.l-oc.x,collected[i],(y-roiTop)*roi.width,roi.width)
                                count[i]+=roi.width
                            }
                        }
                        activeY+=rows
                    },bandRows=96)
                    val pub=ExportPerf.record(perf){io.publish(u,"P5-Koch-mixed-"+key+".jpg",recipe.copy(photoCrop=crop),null,
                        { android.util.Log.i("NLinkEditorOriginal","mixed whole warning "+backend+"/"+key+" "+it) },{})}
                    check(activeY==oc.height&&rois.indices.all{count[it]==collected[it].size})
                    val shaderUsed=Regex("gpuColorPostBands=([1-9][0-9]*)").containsMatchIn(perf.describe())
                    check(shaderUsed==(useGpu&&(key=="local"||key=="combined"))) {"Requested "+backend+" but actual "+perf.describe()}
                    val size=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    resolver.openInputStream(pub)!!.use{android.graphics.BitmapFactory.decodeStream(it,null,size)}
                    check(size.outWidth==oc.width&&size.outHeight==oc.height)
                    val actual=rois.map{box->
                        when(key){
                            "combined"->MixedOriginalRegion.read(box,ex,recipe,session,reader::read,useGpu,experimentalCpuExif6=ex6,
                                experimentalTwoRadial=doubleRadial){}.use{
                                packed(box,it.plan.uprightHalo,it.bitmap)}
                            "local"->if(useGpu)reader.read(box,16){}.use{
                                packed(box,it.plan.uprightHalo,it.bitmap).also{ pix ->
                                    MixedOriginalRegion.gpuTone(pix,w,h,box,recipe){}
                                }
                            }else reader.read(box,16){}.use{
                                packed(box,it.plan.uprightHalo,it.bitmap).also { pix->
                                    LocalDevelop.maskGeometricRegion(pix,box,w,h,recipe.photoLocal.masks){}
                                }
                            }
                            else->reader.read(box,16){}.use{tile->
                                val halo=tile.plan.uprightHalo
                                val ref=if(key=="person")session.render(tile.bitmap,
                                    com.nikonlink.portrait.api.RectPx(halo.l,halo.t,halo.width,halo.height),layer){}else tile.bitmap
                                try{packed(box,halo,ref)}finally{if(tile.bitmap!==ref)ref.recycle()}
                            }
                        }
                    }
                    when(key){
                        "neutral"->{neutralTarget=collected[0];neutralControl=collected[2]}
                        "person"->{personTarget=collected[0]
                            val zero=requireNotNull(neutralTarget)
                            people=zero.indices.count{collected[0][it]!=zero[it]}}
                        "local"->{val zero=requireNotNull(neutralTarget)
                            tonePixels=zero.indices.count{collected[0][it]!=zero[it]}}
                        "combined"->{val zero=requireNotNull(neutralTarget);val pose=requireNotNull(personTarget)
                            shared=zero.indices.count{pose[it]!=zero[it]&&collected[0][it]!=pose[it]}}
                    }
                    if(key!="neutral"){
                        val zeroC=requireNotNull(neutralControl)
                        changedControl+=zeroC.indices.count{collected[2][it]!=zeroC[it]}
                    }
                    reports.add("case="+key+" uri="+pub+" full="+oc.width+"x"+oc.height+" profile="+perf.describe())
                    for(i in rois.indices){
                        var differs=0;var worst=0;var first=""
                        for(j in actual[i].indices){
                            val a=actual[i][j];val z=collected[i][j]
                            if(a!=z){
                                differs++
                                if(first.isEmpty())first="("+(rois[i].l+j%rois[i].width)+","+(rois[i].t+j/rois[i].width)+") ROI="+a.toUInt().toString(16)+" full="+z.toUInt().toString(16)
                                for(sh in listOf(0,8,16)){
                                    worst=maxOf(worst,kotlin.math.abs((a ushr sh and 255)-(z ushr sh and 255)))
                                }
                            }
                        }
                        if(differs!=0)exact=false
                        summaries.add(key+"/"+i+" pixels="+actual[i].size+" different="+differs+" max="+worst+" first="+first)
                    }
                    android.util.Log.i("NLinkEditorOriginal","MIXED progress "+key+" "+summaries.takeLast(3).joinToString(" "))
                }
                b.putString("wholeEvidence",reports.joinToString("\n"))
                b.putString("stream","P5 MIXED ORIGINAL "+(if(exact&&people>100&&tonePixels>100&&shared>100&&changedControl==0)"PASS" else "DIFFERENCE")+
                    " backend="+backend+" selected="+right.id+" control="+(far?.id?:"remote")+" faces="+faces.size+" selectedPixels="+people+
                    " localPixels="+tonePixels+" shared="+shared+" controlChanged="+changedControl+"\n"+summaries.joinToString("\n"))
            }
        }
        check(PortraitHost.digest(targetContext,u){}==sourceSha)
    }

    private fun jpeg09OrdinaryExport(b:Bundle){
        val name=checkNotNull(args.getString("fixture"))
        require(name.matches(Regex("r09-[a-z0-9-]{1,35}[.]jpg")))
        val expected=checkNotNull(args.getString("expected")).split("x").map(String::toInt)
        val u=input(name)
        val sha=PortraitHost.digest(targetContext,u){}
        val store=inst("finishStoreProvider",FinishStore::class.java)
        val stamps=java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.ConcurrentHashMap<String,Long>>()
        val seen=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        RapidPreviewLab.probe={seen.add(it)}
        val host=reviewGallery()
        val resolver=targetContext.contentResolver
        val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        fun saves()=checkNotNull(resolver.query(collection,arrayOf("_id"),
            "relative_path LIKE ? AND is_pending=0",arrayOf("%NLinkStudio%"),null)).use{rs->
            buildSet<Long>{while(rs.moveToNext())add(rs.getLong(0))}
        }
        val before=saves()
        store.exportTimingFixture={ticket,key,ns->
            if(ticket.startsWith("gallery-copy:")||ticket.startsWith("manual:"))
                stamps.computeIfAbsent(ticket){java.util.concurrent.ConcurrentHashMap()}.putIfAbsent(key,ns)
        }
        try{
            runOnMainSync{host.openEditor(u)}
            await("No full preview from the synthetic original",18000){seen.any{it.origin==u.toString()&&it.kind=="gallery"}}
            reviewTapLabel("分享与导出",allowScroll=true)
            var attempts=0
            while(reviewExactly("原图尺寸")==null&&attempts<3){
                // Only before the final JPEG touch. An unstable menu dismissal
                // cannot count as a failed render or cause a duplicate export.
                if(attempts>0&&reviewExactly("导出为…")==null)
                    reviewStableGalleryTap("分享与导出")
                reviewStableGalleryTap("导出为…")
                val deadline=SystemClock.uptimeMillis()+1150
                while(reviewExactly("原图尺寸")==null&&SystemClock.uptimeMillis()<deadline)Thread.sleep(65)
                attempts++
            }
            check(reviewExactly("原图尺寸")!=null){"Export-as menu never produced real size controls after "+attempts+" touches "+reviewSummary()}
            reviewStableGalleryTap("原图尺寸")
            val estimate="预计输出 "+expected[0]+" × "+expected[1]+" 像素"
            await("Preview does not promise actual original dimensions: "+estimate,15000){
                reviewNodes().any{it.text?.toString()==estimate}
            }
            val label=reviewStableGalleryTap("导出 JPEG")
            var rows=emptySet<Long>()
            await("Normal Gallery original-size JPEG not published",200000){rows=saves()-before;rows.isNotEmpty()}
            check(rows.size==1)
            val dst=android.content.ContentUris.withAppendedId(collection,rows.single())
            val shape=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            checkNotNull(resolver.openInputStream(dst)).use{android.graphics.BitmapFactory.decodeStream(it,null,shape)}
            check(listOf(shape.outWidth,shape.outHeight)==expected){ "actual "+shape.outWidth+"x"+shape.outHeight }
            val rows0=listOf("arrival_ns","queued_ns","claimed_ns","render_entered_ns","encoded_with_metadata_ns",
                "output_stream_closed_ns","published_ns","gallery_ready_ns")
            await("Product gallery queue did not close",16000){stamps.values.any{it.containsKey("gallery_ready_ns")}}
            val entry=stamps.entries.single{it.value.containsKey("gallery_ready_ns")}
            val values=rows0.map{checkNotNull(entry.value[it])}
            check(values.zipWithNext().all{(a,z)->a<=z})
            check(PortraitHost.digest(targetContext,u){}==sha)
            b.putString("stream","09 TRUE GALLERY JPEG "+estimate+" dst="+dst+" input="+u+" inputSha="+sha+
                " gestureUptime="+label+" ticket="+entry.key+" timing09=true "+
                rows0.zip(values).joinToString(" "){(key,value)->"$key=$value"})
        }finally{
            store.exportTimingFixture=null;RapidPreviewLab.probe=null
            runOnMainSync{host.finish()}
        }
    }

    private fun p5RegionEditorUi(b:Bundle){
        val name=args.getString("fixture")?:error("no source")
        val ordinaryMixed=args.getString("reviewMixedOrdinaryCpu")=="1"
        require(!ordinaryMixed||args.getString("reviewMixedBackend")==null)
        val mixed=ordinaryMixed||args.getString("reviewMixedBackend")!=null
        val portrait=mixed||args.getString("p5Selected")=="1"
        val u=args.getString("fixtureUri")?.let(Uri::parse)?:input(name)
        val io=FinishIo(targetContext)
        val store=inst("finishStoreProvider",FinishStore::class.java)
        var selectionProof=""
        var targetPoint:Pair<Int,Int>?=null
        val tiles=CopyOnWriteArrayList<EditorRegionGeometry.Box>()
        val capture=com.nikonlink.app.ui.processing.OriginalPixelsLab
        val mixPrefs=RapidPreviewLab.prefs(targetContext)
        val priorChoice=if(ordinaryMixed)mixPrefs.getString(MixedOriginalRegion.REVIEW_SAME_CPU,null)else null
        if(portrait){
            val d=io.editorPreviewSource(u,name,FinishRecipe()){}
            val alg=PortraitHost.algorithms.single{it.id=="textured"}
            val neutral=FinishRecipe(color=ColorLayer(portrait=PortraitLayer(alg.id,alg.revision,alg.modelPackSha256,
                1f,com.nikonlink.portrait.api.Target.ALL_RELIABLE)))
            val session=checkNotNull(io.portraitSession(u,name,neutral,d.sourceWidth,d.sourceHeight,d.originalOrientation,{},{}))
            try{
                val faces=session.faces
                check(faces.size>=4){"Public Koch expected several reliable faces"}
                fun center(rect:com.nikonlink.portrait.api.RectPx)=rect.left+rect.width*.5
                val selected=if(mixed)faces.maxBy{center(it.bounds)}
                    else faces.maxBy{ kotlin.math.abs(center(it.bounds)-d.sourceWidth*.5) }
                val control=faces.filter{it.id!=selected.id}.maxBy{kotlin.math.abs(center(it.bounds)-center(selected.bounds))}
                val layer=checkNotNull(neutral.color.portrait).copy(
                    target=com.nikonlink.portrait.api.Target.SELECTED_THIS_IMAGE,
                    selected=listOf(selected.id),selectedSource=session.frame.sourceSha256)
                val q=selected.bounds
                val w=d.sourceWidth;val h=d.sourceHeight
                val mask=LocalMask(LocalMaskKind.RADIAL,
                    start=LocalPoint((q.left-30).coerceAtLeast(0).toFloat()/(w-1),(q.top-30).coerceAtLeast(0).toFloat()/(h-1)),
                    end=LocalPoint((q.right.toInt()+30).coerceAtMost(w-1).toFloat()/(w-1),(q.bottom.toInt()+30).coerceAtMost(h-1).toFloat()/(h-1)),
                    exposure=.22f,feather=45f)
                val config=neutral.copy(color=neutral.color.copy(portrait=layer),
                    photoLocal=if(mixed)PhotoLocal(masks=listOf(mask))else PhotoLocal(),
                    export=if(ordinaryMixed)ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94) else neutral.export)
                if(mixed)check(d.originalOrientation==1&&MixedOriginalRegion.supports(config))
                var counts=0
                EditorJpegOriginal.open(targetContext.contentResolver,u,d.originalOrientation).use{reader->
                    fun probe(face:com.nikonlink.portrait.api.Face,wants:Boolean):Int{
                        val q=face.bounds
                        val region=EditorRegionGeometry.Box(q.left,q.top,q.right.toInt(),q.bottom.toInt())
                        return reader.read(region,0){}.use{base->
                            val other=session.render(base.bitmap,q,layer){}
                            try{
                                val a=IntArray(base.bitmap.width);val z=IntArray(base.bitmap.width)
                                var changed=0
                                for(y in 0 until base.bitmap.height){
                                    base.bitmap.getPixels(a,0,a.size,0,y,a.size,1)
                                    other.getPixels(z,0,z.size,0,y,z.size,1)
                                    changed+=a.indices.count{a[it]!=z[it]}
                                }
                                check((changed>0)==wants){"Unexpected selected/control region change "+face.id+" "+changed}
                                changed
                            }finally{if(other!==base.bitmap)other.recycle()}
                        }
                    }
                    counts=probe(selected,true);check(probe(control,false)==0)
                    targetPoint=(selected.bounds.left+selected.bounds.width/2) to
                        (selected.bounds.top+selected.bounds.height/2)
                }
                store.studio.save(sourceUri(u.toString()),config)
                selectionProof=" selected="+selected.id+" control="+control.id+" changedInSelected="+counts+" changedInControl=0"
            }finally{session.close();d.bitmap.recycle()}
        }
        val seen=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        RapidPreviewLab.probe={seen.add(it)}
        val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
        fun nodes(n:AccessibilityNodeInfo?):Sequence<AccessibilityNodeInfo> = sequence {
            if(n!=null){yield(n);for(i in 0 until n.childCount)yieldAll(nodes(n.getChild(i)))}
        }
        fun has(label:String)=nodes(uiAutomation.rootInActiveWindow).any{it.text?.toString()==label||it.contentDescription?.toString()==label}
        fun click(label:String){
            await("Normal UI control missing "+label,12_000){has(label)}
            val node=nodes(uiAutomation.rootInActiveWindow).first{it.text?.toString()==label||it.contentDescription?.toString()==label}
            var control:AccessibilityNodeInfo?=node
            repeat(5){
                if(control?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true)return
                control=control?.parent
            }
            val rect=android.graphics.Rect();node.getBoundsInScreen(rect)
            check(rect.width()>0&&rect.height()>0)
            uiAutomation.executeShellCommand("input tap "+rect.centerX()+" "+rect.centerY()).close()
        }
        capture.shown={uri,box,edited->if(uri==u&&edited==portrait)tiles.add(box)}
        try{
            runOnMainSync{host.openEditor(u)}
            await("Ordinary gallery did not show the source",16000){seen.any{it.origin==u.toString()&&it.kind=="gallery"}}
            val pinch=args.getString("p5Pinch")=="1"
            require(!pinch||!portrait)
            if(!pinch){
                click("更多操作")
                if(ordinaryMixed){
                    check(!has("查看原像素人像＋局部")){"Mixed combination must be off until the user chooses the source-bound CPU experiment"}
                    click("此类原像素查看与导出均用 CPU · 关闭")
                    check(mixPrefs.getString(MixedOriginalRegion.REVIEW_SAME_CPU,null)==PortraitHost.digest(targetContext,u){})
                }
                click(if(mixed)"查看原像素人像＋局部" else if(portrait)"查看原像素人像效果" else "查看原像素（不套用配方）")
            }else{
                val screen=host.resources.displayMetrics
                val cx=screen.widthPixels*.5f
                val cy=screen.heightPixels*.34f
                val props=Array(2){i->android.view.MotionEvent.PointerProperties().apply{
                    id=i;toolType=android.view.MotionEvent.TOOL_TYPE_FINGER
                }}
                fun stretch(){
                    val start=SystemClock.uptimeMillis()
                    fun inject(action:Int,n:Int,spread:Float){
                        val pt=Array(n){i->android.view.MotionEvent.PointerCoords().apply{
                            x=cx+if(i==0)-spread else spread;y=cy;pressure=1f;size=.12f
                        }}
                        val m=android.view.MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,n,
                            props.copyOfRange(0,n),pt,0,0,1f,1f,0,0,
                            android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                        try{check(uiAutomation.injectInputEvent(m,true))}finally{m.recycle()}
                    }
                    val step=screen.widthPixels*.33f
                    inject(android.view.MotionEvent.ACTION_DOWN,1,38f)
                    inject(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,38f)
                    for(i in 1..12){inject(android.view.MotionEvent.ACTION_MOVE,2,38f+(step-38f)*i/12);Thread.sleep(12)}
                    inject(android.view.MotionEvent.ACTION_POINTER_UP or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,step)
                    inject(android.view.MotionEvent.ACTION_UP,1,step)
                }
                stretch()
                Thread.sleep(250)
                if(tiles.isEmpty())stretch()
            }
            val label=if(mixed)"原像素 · 选中人像与局部（同后端对照）"
                else if(portrait)"原像素 · 人像配方" else "原像素 · 未套用配方"
            await("Original-detail tile never rendered in normal editor",22000){has(label)}
            await("Actual original viewport missing",5000){tiles.isNotEmpty()}
            val start=tiles.last()
            val width=host.resources.displayMetrics.widthPixels
            val height=host.resources.displayMetrics.heightPixels
            fun swipe(dx:Int,dy:Int){
                val picture=nodes(uiAutomation.rootInActiveWindow).firstOrNull{n->
                    n.contentDescription?.toString() in setOf("原图细节","人像细节")
                }
                val visual=android.graphics.Rect()
                picture?.getBoundsInScreen(visual)
                if(visual.width()<=0||visual.height()<=0)visual.set(0,height/6,width,height*3/4)
                val midX=visual.centerX();val midY=visual.centerY()
                val dX=dx.coerceIn(-visual.width()*3/4,visual.width()*3/4)
                val dY=dy.coerceIn(-visual.height()*2/3,visual.height()*2/3)
                uiAutomation.executeShellCommand("input swipe ${midX+dX/2} ${midY+dY/2} "+
                    "${midX-dX/2} ${midY-dY/2} 230").let{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use{script->script.readBytes()}}
                Thread.sleep(400)
            }
            val target=targetPoint
            if(target==null){
                swipe((start.width*2/5).coerceAtLeast(240),0)
                if(tiles.none{it!=start})swipe(0,-(start.height/3).coerceAtLeast(240))
            }
            else {
                repeat(14){
                    val roi=tiles.last()
                    if(target.first in roi.l until roi.r && target.second in roi.t until roi.b)return@repeat
                    val dx=target.first-(roi.l+roi.r)/2
                    val dy=target.second-(roi.t+roi.b)/2
                    if(kotlin.math.abs(dx)>kotlin.math.abs(dy))swipe(dx,0)else swipe(0,dy)
                }
                val roi=tiles.last()
                check(target.first in roi.l until roi.r && target.second in roi.t until roi.b){
                    "Actual zoomed viewport never reached the selected noncentral face: "+target+" / "+roi
                }
                selectionProof+=" actualSelectedCentre="+target
            }
            await("No second distinct actual ROI after a real pan",4500){tiles.any{it!=start}}
            check(has(label))
            if(ordinaryMixed){
                val resolver=targetContext.contentResolver
                val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                fun saves()=checkNotNull(resolver.query(collection,arrayOf("_id"),
                    "relative_path LIKE ? AND is_pending=0",arrayOf("%NLinkStudio%"),null)).use{rs->
                    buildSet<Long>{while(rs.moveToNext())add(rs.getLong(0))}
                }
                val before=saves()
                click("更多操作")
                click("退出原像素人像查看")
                click("分享与导出")
                click("快速保存副本")
                var written=emptySet<Long>()
                await("Normal CPU-matched Gallery quick save did not commit",160000){
                    written=saves()-before;written.isNotEmpty()
                }
                check(written.size==1)
                val out=android.content.ContentUris.withAppendedId(collection,written.single())
                val shape=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                checkNotNull(resolver.openInputStream(out)).use{android.graphics.BitmapFactory.decodeStream(it,null,shape)}
                check(shape.outWidth==7200&&shape.outHeight==6000)
                b.putString("ordinaryMixedSaved",out.toString())
                b.putString("ordinaryMixedTyped","source-bound CPU choice; normal Gallery More and Quick Save")
            }
            b.putString("stream","P5 ORIGINAL UI PASS source="+u+" raw="+name.endsWith(".nef",true)+
                " panel="+label+" gesturePinch="+pinch+" originalFirst="+start+" originalFinal="+tiles.last()+selectionProof)
        }finally{
            if(ordinaryMixed)mixPrefs.edit().apply{
                if(priorChoice==null)remove(MixedOriginalRegion.REVIEW_SAME_CPU)
                else putString(MixedOriginalRegion.REVIEW_SAME_CPU,priorChoice)
            }.commit()
            capture.shown=null;RapidPreviewLab.probe=null;runOnMainSync{host.finish()}
        }
    }

    private fun p5ExactAxisMasks(b:Bundle){
        val dimensions=listOf(1 to 1,71 to 59,520 to 433,6000 to 4000,5504 to 8256,8256 to 5504)
        val shapes=listOf(
            LocalMask(LocalMaskKind.LINEAR,opacity=64f,start=LocalPoint(.16f,.74f),end=LocalPoint(.85f,.26f)),
            LocalMask(LocalMaskKind.LINEAR,opacity=99f,invert=true,start=LocalPoint(.31f,.57f),end=LocalPoint(.31f,.57f)),
            LocalMask(LocalMaskKind.RADIAL,invert=true,opacity=51f,feather=27f,
                start=LocalPoint(.35f,.19f),end=LocalPoint(.78f,.87f)),
            LocalMask(LocalMaskKind.RADIAL,opacity=67f,feather=0f,start=LocalPoint(.1f,.5f),end=LocalPoint(.1f,.5f)))
        var n=0L
        var stock=0L
        var exact=0L
        for((w,h) in dimensions)for(m in shapes){
            val plan=checkNotNull(LocalCoverage.axes(m,w,h))
            val rows=minOf(97,h)
            for(top in listOf(0,h/3,(h-rows).coerceAtLeast(0)).distinct()){
                val len=minOf(rows,h-top)
                val t0=System.nanoTime()
                val ref=FloatArray(w*len){i->LocalCoverage.shape(m,(i%w).toFloat()/maxOf(w-1,1),
                    (top+i/w).toFloat()/maxOf(h-1,1),0f)}
                stock+=System.nanoTime()-t0
                val t1=System.nanoTime()
                val out=plan.rows(top,len){}
                exact+=System.nanoTime()-t1
                for(i in ref.indices)check(ref[i].toRawBits()==out[i].toRawBits()){
                    "Coverage differs kind="+m.kind+" "+w+"x"+h+" "+top+" at "+i+" "
                }
                n+=out.size
            }
        }
        b.putString("stream","P5 CPU EXACT COVERAGE BITS PASS values="+n+" scalarMs="+stock/1e6+
            " axesMs="+exact/1e6+" (operator only, not render/monitor performance)")
    }

    private fun p5ProxyTiers(b:Bundle){
        val io=FinishIo(targetContext)
        val name=args.getString("fixture")?:error("Missing tier photo")
        val uri=input(name)
        var baseline:Bitmap?=null
        val summary=ArrayList<String>()
        val h=MessageDigest.getInstance("SHA-256").digest("proxy-tier-lab".toByteArray())
            .joinToString(""){"%02x".format(it)}
        try{
            for(edge in listOf(1280,1600,2048,2560)){
                val before=android.os.Debug.getPss()
                var n=SystemClock.elapsedRealtime()
                val d=io.probeEditorProxyTier(uri,name,edge)
                val decodeMs=SystemClock.elapsedRealtime()-n
                val file=File.createTempFile("p5-tier-",".p5",targetContext.cacheDir)
                try{
                    n=SystemClock.elapsedRealtime()
                    java.io.FileOutputStream(file).use{EditorProxyCodec.write(it,h,d)}
                    val writeMs=SystemClock.elapsedRealtime()-n
                    n=SystemClock.elapsedRealtime()
                    val round=EditorProxyCodec.read(file,h,uri){}
                    val read=SystemClock.elapsedRealtime()-n
                    try{check(p5Signature(round)==p5Signature(d))}finally{round.bitmap.recycle()}
                    if(baseline==null)baseline=d.bitmap.copy(Bitmap.Config.ARGB_8888,false)
                    val ref=requireNotNull(baseline)
                    val scaled=Bitmap.createScaledBitmap(d.bitmap,ref.width,ref.height,true)
                    var sum=0L;var max=0;var changed=0L
                    try{
                        val a=IntArray(ref.width);val q=IntArray(ref.width)
                        for(y in 0 until ref.height){
                            ref.getPixels(a,0,a.size,0,y,a.size,1)
                            scaled.getPixels(q,0,q.size,0,y,q.size,1)
                            for(x in a.indices){
                                if(a[x]!=q[x])changed++
                                for(k in 0..2){
                                    val shift=(k*8);val diff=kotlin.math.abs((a[x] ushr shift and 255)-(q[x] ushr shift and 255))
                                    max=maxOf(max,diff);sum+=diff
                                }
                            }
                        }
                    }finally{if(scaled!==d.bitmap)scaled.recycle()}
                    summary.add("edge=$edge grid="+d.bitmap.width+"x"+d.bitmap.height+
                        " bytes="+file.length()+" decodeMs=$decodeMs writeMs=$writeMs readMs=$read"+
                        " pssBeforeKiB=$before pssAfterKiB="+android.os.Debug.getPss()+
                        " vs1280Changed=$changed max=$max mae="+sum.toDouble()/(ref.width*ref.height*3))
                }finally{file.delete();d.bitmap.recycle()}
            }
        }finally{baseline?.recycle()}
        b.putString("stream","P5 PROXY TIER PASS "+summary.joinToString(" ; "))
    }

    private fun p5ProxyGalleryTimeline(b:Bundle){
        val files=requireNotNull(args.getString("fixtures")).split(",")
        require(files.isNotEmpty()&&files.size<=20)
        val proxy=FinishIo(targetContext).editorProxy
        val state=targetContext.getSharedPreferences("p5-proof-inputs",0)
        if(args.getString("clear")=="1"){proxy.clearOrdinary();proxy.setEnabled(true)}
        val cold=args.getString("p5TimelinePhase")=="cold"
        val fileUris=files.map{ f->
            if(cold)Uri.parse(checkNotNull(state.getString("uri:"+f,null)))else input(f)
        }
        val frames=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        RapidPreviewLab.probe={frames.add(it)}
        val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
        val trace=ArrayList<String>()
        try{
            for((i,src) in fileUris.withIndex()){
                val f=files[i]
                val before=proxy.usage().first
                if(cold){
                    val io=FinishIo(targetContext)
                    val restored=proxy.open(src,io.contextNameForTest(src),FinishRecipe(),{}){
                        error("Cold process missed persistent disk cache "+f)
                    }
                    try{check(p5Signature(restored)==state.getString("signature:"+f,null))}
                    finally{restored.bitmap.recycle()}
                }
                val t=System.nanoTime()
                runOnMainSync{host.openEditor(src)}
                await("No matching real displayed frame "+f,18000){
                    frames.any{it.kind=="gallery"&&it.origin==src.toString()&&it.nowNs>=t}
                }
                val a=frames.first{it.kind=="gallery"&&it.origin==src.toString()&&it.nowNs>=t}
                val first=(a.nowNs-t)/1e6
                if(!cold){
                    await("Photo proxy not persisted "+f,23000){proxy.usage().first>before}
                    val io=FinishIo(targetContext)
                    val cached=proxy.open(src,io.contextNameForTest(src),FinishRecipe(),{}) {
                        error("Moved off gallery but disk proxy not restorable "+f)
                    }
                    val signature=try{p5Signature(cached)}finally{cached.bitmap.recycle()}
                    check(state.edit().putString("uri:"+f,src.toString()).putString("signature:"+f,signature).commit())
                }
                trace.add("fixture="+f+" visibleMs="+first+" cacheBytes="+proxy.usage().first+" persisted=true")
            }
            if(!cold&&fileUris.size>=2){
                val src=fileUris.first();val t=System.nanoTime()
                runOnMainSync{host.openEditor(src)}
                await("Gallery failed exact A after other original",16000){
                    frames.any{it.kind=="gallery"&&it.origin==src.toString()&&it.nowNs>=t}
                }
                val a=frames.first{it.kind=="gallery"&&it.origin==src.toString()&&it.nowNs>=t}
                trace.add("A-to-many-to-A firstMs="+(a.nowNs-t)/1e6+" captured="+src)
            }
        }finally{RapidPreviewLab.probe=null;runOnMainSync{host.finish()}}
        b.putString("stream","P5 CORPUS UI PASS cold="+cold+" entries="+trace.joinToString("\n"))
    }

    private fun p5ProxyProof(b:Bundle){
        val fixture=args.getString("fixture")?:error("Missing P5 fixture")
        val mode=args.getString("entry")?:error("No P5 mode")
        val raw=fixture.endsWith(".nef",true)
        val io=FinishIo(targetContext);val proxy=io.editorProxy
        val state=targetContext.getSharedPreferences("p5-proof-inputs",0)
        val recipe=FinishRecipe()
        val uri=if(mode=="p5-proxy-seed")input(fixture)else Uri.parse(checkNotNull(state.getString("uri:"+fixture,null)))
        val name=io.contextNameForTest(uri)
        if(mode=="p5-proxy-seed"){
            val before=proxy.usage().first
            proxy.setEnabled(false)
            val original=io.editorPreviewSource(uri,name,recipe){ }
            val expected=try{p5Signature(original)}finally{original.bitmap.recycle()}
            proxy.setEnabled(true)
            val start=SystemClock.elapsedRealtime()
            val fresh=io.editorPreviewSource(uri,name,recipe){ }
            val cold=SystemClock.elapsedRealtime()-start
            try{check(p5Signature(fresh)==expected)}finally{fresh.bitmap.recycle()}
            await("Persistent proxy never published",22000){proxy.usage().first>before}
            check(state.edit().putString("uri:"+fixture,uri.toString()).putString("signature:"+fixture,expected).commit())
            b.putString("stream","P5 PROXY SEED PASS raw=$raw firstDecodeMs=$cold storedBytes="+(proxy.usage().first-before))
        }else{
            val expected=checkNotNull(state.getString("signature:"+fixture,null))
            val start=SystemClock.elapsedRealtime()
            val restored=proxy.open(uri,name,recipe,{}) { error("Original decoder was invoked on actual persistent cache hit") }
            val hot=SystemClock.elapsedRealtime()-start
            try{check(p5Signature(restored)==expected)}finally{restored.bitmap.recycle()}
            val seen=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
            RapidPreviewLab.probe={seen.add(it)}
            val host=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
            try{
                val uiStart=System.nanoTime()
                runOnMainSync{host.openEditor(uri)}
                await("Ordinary gallery editor never presented cached input",15000){
                    seen.any{it.origin==uri.toString()&&it.kind=="gallery"}
                }
                val ms=(seen.first{it.origin==uri.toString()&&it.kind=="gallery"}.nowNs-uiStart)/1_000_000.0
                b.putString("stream","P5 PROXY COLD REOPEN PASS raw=$raw sourceDecodes=0 restoreMs=$hot visibleMs=$ms signature=$expected")
            }finally{RapidPreviewLab.probe=null;runOnMainSync{host.finish()}}
        }
        b.putString("sourceUri",uri.toString())
    }

    private fun reviewNodes():List<AccessibilityNodeInfo> {
        fun walk(n:AccessibilityNodeInfo?):Sequence<AccessibilityNodeInfo> = sequence {
            if(n!=null){yield(n);for(i in 0 until n.childCount)yieldAll(walk(n.getChild(i)))}
        }
        return walk(uiAutomation.rootInActiveWindow).filter{it.isVisibleToUser}.toList()
    }
    private fun reviewExactly(label:String)=reviewNodes().firstOrNull{
        it.isEnabled&&(it.text?.toString()==label||it.contentDescription?.toString()==label)
    }
    private fun reviewSummary()=reviewNodes().mapNotNull{it.text?.toString()?:it.contentDescription?.toString()}.distinct().take(30).joinToString("|")
    private fun reviewBounds(n:AccessibilityNodeInfo)=android.graphics.Rect().also{n.getBoundsInScreen(it)}
    private fun reviewSend(down:Long,action:Int,x:Float,y:Float) {
        val event=android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
        try{check(uiAutomation.injectInputEvent(event,false)){"MotionEvent rejected action=$action"}}
        finally{event.recycle()}
    }
    private fun reviewTap(rect:android.graphics.Rect):Pair<Long,Long> {
        check(!rect.isEmpty)
        val down=SystemClock.uptimeMillis()
        val downNs=System.nanoTime()
        reviewSend(down,0,rect.exactCenterX(),rect.exactCenterY())
        Thread.sleep(22)
        val upNs=System.nanoTime()
        reviewSend(down,1,rect.exactCenterX(),rect.exactCenterY())
        return downNs to upNs
    }
    private fun dismissAndroidFullscreenTutorial() {
        val tutorial=reviewExactly("Viewing full screen")?:reviewExactly("正在全屏查看")?:return
        val ok=reviewExactly("Got it")?:reviewExactly("知道了")?:return
        if(ok.packageName?.toString()!=tutorial.packageName?.toString())return
        reviewTap(reviewBounds(ok));Thread.sleep(180)
    }
    private fun reviewSwipe(box:android.graphics.Rect,vertical:Boolean,forward:Boolean){
        val down=SystemClock.uptimeMillis()
        val x=box.exactCenterX()
        val y=box.exactCenterY()
        val left=box.left+box.width()*.18f; val right=box.right-box.width()*.18f
        val top=box.top+box.height()*.18f; val bottom=box.bottom-box.height()*.18f
        for(i in 0..12) {
            val q=(if(forward)i else 12-i)/12f
            val action=if(i==0)0 else if(i==12)1 else 2
            reviewSend(down,action,if(vertical)x else right+(left-right)*q,if(vertical)bottom+(top-bottom)*q else y)
            Thread.sleep(16)
        }
    }
    private fun reviewTapLabel(label:String,allowScroll:Boolean=false):Pair<Long,Long> {
        repeat(27){ i->
            dismissAndroidFullscreenTutorial()
            reviewExactly(label)?.let{node->
                val box=reviewBounds(node)
                // Media labels belong to an actual touchable tile. Don't hit its
                // clipped bottom edge under the main navigation dock.
                val usable=if(label.startsWith("rapid-")) {
                    val root=uiAutomation.rootInActiveWindow?.let(::reviewBounds)
                    root!=null&&box.height()>=32&&box.exactCenterY()>root.top+150&&
                        box.exactCenterY()<root.bottom-170
                }else true
                if(usable)return reviewTap(box)
            }
            if(allowScroll) {
                val parents=reviewNodes().filter{n->n.isScrollable}.reversed()
                parents.any{n->n.performAction(if(i<13)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)}
            }
            Thread.sleep(if(allowScroll)150 else 65)
        }
        error("No exact visible control [$label], UI="+reviewSummary())
    }
    private fun reviewStableGalleryTap(label:String):Pair<Long,Long>{
        var prior:android.graphics.Rect?=null
        var window=-1
        var orderedSince=0L
        val end=SystemClock.uptimeMillis()+5000
        while(SystemClock.uptimeMillis()<end){
            val n=reviewExactly(label)?.takeIf{it.packageName?.toString()==targetContext.packageName}
            val now=SystemClock.uptimeMillis()
            val box=n?.let(::reviewBounds)
            if(n!=null&&box!=null&&!box.isEmpty){
                if(prior==box&&window==n.windowId){
                    if(now-orderedSince>=180L)return reviewTap(box)
                }else{prior=box;window=n.windowId;orderedSince=now}
            }else{prior=null;window=-1;orderedSince=0L}
            Thread.sleep(70)
        }
        error("No stable visible control ["+label+"] "+reviewSummary())
    }
    private fun reviewBack() {
        val down=SystemClock.uptimeMillis()
        for(i in 0..1)check(uiAutomation.injectInputEvent(
            android.view.KeyEvent(down,SystemClock.uptimeMillis(),i,android.view.KeyEvent.KEYCODE_BACK,0),true))
    }
    private fun reviewGallery():MainActivity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        .putExtra(MainActivity.EXTRA_OPEN_TAB,MainActivity.TAB_ALBUM)) as MainActivity
    private fun reviewSame(origin:Uri, expected:Uri):Boolean {
        if(origin==expected)return true
        if(origin.authority!="media"||expected.authority!="media"
           ||origin.pathSegments.firstOrNull()!=expected.pathSegments.firstOrNull())return false
        return runCatching{android.content.ContentUris.parseId(origin)==android.content.ContentUris.parseId(expected)}.getOrDefault(false)
    }
    private fun reviewProgress(name:String,rows:org.json.JSONArray,b:Bundle,key:String) {
        val text=rows.toString()
        b.putString(key,text)
        // Write only after timing; allow checking partial real results after interruption.
        val out=File(targetContext.filesDir,"review04-checkpoints")
        if(out.isDirectory||out.mkdirs()){
            val pending=File(out,name+".pending")
            pending.writeText(text)
            android.system.Os.rename(pending.path,File(out,name+".json").path)
        }
    }
    private fun reviewProxyClicks(b:Bundle) {
        val cases=requireNotNull(args.getString("fixtures")).split(",")
        require(cases.size in 1..20&&cases.distinct().size==cases.size)
        val stage=args.getString("reviewPhase")?:error("reviewPhase missing")
        require(stage in setOf("seed","reuse","restart","sha-after"))
        val state=targetContext.getSharedPreferences("review04-a-proxy-receipts",0)
        val folder=if(stage=="seed")"Pictures/Review04A-"+System.nanoTime().toString().also{
            check(state.edit().putString("test-folder","Pictures/Review04A-"+it).commit())
        }else requireNotNull(state.getString("test-folder",null)){"Missing folder selected in the real seed pass"}
        val receipts=cases.map{f->
            val uri=if(stage=="seed"){
                val u=input(f,folder);check(state.edit().putString("media-"+f,u.toString()).commit());u
            }else Uri.parse(requireNotNull(state.getString("media-"+f,null)){"Missing staged source $f"})
            Triple(f,uri,FinishIo(targetContext).contextNameForTest(uri))
        }
        if(stage=="sha-after"){
            for((f,uri,_) in receipts) {
                val observed=requireNotNull(targetContext.contentResolver.openInputStream(uri)).use{src->
                    val md=MessageDigest.getInstance("SHA-256");val buf=ByteArray(262144)
                    var consumed=0L
                    while(true){val count=src.read(buf);if(count<0)break;md.update(buf,0,count);consumed+=count}
                    consumed.toString()+":"+md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                }
                b.putString("postTimingOriginal:"+f,observed)
            }
            return
        }
        val frames=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        val opens=CopyOnWriteArrayList<EditorOpenTelemetry.Open>()
        val traces=org.json.JSONArray()
        val publishes=CopyOnWriteArrayList<Pair<Uri,Boolean>>()
        EditorProxyLab.aliasResult={uri,published->publishes.add(uri to published)}
        RapidPreviewLab.probe={frames.add(it)}
        // Do not replace or request the audited original LibRaw JNI in A.
        EditorOpenTelemetry.traceNative=false
        EditorOpenTelemetry.observer={opens.add(it)}
        var host=reviewGallery()
        var galleryReentry=0
        try {
            fun showFolder(){
                await("Album controls not loaded",30000){reviewExactly("设备照片")!=null}
                reviewTapLabel("设备照片")
                if(args.getString("reviewFolderLocator")=="1"){
                    reviewTapLabel("本地文件夹")
                    reviewTapLabel(folder.substringAfterLast('/'),true)
                    await("Expected isolated rendered folder not selected",5000){
                        reviewExactly(folder.substringAfterLast('/'))!=null||reviewExactly(receipts.last().third)!=null
                    }
                }
            }
            showFolder()
            // New MediaStore items are shown newest first. Feed 20 originals through one real
            // Activity/process, then revisit the first after a trip through the rest.
            val ordered=receipts.asReversed()
            val sequence=if(stage=="seed"&&ordered.size==20)ordered+ordered.first()else ordered
            for((index,slot) in sequence.withIndex()) {
                val (f,src,name)=slot
                val revisiting=index==ordered.size
                var touch=reviewTapLabel(name,true)
                // A partially revealed tile can still be settling after a grid scroll.
                // Only repeat if absolutely no editor Canvas / source request / toolbar
                // arrived. Count repeats separately, never silently improve timing.
                var retries=0
                val observe=SystemClock.elapsedRealtime()+1400L
                while(SystemClock.elapsedRealtime()<observe&&
                    opens.none{it.beginNs>=touch.first&&reviewSame(it.uri,src)}&&
                    frames.none{it.nowNs>=touch.second&&reviewSame(Uri.parse(it.origin),src)}&&
                    reviewExactly("返回图库")==null)Thread.sleep(80)
                if(reviewExactly("设备照片")!=null&&reviewExactly("返回图库")==null&&
                    opens.none{it.beginNs>=touch.first&&reviewSame(it.uri,src)}&&
                    frames.none{it.nowNs>=touch.second&&reviewSame(Uri.parse(it.origin),src)}){
                    touch=reviewTapLabel(name,true);retries++
                }
                val (down,up)=touch
                val until=SystemClock.elapsedRealtime()+30_000L
                var first:RapidPreviewLab.Frame?=null
                var readyNs:Long?=null
                while(SystemClock.elapsedRealtime()<until) {
                    if(first==null)first=frames.firstOrNull{
                        it.kind=="gallery"&&it.nowNs>=up&&reviewSame(Uri.parse(it.origin),src)&&it.width>0&&it.height>0
                    }
                    // A disabled/unbound slider or a stale earlier Canvas cannot make this ready.
                    if(first!=null&&readyNs==null) {
                        val edits=RapidPreviewLab.edits
                        if((edits?.kind=="gallery"&&edits.origin?.let{reviewSame(Uri.parse(it),src)}==true)
                            || reviewExactly("编辑")!=null)readyNs=System.nanoTime()
                    }
                    if(first!=null&&readyNs!=null)break
                    Thread.sleep(12)
                }
                val a=checkNotNull(first){"No observed Canvas for "+f+" UI="+reviewSummary()}
                val ready=checkNotNull(readyNs){"Canvas appeared without an enabled editor: "+f}
                val reads=opens.filter{it.beginNs>=down&&it.endNs<=a.nowNs&&reviewSame(it.uri,src)}
                check(reads.isNotEmpty()){"No real underlying request for "+f}
                check(reads.any{it.result=="ready"})
                val ns=reads.sumOf{it.nativeLogicalSourceBytes?:0L}
                val tracedNative=reads.all{it.nativeLogicalSourceBytes!=null}
                val row=org.json.JSONObject().put("fixture",f).put("format",if(f.endsWith(".NEF",true))"NEF" else "JPEG")
                    .put("sourcePath","ordinary-device-gallery-motion-event")
                    .put("stage",if(revisiting)"same-process-revisit" else stage).put("pid",android.os.Process.myPid())
                    .put("clickRetries",retries).put("galleryActivityReentriesBeforeClick",galleryReentry)
                    .put("downToVisibleMs",(a.nowNs-down)/1e6).put("upToVisibleMs",(a.nowNs-up)/1e6)
                    .put("upToEditableObservedMs",(ready-up)/1e6).put("readyPollDelayMs",12)
                    .put("visible",a.width.toString()+"x"+a.height).put("canvasRoute",a.route)
                    .put("nativeDiagnostic",EditorOpenTelemetry.traceNative)
                    .put("proxy",reads.map{it.proxy}.distinct().joinToString(","))
                    .put("sourceRequestCount",reads.size)
                    .put("identityBytes",reads.sumOf{it.identityReads})
                    .put("javaDecodeBytes",reads.sumOf{it.javaDecodeReads})
                    .put("javaSkippedBytesUncounted",reads.sumOf{it.javaSkipped})
                    .put("rawStagingBytes",reads.sumOf{it.rawStagingReads})
                    .put("libRawProbeCalls",reads.sumOf{it.rawProbeCalls})
                    .put("libRawDevelopCalls",reads.sumOf{it.rawDevelopCalls})
                    .put("nativeOriginalBytes",if(tracedNative)ns else org.json.JSONObject.NULL)
                    .put("rawMode",reads.map{it.rawMode}.distinct().joinToString(","))
                traces.put(row)
                reviewProgress("proxy-"+stage,traces,b,"reviewProxyRows")
                if(index+1<sequence.size){
                    dismissAndroidFullscreenTutorial()
                    // A single real navigation tap first. Never burst hardware Back:
                    // after a successful switch that can close the Activity entirely.
                    val back=reviewExactly("返回图库")
                    if(back!=null)reviewTap(reviewBounds(back)) else reviewBack()
                    var bound=SystemClock.elapsedRealtime()+3800L
                    while(reviewExactly("设备照片")==null&&SystemClock.elapsedRealtime()<bound)Thread.sleep(110)
                    if(reviewExactly("设备照片")==null&&reviewExactly("返回图库")!=null){
                        reviewTapLabel("返回图库")
                        bound=SystemClock.elapsedRealtime()+3800L
                        while(reviewExactly("设备照片")==null&&SystemClock.elapsedRealtime()<bound)Thread.sleep(110)
                    }
                    if(reviewExactly("设备照片")==null) {
                        // Recover gallery Activity only, without opening the source or
                        // restarting the app process. Mark it as a navigation recovery.
                        galleryReentry++
                        runOnMainSync { host.finish() }
                        host=reviewGallery()
                        await("Gallery reentry failed after "+f+" UI="+reviewSummary(),16000){reviewExactly("设备照片")!=null}
                        showFolder()
                    }
                }
            }
            // Observe asynchronous cache publications after the whole click sequence. This
            // never runs before a scored image or reads a proxy, original or SHA.
            if(stage=="seed"){
                val limit=SystemClock.elapsedRealtime()+10000L
                while(SystemClock.elapsedRealtime()<limit&&publishes.size<receipts.size)Thread.sleep(100)
                b.putString("proxyDurabilityAfterAllClicks","callbacks="+publishes.size+
                    " committed="+publishes.count{it.second}+" uploads=false")
            }
        }finally{
            EditorProxyLab.aliasResult=null
            EditorOpenTelemetry.observer=null
            EditorOpenTelemetry.traceNative=false
            RapidPreviewLab.probe=null
            RapidPreviewLab.edits=null
            runOnMainSync{host.finish()}
        }
    }
    private fun FinishIo.contextNameForTest(uri:Uri)=targetContext.contentResolver.query(uri,arrayOf("_display_name"),null,null,null)
        ?.use{if(it.moveToFirst())it.getString(0) else null}?:error("Unknown media display name")

    @Suppress("DEPRECATION")
    private fun jpegGuideBandOracle(out:android.os.Bundle) {
        val fixture=File(targetContext.filesDir,"nlink-gpu-fixtures/r09-nasa-real24.jpg")
        require(fixture.isFile)
        val photoLut=File(targetContext.filesDir,"rapid-fixtures/slay-04-film.cube")
        require(com.nikonlink.app.camera.gallery.studio.finish.FinishJson.sha256(photoLut.readBytes())==
            "d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738")
        val work=File(targetContext.filesDir,"jpeg-guide-oracle-"+android.os.SystemClock.elapsedRealtimeNanos())
        check(work.mkdir());out.putString("jpegGuideDirectory",work.name)
        val slice=File(work,"real-original-pixels-slice.jpg")
        val w=768;val h=3072
        val sRgb=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        val opts=android.graphics.BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=sRgb}
        fixture.inputStream().use{stream->
            val d=checkNotNull(android.graphics.BitmapRegionDecoder.newInstance(stream,false))
            try{
                check(d.width>=w&&d.height>=h)
                val x=(d.width-w)/2;val y=(d.height-h)/2
                val pixels=checkNotNull(d.decodeRegion(android.graphics.Rect(x,y,x+w,y+h),opts))
                try{
                    slice.outputStream().use{check(pixels.compress(Bitmap.CompressFormat.JPEG,98,it))}
                    out.putString("jpegGuideSourceCrop","left=$x top=$y w=$w h=$h no resize")
                }finally{pixels.recycle()}
            }finally{d.recycle()}
        }
        val source=checkNotNull(android.graphics.BitmapFactory.decodeFile(slice.absolutePath,opts))
        check(source.width==w&&source.height==h&&source.colorSpace?.isSrgb==true)
        fun read(top:Int,bottom:Int)=Bitmap.createBitmap(source,0,top,w,bottom-top)
        fun sha(f:File):String{
            val d=MessageDigest.getInstance("SHA-256")
            f.inputStream().use{it.copyTo(object:java.io.OutputStream(){
                override fun write(b:Int){d.update(b.toByte())}
                override fun write(a:ByteArray,lo:Int,n:Int){d.update(a,lo,n)}
            })}
            return d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        }
        val parentSha=sha(fixture)
        check(parentSha=="15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279")
        out.putString("jpegGuideNativePhotoParentSha",parentSha)
        fun report(gold:IntArray,got:IntArray,rows:Int):org.json.JSONObject {
            val histogram=LongArray(256)
            var outOfBand=0L
            var onSeam=0L
            var offSeam=0L
            var signed=0L
            var maxSeam=0
            var maxNonSeam=0
            for(y in 0 until h)for(x in 0 until w){
                val k=y*w+x
                val offset=y%rows
                val seam=(y>=rows&&offset<2)||(y+rows-offset<h&&offset>=rows-2)
                for(ch in 0..2){
                    val shift=16-8*ch
                    val delta=((got[k] ushr shift) and 255)-((gold[k] ushr shift) and 255)
                    val d=kotlin.math.abs(delta)
                    histogram[d]++
                    signed+=delta
                    if(d>1)outOfBand++
                    if(d>0)if(seam){onSeam++;maxSeam=maxOf(maxSeam,d)}else{offSeam++;maxNonSeam=maxOf(maxNonSeam,d)}
                }
            }
            return org.json.JSONObject().put("channels",histogram.sum()).put("equal",histogram[0])
                .put("changed",histogram.sum()-histogram[0]).put("over1",outOfBand)
                .put("max",histogram.indexOfLast{it>0}).put("signedSum",signed)
                .put("twoRowSeamChanged",onSeam).put("twoRowSeamMax",maxSeam)
                .put("interiorChanged",offSeam).put("interiorMax",maxNonSeam)
        }
        val color=ColorLayer(source=ColorSource.CUBE,cubePath=photoLut.absolutePath,cubeSha256=sha(photoLut))
        val controls=org.json.JSONArray()
        try {
            for(useGuide in listOf(false,true)) {
                val basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,
                    highlights=if(useGuide)-43f else 0f,shadows=if(useGuide)48f else 0f)
                val picked=color.copy(adjust=Adjust(basic=basic))
                val reference=ColorPipeline.baseTransform(picked)(source)
                val gold=IntArray(w*h)
                try{reference.getPixels(gold,0,w,0,0,w,h)}finally{if(reference!==source)reference.recycle()}
                for(rows in listOf(48,96)) {
                    val got=IntArray(w*h)
                    var next=0
                    val file=File(work,if(useGuide)"hs-"+rows+".jpg" else "control-"+rows+".jpg")
                    val t=ExportPerf.Trace("A",scanline={a,width,n->
                        check(width==w&&n>0&&next+n<=h&&a.size==w*n);System.arraycopy(a,0,got,next*w,a.size)
                        next+=n
                    },bandRows=rows)
                    val result=ExportPerf.record(t){
                        JpegStreaming.writeSource(file,w,h,FinishRecipe(color=picked,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94)),
                            {},rows,true,null,null,1,android.os.SystemClock.elapsedRealtime(),read={top,bottom,_->read(top,bottom)})
                    }
                    check(result!=null&&result.width==w&&result.height==h&&next==h)
                    val m=report(gold,got,rows)
                    val row=org.json.JSONObject().put("rows",rows).put("highlightsShadows",useGuide)
                        .put("production",m).put("actualJpegSha",sha(file))
                    if(useGuide){
                        check(t.value("jpegGlobalGuideActive")==1L&&t.value("jpegGlobalGuideBuilds")==1L)
                        check(m.getLong("changed")==0L){"candidate JPEG encoder pixels differ from the full-colour CPU oracle: "+m}
                        val actual=IntArray(w*h);var filled=0
                        val nativeOut=File(work,"hs-region-"+rows+".jpg")
                        val rt=ExportPerf.Trace("A",scanline={channels,width,n->
                            check(width==w&&n>0&&channels.size==n*w&&filled+n<=h)
                            System.arraycopy(channels,0,actual,filled*w,channels.size);filled+=n
                        },bandRows=rows)
                        val real=ExportPerf.record(rt){
                            JpegStreaming.write(nativeOut,{slice.inputStream()},
                                FinishRecipe(color=picked,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94)),
                                1,{},rows,force=true)
                        }
                        check(real!=null&&real.width==w&&real.height==h&&filled==h&&rt.value("jpegGlobalGuideBuilds")==1L)
                        val decoded=report(gold,actual,rows)
                        row.put("realRegionDecoder",decoded).put("realRegionJpegSha",sha(nativeOut))
                        controls.put(row)
                        out.putString("jpegGuideBandOracle",controls.toString())
                        check(decoded.getLong("changed")==0L){"real JPEG region codec/colour differs from full-colour CPU oracle: "+decoded}
                        // Remove the temporary reference on success; the final normal append adds it once.
                        controls.remove(controls.length()-1)
                    }
                    if(useGuide){
                        val globally=IntArray(w*h)
                        GuidedBandTone(picked).use { helper->
                            val guide=helper.prepare(w,h,rows,{},::read)
                            for(y in 0 until h step rows){
                                val n=minOf(rows,h-y);val b=read(y,y+n)
                                val exact=helper.render(b,y,guide,w,h)
                                try{exact.getPixels(globally,y*w,w,0,0,w,n)}
                                finally{if(exact!==b)exact.recycle();b.recycle()}
                            }
                        }
                        row.put("boundedGlobalGuide",report(gold,globally,rows))
                    }
                    controls.put(row)
                }
            }
            out.putString("jpegGuideSourceSha",sha(slice))
            out.putString("jpegGuideBandOracle",controls.toString())
            out.putString("stream","JPEG GUIDE QUALITY PROOF / actual same-APK writeSource, original-pixel crop, identical decoded input, CPU production rows vs full CPU")
        }finally{source.recycle()}
    }

    private fun aesVectorAndroid(b:Bundle) {
        val fixture=requireNotNull(args.getString("fixture"))
        val img=checkNotNull(android.graphics.BitmapFactory.decodeFile(
            File(targetContext.filesDir,"rapid-fixtures/"+fixture).path,android.graphics.BitmapFactory.Options().apply{
                inPreferredConfig=Bitmap.Config.ARGB_8888
                inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
            }))
        val dir=File(targetContext.filesDir,"aes-vector-"+System.nanoTime()).apply{check(mkdir())}
        try {
            val pre=AesPreprocess.make(img){}
            fun put(name:String,v:FloatArray){
                val buf=java.nio.ByteBuffer.allocate(v.size*4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                for(f in v)buf.putFloat(f)
                File(dir,name+".f32").writeBytes(buf.array())
            }
            put("encoder_view",pre.nchw);put("color_summary",pre.summary)
            for(style in AesStyle.entries){
                val a=AesStudent.predictReference(targetContext,pre,style)
                put(style.wireId+".curves",a.curves)
                put(style.wireId+".affine",a.affine)
                put(style.wireId+".grid",a.grid)
                val look=AesLook(style.wireId,.5f,.5f)
                val cpu=AesRender.apply(img,a,look,0,0,img.width,img.height){}
                try{File(dir,style.wireId+".cpu.png").outputStream().use{check(cpu.compress(Bitmap.CompressFormat.PNG,100,it))}}
                finally{cpu.recycle()}
            }
            b.putString("aesVectorDir",dir.name)
            b.putString("aesVectorView",pre.width.toString()+"x"+pre.height+" fixture="+img.width+"x"+img.height)
            b.putString("stream","AES ANDROID ORT/CPU canonical vector complete, four pinned teachers")
        }finally{img.recycle()}
    }

    private fun aesPublishAndroid(b:Bundle,entry:String) {
        val name=requireNotNull(args.getString("fixture"))
        val u=args.getString("fixtureUri")?.let(Uri::parse)?:input(name)
        val sha=PortraitHost.digest(targetContext,u){}
        args.getString("sourceSha")?.let{check(it==sha)}
        val style=args.getString("style")?:"flux2_dev"
        require(AesStyle.fromWireId(style)!=null)
        val effect=AesLook(style,args.getString("strength","1.0").toFloat(),args.getString("local","1.0").toFloat())
        val color=ColorLayer(aes=effect)
        val recipe=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val wanted=args.getString("size")
        val tier=args.getString("backend","cpu")
        val md=MessageDigest.getInstance("SHA-256")
        val wBuffer=java.nio.ByteBuffer.allocate(512*1024).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var rows=0; var columns=0
        val trace=ExportPerf.Trace("A",scanline={v,w,h->
            if(columns==0)columns=w else check(columns==w)
            rows+=h
            for(k in v){
                if(wBuffer.remaining()<4){
                    md.update(wBuffer.array(),0,wBuffer.position());wBuffer.clear()
                }
                wBuffer.putInt(k)
            }
        },bandRows=args.getString("band","96").toInt()).also{
            it.aesBandGpu=tier in setOf("gpu","gpu-fail")
            it.aesInjectGpuFailure=tier=="gpu-fail"
        }
        val start=System.nanoTime()
        val provided=if(args.getString("testProviderName")=="blank")""else name
        val predictionCount=AesStudent.analyses.get()
        val f=if(entry=="aes-source-auto"){
            val store=inst("finishStoreProvider",FinishStore::class.java)
            val receipt="p5-aes05-"+System.nanoTime()
            val key="auto:bytes:"+receipt
            val old=store.exportPerfFixture
            store.exportPerfFixture={ticket->if(ticket==key)trace else old?.invoke(ticket)}
            try{
                kotlinx.coroutines.runBlocking{store.acceptAutomatic(u,provided,recipe,receipt)}
                await("AES real automatic queue did not complete",480000){
                    store.studio.job(key)?.state in setOf("done","failed","blocked_base")
                }
                val job=checkNotNull(store.studio.job(key))
                check(job.state=="done"){job.state+" "+job.failure}
                kotlinx.coroutines.runBlocking{store.acceptAutomatic(u,provided,recipe,receipt)}
                check(store.studio.job(key)?.destination==job.destination)
                b.putString("aesAutoTicket",key)
                Uri.parse(job.destination)
            }finally{store.exportPerfFixture=old}
        }else ExportPerf.record(trace){FinishIo(targetContext).publish(u,provided,recipe,null,{b.putString("aesWarning",it)},{})}
        val elapsed=(System.nanoTime()-start)/1e6
        if(wBuffer.position()>0)md.update(wBuffer.array(),0,wBuffer.position())
        val profile=trace.describe()
        val out=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
        targetContext.contentResolver.openInputStream(f)!!.use{android.graphics.BitmapFactory.decodeStream(it,null,out)}
        val size=out.outWidth.toString()+"x"+out.outHeight
        b.putString("aesSourceUri",u.toString());b.putString("aesPublishedUri",f.toString())
        b.putString("aesSize",size);b.putString("aesPreencode",md.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
        b.putString("aesTrace",profile);b.putString("aesElapsedMs",elapsed.toString())
        b.putString("aesAnalysisCount",(AesStudent.analyses.get()-predictionCount).toString())
        b.putString("aesSourceSha",sha)
        check(PortraitHost.digest(targetContext,u){}==sha)
        if(wanted!=null)check(size==wanted){profile}
        if(effect.active&&name.lowercase().endsWith(".nef"))check(rows==out.outHeight&&profile.contains("r04SensorRawSource=1")){profile}
        if(effect.active&&tier=="gpu")check(Regex("aesGpuBands=[1-9][0-9]*").containsMatchIn(profile)){profile}
        if(effect.active&&tier=="gpu-fail")check(Regex("aesInjectedGpuFailure=[1-9][0-9]*").containsMatchIn(profile)&&
            Regex("aesCpuBands=[1-9][0-9]*").containsMatchIn(profile)){profile}
        b.putString("stream","AES REAL ANDROID PUBLICATION / "+entry+" / "+tier)
    }

    private fun aesQueuePause(b:Bundle,entry:String) {
        val store=inst("finishStoreProvider",FinishStore::class.java)
        val marker=File(targetContext.filesDir,"p5-aes-model-hold.txt")
        if(entry=="aes-real-hold") {
            val fixture=requireNotNull(args.getString("fixture"))
            val u=input(fixture)
            val sha=PortraitHost.digest(targetContext,u){}
            val receipt="aes05-model-proof-"+System.nanoTime()
            val key="auto:bytes:"+receipt
            val recipe=FinishRecipe(color=ColorLayer(aes=AesLook(AesStyle.FIRERED.wireId)),export=ExportLayer(sizeMode=SizeMode.SOURCE))
            AesStudent.testMissingAsset=true
            val before=AesStudent.analyses.get()
            try {
                kotlinx.coroutines.runBlocking{store.acceptAutomatic(u,fixture,recipe,receipt)}
                await("missing signed model did not hold normal auto queue",60000){store.studio.job(key)?.state=="blocked_base"}
                val x=checkNotNull(store.studio.job(key))
                check(x.destination.isBlank()&&x.value()==recipe&&AesStudent.analyses.get()==before)
                marker.writeText(listOf(key,u.toString(),sha,android.os.Process.myPid().toString(),receipt,fixture).joinToString("\n"))
                b.putString("aesTicket",key);b.putString("aesBlockedReason",x.failure)
            }finally{AesStudent.testMissingAsset=false}
        }else{
            val item=marker.readLines()
            val key=item[0];val u=Uri.parse(item[1]);val sha=item[2];val pid=item[3].toInt();val receipt=item[4]
            check(pid!=android.os.Process.myPid())
            val old=checkNotNull(store.studio.job(key))
            check(old.state=="blocked_base"&&old.destination.isBlank())
            // Standalone fallback installation is validated from real bytes across force-stop.
            if(args.getString("useInstalledModel")=="1") {
                val model=File(targetContext.filesDir,"rapid-fixtures/aesdistill_predict.onnx")
                model.inputStream().use{AesStudent.importVerified(targetContext,it)}
                AesStudent.testMissingAsset=true
            }
            store.retryJob(key)
            await("same held ticket did not resume",480000){store.studio.job(key)?.state in setOf("done","failed")}
            val next=checkNotNull(store.studio.job(key))
            check(next.state=="done"&&next.destination.isNotBlank()){next.failure}
            kotlinx.coroutines.runBlocking{store.acceptAutomatic(u,item[5],old.value(),receipt)}
            val repeated=checkNotNull(store.studio.job(key))
            check(repeated.destination==next.destination&&repeated.state=="done")
            check(PortraitHost.digest(targetContext,u){}==sha)
            b.putString("aesTicket",key);b.putString("aesPublishedUri",next.destination)
            b.putString("aesCold",pid.toString()+"->"+android.os.Process.myPid())
        }
        b.putString("stream","AES REAL AUTO MODEL GATE / "+entry)
    }




    private fun aesLegacyMigration(b:Bundle) {
        val uri=Uri.parse(requireNotNull(args.getString("fixtureUri")))
        val orig=PortraitHost.digest(targetContext,uri){}
        val h=requireNotNull(args.getString("oldCubeSha"))
        require(h.matches(Regex("[0-9a-f]{64}")))
        val io=FinishIo(targetContext)
        val actualOld=File(File(io.assets,"adaptive"),h+".cube")
        val bytes=actualOld.readBytes()
        check(FinishJson.sha256(bytes)==h)
        val one=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        fun historical(path:String,locked:Boolean,cube:File?=null):org.json.JSONObject{
            val o=FinishJson.toJson(one);val c=o.getJSONObject("color")
            if(cube!=null){
                c.put("source","CUBE").put("cubePath",cube.path).put("cubeSha256",FinishJson.sha256(cube.readBytes()))
            }
            c.put("adaptive",org.json.JSONObject().put("schema",1).put("path",path).put("photoSha",orig)
                .put("sha",h).put("strength",1).put("locked",locked))
            return o
        }
        val store=inst("finishStoreProvider",FinishStore::class.java)
        val history=historical(actualOld.path,false)
        store.studio.put(com.nikonlink.app.shared.data.PhotoEdit(uri.toString(),history.toString()))
        val saved=checkNotNull(store.studio.get(uri.toString())).value()
        check(saved.color.staticBase?.sourceDigest==orig&&saved.color.staticBase?.scope==StaticBaseScope.SOURCE)
        check(AutoStudio(true).recipe(saved,null)?.color?.staticBase==null)
        val locked=FinishJson.fromJson(historical(actualOld.path,true))
        check(AutoStudio(true).recipe(locked,null)?.color?.staticBase?.digest==h)
        val actual=io.publish(uri,"legacy-migration-same-photo.jpg",saved,null,{},{})
        val actualDigest=PortraitHost.digest(targetContext,actual){}
        args.getString("oldPublishedSha")?.let{
            b.putString("oldOutputJpegSha",it)
            check(it==actualDigest){"Verified historical base-only JPEG changed: old=$it new=$actualDigest"}
        }
        b.putString("migratedJpegUri",actual.toString());b.putString("migratedJpegSha",actualDigest)
        val film=File(io.assets,"migration-photographic-"+System.nanoTime()+".cube").apply {
            parentFile?.mkdirs()
            writeText("LUT_3D_SIZE 2\n.95 .90 .86\n0 .90 .86\n.95 0 .86\n0 0 .86\n.95 .90 0\n0 .90 0\n.95 0 0\n0 0 0\n")
        }
        val stackWire=historical(actualOld.path,false,film)
        val stack=FinishJson.fromJson(stackWire)
        check(stack.color.source==ColorSource.CUBE&&stack.color.cubePath==film.path&&stack.color.staticBase?.digest==h)
        store.studio.put(com.nikonlink.app.shared.data.PhotoEdit(uri.toString(),stackWire.toString()))
        val neutralImage=io.previewSource(uri,"migration.jpg",FinishRecipe())
        try{
            val inherited=requireNotNull(stack.color.staticBase)
            val base=StaticColorAssets.read(io.assets,inherited)
            val photoLut=ColorPipeline.readCube(stack.color)
            val stage=base.blend(neutralImage.bitmap,1f)
            val expected=photoLut.apply(stage)
            val photoFirst=photoLut.apply(neutralImage.bitmap)
            val reverse=base.blend(photoFirst,1f)
            val blank=digest(neutralImage.bitmap)
            val legacyOnly=digest(stage);val photoOnly=digest(photoFirst)
            val ordered=digest(expected);val reversed=digest(reverse)
            b.putString("legacyPreencodeOrder","original=$blank staticOnly=$legacyOnly photoOnly=$photoOnly expected=$ordered reverse=$reversed")
            check(setOf(blank,legacyOnly,photoOnly,ordered,reversed).size==5){"Controlling LUTs have to change the original independently and not commute"}
            val preencode=BaseColorRuntime.use(BaseColorRuntime.Prepared(base,null,{})){
                ColorPipeline.scaled(neutralImage.bitmap,stack.color,neutralImage.scale)
            }
            val layout=com.nikonlink.app.camera.gallery.PreviewShareExporter.renderLayers(expected,stack,neutralImage.photo,io.assets,neutralImage.scale,neutralImage.bitmap)
            val q=neutralImage.limit.toFloat()/maxOf(layout.width,layout.height)
            val fitted=if(q>=1f)layout else Bitmap.createScaledBitmap(layout,kotlin.math.round(layout.width*q).toInt().coerceAtLeast(1),
                kotlin.math.round(layout.height*q).toInt().coerceAtLeast(1),true)
            val new=io.preview(neutralImage,stack)
            try{
                val gotColors=digest(preencode);val gotFrame=digest(new);val wantedFrame=digest(fitted)
                b.putString("legacyActualOrder","beforeFrame=$gotColors preview=$gotFrame expectedPreview=$wantedFrame dimensions="+new.width+"x"+new.height+" preFrame="+preencode.width+"x"+preencode.height)
                check(gotColors==ordered){"Product color graph didn't match the ordered independent controls"}
                check(gotFrame==wantedFrame){"Product preview didn't match ordered composed frame"}
                File(targetContext.filesDir,"aes05-legacy-order-verified.txt").writeText(
                    listOf(uri.toString(),gotFrame,orig,FilmShaForAes(film),h,android.os.Process.myPid().toString()).joinToString("\n"))
            }finally {listOf(stage,expected,photoFirst,reverse,preencode,layout,fitted,new).distinct()
                .filter{it!==neutralImage.bitmap&&!it.isRecycled}.forEach{it.recycle()}}
        }finally{neutralImage.bitmap.recycle()}
        val path=File(io.assets,"not-present-"+System.nanoTime()+".cube")
        val missing=historical(path.path,true,film)
        val looked=FinishJson.fromJson(missing)
        val jobId="auto:bytes:legacy-static-held-"+System.nanoTime()
        store.studio.insert(com.nikonlink.app.shared.data.StudioJob(jobId,uri.toString(),"missing-legacy.jpg",-1L,missing.toString(),true,System.currentTimeMillis()))
        store.resumeJobs()
        await("historical LUT absence did not hold exact snapshot",60000){store.studio.job(jobId)?.state=="blocked_base"}
        val held=checkNotNull(store.studio.job(jobId));check(held.recipe==missing.toString()&&held.destination.isBlank())
        check(held.value().color.cubePath==film.path)
        val wrong=runCatching{"changed".byteInputStream().use{StaticColorAssets.restore(io.assets,requireNotNull(looked.color.staticBase),it)}}
        check(wrong.exceptionOrNull() is BaseColorUnavailable)
        bytes.inputStream().use{StaticColorAssets.restore(io.assets,requireNotNull(looked.color.staticBase),it)}
        store.retryJob(jobId)
        await("verified recovered LUT did not resume the original ticket",150000){store.studio.job(jobId)?.state in setOf("done","failed")}
        val resumed=checkNotNull(store.studio.job(jobId));check(resumed.state=="done"&&resumed.destination.isNotBlank()){resumed.failure}
        b.putString("legacyHeldTicket",jobId);b.putString("legacyResumedUri",resumed.destination)
        b.putString("legacyRestoredCubeSha",h);b.putString("legacyPhotoLutPreserved",FinishJson.sha256(film.readBytes()))
        check(PortraitHost.digest(targetContext,uri){}==orig)
        b.putString("stream","REAL LEGACY ASSET / STATIC PRECEDENCE / MISSING BYTES PAUSE / VERIFIED RESTORATION")
    }



    private fun FilmShaForAes(f:File)=FinishJson.sha256(f.readBytes())
    private fun aesLegacyCold(b:Bundle) {
        val rec=File(targetContext.filesDir,"aes05-legacy-order-verified.txt").readLines()
        check(rec[5]!=android.os.Process.myPid().toString())
        val uri=Uri.parse(rec[0]);val io=FinishIo(targetContext)
        val s=inst("finishStoreProvider",FinishStore::class.java)
        val r=checkNotNull(s.studio.get(uri.toString())).value()
        check(r.color.cubeSha256==rec[3]&&r.color.staticBase?.digest==rec[4]&&PortraitHost.digest(targetContext,uri){}==rec[2])
        val d=io.previewSource(uri,"migration.jpg",FinishRecipe())
        var out:Bitmap?=null
        try{
            val v=io.preview(d,r);out=v
            check(digest(v)==rec[1]){"Cold persisted color stack does not match original composition"}
            b.putString("legacyColdPreviewSha",rec[1])
        }finally {out?.takeUnless{it===d.bitmap}?.recycle();d.bitmap.recycle()}
        b.putString("stream","COLD REOPEN BOTH AUTHENTIC INDEPENDENT LAYERS")
    }

    private fun aesRealUiStrength(b:Bundle) {
        val fixture=args.getString("fixture","glover.png")
        val u=input(fixture)
        val io=FinishIo(targetContext)
        val sha=PortraitHost.digest(targetContext,u){}
        val name=io.contextNameForTest(u)
        val frames=CopyOnWriteArrayList<RapidPreviewLab.Frame>()
        val dir=File(targetContext.filesDir,"aes-ui-proof-"+System.nanoTime()).apply{check(mkdir())}
        b.putString("aesUiProofDir",dir.name)
        fun screen(file:String){
            val img=uiAutomation.takeScreenshot()?:return
            try{File(dir,file+".png").outputStream().use{check(img.compress(Bitmap.CompressFormat.PNG,100,it))}}
            finally{img.recycle()}
        }
        fun same(frame:RapidPreviewLab.Frame):Boolean=
            runCatching{reviewSame(Uri.parse(frame.origin),u)}.getOrDefault(false)
        RapidPreviewLab.profiling=true
        RapidPreviewLab.takeProfile()
        RapidPreviewLab.probe={if(same(it))frames.add(it)}
        val host=reviewGallery()
        try{
            await("Gallery not available",30000){reviewExactly("\u8bbe\u5907\u7167\u7247")!=null}
            reviewTapLabel("\u8bbe\u5907\u7167\u7247")
            reviewTapLabel(name,true)
            await("No normal image frame after exact tile touch",30000){frames.any(::same)}
            reviewTapLabel("\u7f16\u8f91")
            reviewTapLabel("\u989c\u8272",true)
            screen("colors-tool-open")
            val old=RapidPreviewLab.edits?.value?.invoke()?.color?.aes?.style
            val chosen=if(old==AesStyle.FIRERED)AesStyle.FLUX else AesStyle.FIRERED
            reviewTapLabel(chosen.label,true)
            screen("chosen-style")
            val before=AesStudent.analyses.get()
            val analyze = if(old==chosen) "\u91cd\u65b0\u5206\u6790\u5e95\u8272"
                          else "\u5206\u6790\u6b64\u98ce\u683c"
            reviewTapLabel(analyze,true)
            await("Styled ordinary visible frame did not arrive",50000){
                frames.any{it.observedRecipe?.color?.aes?.style==chosen}
            }
            await("No settled Aes recipe",6000){RapidPreviewLab.edits?.value?.invoke()?.color?.aes?.style==chosen}
            val after=AesStudent.analyses.get()
            check(after>=before+1){"The actual style analysis action did not invoke verified ONNX"}
            screen("strength-before")
            val rows=org.json.JSONArray()
            fun sweep(label:String,start:Float,end:Float,id:Int){
                var node=reviewExactly(label)
                if(node==null&&id==1) {
                    // Scroll the real editor's controls (not the Canvas); stop before the next group.
                    val color=reviewBounds(requireNotNull(reviewExactly("\u989c\u8272")))
                    val scale=targetContext.resources.displayMetrics.density
                    val x=color.left.toFloat().coerceAtMost(8f*scale).coerceAtLeast(1f)
                    val y=color.top-25f*scale
                    val down=SystemClock.uptimeMillis()
                    for(i in 0..16){
                        reviewSend(down,if(i==0)0 else if(i==16)1 else 2,x,y-145f*scale*i/16f)
                        Thread.sleep(25)
                    }
                    Thread.sleep(900)
                    screen("local-panel-after-short-swipe")
                    node=reviewExactly(label)
                    if(node==null) {
                        repeat(15){if(node==null){Thread.sleep(100);node=reviewExactly(label)}}
                    }
                }
                val found=requireNotNull(node){"No exact strength control "+reviewSummary()}
                val box=reviewBounds(found)
                val width=box.width()
                val count0=frames.size
                val down=SystemClock.uptimeMillis()
                val stableVol=AesStudent.analyses.get()
                for(i in 0..25){
                    val q=i/25f
                    val px=box.left+14+(width-28)*(start+(end-start)*q)
                    reviewSend(down,if(i==0)0 else if(i==25)1 else 2,px,box.exactCenterY())
                    Thread.sleep(20)
                }
                val endNs=System.nanoTime()
                val value=checkNotNull(RapidPreviewLab.edits?.value?.invoke()?.color?.aes)
                check((if(id==0)value.strength else value.localStrength) in .16f.. .85f){"Expected movement, value="+value}
                val matches=await("Latest actual parameters not visible",22000){
                    frames.drop(count0).any{it.observedRecipe?.color?.aes==value}
                }
                val atEnd=frames.drop(count0)
                val last=atEnd.lastOrNull{it.observedRecipe?.color?.aes==value}?:error("No matching played frame")
                val json=org.json.JSONObject().put("slider",id).put("beforeAnalysisCount",stableVol)
                    .put("afterAnalysisCount",AesStudent.analyses.get()).put("frames",atEnd.size)
                    .put("routes",atEnd.map{it.route}.distinct().joinToString())
                    .put("matchMsAfterPolling",matches).put("lastFrameNsRelativeToDispatchEnd",last.nowNs-endNs)
                    .put("total",value.strength.toDouble()).put("local",value.localStrength.toDouble())
                rows.put(json)
                b.putString("aesUiGestures",rows.toString())
                check(AesStudent.analyses.get()==stableVol){"Strength-only changes repeated ONNX analysis"}
            }
            sweep("\u667a\u80fd\u5e95\u8272\u603b\u5f3a\u5ea6",.88f,.59f,0)
            sweep("\u667a\u80fd\u5e95\u8272\u5c40\u90e8\u5f3a\u5ea6",.89f,.37f,1)
            screen("latest-matched")
            Thread.sleep(230)
            val profile=RapidPreviewLab.takeProfile()
            b.putString("aesUiProfile",profile);b.putString("aesUiProofDir",dir.name)
            b.putString("aesOpenAndAnalyze","${before}→${after} source="+u)
            check(profile.contains("aes-live-fp32-3d-texture")||profile.contains("aes-live-manual-volume")){"No real native bound style: "+profile}
            check(PortraitHost.digest(targetContext,u){}==sha)
            b.putString("stream","TRUE STILL PHOTO TILE / STYLE / ACTUAL TOUCH SLIDERS / GPU VOLUME / FINAL SOURCE")
        }finally{
            runCatching{screen("terminal-editor")}
            RapidPreviewLab.profiling=false;RapidPreviewLab.probe=null;runOnMainSync{host.finish()}
        }
    }

    override fun onStart(){
        val b=Bundle()
        try{
            check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
            check(android.os.Build.HARDWARE.contains("ranchu")||android.os.Build.FINGERPRINT.contains("generic"))
            RapidPreviewLab.p4SwapIntervalExperiment=args.getString("p4swap")=="0"
            RapidPreviewLab.review04ExactGuide=args.getString("reviewExactGuide")=="1"
            P5PreviewExperiment.rawPrefix=args.getString("p5RawPrefix")=="1"
            P5PreviewExperiment.rawParallel=args.getString("p5RawParallel")=="1"
            try {
                args.getString("reviewMixedBackend")?.let{
                    require(args.getString("entry")=="p5-original-ui"&&it in setOf("gpu","cpu"))
                    com.nikonlink.app.ui.processing.OriginalPixelsLab.reviewMixedGpu=it=="gpu"
                }
                P5PreviewExperiment.forceClassicRawPrefix=args.getString("p5RawPrefix")=="0"
                when(args.getString("entry")){
                    "r09-jpeg-guide-gold"->jpegGuideBandOracle(b)
                    "aes-vectors"->aesVectorAndroid(b)
                    "aes-real-ui"->aesRealUiStrength(b)
                    "aes-migrate-really"->aesLegacyMigration(b)
                    "aes-legacy-cold"->aesLegacyCold(b)
                    "aes-source-manual","aes-source-auto"->aesPublishAndroid(b,requireNotNull(args.getString("entry")))
                    "aes-real-hold","aes-real-resume"->aesQueuePause(b,requireNotNull(args.getString("entry")))
                    "p5-proxy-alias"->p5AliasAndWriterProof(b)
                    "p5-proxy-original"->p5OriginalProof(b)
                    "p5-proxy-tiers"->p5ProxyTiers(b)
                    "r04-45jpeg-ui-seed"->{
                        val u=input("r2-45-exif8.jpg")
                        val proof=PortraitHost.digest(targetContext,u){}
                        check(proof=="6e90f8f3048a8d4e53043a048d8a48195b5a7f6d11a8698378ad0ffe6a3926a7")
                        val preset=PerfQueueScenarios.review04FixedFourMasks()
                        val store=inst("finishStoreProvider",FinishStore::class.java)
                        store.studio.save(sourceUri(u.toString()),preset)
                        b.putString("sourceUri",u.toString())
                        b.putString("fixedOriginalSHA256",proof)
                    }
                    "r04-cpu-axis"->p5ExactAxisMasks(b)
                    "r04-mixed-exact"->p5MixedOriginalParity(b)
                    "r04-proxy-clicks"->reviewProxyClicks(b)
                    "r09-gallery-jpeg"->jpeg09OrdinaryExport(b)
                    "r09-snapshot-lifecycle"->b.putString("stream",RawSnapshotLifecycle09.run(targetContext))
                    "p5-proxy-timeline"->p5ProxyGalleryTimeline(b)
                    "p5-raw-parity"->p5RawExactCompare(b)
                    "p5-qualified-prefix-key"->p5RawPrefixKeyProof(b)
                    "p5-original-ui"->p5RegionEditorUi(b)
                    "p5-proxy-seed","p5-proxy-read"->p5ProxyProof(b)
                    else->proof(b)
                }
                finish(Activity.RESULT_OK,b)
            }finally{
                RapidPreviewLab.p4SwapIntervalExperiment=false
                RapidPreviewLab.review04ExactGuide=false
                com.nikonlink.app.ui.processing.OriginalPixelsLab.reviewMixedGpu=null
                P5PreviewExperiment.rawPrefix=false;P5PreviewExperiment.rawParallel=false
            }
        }catch(t:Throwable){
            b.putString("stream","RAPID PREVIEW FAIL "+android.util.Log.getStackTraceString(t))
            finish(Activity.RESULT_CANCELED,b)
        }
    }
}

