package com.nikonlink.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.camera.liveview.video.P5AvcWindow
import com.nikonlink.app.camera.gallery.studio.finish.MonitorReplayDevice
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/** Replays the genuine intake/list/receipt/queue→saved-file entry; the camera transport alone is fake. */
internal object PerfQueueScenarios {
    private fun now()=SystemClock.elapsedRealtime()
    // Read only the same package's real admission state for diagnosis.
    private fun admission():Pair<Boolean,String> = synchronized(ExportPressure){
        val controller=ExportPressure.javaClass
        fun field(key:String)=controller.getDeclaredField(key).apply{isAccessible=true}.get(ExportPressure)
        fun read(obj:Any,key:String)=obj.javaClass.getDeclaredField(key).apply{isAccessible=true}.get(obj)
        val ok=ExportPressure.residentAllowed()
        val cached=checkNotNull(field("cached"))
        val tick=SystemClock.uptimeMillis()
        val latest=field("latestDraw") as Long
        val until=field("badUntil") as Long
        val typical=field("typical") as Double
        val active=latest>0&&tick-latest in 0..900
        val late=active&&(tick<until||tick-latest>maxOf(150.0,typical*2.6))
        (!late&&ok) to ("ready="+ok+" monitorActive="+active+" monitorLate="+late+
            " available="+read(cached,"available")+" low="+read(cached,"low")+" thermal="+read(cached,"temp")+
            " alreadyReserved="+field("reservedRender")+" lastDrawAgeMs="+(tick-latest)+
            " badForMs="+(until-tick).coerceAtLeast(0)+" renderUptime="+tick)
    }
    private fun sha(read:InputStream):String = read.use {
        val md=MessageDigest.getInstance("SHA-256");val b=ByteArray(65536)
        while(true){ val n=it.read(b); if(n<=0)break;md.update(b,0,n)}
        md.digest().joinToString("") { v -> "%02x".format(v.toInt() and 255) }
    }
    internal fun review04FixedFourMasks():FinishRecipe {
        fun p(x:Float,y:Float)=LocalPoint(x,y)
        return FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE),photoLocal=PhotoLocal(masks=listOf(
            LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(listOf(p(.24f,.12f),p(.38f,.41f),p(.54f,.69f),p(.68f,.91f)),.025f),
                LocalStroke(listOf(p(.37f,.39f),p(.51f,.64f)),.007f,true)),feather=32f,exposure=.21f,texture=61f,sharpness=12f),
            LocalMask(LocalMaskKind.LINEAR,start=p(.22f,.39f),end=p(.74f,.61f),exposure=-.21f),
            LocalMask(LocalMaskKind.RADIAL,start=p(.35f,.19f),end=p(.78f,.87f),invert=true,sharpness=33f,exposure=.12f,opacity=51f),
            LocalMask(LocalMaskKind.RADIAL,start=p(.48f,.42f),end=p(.81f,.73f),feather=27f,tint=8f))))
    }

    // Check before each new shot, outside the timed publication. Never interrupt a MediaStore write.
    private fun stopSoak86(store:FinishStore,elapsedMs:Long):String? {
        if(elapsedMs>2_070_000L)return "deadline"
        val context=store.context
        val power=context.getSystemService(android.os.PowerManager::class.java)?:return "no-thermal"
        if(power.currentThermalStatus>=android.os.PowerManager.THERMAL_STATUS_SEVERE)return "thermal"
        val battery=context.registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            ?:return "no-battery"
        val scale=battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,0)
        val level=battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,-1)
        if(scale<=0 || level !in 0..scale || level*100L<20L*scale)return "battery"
        if(battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,0)>=450)return "battery-hot"
        if(context.filesDir.usableSpace<1_073_741_824L)return "space"
        return null
    }

    private data class Item(val ticket:String,val start:Long,val exposure:Float,val original:String,val identity:String,val recipeFingerprint:String)
    suspend fun run(transfer:TransferManager,store:FinishStore,args:Bundle,screen:ScreenMonitor?=null):String=coroutineScope {
        val normalProduct=args.getString("normalProduct")=="1"
        val keepPerTicketFailures=args.getString("longKeepFailure")=="1"
        val failures=linkedMapOf<String,String>()
        val variant=args.getString("perf")?:"A"
        val strict=args.getString("set") in setOf("09-jpeg-pure24","09-jpeg-full24","09-jpeg-full45","09-jpeg-guide-fixed")
        val large=args.getString("set")=="jpeg09-boundary"
        if(normalProduct)check(args.getString("aesReady")==null&&args.getString("bandRows")==null&&
            args.getString("perf")==null&&args.getString("preTap")==null&&args.getString("preDigest")==null)
        val normalized=args.getString("timeline09")=="1"||large
        val set=args.getString("set")
        // Explicitly opt into the new-recipe fixture; unversioned 09 tickets remain untouched.
        val tone63=args.getString("jpegTone63")?.let { policy ->
            require(normalProduct && normalized && args.getString("private11")=="photo-with-avc" &&
                args.getString("timeOriginalRead")=="1" && set in setOf("09-jpeg-full24","09-jpeg-full45"))
            require(policy=="AUTO_V1")
            policy
        }
        val manual63=args.getString("manual63")=="1"
        require(!manual63 || tone63!=null)
        if(set=="koch24-cold")return@coroutineScope KochQueue24.replay(store,args,::sha)
        val koch24=if(set=="koch24-auto"){
            check(normalProduct&&normalized&&args.getString("timeOriginalRead")=="1"&&
                args.getString("count")=="1"&&args.getString("gpuFixtures")=="1"&&
                args.getString("expected")=="7200x6000"&&args.getString("private11")=="photo-with-avc")
            KochQueue24.recipe(store)
        }else null
        val masked=set=="45local4"
        val single=set=="24"||set=="24lut"||set=="24full"
        val repeatedRaw=set=="45raw-repeat"
        val full=set=="24full"||set=="45rawfull"||repeatedRaw
        val lutOnly=set=="24lut"
        val nef117=set=="nef117"
        val batch117=if(nef117)requireNotNull(args.getString("token117")).also{
            require(it.matches(Regex("[a-f0-9]{20}")) && normalProduct && normalized &&
                args.getString("private11")=="photo-with-avc" && args.getString("timeOriginalRead")=="1" &&
                args.getString("route117") in setOf("stock","context") &&
                store.context.packageName=="com.nikonlink.app.p12raw42051" && android.os.Build.MODEL=="TB324ZC")
        }else ""
        val aesCombo=set=="aes05-z8-combined" || nef117
        val aesJpeg=set=="aes06-jpeg24"
        val p4Guide=set=="p4-raw-guide"||aesCombo
        val aesCorpus=set=="aes05-public-originals"
        val p5Corpus=set=="p5-portrait-originals"||aesCorpus||nef117
        val p4Corpus=set=="p4-portrait-corpus"||p5Corpus
        val p4Portrait=set=="p4-portrait"||p4Corpus
        val realRaw=set=="45raw"||set=="45rawfull"||repeatedRaw||(p4Guide&&!nef117)
        val count=(args.getString("count")?.toIntOrNull()?:10).coerceIn(1,10)
        // A single explicitly requested Y700 private-surface run. Do not change the ordinary
        // fixture's delay cap. Ten originals, nine inter-arrival delays, no trailing fake wait.
        val soak86=args.containsKey("private11Soak86")
        val interval=if(soak86){
            require(args.getString("private11Soak86")=="1" && normalProduct && keepPerTicketFailures && aesCorpus &&
                args.getString("count")=="10" && args.getString("intervalMs")=="201000" &&
                args.getString("private11")=="photo-with-avc" && args.getString("private11PacedLong")=="1" &&
                args.getString("private11Trace")?.matches(Regex("queue15-[0-9a-f]{12}"))==true &&
                args.getString("timeOriginalRead")=="1" && args.getString("timeline09")=="1" &&
                args.getString("gpuFixtures")=="1" && args.getString("aesPortrait")=="1" &&
                args.getString("aesPhotoLut")=="1" && args.getString("actualPhotographyLut")=="1" &&
                android.os.Build.DEVICE=="TB324ZC" && store.context.packageName=="com.nikonlink.app.p12raw42051" &&
                com.nikonlink.app.camera.liveview.video.Review04Avc.pending())
            201_000L
        }else (args.getString("intervalMs")?.toLongOrNull()?:500).coerceIn(0,60000)
        val root=if(args.getString("gpuFixtures")=="1")File(store.context.filesDir,"nlink-gpu-fixtures")
            else File(store.context.cacheDir,"after-b14")
        val fixture=File(root,when {koch24!=null->"z24-koch.jpg";strict->if(set=="09-jpeg-full45")"r09-nasa-real45.jpg" else "r09-nasa-real24.jpg"
            large->requireNotNull(args.getString("input09"))
            .also{require(it.matches(Regex("r09-[a-z0-9-]{1,35}[.]jpg")))}
            aesCombo->"aes-z8-portrait.NEF";p4Portrait->args.getString("portraitFixture")?:"portrait-collins.jpg";realRaw->"z7ii-4213.NEF";single||aesJpeg->"r2-24-exif1.jpg";else->"r2-45-exif8.jpg"})
        if(aesJpeg||strict)check(count==1)
        if(large){check(count==1&&args.getString("expected")?.matches(Regex("[0-9]{4,5}x[0-9]{4,5}"))==true)}
        if(realRaw&&!repeatedRaw)check(count==1){"single real RAW fixture only"}
        val originalManifest=if(nef117){
            val dir=File(store.context.cacheDir,"ai103-$batch117")
            val file=File(dir,"inputs117.tsv")
            check(sha(file.inputStream())==args.getString("manifest117"))
            file.readLines().map { row ->
                row.split('\t').also{col->require(col.size==5&&col[0].matches(Regex("raw[0-9]{2}[.]nef"))&&
                    col[1].matches(Regex("[a-f0-9]{64}")) && col[2].matches(Regex("[0-9]{3,5}x[0-9]{3,5}")) &&
                    col[3].toInt() in 0..8 && col[4].matches(Regex("[a-f0-9]{12}")))}
            }.also{require(it.size==count&&it.map{c->c[0]}.distinct().size==count)}
        }else if(p5Corpus)File(root,"p5-original-corpus.tsv").readLines().map { line ->
            line.split('\t').also{col->require(col.size==5&&col[0].matches(Regex("p5-origin-[0-9]{2}\\.(jpg|nef)"))&&
                col[1].matches(Regex("[0-9a-f]{64}"))&&col[2].matches(Regex("[0-9]+x[0-9]+"))&&
                col[3].toInt() in 0..8&&col[4].isNotBlank())}
        }.also{v->require(v.size==10&&v.map{col->col[4]}.distinct().size==10)}else emptyList()
        val corpus=if(p4Corpus){
            require(nef117||count==10)
            if(nef117)originalManifest.map{File(store.context.cacheDir,"ai103-$batch117/"+it[0])}
            else if(p5Corpus)originalManifest.map{File(root,it[0])}
            else List(count){i->File(root,String.format(java.util.Locale.US,"portrait-public-%02d.jpg",i+1))}
        }else emptyList()
        val timeOriginalRead=strict||args.getString("timeOriginalRead")=="1"
        val realFixtureHash=when{
            koch24!=null->KochQueue24.sourceSha
            aesCombo->"f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
            realRaw->"dc83d3e49db54ca9c3a1e41dc847afd213c822d482c40158e42d01ee8968f33b"
            strict&&set=="09-jpeg-full45"->"7b5dc7bf7ab98c436947709ba67e65beadd6e3b86903e9ff862c18fbe8d0ef6c"
            strict->"15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279"
            else->args.getString("sourceSha09")?.also{require(it.matches(Regex("[0-9a-f]{64}")))}
        }
        if(timeOriginalRead)require(!repeatedRaw&&(!p4Corpus||p5Corpus)&&(p5Corpus||realFixtureHash!=null))
        val hashes=if(timeOriginalRead&&p5Corpus)originalManifest.map{it[1]}else corpus.map{sha(it.inputStream())}
        if(p4Corpus)check(hashes.distinct().size==count)
        if(p5Corpus)check(hashes==originalManifest.map{it[1]}){"Unexpected P5 source bytes"}
        val shapes=if(p5Corpus)originalManifest.map { it[2] } else corpus.map{f-> BitmapFactory.Options().apply{
            inJustDecodeBounds=true;BitmapFactory.decodeFile(f.absolutePath,this)
        }.let{it.outWidth.toString()+"x"+it.outHeight}}
        fun rawAt(i:Int)=realRaw||(p5Corpus&&corpus[i].extension.equals("nef",true))
        val input=if(p4Corpus)hashes.first()else if(timeOriginalRead)requireNotNull(realFixtureHash)else sha(fixture.inputStream())
        if(realRaw)check(input==if(aesCombo)"f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097" else "dc83d3e49db54ca9c3a1e41dc847afd213c822d482c40158e42d01ee8968f33b")
        val want=args.getString("expected")?:when {aesCombo->"8280x5520";p4Guide->"8288x5520";p5Corpus->"validated-per-original";p4Portrait->"512x512";masked->"5504x8256";realRaw&&full->"7813x5561";realRaw->"45MP NEF";single&&full->"5656x4030";single||aesJpeg->"6000x4000";else->"5339x8212"}
        val run="G2-"+System.currentTimeMillis()
        val tapPath=if(args.getString("preTap")=="1")File(root,run+"-preencode.rgb")else null
        check(tapPath==null||count==1)
        var tapOut=tapPath?.outputStream()?.buffered(1024*1024)
        val preDigest=if(args.getString("preDigest")=="1")MessageDigest.getInstance("SHA-256")else null
        check(preDigest==null||count==1)
        var digestedBytes=0L
        var buf=ByteArray(0)
        val tap:((IntArray,Int,Int)->Unit)?=if(tapOut!=null||preDigest!=null){ pixels,w,rows->
            val n=w*rows*3
            if(buf.size<n)buf=ByteArray(n)
            for(i in 0 until w*rows){
                val v=pixels[i];buf[3*i]=(v ushr 16).toByte();buf[3*i+1]=(v ushr 8).toByte();buf[3*i+2]=v.toByte()
            }
            tapOut?.write(buf,0,n)
            preDigest?.update(buf,0,n)
            digestedBytes+=n
        }else null

        val cube=File(root,"$run.cube").apply {
            writeText("LUT_3D_SIZE 2\n0 .02 .05\n.92 .02 .05\n0 .95 .05\n.92 .95 .05\n0 .02 .84\n.92 .02 .84\n0 .95 .84\n.92 .95 .84\n")
        }
        val photography=if(nef117||strict||args.getString("actualPhotographyLut")=="1")
            File(root,"slay-04-film.cube").also{f->
                check(sha(f.inputStream())=="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738")
            }else cube
        val developed=DevelopColor(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),CurvePoint(.28f,.18f),CurvePoint(.72f,.81f),CurvePoint(1f,1f))))
        fun recipe(ev:Float):FinishRecipe {
            if(koch24!=null)return koch24
            if(nef117){
                val ids=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
                val stack=requireNotNull(PortraitLayer.combine(ids.map {id->
                    val p=PortraitHost.algorithms.single{it.id==id}
                    PortraitLayer(p.id,p.revision,p.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
                }))
                return FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath=photography.absolutePath,
                    cubeSha256="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738",
                    portrait=stack,aes=AesLook("firered_edit_v1p1",.7f,.85f),
                    adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
                    develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f))),
                    export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            }
            if(strict){
                val pure=set=="09-jpeg-pure24"
                val guideOnly=set=="09-jpeg-guide-fixed"
                val lut=ColorLayer(source=ColorSource.CUBE,cubePath=photography.absolutePath,
                    cubeSha256="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738")
                val color=if(pure)lut else if(guideOnly)lut.copy(
                    adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=48f,highlights=-43f))) else lut.copy(
                    adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
                    develop=developed.with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)),
                    detail=DevelopDetail(clarity=18f,sharpness=22f),finishing=DevelopFinish(vignette=-15f,grain=12f))
                val local=if(pure||guideOnly)PhotoLocal() else PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f)))
                val base=FinishRecipe()
                return base.copy(color=color,photoLocal=local,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            }
            if(large)return FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=ev))),
                export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=92))
            if(aesJpeg)return FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath=photography.path,
                    cubeSha256=sha(photography.inputStream()),adjust=Adjust(basic=BasicAdjust(exposure=ev)),
                    aes=AesLook("firered_edit_v1p1",.66f,.72f)),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=92))
            if(aesCorpus){
                val a=AesLook(args.getString("aesStyle","flux2_dev"),args.getString("aesStrength","0.65").toFloat(),
                    args.getString("aesLocal","0.5").toFloat())
                val p=if(args.getString("aesPortrait")=="1"){
                    val spec=PortraitHost.algorithms.single{it.id=="textured"}
                    PortraitLayer(spec.id,spec.revision,spec.modelPackSha256,.8f,com.nikonlink.portrait.api.Target.MAIN_FACE)
                }else null
                return FinishRecipe(color=if(args.getString("aesPhotoLut")=="1")
                    ColorLayer(source=ColorSource.CUBE,cubePath=photography.path,cubeSha256=sha(photography.inputStream()),portrait=p,aes=a)
                    else ColorLayer(portrait=p,aes=a),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            }
            if(p4Portrait){
                val a=PortraitHost.algorithms.single{it.id==(args.getString("algorithm")?:"textured")}
                val strength=args.getString("strength")?.toFloatOrNull()?:1f
                return FinishRecipe(color=ColorLayer(portrait=PortraitLayer(a.id,a.revision,a.modelPackSha256,strength,
                    target=if(args.getString("allFaces")=="1")com.nikonlink.portrait.api.Target.ALL_RELIABLE
                        else com.nikonlink.portrait.api.Target.MAIN_FACE,nativeTexture=args.getString("nativePortrait")=="1")),
                    export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            }
            if(p4Guide){
                val photoLut=File(root,"slay-04-film.cube")
                val portrait=if(aesCombo&&args.getString("aesPortrait","1")=="1"){
                    val p=PortraitHost.algorithms.single{it.id=="textured"}
                    PortraitLayer(p.id,p.revision,p.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
                }else null
                val aes=if(aesCombo)AesLook("firered_edit_v1p1",.7f,.85f)else null
                val c=ColorLayer(source=ColorSource.CUBE,cubePath=photoLut.absolutePath,portrait=portrait,aes=aes,
                    cubeSha256=sha(photoLut.inputStream()),adjust=Adjust(basic=BasicAdjust(
                    exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
                    develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)))
                return FinishRecipe(color=c,export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            }
            val basic=Adjust(basic=BasicAdjust(exposure=ev))
            if(masked)return review04FixedFourMasks()
            return if(lutOnly)FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,adjust=basic))
            else if((single||realRaw)&&!full)FinishRecipe(color=ColorLayer(adjust=basic,develop=developed))
            else FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,develop=developed,
                adjust=basic,detail=DevelopDetail(clarity=18f,sharpness=22f),
                finishing=DevelopFinish(vignette=-15f,grain=12f)),
                layout=LayoutLayer(formatId="WHITE_BORDER"),photoCrop=PhotoCrop(.05f,.08f,.94f,.96f),
                photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
        }
        val wire63=if(tone63==null)"" else {
            // Migrate a v1 snapshot before measurement. Both envelopes must produce one graph.
            val recipe63=recipe(.18f)
            val current=FinishJson.toJson(recipe63)
            val oldWire=org.json.JSONObject(current.toString()).apply{put("version",1);remove("jpegTone")}
            val upgraded=FinishJson.fromJson(oldWire)
            val newHash=FinishJson.fingerprintSha256(recipe63)
            check(upgraded==recipe63 && FinishJson.fingerprintSha256(upgraded)==newHash)
            check(current.getInt("version")==2 && current.getString("jpegTone")==tone63)
            check(!current.getJSONObject("color").has("jpegTone"))
            check(runCatching { FinishJson.fromJson(current.put("jpegTone","UNKNOWN63")) }.isFailure)
            " jpegTone63="+tone63+" wire63=2 migrated83=true freshHash63="+newHash
        }
        val oldRecipe=store.recipe.value; val oldAuto=store.autoStudio.value
        val oldDownload=store.settings.autoDownload
        val beforeDepth=store.exportPerfQueueDepth
        val requestedJobs=(args.getString("jobs")?.toIntOrNull()?:1).coerceIn(1,3)
        val probes=ConcurrentHashMap<String,String>()
        val probeMode=args.getString("admission")
        val probeRows=args.getString("bandRows")?.toIntOrNull()
        val traces=ConcurrentHashMap<String,ExportPerf.Trace>()
        fun trace()=ExportPerf.Trace(variant,scanline=tap,bandRows=probeRows,slots=args.getString("slots")?.toIntOrNull()?:0)
            .also{
                it.review04ExactCpuMask=args.getString("reviewExactCpuMask")=="1"
                it.review04ExactRawGuide=args.getString("reviewExactGuide")=="1"
                it.review04CachedGuideRows=args.getString("reviewGuideRows")=="1"
                it.aesBandGpu=(aesCorpus||aesCombo||aesJpeg)&&args.getString("aesCpu")!="1"
                it.aesReadyOverride=args.getString("aesReady")?.let{choice->choice=="1"}
                it.aes11OwnerOverride=args.getString("aes11Owner")?.let{v->v=="1"}
                it.aes11DualSlot=args.getString("aes11Dual")=="1"
                it.aesReadyQuantMilliCode=args.getString("aesQuantGuard")?.toIntOrNull()?:-1
                it.aesForceCpu=args.getString("aesCpu")=="1"
                it.aesReusePortraitField=args.getString("portraitFieldReuse")=="1"
            it.portraitLockedDraft12=args.getString("portraitLockedDraft12")=="1"
            it.portraitNeutralReuse12=it.portraitLockedDraft12&&args.getString("portraitNeutralReuse12")=="1"
            it.portraitNeutralProof12=it.portraitLockedDraft12&&args.getString("portraitNeutralProof12")=="1"
            it.portraitBoundSeg12=it.portraitLockedDraft12&&args.getString("portraitBoundSeg12")=="1"
            it.portraitNarrowBands12=it.portraitLockedDraft12&&args.getString("portraitNarrowBands12")=="1"
                it.aesReadyTestLowMemoryAfter=args.getString("aesReadyLowMemoryAt")?.toIntOrNull()?:0
                it.aesMonitorJoinLease=args.getString("aesNoJoin")!="1"
                it.aesReadyFaultAfter=args.getString("aesReadyFaultAfter")?.toIntOrNull()?:0
                it.aesReadyLateAfter=args.getString("aesReadyLateAfter")?.toIntOrNull()?:0
                it.discardScanlineAttempt={
                    if(digestedBytes>0)it.count("aesDiscardedPreencodeBytes",digestedBytes)
                    preDigest?.reset();digestedBytes=0
                    if(tapPath!=null){tapOut?.close();tapOut=tapPath.outputStream().buffered(1024*1024)}
                }
                it.aesInjectGpuFailure=(aesCombo||aesJpeg)&&args.getString("aesFault")=="1"
                it.aesRawSpool=aesCombo&&args.getString("aesSpool")=="1"
                it.aesRawGuideAudit=aesCombo&&args.getString("rawGuideAudit")=="1"
                it.aesRawGuideUse=it.aesRawGuideAudit&&args.getString("rawGuideSelective")=="1"
            it.raw12ReuseGuideBuffers=it.aesRawGuideAudit&&args.getString("raw12ReuseGuideBuffers")=="1"
            it.raw12KeepGuideProgress=it.aesRawGuideUse&&args.getString("raw12KeepGuideProgress")=="1"
            it.suppressOrdinaryRaw12=true // diagnostic arms explicitly choose the backend
            it.raw12FusePhotographyCube=args.getString("raw12FusePhotographyCube")=="1"
            it.raw12GuardBitset=it.raw12FusePhotographyCube&&args.getString("raw12GuardBitset")=="1"
            it.raw12NativeSparseGuard=it.raw12FusePhotographyCube&&args.getString("raw12NativeSparseGuard")=="1"
            it.raw18DirectPrefix=it.raw12FusePhotographyCube&&args.getString("raw18DirectPrefix")=="1"
            if(args.getString("portrait512Mode19")=="SHADOW"){
                require(args.getString("portraitLockedDraft12")=="1"&&args.getString("portraitFieldReuse")=="1"&&
                    args.getString("portraitNeutralReuse12")=="1"&&args.getString("portraitNeutralProof12")=="1")
                val pin=requireNotNull(args.getString("portrait512InstalledApk19"))
                require(pin.matches(Regex("[0-9a-f]{64}"))&&pin.any{ch->ch!='0'})
                it.portrait512ShadowApkPin19=pin
            }
            it.raw12NativeGuideStats=args.getString("raw12NativeGuideStats")=="1"
            it.raw12SelectiveScalar=args.getString("raw12SelectiveScalar")=="1"
            it.raw25BasicSparseGamut=it.aesRawGuideUse&&it.aesRawSpool&&
                store.context.packageName=="com.nikonlink.app.p12raw42051"&&android.os.Build.DEVICE=="xuanyuan"&&
                args.getString("raw25BasicSparseGamut")=="1"
            it.raw12VerifiedPhotoDecimal=args.getString("raw12VerifiedPhotoDecimal")=="1"
            it.raw12BandsPacked=(args.getString("raw12BandsPacked")?.toIntOrNull()?:0).coerceIn(0,3)
            it.raw12AheadPortraitNativeBytes=if(args.getString("raw12AheadCpuStock")=="1")512L shl 20 else 0L
                it.aesRawGuardLinearLsb=(args.getString("rawGuideGuardLsb")?.toIntOrNull()?:1).coerceIn(1,16)
            }
        val stamps=ConcurrentHashMap<String,ConcurrentHashMap<String,Long>>()
        val starts=ConcurrentHashMap<String,Long>()
        val items=mutableListOf<Item>(); val destinations=mutableSetOf<String>(); var maxOutstanding=0
        var monitor:Deferred<Result<Unit>>?=null
        val activeFrom=java.util.concurrent.atomic.AtomicLong()
        val activeUntil=java.util.concurrent.atomic.AtomicLong()
        val observedOrientations=IntArray(count)
        val resolver=store.context.contentResolver
        val files=(0 until count).map { i ->
            val isRaw=rawAt(i)
            val extension=if(isRaw)".NEF" else ".JPG"
            CameraFile(873000+i,"$run-$i"+extension,if(p4Corpus)corpus[i].length()else fixture.length(),if(isRaw)0x3800 else 0x3801,1,
                if(isRaw)CameraFileFormat.RAW else CameraFileFormat.JPEG,2L+i)
        }
        var heldModel:Pair<File,File>?=null
        var recovered=0
        val exactMonitor=args.getString("p5ExactWindow")=="1"
        var monitorOpen=false
        // A previous aborted diagnostic stopped before any JPEG was published.
        // Only the test owner can retire that single, exact, verified temporary receipt.
        args.getString("retire119")?.let{ticket->
            check(nef117 && ticket=="auto:bytes:67e8a703458d69db1e64f459324c434a823afeec51a316762407c5187c48e47e")
            val stranded=checkNotNull(store.studio.job(ticket))
            val expected=File(store.context.noBackupFilesDir,"capture-source-v11/"+ticket.substringAfterLast(':')+"/origin.nef")
            check(stranded.name=="G2-1798454402969-0.NEF" && stranded.automatic && stranded.destination.isBlank() &&
                stranded.state in setOf("blocked_base","failed") && stranded.source==Uri.fromFile(expected).toString() &&
                java.nio.file.Files.isRegularFile(expected.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                sha(expected.inputStream())=="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097")
            if(stranded.state=="blocked_base"){
                store.studio.failed(ticket,"Z117a 方向探针中断，测试已结束。原始文件保留")
            }
            check(store.studio.job(ticket)?.state=="failed")
        }
        val lease117=if(nef117)PortraitHost.open117(store.context,batch117,args.getString("route117")=="context",
            PortraitHost.Reuse120.valueOf(args.getString("reuse120")?:"WARN")) else null
        try {
            if(p4Portrait&&args.getString("proveMissing")=="1"){
                check(!p4Corpus&&count==1)
                val home=PortraitHost.root(store.context)
                val model=File(home,"textured.onnx");val parked=File(home,".p4-held-textured")
                require(model.isFile&&!parked.exists()&&model.renameTo(parked))
                heldModel=model to parked
            }
            store.settings.autoDownload=false
            store.configureAuto(AutoStudio(enabled=true,source=StudioSource.CURRENT,output=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=if(strict||p4Portrait||p4Guide)94 else 92)))
            val getter: (String) -> ExportPerf.Trace? = { ticket ->
                starts[ticket]=now()
                traces[ticket]?.takeUnless { normalProduct }?.also {
                    if(probeMode!=null){
                        val state=admission().second
                        probes[ticket]=state
                        android.util.Log.i("NLinkAdmissionProbe","claim="+ticket+" "+state)
                    }
                }
            }
            store.exportPerfFixture=getter
            if(normalized)store.exportTimingFixture={ticket,key,ns->
                stamps.computeIfAbsent(ticket){ConcurrentHashMap()}.putIfAbsent(key,ns)
            }
            if(!normalProduct)store.exportPerfQueueDepth=requestedJobs
            transfer.cancelAll();delay(130);transfer.pause();delay(100)
            val fake=FakeIntakePort(8740,mapOf(1 to emptyList()))
            val session=checkNotNull(transfer.bindIntake(fake))
            transfer.refreshCaptureIntake(session,fake)
            if(args.getString("monitor")=="1")monitor=async {runCatching {MonitorReplayDevice.sustained(store.context.cacheDir,
                (args.getString("monitorFrames")?.toIntOrNull()?:1780),trackExportPressure=true,
                activeQueue={activeFrom.get() to activeUntil.get()},screen=screen,injectedGapAt=when(probeMode){"persistent"->-2;null->-1;else->50})}}
            if(screen!=null){ delay(1800) }
            if(probeMode!=null){
                // Replay owns source timing only; never alters or bypasses the production gate.
                // The initial settling window waits at most 3s for an injected frame delay to be observed.
                val seenLate=withTimeoutOrNull(3000L){
                    while(!admission().second.contains("monitorLate=true"))delay(20)
                    admission().second
                }
                if(probeMode=="settle"){
                    withTimeoutOrNull(1500L){
                        var since=0L
                        while(since==0L||now()-since<220L){
                            val (ready,state)=admission()
                            if(ready&&state.contains("monitorActive=true")){
                                if(since==0L)since=now()
                            }else since=0L
                            delay(20L)
                        }
                    }
                }
                android.util.Log.i("NLinkAdmissionProbe","testMode="+probeMode+" rows="+probeRows+
                    " scheduledLate="+seenLate+" submit="+admission().second)
            }
            val ground=now();activeFrom.set(ground)
            if(exactMonitor){P5AvcWindow.begin();monitorOpen=true}
            var soakStop86:String?=null
            if(soak86)delay(12_000L) // fixed pre-roll on the same decoder
            for((i,f) in files.withIndex()){
                if(soak86){
                    soakStop86=stopSoak86(store,now()-ground)
                    if(soakStop86!=null)break // drain actual receipts, never submit the unissued suffix
                }
                val sourceReadyNs=android.os.SystemClock.elapsedRealtimeNanos()
                val ev=if(koch24!=null)0f else if(p4Guide).18f else if(p4Portrait||masked)0f else if(args.getString("fixedRecipe")=="1"||i<count/2).28f else .71f
                store.save(recipe(ev))
                fake.card(1,files.take(i+1))
                transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(f.handle))
                transfer.processCaptureIntake(session,fake,run)
                val task=transfer.queue.value.single { it.file.handle==f.handle }
                val plan=requireNotNull(task.automatic)
                if(nef117)check(plan.recipe==recipe(ev)){"five step intake snapshot changed"}
                if(koch24!=null)check(plan.recipe==koch24){"Koch automatic snapshot differs from portrait proof"}
                val intended=if(set=="09-jpeg-pure24")0f else if(strict).18f else ev
                check(plan.studioQueue&&plan.recipe?.color?.adjust?.basic?.exposure==intended){
                    "capture plan exposure "+plan.recipe?.color?.adjust?.basic?.exposure+" vs "+intended
                }
                if(strict){
                    val planned=requireNotNull(plan.recipe)
                    val wanted=recipe(ev)
                    if(tone63!=null)check(FinishJson.toJson(planned).getString("jpegTone")==tone63 &&
                        FinishJson.fingerprintSha256(planned)==FinishJson.fingerprintSha256(wanted)){"JPEG tone changed at intake"}
                    check(planned.color.cubeSha256==wanted.color.cubeSha256&&planned.color.adjust==wanted.color.adjust&&
                        planned.color.develop==wanted.color.develop&&planned.photoLocal==wanted.photoLocal&&planned.export==wanted.export){
                        "fixed capture plan mismatch: lut="+(planned.color.cubeSha256==wanted.color.cubeSha256)+" adjust="+(planned.color.adjust==wanted.color.adjust)+" develop="+(planned.color.develop==wanted.color.develop)+" local="+(planned.photoLocal==wanted.photoLocal)+" export="+planned.export+" expected="+wanted.export
                    }
                }
                if(repeatedRaw){
                    // One app-private public original, not ten different files/photographs.
                    // Real capture event/list/plan are exercised, but deliberately enter the
                    // durable production queue at the existing original handoff (no media copies).
                    val capture=checkNotNull(plan.captureFingerprint){"no durable distinct capture identity"}
                    val receipt=capturePublicationKey(capture,input)
                    val ticket="auto:bytes:"+receipt
                    check(items.none{it.ticket==ticket}){"distinct capture identities must produce distinct jobs"}
                    traces[ticket]=trace()
                    val tick=now();val source=Uri.fromFile(fixture)
                    store.acceptAutomatic(source,f.fileName,requireNotNull(plan.recipe),receipt)
                    transfer.markCaptureReceipt(requireNotNull(plan.captureReceipt))
                    items+=Item(ticket,tick,ev,source.toString(),input,FinishJson.fingerprintSha256(requireNotNull(plan.recipe)))
                    maxOutstanding=maxOf(maxOutstanding,items.count{store.studio.job(it.ticket)?.state!="done"})
                    if(interval>0)delay(interval)
                    continue
                }
                val temp=File.createTempFile("p0-perf-intake-",if(rawAt(i))".nef" else ".jpg",root)
                try {
                    (if(p4Corpus)corpus[i]else fixture).copyTo(temp,overwrite=true)
                    if(!timeOriginalRead&&!large&&!realRaw&&!p4Corpus)temp.appendBytes("$run/$i".toByteArray())
                    val id=sha(temp.inputStream())
                    if(timeOriginalRead)check(id==(if(p5Corpus)hashes[i] else input)){"actual timed source digest differs from pinned intake input"}
                    val ticket="auto:bytes:"+plan.sourceReceipt(id)
                    traces[ticket]=trace()
                    val tick=now()
                    val out=transfer.saveAutomatic(temp,f,f.fileName,plan,sourceReadyNs)
                    check(out is TransferManager.SaveOutcome.Saved) {
                        "Intake failed for ticket $ticket. " + (out as? TransferManager.SaveOutcome.Failed)?.reason
                    }
                    transfer.markCaptureReceipt(requireNotNull(plan.captureReceipt))
                    check(sha(requireNotNull(resolver.openInputStream(Uri.parse(out.path))))==id)
                    if(p5Corpus){
                        val orientation=checkNotNull(resolver.openInputStream(Uri.parse(out.path))).use(::ExifInterface)
                            .getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
                        val expectedOrientation=originalManifest[i][3].toInt()
                        check(if(expectedOrientation==0)
                            rawAt(i)||orientation==0||orientation==1 else orientation==expectedOrientation){
                            "Original orientation slot="+(i+1)+" observed="+orientation+" physicalPrimary="+expectedOrientation+
                                " verifiedSha="+id
                        }
                        observedOrientations[i]=orientation
                    }
                    items+=Item(ticket,tick,ev,out.path,id,FinishJson.fingerprintSha256(requireNotNull(plan.recipe)))
                    maxOutstanding=maxOf(maxOutstanding,items.count{store.studio.job(it.ticket)?.state!="done"})
                }finally{temp.delete()}
                if(interval>0 && (!soak86 || i<files.lastIndex))delay(interval)
            }
            val signalled=if(soakStop86==null)files else files.take(items.size)
            signalled.forEach{transfer.receiveCaptureSignal(session,PtpConstants.EVENT_OBJECT_ADDED,listOf(it.handle))}
            val queuedBefore=transfer.queue.value.map{it.file.handle}
            transfer.processCaptureIntake(session,fake,run)
            check(queuedBefore==transfer.queue.value.map{it.file.handle}){"duplicate queued on replay"}
            heldModel?.let{(model,parked)->
                val item=items.single()
                val failed=withTimeout(15_000L){
                    var found=store.studio.job(item.ticket)
                    while(found?.state!="failed"){delay(50);found=store.studio.job(item.ticket)}
                    requireNotNull(found)
                }
                check(failed.destination.isBlank()&&failed.failure.contains("missing",ignoreCase=true))
                check(sha(requireNotNull(resolver.openInputStream(Uri.parse(item.original))))==item.identity)
                require(!model.exists()&&parked.renameTo(model))
                heldModel=null;recovered=1
                store.retryJob(item.ticket)
            }
            val done=withTimeout(if(soak86)180_000L else 45*60*1000L) {
                val rows=LinkedHashMap<String,Long>()
                while(rows.size<items.size){
                    for(it in items)if(it.ticket !in rows){
                        val job=checkNotNull(store.studio.job(it.ticket))
                        if(recovered!=1&&job.state in setOf("failed","blocked_base")){
                            check(keepPerTicketFailures){job.failure}
                            failures[it.ticket]=job.failure
                            rows[it.ticket]=now()
                        }
                        if(job.state=="done")rows[it.ticket]=now()
                    }
                    if(rows.size<items.size)delay(75)
                }
                rows
            }
            val exactWindow=if(exactMonitor){monitorOpen=false;P5AvcWindow.end()}else ""
            val detail=items.joinToString("\n"){ it ->
                val j=checkNotNull(store.studio.job(it.ticket))
                val expectedEv=if(set=="09-jpeg-pure24")0f else if(strict).18f else it.exposure
                check(j.value().color.adjust.basic.exposure==expectedEv)
                if(it.ticket in failures)return@joinToString "FAILED PRODUCTION TICKET "+it.ticket+
                    " original="+it.original+" inputSha="+it.identity+" detail="+failures[it.ticket]
                check(destinations.add(j.destination))
                val uri=Uri.parse(j.destination)
                val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                checkNotNull(resolver.openInputStream(uri)).use{ f->BitmapFactory.decodeStream(f,null,opts) }
                val actual=opts.outWidth.toString()+"x"+opts.outHeight
                val index=items.indexOf(it)
                val expected=if(p4Corpus)shapes[index]else want
                val rawOriginalPixels=if(p5Corpus&&rawAt(index)){
                    // Decoding dimensions may include a masked border beyond EXIF nominal raster.
                    // Measure the real LibRaw geometry separately and do not call nominal equality.
                    val sensor=NikonRaw.probe(store.context,Uri.parse(it.original)){ensureActive()}
                    sensor.width.toString()+"x"+sensor.height
                }else ""
                check((nef117 && opts.outWidth>0 && opts.outHeight>0) || actual==expected||actual==rawOriginalPixels||
                    (p5Corpus&&!rawAt(index)&&maxOf(opts.outWidth,opts.outHeight)==8256&&
                        expected.split("x").map(String::toInt).max()>8256)||
                    realRaw&&want=="45MP NEF"&&opts.outWidth.toLong()*opts.outHeight in 44_000_000L..46_100_000L){
                    "actual="+opts.outWidth+"x"+opts.outHeight+" want="+want+" uri="+j.destination+" trace="+traces[it.ticket]?.describe()
                }
                if(nef117)check(j.value()==recipe(it.exposure) && j.automatic)
                // Keep every output URI for scoped cleanup even on wrong dimensions.
                // The Android queue verdict and the host both independently report size mismatches.
                val profile=traces[it.ticket]?.takeUnless{normalProduct}?.describe()?:""
                if(aesCombo&&!normalProduct){
                    check(Regex("aesAnalysis=[1-9][0-9]*").containsMatchIn(profile)){profile}
                    val w=opts.outWidth.toLong()*opts.outHeight
                    fun cnt(n:String)=Regex(n+"=([0-9]+)").find(profile)?.groupValues?.get(1)?.toLong()
                    check(cnt("aesGuidePassPixels")==w&&(cnt("aesFinalPassPixels")?:0L)+(cnt("aesFinalSpoolPixels")?:0L)==w){profile}
                    if(args.getString("aesPortrait","1")=="1")check((cnt("portraitChangedRgbChannels")?:0L)>0L){profile}
                }
                val ex=checkNotNull(resolver.openInputStream(uri)).use(::ExifInterface)
                check(ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,1)==1&&!ex.hasThumbnail())
                val start=checkNotNull(starts[it.ticket]);val end=checkNotNull(done[it.ticket])
                val proof=if(p5Corpus)" captured="+originalManifest[index][4]+" inputSha="+it.identity+
                    " original="+it.original+" sourceExif="+observedOrientations[index]+" nominal="+expected+" rawProbe="+rawOriginalPixels else ""
                val exact=if(normalized){
                    val row=checkNotNull(stamps[it.ticket])
                    val fields=listOf("arrival_ns","queued_ns","claimed_ns","render_entered_ns","encoded_with_metadata_ns",
                        "output_stream_closed_ns","published_ns","gallery_ready_ns")
                    val values=fields.map{checkNotNull(row[it]){"Missing real stage $it for "+j.ticket}}
                    check(values.zipWithNext().all{(a,b)->a<=b})
                    fields.zip(values).joinToString(" ",prefix=" timing09=true "){(key,value)->"$key=$value"}+
                        " servedPublishedMs="+((values[6]-values[0])/1_000_000.0)+
                        " appSourceReadTimed="+timeOriginalRead+" osPageCache=uncontrolled"
                }else ""
                val fingerprint=FinishJson.fingerprintSha256(j.value())
                check(fingerprint==it.recipeFingerprint){"durable recipe fingerprint differs from intake"}
                if(koch24!=null)check(j.automatic&&j.value()==koch24&&j.state=="done")
                if(tone63!=null)check(j.automatic && j.state=="done" && FinishJson.toJson(j.value()).getString("jpegTone")==tone63)
                val captureAnchor=" recipeFingerprintSha256="+fingerprint+" inputSha12="+it.identity+" original12="+it.original+wire63
                "item=${it.ticket} ev=${it.exposure} arrivalMs=${it.start-ground} workerWaitMs=${start-it.start} outputMs=${end-it.start} size=$actual dst=${j.destination} "+profile+" admission={"+probes[it.ticket]+"}"+proof+captureAnchor+exact
            }
            activeUntil.set(done.values.maxOrNull()?:ground)
            val drain=activeUntil.get()-ground
            if(repeatedRaw||p5Corpus){
                val completedItems=items.filter{it.ticket !in failures}
                val before=completedItems.associate { it.ticket to checkNotNull(store.studio.job(it.ticket)) }
                check(before.values.map{it.destination}.distinct().size==completedItems.size)
                check(before.values.map{it.source}.distinct().size==(if(repeatedRaw&&completedItems.isNotEmpty())1 else completedItems.size))
                for(it in completedItems){
                    val rec=it.ticket.removePrefix("auto:bytes:")
                    store.acceptAutomatic(Uri.parse(it.original),"replay-must-not-change."+if(repeatedRaw)"NEF" else "JPG",recipe(.93f),rec)
                }
                delay(600)
                for((ticket,old) in before){
                    val next=checkNotNull(store.studio.job(ticket))
                    check(next==old&&next.state=="done"){"receipt replay changed recipe, media destination or state"}
                }
            }
            val monResult=monitor?.await()
            // Optional second invocation of the normal render path, with no publication or fixture trace.
            // This private file is not part of the automatic publish time or monitor coverage claim.
            val manualProof63=if(!manual63)"" else {
                val start63=SystemClock.elapsedRealtimeNanos()
                val file=FinishIo(store.context).renderJpeg(Uri.fromFile(fixture),fixture.name,recipe(.18f),null,
                    { error("manual63 warning: "+it) },{ ensureActive() })
                check(file.isFile && file.canonicalFile.parentFile==store.context.cacheDir.canonicalFile &&
                    file.name.startsWith("finish-") && file.extension=="jpg" && !java.nio.file.Files.isSymbolicLink(file.toPath()))
                try {
                    val ns=SystemClock.elapsedRealtimeNanos()-start63
                    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeFile(file.path,opts)
                    check(opts.outWidth.toString()+"x"+opts.outHeight==want)
                    " manualRenderSha63="+sha(file.inputStream())+" manualRenderNs63="+ns
                } finally { check(file.delete()) }
            }
            if(p4Corpus){
                check(corpus.map{sha(it.inputStream())}==hashes&&items.map{it.identity}==hashes)
            }else check(sha(fixture.inputStream())==input)
            val lineage=if(nef117)" route117="+args.getString("route117")+" steps117=5" else if(repeatedRaw)" repeatedRawSameOriginal=1 sourceCopies=0 distinctCaptureTickets=$count repeatedTicketReplay=$count preservedOriginalSha=$input" else ""
            tapOut?.flush()
            val raster119=if(nef117)items.withIndex().all{(idx,row)->
                detail.lineSequence().any{it.startsWith("item="+row.ticket+" ") && it.contains(" size="+shapes[idx]+" ")}
            } else true
            val safeSummary=" verifiedDistinctInputs="+(if(soak86)items.size else hashes.size)+
                " missingModelRecovered="+recovered+" verifiedReceiptReplays="+
                (if(soak86)items.size-failures.size else if(repeatedRaw||p5Corpus)count else 0)+
                (if(soak86)" private11Soak86=1 soakStop86="+(soakStop86?:"none") else "")
            val snap=(tapPath?.let{" preEncodeFile="+it.name+" preEncodeBytes="+it.length()}?:"") +
                (preDigest?.let{
                    check(digestedBytes>0)
                    " preEncodeSHA256="+it.digest().joinToString(""){v->"%02x".format(v.toInt() and 255)}+
                        " preEncodeHashedBytes="+digestedBytes
                }?:"")
            "G2 QUEUE "+(if(soakStop86!=null)"STOPPED" else if(failures.isEmpty()&&raster119)"PASS" else "HAS-FAILED")+
                " requestedJobs=$requestedJobs count=$count published="+destinations.size+" failedCount="+failures.size+" size=$want intervalMs=$interval peakOutstanding=$maxOutstanding drainMs=$drain imagesPerMinute=${count*60000.0/drain} monitorReplay=${monitor!=null} monitorPassed=${monResult?.isSuccess} monitorError=${monResult?.exceptionOrNull()?.message}$lineage$safeSummary$snap$manualProof63" +
                (if(exactMonitor)"\nP5 EXACT WINDOW "+exactWindow else "")+"\n"+detail
        }finally{
            try {
            heldModel?.let{(model,parked)->if(!model.exists()&&parked.isFile)parked.renameTo(model)}
            if(monitorOpen)P5AvcWindow.cancel()
            tapOut?.close()
            monitor?.cancel()
            store.exportPerfFixture=null
            store.exportTimingFixture=null
            store.exportPerfQueueDepth=beforeDepth
            transfer.cancelAll()
            store.settings.autoDownload=oldDownload
            store.save(oldRecipe);store.configureAuto(oldAuto)
            // Jobs own their recipe; a completed output is expected to remain replayable.
            if(items.isEmpty()||koch24!=null||nef117)cube.delete()
            }finally { lease117?.close() }
        }
    }
}
