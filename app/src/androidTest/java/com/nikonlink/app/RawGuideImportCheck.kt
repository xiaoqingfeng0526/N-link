package com.nikonlink.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.security.MessageDigest

/** Check the same render entry used by the gallery. No camera, media publication or UI. */
internal object RawGuideImportCheck {
    fun run(context: Context,args: Bundle,result: Bundle) {
        check(BuildConfig.DEBUG)
        val kind = args.getString("rawGuideImport")
        val file = File(context.cacheDir, "share/compare-$kind.nef")
        check(kind in setOf("content","file") && file.isFile)
        val uri = if(kind=="content") FileProvider.getUriForFile(context,context.packageName+".fileprovider",file)
            else Uri.fromFile(file)
        val io = FinishIo(context)
        val comparison = args.getString("sizeComparison")
        val recipe = if (comparison != null) {
            check(comparison in setOf("social","source","social-no-face","source-no-face"))
            val cube = File(context.filesDir,"nlink-gpu-fixtures/slay-04-film.cube")
            val cubeSha = MessageDigest.getInstance("SHA-256").digest(cube.readBytes()).joinToString(""){"%02x".format(it)}
            val algorithm=args.getString("model")?:"textured"
            val p=PortraitHost.algorithms.single{it.id==algorithm}
            val portrait=if(comparison.endsWith("-no-face")) null else
                PortraitLayer(p.id,p.revision,p.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
            val color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,portrait=portrait,
                aes=AesLook("firered_edit_v1p1",.7f,.85f),cubeSha256=cubeSha,
                adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
                develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)))
            FinishRecipe(color=color,export=ExportLayer(sizeMode=if(comparison.startsWith("social")) SizeMode.SOCIAL else SizeMode.SOURCE,jpegQuality=94))
        } else FinishRecipe(color=ColorLayer(
            aes=AesLook("firered_edit_v1p1",.52f,.7f),
            adjust=Adjust(basic=BasicAdjust(exposure=.32f,shadows=19f,highlights=-23f))),
            export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val reference = args.getString("reference")=="1"
        val auditFile=File(context.cacheDir,"p14-rgb-audit.tmp")
        val audit=args.getString("rawAudit")
        val record=audit=="record"
        var total=0L
        val bins=LongArray(256)
        val bytes=ByteArray(16384*4)
        val words=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val ref=IntArray(16384)
        val scan:((IntArray,Int,Int)->Unit)?=if(audit==null)null else { pixels,width,rows->
            check(comparison=="source"&&width==8280)
            java.io.RandomAccessFile(auditFile,if(record)"rw" else "r").use{raw->
                if(record&&total==0L)raw.setLength(0)
                raw.seek(4*total)
                var at=0
                while(at<rows*width){
                    val count=minOf(rows*width-at,ref.size)
                    words.clear()
                    if(record){
                        words.put(pixels,at,count)
                        raw.write(bytes,0,count*4)
                    }else{
                        raw.readFully(bytes,0,count*4)
                        words.get(ref,0,count)
                        for(i in 0 until count){
                            val pixel=pixels[at+i]
                            val prev=ref[i]
                            if(pixel==prev)bins[0]+=3L
                            else for(shift in 0..16 step 8)
                                bins[kotlin.math.abs((pixel ushr shift and 255)-(prev ushr shift and 255))]++
                        }
                    }
                    at+=count
                }
                total+=at
            }
        }
        val trace=ExportPerf.Trace("F",scan).apply {
            if(scan!=null)discardScanlineAttempt={total=0;bins.fill(0)}
            aesBandGpu=recipe.export.sizeMode==SizeMode.SOURCE || args.getString("sizeGpu")=="1"
            raw12SelectiveScalar=args.getString("sizeScalar")=="1"
            suppressOrdinaryRaw12=reference
            if(args.getString("legacyGuard")=="1")count("legacyGuard15",1)
            if(args.getString("serialGuide")=="1")count("serialGuide15",1)
            if(args.getString("serialRaw")=="1")count("disableEarly15",1)
            if(args.getString("early")=="1")count("enableEarly15",1)
            if(args.getString("prefix")=="1")raw18DirectPrefix=true
            if(args.getString("single")=="1")count("single14",1)
            if(args.getString("background")=="1")count("raw14Background",1)
            if(args.getString("noMemo")=="1")count("raw12PhotoMemoDisabled",1)
            if(args.getString("noScalar")=="1")count("disableScalar14",1)
            if(args.getString("fault")=="1")aesInjectGpuFailure=true
            if(args.getString("noPipeline")=="1")count("serialControl",1)
            if(args.getString("narrow")=="1")portraitNarrowBands12=true
            if(args.getString("ahead")=="1")raw12AheadPortraitNativeBytes=512L shl 20
            if(args.getString("precise")=="1"||args.getString("verifyLut")=="1")count("exactGpuLut14",1)
            if(args.getString("verifyLut")=="1")count("exactGpuLut14Verify",1)
            if(args.getString("dual")=="1"){
                aes11DualSlot=true
                aes11OwnerOverride=true
                count("raw12PhotoDual",1)
            }
            if(args.getString("packed")=="1")raw12BandsPacked=2
            if(args.getString("parallel")=="1"){raw12BandsPacked=2;count("parallelRepair14",1)}
            if(args.getString("stats")=="1")raw12NativeGuideStats=true
        }
        if(args.getString("warm")=="1"){
            val first=SystemClock.elapsedRealtime()
            val firstOut=ExportPerf.record(ExportPerf.Trace("F").apply{aesBandGpu=true}){
                io.renderJpeg(uri,file.name,recipe,null,{error(it)},{})
            }
            result.putLong("firstMs",SystemClock.elapsedRealtime()-first)
            try{
                val h=MessageDigest.getInstance("SHA-256")
                firstOut.inputStream().use { input ->
                    val buf=ByteArray(65536)
                    while(true){val n=input.read(buf);if(n<0)break;h.update(buf,0,n)}
                }
                result.putString("firstSha",h.digest().joinToString(""){"%02x".format(it)})
            }finally{firstOut.delete()}
        }
        val start=SystemClock.elapsedRealtime()
        val output=if(args.getString("direct")=="1"){
            io.renderJpeg(uri,file.name,recipe,null,{error(it)},{})
        }else ExportPerf.record(trace) {
            io.renderJpeg(uri,file.name,recipe,null,{
                if(it=="portrait skipped: no reliable face")result.putString("portraitWarning",it) else error(it)
            },{})
        }
        try {
            result.putLong("elapsedMs", SystemClock.elapsedRealtime()-start)
            if(scan!=null){
                check(total==8280L*5520&&auditFile.length()==total*4)
                result.putLong("pixelsAudited",total)
                if(!record){
                    check(bins.sum()==total*3)
                    result.putString("diffBins",bins.take(bins.indexOfLast{it!=0L}+1).joinToString(","))
                    if(audit=="last")check(auditFile.delete())
                }
            }
            if(comparison!=null){
                result.putString("profile",trace.describe())
                result.putString("recipe",FinishJson.fingerprintSha256(recipe))
                result.putLong("encodedBytes",output.length())
            }
            val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(output.absolutePath,info)
            result.putString("size","${info.outWidth}x${info.outHeight}")
            val hash=MessageDigest.getInstance("SHA-256")
            output.inputStream().use { input ->
                val buf=ByteArray(65536)
                while(true){ val n=input.read(buf); if(n<0)break;hash.update(buf,0,n) }
            }
            if(args.getString("saveProbe")=="1"){
                val copy=File(context.cacheDir,"share/test-render.jpg")
                output.copyTo(copy,overwrite=true)
            }
            result.putString("jpegSha",hash.digest().joinToString(""){"%02x".format(it)})
            for(key in listOf("raw12ProductDefaultAdmitted","raw12FileSource","raw12ContentSource",
                "rawJobSnapshotCopies","aesReadyGpuPixels","rawGuideSelectiveGpuPixels",
                "aesFinalSpoolPixels","aesExactWholeRetryBeforePublish"))
                result.putLong(key,trace.value(key))
            if(comparison==null)check(trace.value("raw12ProductDefaultAdmitted")==if(reference)0L else 1L)
        } finally { output.delete() }
    }
}
