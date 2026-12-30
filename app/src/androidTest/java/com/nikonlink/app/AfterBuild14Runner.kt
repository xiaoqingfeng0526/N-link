package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import com.nikonlink.app.ui.processing.GalleryExportInput
import com.nikonlink.app.ui.processing.estimateGalleryPixels
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Uses real production FinishIo and checks the delivered URI, not a staging bitmap. */
class AfterBuild14Runner : Instrumentation() {
    private lateinit var args:Bundle
    private object HistRange {
        fun white(b:android.graphics.Bitmap):Int {
            val r=IntArray(b.width);var n=0
            for(y in 0 until b.height){b.getPixels(r,0,b.width,0,y,b.width,1)
                n+=r.count{p->(p ushr 16 and 255)==255||(p ushr 8 and 255)==255||(p and 255)==255}
            }
            return n
        }
    }
    private fun localMasks(n:Int):List<LocalMask> {
        val point={x:Float,y:Float->LocalPoint(x,y)}
        val path=listOf(point(.24f,.12f),point(.38f,.41f),point(.54f,.69f),point(.68f,.91f))
        val brush=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(path,.025f),
            LocalStroke(listOf(point(.37f,.39f),point(.51f,.64f)),.007f,true)),
            feather=32f,exposure=.21f,texture=61f,sharpness=12f)
        val rest=listOf(
            LocalMask(LocalMaskKind.LINEAR,start=point(.22f,.39f),end=point(.74f,.61f),exposure=-.21f),
            LocalMask(LocalMaskKind.RADIAL,start=point(.35f,.19f),end=point(.78f,.87f),invert=true,
                sharpness=33f,exposure=.12f,opacity=51f),
            LocalMask(LocalMaskKind.RADIAL,start=point(.48f,.42f),end=point(.81f,.73f),feather=27f,tint=8f),
            LocalMask(LocalMaskKind.LINEAR,start=point(.18f,.75f),end=point(.83f,.30f),opacity=73f,hue=7f),
            LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(listOf(point(.58f,.34f),point(.41f,.68f)),.01f)),
                opacity=84f,sharpness=32f),
            LocalMask(LocalMaskKind.RADIAL,start=point(.39f,.40f),end=point(.82f,.81f),saturation=20f),
            LocalMask(LocalMaskKind.LINEAR,start=point(.48f,.42f),end=point(.59f,.68f),invert=true,exposure=-.09f))
        return (listOf(brush)+rest).take(n)
    }
    private fun sampledLocalPrecision(file:java.io.File):String {
        val w=5504;val h=8256
        val targets=listOf(Triple(2796,7093,0),Triple(782,7321,1),Triple(4813,61,0),Triple(2457,466,2))
        val all=localMasks(4)
        val scenarios=(1..4).map{n->"stages"+n to all.take(n)} + listOf(
            "s4-no-radial-sharpen" to all.mapIndexed { i,m->if(i==2)m.copy(sharpness=0f)else m },
            "s4-radius-only" to all.mapIndexed { i,m->if(i==2)m.copy(exposure=0f)else m })
        val result=mutableListOf<String>()
        check(SpatialNative.available)
        java.io.RandomAccessFile(file,"r").use { f->
            check(f.length()==w.toLong()*h*3)
            for((id,masks) in scenarios){
                val stream=LocalDevelop.StreamLocal(masks,w,h)
                val handle=stream.openGpu(false);check(handle!=0L){"No GPU stage test handle"}
                try{
                    for((x,y,c) in targets){
                        val top=maxOf(0,y-stream.margin);val end=minOf(h,y+1+stream.margin);val rows=end-top
                        f.seek(top.toLong()*w*3)
                        val src=ByteArray(w*rows*3);f.readFully(src)
                        val a=IntArray(w*rows){i->0xff000000.toInt() or
                            ((src[i*3].toInt() and 255) shl 16) or ((src[i*3+1].toInt() and 255) shl 8) or (src[i*3+2].toInt() and 255)}
                        val ref=android.graphics.Bitmap.createBitmap(a,w,rows,android.graphics.Bitmap.Config.ARGB_8888)
                        try {
                            // Real CPU and GPU strip functions, same globally mapped decoded RGB
                            // and margins. This is a diagnostic strip, not a MediaStore run.
                            val b=stream.run(a.copyOf(),ref,top,end,y,1){}
                            val g=IntArray(w)
                            check(stream.gpuBand(handle,a,ref,top,end,y,1,g,null){})
                            val v=((b[x] ushr (16-8*c)) and 255);val u=((g[x] ushr (16-8*c)) and 255)
                            result.add("case="+id+" xy="+x+","+y+" channel="+c+" cpu="+v+" gpu="+u+" diff="+(u-v))
                        }finally{ref.recycle()}
                    }
                }finally{LocalBandGpu.stop(handle,null)}
            }
        }
        return result.joinToString("\n")
    }
    private fun boundedWholeReference():String {
        val w=1259;val h=1493
        val pixels=IntArray(w*h){i->
            val x=i%w;val y=i/w
            val q=if(((x+3)*(y+7)/17)%37<18)0xffd2b86e.toInt() else 0xff234f9d.toInt()
            q xor ((x xor y) and 31)
        }
        val src=android.graphics.Bitmap.createBitmap(pixels,w,h,android.graphics.Bitmap.Config.ARGB_8888)
        try{
            return listOf(1,4,8).flatMap{n->
                val m=localMasks(n)
                val whole=LocalDevelop.mask(src,src,m)
                val ref=IntArray(w*h).also{whole.getPixels(it,0,w,0,0,w,h)}
                whole.recycle()
                val stream=LocalDevelop.StreamLocal(m,w,h)
                listOf(35,96,127).map{band->
                    var worst=0;var changed=0;var widest=0;var differentOutsideBrush=0
                    for(y in 0 until h step band){
                        val nRows=minOf(band,h-y)
                        val top=maxOf(0,y-stream.margin);val end=minOf(h,y+nRows+stream.margin)
                        val actual=stream.run(pixels.copyOfRange(w*top,w*end),src,top,end,y,nRows){}
                        for(i in actual.indices){
                            val p=actual[i];val at=y*w+i;val q=ref[at];val change=(p!=q)
                            if(change)changed++
                            if(n==1&&q==pixels[at]&&p!=pixels[at])differentOutsideBrush++
                            for(shift in listOf(0,8,16)){
                                val a=kotlin.math.abs((p ushr shift and 255)-(q ushr shift and 255))
                                worst=maxOf(worst,a)
                                if(i/w==0||i/w==nRows-1)widest=maxOf(widest,a)
                            }
                        }
                    }
                    check(worst<=1&&widest<=1&&differentOutsideBrush==0){"local bound mismatch n=$n band=$band max=$worst seams=$widest outside=$differentOutsideBrush"}
                    "masks=$n/band=$band/halo=${stream.margin}/diff=$changed/max=$worst/seam=$widest/outsideBrush=$differentOutsideBrush"
                }
            }.joinToString(";")
        }finally{src.recycle()}
    }
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments); args=arguments ?: Bundle(); start() }
    override fun onStart() {
        val result=Bundle()
        try {
            if(args.getString("front")=="1"){
                check(targetContext.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val host=startActivitySync(android.content.Intent(targetContext,MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                runOnMainSync {host.window.decorView.keepScreenOn=true}
                waitForIdleSync()
                android.util.Log.i("NLinkPhysicalProbe","physical export test host started")
            }
            val context=targetContext
            val stable=args.getString("gpuFixtures")=="1"
            val root=if(stable)File(context.filesDir,"nlink-gpu-fixtures") else File(context.cacheDir,"after-b14")
            val dumpRoot=if(stable)File(context.cacheDir,"nlink-gpu-tap").apply{mkdirs()} else root
            val which=args.getString("mode") ?: "photo"
            if(which=="local-matched-context"){
                val input=File(root,args.getString("photo")?:"r2-45-exif8.jpg")
                val color=BitmapFactory.Options().apply {
                    inPreferredConfig=android.graphics.Bitmap.Config.ARGB_8888
                    inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                }
                val orientation=ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
                val jpeg=checkNotNull(android.graphics.BitmapRegionDecoder.newInstance(input.absolutePath,false))
                val output=File(dumpRoot,"matched-local-input.rgb")
                try {
                    val w=if(orientation in 5..8)jpeg.height else jpeg.width
                    val h=if(orientation in 5..8)jpeg.width else jpeg.height
                    output.outputStream().buffered(524288).use{to->
                        val codes=IntArray(w*96);val packed=ByteArray(w*96*3)
                        for(y in 0 until h step 96){
                            val n=minOf(96,h-y)
                            val band=JpegStreaming.decodeUprightBand(jpeg,color,orientation,y,y+n,cached=true)
                            try{
                                band.getPixels(codes,0,w,0,0,w,n)
                                for(i in 0 until w*n){
                                    val c=codes[i];packed[i*3]=(c ushr 16).toByte()
                                    packed[i*3+1]=(c ushr 8).toByte();packed[i*3+2]=c.toByte()
                                }
                                to.write(packed,0,w*n*3)
                            }finally{band.recycle()}
                        }
                    }
                    check(output.length()==w.toLong()*h*3)
                    result.putString("stream","EXACT SAME PADDED JPEG DECODER INPUT: "+w+"x"+h+" orientation="+orientation)
                }finally{jpeg.recycle()}
                finish(Activity.RESULT_OK,result);return
            }
            if(which=="local-precision-taps"){
                result.putString("stream","LOCAL PRECISION DIAGNOSTIC\n"+sampledLocalPrecision(File(root,"neutral-rgb-preencode.rgb")))
                finish(Activity.RESULT_OK,result);return
            }
            if(which=="local-whole-reference"){
                result.putString("stream","BOUNDED LOCAL PASS "+boundedWholeReference())
                finish(Activity.RESULT_OK,result);return
            }
            val name=requireNotNull(args.getString("photo"))
            check(name.matches(Regex("[A-Za-z0-9._-]+")) && name.length<100)
            val file=File(root,name); check(file.isFile)
            val source=Uri.fromFile(file)
            val io=FinishIo(context)
            val size=if(args.getString("size")=="social")SizeMode.SOCIAL else SizeMode.SOURCE
            val export=ExportLayer(sizeMode=size,stripCaptureMetadata=args.getString("strip")=="1")
            val curve=DevelopColor(curves=DevelopCurves(master=listOf(CurvePoint(0f,0f),
                CurvePoint(.28f,.18f),CurvePoint(.72f,.81f),CurvePoint(1f,1f))))
            val cube=File(root,"synthetic-nonidentity.cube").apply {
                writeText("LUT_3D_SIZE 2\n0 .02 .05\n.92 .02 .05\n0 .95 .05\n.92 .95 .05\n0 .02 .84\n.92 .02 .84\n0 .95 .84\n.92 .95 .84\n")
            }
            val combined=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,develop=curve,
                adjust=Adjust(basic=BasicAdjust(exposure=.28f)), detail=DevelopDetail(clarity=args.getString("clarity")?.toFloatOrNull()?:18f,sharpness=22f),
                finishing=DevelopFinish(vignette=-15f,grain=12f))
            val recipe=when(args.getString("recipe")) {
                "axis" -> FinishRecipe(export=export, photoCrop=PhotoCrop(.05f,.08f,.94f,.96f))
                "exposure" -> FinishRecipe(export=export,color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=.28f))))
                "curve" -> FinishRecipe(export=export,color=ColorLayer(develop=curve))
                "lut" -> FinishRecipe(export=export,color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath))
                "detail" -> FinishRecipe(export=export,color=ColorLayer(detail=DevelopDetail(sharpness=22f)))
                "mask" -> FinishRecipe(export=export,photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
                "border" -> FinishRecipe(export=export,layout=LayoutLayer(formatId="WHITE_BORDER",infoLevel=InfoLevel.WITH_LENS),
                    marks=MarksLayer(exifPlate=true))
                "local-stream-1","local-stream-4","local-stream-8","local-stream-dehaze" -> {
                    val mode=args.getString("recipe").orEmpty()
                    val masks=if(mode.endsWith("dehaze")) listOf(LocalMask(LocalMaskKind.RADIAL,dehaze=44f))
                        else localMasks(mode.substringAfterLast('-').toInt())
                    FinishRecipe(export=export,photoLocal=PhotoLocal(masks=masks))
                }
                "complex","complex-border","no-clarity","no-lut","no-mask","optics-complex" -> {
                    val flag=args.getString("recipe")
                    FinishRecipe(export=export, color=when(flag){
                        "no-clarity" -> combined.copy(detail=combined.detail.copy(clarity=0f))
                        "no-lut" -> combined.copy(source=ColorSource.NONE,cubePath=null)
                        "optics-complex" -> combined.copy(finishing=combined.finishing.copy(bloom=44f,halation=37f))
                        else -> combined
                    },layout=if(flag=="complex")LayoutLayer() else LayoutLayer(formatId="WHITE_BORDER"),
                    photoCrop=PhotoCrop(.05f,.08f,.94f,.96f),
                    photoLocal=if(flag=="no-mask") PhotoLocal() else PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
                }
                "optics-bloom","optics-halo","optics-both" -> FinishRecipe(export=export,
                    color=ColorLayer(finishing=DevelopFinish(
                        bloom=if(args.getString("recipe")=="optics-halo")0f else 50f,
                        halation=if(args.getString("recipe")=="optics-bloom")0f else 50f)))
                "gpu-tone","gpu-grade","gpu-masks","gpu-np3","gpu-color-matrix" -> {
                    val flag=args.getString("recipe")
                    val all=flag=="gpu-color-matrix"
                    val tone=if(all||flag=="gpu-tone")Adjust(basic=BasicAdjust(temperature=26f,tint=-13f,exposure=.31f,
                        saturation=17f,vibrance=24f,contrast=-15f,blacks=-8f,whites=24f))else Adjust()
                    val develop=if(all||flag=="gpu-grade")curve.with(MixerColor.RED,DevelopHsl(22f,-28f,14f))
                        .with(MixerColor.GREEN,DevelopHsl(-19f,34f,-20f)).with(MixerColor.BLUE,DevelopHsl(18f,-26f,24f))
                        .copy(grading=DevelopGrading(shadows=DevelopWheel(207f,24f,9f),midtones=DevelopWheel(51f,13f,-7f),
                            highlights=DevelopWheel(42f,17f,11f),global=DevelopWheel(68f,17f,4f),balance=-13f,blending=72f)) else DevelopColor()
                    val masks=if(all||flag=="gpu-masks")listOf(
                        LocalMask(LocalMaskKind.LINEAR,exposure=.22f,opacity=62f),
                        LocalMask(LocalMaskKind.RADIAL,highlights=12f,shadows=14f,exposure=-.23f,hue=-12f,feather=38f,opacity=78f),
                        LocalMask(LocalMaskKind.LUMINANCE,temperature=11f,whites=12f,contrast=17f,saturation=-19f,low=34f,high=84f),
                        LocalMask(LocalMaskKind.COLOR,exposure=.27f,tint=-9f,invert=true,opacity=54f,raster=LocalRaster.of(47,31,
                            ByteArray(47*31){ j->((j%47)*4+j/47*3).coerceIn(0,255).toByte()}))) else emptyList()
                    val np=if(flag=="gpu-np3")File(root,"gpu-np3-reference.NP3").let{ q ->
                        check(q.isFile);Np3Ref(q.absolutePath,FinishJson.sha256(q.readBytes()),q.name,true)
                    }else null
                    val color=ColorLayer(source=if(np!=null)ColorSource.NP3 else if(all)ColorSource.CUBE else ColorSource.NONE,
                        np3=np,cubePath=if(all)cube.absolutePath else null,adjust=tone,develop=develop)
                    FinishRecipe(export=export,color=color,photoLocal=PhotoLocal(masks=masks))
                }
                "fallback" -> FinishRecipe(export=export,photoCrop=PhotoCrop(turns=1))
                else -> FinishRecipe(export=export)
            }
            if(which=="band-decode"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                // Deliberately non-MCU-multiple dimensions and sharply opposed
                // RGB values; Android's ordinary JPEG encoder writes 4:2:0.
                val rw=857;val rh=635
                val colors=IntArray(rw*rh){i ->
                    val x=i%rw;val y=i/rw
                    val rgb=if((x/3+y/5)%2==0)0x00ff30bd else 0x0001bc42
                    0xff000000.toInt() or (rgb xor ((x*5+y*3) and 31))
                }
                val fixture=File(root,"chroma-stripe-proof.jpg")
                val pixels=android.graphics.Bitmap.createBitmap(colors,rw,rh,android.graphics.Bitmap.Config.ARGB_8888)
                try { check(fixture.outputStream().use { pixels.compress(android.graphics.Bitmap.CompressFormat.JPEG,92,it) }) }
                finally {pixels.recycle()}
                val opts=BitmapFactory.Options().apply {
                    inPreferredConfig=android.graphics.Bitmap.Config.ARGB_8888
                    inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                }
                val report=ArrayList<String>()
                for(o in intArrayOf(1,6,8)){
                    ExifInterface(fixture).apply { setAttribute(ExifInterface.TAG_ORIENTATION,o.toString());saveAttributes() }
                    val decoder=android.graphics.BitmapRegionDecoder.newInstance(fixture.absolutePath,false)!!
                    try {
                        val w=if(o==1)rw else rh;val h=if(o==1)rh else rw
                        val whole=JpegStreaming.decodeUprightBand(decoder,opts,o,0,h,false)
                        try{
                            for(rows in intArrayOf(8,64,96)){
                                var bare=0L;var safe=0L;var edge=0L;var tail=0L
                                for(y in 0 until h step rows){
                                    val n=minOf(rows,h-y)
                                    val gold=IntArray(w*n).also{whole.getPixels(it,0,w,0,y,w,n)}
                                    for(cached in listOf(false,true)){
                                        val next=JpegStreaming.decodeUprightBand(decoder,opts,o,y,y+n,cached)
                                        try {
                                            val got=IntArray(w*n).also{next.getPixels(it,0,w,0,0,w,n)}
                                            for(i in got.indices) if(got[i]!=gold[i]) {
                                                if(!cached)bare++
                                                else {
                                                    safe++
                                                    if(y==0||i/w<2||i/w>=n-2)edge++
                                                    if(y+n==h)tail++
                                                }
                                            }
                                        }finally{next.recycle()}
                                    }
                                }
                                report+="EXIF "+o+" rows="+rows+" upright="+w+"x"+h+" last="+(h%rows)+
                                    " bareDiff="+bare+" cachedDiff="+safe+" cachedEdge="+edge+" cachedTail="+tail
                                check(safe==0L){report.joinToString("\n")}
                            }
                        }finally{whole.recycle()}
                    }finally{decoder.recycle()}
                }
                check(report.any { !it.contains("bareDiff=0 ") }){"fixture did not exercise JPEG boundary clipping"}
                result.putString("stream","CHROMA BAND PASS\n"+report.joinToString("\n"))
            } else if(which=="bench-local-mask"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val mode=requireNotNull(args.getString("model"))
                val rounds=(args.getString("rounds")?.toInt()?:20).coerceIn(1,30)
                val positive=LocalObjectSelection.Prompt(LocalPoint(.51f,.46f),true)
                val negative=LocalObjectSelection.Prompt(LocalPoint(.1f,.14f),false)
                val power=context.getSystemService(android.os.PowerManager::class.java)
                val cases=ArrayList<String>(rounds+1)
                val millis=LongArray(rounds+1)
                val (before,after)=kotlinx.coroutines.runBlocking {
                    val tm=power.currentThermalStatus
                    for(i in 0..rounds) {
                        val frame=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                        val start=android.os.SystemClock.elapsedRealtime()
                        val detail=when(mode) {
                            "subject","background"-> {
                                val a=SubjectSelection.detectOwned(context,frame)
                                val selected=if(mode=="background")LocalRaster.background(a) else a
                                check(selected!=null){"bench requires positive input"}
                                "coverage="+selected.w+"x"+selected.h
                            }
                            "object"->{
                                val p=if(i%2==0)listOf(positive) else listOf(positive,negative)
                                val obj=LocalObjectSelection.detectOwned(context,"bench-"+name,frame,p)
                                check(obj.raster!=null && obj.timing.reused==(i>0))
                                obj.timing.toString()
                            }
                            else -> {
                                val m=LocalSemanticSelection.Mode.entries.single{it.id==mode}
                                val semantic=LocalSemanticSelection.detectOwned(context,m,frame)
                                check(semantic.raster!=null){"bench requires positive input"}
                                semantic.timing.toString()
                            }
                        }
                        millis[i]=android.os.SystemClock.elapsedRealtime()-start
                        val rt=Runtime.getRuntime()
                        val mem=android.os.Debug.MemoryInfo().also{android.os.Debug.getMemoryInfo(it)}
                        cases+="round="+i+" elapsedMs="+millis[i]+" runtime="+detail+
                            " native="+android.os.Debug.getNativeHeapAllocatedSize()+" javaUsed="+(rt.totalMemory()-rt.freeMemory())+
                            " totalPssKiB="+mem.totalPss+" thermal="+power.currentThermalStatus
                    }
                    tm to power.currentThermalStatus
                }
                val warm=millis.drop(1).sorted()
                val p50=warm[((warm.size*.5).toInt()).coerceAtMost(warm.lastIndex)]
                val p95=warm[(kotlin.math.ceil(warm.size*.95).toInt()-1).coerceIn(0,warm.lastIndex)]
                File(root,"bench-local-"+mode+"-"+name+".txt").writeText(cases.joinToString("\n"))
                result.putString("stream","LOCAL BENCH mode="+mode+" source="+name+" warm="+rounds+" coldMs="+millis[0]+" P50="+p50+
                    " P95="+p95+" thermal="+before+"→"+after+" only app model time; not frame draw")
            } else if(which=="bench-local-cancel"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val m=LocalSemanticSelection.Mode.SKY
                val ok=kotlinx.coroutines.runBlocking {
                    val launched=kotlinx.coroutines.CompletableDeferred<Unit>()
                    var committed=false
                    val scope=kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
                    val frame=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                    val job=scope.launch {
                        LocalSemanticSelection.detectOwned(context,m,frame){launched.complete(Unit)}
                        committed=true
                    }
                    kotlinx.coroutines.withTimeout(6000){launched.await()}
                    job.cancel()
                    job.join()
                    kotlinx.coroutines.withTimeout(6000){
                        val next=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                        val applied=LocalSemanticSelection.detectOwned(context,m,next)
                        !committed&&applied.raster!=null&&job.isCancelled
                    }
                }
                check(ok){"cancelled semantic inference committed or stalled next photo"}
                result.putString("stream","LOCAL CANCEL PASS: cancellation after native ORT call armed; no committed result, next positive inference succeeded")
            } else if(which=="object"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                for(model in listOf(LocalSemanticSelection.Mode.OBJECT_ENCODER,LocalSemanticSelection.Mode.OBJECT_DECODER)){
                    if(!LocalSemanticSelection.installed(context,model)) kotlinx.coroutines.runBlocking {
                        LocalSemanticSelection.import(context,Uri.fromFile(File(root,model.id+".onnx")),model)
                    }
                }
                val k="device-proof-"+name
                fun point(arg:String,x:Float,y:Float):LocalPoint {
                    val pos=args.getString(arg)?.split(',')?:return LocalPoint(x,y)
                    check(pos.size==2)
                    return LocalPoint(pos[0].toFloat(),pos[1].toFloat())
                }
                val add=LocalObjectSelection.Prompt(point("pos",.51f,.46f),true)
                val neg=LocalObjectSelection.Prompt(point("neg",.10f,.14f),false)
                fun frame()=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                val (first,negative,undo)=kotlinx.coroutines.runBlocking {
                    val f=LocalObjectSelection.detectOwned(context,k,frame(),listOf(add))
                    val n=LocalObjectSelection.detectOwned(context,k,frame(),listOf(add,neg))
                    val u=LocalObjectSelection.detectOwned(context,k,frame(),listOf(add))
                    Triple(f,n,u)
                }
                val m=checkNotNull(first.raster){"no initial object in fixture"}
                check(!first.timing.reused&&negative.timing.reused&&undo.timing.reused)
                check(m==undo.raster){"undo did not restore exact object coverage"}
                File(root,"point-object-"+name+"-base.u8").writeBytes(m.decode())
                negative.raster?.let { File(root,"point-object-"+name+"-minus.u8").writeBytes(it.decode()) }
                result.putString("stream","OBJECT PASS "+name+" base="+m.w+"x"+m.h+" base="+first.timing+
                    " minus="+negative.timing+" undo="+undo.timing+" negativeChanged="+(m!=negative.raster))
            } else if(which=="hdr-codec"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051") && android.os.Build.VERSION.SDK_INT>=34)
                val src=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                try {
                    val before=checkNotNull(UltraHdrCodec.inspect(src)){"fixture has no gainmap"}
                    val master=checkNotNull(UltraHdrCodec.read(src)){"could not resolve source primaries or gain map"}
                    val range=HdrLinearEvidence.of(master.linear)
                    check(range.overWhite>0&&range.maximum>1.01)
                    val converted=checkNotNull(src.copy(android.graphics.Bitmap.Config.ARGB_8888,true))
                    try {
                        converted.gainmap=null
                        val applied=checkNotNull(UltraHdrCodec.attach(converted,master))
                        val dst=File(root,"hdr-encoded-"+name)
                        val encoded=UltraHdrCodec.encodeVerified(converted,dst,96)
                        FinishJpegExif.write(dst,ExifInterface(file),FinishRecipe(),converted.width,converted.height,false)
                        UltraHdrMpf.normalizeEncodedPair(dst)
                        val after=checkNotNull(BitmapFactory.decodeFile(dst.absolutePath))
                        try {
                            val reopened=checkNotNull(UltraHdrCodec.inspect(after)){"EXIF write removed the gainmap"}
                            val reopenedMaster=checkNotNull(UltraHdrCodec.read(after))
                            val reread=HdrLinearEvidence.of(reopenedMaster.linear)
                            check(reread.maximum>1.01&&reread.overWhite>0)
                            val ex=ExifInterface(dst)
                            check(ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,0)==1)
                            val diff=reopenedMaster.linear.indices.sumOf { idx -> kotlin.math.abs(master.linear[idx]-reopenedMaster.linear[idx]).toDouble() }/master.linear.size
                            result.putString("stream","HDR codec PASS: source="+before.width+"x"+before.height+
                                " inputMap="+before.mapW+"x"+before.mapH+" inputLinear="+range+
                                " createdMap="+applied.mapW+"x"+applied.mapH+" preExifMap="+encoded.mapW+"x"+encoded.mapH+
                                " postExifMap="+reopened.mapW+"x"+reopened.mapH+" afterLinear="+reread+" linearMeanDelta="+diff)
                        }finally{after.recycle()}
                        val negative=checkNotNull(src.copy(android.graphics.Bitmap.Config.ARGB_8888,true))
                        try {
                            negative.gainmap=null
                            check(UltraHdrCodec.attach(negative,UltraHdrCodec.Master(before.width,before.height,
                                FloatArray(master.linear.size){.6f}))==null)
                            check(!negative.hasGainmap())
                        }finally{negative.recycle()}
                    }finally{converted.recycle()}
                }finally{src.recycle()}
            } else if(which=="hdr-delivery"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051") && android.os.Build.VERSION.SDK_INT>=34)
                val raw=name.endsWith(".nef",true)
                val crop=PhotoCrop(.10f,.08f,.90f,.91f,turns=1,flipX=true)
                val hdr=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL,ultraHdr=true,hdrHighlights=16f),
                    photoCrop=crop,layout=LayoutLayer(formatId="WHITE_BORDER"),
                    color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=if(raw)2f else .14f))))
                val delivered=io.publish(source,name,hdr,null,{},{})
                val fileOut=File(root,"hdr-delivered-"+name.substringBeforeLast('.')+".jpg")
                checkNotNull(context.contentResolver.openInputStream(delivered)).use { st->fileOut.outputStream().use(st::copyTo) }
                val output=checkNotNull(BitmapFactory.decodeFile(fileOut.absolutePath))
                try{
                    val g=checkNotNull(UltraHdrCodec.inspect(output))
                    val rgb=checkNotNull(UltraHdrCodec.read(output))
                    val stats=HdrLinearEvidence.of(rgb.linear)
                    check(stats.maximum>1.02 && stats.overWhite>32)
                    val ex=ExifInterface(fileOut)
                    check(ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,0)==1)
                    check(ex.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION,0)==g.width)
                    check(ex.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION,0)==g.height)
                    val edge=maxOf(g.width,g.height)
                    check(if(raw)edge<=1280 else edge<=400)
                    result.putString("stream","HDR PRODUCTION PASS uri="+delivered+" source="+name+" main="+g.width+"x"+g.height+
                        " map="+g.mapW+"x"+g.mapH+" alternate="+stats+" exifLens="+ex.getAttribute(ExifInterface.TAG_LENS_MODEL)+
                        " display not measured")
                }finally{output.recycle()}
            } else if(which=="hdr-raw") {
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051") && name.endsWith(".nef",true))
                val decoded=io.previewSource(source,name,FinishRecipe())
                try {
                    val preview=checkNotNull(decoded.rawPreview){"no linear LibRaw preview"}
                    val raw=preview.hdrEvidence()
                    val exact=HistRange.white(decoded.bitmap)
                    val raised=BasicAdjust(exposure=2f)
                    val extended=preview.hdrEvidence(raised)
                    val clipped=preview.render(raised).let { bitmap->
                        try{HistRange.white(bitmap)}finally{bitmap.recycle()}
                    }
                    check(extended.overWhite>0&&clipped>=extended.overWhite)
                    result.putString("stream","HDR RAW preSDR source="+decoded.sourceDescription+" raw="+preview.width+"x"+preview.height+
                        " defaultPreQuant="+raw+" sdr="+decoded.bitmap.width+"x"+decoded.bitmap.height+" defaultWhite="+exact+
                        " explicitEvPlus2PreQuant="+extended+" explicitEvPlus2SdrWhite="+clipped)
                }finally{decoded.bitmap.recycle()}
            } else if(which=="semantic"){
                check(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
                val mode=LocalSemanticSelection.Mode.entries.single{it.id==args.getString("model")}
                val model=File(root,mode.id+".onnx")
                if(!LocalSemanticSelection.installed(context,mode)){
                    kotlinx.coroutines.runBlocking { LocalSemanticSelection.import(context,Uri.fromFile(model),mode) }
                }
                val sample=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
                val seg=kotlinx.coroutines.runBlocking { LocalSemanticSelection.detectOwned(context,mode,sample) }
                val raster=seg.raster
                val proof=File(root,"semantic-"+mode.id+"-"+name+".u8")
                raster?.let { proof.writeBytes(it.decode()) }
                result.putString("stream","SEMANTIC PASS mode="+mode.id+" fixture="+name+" available="+(raster!=null)+
                    " dims="+raster?.w+"x"+raster?.h+" peak="+seg.confidence+" fraction="+seg.fraction+
                    " timings="+seg.timing+" memory="+android.os.Debug.getNativeHeapAllocatedSize())
            } else if(which=="estimate"){
                val orientation=ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeFile(file.absolutePath,bounds)
                val forecast=estimateGalleryPixels(GalleryExportInput(bounds.outWidth,bounds.outHeight,orientation,jpeg=true),
                    recipe,export,RenderMemory.remainingHeap())
                val dimensions=forecast.width.toString()+"x"+forecast.height
                args.getString("expect")?.let { check(it==dimensions){"forecast mismatch "+forecast} }
                val mustConstrain=args.getString("recipe")=="fallback"
                check(forecast.constrained==mustConstrain)
                if(mustConstrain)check(!forecast.blockedBy.isNullOrBlank())
                result.putString("stream","R2 ESTIMATE "+dimensions+" constrained="+forecast.constrained+" reason="+forecast.blockedBy)
            } else if(which=="monitor-idle") {
                val n=(args.getString("monitorFrames")?.toIntOrNull()?:3300).coerceIn(440,7000)
                kotlinx.coroutines.runBlocking {
                    MonitorReplayDevice.sustained(context.cacheDir,n,trackExportPressure=true)
                }
                result.putString("stream","MONITOR IDLE PASS same synthetic offscreen frames/overlays/cache I/O; no photo exports; requests=$n")
            } else if(which=="bench-photo") {
                val variant=args.getString("perf")?:"F"
                val rounds=(args.getString("rounds")?.toIntOrNull()?:4).coerceIn(2,6)
                val power=context.getSystemService(android.os.PowerManager::class.java)
                val stop=java.util.concurrent.atomic.AtomicBoolean(false)
                val watchdog=if(args.getString("probe")=="1") kotlin.concurrent.thread(isDaemon=true,name="nlink-probe") {
                    repeat(3) {
                        Thread.sleep(5500)
                        if(!stop.get()) for((t,stack) in Thread.getAllStackTraces()) {
                            if(stack.any { it.className.startsWith("com.nikonlink.app.camera.gallery.studio") ||
                                    it.className.endsWith("AfterBuild14Runner") || it.className.endsWith("BandedJpegDecoder") }) {
                                android.util.Log.i("NLinkPhysicalProbe","thread="+t.name+" state="+t.state+" "+stack.take(28).joinToString(" > "))
                            }
                        }
                    }
                } else null
                val totals=LongArray(rounds)
                val proof=ArrayList<String>(rounds)
                for(i in 0 until rounds){
                    val trace=ExportPerf.Trace(variant,bandRows=args.getString("bandRows")?.toIntOrNull())
                    val warnings=mutableListOf<String>()
                    val start=android.os.SystemClock.elapsedRealtime()
                    val dest=ExportPerf.record(trace) { io.publish(source,name,recipe,null,{warnings.add(it)},{}) }
                    totals[i]=android.os.SystemClock.elapsedRealtime()-start
                    val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    context.contentResolver.openInputStream(dest)!!.use{BitmapFactory.decodeStream(it,null,o)}
                    args.getString("expect")?.let { check(it=="${o.outWidth}x${o.outHeight}"){"unexpected source dimensions"} }
                    check(warnings.isEmpty())
                    val mem=android.os.Debug.MemoryInfo().also{android.os.Debug.getMemoryInfo(it)}
                    proof+="round=$i pid=${android.os.Process.myPid()} elapsedMs=${totals[i]} dimensions=${o.outWidth}x${o.outHeight} dst=$dest pssKiB=${mem.totalPss} thermal=${power.currentThermalStatus} "+trace.describe()
                }
                stop.set(true)
                val warm=totals.drop(1).sorted()
                result.putString("stream","GPU BENCH PASS no RGB tap; cold=${totals[0]} warmP50=${warm[warm.size/2]} warmP95=${warm.last()} rounds=$rounds\n"+proof.joinToString("\n"))
            } else if(which=="cancel-pending"){
                val before=context.cacheDir.list()?.filter { it.startsWith("finish-") }?.toSet()
                var pending:Uri?=null
                fun pub()=io.publishVersion(source,"r2-cancel-pending-proof.jpg",recipe,null,{},
                    {if(pending!=null)throw CancellationException("after complete write, before publish")},
                    reserve={pending=it})
                val variant=args.getString("perf")
                val err=runCatching { if(variant==null)pub() else ExportPerf.record(ExportPerf.Trace(variant),::pub) }.exceptionOrNull()
                check(err is CancellationException){"cancel stage mismatched "+err}
                val uri=checkNotNull(pending)
                @Suppress("DEPRECATION")
                val query=android.provider.MediaStore.setIncludePending(uri)
                val remaining=context.contentResolver.query(query,arrayOf("_id"),null,null,null)?.use {it.moveToFirst()} ?: false
                check(!remaining){"pending or completed entry survives cancellation "+uri}
                check(before==context.cacheDir.list()?.filter { it.startsWith("finish-") }?.toSet()){"spool after publish cancellation"}
                result.putString("stream","R2 PENDING CANCEL removed pending URI "+uri+" and spool")
            } else if(which=="parity"){
                val orientation=ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
                val out1=File(root,"band_41.jpg")
                val out2=File(root,"band_96.jpg")
                check(JpegStreaming.write(out1,{file.inputStream()},recipe,orientation,{},41,true)!=null)
                check(JpegStreaming.write(out2,{file.inputStream()},recipe,orientation,{},96,true)!=null)
                val same=out1.inputStream().use { a -> out2.inputStream().use compare@ { b ->
                    val aa=ByteArray(65536); val bb=ByteArray(65536)
                    while(true){
                        val n=a.read(aa); val m=b.read(bb)
                        if(n!=m)return@compare false
                        if(n<0)break
                        for(i in 0 until n)if(aa[i]!=bb[i])return@compare false
                    }
                    true
                } }
                check(same){"不同条带产生不同 JPEG 像素码流"}
                result.putString("stream","R2 BAND IDENTICAL rows=41/96 bytes="+out1.length())
            } else if(which=="cancel") {
                val before=context.cacheDir.list()?.filter { it.startsWith("finish-") }?.toSet()
                var n=0
                val scan=java.util.concurrent.atomic.AtomicInteger(0)
                val variant=args.getString("perf")
                fun pub()=io.publish(source,name,recipe,null,{}, {
                    if(++n==8&&variant==null || scan.get()>=3)throw CancellationException("fixture")
                })
                val err=runCatching { if(variant==null)pub() else ExportPerf.record(ExportPerf.Trace(variant,{_,_,_->scan.incrementAndGet();Unit}),::pub) }.exceptionOrNull()
                if(variant!=null)check(scan.get()>=3){"did not cancel after actual streaming scanlines"}
                check(err is CancellationException){"cancel occurred at "+err}
                val after=context.cacheDir.list()?.filter { it.startsWith("finish-") }?.toSet()
                check(before==after){"orphan temporary files"}
                result.putString("stream","R2 CANCEL cleaned spool after checkpoints="+n)
            } else {
                val warnings=ArrayList<String>()
                val tick=android.os.SystemClock.elapsedRealtime()
                val variant=args.getString("perf")
                val requested=args.getString("scanline")=="1"
                val dump=if(requested)File(dumpRoot,"scanline-"+requireNotNull(variant)+"-"+(args.getString("bandRows")?:"96")+"-"+name+".rgb") else null
                val traceOut=dump?.outputStream()?.buffered(512*1024)
                var rowCount=0
                var scanWidth=0
                var rgb=ByteArray(0)
                val tap=traceOut?.let { stream -> { packed:IntArray,w:Int,n:Int ->
                    check(packed.size>=w*n && (scanWidth==0||scanWidth==w))
                    val size=w*n*3
                    if(rgb.size<size)rgb=ByteArray(size)
                    for(i in 0 until w*n){
                        val p=packed[i];val j=i*3
                        rgb[j]=(p ushr 16).toByte();rgb[j+1]=(p ushr 8).toByte();rgb[j+2]=p.toByte()
                    }
                    stream.write(rgb,0,size);rowCount+=n;scanWidth=w
                } }
                val trace=variant?.let { ExportPerf.Trace(it,tap,args.getString("bandRows")?.toInt(),args.getString("slots")?.toIntOrNull()?:0) }
                val choice=args.getString("localChoice")
                val p=RapidPreviewLab.prefs(context)
                val k=LocalBandGpu.OPT_IN
                val cpu="rapid_bounded_local"
                val had=p.contains(k)
                val flag=p.getBoolean(k,false)
                val hadCpu=p.contains(cpu)
                val cpuFlag=p.getBoolean(cpu,false)
                val uri=try {
                    if(choice!=null){
                        check(variant==null&&!requested&&RapidPreviewLab.available(context))
                        p.edit().apply{
                            if(choice=="default")remove(k) else putBoolean(k,choice=="on")
                            remove(cpu)
                        }.commit()
                        val effective=LocalBandGpu.enabled(context)
                        result.putString("localChoice","${choice}->${if(effective)"GPU" else "CPU"}")
                        if(choice=="off")check(!effective)
                    }
                    if(trace==null) io.publish(source,name,recipe,null,{warnings.add(it)},{})
                    else ExportPerf.record(trace) { io.publish(source,name,recipe,null,{warnings.add(it)},{}) }
                }finally{
                    traceOut?.close()
                    if(choice!=null)p.edit().apply{
                        if(had)putBoolean(k,flag)else remove(k)
                        if(hadCpu)putBoolean(cpu,cpuFlag)else remove(cpu)
                    }.commit()
                }
                if(requested){
                    check(rowCount>0&&scanWidth>0){"source did not hit production streaming"}
                    result.putString("scanline","rgb24 "+scanWidth+"x"+rowCount+" path="+dump?.name)
                }
                trace?.let { result.putString("perf",it.describe()) }
                val elapsed=android.os.SystemClock.elapsedRealtime()-tick
                val r=context.contentResolver
                val jpeg=checkNotNull(r.openInputStream(uri))
                val ex=jpeg.use(::ExifInterface)
                val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
                val photo=ExifInterface(file)
                val keys=listOf(ExifInterface.TAG_MAKE,ExifInterface.TAG_MODEL,ExifInterface.TAG_LENS_MODEL,
                    ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_F_NUMBER,ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                    ExifInterface.TAG_FOCAL_LENGTH,ExifInterface.TAG_DATETIME_ORIGINAL)
                fun compact(x:String?)=x?.trim { it.isWhitespace()||it=='\u0000' }
                if(export.stripCaptureMetadata)check(keys.all{ex.getAttribute(it)==null}){"capture metadata leaked"}
                val privateTags=listOf(ExifInterface.TAG_GPS_LATITUDE,ExifInterface.TAG_GPS_LONGITUDE,ExifInterface.TAG_MAKER_NOTE,
                    "BodySerialNumber","CameraSerialNumber","LensSerialNumber","ImageUniqueID")
                check(privateTags.all{ex.getAttribute(it)==null}){"private metadata leaked"}
                check(!ex.hasThumbnail()){"source thumbnail retained"}
                check(ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,-1)==1)
                check(ex.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH,-1)==opts.outWidth&&ex.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH,-1)==opts.outHeight)
                check(ex.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION,-1)==opts.outWidth&&ex.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION,-1)==opts.outHeight)
                if(!export.stripCaptureMetadata){
                    for(tag in keys){
                        val original=compact(photo.getAttribute(tag)) ?: continue
                        val checked=compact(ex.getAttribute(tag));check(checked!=null){"recognized fixture field omitted: "+tag}
                        val d1=FinishJpegExif.positiveDecimal(original);val d2=FinishJpegExif.positiveDecimal(checked)
                        if(d1!=null&&d2!=null)check(abs(d1-d2)<1e-6){"tag numeric mismatch: "+tag}
                        else check(original==checked){"tag mismatch: "+tag}
                    }
                }
                val exportName=File(dumpRoot,"published-"+name+".jpg")
                r.openInputStream(uri)!!.use { input->exportName.outputStream().use { input.copyTo(it) } }
                val beforeMem=File("/proc/self/status").readLines().firstOrNull{it.startsWith("VmHWM")}
                if(args.getString("reimport")=="1"){
                    val plate=FinishRecipe(layout=LayoutLayer(formatId="WHITE_BORDER",infoLevel=InfoLevel.WITH_LENS),
                        marks=MarksLayer(exifPlate=true))
                    val reimport=io.previewSource(uri,"reimported.jpg",plate)
                    try{
                        val t=reimport.photo.text(InfoLevel.WITH_LENS)
                        check(t.lens.isNotBlank()&&t.detail.isNotBlank()&&t.title!="N-Link")
                        val preview=io.preview(reimport,plate)
                        try {
                            check(preview.getPixel(0,0)!=reimport.bitmap.getPixel(0,0)){"no border rendered"}
                            val f=File(root,"reimported-exif-border.png")
                            f.outputStream().use { check(preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
                            result.putString("reimport","R1 BORDER "+t.title+" | "+t.lens+" | "+t.detail+" rendered="+preview.width+"x"+preview.height)
                        } finally {if(preview!==reimport.bitmap)preview.recycle()}
                    }finally{reimport.bitmap.recycle()}
                }
                val s=keys.joinToString("\n") { k-> k+" source="+compact(photo.getAttribute(k))+" output="+compact(ex.getAttribute(k)) }
                val dimensions=opts.outWidth.toString()+"x"+opts.outHeight
                args.getString("expect")?.let{check(dimensions==it){"expected "+it+" but got "+dimensions}}
                result.putString("stream","AFTER_BUILD14 PASS "+uri+" "+dimensions+" "+elapsed+"ms JavaMax="+Runtime.getRuntime().maxMemory()+" "+beforeMem+" NativeJavaProcessBytes="+android.os.Debug.getNativeHeapAllocatedSize()+" warnings="+warnings+"\n"+s)
            }
            finish(Activity.RESULT_OK,result)
        } catch(t:Throwable) {
            result.putString("stream","AFTER_BUILD14 FAIL "+t.stackTraceToString())
            finish(Activity.RESULT_CANCELED,result)
        }
    }
}
