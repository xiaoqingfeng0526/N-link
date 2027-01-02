package com.nikonlink.app.camera.gallery.studio.finish

import org.nlink.portrait.NativePhoto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import android.graphics.Canvas
import com.nikonlink.app.camera.gallery.studio.AndroidFrameSink
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.camera.gallery.studio.FrameLayer
import com.nikonlink.app.camera.gallery.studio.FramePlan
import com.nikonlink.app.camera.gallery.studio.PhotoComposer
import com.nikonlink.app.camera.gallery.studio.RectI
import android.util.Log
import androidx.annotation.Keep
import com.nikonlink.app.camera.gallery.PhotoOrientation
import java.io.Closeable
import java.io.File
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Keep
internal object ScanlineJpeg {
    val available by lazy { runCatching { System.loadLibrary("nlinkjpeg") }.isSuccess }
    private external fun nativeOpen(path:String,w:Int,h:Int,quality:Int,tagNormalizedSrgb:Boolean):Long
    private external fun nativeWrite(ptr:Long,band:IntArray,rows:Int)
    private external fun nativeFinish(ptr:Long)
    private external fun nativeClose(ptr:Long)
    fun open(output:File,w:Int,h:Int,q:Int,tagNormalizedSrgb:Boolean=ScanlineSrgb11.active()): Encoder {
        check(available) { "设备未安装流式 JPEG 编码器" }
        return Encoder(nativeOpen(output.absolutePath,w,h,q,tagNormalizedSrgb))
    }
    class Encoder(private var handle:Long): ExportBandSink {
        override fun write(pixels:IntArray,rows:Int) { check(handle!=0L); nativeWrite(handle,pixels,rows) }
        override fun finish() { check(handle!=0L); nativeFinish(handle) }
        override fun close() { if(handle!=0L) { val p=handle; handle=0L; nativeClose(p) } }
    }
}

/** Output-space bands. EXIF rotates each source rectangle, never the full raster. */
internal object JpegStreaming {
    private const val BAND=96
    // Test a single graphics owner without forcing the next image's analysis,
    // model preparation and prior MediaStore publication to wait on this stage.
    private val render16=java.util.concurrent.locks.ReentrantLock(true)
    internal fun <T> staged16(perf:ExportPerf.Trace?,checkpoint:()->Unit,releaseHardware:()->Unit,render:()->T):T {
        if(perf==null||perf.value("stagedJpeg16")!=1L)return render()
        val started=System.nanoTime()
        while(!render16.tryLock(25,java.util.concurrent.TimeUnit.MILLISECONDS))checkpoint()
        try {
            perf.time("stagedJpeg16Wait",System.nanoTime()-started)
            checkpoint()
            // The outer Prepared scope includes EXIF. Unlocking before releasing its
            // Aes lease can force the next image's first band (and whole ticket) to CPU.
            // use() preserves the primary failure if owner cleanup also fails.
            return Closeable {
                val start=System.nanoTime()
                try { releaseHardware() }
                finally { perf.time("stagedJpeg16Release",System.nanoTime()-start) }
            }.use { render() }
        }finally { render16.unlock() }
    }

    // Legacy whole-bitmap color shares the same Aes hardware as the strip renderer.
    // Keep decode, portrait binding/render, JPEG encode and EXIF outside the gate.
    internal fun <T:Any> stagedBitmap17(perf:ExportPerf.Trace?,checkpoint:()->Unit,
        releaseHardware:()->Unit,discard:(T)->Unit,render:()->T):T {
        if(perf==null||perf.value("stagedJpeg16")!=1L)return render()
        perf.count("stagedBitmap17",1)
        var output:T?=null
        try {
            return staged16(perf,checkpoint,releaseHardware){render().also{output=it}}
        }catch(t:Throwable){
            // A failed owner close can occur after render returned an owned bitmap.
            output?.let{ value -> try{discard(value)}catch(cleanup:Throwable){t.addSuppressed(cleanup)} }
            throw t
        }
    }
    // JPEG region color conversion may extend chroma only inside the decoded
    // rectangle. In particular a rotated 4:2:0 source otherwise reveals the
    // straight boundary of each cached piece. Decode with context, then crop.
    private const val JPEG_COLOR_CONTEXT=32
    data class Size(val width:Int,val height:Int)
    internal fun ordinaryLocal279(name:String,r:FinishRecipe):Boolean =
        (name.endsWith(".jpg",true)||name.endsWith(".jpeg",true)) && ordinaryLocalRecipe(r)
    internal fun ordinaryLocalRecipe(r:FinishRecipe):Boolean =
        r.export.sizeMode==SizeMode.SOURCE && !r.export.ultraHdr && r.export.format==StillFormat129.JPEG &&
        r.color.portrait==null && r.color.reshape==null && !BaseColorRuntime.needs(r.color) &&
        r.photoLocal.masks.any{it.affectsPixels && it.spatial} && spatialLocalCandidate(r,"F-local-gpu")
    private fun spatialLocalCandidate(recipe:FinishRecipe,variant:String?=ExportPerf.current()?.variant):Boolean {
        if(variant !in setOf("F-local","F-local-nomemo","F-local-gpu","F-local-gpu-fail")||!SpatialNative.available||!recipe.color.detail.neutral||
            recipe.color.finishing.optical||adaptiveTone(recipe))return false
        val m=recipe.photoLocal.masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
        return m.any{it.spatial}&&m.none{it.clarity!=0f||it.dehaze!=0f||it.denoise!=0f||
            it.kind==LocalMaskKind.LUMINANCE}
    }
    private fun reservedHalo(w:Int,h:Int,recipe:FinishRecipe,variant:String?):Int =
        recipe.color.detail.margin(min(w,h),1f)+if(spatialLocalCandidate(recipe,variant))
            recipe.photoLocal.masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
                .sumOf{it.detail().margin(min(w,h),1f)} else 0
    fun unsupported(recipe:FinishRecipe,variant:String?=ExportPerf.current()?.variant):String? = when {
        recipe.layout.formatId !in setOf("NONE","CLEAN_CANVAS","WHITE_BORDER","CLASSIC_PRINT","PARAM_BAR") ||
            recipe.layout.ratio!=OutputRatio.ORIGINAL || recipe.layout.rounded ||
            recipe.layout.privateParams.isNotEmpty() ||
            recipe.marks.copy(exifPlate=false)!=MarksLayer() -> "当前版式的变形、圆角或标注需要完整合成画布"
        !recipe.photoCrop.perspective.isIdentity -> "透视矫正需要跨带反向采样，当前不支持原尺寸流式导出"
        recipe.photoCrop.turns!=0 || abs(recipe.photoCrop.straighten)>.001f -> "裁剪中的旋转或拉直仍需要完整几何画布"
        !recipe.photoLocal.optics.neutral -> "镜头光学校正当前需要完整变换画布"
        recipe.photoLocal.repairs.any { it.opacity>0f } -> "克隆或修复会跨条带采样"
        recipe.photoLocal.masks.any { it.affectsPixels&&it.dehaze>0f } -> "局部去朦胧需要整图大气统计，原尺寸分带暂不支持"
        recipe.photoLocal.masks.any { it.affectsPixels&&it.spatial } && !spatialLocalCandidate(recipe,variant) -> "局部纹理、降噪和其他细节滤波尚不能跨带"
        recipe.color.detail.dehaze>0f -> "去朦胧需要保持原算法的全图大气统计"
        else -> null
    }
    internal fun pipelined(variant:String?) = variant=="E"||variant=="E-fail"||variant=="F"||variant=="F-fail"||variant=="F-fft"||variant=="F-pair"||variant=="F-coal"||variant=="F-resume"||variant=="F-resume-fail"||variant=="F-lut"||variant in setOf("F-mip2","F-mip4","F-local","F-local-nomemo","F-local-gpu","F-local-gpu-fail")
    private fun colorGraph(variant:String?):Boolean = variant=="D"||variant=="D-fail"||pipelined(variant)
    private fun adaptiveTone(recipe:FinishRecipe):Boolean =
        recipe.color.adjust.basic.let { it.shadows!=0f||it.highlights!=0f }

    /** Exact JPEG colour path qualified separately; no optical, HDR, crop, portrait,
     * model or spatial-layer claim. Keeps existing guards for all other graphs. */
    internal fun wholeJpegGuide(w:Int,h:Int,recipe:FinishRecipe,orientation:Int):Boolean =
        orientation in 0..1&&!ExportRaster.beyondJpeg(w,h)&&adaptiveTone(recipe)&&
            recipe.color.source in setOf(ColorSource.NONE,ColorSource.CUBE)&&
            recipe.color.adjust.copy(basic=BasicAdjust()).isLegacyNeutral&&
            !BaseColorRuntime.needs(recipe.color)&&recipe.color.portrait?.active!=true&&
            (GlobalJpeg56.active(recipe)||recipe.color.detail.neutral&&recipe.color.develop.neutral&&
                recipe.color.finishing.neutral&&recipe.photoLocal.neutral)&&recipe.photoCrop.isIdentity&&recipe.layout==LayoutLayer()&&
            recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
    // Region request plus its upright copy can both include the 32-row chroma halo.
    private fun jpegGuideDecoderContext(w:Int,h:Int):Long =
        w.toLong()*min(h,2*JPEG_COLOR_CONTEXT)*8L

    private fun tileWidth(hWithHalo:Int,pad:Int,variant:String?,tileArea:Int):Int =
        if(variant=="A")512 else (tileArea / hWithHalo.coerceAtLeast(1) - 2*pad).coerceIn(192,2048)
    internal data class Budget(val rows:Int,val columns:Int,val peakBytes:Long,val rolling:Boolean)
    fun required(w:Int,h:Int,recipe:FinishRecipe,rows:Int=BAND):Long =
        estimate(w,h,recipe,rows,null).peakBytes
    private fun estimate(w:Int,h:Int,recipe:FinishRecipe,rows:Int,variant:String?,tileArea:Int=900_000,
                         exactGuidedRolling:Boolean=false):Budget {
        val detail=recipe.color.detail
        val pad=reservedHalo(w,h,recipe,variant)
        val bounded=spatialLocalCandidate(recipe,variant)
        val hh=min(h,rows+2*pad)
        val rolling=pad>0 && (exactGuidedRolling || variant!="A" && !adaptiveTone(recipe))
        val band=w.toLong()*min(h,rows)
        val fullHalo=w.toLong()*hh
        val pooled=w.toLong()*min(h,hh+if(rolling)2*rows else 0)
        val columns=tileWidth(hh,pad,variant,tileArea)
        val detailTile=min(w,columns+2*pad).toLong()*hh
        // Retained source/color ARGB pairs use 8 B/px. Only the current color chunk
        // allocates LUT ints/temporary ARGB. JNI has one horizontal tile's matrices,
        // not a full-width color band; count the actual phase peak.
        val decodeContext=if(rolling)min(h,rows+2*JPEG_COLOR_CONTEXT).toLong()*w*8 else 0L
        val colorPeak=if(rolling)pooled*8+maxOf(band*24,decodeContext+band*4) else fullHalo*24
        val nativePerPixel=when {
            detail.denoise>0f||detail.colorNoise>0f -> 76L
            variant=="C"||variant=="C-fail"||colorGraph(variant) -> 72L
            else -> 56L
        }
        val nativePeak=if(detail.neutral)0L else pooled*8+detailTile*nativePerPixel+band*12
        val localPeak=if(bounded)pooled*8+fullHalo*20+band*8+(if(variant=="F-local-nomemo")0L else 12L shl 20)+
            56L*min(w,448+2*pad)*min(h,72+2*pad) else 0L
        val finishPeak=pooled*8+band*(if(framed(recipe))38 else 28)
        val optics=if(recipe.color.finishing.optical)10L shl 20 else 0L
        return Budget(rows,columns,(24L shl 20)+maxOf(colorPeak,nativePeak,finishPeak,localPeak)+optics,rolling)
    }
    /** The qualified guided RAW read has absolute rows, no geometry/effect halo, and a global guide
     * built in scanline order; changing strip boundaries does not change that operator. Other
     * guided paths keep their original window contract until separately qualified. */
    internal fun canResizeGuidedRaw(recipe:FinishRecipe):Boolean =
        BasicTone.needsGuide(recipe.color.adjust.basic)&&recipe.color.aes?.active==true&&
            recipe.color.rawDevelop==RawDevelopMode.LINEAR&&recipe.color.detail.neutral&&
            recipe.color.finishing.neutral&&recipe.color.portrait?.nativeTexture!=true&&
            recipe.photoLocal.neutral&&recipe.photoCrop.isIdentity&&
            recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
    internal fun planned(w:Int,h:Int,recipe:FinishRecipe,heap:Long,preferredRows:Int=BAND,
                         variant:String?=null,exactRows:Boolean=false,
                         canResizeGuided:Boolean=false,perRowBytes:Long=0L,
                         exactGuidedRolling:Boolean=false):Budget? {
        if(spatialLocalCandidate(recipe,variant)&&reservedHalo(w,h,recipe,variant)>168)return null
        val requested=preferredRows.coerceIn(8,128)
        require(perRowBytes>=0)
        val rows=when {
            exactRows -> listOf(requested)
            adaptiveTone(recipe)&&canResizeGuided&&canResizeGuidedRaw(recipe) ->
                // After a ten-shot batch, 78,968,240 B remained in v2 for the next Z8,
                // versus 79,142,016 B required at 24 rows. The same no-halo algorithm
                // keeps absolute coordinates at smaller bands. Explicit fixed rows stay fixed.
                listOf(requested,48,24,16,12,8).distinct().filter{it<=requested}
            adaptiveTone(recipe) -> listOf(requested)
            else -> listOf(requested,96,80,64,48,32,24,16,8).distinct().filter{it<=requested}
        }
        val order=if(variant=="A"||recipe.color.detail.neutral)listOf(900_000)
            else listOf(900_000,790_000,670_000,550_000,420_000)
        return order.asSequence().flatMap{area->rows.asSequence().map{estimate(w,h,recipe,it,variant,area,exactGuidedRolling)}}
            .firstOrNull{(it.peakBytes+it.rows*perRowBytes)<=heap}
    }
    private fun plan(w:Int,h:Int,recipe:FinishRecipe,photo:FinishPhoto?=null):FramePlan =
        FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),w,h,
            photo?.text(recipe.layout.infoLevel) ?: com.nikonlink.app.camera.gallery.studio.PhotoText())
    private fun framed(recipe:FinishRecipe) =
        recipe.layout.formatId !in setOf("NONE","CLEAN_CANVAS") || recipe.marks.exifPlate
    fun restriction(w:Int,h:Int,recipe:FinishRecipe,variant:String?=ExportPerf.current()?.variant):String? = unsupported(recipe,variant) ?: run {
        if(!framed(recipe)) null else {
            val b=recipe.photoCrop.bounds(w,h);val p=plan(b.width,b.height,recipe)
            if(!ExportRaster.output(p.width,p.height)) "版式画布超出安全编码尺寸" else null
        }
    }
    // A short native portrait still needs the source reader. A bitmap fallback
    // cannot reconstruct 832-pixel analysis tiles from a scaled social image.
    internal fun needsStrips52(w:Int,h:Int,r:FinishRecipe):Boolean = max(w,h)>2560 ||
        (min(w,h)>=64 && r.color.portrait?.let{it.active && it.nativeTexture}==true &&
            r.color.skinGuard?.active==true && r.export.sizeMode==SizeMode.SOURCE && !r.export.ultraHdr)

    fun eligible(w:Int,h:Int,recipe:FinishRecipe,heap:Long,orientation:Int=1,variant:String?=ExportPerf.current()?.variant):Boolean =
        w>0&&h>0&&needsStrips52(w,h,recipe)&&ExportRaster.source(w,h)&&extendedIssue(w,h,recipe,false,variant)==null&&
            recipe.export.sizeMode==SizeMode.SOURCE&&
            restriction(w,h,recipe,variant)==null&&planned(w,h,recipe,heap-
                (if(wholeJpegGuide(w,h,recipe,orientation))GuidedBandTone.WORKING_BYTES+jpegGuideDecoderContext(w,h) else 0L),variant=variant)!=null&&ScanlineJpeg.available&&
            (recipe.color.detail.neutral||SpatialNative.available)

    internal fun extendedIssue(w:Int,h:Int,recipe:FinishRecipe,raw:Boolean,variant:String?=ExportPerf.current()?.variant):String?=when{
        !ExportRaster.source(w,h)->"输入像素数或单边尺寸超出分带能力"
        raw&&ExportRaster.beyondRaw(w,h)->"此格式的原尺寸 RAW 显影内存路径尚未验证"
        // The local stream operates in bounded windows, not a full bitmap. Use
        // the existing 65 MP/12k spatial envelope plus baseline/byte/heap checks.
        // The 8256 edge was only the legacy JPEG region guard. RAW uses the fully
        // validated LibRaw P6 and separately bounded RAW/spatial native admission.
        !raw&&ExportRaster.beyondJpeg(w,h)&&(!recipe.color.detail.neutral||
            (spatialLocalCandidate(recipe,variant)&&ExportRaster.beyondRaw(w,h))||
            recipe.color.portrait?.nativeTexture==true||recipe.color.finishing.optical)->
            "当前超大图组合包含尚未验证的空间效果；不会降尺寸或自动关闭效果"
        else->null
    }

    /** Exact pixel placement without per-pixel division/modulo of a flattened output index. */
    internal fun cropBand(pixels:IntArray,w:Int,n:Int,left:Int,width:Int,flipX:Boolean,flipY:Boolean):IntArray {
        require(w>0&&n>0&&width>0&&left>=0&&width<=w-left&&pixels.size==w*n)
        if(left==0&&width==w&&!flipX&&!flipY)return pixels
        val out=IntArray(width*n)
        var input=left+(if(flipY)n-1 else 0)*w
        var output=0
        val stride=if(flipY)-w else w
        for(row in 0 until n){
            if(!flipX)System.arraycopy(pixels,input,out,output,width)
            else {
                var src=input+width-1
                var dest=output
                val end=output+width
                while(dest<end)out[dest++]=pixels[src--]
            }
            input+=stride
            output+=width
        }
        return out
    }

    /** Bounds of a complete upright row range in original JPEG coordinates. */
    internal fun sourceRows(w:Int,h:Int,start:Int,end:Int,orientation:Int):IntArray = when(orientation){
        3,4 -> intArrayOf(0,h-end,w,h-start)
        5,6 -> intArrayOf(start,0,end,h)
        7,8 -> intArrayOf(w-end,0,w-start,h)
        else -> intArrayOf(0,start,w,end)
    }

    internal fun decodeUprightBand(decoder:BitmapRegionDecoder,options:BitmapFactory.Options,
        orientation:Int,top:Int,bottom:Int,cached:Boolean,perf:ExportPerf.Trace?=null):Bitmap {
        val rawW=decoder.width;val rawH=decoder.height
        val w=if(orientation in 5..8)rawH else rawW
        val h=if(orientation in 5..8)rawW else rawH
        require(top in 0 until h&&bottom in (top+1)..h)
        val colorContext=if(cached)JPEG_COLOR_CONTEXT else 0
        val outerTop=max(0,top-colorContext);val outerBottom=min(h,bottom+colorContext)
        val rect=sourceRows(rawW,rawH,outerTop,outerBottom,orientation)
        perf?.count("decodedPixels",w.toLong()*(outerBottom-outerTop))
        val source=checkNotNull(ExportPerf.measure(perf,"decodeRegion") {
            decoder.decodeRegion(Rect(rect[0],rect[1],rect[2],rect[3]),options)
        }) {"JPEG 分条解码失败"}
        var up:Bitmap?=null
        var crop:Bitmap?=null
        try {
            up=ExportPerf.measure(perf,"orientation") { PhotoOrientation.apply(source,orientation) }
            check(up.width==w && up.height==outerBottom-outerTop){"JPEG 分条转向后的尺寸不符"}
            val result=if(top==outerTop&&bottom==outerBottom)up
                else Bitmap.createBitmap(up,0,top-outerTop,w,bottom-top)
            crop=result
            return result
        } finally {
            listOfNotNull(source,up).distinct().forEach { if(it!==crop)it.recycle() }
        }
    }

    internal data class OriginalMaskRoute14(val sourceExif:Int,val turns:Int,val orderedMasks:List<LocalMask>,
        val preMaskColor:ColorLayer=ColorLayer(),val pointMemo24:Boolean=false)

    @Suppress("DEPRECATION")
    // The source and output planners use the same height; no new state in writeSource.
    private fun trialRows69(file:File,perf:ExportPerf.Trace?,rows:Int):Int {
        if(rows!=BAND || perf==null || perf.bandRows!=null || perf.variant!="F" ||
           !com.nikonlink.app.BuildConfig.DEBUG || !com.nikonlink.app.BuildConfig.NLINK_HTP14 ||
           perf.value("jpegPersisted56")!=1L || perf.value("pair50Prepare")!=1L ||
           perf.value("pair49Depth")!=2L || perf.value("jpegLookSpool17")!=1L ||
           file.parentFile?.let{ File(it,"packet69-112").isFile }!=true) return rows
        return 112
    }
    fun write(file:File,open:()->InputStream,recipe:FinishRecipe,orientation:Int,
        checkpoint:()->Unit,bandRows:Int=BAND,force:Boolean=false,photo:FinishPhoto?=null,assets:File?=null,
        portrait:((Int,Int)->PortraitHost.Session?)?=null,
        nativePortrait:((NativePhoto.Source)->OriginalPortrait.Band)?=null,
        compressedBytes:(()->Long)?=null,originalMaskRoute14:OriginalMaskRoute14?=null):Size? {
        if(recipe.export.sizeMode!=SizeMode.SOURCE || unsupported(recipe)!=null || !ScanlineJpeg.available)return null
        val perf=ExportPerf.current()
        val wantWindow15=com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
            perf?.value("serialJpeg15")!=1L && originalMaskRoute14==null &&
            !recipe.photoCrop.flipY && !framed(recipe) && !adaptiveTone(recipe) &&
            recipe.color.detail.neutral && !recipe.color.finishing.optical && recipe.photoLocal.neutral
        var safeAxis15=false
        val header=open().use { input ->
            if(!wantWindow15) ExportRaster.jpegHeader(input) else {
                // Peek only at the SOF sampling factors, then reuse the same open stream.
                val rewind=java.io.BufferedInputStream(input)
                rewind.mark(WindowPlan15.HEADER_LIMIT+1)
                safeAxis15=WindowPlan15.safeAxis(rewind,orientation)
                rewind.reset()
                ExportRaster.jpegHeader(rewind)
            }
        }?:return null
        if(wantWindow15&&!safeAxis15)perf?.count("jpeg15SerialChroma",1)
        val preW=if(orientation in 5..8)header.height else header.width
        val preH=if(orientation in 5..8)header.width else header.height
        if(extendedIssue(preW,preH,recipe,false)!=null)return null
        // writeSource declines these dimensions unconditionally. Avoid waiting
        // for a strip lease before the fallback can even decode its input.
        if(!needsStrips52(preW,preH,recipe)&&perf?.value("stagedJpeg16")==1L)return null
        val compressedReserve=if(ExportRaster.beyondJpeg(preW,preH)){
            // RegionDecoder(InputStream) may retain the encoded file. Do not instantiate
            // it for giant progressive/unknown-size sources or leave those bytes unbooked.
            if(!header.baseline)return null
            val known=compressedBytes?.invoke()?:-1L
            if(known !in 1..(128L shl 20))return null
            known
        }else 0L
        val startTime=android.os.SystemClock.elapsedRealtime()
        // Verify and parse once before starting decode/export. Keep the table bound to this ticket.
        val preMaskColor21=originalMaskRoute14?.let { route ->
            ExportPerf.measure(perf,"manualTurn21PointColorPrepare"){OriginalSdrPointColor21.prepare(route.preMaskColor,memoize=route.pointMemo24)}
        }
        return open().use{ stream ->
            val decoder=ExportPerf.measure(perf,"decoderOpen") { BitmapRegionDecoder.newInstance(stream,false) } ?: return null
            try {
                val rawW=decoder.width; val rawH=decoder.height
                val w=if(orientation in 5..8)rawH else rawW
                val h=if(orientation in 5..8)rawW else rawH
                if(header.width!=rawW||header.height!=rawH)return null
                if(compressedReserve>0)perf?.count("r09CompressedInputBudgetBytes",compressedReserve)
                val opts=BitmapFactory.Options().apply {
                    inPreferredConfig=Bitmap.Config.ARGB_8888
                    inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
                }
                val pairExtra=16L*w*bandRows.coerceIn(8,128)
                val isPair=perf?.variant=="F-pair"&&!recipe.photoCrop.flipY&&recipe.color.detail.margin(min(w,h),1f)>0&&
                    planned(w,h,recipe,RenderMemory.remainingHeap()-pairExtra,bandRows,perf.variant,exactRows=perf.bandRows!=null)!=null
                val jpegGuide=wholeJpegGuide(w,h,recipe,orientation)
                if (jpegGuide && !isPair && originalMaskRoute14==null && needsStrips52(w,h,recipe))
                    GlobalJpeg56.schedule(perf,recipe)
                // Separate diagnostic controls only after the normal strip, version and guide tests.
                if (com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    perf!=null && perf.value("jpegPersisted56")==1L && perf.value("pair50Prepare")==1L){
                    file.parentFile?.let { dir ->
                        if(File(dir,"packed67").isFile)perf.maximum("guidePacked66",1L)
                        if(perf.value("guidePacked66")==1L && File(dir,"early-guide44").isFile)perf.maximum("earlyGuide44",1L)
                        if(File(dir,"guide66-async").isFile)perf.maximum("guideSchedule51",2L)
                        if(File(dir,"repair66-pair").isFile)perf.maximum("repair54Request",1L)
                        if(File(dir,"cpu66-four").isFile)perf.maximum("cpu66Four",1L)
                        if(File(dir,"spool75-ahead").isFile)perf.maximum("spool75Request",1L)
                        if(File(dir,"pair79-column").isFile)perf.maximum("pair79Column",1L)
                        if(File(dir,"audit66-rgba").isFile)perf.maximum("audit66",1L)
                    }
                }
                val guideDecodeReserve=if(jpegGuide)jpegGuideDecoderContext(w,h)else 0L
                // Original tile, tone arrays, edited tile, turned tile and cropped output
                // are bounded to one strip. Budget conservatively before beginning.
                val manualMaskReserve14=if(originalMaskRoute14!=null)w.toLong()*min(h,128+64)*32+(1L shl 20)+(preMaskColor21?.retainedBytes?:0L) else 0L
                val masked14=originalMaskRoute14?.let { route ->
                    check(orientation==ExactExifQuarterTurn14.compose(route.sourceExif,route.turns)&&
                        recipe.photoCrop.isIdentity&&recipe.photoLocal.neutral&&recipe.color==ColorLayer()&&header.baseline)
                    perf?.maximum("manualMask14ExtraReservation",manualMaskReserve14)
                    OriginalUprightMaskJpeg14(decoder,opts,route.sourceExif,route.turns,route.orderedMasks,checkpoint,perf,preMaskColor21)
                }
                if(jpegGuide)perf?.count("jpegGlobalGuideChromaContextBytes",guideDecodeReserve)
        var window15:JpegWindow15?=null
                var ready:Bitmap?=null
                var from=-1
                var until=-1
                fun supply(top:Int,bottom:Int,cached:Boolean):Bitmap {
                    if(masked14!=null)return masked14.read(top,bottom)
                    if(jpegGuide && window15!=null) {
                        // Keep a real 32px chroma context around every 4:2:0 crop.
                        // The decoder window never owns the returned sub-bitmap.
                        val start=max(0,top-JPEG_COLOR_CONTEXT)
                        val end=min(h,bottom+JPEG_COLOR_CONTEXT)
                        window15?.read(start,end)?.let { outer ->
                            var part:Bitmap?=null
                            try {
                                part=Bitmap.createBitmap(outer,0,top-start,w,bottom-top)
                                return part
                            }finally{if(part!==outer)outer.recycle()}
                        }
                    } else if(!cached)window15?.read(top,bottom)?.let{return it}
                    if(isPair&&cached&&ready!=null&&from==top&&until==bottom){
                        perf?.count("decodePairReused",1)
                        return checkNotNull(ready).also{ready=null}
                    }
                    ready?.recycle();ready=null
                    val last=min(h,bottom+(bottom-top))
                    if(!isPair||!cached||last==bottom)
                        return decodeUprightBand(decoder,opts,orientation,top,bottom,cached||jpegGuide,perf)
                    // Only the outermost 32-pixel context is shared. The internal boundary
                    // remains surrounded by real source pixels even at EXIF6/8 MCU edges.
                    checkpoint()
                    val joint=decodeUprightBand(decoder,opts,orientation,top,last,true,perf)
                    var head:Bitmap?=null
                    try {
                        head=Bitmap.createBitmap(joint,0,0,w,bottom-top)
                        ready=Bitmap.createBitmap(joint,0,bottom-top,w,last-bottom)
                        from=bottom;until=last
                        perf?.count("decodePairCalls",1)
                        return head
                    }catch(t:Throwable){head?.recycle();throw t}
                    finally {joint.recycle()}
                }
                val style=recipe.color.portrait?.takeIf{it.active}
                val faceExtra=if(style!=null)w.toLong()*bandRows*14+(14L shl 20) else 0L
                val plannedFace=style!=null&&ExportRaster.source(w,h)&&needsStrips52(w,h,recipe)&&
                    planned(w,h,recipe,RenderMemory.remainingHeap()-faceExtra,bandRows,perf?.variant)!=null
                val session=if(plannedFace&&nativePortrait==null)requireNotNull(portrait?.invoke(w,h))else null
                val native=if(!plannedFace||nativePortrait==null)null else {
                    val pixels=object:NativePhoto.Source{
                        override fun width()=rawW
                        override fun height()=rawH
                        override fun read(r:android.graphics.Rect):Bitmap {
                            checkpoint()
                            return requireNotNull(decoder.decodeRegion(r,opts))
                        }
                    }
                    nativePortrait(NativePhoto.Upright(pixels,orientation))
                }
                fun posed(top:Int,bottom:Int,cached:Boolean):Bitmap {
                    val b=supply(top,bottom,cached)
                    if(session==null&&native==null)return b
                    try {
                        val out=if(native!=null)native.render(b,top,requireNotNull(style).strength,checkpoint)
                        else requireNotNull(session).render(b,com.nikonlink.portrait.api.RectPx(0,top,w,bottom-top),requireNotNull(style),checkpoint)
                        if(out!==b)b.recycle()
                        return out
                    }catch(e:Throwable){b.recycle();throw e}
                }
                try {
                    if(style!=null&&session==null&&native==null)return null
            val extra15=compressedReserve+guideDecodeReserve+manualMaskReserve14+(if(isPair)pairExtra else 0L)+faceExtra+(native?.workingBytes?:0L)
            // Decide once. The same band height feeds the window and output plans.
            val rows76=if(bandRows==BAND && jpegGuide && !isPair && masked14==null &&
                native==null && session==null && perf!=null && trialRows69(file,perf,bandRows)==112)
                JpegPacket76.select(file,perf,bandRows,w,h,orientation,recipe,extra15) else bandRows
            val plan15=if((safeAxis15||jpegGuide&&GlobalJpeg56.active(recipe))&&!isPair&&ExportPressure.residentAllowed()){
                // Fund only from slack beyond the ordinary band. Budget for even
                // the 128-row EXIF 6/8 path without squeezing the selected strip.
                val preferred=if(orientation in 5..8&&ExportRaster.beyondJpeg(w,h)&&
                    perf?.bandRows==null&&bandRows==BAND)128 else rows76.coerceIn(8,128)
                val extraForGuide=if(jpegGuide)GuidedBandTone.WORKING_BYTES else 0L
                val spare=RenderMemory.remainingHeap()-extra15-extraForGuide-estimate(w,h,recipe,preferred,perf?.variant,
                    exactGuidedRolling=jpegGuide&&GlobalJpeg56.active(recipe)).peakBytes
                WindowPlan15.plan(w,h,preferred,spare)
            }else null
            if(plan15!=null){
                perf?.maximum("jpeg15Reservation",plan15.reserve)
                window15=JpegWindow15(decoder,opts,orientation,plan15,checkpoint,perf)
            }
            // Only a retained, ticket-local sparse field (or a verified no-face
            // session) may move to a reader. Never move model execution or GL.
            val readAhead18=perf!=null && perf.value("stagedJpeg16")==1L &&
                com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                file.parentFile?.let { File(it,"staged-source18").isFile }==true &&
                !jpegGuide && !isPair && masked14==null && native==null &&
                (style==null || session?.canReadSparseAhead15()==true ||
                    (session?.outcome==com.nikonlink.portrait.api.Outcome.NO_FACE &&
                        perf.value("portraitTicketNoFaceReused")>0L))
            staged16(perf,checkpoint,{ BaseColorRuntime.current(recipe.color)?.releaseStagedHardware16() }) {
                writeSource(file,w,h,recipe,checkpoint,rows76,force,photo,assets,orientation,startTime,
                    extraWorking=extra15+(plan15?.reserve?:0L),
                    serialOriginalMask14=masked14!=null,stagedReader18=readAhead18,
                    liveJpeg17=jpegGuide&&!isPair&&masked14==null&&native==null&&session==null,
                    guideDecode46=if(plan15!=null && jpegGuide && orientation in 0..1 &&
                        perf?.value("guideWindow46")==1L) { start,end ->
                        decoder.decodeRegion(Rect(0,start,w,end),opts)
                    } else null,read=::posed)
            }.also { completed ->
                            if(completed!=null)preMaskColor21?.let { point ->
                                point.memoCounts()?.let { v ->
                                    perf?.count("manualMemo24Visits",v[0]);perf?.count("manualMemo24Misses",v[1])
                                    perf?.count("manualMemo24Nonopaque",v[2]);perf?.maximum("manualMemo24ReservedBytes",point.memoReservedBytes)
                                }
                            }
                        }
        }finally{try{native?.close();session?.close()}finally{window15?.close();ready?.recycle()}}
            }finally{decoder.recycle()}
        }
    }

    internal fun sourceCost18(w:Int,h:Int,rows:Int,room:Long,gate:ExportPressure.Gate):Long? {
        if(h<=rows || gate.decodeAhead || gate.waitingSlots!=1)return null
        // 20 B/pixel includes current source, narrowed output and RGB arrays.
        // JpegWindow15's separate read window was deducted before computing room.
        return RawGuideAhead15.cost(w,rows,room)
    }

    // Budget the optional exact HSL memo only after the original band plan is fixed.
    // Its direct map belongs to this one develop function and ticket. Never shrink
    // bands to admit it and never change the existing guided/JPEG reservation.
    internal fun rawMixer225(rawFull:Boolean,guided:Boolean,disabled:Boolean,
                            settings:DevelopColor,spare:Long):Long {
        val bytes=LumenColor.EXACT_MIXER_BYTES + 64L // includes LongArray header/alignment
        return if(rawFull && !guided && !disabled && spare>=bytes &&
            settings.mixer.any { it!=DevelopHsl() }) bytes else 0L
    }

    /** Same global coordinates, filters, layout, and JPEG sink for original JPEG and sensor bands. */
    internal fun writeSource(file:File,w:Int,h:Int,recipe:FinishRecipe,checkpoint:()->Unit,
        bandRows:Int,force:Boolean,photo:FinishPhoto?,assets:File?,orientation:Int,startTime:Long,
        rawFull:Boolean=false,extraWorking:Long=0,rawBandExtra:Long=0L,serialOriginalMask14:Boolean=false,
        nativeBand18:((Int,Int)->Raw12PrefixBand18?)?=null,guideReadAhead15:Boolean=false,
        liveJpeg17:Boolean=false,stagedReader18:Boolean=false,
        guideDecode46:((Int,Int)->Bitmap?)?=null,
        pngMetadata:((Int,Int)->ByteArray)?=null,
        trial145:RawSpool145?=null,
        read:(Int,Int,Boolean)->Bitmap):Size? {
        require(pngMetadata==null || (rawFull && !recipe.export.ultraHdr))
        if(recipe.export.sizeMode!=SizeMode.SOURCE || (pngMetadata==null && !ScanlineJpeg.available))return null
        val perf=ExportPerf.current()
        val sourceMono=System.nanoTime()
        val sourceBoot=android.os.SystemClock.elapsedRealtimeNanos()
        val sourceCpu=android.os.SystemClock.currentThreadTimeMillis()
        val heap=RenderMemory.remainingHeap()
        val request=perf?.variant
        val restriction=(if(rawFull)unsupported(recipe) else restriction(w,h,recipe))?:extendedIssue(w,h,recipe,rawFull)
        if(rawFull&&spatialLocalCandidate(recipe,request))return null
        if((max(w,h)<=2560&&(rawFull||!needsStrips52(w,h,recipe)))||restriction!=null||(!force&&RenderMemory.legacy(w,h)<=heap)||
            (!recipe.color.detail.neutral&&!SpatialNative.available))return null
        val jpegAdaptiveExact=!rawFull&&recipe.color.skinGuard?.active!=true&&wholeJpegGuide(w,h,recipe,orientation)
        val whole15=jpegAdaptiveExact&&GlobalJpeg56.active(recipe)
        val exactGuidedRolling=whole15
        val adaptiveExact=(rawFull||jpegAdaptiveExact)&&BasicTone.needsGuide(recipe.color.adjust.basic)
        if(jpegAdaptiveExact)perf?.count("jpegGlobalGuideActive",1)
        else if(adaptiveExact){
            val product=rawFull&&BaseColorRuntime.current(recipe.color)?.exportRoute?.raw12Product==true
            perf?.count(if(product)"raw12ProductGuideGpuRequested" else if(perf.aesRawGuideUse)
                "r05DebugGuideSelectiveRequested" else "r04GuidedRawColorCpuByDesign",1)
        }
        if(recipe.color.detail.neutral)perf?.count("r04NoSpatialDetailRequested",1)
        if(rawFull)perf?.count("r04SensorRawSource",1)
        val guideWorking=if(adaptiveExact)GuidedBandTone.WORKING_BYTES +
            (if(whole15) JpegLook15.BYTES else 0L) else 0L
        val memoizeTone=adaptiveExact&&perf?.disableP4MixerMemo!=true&&!recipe.color.develop.neutral
        val dynamicRaw=rawFull&&adaptiveExact&&perf?.bandRows==null&&canResizeGuidedRaw(recipe)
        // For the verified pointwise extended JPEG path, rotating tall source slices caused
        // 6.2s of repeated region decode in the 100MP EXIF6 experiment. 128 is still
        // MCU-aligned, with no row-dependent effects; the measured budget may retreat to 96.
        val wideRotated=!rawFull&&orientation in 5..8&&ExportRaster.beyondJpeg(w,h)&&
            perf?.bandRows==null&&bandRows==BAND&&recipe.color.detail.neutral&&recipe.color.finishing.neutral&&
            recipe.photoLocal.neutral&&recipe.photoCrop.isIdentity&&recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&
            recipe.color.portrait?.active!=true&&!BaseColorRuntime.needs(recipe.color)
        val preferred=if(wideRotated)128 else bandRows.coerceIn(8,128)
        val fixedRaw=if(dynamicRaw)0L else preferred*rawBandExtra
        val b=recipe.photoCrop.bounds(w,h)
        val frame=if(framed(recipe))plan(b.width,b.height,recipe,photo)else null
        val outWidth=frame?.width?:b.width
        val outHeight=frame?.height?:b.height
        if(!ExportRaster.output(outWidth,outHeight))return null
        val frameRowExtra=(outWidth.toLong()-w).coerceAtLeast(0)*16L
        val perRow=(if(dynamicRaw)rawBandExtra else 0L)+frameRowExtra
        val fixed=extraWorking+fixedRaw+guideWorking+if(memoizeTone)LumenColor.EXACT_MIXER_BYTES else 0L
        val workingBudget=planned(w,h,recipe,heap-fixed,preferred,perf?.variant,
            exactRows=perf?.bandRows!=null,canResizeGuided=dynamicRaw,perRowBytes=perRow,
            exactGuidedRolling=exactGuidedRolling)
        if(workingBudget==null) {
            android.util.Log.i("NLinkRenderBudget","jpeg-stream rejected: working bands exceed heap="+heap+" upright="+w+"x"+h)
            return null
        }
        val rows=workingBudget.rows
        if(wideRotated){perf?.count("r09WideRotatePreferredRows",preferred.toLong());perf?.count("r09WideRotateChosenRows",rows.toLong())}
        val fixedPlan=fixed+rows*perRow
        val memo225=rawMixer225(rawFull,adaptiveExact,perf?.disableP4MixerMemo==true,recipe.color.develop,
            heap-workingBudget.peakBytes-fixedPlan)
        val extra=fixedPlan+memo225
        if(memo225!=0L)perf?.count("rawMixer225ReservedBytes",memo225)
        if(dynamicRaw){
            perf?.count("guidedRawDefaultPreferredRows",preferred.toLong())
            perf?.count("guidedRawDefaultChosenRows",rows.toLong())
            perf?.count("guidedRawDefaultFaceBandReserve",rows*perRow)
        }
        perf?.count("plannedRows",rows.toLong());perf?.count("plannedColumns",workingBudget.columns.toLong())
        perf?.count("plannedWorkingBytes",workingBudget.peakBytes+extra)
        if(guideWorking>0)perf?.count("rawGlobalGuideWorkingReservation",guideWorking)
        val sourceReserve=extraWorking+fixedRaw+rows*perRow
        if(sourceReserve>0)perf?.count("decodePairWorkingReservation",sourceReserve)
        val pad=reservedHalo(w,h,recipe,request)
        val localMasks=recipe.photoLocal.masks
        val localCandidate=spatialLocalCandidate(recipe,request)
        val reviewAxes=perf?.review04ExactCpuMask==true&&localCandidate&&!rawFull&&orientation==8&&
            w==5504&&h==8256&&recipe.color==ColorLayer()&&recipe.photoCrop==PhotoCrop()&&
            recipe.photoLocal.optics.neutral&&recipe.photoLocal.repairs.isEmpty()&&
            localMasks.map{it.kind}==listOf(LocalMaskKind.BRUSH,LocalMaskKind.LINEAR,LocalMaskKind.RADIAL,LocalMaskKind.RADIAL)&&
            localMasks.all{it.affectsPixels&&it.raster==null&&it.modelTag==null}&&localMasks.drop(1).all{it.strokes.isEmpty()}&&
            workingBudget.peakBytes+extra+w*12L+4096L<=heap
        if(perf?.review04ExactCpuMask==true)perf.count(if(reviewAxes)"r04CpuAxisEligible" else "r04CpuAxisOutOfScopeOrMemory",1)
        val local=if(localCandidate)LocalDevelop.StreamLocal(localMasks,w,h,memoize=request!="F-local-nomemo",reviewAxes=reviewAxes)else null
        val reviewFast=rawFull&&adaptiveExact&&perf?.review04ExactRawGuide==true&&
            workingBudget.peakBytes+extra+1024L*1024L<=heap
        if(reviewFast)perf?.count("r04GuideExactGridAndRgbLogMemo",1)
        val reviewGuideRows=rawFull&&adaptiveExact&&!reviewFast&&perf?.review04CachedGuideRows==true&&
            workingBudget.peakBytes+extra+1024L*1024L<=heap
        if(reviewGuideRows)perf?.count("r04GuideExactCachedRows",1)
        val aesRoute=BaseColorRuntime.current(recipe.color)?.exportRoute
        val spoolScratch=4L*w*(rows+1L)+4L*h+(64L shl 10)
        // Leave the existing colour spool its full budget before enabling the optional point kernel.
        val exact191=RawTone191.plan(rawFull,adaptiveExact,perf!=null,w,h,recipe.color.adjust.basic,
            heap-workingBudget.peakBytes-extra-spoolScratch)
        val guideExperimentClaim=if(reviewFast||reviewGuideRows)1024L*1024L else exact191?.bytes?:0L
        val spoolSupported=recipe.color.skinGuard?.active!=true&&adaptiveExact&&(aesRoute?.gpu!=true||aesRoute.ready)&&recipe.color.aes?.active==true&&
            recipe.photoLocal.neutral&&recipe.color.detail.neutral&&recipe.color.finishing.neutral
        val spoolFits=workingBudget.peakBytes+extra+guideExperimentClaim+spoolScratch<=heap
        val try145=trial145?.request(RawSpool145.supports(recipe,
            rawFull && perf==null && file.parentFile!=null && spoolSupported && spoolFits &&
                !workingBudget.rolling && pad==0 && local==null && nativeBand18==null &&
                !guideReadAhead15 && !serialOriginalMask14 && orientation==1,aesRoute))==true
        val spoolRequested=try145||perf?.aesRawSpool==true||rawFull&&aesRoute?.raw12Product==true
        val spoolTry=spoolRequested&&spoolSupported&&spoolFits
        // Reserve the spool only if the ordinary WindowGuide15 path still fits.
        val jpegSpool17=liveJpeg17&&whole15&&adaptiveExact&&request=="F"&&
            perf?.value("jpegLookSpool17")==1L&&workingBudget.rolling&&local==null&&
            !spoolTry&&!serialOriginalMask14&&nativeBand18==null&&recipe.color.detail.clarity!=0f&&
            recipe.photoLocal.optics.neutral&&recipe.photoLocal.repairs.isEmpty()&&
            recipe.photoLocal.masks.all{it.kind==LocalMaskKind.LINEAR&&!it.spatial&&
                it.raster==null&&it.strokes.isEmpty()}&&
            recipe.color.cubeSha256.matches(Regex("[a-fA-F0-9]{64}"))&&
            JpegLook15.eligible(recipe.color.copy(adjust=recipe.color.adjust.copy(basic=BasicAdjust())))&&
            w.toLong()*min(h,rows) in 1L..6000000L&&w.toLong()*h*4L<=192L*1024*1024&&
            file.parentFile!=null&&spoolFits&&workingBudget.peakBytes+extra+guideExperimentClaim+
            spoolScratch+JpegLook15.BYTES+GuidedBandTone.WORKING_BYTES+
            w.toLong()*min(h,rows)*12L+(4L shl 20)<=heap
        val spoolExtra17=if(jpegSpool17)spoolScratch else 0L
        if(jpegSpool17)perf?.maximum("jpegSpool17Reservation",spoolExtra17)
        if(spoolRequested&&perf!=null){
            perf.count(when{!spoolSupported->"aesLookSpoolScopeDenied";!spoolFits->"aesLookSpoolHeapDenied";
                else->"aesLookSpoolQualifiedForTrial"},1)
            perf.maximum("aesLookSpoolHeapAvailable",heap)
            perf.maximum("aesLookSpoolScratchReservation",spoolScratch)
        }
        val nativeGuideBytes=8L*w*rows+8L*512L*512L+1024L*1024L
        val nativeGuide=rawFull&&adaptiveExact&&perf?.raw12NativeGuideStats==true&&
            workingBudget.peakBytes+extra+guideExperimentClaim+
                (if(spoolTry)spoolScratch else 0L)+nativeGuideBytes<=heap
        if(nativeGuide)perf?.maximum("raw12NativeGuideAdditionalBudgetBytes",nativeGuideBytes)
        val packedBytes=4L*w*rows
        val packedAsked=perf?.raw12BandsPacked?:0
        val packed=if(packedAsked>0&&rawFull&&adaptiveExact&&spoolTry&&(!nativeGuide||packedAsked==2)&&
            workingBudget.peakBytes+extra+guideExperimentClaim+spoolScratch+packedBytes+
                (if(nativeGuide)nativeGuideBytes else 0L)<=heap)packedAsked else 0
        if(packed!=0)perf?.maximum("raw12PackedBandExtraHeapEstimate",packedBytes)
        else if(packedAsked!=0)perf?.count("raw12PackedBandAdmissionDenied",1)
        // Reserve both read-only axes and all channel LUTs before owning the optional sparse route.
        val gamut25Ask=perf?.raw25BasicSparseGamut==true
        val gamut25Bytes=16L*(w.toLong()+h)+3L*256*8+65536
        val gamut25=rawFull&&adaptiveExact&&spoolTry&&gamut25Ask&&
            BasicTone.SelectiveScalar12.supports(recipe.color.adjust.basic)&&
            workingBudget.peakBytes+extra+guideExperimentClaim+spoolScratch+
                (if(nativeGuide)nativeGuideBytes else 0L)+(if(packed!=0)packedBytes else 0L)+gamut25Bytes<=heap
        if(gamut25)perf?.maximum("raw25BasicSparseReservedAxesBytes",gamut25Bytes)
        else if(gamut25Ask)perf?.count("raw25BasicSparseAdmissionDenied",1)
        val guideTone=if(adaptiveExact)ExportPerf.measure(perf,"basePrepare"){
            GuidedBandTone(recipe.color,reviewFast,reviewGuideRows,file.parentFile.takeIf{spoolTry||jpegSpool17},rawSource=rawFull,
                nativeStats=nativeGuide,packedContract=packed,exactGamut25=gamut25,memoJpeg15=whole15,trial145=trial145).also{it.exact191=exact191}
        }else null
        // Bound to this actual ticket. Never treat a preview cache or mutable file metadata as proof.
        val color=recipe.color
        val purePinnedJpeg=!rawFull&&guideTone==null&&color.source==ColorSource.CUBE&&color.adjust.isNeutral&&
            color.cubeSha256.length==64&&color.detail.neutral&&color.develop.neutral&&
            !BaseColorRuntime.needs(color)&&color.portrait?.active!=true&&color.finishing.neutral&&
            recipe.photoCrop.isIdentity&&recipe.photoLocal.neutral&&recipe.layout==LayoutLayer()&&
            recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
        val ticketCube=if(com.nikonlink.app.BuildConfig.NLINK_JPEG_CUBE_ONE_READ&&purePinnedJpeg)
            ExportPerf.measure(perf,"sameTicketCubeVerifiedParse"){ColorPipeline.readCube(color)}
                .also{perf?.count("sameTicketCubeVerifiedParseCount",1)}
            else null
        val regular=if(guideTone==null)ExportPerf.measure(perf,"basePrepare"){
            // Aes and the photographic LUT remain two quantized operations. The
            // GPU evaluates both before readback, with the same exact sparse guard as RAW.
            val canFuse15=if(rawFull) aesRoute?.raw12Product==true && !BasicTone.needsGuide(color.adjust.basic)
                else aesRoute?.jpegStream15==true
            val photo15=if(canFuse15&&color.skinGuard?.active!=true&&color.source==ColorSource.CUBE&&
                color.staticBase?.active!=true&&color.cubeSha256.matches(Regex("[a-fA-F0-9]{64}")))
                ColorPipeline.readCube(color) else null
            val fused15=photo15?.takeIf{it.raw12FusionEligible()}
            if(fused15!=null)perf?.count("jpeg15FusedCube",1)
            ColorPipeline.baseTransformAt(color,photo15?:ticketCube,fused15)
        }else null
        var tail192:RawTail192?=null
        var direct229:RawDirect229?=null
        try {
        trial145?.span192?.begin()
        val preparedGuide=guideTone?.let{assisted->
            ExportPerf.wallAndOwnerCpu(perf,if(jpegAdaptiveExact)"jpegGlobalGuide"else "rawGlobalGuide") {
                val spare15=heap-workingBudget.peakBytes-extra-guideExperimentClaim-spoolScratch-
                    nativeGuideBytes-(if(packed!=0)packedBytes else 0L)-(if(gamut25)gamut25Bytes else 0L)
                val reserve15=if(guideReadAhead15&&rawFull&&nativeGuide&&spoolTry&&nativeBand18==null&&
                    aesRoute?.raw12Product==true&&h>rows)RawGuideAhead15.cost(w,rows,spare15) else null
                val source15=if(reserve15!=null&&perf!=null){
                    perf.maximum("raw15PrefetchReservedBytes",reserve15)
                    RawGuideAhead15<Bitmap>(h,rows,perf,checkpoint,
                        { ExportPressure.guideReadAhead15(spare15,reserve15,perf) },{ it.recycle() }){top,bottom->
                        read(top,bottom,false)
                    }
                }else null
                source15.use { prefetch->
                    // A single speculative raw window only during the first pass.
                    // No spatial graph, model or orientation work can share this lifetime.
                    val decoder51=if(jpegSpool17 && prefetch==null &&
                        perf.value("guideWindow46")==1L && perf.value("guideSchedule51")!=0L && guideDecode46!=null){
                        val plan=GuideAhead51.plan(w,h,rows,JPEG_COLOR_CONTEXT,workingBudget.peakBytes)
                        if(plan==null)perf.count("guide51Budget",1)
                        plan?.let {
                            perf.maximum("guide51Reserved",it.budget)
                            perf.maximum("guide46Reserved",it.window.reserve)
                            GuideAhead51(it,perf,checkpoint,{bytes->
                                RenderMemory.remainingHeap()>=bytes+(24L shl 20)+32L*w*rows &&
                                    ExportPressure.residentAllowed()
                            },perf.value("guideSchedule51")==2L,
                                {spare,bytes->ExportPressure.guideReadAhead15(spare,bytes,perf)},guideDecode46)
                        }
                    }else null
                    val decoder46=if(jpegSpool17 && prefetch==null &&
                        perf.value("guideWindow46")==1L && perf.value("guideSchedule51")==0L && guideDecode46!=null) {
                        val plan=GuideWindow46.plan(w,h,rows,JPEG_COLOR_CONTEXT,workingBudget.peakBytes)
                        if(plan==null)perf.count("guide46Budget",1)
                        plan?.let {
                            perf.maximum("guide46Reserved",it.reserve)
                            GuideWindow46(it,perf,checkpoint,{bytes ->
                                RenderMemory.remainingHeap() >= bytes + (24L shl 20) + 32L*w*rows &&
                                    ExportPressure.residentAllowed()
                            },guideDecode46)
                        }
                    }else null
                    decoder51.use { ahead ->
                        decoder46.use { temporary ->
                            assisted.prepare(w,h,rows,checkpoint,nativeBand18){top,bottom->
                                ahead?.read(top,bottom) ?: temporary?.read(top,bottom) ?:
                                    prefetch?.take(top,bottom) ?: read(top,bottom,false)
                            }
                        }
                    }
                }
            }.also{
                perf?.count(if(jpegAdaptiveExact)"jpegGlobalGuideBuilds"else "rawGlobalGuideBuilds",1)
                perf?.count(if(jpegAdaptiveExact)"jpegGlobalGuideCells"else "rawGlobalGuideCells",it.w.toLong()*it.h)
            }
        }
        trial145?.span192?.guided()
        // Only one independent graph may own the export budget at once. Once
        // the prefix is staged the HSL tail must be able to acquire its lease.
        // A failed read replays the exact CPU lookup from the retained table.
        if(preparedGuide!=null && trial145?.used==true)
            BaseColorRuntime.current(recipe.color)?.releaseFormer()
        var fitted15:((Bitmap,Int)->Bitmap)?=null
        var spooled17:((Int,Int)->Bitmap?)?=null
        var repair20:StripRepair54<Bitmap>?=null
        var stage20:((Int,Int)->Unit)?=null
        var tone20:GuidedBandTone?=null
        fun colorBase(src:Bitmap,y:Int):Bitmap =
            fitted15?.invoke(src,y) ?: if(guideTone==null)requireNotNull(regular)(src,0,y,w,h) else guideTone.render(src,y,requireNotNull(preparedGuide),w,h)
        var hits225=0L;var misses225=0L
        val develop=if(memo225==0L)LumenColor.prepare(recipe.color.develop,memoizeTone)
            else try { LumenColor.prepare225(recipe.color.develop,true){hits,misses->hits225+=hits;misses225+=misses} }
            catch(_:OutOfMemoryError) {
                perf?.count("rawMixer225NotAllocated",1)
                LumenColor.prepare(recipe.color.develop,false)
            }
        val applyMask=if(local==null)LocalDevelop.maskRows(recipe.photoLocal.masks,w,h)else null
        val finish=SpatialDevelop.finishRows(w,h,recipe.color.finishing,recipe.photoCrop)
        var colorGpu:ExportColorGpu.Session?=null
        var resident:ExportResidentGpu.Session?=null
        var ahead:JpegLookahead?=null
        var nextSource18:RawGuideAhead15<Bitmap>?=null
        fun upright(top:Int,bottom:Int,cached:Boolean=false)=read(top,bottom,cached)
        val glow=if(recipe.color.finishing.optical){
            val field=OpenEmulsionOptics.Field(w,h,recipe.color.finishing)
            val pixels=IntArray(w*rows)
            for(y in 0 until h step rows){
                checkpoint()
                val n=min(h-y,rows)
                val original=upright(y,y+n)
                try{original.getPixels(pixels,0,w,0,0,w,n);field.feed(pixels,y,n)}
                finally{original.recycle()}
            }
            field.finish(checkpoint);field
        }else null
        // The row cache retains a bounded window of independently decoded, already
        // transformed rows. Read halo directly out of its segments; do not allocate a
        // second full window just to paste the overlap.
        val reuseCpu=perf?.variant!="A"
        val keepHalo=workingBudget.rolling
        // Promote only the byte-exact, measured plain CUBE path. Other looks, primary
        // settings or later effects keep the established resident graph and CPU fallbacks.
        val pureCubeDefault=request in setOf("F","F-mip2","F-mip4")&&recipe.color.source==ColorSource.CUBE&&recipe.color.adjust.isNeutral
        val directBaseOnly=!BaseColorRuntime.needs(recipe.color)&&(request=="F-lut"||pureCubeDefault)&&!keepHalo&&recipe.color.detail.neutral&&
            recipe.color.develop.neutral&&recipe.color.finishing.neutral&&recipe.photoLocal.masks.none{it.affectsPixels}
        class Band(val top:Int,val bottom:Int,private var source:Bitmap?,private var materialized:Bitmap?) {
            val ref:Bitmap get(){
                // LINEAR post normally needs no source. A CPU post fallback still
                // asks for an original. Decode the exact aligned strip on demand,
                // including for cached bands created before a spool read failure.
                if(jpegSpool17&&source==null){
                    checkpoint()
                    source=upright(top,bottom,true)
                    perf?.count("jpegSpool17OriginalReloadPixels",w.toLong()*(bottom-top))
                }
                return checkNotNull(source){"post-look-only band cannot serve an original-reference dependency"}
            }
            fun primary():Bitmap=materialized ?: ExportPerf.measure(perf,"residentCpuMaterialize") { colorBase(ref,top) }
                .also { materialized=it;perf?.count("residentCpuMaterializedBands",1) }
            fun borrows(bitmap:Bitmap)=bitmap===source||bitmap===materialized
            fun close(){materialized?.takeUnless{it===source}?.recycle();source?.recycle()}
        }
        val cache=linkedMapOf<Int,Band>()
        var recovery49=false
        fun createBand(top:Int,bottom:Int,defer21:((()->Unit)->Unit)?=null):Band {
            // Keep the same aligned rolling cache and feed each absolute band once.
            // A failed read has not reached Basic, the ring, or the encoder.
            spooled17?.let { fetch ->
                val slot20=repair20
                val primary=if(slot20!=null&&!slot20.empty){
                    val wait=System.nanoTime()
                    val ready=checkNotNull(slot20.take(top,bottom-top))
                    perf?.count("repair20WaitNs",System.nanoTime()-wait)
                    perf?.count("repair20OverlapNs",slot20.overlapNs)
                    perf?.count("repair20Taken",1)
                    ready
                }else ExportPerf.wallAndOwnerCpu(perf,"baseColor"){fetch(top,bottom-top)}
                if(primary!=null){
                    try {
                        val graph21=resident
                        if(defer21!=null&&graph21!=null)defer21{graph21.feed(primary,top)}
                        else graph21?.feed(primary,top)
                        return Band(top,bottom,null,primary)
                    }catch(t:Throwable){primary.recycle();throw t}
                }
                spooled17=null
                perf?.count("jpegSpool17FallbackTop",top.toLong())
            }
            if(spoolTry&&!keepHalo&&pad==0&&resident==null&&glow==null&&local==null&&!directBaseOnly&&
                colorGpu?.reference!=true&&preparedGuide!=null){
                guideTone?.withoutSource(top,bottom-top,w,preparedGuide,
                    ahead18=rawFull&&guideReadAhead15&&request=="F"&&recipe.photoCrop.isIdentity&&
                        perf?.value("rawSpoolAhead18")==1L)?.let { return Band(top,bottom,null,it) }
            }
            // take issues the NEXT read before we enter colorBase on the current
            // band. The ordinary post-color lookahead alone cannot overlap these.
            val source=nextSource18?.take(top,bottom) ?: ahead?.take(top,bottom,keepHalo) ?: upright(top,bottom,keepHalo)
            try {
                if(directBaseOnly&&colorGpu?.let{it.baseGraphHandle!=0L}==true)return Band(top,bottom,source,null)
                if(resident?.feedBase(colorGpu,source,top)==true){
                    perf?.count("gpuResidentDirectBase",1)
                    return Band(top,bottom,source,null)
                }
                val primary=ExportPerf.measure(perf,"gpuColorBaseOuter") { colorGpu?.base(source) }
                    ?: ExportPerf.wallAndOwnerCpu(perf,"baseColor") { colorBase(source,top) }
                resident?.feed(primary,top)
                return Band(top,bottom,source,primary)
            }catch(t:Throwable){source.recycle();throw t}
        }
        fun readBands(top:Int,bottom:Int,defer21:((()->Unit)->Unit)?):List<Band> {
            if(!keepHalo)return listOf(createBand(top,bottom))
            val needed=ExactJpegRows11.needed(top,bottom,h,rows).toList()
            // The failed second slot may have already acquired the next exact primary band.
            for(k in cache.keys.toList())if(k !in needed&&(!recovery49||k<needed.first()))cache.remove(k)?.close()
            for(k in needed){
                val old=cache[k]
                if(old!=null)perf?.count("reusedColorPixels",w.toLong()*(min(bottom,old.bottom)-max(top,old.top)))
                else {
                    checkpoint()
                    cache[k]=createBand(k,min(h,k+rows),if(k==needed.last())defer21 else null)
                    if(exactGuidedRolling)perf?.count("c11JpegSpatialUniqueBandPixels",w.toLong()*(min(h,k+rows)-k))
                }
            }
            return needed.map{cache.getValue(it)}
        }
        fun readPrimary(bands:List<Band>,out:IntArray,left:Int,right:Int,top:Int,bottom:Int) {
            for(s in bands){
                val begin=max(top,s.top); val end=min(bottom,s.bottom)
                if(end>begin)s.primary().getPixels(out,(begin-top)*(right-left),right-left,left,begin-s.top,right-left,end-begin)
            }
        }
        fun takeRows(bands:List<Band>,top:Int,n:Int,usePrimary:Boolean):Bitmap {
            if(bands.size==1){
                val s=bands[0]
                return Bitmap.createBitmap(if(usePrimary)s.primary() else s.ref,0,top-s.top,w,n)
            }
            val result=Bitmap.createBitmap(w,n,Bitmap.Config.ARGB_8888)
            try {
                val canvas=Canvas(result)
                for(s in bands){
                    val begin=max(top,s.top);val end=min(top+n,s.bottom)
                    if(end>begin)canvas.drawBitmap(if(usePrimary)s.primary() else s.ref,
                        Rect(0,begin-s.top,w,end-s.top),Rect(0,begin-top,w,end-top),null)
                }
                return result
            }catch(t:Throwable){result.recycle();throw t}
        }
        val slot=frame?.layers?.filterIsInstance<FrameLayer.Photo>()?.single()
        if(slot!=null)check(slot.src==RectI(0,0,b.width,b.height)&&
            slot.dst.width==b.width&&slot.dst.height==b.height&&slot.cornerRadius==0f)
        val face=if(frame!=null&&assets!=null)recipe.layout.plateTypeface(photo?.exif?.camera,assets) else null
        // Optional reference pass only. Never active during performance measurements.
        val digest66=if(perf?.value("audit66")==1L)java.security.MessageDigest.getInstance("SHA-256") else null
        var count66=0
        fun audit66(packed:IntArray,start:Int,n:Int){
            val hash=digest66?:return
            check(start==count66)
            val scratch=java.nio.ByteBuffer.allocate(outWidth*n*4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            scratch.asIntBuffer().put(packed,0,n*outWidth)
            hash.update(scratch.array())
            count66+=n
            if(count66==h)android.util.Log.i("NLinkRaw12Default","RGB66 rows="+count66+" width="+outWidth+
                " sha256="+hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
        }
        fun renderFrame(encoder:ExportBandSink,pixels:IntArray?, start:Int,n:Int) {
            val frameMark=System.nanoTime()
            if(frame==null) {
                val packed=requireNotNull(pixels)
                if(digest66!=null)audit66(packed,start,n)
                perf?.scanline?.invoke(packed,outWidth,n)
                encoder.write(packed,n)
                trial145?.span192?.frame(frameMark,n)
                perf?.time("frameTotalWall",System.nanoTime()-frameMark)
                return
            }
            val band=Bitmap.createBitmap(outWidth,n,Bitmap.Config.ARGB_8888)
            val image=pixels?.let { Bitmap.createBitmap(it,b.width,n,Bitmap.Config.ARGB_8888) }
            try {
                val y=(slot?.dst?.top ?: 0)+start
                val origin=if(image!=null)y else start
                val canvas=Canvas(band).apply {translate(0f,-origin.toFloat())}
                val layers=frame.layers.mapNotNull { layer ->
                    if(layer is FrameLayer.Photo) image?.let {
                        val x=layer.dst.left
                        FrameLayer.Photo(RectI(0,0,b.width,n),RectI(x,y,x+b.width,y+n),0f)
                    } else layer
                }
                ExportPerf.measure(perf,"frame") { PhotoComposer.draw(frame.copy(layers=layers),AndroidFrameSink(canvas,image ?: band,face,outWidth*.92f)) }
                val packed=IntArray(outWidth*n)
                band.getPixels(packed,0,outWidth,0,0,outWidth,n)
                perf?.scanline?.invoke(packed,outWidth,n)
                encoder.write(packed,n)
                trial145?.span192?.frame(frameMark,n)
            }finally{image?.recycle();band.recycle();perf?.time("frameTotalWall",System.nanoTime()-frameMark)}
        }
        val nativeStats=perf?.let { LongArray(8) }
        val nativeLabels=arrayOf("nativeJnireadAndFloat","nativeDenoise","nativeDehaze","nativeClarity",
            "nativeTexture","nativeSharpen","nativePack","nativeJniWrite")
        // Only the isolated opt-in EXIF1 JPEG combination uses this explicit CPU colour backend.
        // Keep the requested queue/monitor pacing, heap and lookahead rules unchanged.
        val sameCpuMixed=perf?.review04SameCpuMixed==true&&!rawFull&&orientation==1&&MixedOriginalRegion.supports(recipe)
        if(sameCpuMixed)perf?.count("r04MixedExplicitCpuBackend",1)
        // The old base kernel cannot evaluate Aes/static or the fitted RAW Basic guide.
        // A downstream stage consumes the already materialized coloured band, never an unstyled source.
        val externalBase=BaseColorRuntime.needs(recipe.color)||jpegAdaptiveExact
        val residentPlan=request in setOf("F","F-fft","F-pair","F-coal","F-resume","F-resume-fail","F-mip2","F-mip4")
        val canUseParts=!sameCpuMixed&&local==null
        val prepared=if(canUseParts&&colorGraph(request)&&(!adaptiveExact||externalBase))ExportPerf.measure(perf,"gpuColorPrepare") {
            ExportColorGpu.prepare(recipe,w,h,if(residentPlan)glow else null,includeBase=!externalBase,sameTicketCube=ticketCube)
        }else null
        val hasSpatial=!recipe.color.detail.neutral
        val wantsGpu=canUseParts&&(colorGraph(request)||((request=="C"||request=="C-fail")&&recipe.color.detail.clarity!=0f))&&
            (!externalBase||hasSpatial||prepared?.post!=null)
        val wantsResident=!sameCpuMixed&&(!externalBase||(canUseParts&&hasSpatial))&&residentPlan&&keepHalo&&
            ExportPressure.residentAllowed(perf,"ExportResident")
        val permitRecheck=!sameCpuMixed&&(!externalBase||(canUseParts&&hasSpatial))&&request in setOf("F-resume","F-resume-fail")&&
            keepHalo&&!wantsResident&&ExportPressure.queuedMonitorPressure()==QueuedMonitorPressure.LATE
        if(wantsGpu&&externalBase)perf?.count("aesMaterializedPrefixWithNativeTail",1)
        val stencilGpu=if(wantsResident||permitRecheck)ExportPressure.stencilBytes(w,h,rows,pad,recipe.color.detail.sharpness>0f) else 0L
        val colorPlanes=w.toLong()*rows*4*(if(prepared?.reference==true)3 else 2)
        val tables=4L*((prepared?.base?.size?:0)+(prepared?.post?.size?:0))
        val legacyScratch=if(recipe.color.detail.neutral)0L else
            16L*min(w,workingBudget.columns+pad*2)*min(h,rows+pad*2)
        // For a mid-ticket switch, the ordinary Engine retains its lazily-grown
        // Gaussian SSBOs alongside the newly allocated rolling buffers. Count
        // both, including the sum of the four 12 MiB Engine caps, not max().
        val neighborhoodGpu=if(permitRecheck)stencilGpu+maxOf(legacyScratch,48L shl 20)
            else maxOf(stencilGpu,legacyScratch)
        // Private per-ticket diagnostics, no release switch or matching by source identity.
        val depth49=if(com.nikonlink.app.BuildConfig.DEBUG&&com.nikonlink.app.BuildConfig.NLINK_HTP14&&
            request=="F"&&wantsResident&&jpegAdaptiveExact&&whole15&&jpegSpool17&&
            orientation in 0..1&&keepHalo&&frame==null&&glow==null&&
            recipe.photoCrop.isIdentity&&b.width==w&&b.height==h&&prepared?.post!=null&&
            prepared.base==null&&!prepared.reference&&!prepared.optical&&recipe.color.detail.texture==0f&&
            recipe.color.detail.denoise==0f&&recipe.color.detail.colorNoise==0f)
            when(if(perf?.value("pair50Prepare")==1L)perf.value("pair49Depth") else 0L){1L->1;2L->2;else->0} else 0
        val extra49=if(depth49>0)PairColor48.workingExtra(w,rows) else 0L
        val device49=if(depth49>0)PairColor48.gpuExtra(w,rows) else 0L
        val claim=ExportPressure.RenderBudget(workingBudget.peakBytes+extra+guideExperimentClaim+spoolExtra17+extra49,colorPlanes+tables+neighborhoodGpu+device49)
        val windowPixels=w.toLong()*min(h,if(whole15)rows else rows+2*pad)
        val before15=color.copy(adjust=color.adjust.copy(basic=BasicAdjust()))
        val windowExtra15=JpegLook15.BYTES+GuidedBandTone.WORKING_BYTES+windowPixels*12L+(4L shl 20)
        val windowEligible15=com.nikonlink.app.BuildConfig.NLINK_HTP14 && !rawFull && (guideTone==null||whole15) &&
            !sameCpuMixed && (!keepHalo||whole15) && local==null && perf!=null && request=="F" &&
            BasicTone.SelectiveScalar12.supports(color.adjust.basic) && JpegLook15.eligible(before15) &&
            windowPixels in 1L..6000000L && claim.working+windowExtra15<=heap
        val windowClaim15=if(windowEligible15)claim.copy(working=claim.working+windowExtra15,
            gpu=claim.gpu+windowPixels*8L+(4L shl 20))else null
        // One extra packed strip, candidates, result bitmap, helper stacks and scalar.
        val bytes20=12L*windowPixels+(4L shl 20)
        val trial20=windowClaim15?.takeIf{jpegSpool17&&wantsResident&&prepared?.post!=null&&
            !prepared.reference&&prepared.base==null&&perf?.value("jpegRepair20")==1L&&
            b.y==0&&b.height==h&&recipe.photoCrop.isIdentity&&bytes20<=(32L shl 20)&&
            it.working+bytes20+(24L shl 20)<=heap}?.let{it.copy(working=it.working+bytes20)}
        // Opt-in only. Charge an extra packed source, candidate and result.
        // The worker, odd helper, GL buffers and spool reader stay single-owner.
        val extra54=RepairQueue54.extraBytes(windowPixels)
        val trial54=trial20?.takeIf{depth49==2&&perf?.value("repair54Request")==1L&&
            RepairQueue54.fits(it.working,extra54,heap)}?.let{it.copy(working=it.working+extra54)}
        // Reserve one monotone sealed-JPEG read only. No change to a less capable route.
        val cost75=JpegSpool75.extra(windowPixels)
        val trial75=trial54?.takeIf{perf?.value("spool75Request")==1L && rows<h &&
            JpegSpool75.fits(it.working,cost75,heap)}?.let{it.copy(working=it.working+cost75)}
        val lease75=trial75?.let{ExportPressure.reserveGraph(it,perf,"JpegSpool75")}
        val lease54=lease75?:trial54?.let{ExportPressure.reserveGraph(it,perf,"JpegRepair20")}
        val lease20=lease54?:trial20?.let{ExportPressure.reserveGraph(it,perf,"JpegRepair20")}
        val windowLease15=lease20?:windowClaim15?.let{ExportPressure.reserveGraph(it,perf,"WindowGuide15")}
        val gpuLease=windowLease15?:if(wantsGpu)ExportPressure.reserveGraph(claim,perf,"ExportLease",aesRoute) else null
        val wantsLocalGpu=local!=null&&request in setOf("F-local-gpu","F-local-gpu-fail")
        val localPlaneCells=w.toLong()*min(h,rows+2*pad)
        // Packed band + alpha + packed tone + two RGBA32F work planes; plus native alpha and JNI input.
        val localClaim=ExportPressure.RenderBudget(workingBudget.peakBytes+extraWorking+localPlaneCells*12+ALPHA_WINDOW_BUDGET,localPlaneCells*44+16_384)
        val localLease=if(wantsLocalGpu&&ExportPressure.residentAllowed(perf,"LocalResident"))ExportPressure.reserveGraph(localClaim,perf,"LocalLease")else null
        if(wantsLocalGpu&&localLease==null)perf?.count("localGpuAdmissionDenied",1)
        if(localLease!=null){
            perf?.count("localReservedManagedNativeBytes",localClaim.working)
            perf?.count("localReservedGpuBytes",localClaim.gpu)
        }
        var localGpu=0L
        if(wantsGpu&&gpuLease==null){
            perf?.count("gpuBudgetDenied",1)
            if(externalBase&&prepared?.post!=null&&localLease==null)BaseColorRuntime.current(recipe.color)?.keepTailIfDenied(perf)
        }
        if(gpuLease!=null){
            val actual=if(lease75!=null)requireNotNull(trial75)
                else if(lease54!=null)requireNotNull(trial54)
                else if(lease20!=null)requireNotNull(trial20)
                else if(windowLease15!=null)requireNotNull(windowClaim15)else claim
            perf?.count("reservedManagedNativeBytes",actual.working);perf?.count("reservedGpuBytes",actual.gpu)
        }
        var gpu=0L
        var windowEngine15:AesBandGpu.WindowGuide15?=null
        var windowTone15:GuidedBandTone?=null
        var spool75:JpegSpool75?=null
        try {
            if(windowLease15!=null&&perf!=null){
                val cube=ColorPipeline.readCube(before15)
                val prefix=JpegLook15.wrap(before15,cube,ColorPipeline.baseTransformAt(before15,previewCube=cube))
                val tone=GuidedBandTone(color.copy(source=ColorSource.NONE)).also{windowTone15=it}
                val engine=AesBandGpu.WindowGuide15(AesColorRoute(gpu=true,ready=true,jpegStream15=true)).also{windowEngine15=it}
                if(perf.value("guard15")==0L)perf.count("guard15",1)
                if(perf.value("raw14Budget")==0L)perf.count("raw14Budget",1)
                fitted15={src,top->
                    val colored=ExportPerf.measure(perf,"jpegWindow15Look"){prefix(src,0,top,w,h)}
                    try{tone.renderWindow15(colored,engine,windowLease15,windowPixels,perf,checkpoint,preparedGuide,top)}
                    finally{if(colored!==src)colored.recycle()}
                }
                if(jpegSpool17&&guideTone!=null&&preparedGuide!=null&&guideTone.matchesJpeg17(before15)&&
                    keepHalo&&!directBaseOnly&&glow==null&&prepared?.reference!=true&&prepared?.base==null){
                    val inject=perf.value("jpegLookSpool17Fail")==1L
                    spooled17={top,n->
                        guideTone.jpegRows17(top,n,w,inject&&top>=h/2,perf,checkpoint,spool75)?.let { pixels ->
                            tone.renderPacked17(pixels,w,n,top,preparedGuide,engine,windowLease15,windowPixels,perf,checkpoint)
                        }
                    }
                    perf.count("jpegSpool17Active",1)
                    if(lease20!=null){
                        val slot20:StripRepair54<Bitmap> = if(lease54==null)JpegRepair20<Bitmap>(checkpoint){it.recycle()}
                            else RepairQueue54<Bitmap>(true,checkpoint,perf){it.recycle()}.also{perf.count("repair54Reserved",extra54)}
                        repair20=slot20
                        val cpu20=GuidedBandTone(color.copy(source=ColorSource.NONE)).also{tone20=it}
                        fun permitted20():Boolean{
                            val decision=ExportPressure.readyAesDecision()
                            val reason=when {
                                decision.backlog!=0L -> "repair20Backlog"
                                decision.pressure!=QueuedMonitorPressure.READY &&
                                    decision.pressure!=QueuedMonitorPressure.PASSIVE -> "repair20Pressure"
                                !lease20.stillFits() -> "repair20Lease"
                                ExportPressure.publicationSlots(2)<=1 -> "repair20Slots"
                                RenderMemory.remainingHeap()<bytes20+(24L shl 20) -> "repair20Heap"
                                else -> return true
                            }
                            perf.count(reason,1)
                            return false
                        }
                        if(lease75!=null){
                            perf.count("spool75Reserved",cost75)
                            spool75=JpegSpool75(w,h,rows,perf){
                                val status=ExportPressure.readyAesDecision()
                                status.backlog==0L &&
                                    (status.pressure==QueuedMonitorPressure.READY || status.pressure==QueuedMonitorPressure.PASSIVE) &&
                                    lease75.stillFits() && ExportPressure.publicationSlots(2)>1 &&
                                    RenderMemory.remainingHeap()>=bytes20+cost75+(24L shl 20)
                            }
                        }
                        stage20=stage@{top,n->
                            if(!permitted20()){perf.count("repair20Denied",1);return@stage}
                            checkpoint()
                            val pixels=guideTone.jpegRows17(top,n,w,inject&&top>=h/2,perf,checkpoint,spool75)
                            if(pixels==null){
                                // Preserve ownership of a first job even when the second read
                                // invalidated the spool. Fetch on the next miss will return null.
                                if(slot20.empty){
                                    spooled17=null
                                    perf.count("jpegSpool17FallbackTop",top.toLong())
                                }
                                stage20=null
                                perf.count("repair20ReadFailed",1)
                                return@stage
                            }
                            // Both file access and GLES stay on the original owner. A
                            // declined candidate is completed by the ordinary CPU path
                            // at consumption, without resubmitting the GPU operation.
                            val candidate=ExportPerf.measure(perf,"repair20Evaluate"){
                                engine.evaluate(lease20,windowPixels,pixels,w,n,top,preparedGuide,
                                    color.adjust.basic,perf,checkpoint)
                            }
                            val disposition=RepairDisposition20.afterEvaluate(candidate!=null){permitted20()}
                            val parallel=disposition==RepairDisposition20.OVERLAP
                            if(disposition==RepairDisposition20.STOP){
                                perf.count("repair20NoCandidate",1)
                                stage20=null
                            }else if(!parallel)perf.count("repair20Deferred",1)
                            slot20.offer(top,n,parallel){
                                ExportPerf.record(perf){
                                    cpu20.finishCandidate20(candidate,pixels,w,n,top,preparedGuide,perf)
                                }
                            }
                            perf.count(if(parallel)"repair20Issued" else "repair20Serial",1)
                        }
                    }
                }
            }
            if(jpegSpool17&&spooled17==null)guideTone?.discardJpeg17()
            if(localLease!=null) {
                localGpu=ExportPerf.measure(perf,"localGpuOpenWall"){requireNotNull(local).openGpu(request=="F-local-gpu-fail")}
                if(localGpu==0L)perf?.count("localGpuUnavailable",1)
            }
            if(gpuLease!=null)gpu=try{SpatialNative.openExportGpu(request?.endsWith("-fail")==true&&request!="F-resume-fail")}
                catch(_:UnsatisfiedLinkError){perf?.count("gpuUnavailable",1);0L}
            if(wantsGpu)perf?.count("r04GpuEngineOpened",if(gpu!=0L)1L else 0L)
            val pair49=depth49>0&&gpu!=0L&&spooled17!=null&&gpuLease!=null
            if(gpu!=0L&&prepared!=null&&!pair49){
                colorGpu=ExportPerf.measure(perf,"gpuColorNativeOpen") { ExportColorGpu.open(gpu,prepared) }
                if(colorGpu==null)perf?.count("gpuColorUnavailable",1)
                if(prepared.base==null)perf?.count("gpuColorBaseUnsupportedOrNeutral",1)
                if(prepared.post==null)perf?.count("gpuColorPostUnsupportedOrNeutral",1)
            }
            fun openResident(){
                if(request=="F-resume-fail"){
                    perf?.count("residentRecheckInjectedFailure",1)
                    return
                }
                val ring=min(h,3*rows+2*pad)
                val reduction=when(request){"F-mip2"->2;"F-mip4"->4;else->1}
                if(reduction>1&&recipe.color.detail.clarity!=0f) {
                    resident=ExportResidentGpu.open(gpu,w,h,rows,ring,recipe.color.detail,reduction=reduction)
                    if(resident!=null)perf?.count("gpuResidentMipFactor",reduction.toLong())
                    else perf?.count("gpuResidentMipFallback",1)
                }
                if(resident==null && request=="F" && jpegAdaptiveExact &&
                    com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14) {
                    val group=file.parentFile?.let{dir->((1..8)+listOf(16,24)).firstOrNull{File(dir,"resident-group-$it").isFile}}
                    if(group!=null) {
                        resident=ExportResidentGpu.open(gpu,w,h,rows,ring,recipe.color.detail,group22=group)
                        Log.i("NLinkRenderBudget","group22=$group active="+(resident!=null)+" rows=$rows pixels=${w}x$h")
                    }
                }
                if(resident==null && request=="F" && jpegAdaptiveExact &&
                    com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    file.parentFile?.let{File(it,"resident-v19").isFile}==true) {
                    resident=ExportResidentGpu.open(gpu,w,h,rows,ring,recipe.color.detail,vertical19=true)
                    perf?.count(if(resident!=null)"gpuResidentVertical19" else "gpuResidentVertical19Declined",1)
                    Log.i("NLinkRenderBudget","residentV19="+(resident!=null)+" rows="+rows+" dimensions="+w+"x"+h)
                }
                if(resident==null)resident=ExportResidentGpu.open(gpu,w,h,rows,ring,recipe.color.detail,request=="F-fft",request=="F-coal")
                if(request=="F-fft"&&resident!=null)perf?.count("gpuResidentFftActive",1)
                if(request=="F-coal"&&resident!=null)perf?.count("gpuResidentCoalesced",1)
                if(resident==null)perf?.count("gpuResidentUnavailable",1)
            }
            if(wantsResident&&gpu!=0L&&!pair49)openResident()
            var retry=permitRecheck&&gpu!=0L
            if(retry)perf?.count("residentRecheckArmed",1)
            val spareBefore134=(heap-workingBudget.peakBytes-extra-guideExperimentClaim-spoolExtra17-extra49-
                (if(try145)spoolScratch else 0L)-
                (if(lease20!=null)bytes20 else 0L)-
                (if(windowLease15!=null)windowExtra15 else 0L)).coerceAtLeast(0)
            // Reserve before gate() accounts for any decoder and encoder waiting slots.
            val adaptive134=if(pngMetadata!=null && com.nikonlink.app.BuildConfig.DEBUG)
                PngPolicy134.plan(perf,outWidth,outHeight,spareBefore134) else null
            val bandBytes=max(w,outWidth).toLong()*rows*4
            val spare192=spareBefore134-(if(adaptive134!=null)PngPlan134.BUDGET else 0L)
            val packed192=exact191!=null && spoolTry && trial145?.used==true && preparedGuide!=null &&
                !keepHalo && pad==0 && !directBaseOnly && resident==null && glow==null && local==null &&
                colorGpu==null && gpu==0L && frame==null && slot==null &&
                b.x==0 && b.y==0 && b.width==w && b.height==h && outWidth==w && outHeight==h &&
                recipe.photoCrop.isIdentity && recipe.photoLocal.neutral && recipe.color.detail.neutral &&
                recipe.color.finishing.neutral && !recipe.export.ultraHdr && perf==null && !pair49 &&
                orientation==1 && rawFull && spare192>=RawTail192.BYTES+3L*bandBytes && RawTail192.idle()
            val plan194=if(packed192)RawGpu194.plan(w,rows,recipe.color.develop,
                spare192-RawTail192.BYTES-3L*bandBytes,
                RawGpu194.spoolArm215(file,BaseColorRuntime.current(recipe.color))) else null
            val spare=spare192-(if(packed192)RawTail192.BYTES else 0L)-(plan194?.heap?:0L)
            // At most one decoded JPEG window can be outstanding. Include the
            // pre-orientation crop, both chroma margins, the copy and worker stack.
            // Keep the live decoder idle and available synchronously even after fallback.
            val serial17=spooled17!=null
            val canPrefetch16=!serial17 && !rawFull && perf?.value("jpegAhead16")==1L &&
                !serialOriginalMask14 && !spoolTry && recipe.color.portrait?.active!=true &&
                !BaseColorRuntime.needs(recipe.color) && orientation in 0..1 &&
                !recipe.export.ultraHdr && !recipe.photoCrop.flipY &&
                windowLease15!=null && recipe.color.detail.clarity!=0f
            val nextRows16=if(keepHalo) rows else rows+2*pad
            val reserve16=w.toLong()*min(h,nextRows16+2*JPEG_COLOR_CONTEXT)*8L+(1L shl 20)
            fun gate():ExportPressure.Gate {
                val original=ExportPressure.gate(spare,bandBytes,perf?.slots?:0)
                if(serial17)return original.copy(decodeAhead=false)
                if(!canPrefetch16 || original.decodeAhead || original.waitingSlots!=1 ||
                    !ExportPressure.guideReadAhead15(spare-bandBytes*2L,reserve16,requireNotNull(perf)))
                    return original
                perf.count("jpegAhead16Allowed",1)
                return original.copy(decodeAhead=true)
            }
            val admission=if(pipelined(request))gate() else ExportPressure.Gate(0,false,0)
            if(admission.decodeAhead&&!serialOriginalMask14)ahead=JpegLookahead(::upright,checkpoint,perf)
            if(stagedReader18 && perf!=null && perf.value("stagedJpeg16")==1L &&
                !rawFull && !jpegAdaptiveExact && !serialOriginalMask14 && !spoolTry && !serial17 &&
                !keepHalo && pad==0 && recipe.photoCrop.isIdentity && b.y==0 && b.height==h &&
                recipe.color.detail.neutral && recipe.color.finishing.neutral && recipe.photoLocal.neutral &&
                glow==null && aesRoute?.jpegStream15==true && aesRoute.gpu && aesRoute.ready) {
                val room18=spare-2L*bandBytes // encoder's waiting row and active row
                val reserve18=sourceCost18(w,h,rows,room18,admission)
                if(reserve18!=null) {
                    perf.maximum("jpeg18SourceReservation",reserve18)
                    // Same single-future owner as closed P6. raw15Prefetch* counts
                    // still refer to this helper, tagged below as a JPEG source.
                    nextSource18=RawGuideAhead15(h,rows,perf,checkpoint,{
                        val allow=ExportPressure.guideReadAhead15(room18,reserve18,perf)
                        perf.count(if(allow)"jpeg18Issued" else "jpeg18PressureSerial",1)
                        allow
                    },{ image:Bitmap -> image.recycle() }) { top,end -> upright(top,end,false) }
                }
            }
            // Reuse the queue space reserved by the render planner. The worker
            // holds at most one waiting band. No spare slot means synchronous PNG.
            val pngAsync101=pngMetadata!=null && admission.waitingSlots>0 &&
                perf?.value("pngSerial102")!=1L
            val encoderSlots=when{
                pngMetadata!=null -> if(pngAsync101)1 else 0
                plan194!=null && admission.waitingSlots==0 && !pipelined(request) &&
                    RawCodec227.enabled(file,spare,bandBytes) -> 1
                else -> admission.waitingSlots
            }
            if(pipelined(request)) {
                perf?.count("encodeSlots",encoderSlots.toLong())
                perf?.count("decodeAheadEnabled",if(admission.decodeAhead&&!serialOriginalMask14)1 else 0)
            }
            if(rawFull && regular!=null && perf==null && trial145==null && encoderSlots==0 &&
                pngMetadata==null && orientation==1 && !keepHalo && pad==0 && !directBaseOnly &&
                resident==null && colorGpu==null && gpu==0L && frame==null && slot==null &&
                local==null && nativeBand18==null && recipe.color.aes?.active==true)
                direct229=RawDirect229.open(recipe,w,h,rows,spare)
            val loopMark=System.nanoTime()
            trial145?.span192?.loop(loopMark,encoderSlots,pngMetadata!=null)
            val encoder:ExportBandSink=if(pngMetadata!=null){
                perf?.count("png98",1)
                val tiff=pngMetadata(outWidth,outHeight)
                val huffman=perf?.value("pngHuff101")==1L
                if(pngAsync101){
                    perf?.count("pngQueued101",1)
                    QueuedBands101(outHeight,encoderSlots,perf,checkpoint,{gate().waitingSlots},"nlink-png-bands"){ poll ->
                        PngBandSink97(file,outWidth,outHeight,tiff,Runnable { poll() },huffman,adaptive134).job192(trial145?.span192)
                    }
                }else PngBandSink97(file,outWidth,outHeight,tiff,Runnable { checkpoint() },huffman,adaptive134)
            }else if(encoderSlots==1 && admission.waitingSlots==0){
                RawCodec227.open(file,outWidth,outHeight,recipe.export.jpegQuality,
                    trial145?.span192,spare,bandBytes,checkpoint)
            }else if(encoderSlots>0){
                // Capture the producer's thread-local colour policy before launching the worker.
                val srgb=ScanlineSrgb11.active()
                QueuedBands101(outHeight,encoderSlots,perf,checkpoint,{gate().waitingSlots},"nlink-jpeg-bands"){
                    ScanlineJpeg.open(file,outWidth,outHeight,recipe.export.jpegQuality,srgb).job192(trial145?.span192)
                }
            }else ExportBandSink.sync(file,outWidth,outHeight,recipe.export.jpegQuality,perf)
            val report242=encoder.use {
            val recycle239=Packed239.forEncoder246(packed192,encoderSlots,pngMetadata!=null,encoder)
            val colorTrial242=if(com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview" && rawFull && trial145?.span192!=null)
                PackedMeter242.open(file,packed192,recycle239,encoderSlots,pngMetadata!=null) else null
            // Observing the PNG pool must not opt this ticket into the experimental HSL cache.
            val meter242=colorTrial242 ?: if(com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview" &&
                rawFull && pngMetadata!=null && trial145?.span192!=null)
                PackedMeter242.observePng(packed192,recycle239,encoderSlots) else null
            if(packed192)tail192=RawTail192.open(requireNotNull(preparedGuide),recipe.color.adjust.basic,recipe.color.develop,plan194,reuse242=colorTrial242!=null)
            val meter47=FinishProgress47.current()
            meter47?.rows(0,b.height)
            if(slot!=null)for(row in 0 until slot.dst.top step rows) {
                checkpoint();renderFrame(encoder,null,row,min(rows,slot.dst.top-row))
            }
            var from49=0
            if(pair49){
                val trace=requireNotNull(perf)
                val held=requireNotNull(gpuLease)
                // Isolated ABBA only. Does not enable Pair, alter a recipe, or identify an input.
                if(depth49==2 && com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    file.parentFile?.let { File(it,"pair63-vec").isFile }==true)
                    trace.maximum("pair63Blocked",1L)
                if(depth49==2 && com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    file.parentFile?.let { File(it,"pair65-sharp").isFile }==true)
                    trace.maximum("pair65Sharp",1L)
                if(depth49==2 && com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    trace.value("pair65Sharp")==1L && file.parentFile?.let { File(it,"pair75-thin").isFile }==true)
                    trace.maximum("pair75Thin",1L)
                if(depth49==2 && com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                    file.parentFile?.let { File(it,"pair73-early").isFile }==true)
                    trace.maximum("pair73Early",1L)
                trace.count("pair49ReservedWorking",extra49)
                trace.count("pair49ReservedDevice",device49)
                from49=StreamBand49.attempt(gpu,w,h,rows,pad,recipe.color.detail,requireNotNull(prepared),
                    depth49,trace,cache,{a,z->createBand(a,z)},{it.primary()},{it.close()},checkpoint,
                    {held.stillFits()&&ExportPressure.residentAllowed()&&spooled17!=null},
                    {val wait=gate().paceMs
                        if(wait>0)ExportPerf.measure(perf,"yieldForMonitorOrThermal"){Thread.sleep(wait)}},
                    {top,count,last->
                        val slot=repair20
                        if(spooled17!=null&&slot?.empty==true){
                            val launch=stage20
                            if(slot !is RepairQueue54)launch?.invoke(top,count)
                            else if(launch!=null)slot.prepare(top,count,last,h,rows,
                                {stage20!=null&&spooled17!=null&&held.stillFits()&&ExportPressure.residentAllowed()},launch)
                        }
                    },
                    {op->ExportPerf.measure(perf,"pair49GuardedWall"){repair20?.post(op)?:op()}},
                    {pixels,y,n->
                        renderFrame(encoder,pixels,y,n)
                        meter47?.rows(y+n,b.height)
                    })
                // Any pending repair is still owned by createBand/take. No previous output is replayed.
                recovery49=from49<h
                if(recovery49){
                    stage20=null
                    trace.count("pair49CpuRows",(h-from49).toLong())
                }
            }
            for(row in from49 until b.height step rows){
                checkpoint()
                if(encoder is RawCodec227)encoder.beforeBand()
                val n=min(rows,b.height-row)
                val y=if(recipe.photoCrop.flipY)b.y+b.height-row-n else b.y+row
                val top=max(y-pad,0); val bottom=min(y+n+pad,h)
                if(retry&&row>0){
                    val now=ExportPressure.queuedMonitorPressure()
                    if(now==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED)retry=false
                    else if(now==QueuedMonitorPressure.READY&&ExportPressure.residentAllowed()&&
                        gpuLease?.stillFits()==true){
                        retry=false
                        // None of these bands has been handed to this GPU graph. Re-read
                        // the bounded current halo from the same source. Do not seek or
                        // republish prior rows or take a different crop/EXIF route.
                        openResident()
                        if(resident!=null){
                            cache.values.forEach{it.close()};cache.clear()
                            perf?.count("residentRecheckActivatedAtRow",row.toLong())
                        }
                    }
                }
                val fast192=tail192?.let { pass ->
                    trial145?.span192?.reading()
                    requireNotNull(guideTone).packed192(pass,y,n,w,checkpoint,recycle239?.take(),meter242).also { trial145?.span192?.received() }
                }
                if(fast192!=null) {
                    if(pipelined(request)) {
                        val wait192=gate().paceMs
                        if(wait192>0)Thread.sleep(wait192)
                    }
                    checkpoint()
                    renderFrame(encoder,fast192,row,n)
                    recycle239?.written(fast192)
                    meter242?.sent(fast192)
                    meter47?.rows(row+n,b.height)
                    continue
                }
                // A missing spool, a retired tail or a rejected packed band must
                // retain original synchronous order before fallback starts.
                if(encoder is RawCodec227)encoder.serial()
                // Keep the last cached bitmap on this thread. No native handle or
                // bitmap is sent to the CPU repair worker. Nothing else feeds until post.
                var pending21:(()->Unit)?=null
                val defer21:((()->Unit)->Unit)?=if(stage20!=null&&perf?.value("jpegPrefeed21")==1L&&
                    spooled17!=null&&resident!=null&&local==null&&!directBaseOnly&&bottom<h&&
                    colorGpu?.let{it.hasPost&&!it.reference&&it.graphHandle!=0L}==true)
                    { feed -> check(pending21==null); pending21=feed } else null
                trial145?.span192?.reading()
                val bands=ExportPerf.measure(perf,"consumeSourceWindowWall") { readBands(top,bottom,defer21) }
                trial145?.span192?.received()
                if(pipelined(request)){
                    val state=gate()
                    if(state.paceMs>0)ExportPerf.measure(perf,"yieldForMonitorOrThermal"){Thread.sleep(state.paceMs)}
                    if(state.decodeAhead&&!serialOriginalMask14&&!spoolTry&&row+n<b.height){
                        val next=min(rows,b.height-row-n)
                        val ny=if(recipe.photoCrop.flipY)b.y+b.height-row-n-next else b.y+row+n
                        val a=max(ny-pad,0);val end=min(ny+next+pad,h)
                        if(keepHalo){
                            ((a/rows)*rows until end step rows).firstOrNull{it !in cache}?.let {
                                ahead?.preload(it,min(h,it+rows),true)
                            }
                        }else ahead?.preload(a,end,false)
                    }
                }
                fun borrowed(v:Bitmap)=bands.any { it.borrows(v) }
                val renderBandMark=System.nanoTime()
                var central:Bitmap?=null; var final:Bitmap?=null; var maskRef:Bitmap?=null
                try {
                    val pixels=IntArray(w*n)
                    var gpuPost=false
                    if(local!=null){
                        val line=takeRows(bands,top,bottom-top,true)
                        val ref=takeRows(bands,top,bottom-top,false).also { maskRef=it }
                        central=line
                        val expanded=develop(line,!borrowed(line)).also{final=it}
                        val region=IntArray(w*(bottom-top)).also{expanded.getPixels(it,0,w,0,0,w,bottom-top)}
                        ExportPerf.measure(perf,"boundedLocal") {
                            if(localGpu!=0L&&!ExportPressure.liveGraphStillFits(localClaim)){
                                LocalBandGpu.stop(localGpu,perf);localGpu=0L
                                perf?.count("localGpuPressureFallback",1)
                            }
                            val attempted=localGpu!=0L
                            val done=attempted&&local.gpuBand(localGpu,region,ref,top,bottom,y,n,pixels,perf,checkpoint)
                            if(done)perf?.count("localGpuBands",1)
                            else {
                                if(attempted){
                                    LocalBandGpu.stop(localGpu,perf);localGpu=0L
                                    perf?.count("localGpuFaultFallback",1)
                                }
                                // The native attempt never mutates region. Re-run the entire in-flight strip in order.
                                local.run(region,ref,top,bottom,y,n,perf,checkpoint).copyInto(pixels)
                            }
                        }
                        perf?.count("boundedLocalBands",1);perf?.count("boundedLocalHalo",pad.toLong())
                    }else{
                    val color=colorGpu
                    val direct=if(directBaseOnly&&color!=null&&bands.size==1&&bands[0].top==y&&bands[0].bottom==y+n){
                        ExportPerf.measure(perf,"gpuBaseDirectWall") { color.baseArgb(bands[0].ref,pixels) }.also {
                            if(it)perf?.count("gpuBaseDirectBands",1)
                        }
                    }else if(resident!=null&&color!=null&&color.hasPost) {
                        if(color.reference)maskRef=takeRows(bands,y,n,false)
                        val slot20=repair20
                        val launch=stage20
                        // Admission already requires an upright full-frame spool and
                        // a post-only graph. Gates and reads remain in X order. Drain
                        // before any post/CPU fallback, including when launch declines.
                        try {
                            if(launch!=null&&slot20?.empty==true&&spooled17!=null&&
                                !color.reference&&color.graphHandle!=0L&&y+n<h){
                                val ny=y+n
                                val lo=max(0,ny-pad)
                                val hi=min(h,ny+min(rows,h-ny)+pad)
                                val k=ExactJpegRows11.needed(lo,hi,h,rows).singleOrNull{it !in cache}
                                if(k!=null)launch(k,min(rows,h-k))
                            }
                        }finally{
                            pending21?.let { feed ->
                                feed()
                                perf?.count("prefeed21Feeds",1)
                            }
                        }
                        val directPost=ExportPerf.measure(perf,"residentPostBridgeWall") {
                            if(slot20==null)resident?.post(color,maskRef,y,n,pixels)==true
                            else slot20.post{resident?.post(color,maskRef,y,n,pixels)==true}
                        }
                        if(!directPost&&stage20!=null){
                            stage20=null
                            perf?.count("repair20PostFailed",1)
                        }
                        directPost
                    }else false
                    if(direct&&!directBaseOnly)perf?.count("gpuResidentDirectPost",1)
                    gpuPost=direct
                    if(!direct){
                    val coarse=resident?.bitmap(y,n) ?: if(recipe.color.detail.neutral) {
                        takeRows(bands,y,n,true)
                    } else {
                        val pix=IntArray(w*n)
                        val detail=recipe.color.detail
                        val tileWidth=workingBudget.columns
                        // Retain one interior scratch array; the differently sized edges stay temporary.
                        var scratch:IntArray?=null
                        for(x in 0 until w step tileWidth) {
                            checkpoint()
                            val right=min(x+tileWidth,w); val l=max(x-pad,0); val r=min(right+pad,w)
                            val tw=r-l; val th=bottom-top
                            perf?.count("spatialInputPixels",tw.toLong()*th)
                            perf?.count("spatialOutputPixels",(right-x).toLong()*n)
                            perf?.count("spatialCalls",1)
                            val tile=ExportPerf.measure(perf,"tileAlloc") {
                                if(!reuseCpu)IntArray(tw*th)
                                else scratch?.takeIf{it.size==tw*th} ?: IntArray(tw*th).also {
                                    if(l==x-pad&&r==right+pad)scratch=it
                                }
                            }
                            ExportPerf.measure(perf,"javaPixelCopy") { readPrimary(bands,tile,l,r,top,bottom) }
                            val out=ExportPerf.measure(perf,"spatialJni") {
                                if(nativeStats!=null) SpatialNative.neighborhoodTimed(if(recovery49)0L else gpu,tile,tw,th,w,h,l,top,x-l,y-top,right-x,n,
                                    detail.denoise,detail.colorNoise,detail.dehaze,detail.clarity,detail.texture,detail.sharpness,1f,nativeStats)
                                else SpatialNative.neighborhood(tile,tw,th,w,h,l,top,x-l,y-top,right-x,n,
                                    detail.denoise,detail.colorNoise,detail.dehaze,detail.clarity,detail.texture,detail.sharpness,1f,null)
                            }
                            if(nativeStats!=null)for(i in nativeStats.indices)perf?.time(nativeLabels[i],nativeStats[i])
                            for(j in 0 until n)out.copyInto(pix,j*w+x,j*(right-x),(j+1)*(right-x))
                        }
                        Bitmap.createBitmap(pix,w,n,Bitmap.Config.ARGB_8888)
                    }
                    central=coarse
                    gpuPost=if(color!=null&&color.hasPost) {
                        if(color.reference&&maskRef==null)maskRef=takeRows(bands,y,n,false)
                        ExportPerf.measure(perf,"gpuColorPostOuter") { color.post(coarse,maskRef,y,pixels) }
                    } else false
                    if(!gpuPost) {
                        val start192=trial145?.span192?.clock()?:0L
                        val display=ExportPerf.measure(perf,"curveColor") { develop(coarse,!borrowed(coarse)) }.also { final=it }
                        trial145?.span192?.develop(start192,n)
                        display.getPixels(pixels,0,w,0,0,w,n)
                        if(recipe.photoLocal.masks.any { it.affectsPixels }){
                            val ref=maskRef ?: if(recovery49)
                                geometricReference49(localMasks,display){takeRows(bands,y,n,false).also{maskRef=it}}
                                else takeRows(bands,y,n,false).also{maskRef=it}
                            ExportPerf.measure(perf,"localMask") { requireNotNull(applyMask)(pixels,ref,y) }
                        }
                    }
                    }
                    }
                    val gpuOptical=gpuPost&&colorGpu?.optical==true
                    if(gpuOptical)perf?.count("gpuOpticalBands",1)
                    if(glow!=null&&!gpuOptical){
                        val original=maskRef ?: takeRows(bands,y,n,false).also{maskRef=it}
                        val reference=IntArray(pixels.size)
                        original.getPixels(reference,0,w,0,0,w,n)
                        ExportPerf.measure(perf,"openEmulsionPixels") { glow.row(pixels,reference,y) }
                    }
                    if(!gpuPost||glow!=null&&!gpuOptical)ExportPerf.measure(perf,"finishPixels") { finish(pixels,y) }
                    val cropMark=System.nanoTime()
                    val cropped=cropBand(pixels,w,n,b.x,b.width,recipe.photoCrop.flipX,recipe.photoCrop.flipY)
                    perf?.time("packCropWall",System.nanoTime()-cropMark)
                    trial145?.span192?.body(renderBandMark)
                    renderFrame(encoder,cropped,row,n)
                    meter47?.rows(row+n,b.height)
                } finally {
                    listOfNotNull(final,central,maskRef).distinct().forEach {
                        if(!borrowed(it)&&!it.isRecycled)it.recycle()
                    }
                    if(!keepHalo)bands.forEach{it.close()}
                    perf?.time("renderBandTotalWall",System.nanoTime()-renderBandMark)
                }
            }
            meter47?.stage("完成 JPEG 编码")
            if(slot!=null)for(row in slot.dst.bottom until outHeight step rows) {
                checkpoint();renderFrame(encoder,null,row,min(rows,outHeight-row))
            }
            checkpoint()
            direct229?.finish()
            trial145?.span192?.finishing()
            encoder.finish()
            meter242
        }
        trial145?.span192?.complete()
        report242?.report()
        perf?.timed124("renderAndEncodeLoopWall",loopMark)
        } finally {
            // Join the last JNI decode even during cancellation before the
            // enclosing use releases session, source window, and staged lease.
            // A failed post, abandoned input or cancellation can leave one
            // repaired image outstanding. Drain it before releasing the guide.
            try{
                spool75?.let { it.close(); Log.i("NLinkRaw12Default","SPOOL75 "+it.summary()) }
            }finally{try{repair20?.close()}finally{tone20?.close()}}
            nextSource18?.close()
            try {LocalBandGpu.stop(localGpu,perf)}finally{localLease?.close()}
            try {
            ahead?.close()
            cache.values.forEach{it.close()}
            resident?.stop()?.let { m ->
                listOf("gpuResidentInit","gpuResidentUpload","gpuResidentH","gpuResidentVV","gpuResidentFence","gpuResidentRead")
                    .forEachIndexed { i,k -> perf?.time(k,m[i]) }
                listOf("gpuResidentFeeds","gpuResidentRenders","gpuResidentFailures","gpuResidentInPixels","gpuResidentOutPixels","gpuResidentGpuBytes")
                    .forEachIndexed { i,k -> perf?.count(k,m[i+6]) }
            }
            val mColor=colorGpu?.stop()
            if(mColor!=null) {
                listOf("gpuColorInit","gpuColorUpload","gpuColorSubmit","gpuColorFence","gpuColorRead").forEachIndexed { i,k -> perf?.time(k,mColor[i]) }
                listOf("gpuColorBaseBands","gpuColorPostBands","gpuColorFailures","gpuColorPixels","gpuColorUploadBytes",
                    "gpuColorReadBytes").forEachIndexed { i,k -> perf?.count(k,mColor[i+5]) }
                perf?.time("gpuColorNativeCopy",mColor[11])
            }
            if(gpu!=0L){
                val m=SpatialNative.closeExportGpu(gpu)
                listOf("gpuInit","gpuUpload","gpuSubmit","gpuCompletion","gpuRead","clarityCpuFallback").forEachIndexed { i,label -> perf?.time(label,m[i]) }
                listOf("gpuTiles","gpuFailures","gpuInputPixels","gpuOutputPixels").forEachIndexed { i,label -> perf?.count(label,m[i+6]) }
            }
            }finally{
                try{windowEngine15?.close()}finally{windowTone15?.close();gpuLease?.close()}
            }
        }
        perf?.time("renderSourceTotalMonoWall",System.nanoTime()-sourceMono)
        perf?.time("renderSourceTotalBootWall",android.os.SystemClock.elapsedRealtimeNanos()-sourceBoot)
        perf?.time("renderSourceOwnerThreadCpu",(android.os.SystemClock.currentThreadTimeMillis()-sourceCpu)*1_000_000L)
        Log.i("NLinkRenderBudget",(if(rawFull)"raw-graph" else "jpeg-stream")+" upright="+w+"x"+h+" output="+outWidth+"x"+outHeight+
            " orientation="+orientation+" rows="+rows+" halo="+pad+" heapMax="+Runtime.getRuntime().maxMemory()+
            " heapRemaining="+heap+" budget="+workingBudget.peakBytes+
            " elapsedMs="+(android.os.SystemClock.elapsedRealtime()-startTime))
        if(com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview" && rawFull && !adaptiveExact &&
            recipe.color.develop.mixer.any { it!=DevelopHsl() })
            Log.i("NLinkNikonRaw","RAW225 reserved="+memo225+" planned="+(workingBudget.peakBytes+extra)+
                " heap="+heap+" hits="+hits225+" total="+(hits225+misses225))
        if(exact191!=null)Log.i("NLinkNikonRaw",exact191.report())
        tail192?.let{ Log.i("NLinkNikonRaw",it.report()) }
        return Size(outWidth,outHeight)
        }catch(failure:Throwable){
            // Idempotent close. Never replace a cancellation or a whole-ticket retry.
            try{direct229?.close()}catch(cleanup:Throwable){if(cleanup!==failure)failure.addSuppressed(cleanup)}
            try{tail192?.discard242()}catch(cleanup:Throwable){if(cleanup!==failure)failure.addSuppressed(cleanup)}
            throw failure
        }finally{try{direct229?.close();tail192?.close()}finally{guideTone?.close();trial145?.report()}}
    }
}

/** Debug-only experiment. Opt-in never affects a recipe, ticket or non-PNG route. */
internal object PngPolicy134 {
    fun plan(trace:ExportPerf.Trace?, w:Int,h:Int,spare:Long,
             budget:()->Boolean=ExportPressure::allowRawOverlap101):PngPlan134.Report? {
        if(trace?.value("pngAdaptive134")!=1L)return null
        if(trace.value("pngHuff101")==1L || !PngPlan134.eligible(w,h,spare) || !budget()){
            trace.count("pngAdaptive134Declined",1)
            return null
        }
        trace.maximum("pngAdaptive134Budget",PngPlan134.BUDGET)
        return PngPlan134.Report { stats ->
            trace.count("pngAdaptive134Active",1)
            trace.count("pngAdaptive134High",stats.high.toLong())
            trace.count("pngAdaptive134Low",stats.low.toLong())
            trace.count("pngAdaptive134Switch",stats.switches.toLong())
            trace.count("pngAdaptive134Skipped",stats.skipped.toLong())
            trace.count("pngAdaptive134Sampled",stats.sampled)
            trace.count("pngAdaptive134ProbeNs",stats.nanos)
        }
    }
}
