package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.PhotoOrientation
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking

/** Optional isolated Glover test. The selected (x,y) is fixed by the operator, not inferred by PERSON. */
internal object BodyProbe24 {
    private fun hash(f:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use{src->
            val a=ByteArray(65536)
            while(true){
                val n=src.read(a)
                if(n<0)break
                md.update(a,0,n)
            }
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun run(host:Instrumentation,args:Bundle,result:Bundle) {
        val ctx=host.targetContext
        check(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 && ctx.packageName=="com.nikonlink.app.p12raw42051")
        check(Build.MODEL=="TB324ZC" && Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true))
        val tag=checkNotNull(args.getString("shapeBody24"))
        require(Regex("shapeBody24-[0-9a-f]{12}").matches(tag))
        val src=File(ctx.filesDir,"nlink-gpu-fixtures/z24-glover.jpg")
        val pin="6e259e4347c74e257ac3a5e5f6898281c3887d8077efb045be94149080e29d2c"
        check(src.canonicalFile==File(ctx.filesDir.canonicalFile,"nlink-gpu-fixtures/z24-glover.jpg") && hash(src)==pin)
        val mode=LocalSemanticSelection.Mode.PERSON
        check(hash(LocalSemanticSelection.verifiedFile(ctx,mode))=="77eb69524f99fcc714b1c334572e47db7506b4848611fd7f31b663c252ae5042")
        check(src.inputStream().use{PhotoOrientation.read(it)}==6)
        val dir=File(ctx.cacheDir,tag)
        check(dir.canonicalFile==File(ctx.cacheDir.canonicalFile,tag) && dir.mkdir())
        val log=File(dir,"body.tsv")
        val w=1280;val h=800
        val src4=checkNotNull(BitmapFactory.decodeFile(src.path,BitmapFactory.Options().apply{
            inSampleSize=4;inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
        }))
        check(src4.width in 1005..1006 && src4.height in 1608..1609)
        val upright=try {Bitmap.createBitmap(src4,0,0,src4.width,src4.height,Matrix().apply{setRotate(90f)},true)}
            finally {src4.recycle()}
        val input=try{Bitmap.createScaledBitmap(upright,w,h,true)}finally{upright.recycle()}
        fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
        fun write(name:String,b:Bitmap){
            val file=File(dir,name+".png")
            check(!file.exists())
            file.outputStream().buffered().use{check(b.compress(Bitmap.CompressFormat.PNG,100,it))}
            val read=checkNotNull(BitmapFactory.decodeFile(file.path))
            try{check(read.width==b.width && read.height==b.height && pixels(b).contentEquals(pixels(read)))}
            finally{read.recycle()}
            log.appendText("png\t"+name+"\t"+hash(file)+"\n")
        }
        try{
            log.writeText("input\t$pin\t$w\t$h\n")
            write("input",input)
            val faces=ReshapeBitmap24.detect(ctx,input)
            check(faces.size==1)
            val f=faces.single()
            log.appendText(listOf("face",f.left,f.top,f.right,f.bottom,f.confidence).joinToString("\t")+"\n")
            val observed=runBlocking{ LocalSemanticSelection.detectOwned(ctx,mode,input.copy(Bitmap.Config.ARGB_8888,false)) }
            val raster=checkNotNull(observed.raster)
            log.appendText(listOf("person",mode.hash,raster.w,raster.h,observed.confidence,observed.fraction,observed.timing.netMs).joinToString("\t")+"\n")
            val gray=raster.decode()
            val matte=Bitmap.createBitmap(IntArray(gray.size){0xff000000.toInt() or ((gray[it].toInt() and 255)*0x10101)},
                raster.w,raster.h,Bitmap.Config.ARGB_8888)
            try{write("person",matte)}finally{matte.recycle()}
            val band=checkNotNull(ReshapeBitmap24.band(raster,.475f,.54f))
            log.appendText(listOf("anchor",.475f,.54f,band.left,band.right).joinToString("\t")+"\n")
            val original=pixels(input)
            val edit=Reshape24.Edit(slim=65,eyes=45,chin=30)
            val cases=linkedMapOf("joint" to edit,"body" to Reshape24.Edit(waist=85),"combined" to edit.copy(waist=85))
            var faceOnly=IntArray(0)
            for((name,e) in cases){
                val start=SystemClock.elapsedRealtimeNanos()
                val mesh=Reshape24.build(w,h,faces,e,band)
                val image=ReshapeBitmap24.apply(input,mesh)
                try{
                    val elapsed=SystemClock.elapsedRealtimeNanos()-start
                    val p=pixels(image)
                    var n=0;var off=0;var touchedFace=0;var changedPrevious=0
                    val uv=FloatArray(2)
                    for(i in original.indices){
                        val u=(i%w+.5f)/w;val v=(i/w+.5f)/h
                        val inFace=u in f.left..f.right && v in f.top..f.bottom
                        if(name=="combined" && p[i]!=faceOnly[i] && (inFace || faceOnly[i]!=original[i]))changedPrevious++
                        if(original[i]==p[i])continue
                        if(inFace)touchedFace++
                        n++
                        mesh.displacement(u,v,uv)
                        if(uv[0]==0f && uv[1]==0f)off++
                    }
                    if(name=="joint")faceOnly=p
                    log.appendText(listOf("result",name,n,off,touchedFace,changedPrevious,mesh.scale,mesh.peakPx,elapsed).joinToString("\t")+"\n")
                    check(n>0 && off==0 && changedPrevious==0 && (if(name=="body")touchedFace==0 else touchedFace>0))
                    check(original.contentEquals(pixels(input)))
                    write(name,image)
                }finally{image.recycle()}
            }
            if(args.getString("shape31")=="1"){
                verifyOriginal31(ctx,src,pin,input,faces,raster,band,edit,log,args.getString("shape34")=="1")
                if(args.getString("shape34")=="1")result.putString("shape34","verified")
                result.putString("shape31","verified")
            }
            check(hash(src)==pin)
            result.putString("shapeBody24",tag)
            result.putString("shapeBody24Report",hash(log))
        }finally{input.recycle()}
    }

    /** Opt-in only, uses a frozen neutral proxy with a verified original. No public URI is created. */
    @Suppress("DEPRECATION")
    private fun verifyOriginal31(ctx:android.content.Context,src:File,pin:String,input:Bitmap,
                                 faces:List<Reshape24.Face>,raster:LocalRaster,band:Reshape24.Body,
                                 edit:Reshape24.Edit,log:File,trial34:Boolean) {
        val width=6434
        val height=4021
        val source=src.inputStream().use{requireNotNull(ExportRaster.jpegHeader(it))}
        check(source.baseline && source.width==height && source.height==width)
        val photo=FinishPhoto(com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary(
            null,null,null,null,null,null),"",src.name)
        val original=FinishIo.Decoded(input,photo,null,1280f/width,"",1280,
            sourceUri=android.net.Uri.fromFile(src),sourceWidth=width,sourceHeight=height,
            originalOrientation=6,editorSourceSha=pin)
        val recipe=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val face=faces.single()
        fun mesh(e:Reshape24.Edit,b:Reshape24.Body?=band)=Reshape24.build(input.width,input.height,faces,e,b)
        val combined=edit.copy(waist=85)
        val joined=mesh(combined)
        check(ReshapeBitmap24.band(raster,.04f,.54f)==null)
        check(runCatching{mesh(combined,null)}.exceptionOrNull() is IllegalArgumentException)
        check(runCatching{mesh(combined.copy(face=1))}.exceptionOrNull() is IllegalArgumentException)
        fun scratch()=checkNotNull(ctx.cacheDir.listFiles()).filter{
            it.name.endsWith(".jpg") && (it.name.startsWith("shape31-in-") || it.name.startsWith("shape31-out-"))
        }.toSet()
        val before=scratch()
        val owned=linkedSetOf<File>()
        fun discard(file:File){
            check(file.parentFile?.canonicalFile==ctx.cacheDir.canonicalFile && file !in before &&
                file.name.startsWith("shape31-out-") && file.name.endsWith(".jpg") && file.delete())
        }
        fun rejects(input31:FinishIo.Decoded) {
            val error=runCatching {
                discard(ReshapeJpeg31.stage(ctx,input31,recipe,joined,96){})
            }.exceptionOrNull()
            check(error is IllegalArgumentException && scratch()==before)
        }
        rejects(original.copy(editorSourceSha="0".repeat(64)))
        rejects(original.copy(originalOrientation=1))
        val abort=java.util.concurrent.CancellationException("after JPEG scanline write")
        var bytes=0L
        var calls=0
        val error=runCatching {
            discard(ReshapeJpeg31.stage(ctx,original,recipe,joined,96){
                // Check only this invocation's private output. Never unlink files discovered here.
                if(++calls%8==0){
                    val current=(scratch()-before).singleOrNull{it.name.startsWith("shape31-out-")}
                    if(current!=null && current.length()>4096L) {
                        bytes=current.length()
                        throw abort
                    }
                }
            })
        }.exceptionOrNull()
        check(error===abort && bytes>4096 && scratch()==before && hash(src)==pin)
        log.appendText("negative31\tbackground\tmissingBody\tmissingFace\twrongSha\twrongExif\t$bytes\tclean\n")
        val opts=BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val baseline=linkedMapOf<String,String>()
        val readers=mutableListOf<android.graphics.BitmapRegionDecoder>()
        try {
            fun stage(name:String,m:Reshape24.Mesh,lines:Int):File {
                val started=SystemClock.elapsedRealtimeNanos()
                val f=ReshapeJpeg31.stage(ctx,original,recipe,m,lines){}
                check(owned.add(f))
                val elapsed=SystemClock.elapsedRealtimeNanos()-started
                check(f !in before && f.canonicalFile.parentFile==ctx.cacheDir.canonicalFile)
                check(scratch()==before+owned)
                val header=f.inputStream().use{requireNotNull(ExportRaster.jpegHeader(it))}
                check(header.width==width && header.height==height)
                val orientation=f.inputStream().use{PhotoOrientation.read(it)}
                check(orientation==1)
                val r=requireNotNull(android.graphics.BitmapRegionDecoder.newInstance(f.absolutePath,false))
                readers.add(r)
                check(r.width==width && r.height==height)
                baseline[name]=hash(f)
                log.appendText("jpeg31\t$name\t$lines\t$width\t$height\t$orientation\t"+baseline.getValue(name)+"\t"+f.length()+"\t$elapsed\n")
                return f
            }
            val neutral=stage("neutral",mesh(Reshape24.Edit()),96)
            stage("face",mesh(edit),96)
            stage("combined64",joined,64)
            stage("combined96",joined,96)
            // Verify actual upright image content as well as the dimensions and EXIF tag.
            val small=requireNotNull(BitmapFactory.decodeFile(neutral.path,BitmapFactory.Options().apply{
                inSampleSize=4;inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=opts.inPreferredColorSpace
            }))
            val checkImage=try{Bitmap.createScaledBitmap(small,input.width,input.height,true)}
                finally{small.recycle()}
            var err=0L
            try {
                val a=IntArray(input.width);val b=IntArray(input.width)
                for(y in 0 until input.height){
                    input.getPixels(a,0,a.size,0,y,a.size,1)
                    checkImage.getPixels(b,0,b.size,0,y,b.size,1)
                    for(x in a.indices)for(c in 0..2)err+=kotlin.math.abs(
                        (a[x] ushr (8*c) and 255)-(b[x] ushr (8*c) and 255))
                }
            }finally{checkImage.recycle()}
            val mae=err/(3.0*input.width*input.height)
            check(mae<12.0){"EXIF6 content MAE=$mae"}
            val rows=192
            val buf=Array(4){IntArray(rows*width)}
            var faceChanged=0L;var waistChanged=0L;var pixels=0L;var spill=0L
            val mask=raster.decode()
            for(top in 0 until height step rows) {
                val bottom=minOf(top+rows,height)
                val bounds=android.graphics.Rect(0,top,width,bottom)
                for(i in readers.indices){
                    val b=requireNotNull(readers[i].decodeRegion(bounds,opts))
                    try{
                        check(b.width==width && b.height==bottom-top)
                        b.getPixels(buf[i],0,width,0,0,width,bottom-top)
                    }finally{b.recycle()}
                }
                for(k in 0 until width*(bottom-top)) {
                    check(buf[2][k]==buf[3][k]){"64/96 JPEG pixels differ"}
                    pixels++
                    val faceDiff=buf[0][k]!=buf[1][k]
                    val waistDiff=buf[1][k]!=buf[2][k]
                    if(!faceDiff && !waistDiff)continue
                    val x=(k%width+.5f)/width
                    val y=(k/width+top+.5f)/height
                    if(x in face.left..face.right && y in face.top..face.bottom) {
                        if(faceDiff)faceChanged++
                        if(waistDiff)spill++
                    }
                    if(waistDiff && y in .435f.. .645f &&
                        (mask[(y*raster.h).toInt()*raster.w+(x*raster.w).toInt()].toInt() and 255)>=128)
                        waistChanged++
                }
            }
            log.appendText("pixel31\t$pixels\t$faceChanged\t$waistChanged\t$spill\t$mae\n")
            check(pixels==width.toLong()*height && faceChanged>0 && waistChanged>0 && spill==0L)
        }finally {
            try{readers.forEach{it.recycle()}}
            finally{
                owned.forEach(::discard)
                check(scratch()==before && hash(src)==pin)
                log.appendText("clean31\t"+owned.size+"\t$pin\n")
            }
        }
        if(trial34) {
            ExportPressure.connect(ctx)
            val reference=linkedMapOf<String,String>()
            fun compare(name:String,m:Reshape24.Mesh,n:Int,mode:String){
                val probe=ReshapeJpeg31.Probe34(mode!="off",if(mode=="pressure")1 else Int.MAX_VALUE)
                val began=SystemClock.elapsedRealtimeNanos()
                val f=ReshapeJpeg31.stage34(ctx,original,recipe,m,n,probe){}
                try {
                    val elapsed=SystemClock.elapsedRealtimeNanos()-began
                    val rgb=probe.finish()
                    val sha=hash(f)
                    log.appendText(listOf("jpeg34",name,mode,n,sha,rgb,elapsed,probe.decodeNs,probe.copyNs,
                        probe.hashNs,probe.maxRows,probe.calls,probe.decodedRows,probe.copiedRows,probe.contextRows,
                        probe.drops,probe.oom,probe.timeline.joinToString(",")).joinToString("\t")+"\n")
                    check(sha==baseline.getValue(name)){"Z34 changed JPEG $name $mode"}
                    val key=if(name.startsWith("combined"))"combined" else name
                    check(rgb==reference.getOrPut(key){rgb}){"Z34 changed source ARGB $name $mode"}
                    check(probe.decodedRows==height && probe.copiedRows==height)
                    check(scratch()==before+f)
                }finally{discard(f)}
                check(scratch()==before && hash(src)==pin)
            }
            // Same recipe and same band size in ABBA order. Hashing runs on both paths.
            for(mode in listOf("off","on","on","off"))compare("combined96",joined,96,mode)
            compare("combined64",joined,64,"on")
            val empty=mesh(Reshape24.Edit())
            compare("neutral",empty,96,"off")
            compare("neutral",empty,96,"on")
            compare("combined96",joined,96,"pressure")
            // Abort after the first checked read. Must not catch cancellation as an allocation failure.
            val abort34=java.util.concurrent.CancellationException("abort buffered read")
            val probe=ReshapeJpeg31.Probe34(true)
            val actual=runCatching {
                discard(ReshapeJpeg31.stage34(ctx,original,recipe,joined,96,probe){
                    if(probe.calls>0)throw abort34
                })
            }.exceptionOrNull()
            check(actual===abort34 && scratch()==before && hash(src)==pin)
            log.appendText("clean34\t8\tcancelled\t$pin\n")
        }
    }
}
