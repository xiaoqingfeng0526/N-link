package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentValues
import com.nikonlink.app.BuildConfig
import org.nlink.portrait.Htp14
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import com.nikonlink.app.camera.gallery.PhotoOrientation
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.PreviewShareExporter
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Preview and publication use the same recipe, EXIF orientation and canvas geometry. */
class FinishIo(private val context: Context) {
    init { StudioFonts.register(context); SpatialDevelop.register(context.assets); NikonOptics.register(context.assets); ExportPressure.connect(context) }
    val assets = File(context.filesDir, "finish-assets")
    private val resolver = context.contentResolver
    /** Optional retained original, not the edited output. Re-adopt only one exact app-owned row. */
    @Suppress("DEPRECATION")
    internal fun publishCapturedOriginal(e:CaptureSourceJournal11.Entry,checkpoint:()->Unit):Uri {
        check(e.publicOriginal)
        val download=e.destination==com.nikonlink.app.shared.common.AppSettings.SAVE_PATH_DOWNLOAD
        val root=(if(download)android.os.Environment.DIRECTORY_DOWNLOADS else android.os.Environment.DIRECTORY_DCIM)+"/N-Link/"
        val collection=if(download)MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val name=e.name.substringBeforeLast('.').take(92)+"_original_"+e.receipt.take(20)+"."+(if(e.raw)"NEF" else "JPG")
        val projection=arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.IS_PENDING)
        val display=MediaStore.MediaColumns.DISPLAY_NAME
        val rel=MediaStore.MediaColumns.RELATIVE_PATH
        val owner=MediaStore.MediaColumns.OWNER_PACKAGE_NAME
        val previous=checkNotNull(resolver.query(MediaStore.setIncludePending(collection),projection,
            "$display=? AND $rel=? AND $owner=?",arrayOf(name,root,context.packageName),null)){"无法核对原件记录，请稍后重试"}.use{ c->
            if(!c.moveToFirst())null else {
                val row=android.content.ContentUris.withAppendedId(collection,c.getLong(0)) to (c.getInt(1)!=0)
                check(!c.moveToNext()){"收件记录关联多份已保存原件；未重复发布"}
                row
            }
        }
        if(previous!=null&&!previous.second){
            val d=java.security.MessageDigest.getInstance("SHA-256")
            var total=0L
            checkNotNull(resolver.openInputStream(previous.first)).use { input->
                val block=ByteArray(128*1024)
                while(true){checkpoint();val n=input.read(block);if(n<0)break;if(n==0)throw java.io.IOException("原件回读中断");d.update(block,0,n);total+=n}
            }
            check(total==e.bytes&&d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==e.sha){"已保存原件内容已变；未覆盖"}
            return previous.first
        }
        checkpoint()
        val proposed=ContentValues().apply{
            put(display,name);put(rel,root)
            put(MediaStore.MediaColumns.MIME_TYPE,if(e.raw)"image/x-nikon-nef" else "image/jpeg")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val dest=previous?.first?:checkNotNull(resolver.insert(collection,proposed)){"无法预留相册原件"}
        val id=android.content.ContentUris.parseId(dest)
        val pending=MediaStore.MediaColumns.IS_PENDING
        val where="_id=? AND $pending=? AND $owner=? AND $rel=?"
        val pins=arrayOf(id.toString(),"1",context.packageName,root)
        fun ownedPending():String?=resolver.query(MediaStore.setIncludePending(dest),
            arrayOf("_id",pending,owner,rel,display),null,null,null)?.use{ c->
            if(c.moveToFirst() && c.getLong(0)==id && c.getInt(1)==1 &&
                c.getString(2)==context.packageName && c.getString(3)==root)c.getString(4) else null
        }
        var committed=false
        try{
            check(ownedPending()==name){"相册原件预留已变化，未覆盖"}
            checkNotNull(resolver.openOutputStream(dest,"rwt")).use{ out->
                e.source.inputStream().use{ input->
                    val b=ByteArray(128*1024);var copied=0L
                    while(true){checkpoint();val n=input.read(b);if(n<0)break;if(n==0)throw java.io.IOException("原件写入中断");out.write(b,0,n);copied+=n}
                    check(copied==e.bytes){"原件写盘尺寸不符"}
                }
            }
            checkpoint()
            check(resolver.update(dest,ContentValues().apply{put(pending,0)},where+" AND $display=?",pins+name)==1){"相册未确认原件发布"}
            committed=true
            return dest
        }finally{
            // A lost update reply can mean the original is already visible.
            // Never delete an earlier reservation or a published row.
            if(!committed && previous==null)runCatching{
                ownedPending()?.let{ actual->resolver.delete(dest,where+" AND $display=?",pins+actual) }
            }
        }
    }

    internal val editorProxy by lazy { EditorProxyStore(context) }
    /** Caller owns the closeable session. Null means retain the existing proxy. */
    internal fun openEditorRaw139(photo:Uri,input:Decoded,recipe:FinishRecipe,original:Boolean,
                                   checkpoint:()->Unit):EditorRawSession139? =
        EditorRawSession139.open(photo,input,recipe,original,checkpoint) {
            EditorRawReader138.open(context,input,checkpoint)
        }

    internal fun editorPreviewSource(uri:Uri,name:String,recipe:FinishRecipe,grid18:EditorGrid18?=null,checkpoint:()->Unit):Decoded {
        // Only receipt-bearing private NEFs take this route. The verified temporary
        // snapshot has a different path and cannot recursively enter this branch.
        if(uri.scheme=="file" && uri.path?.let{File(it)}?.let{it.name=="origin.nef" &&
            it.parentFile?.parentFile==File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)}==true) {
            return EditorRawReader138.previewCapture(context,this,uri,recipe,checkpoint)
        }
        val input=editorPreviewSourceCore139(uri,name,recipe,grid18,checkpoint)
        // The resolver may have learned the NEF suffix from its MIME or display name.
        // A legacy cached proxy may retain only the embedded source description.
        if(input.rawPreview==null && (input.photo.filename.endsWith(".nef",true) ||
            input.sourceDescription.startsWith("内嵌 JPEG（非 RAW）"))) {
            input.bitmap.recycle()
            checkpoint()
            error(EditorRawReader138.EMBEDDED140)
        }
        return input
    }

    /** The capture owner checks grant and SHA again before deciding whether this
     * staged decode can be handed to the editor. Never serve it directly to UI. */
    internal fun stagedPreview140(stage:EditorRawStage,key:String,recipe:FinishRecipe,checkpoint:()->Unit):Decoded =
        editorPreviewSourceCore139(Uri.fromFile(checkNotNull(stage.current(key))),"origin.nef",recipe,null,checkpoint)

    private fun editorPreviewSourceCore139(uri:Uri,name:String,recipe:FinishRecipe,grid18:EditorGrid18?,checkpoint:()->Unit):Decoded =
        EditorOpenTelemetry.track(uri) {
            fun open(experiment:EditorGrid18?)=editorProxy.openEditor153(uri,name,recipe,checkpoint,experiment) { rawProxy,stage ->
                decode(uri,name,recipe,true,null,checkpoint,preGrid18=rawProxy,editorStage=stage)
            }
            if(grid18==null || !EditorGrid18.eligible(recipe) ||
                !(name.endsWith(".jpg",true)||name.endsWith(".jpeg",true)))open(null)
            else try{
                open(grid18)
            }catch(_:EditorGrid18.Reject){
                grid18.discard()
                checkpoint()
                open(null)
            }catch(_:OutOfMemoryError){
                grid18.discard()
                checkpoint()
                open(null)
            }
        }
    internal data class Decoded(
        val bitmap: Bitmap, val photo: FinishPhoto, val timestamp: String?,
        val scale: Float, val warning: String, val limit: Int,
        val rawPreview: NikonRaw.Preview? = null, val rawDeveloped: Boolean = false,
        val sourceDescription: String = "",
        val optics: OpticsCalibration? = null,
        val sourceUri:Uri?=null, val sourceWidth:Int=bitmap.width, val sourceHeight:Int=bitmap.height,
        val originalOrientation:Int=1,
        val editorSourceSha:String?=null,val editorOffline:Boolean=false,
        val editorRawInfo:EditorRawInfo?=null,
    )

    internal data class EditorRawInfo(val bits:Int,val libRawFlip:Int,val wb:DoubleArray,val cameraMatrix:FloatArray?)

    /** Check manual document metadata only after the visible receipt recovery path.
     * A concrete name is still required for camera roles. Never rename the frozen
     * job or its reserved row. The renderer must separately decode actual RAW bytes. */
    internal fun admitStill139(recipe:FinishRecipe, source:Uri, offered:String, quick:Boolean, automatic:Boolean){
        OutputHold154.guard(recipe)
        if(recipe.export.format!=StillFormat129.PNG)return
        val input=if(!automatic && !quick && source.scheme=="content" && !offered.endsWith(".nef",true))
            resolveSourceName(source,offered,exactMime=true) else offered
        recipe.checkStill129(input,quick,automatic)
    }

    private fun resolveSourceName(uri:Uri,offered:String,exactMime:Boolean=false):String {
        if(offered.endsWith(".nef",true))return offered
        val mime=runCatching{resolver.getType(uri)}.getOrNull()
        val rawMime=when(mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)){
            "image/x-nikon-nef","image/nikon-nef","image/x-nef" -> true
            else -> !exactMime && mime?.contains("nikon-nef",true)==true
        }
        if(!rawMime&&offered.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)
                in setOf("jpg","jpeg","png","heic","heif","webp","bmp","tiff"))return offered
        val provider=runCatching{resolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0)else null
        }}.getOrNull().orEmpty()
        if(provider.endsWith(".nef",true))return provider
        if(rawMime)return offered.ifBlank{"NLink-photo"}.substringBeforeLast('.')+".NEF"
        return offered.ifBlank{provider}
    }

    private fun decode(uri: Uri, offeredName: String, recipe: FinishRecipe, preview: Boolean, captured: Long?,
                       checkpoint: () -> Unit = {}, editorEdge:Int=1280,prepared:NikonRaw.FullGraphP6?=null,
                       onHalfStage26:((NikonRaw.Info,Boolean)->Unit)?=null,
                       alignGrid17:Boolean=false,preGrid18:Boolean=false,editorStage:EditorRawStage?=null): Decoded {
        require(editorEdge in 1280..2560)
        val name=resolveSourceName(uri,offeredName)
        val nef = name.endsWith(".nef", true)
        if(preGrid18 && (nef || !preview || editorEdge!=EditorGrid18.EDGE))throw EditorGrid18.Reject()
        // Reached only on an actual editor miss, including disabled proxy caching.
        // A public descriptor can change between opens. Freeze the bytes once,
        // before EXIF, probe, decode and any camera-reference extraction.
        val public151=if(nef && preview && uri.scheme=="content" && editorStage!=null)
            editorStage.captureVerified151(uri.toString(),context.cacheDir,checkpoint){
                EditorOpenTelemetry.stream(requireNotNull(resolver.openInputStream(uri)){"无法读取 NEF 原件"},
                    EditorOpenTelemetry.Phase.RAW_STAGING)
            } else null
        val digest151=if(public151!=null)checkNotNull(editorStage).digest151(uri.toString())else null
        fun open(): InputStream = EditorOpenTelemetry.stream(
            public151?.inputStream() ?: requireNotNull(resolver.openInputStream(uri)) { "无法读取原片" },
            EditorOpenTelemetry.Phase.JAVA_DECODE)
        val exif = runCatching { open().use { ExifInterface(it) } }.getOrNull()
        val correctedCopy=exif?.getAttribute(ExifInterface.TAG_USER_COMMENT).orEmpty().let {
            it.startsWith("N-Link Studio ")&&it.contains("[OPTICS_APPLIED_V1]")
        }
        val optics = if(correctedCopy)null else NikonOptics.find(OpticsFacts.read(exif))
        fun timestamp() = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)
            ?: captured?.let { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(it)) }
        fun details(time: String?) = FinishPhoto(exif?.let { ExportFrame.readExif(it) }
            ?: ExportFrame.ExifSummary(null, null, null, null, null, null),
            time.orEmpty().take(10).replace(':','-'), name, time.orEmpty().drop(11).take(8))
        var embeddedReason = ""
        if (nef) try {
            val firstRead12=ExportPerf.current()
            val sensor = ExportPerf.measure(firstRead12,"raw12DraftHeaderProbeWall") { NikonRaw.probeSource(context,uri,editorStage,checkpoint) }
            if(preview)firstRead12?.count("raw12DraftHeaderProbes",1)
            val source = recipe.export.sizeMode == SizeMode.SOURCE
            val constrained = source && !rawSourceFits(sensor.width, sensor.height, recipe)
            val longest = maxOf(sensor.width,sensor.height)
            val full = minOf(longest, if (source && !constrained) 8256 else 2560)
            val limit = if (preview) minOf(full,editorEdge) else full
            val (cw,ch) = recipe.photoCrop.size(sensor.width,sensor.height)
            val canvas = FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),cw,ch)
            val need = (longest * minOf(1.0, limit.toDouble()/maxOf(cw,ch,canvas.width,canvas.height)))
                .roundToInt().coerceAtLeast(1)
            if (!preview&&source&&(constrained||longest>8256||need<longest))
                error("当前 RAW 配方无法通过完整分带，也无法在内存中保留原尺寸；请明确选择较小档位。原片未改。")
            val native = ExportPerf.measure(firstRead12,if(preview)"raw12DraftReadWall" else "raw12LegacyReadWall"){
                if(preview)firstRead12?.count("raw12DraftReadAttempt",1)
                NikonRaw.read(context,uri,need.coerceAtMost(if (constrained) limit else 8256),
                    preview,recipe.color.adjust.basic,recipe.color.rawDevelop,checkpoint,prepared,
                    halfSensor26=sensor,onHalfStage26=onHalfStage26,editorStage=editorStage)
            }
            if(preview)firstRead12?.count("raw12DraftReadSuccess",1)
            val time = timestamp()
            val bits = if (sensor.bps > 0) sensor.bps.toString() + "-bit · " else ""
            return Decoded(native.bitmap,details(time),time,limit.toFloat()/full,
                if (constrained) "原尺寸 RAW 超出当前预算，已降至社交档" else "",limit,native.preview,!preview,
                "原始 NEF · " + bits + sensor.width + " × " + sensor.height + " · LibRaw" +
                    (native.reference?.let { " · " + it } ?: ""), optics,uri,sensor.width,sensor.height,
                exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION,1)?.takeIf{it in 1..8}?:1,
                editorSourceSha=digest151,
                editorRawInfo=EditorRawInfo(native.info.bps,native.info.flip,native.info.whiteBalance,native.info.matrix))
        } catch (changed: EditorRawStage.SourceChanged) {
            throw changed
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (cancelled: InterruptedException) {
            throw cancelled
        } catch (e: Exception) {
            checkpoint()
            if (!preview) throw IllegalStateException("原始 NEF 未能显影：" + e.message, e)
            if(public151!=null)throw IllegalStateException(EditorRawReader138.EMBEDDED140,e)
            embeddedReason = e.message.orEmpty()
        }
        val embedded = if (nef) NefEmbeddedPreview.extract(context, uri) else null
        if (nef) require(embedded != null) { "原始 NEF 未能显影，且没有内嵌 JPEG：" + embeddedReason }
        fun read(opts: BitmapFactory.Options): Bitmap? =
            if (embedded == null) open().use { BitmapFactory.decodeStream(it, null, opts) }
            else BitmapFactory.decodeByteArray(embedded, 0, embedded.size, opts)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(opts)
        val w = opts.outWidth
        val h = opts.outHeight
        require(w in 1..65535 && h in 1..65535) {
            if (nef) "NEF 没有可用的内嵌 JPEG，当前设备也无法解码" else "原片尺寸无效"
        }
        val longest = maxOf(w, h)
        val source = recipe.export.sizeMode == SizeMode.SOURCE
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val projected = RenderMemory.legacy(w,h)
        val fallback = source && longest > 2560 && projected > available
        val full = minOf(longest, if (source && !fallback) 8256 else 2560)
        val limit = if (preview) minOf(editorEdge, full) else full
        val orientation = (if (nef) open().use { PhotoOrientation.read(it) } else null)
            ?: exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)?.takeIf { it in 1..8 }
            ?: embedded?.let { PhotoOrientation.read(it) }
        val swapped = orientation in 5..8
        val fw = ((if (swapped) h else w) * full.toDouble() / longest).roundToInt().coerceAtLeast(1)
        val fh = ((if (swapped) w else h) * full.toDouble() / longest).roundToInt().coerceAtLeast(1)
        val (aw, ah) = recipe.photoCrop.size(fw, fh)
        val plan = FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate), aw, ah)
        // Retain the accepted rendering path for uncropped originals. For a crop, request enough
        // source pixels for the requested output, but never exceed the original or a guarded tier.
        val target = if (recipe.photoCrop.isIdentity || fallback) {
            val ratio = limit.toFloat() / maxOf(full, plan.width, plan.height)
            (full * ratio).roundToInt().coerceAtLeast(1)
        } else {
            (full * minOf(longest.toDouble() / full, limit.toDouble() / maxOf(aw, ah, plan.width, plan.height))).roundToInt()
                .coerceIn(1, if (projected <= available) minOf(longest, 8256) else full)
        }
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        opts.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        val fine = !preview && recipe.export.detailMode == DetailMode.FINE
        while (longest / (opts.inSampleSize * 2) >= target) opts.inSampleSize *= 2
        if (fine && opts.inSampleSize >= 2 && w.toLong() * h * 8 < available / 2) opts.inSampleSize /= 2
        if(preGrid18 && (target!=EditorGrid18.EDGE || opts.outMimeType!="image/jpeg" ||
            !EditorGrid18.geometry(w,h,w/opts.inSampleSize,h/opts.inSampleSize,orientation?:1)))
            throw EditorGrid18.Reject()
        val raw = requireNotNull(read(opts)) { "解码失败" }
        if(preGrid18){
            if(!EditorGrid18.compatible(raw,w,h,orientation?:1)){
                raw.recycle()
                throw EditorGrid18.Reject()
            }
            val time=timestamp()
            return Decoded(raw,details(time),time,limit.toFloat()/full,
                if(fallback)"内存预算不足，已降至社交档" else "",limit,
                sourceDescription=EditorGrid18.ID,optics=optics,sourceUri=uri,
                sourceWidth=if(swapped)h else w,sourceHeight=if(swapped)w else h,originalOrientation=orientation?:1)
        }
        val bitmap = try {
            val scale = minOf(1f, target.toFloat() / maxOf(raw.width, raw.height))
            if(alignGrid17 && preview && !nef) PhotoOrientation.alignedPreview(raw,orientation,scale)
            else PhotoOrientation.apply(raw, orientation, scale)
        } catch (t: Throwable) {
            raw.recycle()
            throw t
        }
        if (raw !== bitmap) raw.recycle()
        val time = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)
            ?: captured?.let { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(it)) }
        val summary = exif?.let { ExportFrame.readExif(it) }
            ?: ExportFrame.ExifSummary(null, null, null, null, null, null)
        val photo = FinishPhoto(summary, time.orEmpty().take(10).replace(':', '-'), name,
            time.orEmpty().drop(11).take(8))
        return Decoded(bitmap, photo, time, limit.toFloat() / full,
            if (fallback) "内存预算不足，已降至社交档" else "", limit,
            sourceDescription = if (nef) "内嵌 JPEG（非 RAW） · " + embeddedReason else "", optics = optics,
            sourceUri=uri,sourceWidth=if(swapped)h else w,sourceHeight=if(swapped)w else h,originalOrientation=orientation?:1)
    }

    internal fun rawSourceFits(width: Int, height: Int, recipe: FinishRecipe): Boolean {
        // Sensor demosaic happens first and is separately capped by NikonRaw's native estimate.
        // Once that allocation is gone, the Java render has a distinct output allocation budget.
        return RenderMemory.raw(width,height,recipe) <= RenderMemory.remainingHeap()
    }

    internal fun corrected(src: Bitmap, decoded: Decoded, recipe: FinishRecipe):Bitmap =
        LensWarp.apply(src,decoded.optics,recipe.photoLocal.optics)

    private fun localColor(src:Bitmap,input:Decoded,recipe:FinishRecipe, colorize:(Bitmap,ColorLayer)->Bitmap):Bitmap {
        val local=recipe.photoLocal
        if(local.neutral)return colorize(src,recipe.color)
        val optical=corrected(src,input,recipe)
        var repaired:Bitmap?=null
        var colored:Bitmap?=null
        var result:Bitmap?=null
        try {
            val base=LocalDevelop.repair(optical,local.repairs).also { repaired=it }
            val global=colorize(base,recipe.color).also { colored=it }
            return LocalDevelop.mask(global,base,local.masks,input.scale).also { result=it }
        } finally {
            listOfNotNull(optical,repaired,colored).distinct().filter { it!==src&&it!==result }.forEach(Bitmap::recycle)
        }
    }

    private fun localRender(input:Decoded, recipe:FinishRecipe,previewNotice:Boolean):Bitmap {
        val colored=localColor(input.bitmap,input,recipe) { b,c -> ColorPipeline.scaled(b,c,input.scale) }
        try { return limit(PreviewShareExporter.renderLayers(colored,recipe,input.photo,assets,input.scale,input.bitmap,previewNotice=previewNotice),input.limit) }
        finally { if(colored!==input.bitmap)colored.recycle() }
    }

    internal fun portraitSession(uri:Uri,name:String,r:FinishRecipe,w:Int,h:Int,orientation:Int,
                                warn:(String)->Unit,checkpoint:()->Unit):PortraitHost.Session? =
        portraitSession12(uri,name,r,w,h,orientation,warn,checkpoint,null,null)
    private fun portraitSession12(uri:Uri,name:String,r:FinishRecipe,w:Int,h:Int,orientation:Int,
                                  warn:(String)->Unit,checkpoint:()->Unit,phase:String?,owned:RawJobSnapshot?,
                                  borrowedNeutral12:Bitmap?=null,previewReuse25:Boolean=false,
                                  skin44:SkinGrade44?=null,verifiedNeutral123:Bitmap?=null):PortraitHost.Session? {
        val layer=r.color.portrait?.takeIf{it.active}?:return null
        require(r.photoLocal.optics.neutral){"Portrait v0.1 does not support lens correction yet"}
        FinishProgress47.current()?.stage("分析人像")
        return PortraitHost.prepare(context,uri,w,h,orientation,layer,
            neutral={verifiedNeutral123?:portraitNeutral(uri,name,checkpoint)},warn,checkpoint,
            exportPhase12=phase,privateDigest12=owned?.verifiedDigest(uri),
            boundSeg12=phase!=null&&ExportPerf.current()?.portraitBoundSeg12==true,
            borrowedNeutral12=borrowedNeutral12,previewReuse25=previewReuse25,skin44=skin44,
            proofRecipe19=if(phase=="AesSeed"&&owned!=null&&ExportPerf.current()?.portrait512ShadowApkPin19!=null)
                FinishJson.fingerprintSha256(r) else null)
    }

    private fun portraitNeutralRecipe12()=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOCIAL))
    private fun portraitNeutral(uri:Uri,name:String,checkpoint:()->Unit):Bitmap {
        val draft=decode(uri,name,portraitNeutralRecipe12(),true,null,checkpoint)
        if(name.endsWith(".nef",true)&&draft.rawPreview==null){
            draft.bitmap.recycle();error("Portrait requires neutral LibRaw; embedded JPEG is not used")
        }
        return draft.bitmap
    }

    private data class AesAnalysisInput(val profile:RawDevelopMode,val gains:BasicAdjust,
        val portrait:PortraitLayer?,val modelGeneration:Long,val crop:PhotoCrop,val raw139:Boolean,
        val precursorRevision:Int=1)

    internal companion object {
        internal fun cachedAes139(sha:String,tail:FinishRecipe,look:AesLook):AesCoefficients? {
            val key=AesAnalysisInput(RawDevelopMode.LINEAR,RawAes139.gains(tail.color.adjust.basic),
                null,0L,tail.photoCrop,true)
            return AesStudent.cached139(sha,key,look)
        }
    }

    private fun aesPortraitEpoch12(recipe:FinishRecipe):Long? =
        if(recipe.color.portrait?.active==true || recipe.color.reshape!=null || recipe.color.skinGuard?.active==true)
            PortraitHost.exportModelGeneration12() else null

    private fun checkAesPortraitEpoch12(expected:Long?) {
        if(expected!=null&&PortraitHost.exportModelGeneration12()!=expected)
            throw PortraitHost.Unavailable(com.nikonlink.portrait.api.Outcome.MODEL_CORRUPT,
                "人像模型在处理过程中已变化，原片保留，请重试。")
    }

    private fun aesEpochCheckpoint12(expected:Long?,checkpoint:()->Unit):()->Unit =
        if(expected==null)checkpoint else {{checkpoint();checkAesPortraitEpoch12(expected)}}

    /** Pure asset/version gate before automatic masks, portrait or other inference. */
    internal fun checkBaseAdmission(r:FinishRecipe,source:Uri?=null,checkpoint:()->Unit={}) {
        val still=r.color.staticBase?.takeIf{it.active}
        val aes=r.color.aes?.takeIf{it.active}
        if(r.color.reshape!=null)ShapeRender48.validate(r)
        if(r.color.skinGuard?.active==true)SkinGrade44.preflight(context,r)
        if(still==null&&aes==null)return
        if(r.export.ultraHdr)throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,
            "照片底色仅验证 SDR sRGB。请手动选择 SDR 或明确关闭底色；未自动改变导出格式。")
        if(still!=null&&aes!=null)throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,
            "不能同时应用历史静态底色和智能底色；请明确选择其中一种。")
        if(still!=null){
            StaticColorAssets.read(assets,still)
            if(source!=null&&still.scope==StaticBaseScope.SOURCE&&PortraitHost.digest(context,source,checkpoint)!=still.sourceDigest)
                throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"历史色表不属于当前原片版本；票据已暂停。")
        }
        if(aes!=null) AesStudent.verify(context,aes)
    }

    private val pickup198=Pickup198()

    internal fun liveAes(input:Decoded,r:FinishRecipe,checkpoint:()->Unit):AesCoefficients? {
        if(r.color.aes?.active!=true)return null
        val u=requireNotNull(input.sourceUri)
        return prepareBase(u,input.photo.filename,r,input.editorSourceSha,checkpoint)?.prediction
    }

    internal fun analyzeAes(uri:Uri,name:String,r:FinishRecipe,checkpoint:()->Unit) {
        require(r.color.aes?.active==true)
        prepareBase(uri,name,r,null,checkpoint)
    }

    // A fresh writer belongs to exactly one claimed StudioJob in the overlap drain.
    internal var stage94:Stage94<PortraitTicketField>?=null

    /** Only prepare data detached by the existing AesSeed export path. No early
     * Aes prediction or preview memo, no model/session transfer or GPU render. */
    internal fun prepare94(job:com.nikonlink.app.shared.data.StudioJob,check94:()->Unit):PortraitTicketField? {
        fun skip(reason:String):PortraitTicketField? {
            Log.i("NLinkRaw12Default","PREP96 skip="+reason)
            return null
        }
        if(!job.automatic || job.destination.isNotBlank() || CaptureVersions11.quick(job.ticket))return skip("route")
        val r=job.value()
        val layer=r.color.portrait?.takeIf { it.active && !it.nativeTexture }?:return skip("layer")
        if(r.color.aes?.active!=true || r.color.reshape!=null || r.color.skinGuard?.active==true ||
            r.automaticMasks.isNotEmpty() || !RenderMemory.plain(r) || r.export.ultraHdr ||
            r.export.sizeMode!=SizeMode.SOURCE || File(context.cacheDir,"portrait79-legacy").isFile ||
            File(context.cacheDir,"all-seg25").isFile)return skip("recipe")
        val uri=Uri.parse(job.source)
        if(uri.scheme!="file" || !uri.authority.isNullOrEmpty() || uri.query!=null || uri.fragment!=null)return skip("uri")
        val file=uri.path?.let(::File)?:return skip("path")
        val journal=File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)
        val parent=file.parentFile
        if(file.name!="origin.jpg" || parent==null || parent.parentFile!=journal ||
            !java.nio.file.Files.isRegularFile(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
            java.nio.file.Files.isSymbolicLink(parent.toPath()) ||
            java.nio.file.Files.isSymbolicLink(journal.toPath()) ||
            file.canonicalFile.parentFile?.parentFile!=journal.canonicalFile || file.length()==0L)return skip("file")
        check94()
        verifyPlainJpeg52(uri,job.name)
        checkBaseAdmission(r,uri,check94)
        val epoch=PortraitHost.exportModelGeneration12()
        val checked=aesEpochCheckpoint12(epoch,check94)
        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        file.inputStream().use { BitmapFactory.decodeStream(it,null,options) }
        if(options.outMimeType!="image/jpeg" || options.outWidth<=0 || options.outHeight<=0 ||
            options.outWidth.toLong()*options.outHeight>100_000_000L)return skip("bounds")
        // Match decode() and the full JPEG renderer when EXIF defines no orientation.
        val angle=file.inputStream().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,0) }
            .takeIf { it in 1..8 } ?: 1
        val w=if(angle in 5..8)options.outHeight else options.outWidth
        val h=if(angle in 5..8)options.outWidth else options.outHeight
        checked()
        val started=System.nanoTime()
        portraitSession12(uri,job.name,r,w,h,angle,{},checked,"AesSeed",null).use { owned ->
            checked()
            val moved=owned?.copyNoFaceForTicket(epoch,checked)?:owned?.detachSparse()?.first?:return skip("field")
            Log.i("NLinkRaw12Default","STAGE94 prepared source="+moved.frame.sourceSha256.take(16)+" ns="+(System.nanoTime()-started)+" at="+System.nanoTime())
            return PortraitTicketField(uri.toString(),layer,epoch,moved)
        }
    }

    private fun claimSeed94(uri:Uri,identity:String,layer:PortraitLayer,epoch:Long,d:Decoded):PortraitHost.Session? {
        val seed=stage94?.take()?:return null
        val frame=seed.session.frame
        if(seed.uri!=uri.toString() || seed.layer!=layer || seed.modelGeneration!=epoch ||
            frame.sourceSha256!=identity || frame.width!=d.sourceWidth || frame.height!=d.sourceHeight ||
            frame.originalExifOrientation!=d.originalOrientation || ExportPerf.current()?.portraitBoundSeg12==true ||
            File(context.cacheDir,"portrait79-legacy").isFile || File(context.cacheDir,"all-seg25").isFile){
            seed.close()
            return null
        }
        ExportPerf.current()?.count("portraitStage94Consumed",1)
        return seed.session
    }

    private fun prepareBase(uri:Uri,name:String,r:FinishRecipe,sourceSha:String?,checkpoint:()->Unit,
                            reuseExportPortrait:Boolean=false,ownedRaw12:RawJobSnapshot?=null,
                            isExport12:Boolean=false,product12:Boolean=false,
                            publicOwner156:PublicRaw150?=null,
                            previewOwner24:PreviewLayers?=null,
                            shapeSession52:PortraitHost.Session?=null,
                            shapeSkin53:SkinGrade44?=null,
                            onSeed199:((Pickup198.Proof)->Unit)?=null,
                            onVerifiedNeutral12:((Int,Int)->Unit)?=null,
                            onHalfStage26:((NikonRaw.Info,Boolean)->Unit)?=null):BaseColorRuntime.Prepared? {
        val still=r.color.staticBase?.takeIf{it.active}
        val aes=r.color.aes?.takeIf{it.active}
        val skin44=shapeSkin53?:if(r.color.skinGuard?.active==true){
            val name44=resolveSourceName(uri,name)
            if(r.color.portrait?.nativeTexture==true)verifyPlainJpeg52(uri,name44)
            val identity44=sourceSha?:PortraitHost.digest(context,uri,checkpoint)
            SkinGrade44.prepare(context,uri,name44,r,identity44,previewOwner24?.skin44,checkpoint,isExport52=isExport12){
                decode(uri,name44,portraitNeutralRecipe12(),true,null,checkpoint)
            }.also { previewOwner24?.skin44=it }
        }else null
        if(still==null&&aes==null)return skin44?.let { guard ->
            BaseColorRuntime.Prepared(null,null,checkpoint).also { it.skin44=guard }
        }
        if(r.export.ultraHdr||still!=null&&aes!=null)checkBaseAdmission(r)
        if(still!=null){
            val verified=StaticColorAssets.read(assets,still)
            if(still.scope==StaticBaseScope.SOURCE&&(sourceSha?:PortraitHost.digest(context,uri,checkpoint))!=still.sourceDigest)
                throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,
                    "此历史底色的原片版本已改变。已保留配方与票据；请选择正确原片或明确更换底色。")
            return BaseColorRuntime.Prepared(verified,null,checkpoint).also { it.skin44=skin44 }
        }
        val look=requireNotNull(aes)
        AesStudent.verify(context,look)
        require(look.strength in 0f..1f&&look.localStrength in 0f..1f)
        val color=r.color
        val portrait=color.portrait?.takeIf{it.active}
        // Aes predicts from the same neutral upright, retouched proxy as preview.
        // Native smoothing is applied separately on full-resolution source tiles.
        val nativeGuard52=portrait?.nativeTexture==true && (skin44!=null || r.color.reshape!=null) && r.export.sizeMode==SizeMode.SOURCE
        if(!r.photoLocal.optics.neutral||r.photoLocal.repairs.isNotEmpty()||
            (portrait?.nativeTexture==true && !nativeGuard52))
            throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,
                "智能底色尚不能验证镜头几何、修复或原尺度美颜的前置像素。未生成缺少效果的副本。")
        // Just constructed skin fields already validated the input after neutral decoding.
        // Other inputs keep their independent content hash; no reuse across tickets.
        val identity=sourceSha?:skin44?.info?.first?:PortraitHost.digest(context,uri,checkpoint)
        val nameForDecode=resolveSourceName(uri,name)
        val raw=nameForDecode.endsWith(".nef",true)
        val b=color.adjust.basic
        val rawGains=if(raw)RawAes139.gains(b) else BasicAdjust()
        val epoch12=aesPortraitEpoch12(r)
        val checked12=aesEpochCheckpoint12(epoch12,checkpoint)
        // A memo hit may skip preparation altogether. Isolate CPU from the strict
        // RGB ticket, and reject a wrapped HTP failure before memo.obtain commits.
        val strict190=BuildConfig.NLINK_RGB_HTP190 && isExport12 && raw && portrait!=null &&
            Htp14.strictActive190()
        val studentCheck190=if(!strict190)checked12 else {{
            checked12()
            PortraitRoute190.requireHealthy(Htp14.strictActive190(),Htp14.failed190())
        }}
        val key=AesAnalysisInput(color.rawDevelop,rawGains,portrait,epoch12?:0L,r.photoCrop,raw,
            if(strict190 && Htp14.pinned216())4 else if(strict190 && Htp14.contexts197())3 else PortraitRoute190.revision(strict190))
        fun pinCapture149(draftRecipe12:FinishRecipe)=if(isExport12 && raw && portrait!=null && !portrait.nativeTexture &&
            !product12 && !reuseExportPortrait && ownedRaw12==null && sourceSha==null &&
            skin44==null && !r.export.ultraHdr && r.export.sizeMode==SizeMode.SOURCE &&
            draftRecipe12==portraitNeutralRecipe12() && uri.scheme=="file" && uri.authority.isNullOrEmpty() &&
            uri.query==null && uri.fragment==null)uri.path?.let { path ->
                val file=File(path)
                if(uri!=Uri.fromFile(file))null else CaptureSourceJournal11(
                    File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)).pinSeed135(file,identity)
            } else null
        pickup198.checkPressure()
        var offer198:Pickup198.Proof?=null
        var predicted149=false
        var loan158:RawJobSnapshot?=null
        var emptyLoan236=false
        var retained:PortraitTicketField?=null
        val proof143=if(isExport12 && raw)FinishProgress47.current()?.proof143 else null
        val parameters=try{AesStudent.prepare(context,identity,key,look,studentCheck190){
            predicted149=true
            proof143?.supplier()
            // One deterministic, upright source analysis view shared by UI and export. No photographic look has been applied.
            val draftRecipe12=FinishRecipe(color=ColorLayer(rawDevelop=color.rawDevelop))
            // A plain captured NEF only. Do not stage, lock a producer or depend on a
            // diagnostic build. The lookup lives inside the Aes cache-miss callback.
            val capture135=pinCapture149(draftRecipe12)
            // Only on a prediction miss. A preview can outlive a source URI replacement.
            val stamp139=if(raw && sourceSha!=null && !isExport12 && uri.scheme=="content")
                editorProxy.revisionToken138(uri) else null
            // Only the fresh, exact worker may send its own verified neutral
            // decode to both analysis consumers. Never consume the UI bitmap.
            val id198=if(onSeed199!=null && previewOwner24!=null && epoch12!=null &&
                !isExport12 && !reuseExportPortrait && ownedRaw12==null &&
                raw && sourceSha!=null && uri.scheme=="content" && skin44==null &&
                draftRecipe12==portraitNeutralRecipe12() &&
                previewOwner24.canSeed199(uri,nameForDecode,identity,epoch12) &&
                context.cacheDir.usableSpace >= ((560L + 256L) shl 20))
                Pickup198.proof(context,uri.toString(),identity,r,epoch12) else null
            val seed199=id198!=null
            if(seed199)pickup198.discard()
            val lease199=if(seed199)EditorRawStage(uri.toString(),identity)else null
            val d=lease199.use{stage->
                decode(uri,nameForDecode,draftRecipe12,true,null,checked12,
                    onHalfStage26=if(isExport12&&ownedRaw12!=null&&portrait!=null)onHalfStage26 else null,
                    editorStage=stage)
            }
            var srgb:Bitmap?=null
            var delivered:Bitmap?=null
            var retainedDraft123=false
            try{
                if(raw&&d.rawPreview==null)throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,
                    "NEF 未真实显影，拒绝让嵌入 JPEG 决定智能底色。")
                if(d.bitmap.colorSpace?.isSrgb!=true||(android.os.Build.VERSION.SDK_INT>=34&&d.bitmap.hasGainmap()))
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,"智能底色需要已正常解码的 SDR sRGB；HDR 增益图不会被静默丢弃。")
                // A cache miss opens the JPEG again. Reject a replacement before the
                // supplier returns pixels and AesPredictionMemo12 stores them under the old SHA.
                if(seed199){
                    // Unlike a direct provider FD, this frame is from the very bytes
                    // hashed against the active editor identity. Keep requireCurrent
                    // below, after the independent PortraitHost hash and analysis.
                    val frame=d.rawPreview
                    if(frame==null || frame.camera!=null || d.sourceUri!=uri || d.editorSourceSha!=identity ||
                        d.bitmap.isRecycled || frame.width!=d.bitmap.width || frame.height!=d.bitmap.height ||
                        d.limit!=minOf(1280,maxOf(d.sourceWidth,d.sourceHeight)))
                        throw EditorRawStage.SourceChanged()
                }else if(!isExport12&&sourceSha!=null&&uri.scheme=="content"){
                    editorProxy.requireCurrent(uri,sourceSha,checked12)
                    if(stamp139!=null && editorProxy.revisionToken138(uri)!=stamp139)
                        throw EditorRawStage.SourceChanged()
                }else if(!isExport12&&raw&&sourceSha!=null&&uri.scheme=="file"&&
                    PortraitHost.digest(context,uri,checked12)!=identity)throw EditorRawStage.SourceChanged()
                val before=d.rawPreview?.render(rawGains,checked12)?:d.bitmap
                srgb=before
                if(seed199 && d.bitmap===before)throw EditorRawStage.SourceChanged()
                // NikonRaw.read preview returns bitmap=frame.render(BasicAdjust()) and the
                // immutable RAW preview. Aes 'before' above may use different EV/WB and
                // is explicitly not the portrait input. Do not borrow without identical
                // develop recipe and live, checksum-attested private source.
                // Only an already acquired, ticket-owned PublicRaw150 snapshot. Never turn
                // a public copy into a capture receipt, a cross-ticket key or a spool permit.
                val public156=publicOwner156!=null && isExport12 && raw && sourceSha!=null &&
                    ownedRaw12!=null && !product12 && !reuseExportPortrait && ExportPerf.current()==null &&
                    RawSpool145.ordinary255 &&
                    portrait!=null && !portrait.nativeTexture && r.color.reshape==null && skin44==null &&
                    r.export.sizeMode==SizeMode.SOURCE && !r.export.ultraHdr && r.color.rawDevelop==RawDevelopMode.LINEAR &&
                    !d.bitmap.isRecycled && PortraitHost.reuse120()==PortraitHost.Reuse120.WARN &&
                    PortraitHost.fits120(8L shl 20,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())
                val neutral12=if(portrait!=null&&isExport12&&raw&&ownedRaw12!=null&&d.sourceUri==uri&&
                    d.rawPreview!=null&&d.bitmap!==before&&draftRecipe12==portraitNeutralRecipe12()&&
                    (public156||product12||ExportPerf.current()?.portraitNeutralReuse12==true)){
                    check(ownedRaw12.verifiedDigest(uri)==identity)
                    d.bitmap
                }else null
                // NikonRaw.read (the only verified half) has closed its native instance and P6 here.
                val draftTrace123=if(neutral12!=null && product12 && reuseExportPortrait &&
                    r.export.sizeMode==SizeMode.SOURCE && portrait?.combined==true)
                    ExportPerf.current()?.takeIf{it.value("draft123")==1L} else null
                val generation123=if(draftTrace123!=null)d.bitmap.generationId else 0
                if(neutral12!=null)onVerifiedNeutral12?.invoke(d.sourceWidth,d.sourceHeight)
                checked12()
                // Editor only: hold neutral fields at the worker, never share previews,
                // Aes coefficients, close rights or ticket ownership with another worker.
                val borrowed24=if(shapeSession52!=null){
                    val frame=shapeSession52.frame
                    require(r.color.reshape!=null && !raw && portrait!=null && frame.sourceSha256==identity &&
                        frame.width==d.sourceWidth && frame.height==d.sourceHeight &&
                        frame.originalExifOrientation==d.originalOrientation){"智能底色与塑形使用的照片或方向不同"}
                    shapeSession52
                }else if(portrait==null||isExport12||reuseExportPortrait||ownedRaw12!=null)null
                    else previewOwner24?.borrowPortrait24(r,d,nameForDecode,identity,key.modelGeneration,checked12,
                        if(seed199)d.bitmap else null)
                if(borrowed24==null && (seed199 || portrait!=null && previewOwner24?.manual202!=null))
                    throw EditorRawStage.SourceChanged()
                // The original neutral belongs exclusively to this decode. Aes renders
                // gains to a separate Bitmap. PortraitHost owns and recycles only the
                // neutral one, and still hashes the actual source before consuming it.
                val transfer135=capture135!=null && d.sourceUri==uri && d.rawPreview!=null &&
                    before!==d.bitmap && !d.bitmap.isRecycled && borrowed24==null
                if(transfer135 && !checkNotNull(capture135).matches(identity))
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"自动出片底片在分析期间变化，未使用旧人像。")
                val owned24=if(portrait==null||borrowed24!=null)null else
                    (if(isExport12 && reuseExportPortrait && !raw && !nativeGuard52)
                        claimSeed94(uri,identity,portrait,key.modelGeneration,d) else null)
                    ?:portraitSession12(uri,nameForDecode,r,d.sourceWidth,d.sourceHeight,
                    d.originalOrientation,{},checked12,if(isExport12)"AesSeed" else null,ownedRaw12,neutral12,skin44=skin44,
                    verifiedNeutral123=if(transfer135)d.bitmap else null)
                owned24.use {
                    val session=borrowed24?:owned24
                    checked12()
                    if(seed199){
                        // PortraitHost consumed the neutral bitmap and owns its release.
                        val frame=borrowed24?.frame
                        if(frame==null || frame.sourceSha256!=identity || frame.width!=d.sourceWidth ||
                            frame.height!=d.sourceHeight || frame.originalExifOrientation!=d.originalOrientation)
                            throw EditorRawStage.SourceChanged()
                        editorProxy.requireCurrent(uri,identity,checked12)
                        if(stamp139!=null && editorProxy.revisionToken138(uri)!=stamp139)
                            throw EditorRawStage.SourceChanged()
                        checked12()
                        try{Log.i("NLinkNikonRaw","SEED199 worker=1 neutral=1 checked=1")}catch(_:RuntimeException){/* log only */}
                    }
                    if(owned24!=null)proof143?.seed()
                    if(transfer135){
                        if(!checkNotNull(capture135).matches(session?.frame?.sourceSha256))
                            throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"自动出片底片在分析期间变化，未使用旧人像。")
                        proof143?.transfer()
                        ExportPerf.current()?.count("raw135CaptureNeutralTransfer",1L)
                    }
                    if(nativeGuard52 || r.color.reshape!=null){
                        require((session==null || session.frame.sourceSha256==identity) &&
                            PortraitHost.digest(context,uri,checked12)==identity){"智能底色分析期间原片已变化"}
                    }
                    val posed=if(session!=null)session.render(before,session.frame.bounds,requireNotNull(portrait),checked12)else before
                    // Ordinary, receipt-bound RAW only. Reuse the exact export field this
                    // ticket already computed. Do not change HTP, RAW12 or preview policy.
                    val capture140=transfer135 && !BuildConfig.NLINK_HTP14 && r.color.reshape==null &&
                        PortraitHost.reuse120()==PortraitHost.Reuse120.WARN &&
                        PortraitHost.fits120(8L shl 20,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())
                    if(capture140)proof143?.admit()
                    // Re-check headroom after inference. Ownership of the borrowed neutral
                    // stays with this decode, and the final binder still checks the bytes.
                    val publicField156=public156 && neutral12!=null &&
                        PortraitHost.fits120(8L shl 20,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())
                    if((reuseExportPortrait || capture140 || publicField156)&&!nativeGuard52&&session!=null&&session.frame.sourceSha256==identity&&
                        PortraitHost.exportModelGeneration12()==key.modelGeneration){
                        val empty=session.copyNoFaceForTicket(key.modelGeneration,checked12)
                        if(empty!=null){
                            retained=PortraitTicketField(uri.toString(),requireNotNull(portrait),key.modelGeneration,empty)
                            // The negative ticket still owns an authenticated NEF snapshot.
                            // Never promote a public provider, journal, hot cache or guided output.
                            if(publicField156 && publicOwner156?.private225==true && !capture140 &&
                                !BasicTone.needsGuide(color.adjust.basic) && RawDirect229.enabled(context.cacheDir)){
                                loan158=ownedRaw12
                                emptyLoan236=true
                            }
                            ExportPerf.current()?.count("portraitTicketNoFaceRetained",1)
                        }else if(RenderMemory.remainingHeap()>(64L shl 20)){
                            val sealedRaw=isExport12 && product12 && raw && ownedRaw12!=null &&
                                PortraitHost.reuse120()!=PortraitHost.Reuse120.LEGACY
                            val layer=requireNotNull(portrait)
                            // A large portrait may exceed the 8 MiB ticket even though the
                            // existing exact patch packer fits. Keep the source and final
                            // binder checks intact. Never re-pack previews or cross tickets.
                            val packed252=BuildConfig.NLINK_DAILY_HTP249 && isExport12 && raw &&
                                ownedRaw12!=null && neutral12!=null && ExportPerf.current()==null
                            val taken=when {
                                capture140 -> session.detachCapture150(layer)
                                sealedRaw || publicField156 -> session.detachExport120(layer,packed252)
                                else -> session.detachSparse()
                            }
                            if(taken==null && sealedRaw && draftTrace123!=null &&
                                neutral12!=null && neutral12!==posed && neutral12!==before && ownedRaw12.draft123==null){
                                val id=RawNeutral123.Key(identity,d.sourceWidth,d.sourceHeight,
                                    d.originalOrientation,key.modelGeneration,layer)
                                val draft=RawNeutral123.retain(neutral12,generation123,id){bytes->
                                    PortraitHost.fits120(bytes,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())
                                }
                                ownedRaw12.draft123=draft
                                retainedDraft123=draft!=null
                                if(retainedDraft123)draftTrace123.count("draft123RetainedBytes",neutral12.allocationByteCount.toLong())
                                else draftTrace123.count("draft123Denied",1L)
                            }
                            taken?.let { (value,bytes)->
                                retained=PortraitTicketField(uri.toString(),layer,key.modelGeneration,value)
                                if(publicField156)loan158=ownedRaw12
                                ExportPerf.current()?.count("portraitTicketSparseRetainedBytes",bytes)
                            }
                        }else ExportPerf.current()?.count("miss120Heap",1)
                        if(capture140)retained?.capture140=checkNotNull(capture135)
                    }else if(session!=null && isExport12) ExportPerf.current()?.count("miss120Identity",1)
                    if(seed199 && session===borrowed24)offer198=id198
                    delivered=posed
                    posed
                }
            }finally{
                if(!retainedDraft123&&d.bitmap!==delivered&&d.bitmap!==srgb&&!d.bitmap.isRecycled)d.bitmap.recycle()
                srgb?.takeIf{it!==delivered&&!it.isRecycled}?.recycle()
                if(srgb==null&&d.bitmap!==delivered&&!d.bitmap.isRecycled)d.bitmap.recycle()
            }
        }.also{checked12()}}catch(t:Throwable){retained?.close();throw t}
        offer198?.let { onSeed199?.invoke(it) }
        return BaseColorRuntime.Prepared(null,parameters,checked12).also{ prep ->
            prep.portraitField=retained;prep.skin44=skin44
            val loan=loan158
            val field=retained
            // Keep the existing model/source fence through the last band for a private
            // loan even without an adaptive guide. Public158.begin still declines spooling.
            if(loan!=null && field!=null && predicted149 &&
                (RawSpool145.hotEligible149(r,ExportPerf.current()!=null) || publicOwner156?.private225==true))
                prep.public158=RawSpool145.Public158(uri,identity,color,field,parameters){loan.verifiedDigest(uri)}
                    .also{if(emptyLoan236)it.privateEmpty236()}
            // Only a memo hit lacks a seed. Pin the same private journal record before full decode.
            if(!predicted149 && isExport12 && raw && epoch12!=null && retained==null &&
                RawSpool145.hotEligible149(r,ExportPerf.current()!=null) && uri.scheme=="file" &&
                PortraitHost.fits120(8L shl 20,RenderMemory.remainingHeap(),ExportPressure.packetPressure76())){
                val stamp=pinCapture149(FinishRecipe(color=ColorLayer(rawDevelop=color.rawDevelop)))
                if(stamp!=null)prep.hot149=RawSpool145.Hot149(uri,stamp,epoch12,color)
                else if(publicOwner156!=null && ownedRaw12!=null && sourceSha==identity &&
                    !product12 && !reuseExportPortrait && PortraitHost.reuse120()==PortraitHost.Reuse120.WARN &&
                    RawSpool145.idle187(ExportPressure.packetPressure76(),RenderMemory.remainingHeap())){
                    // Only this job's immutable private copy, never the live provider or a cached portrait.
                    val proof=RawSpool145.PublicHot195(identity,parameters,r){ownedRaw12.verifiedDigest(uri)}
                    prep.hot149=RawSpool145.Hot149(uri,proof,epoch12,color)
                    val original=publicOwner156.editor198(identity)
                    if(original!=null && portrait!=null && !strict190 &&
                        !BuildConfig.NLINK_RGB_HTP190 && !BuildConfig.NLINK_HTP14){
                        checked12()
                        val id=Pickup198.proof(context,original,identity,r,epoch12)
                        pickup198.take(id,parameters)?.let{owner->
                            try{
                                checked12()
                                val claim=PortraitTicketField(uri.toString(),portrait,epoch12,owner)
                                val public=RawSpool145.Public158(uri,identity,color,claim,parameters){
                                    ownedRaw12.verifiedDigest(uri)
                                }
                                prep.hot149=null
                                prep.portraitField=claim
                                prep.public158=public
                            }catch(t:Throwable){owner.close();throw t}
                            try{Log.i("NLinkNikonRaw","TAKE198 one=1")}catch(_:RuntimeException){}
                        }
                    }
                }
            }
        }
    }

    private fun render(input: Decoded, recipe: FinishRecipe, warn:(String)->Unit={}, checkpoint:()->Unit={},
                       exportBinder:((Int,Int)->PortraitHost.Session?)?=null,
                       bitmapExportTrace:ExportPerf.Trace?=null,previewNotice:Boolean=false): Bitmap {
        fun color(frame:Decoded):Bitmap {
            if(bitmapExportTrace==null)return renderColor(frame,recipe,previewNotice)
            return JpegStreaming.stagedBitmap17(bitmapExportTrace,checkpoint,
                { BaseColorRuntime.current(recipe.color)?.releaseStagedHardware16() },
                { out:Bitmap -> if(out!==frame.bitmap&&out!==input.bitmap&&!out.isRecycled)out.recycle() }
            ){renderColor(frame,recipe,previewNotice)}
        }
        val layer=recipe.color.portrait?.takeIf{it.active}?:return color(input)
        val session=exportBinder?.invoke(input.sourceWidth,input.sourceHeight)
            ?:requireNotNull(portraitSession(requireNotNull(input.sourceUri),input.photo.filename,recipe,
            input.sourceWidth,input.sourceHeight,input.originalOrientation,warn,checkpoint))
        session.use {
            val corrected=session.render(input.bitmap,session.frame.bounds,layer,checkpoint)
            var final:Bitmap?=null
            try {
                return color(input.copy(bitmap=corrected)).also{final=it}
            }finally{if(corrected!==input.bitmap&&corrected!==final&&!corrected.isRecycled)corrected.recycle()}
        }
    }

    private fun renderColor(input: Decoded, recipe: FinishRecipe, previewNotice:Boolean): Bitmap {
        if(!recipe.photoLocal.neutral)
            return localRender(input,if(input.rawDeveloped)recipe.copy(color=recipe.color.afterRawExposureAndBalance())else recipe,previewNotice)
        if (input.rawDeveloped) {
            val cleaned = recipe.copy(color = recipe.color.afterRawExposureAndBalance())
            if (!cleaned.color.finishing.optical && RenderMemory.plain(recipe) && cleaned.color.source == ColorSource.NONE && !BaseColorRuntime.needs(cleaned.color) &&
                maxOf(input.bitmap.width,input.bitmap.height) <= input.limit)
                return SpatialDevelop.finishing(ColorPipeline.applyOwnedDevelop(input.bitmap,cleaned.color),
                    cleaned.color.finishing,cleaned.photoCrop,true)
            return limit(PreviewShareExporter.renderRecipe(input.bitmap, cleaned, input.photo, assets, input.scale, previewNotice), input.limit)
        }
        val result = PreviewShareExporter.renderRecipe(input.bitmap, recipe, input.photo, assets, input.scale, previewNotice)
        return limit(result, input.limit)
    }

    private fun limit(result: Bitmap, limit: Int): Bitmap {
        val longest = maxOf(result.width, result.height)
        if (longest <= limit) return result
        val scale = limit.toFloat() / longest
        return try {
            Bitmap.createScaledBitmap(result, (result.width * scale).roundToInt().coerceAtLeast(1),
                (result.height * scale).roundToInt().coerceAtLeast(1), true)
        } finally { result.recycle() }
    }

    // Keep one decoded comparison image while the user moves sliders. Only changes to
    // the source, canvas geometry or output size require another decode.
    internal fun previewSource(uri: Uri, name: String, recipe: FinishRecipe): Decoded =
        decode(uri, name, recipe, true, null)

    /** Probe candidate storage sizes in an isolated test. Ordinary interactive display remains 1280. */
    internal fun probeEditorProxyTier(uri:Uri,name:String,edge:Int,alignGrid17:Boolean=false):Decoded{
        require(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&BuildConfig.DEBUG)
        return decode(uri,name,FinishRecipe(),true,null,editorEdge=edge,alignGrid17=alignGrid17)
    }

    internal fun preview(input: Decoded, recipe: FinishRecipe): Bitmap =
        if(recipe.color.reshape!=null)shapePreview48(input,recipe,{}) else
        if(!BaseColorRuntime.needs(recipe.color))render(input,recipe,previewNotice=true) else
        BaseColorRuntime.use(prepareBase(requireNotNull(input.sourceUri),input.photo.filename,recipe,input.editorSourceSha,{})){
            render(input,recipe,previewNotice=true)
        }

    /** A single editor owns this cache. No borrowed or recycled bitmap is handed to Compose. */
    internal inner class PreviewLayers(
        private val input: Decoded,
        private val draftEnabled:Boolean = false,
        private val grain23:Boolean = false,
        private val colorize: ((Bitmap, ColorLayer) -> Bitmap)? = null,
    ) : AutoCloseable {
        private val owner202=Any()
        // This opt-in is only for the gallery's serialized RAW collectLatest lane.
        // The worker never hands a Bitmap, its mutable Session or a UI reference to a ticket.
        internal var handoff205=false
        private var base205:FinishRecipe?=null
        private var id205:Pickup198.Proof?=null
        private var live205:java.lang.ref.WeakReference<PortraitHost.Session>?=null
        private var result205:Bitmap?=null

        internal fun drop205(){
            result205=null
            if(handoff205)pickup198.finish205(owner202,false)
        }
        /** One acknowledgement after commitRawFrame162 matched input, epoch and full request. */
        internal fun accept205(result:Bitmap):Boolean {
            val ok=result205===result && !result.isRecycled && base205?.let{manual202?.ready(it)}==true
            result205=null
            return pickup198.finish205(owner202,ok)
        }
        private fun stage205(result:Bitmap,recipe:FinishRecipe,proof:Pickup198.Proof){
            live205=java.lang.ref.WeakReference(portrait?:return)
            base205=recipe;id205=proof;result205=result
        }
        private fun reissue205(result:Bitmap,recipe:FinishRecipe,layer:PortraitLayer,prediction:AesCoefficients){
            val prior=id205?:return
            val before=base205?:return
            val live=portrait?:return
            if(live205?.get()!==live || prior.epoch!=portraitModelGeneration ||
                input.editorSourceSha!=prior.sha || before==recipe || live.frame.sourceSha256!=prior.sha || live.faces.isEmpty())return
            if(!pickup198.current205(owner202,prior))return
            val source=input.sourceUri?:return
            // Only the HSL mixer may differ. Do not relax face, step, gain or LUT identity.
            val adjusted=before.color.develop.copy(mixer=recipe.color.develop.mixer)
            if(before.copy(color=before.color.copy(develop=adjusted))!=recipe)return
            val next=Pickup198.proof(context,source.toString(),prior.sha,recipe,prior.epoch)?:return
            if(prior.copy(recipe=next.recipe)!=next || prior.recipe!=FinishJson.fingerprintSha256(before))return
            PortraitHost.preflight(context,layer)
            editorProxy.requireCurrent(source,prior.sha,::interrupt)
            interrupt()
            if(pickup198.stage205(owner202,prior,next,prediction))stage205(result,recipe,next)
        }
        internal var manual202:PortraitGate202?=null
            set(value){
                if(field===value)return
                drop205();id205=null;base205=null;live205=null
                field?.detach(owner202)
                field=value
                value?.attach(owner202)
            }
        private var turn202:PortraitGate202.Turn?=null
        internal var skin44:SkinGrade44?=null
        private val prefix45=SkinPrefix45()
        // Scoped to this editor's immutable input. A strength edit does not move the mesh.
        private var mesh48:Reshape24.Mesh?=null
        private var meshRecord48:String?=null
        private var meshGeneration48=-1
        private var meshEpoch48=-1L
        private var personLease48:MaskEpochGuard12.Lease?=null

        private fun renderShape48(r:FinishRecipe,dragging:Boolean):Bitmap {
            val record=ShapeRender48.validate(r)
            val epoch=PortraitHost.exportModelGeneration12()
            val generation=input.bitmap.generationId
            if(portraitModelGeneration!=epoch){
                portrait?.close();portrait=null;portraitKey=null
                key=null;draftKey=null;fullBaseKey=null;draftBaseKey=null
                portraitModelGeneration=epoch
            }
            val cached=mesh48?.takeIf {
                meshRecord48==record && meshGeneration48==generation && meshEpoch48==epoch &&
                    try { personLease48?.check();true } catch(_:MaskEpochGuard12.Changed){false}
            }
            val mesh=cached?:run {
                val lease=if(ReshapeHistory48.needsPerson(record))MaskModels.lease12(MaskModel.PERSON) else null
                verifyPlainJpeg52(requireNotNull(input.sourceUri),input.photo.filename)
                val next=ShapeRender48.mesh(context,input,r,::interrupt)
                lease?.check()
                check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变更，请重试"}
                meshGeneration48=generation;meshEpoch48=epoch;meshRecord48=record
                personLease48=lease;mesh48=next
                next
            }
            val prior=skin44
            skin44=shapeSkin53(input,r,false,prior,::interrupt)
            if(skin44!=null && prior==null){
                // A previously cached main-only analysis has no complete face catalog.
                portrait?.close();portrait=null;portraitKey=null
            }
            if(!dragging && prior!=null)skin44?.verifySource45(context,::interrupt)
            val session=r.color.portrait?.takeIf{it.active}?.let { ensurePortrait24(r,it,::interrupt) }
            if(session==null){portrait?.close();portrait=null;portraitKey=null}
            require(session==null || input.editorSourceSha==null || session.frame.sourceSha256==input.editorSourceSha){
                "塑形与人像所用的原片不同，请重新打开"
            }
            portraitInfo=skin44?.info?:session?.let{it.frame.sourceSha256 to it.faces}
            val out=withShapeGrade52(input,r,session,skin44,false,::interrupt) {
                ShapeRender48.apply(input.bitmap,mesh,session,r,::interrupt)
            }
            try {
                interrupt()
                personLease48?.check()
                check(epoch==PortraitHost.exportModelGeneration12()){"人像模型已变更，请重试"}
                return out
            } catch(t:Throwable){out.recycle();throw t}
        }
        private var guardedDrag45=false
        private var lastColor45:ColorLayer?=null
        internal var trial25=false
        internal var sparseTrial25=false
        internal var measurement25:AesPreview25.Measure?=null
            private set
        private var anchor25:AesPreview25.Anchor?=null

        private fun grainGrid23(recipe:FinishRecipe,layer:Bitmap):GrainGrid23? =
            if(grain23)GrainGrid23.select(input,recipe,layer) else null
        private var key: Pair<ColorLayer,PhotoLocal>? = null
        private var full: Bitmap? = null
        private var small: Bitmap? = null
        private var draftKey: Pair<ColorLayer,PhotoLocal>?=null
        private var draftSource:Bitmap?=null
        private var draftRaw:NikonRaw.Preview?=null
        private var draftColor:Bitmap?=null
        private var draftGuide:Bitmap?=null
        private var fullBase:Bitmap?=null
        private var fullBaseKey:ColorLayer?=null
        private var draftBase:Bitmap?=null
        private var draftBaseKey:ColorLayer?=null
        private var baseSourceSha:String?=input.editorSourceSha
        private var checkedStatic:Pair<StaticColorBase,BaseColorRuntime.Prepared>?=null
        private var mapperKey:DevelopColor?=null
        private var mapper:((Bitmap,Boolean)->Bitmap)?=null
        private var portrait:PortraitHost.Session?=null
        private var rawPortraitSeed:Bitmap?=null
        private var rawPortraitGains:BasicAdjust?=null
        private var rawSeedOwner:NikonRaw.Preview?=null
        private var rawPrefix:Bitmap?=null
        private var rawPrefixKey:Pair<ColorLayer,Float>?=null
        private var rawPrefixInput:Bitmap?=null
        private var rawPrefixOwner:NikonRaw.Preview?=null
        private var portraitKey:PortraitLayer?=null
        // Inactive controls are stripped from the rendering recipe by effective254.
        // Keep this distinction local to one worker turn, never to a saved job.
        private var keepZero256=false
        private fun reusable256(id:PortraitLayer):Boolean {
            val active=portrait?:return false
            if(portraitModelGeneration!=PortraitHost.modelGeneration.value)return false
            return portraitKey==id || manual202!=null && !input.editorOffline &&
                portraitKey?.covers256(id)==true && active.supportsSubset256(id)
        }
        private var portraitModelGeneration=PortraitHost.modelGeneration.value
        var portraitStatus:String?=null;private set
        var portraitInfo:Pair<String,List<com.nikonlink.portrait.api.Face>>?=null;private set

        private fun interrupt(){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            turn202?.check()
        }
        private fun portraitBase(b:Bitmap,recipe:FinishRecipe,stack:((IntArray,IntArray)->Unit)?=null):Bitmap {
            val configured=recipe.color.portrait
            val layer=configured?.takeIf{it.active}?:run{
                val sameZero=configured!=null&&configured.strength==0f&&portrait!=null&&
                    portraitKey==configured.analysisKey()&&
                    recipe.photoLocal.optics.neutral&&portraitModelGeneration==PortraitHost.modelGeneration.value
                if(!sameZero && !keepZero256){
                    portrait?.close();portrait=null;portraitKey=null;portraitStatus=null;portraitInfo=null
                }
                return b
            }
            val active=ensurePortrait24(recipe,layer,::interrupt)
            portraitInfo=active.frame.sourceSha256 to active.faces
            return active.renderPreview(b,active.frame.bounds,layer,::interrupt,stack!=null,stack)
        }
        internal fun livePortrait109(recipe:FinishRecipe, prior:PortraitLive109?):PortraitLive109? {
            val active=portrait?:return null
            val layer=recipe.color.portrait?.takeIf { it.active }?:return null
            if(!reusable256(layer.analysisKey()))return null
            if(prior!=null && prior.accepts(input.bitmap,recipe))return prior
            return try{
                PortraitLive109.prepare(input,recipe,active,portraitModelGeneration,::interrupt)
            }catch(e:InterruptedException){throw e}
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:OutOfMemoryError){null}
            catch(_:Exception){null}
        }
        private fun ensurePortrait24(recipe:FinishRecipe,layer:PortraitLayer,check:()->Unit,
                                     neutral199:Bitmap?=null):PortraitHost.Session {
            if(neutral199!=null)check(portrait==null && !neutral199.isRecycled)
            require(recipe.photoLocal.optics.neutral){"Portrait v0.1 does not support lens correction yet"}
            val id=layer.analysisKey()
            if(!reusable256(id)){
                // Includes retarget25, which can run newly selected models.
                turn202?.enterAnalysis()
                val uri=requireNotNull(input.sourceUri)
                val current=portrait
                if(current!=null&&!input.editorOffline&&portraitKey?.minFacePercent==layer.minFacePercent&&
                    portraitModelGeneration==PortraitHost.modelGeneration.value&&
                    current.frame.width==input.sourceWidth&&current.frame.height==input.sourceHeight&&
                    current.frame.originalExifOrientation==input.originalOrientation&&
                    (input.editorSourceSha==null||current.frame.sourceSha256==input.editorSourceSha)&&
                    current.retarget25(context,uri,layer,check)){
                    portraitKey=id
                    portraitStatus=null
                    return current
                }
                portrait?.close();portrait=null;portraitInfo=null;portraitStatus=null
                portrait=portraitSession12(uri,input.photo.filename,recipe,input.sourceWidth,
                    input.sourceHeight,input.originalOrientation,{portraitStatus=it},check,null,null,
                    previewReuse25=!input.editorOffline,verifiedNeutral123=neutral199,
                    skin44=skin44?.takeIf { recipe.color.skinGuard?.active==true })
                portraitKey=id
            }
            return requireNotNull(portrait)
        }
        internal fun canSeed199(uri:Uri,name:String,sha:String,epoch:Long)=
            portrait==null && !input.editorOffline && input.sourceUri==uri && input.photo.filename==name &&
                input.editorSourceSha==sha && input.rawPreview!=null && input.rawPreview.camera==null &&
                portraitModelGeneration==epoch && epoch==PortraitHost.exportModelGeneration12()

        /** Called synchronously by prepareBase on this worker during a coefficient miss.
         * Exact fingerprint and model checks remain in force even on an analysis hit. */
        internal fun borrowPortrait24(recipe:FinishRecipe,d:Decoded,name:String,identity:String,
                                      generation:Long,check:()->Unit,neutral199:Bitmap?=null):PortraitHost.Session? {
            val layer=recipe.color.portrait?.takeIf{it.active&&(!it.nativeTexture||manual202!=null)}?:return null
            val uri=input.sourceUri?:return null
            if(input.editorOffline||uri!=d.sourceUri||input.photo.filename!=name||
                d.sourceWidth!=input.sourceWidth||d.sourceHeight!=input.sourceHeight||
                d.originalOrientation!=input.originalOrientation||
                generation!=portraitModelGeneration||generation!=PortraitHost.modelGeneration.value)return null
            check()
            if(reusable256(layer.analysisKey())){
                // Session creation performs both checks itself. An already prepared session
                // must not turn a moved or replaced file into a valid prediction.
                PortraitHost.preflight(context,layer)
                if(PortraitHost.digest(context,uri,check)!=identity)
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"当前原片已变化，请重新打开后再试。")
            }
            val session=ensurePortrait24(recipe,layer,check,neutral199)
            check()
            if(session.frame.sourceSha256!=identity)
                throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,"人像分析与智能底色的原片版本不一致。")
            return session
        }
        private val alpha by lazy { LocalDevelop.PreviewAlphas() }

        @Volatile var lastRoute = "full"
            private set

        private fun scaledSource(source:Bitmap, ratio:Float):Bitmap = Bitmap.createScaledBitmap(
            source,(source.width*ratio).roundToInt().coerceAtLeast(1),
            (source.height*ratio).roundToInt().coerceAtLeast(1),true)

        private fun eligible(recipe:FinishRecipe,fit:Boolean):Boolean {
            if(recipe.color.portrait?.active==true)return false
            if(!draftEnabled||!fit||input.limit<=720||input.bitmap.colorSpace?.isSrgb!=true)return false
            if(android.os.Build.VERSION.SDK_INT>=34&&input.bitmap.hasGainmap())return false
            if(recipe.export.ultraHdr||!recipe.photoCrop.isIdentity||recipe.color.finishing!=DevelopFinish()||
                !recipe.photoLocal.optics.neutral||recipe.photoLocal.repairs.isNotEmpty())return false
            if(recipe.photoLocal.masks.any { it.kind==LocalMaskKind.LUMINANCE||it.spatial })return false
            val raw=input.rawPreview
            return if(raw!=null) recipe.color.rawDevelop==RawDevelopMode.LINEAR&&raw.camera==null&&recipe.photoLocal.neutral
                else input.photo.filename.substringAfterLast('.', "").equals("jpg",true)||
                    input.photo.filename.substringAfterLast('.', "").equals("jpeg",true)
        }

        private fun develop(source:Decoded, raw:NikonRaw.Preview?, recipe:FinishRecipe):Bitmap {
            val transform=colorize ?: { b:Bitmap,c:ColorLayer ->
                if(mapperKey!=c.develop){
                    mapper=LumenColor.prepare(c.develop,memoize=true);mapperKey=c.develop
                }
                val cube45=ColorPipeline.previewCube(c)
                if(guardedDrag45 && c.skinGuard?.active==true && raw==null && recipe.photoLocal.neutral) {
                    val runtime=requireNotNull(BaseColorRuntime.current(c))
                    if(prefix45.bind(source.bitmap,c,runtime,cube45))runtime.prefix45=prefix45
                    try { ColorPipeline.scaled(b,c,source.scale,cube45,mapper) }
                    finally { runtime.prefix45=null }
                } else ColorPipeline.scaled(b,c,source.scale,cube45,mapper)
            }
            if(raw==null&&recipe.color.portrait?.active==true){
                val pre=portraitBase(source.bitmap,recipe)
                var out:Bitmap?=null
                try{return localColor(pre,source,recipe,transform).also{out=it}}
                finally{if(pre!==source.bitmap&&pre!==out&&!pre.isRecycled)pre.recycle()}
            }
            if(raw==null){
                if(portrait!=null)portraitBase(source.bitmap,recipe)
                val local=recipe.photoLocal
                if(!draftEnabled||!local.optics.neutral||local.repairs.isNotEmpty())
                    return localColor(source.bitmap,source,recipe,transform)
                // A tone-only mask update borrows the resolved base; covers separate full/draft resolutions.
                val draft=source.bitmap!==input.bitmap
                val key=recipe.color.copy(finishing=DevelopFinish())
                val previous=if(draft)draftBase else fullBase
                val old=if(draft)draftBaseKey else fullBaseKey
                val base=if(previous!=null&&key==old)previous else transform(source.bitmap,recipe.color).also {
                    if(draft){draftBase=it;draftBaseKey=key}else{fullBase=it;fullBaseKey=key}
                    previous?.takeUnless { b -> b===source.bitmap||b===it||b===full||b===draftColor }?.recycle()
                }
                return LocalDevelop.mask(base,source.bitmap,local.masks,source.scale,alpha)
            }
            val activePortrait=recipe.color.portrait?.active==true
            val basic=recipe.color.adjust.basic
            val sameGains=BasicAdjust(exposure=basic.exposure,temperature=basic.temperature,tint=basic.tint,sample=basic.sample)
            val cells=source.bitmap.width.toLong()*source.bitmap.height
            val look=recipe.color
            // Only the confirmed exact, source-resident RAW + fixed photographic CUBE prefix.
            // Never prepare/store the result for a native-sized original or for a camera queue.
            // Disable when any competing monitor is active or the heap is under pressure.
            val qualified=!P5PreviewExperiment.forceClassicRawPrefix&&BuildConfig.NLINK_GPU_CANDIDATE&&
                context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&raw===input.rawPreview&&source.bitmap===input.bitmap&&
                cells in 1..1280L*1280L&&source.bitmap.colorSpace?.isSrgb==true&&
                RenderMemory.remainingHeap()>48L*1024*1024+cells*12&&
                ExportPressure.queuedMonitorPressure()==QueuedMonitorPressure.PASSIVE&&
                look.source==ColorSource.CUBE&&look.cubeSha256?.length==64&&!BaseColorRuntime.needs(look)&&
                look.detail.neutral&&look.finishing.neutral&&recipe.photoCrop.isIdentity&&
                recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
            val usePrefix=(qualified||P5PreviewExperiment.rawPrefix)&&colorize==null&&
                !activePortrait&&recipe.photoLocal.neutral
            val reuse=activePortrait||usePrefix
            if(!usePrefix){
                rawPrefix?.takeUnless{it===full||it===draftColor||it===rawPortraitSeed||it.isRecycled}?.recycle()
                rawPrefix=null;rawPrefixKey=null;rawPrefixInput=null;rawPrefixOwner=null
            }
            if(!reuse){
                rawPortraitSeed?.takeUnless{it===full||it===draftColor||it.isRecycled}?.recycle()
                rawPortraitSeed=null;rawPortraitGains=null;rawSeedOwner=null
            }
            if(reuse&&(rawPortraitGains!=sameGains||rawSeedOwner!==raw)){
                rawPortraitSeed?.takeUnless{it===full||it===draftColor||it===rawPrefix}?.recycle()
                rawPortraitSeed=null;rawPortraitGains=null;rawSeedOwner=null
            }
            val base=if(reuse&&rawPortraitSeed!=null)requireNotNull(rawPortraitSeed).also{
                RapidPreviewLab.record("p5-raw-gain-hit",0)
            }else {
                RapidPreviewLab.measure("cpu-raw-neutral-and-gains"){raw.render(basic,::interrupt)}.also {
                    if(reuse){rawPortraitSeed=it;rawPortraitGains=sameGains;rawSeedOwner=raw}
                }
            }
            var posed:Bitmap?=null
            var colored:Bitmap?=null
            try {
                val beforeLook=RapidPreviewLab.measure("cpu-portrait"){portraitBase(base,recipe)}.also{posed=it}
                return RapidPreviewLab.measure("cpu-style-and-local"){
                  P5ExactRawRows.within(P5PreviewExperiment.rawParallel&&raw===input.rawPreview){
                    val adjusted=recipe.color.afterRawExposureAndBalance()
                    if(usePrefix){
                        val prefixKey=adjusted.copy(develop=DevelopColor(),finishing=DevelopFinish()) to source.scale
                        val retained=rawPrefix
                        val prefix=if(retained!=null&&rawPrefixKey==prefixKey&&rawPrefixInput===base&&rawPrefixOwner===raw){
                            RapidPreviewLab.record("p5-raw-style-prefix-hit",0)
                            retained
                        }else {
                            val next=RapidPreviewLab.measure("p5-raw-style-prefix-build"){
                                ColorPipeline.scaled(beforeLook,prefixKey.first,source.scale,ColorPipeline.previewCube(adjusted))
                            }
                            rawPrefix=next;rawPrefixKey=prefixKey;rawPrefixInput=base;rawPrefixOwner=raw
                            retained?.takeUnless{it===next||it===beforeLook||it===full||it===draftColor||it.isRecycled}?.recycle()
                            next
                        }
                        if(mapperKey!=adjusted.develop){
                            mapper=LumenColor.prepare(adjusted.develop,memoize=true);mapperKey=adjusted.develop
                        }
                        requireNotNull(mapper).invoke(prefix,false)
                    }else localColor(beforeLook,source,recipe.copy(color=adjusted),transform)
                  }
                }.also { colored=it }
            }finally {
                if(colored!==base&&base!==rawPortraitSeed&&!base.isRecycled)base.recycle()
                posed?.takeIf{it!==base&&it!==colored&&!it.isRecycled}?.recycle()
            }
        }

        fun render(recipe: FinishRecipe, dragging: Boolean, fit:Boolean=true): Bitmap {
            val effective=recipe.effective254()
            val muted=recipe.color.portrait?.takeUnless{it.active}
            keepZero256=manual202!=null && muted!=null && !input.editorOffline && recipe.color.reshape==null &&
                recipe.photoLocal.optics.neutral && reusable256(muted.analysisKey()) &&
                RenderMemory.remainingHeap()>=(56L shl 20)
            return try{renderEffective256(effective,dragging,fit)}finally{keepZero256=false}
        }
        private fun renderEffective256(recipe: FinishRecipe,dragging:Boolean,fit:Boolean):Bitmap {
            if(result205!=null)drop205()
            val gate=manual202?:return render202(recipe,dragging,fit)
            val layer=recipe.color.portrait
            fun resident()=if(layer!=null)reusable256(layer.analysisKey())
                else keepZero256 && portrait!=null && portraitModelGeneration==PortraitHost.modelGeneration.value
            val reusable=resident()
            val turn=gate.begin(owner202,recipe,dragging,reusable)
            turn202=turn
            try{
                // An earlier failed prepare can leave a color cache with no field.
                if(!reusable && layer?.active==true){
                    key=null;draftKey=null;fullBaseKey=null;draftBaseKey=null
                }
                // Aes may borrow our session before renderPrepared checks the epoch.
                // An authorized retry after model reinstall must not meet the old session.
                val epoch=PortraitHost.modelGeneration.value
                if(portraitModelGeneration!=epoch && layer?.active==true){
                    interrupt()
                    portrait?.close();portrait=null;portraitKey=null;portraitStatus=null;portraitInfo=null
                    portraitModelGeneration=epoch
                }
                val out=render202(recipe,dragging,fit)
                try {
                    interrupt()
                    turn.finish(resident(),portraitKey?.let{portrait?.supportsSubset256(it)}==true)
                    return out
                }catch(t:Throwable){
                    if(out!==input.bitmap && out!==full && out!==fullBase && out!==draftColor &&
                        out!==draftBase && out!==rawPortraitSeed && !out.isRecycled)out.recycle()
                    throw t
                }
            }finally{turn.failed();turn202=null}
        }
        private fun render202(recipe:FinishRecipe,dragging:Boolean,fit:Boolean):Bitmap {
            measurement25=null
            if(recipe.color.reshape!=null){
                portraitInfo=null
                portraitStatus=null
                prefix45.clear();guardedDrag45=false;lastColor45=null
                key=null;fullBaseKey=null;draftBaseKey=null;draftKey=null
                return renderShape48(recipe,dragging)
            }
            val protected44=recipe.color.skinGuard?.active==true
            val prior45=lastColor45
            val sameLook45=prior45!=null && prior45.copy(skinGuard=null)==recipe.color.copy(skinGuard=null)
            val drag45=dragging && protected44 && recipe.photoLocal.neutral && input.rawPreview==null &&
                sameLook45 && (guardedDrag45 || prior45?.skinGuard!=recipe.color.skinGuard)
            if(!drag45)prefix45.clear()
            if(guardedDrag45 && !drag45) {
                // Recompute release via the ordinary full path even if last slider value is unchanged.
                key=null;fullBaseKey=null;draftBaseKey=null;draftKey=null
            }
            if(protected44 && drag45!=guardedDrag45 && skin44!=null &&
                portraitModelGeneration==PortraitHost.modelGeneration.value){
                skin44?.verifySource45(context,::interrupt)
            }
            lastColor45=recipe.color.takeIf { protected44 }
            guardedDrag45=drag45
            if(protected44) {
                require(colorize==null && !input.editorOffline) { "肤色保护需要可访问的原片" }
            } else if(skin44!=null && !(dragging && recipe.color.skinGuard!=null)) {
                skin44=null
                if(recipe.color.portrait?.active!=true)portraitInfo=null
            }
            val trialKey=if(!protected44&&trial25&&colorize==null&&fit&&AesPreview25.enabled(context))
                AesPreview25.key(input,recipe,PortraitHost.exportModelGeneration12()) else null
            if(anchor25?.key!=trialKey)anchor25=null
            if(!BaseColorRuntime.needs(recipe.color))return renderPrepared(recipe,dragging,fit)
            val held=anchor25?.takeIf{dragging&&portrait!=null&&
                portraitKey==recipe.color.portrait?.analysisKey()&&portraitModelGeneration==it.key.epoch}
            val mark25=if(trialKey!=null)System.nanoTime() else 0L
            if(held!=null){
                val look=requireNotNull(recipe.color.aes)
                AesStudent.verify(context,look)
                val checked=aesEpochCheckpoint12(held.key.epoch,::interrupt)
                checked()
                val m=AesPreview25.Measure(true)
                measurement25=m
                m.prepareNs=System.nanoTime()-mark25
                val source25=full
                if(sparseTrial25&&held.sparse!=null&&source25!=null&&!source25.isRecycled&&
                    source25.generationId==held.fullGen&&AesPreview25.plain(recipe)){
                    var packed30:IntArray?=null
                    var spans30:IntArray?=null
                    val borrow=held.scratch37?.Borrow()
                    val posed=if(borrow==null)portraitBase(input.bitmap,recipe){pixels,rows->
                        packed30=pixels
                        spans30=rows
                    } else portraitBase(input.bitmap,recipe,borrow).also{
                        packed30=borrow.pixels
                        spans30=borrow.spans
                        m.readRows37=borrow.readRows
                        m.rows37=if(borrow.reused)1 else 0
                    }
                    val patched=try {
                        val time=System.nanoTime()
                        held.sparse.patch(input.bitmap,posed,source25,held.prediction,look,checked,packed30,spans30){
                            m.sparseCells=it
                            m.cpuCells=it.toLong()
                            m.cpuNs=System.nanoTime()-time
                        }
                    }finally{if(posed!==input.bitmap&&!posed.isRecycled)posed.recycle()}
                    if(patched!=null){
                        // AesPreview25.key + plain() enforce identity crop, no frame,
                        // no optical/finishing effects and no marks. Ownership of the
                        // private opaque copy goes to the caller; never publish full.
                        var delivered=false
                        try{
                            checked()
                            // patch() has its own private output. Only its input scratch is reusable.
                            borrow?.release(RenderMemory.remainingHeap())
                            lastRoute="aes25-sparse"
                            if(!patched.hasAlpha() && patched.colorSpace?.isSrgb==true){
                                val result=limit(patched,input.limit)
                                delivered=true
                                return result
                            }
                            return limit(PreviewShareExporter.renderLayers(patched,recipe,input.photo,assets,
                                input.scale,input.bitmap),input.limit)
                        }finally{if(!delivered&&!patched.isRecycled)patched.recycle()}
                    }
                }
                val prepared=BaseColorRuntime.Prepared(null,held.prediction,checked)
                prepared.preview25=m
                prepared.exportRoute=AesColorRoute(gpu=true,ready=false,quantMilliCode=0)
                return BaseColorRuntime.use(prepared){
                    // Keep both key and full untouched. Even a release at the last
                    // drag value must call prepareBase with the actual strength.
                    val layer=develop(input,null,recipe)
                    try {
                        checked()
                        lastRoute="aes25-held"
                        limit(PreviewShareExporter.renderLayers(layer,recipe,input.photo,assets,
                            input.scale,input.bitmap),input.limit)
                    } finally {
                        if(layer!==input.bitmap&&layer!==full&&!layer.isRecycled)layer.recycle()
                    }
                }
            }
            val uri=requireNotNull(input.sourceUri)
            val still=recipe.color.staticBase?.takeIf{it.active}
            val cached=checkedStatic?.takeIf{!protected44&&it.second.skin44==null&&it.first==still&&!recipe.export.ultraHdr&&recipe.color.aes?.active!=true}
            if(baseSourceSha==null&&(protected44||recipe.color.aes?.active==true||still?.scope==StaticBaseScope.SOURCE))
                baseSourceSha=PortraitHost.digest(context,uri,::interrupt)
            var approved199:Pickup198.Proof?=null
            val base=cached?.second?:prepareBase(uri,input.photo.filename,recipe,baseSourceSha,::interrupt,
                previewOwner24=this,onSeed199=if(dragging)null else { proof->approved199=proof }).also {
                if(!protected44&&still!=null&&it!=null)checkedStatic=still to it
            }
            var snapshot25:SparseAes25?=null
            if(trialKey!=null&&base?.prediction!=null){
                if(sparseTrial25&&AesPreview25.plain(recipe)&&RenderMemory.remainingHeap()>(48L shl 20)){
                    base.posed25={posed->snapshot25=SparseAes25.capture(input.bitmap,posed,base.checkpoint)}
                }
                val m=AesPreview25.Measure(false)
                measurement25=m
                m.prepareNs=System.nanoTime()-mark25
                base.preview25=m
                base.exportRoute=AesColorRoute(gpu=true,ready=false,quantMilliCode=12)
            }
            val result=BaseColorRuntime.use(base){renderPrepared(recipe,dragging,fit)}
            if(protected44)portraitInfo=requireNotNull(base?.skin44).info
            if(trialKey!=null&&base?.prediction!=null&&
                trialKey.epoch==PortraitHost.exportModelGeneration12()){
                val reuse=anchor25?.takeIf { it.key==trialKey&&it.fullGen==full?.generationId&&
                    it.prediction===base.prediction && measurement25?.let{m->m.gpuCells==0L&&m.cpuCells==0L}==true }
                val sparse=snapshot25?:reuse?.sparse
                // Owned solely by this exact anchor. A new analysis, changed key or clearDraft drops it.
                val scratch37=if(sparse!=null&&File(context.cacheDir,"aes37-stack").isFile)
                    com.nikonlink.portrait.pixelmaster.StackRows37() else null
                anchor25=AesPreview25.Anchor(trialKey,base.prediction,sparse,full?.generationId,scratch37)
            }
            // No export rights are handed to another worker until the exact editor
            // result succeeded. Copy immutable deltas, never detach the active session.
            val proof=approved199
            val layer199=recipe.color.portrait
            val eligible205=handoff205 && manual202!=null && !dragging && fit &&
                lastRoute=="full" && measurement25?.draft!=true && !input.editorOffline
            if(proof==null && eligible205 && layer199!=null && base?.prediction!=null &&
                portraitKey==layer199.analysisKey() && !Thread.currentThread().isInterrupted){
                try{reissue205(result,recipe,layer199,base.prediction)}
                catch(_:OutOfMemoryError){drop205()}
                catch(e:Exception){
                    if(e is InterruptedException || e is java.util.concurrent.CancellationException){
                        if(result!==input.bitmap && result!==full && result!==fullBase && !result.isRecycled)result.recycle()
                        throw e
                    }
                    drop205() // A denied optimization must not break the rendered preview.
                }
            }
            if((!handoff205 || eligible205) && proof!=null && layer199!=null && base?.prediction!=null &&
                !Thread.currentThread().isInterrupted && portraitKey==layer199.analysisKey() &&
                proof==Pickup198.proof(context,uri.toString(),proof.sha,recipe,portraitModelGeneration)){
                val copy=try{portrait?.copyEditor199(layer199,proof.sha,proof.epoch)}
                    catch(_:OutOfMemoryError){null}
                if(copy!=null && pickup198.offer(context,proof,base.prediction,copy.first,copy.second,
                        if(eligible205)owner202 else null)){
                    if(eligible205)stage205(result,recipe,proof)
                    try{Log.i("NLinkNikonRaw","OFFER198 bytes="+copy.second)}catch(_:RuntimeException){}
                }
            }
            return result
        }

        private fun renderPrepared(recipe: FinishRecipe, dragging: Boolean, fit:Boolean=true): Bitmap {
            val generation=PortraitHost.modelGeneration.value
            if(portraitModelGeneration!=generation){
                portrait?.close();portrait=null;portraitKey=null;portraitInfo=null;portraitStatus=null
                if(recipe.color.portrait?.active==true||key?.first?.portrait?.active==true)key=null
                if(recipe.color.skinGuard?.active==true||key?.first?.skinGuard?.active==true||
                    fullBaseKey?.skinGuard?.active==true||draftBaseKey?.skinGuard?.active==true||
                    draftKey?.first?.skinGuard?.active==true){
                    key=null;draftKey=null;fullBaseKey=null;draftBaseKey=null
                }
                portraitModelGeneration=generation
            }
            val nextKey=recipe.color.copy(finishing=DevelopFinish()) to recipe.photoLocal
            val size=if(dragging&&recipe.color.portrait?.active!=true&&(!draftEnabled||fit))minOf(input.limit,720)else input.limit
            val ratio=size.toFloat()/input.limit
            if(dragging&&eligible(recipe,fit)){
                val guide=draftGuide ?: scaledSource(input.bitmap,ratio).also { draftGuide=it }
                if(draftKey!=nextKey){
                    val raw=input.rawPreview
                    val linear=if(raw!=null)draftRaw?:raw.draft(guide.width,guide.height).also { draftRaw=it } else null
                    val normalized=draftSource?:guide.also{draftSource=it}
                    val next=develop(input.copy(bitmap=normalized,scale=input.scale*ratio,rawPreview=linear),linear,recipe)
                    draftColor?.takeUnless { it===normalized||it===next||it===draftBase||it===rawPortraitSeed||it===rawPrefix||it.isRecycled }?.recycle()
                    draftColor=next;draftKey=nextKey
                }
                lastRoute=if(input.rawPreview!=null)"raw-draft" else "jpeg-draft"
                val draft23=requireNotNull(draftColor)
                return limit(PreviewShareExporter.renderLayers(
                    draft23,recipe,input.photo,assets,input.scale*ratio,guide,grainGrid23(recipe,draft23)),size)
            }
            if(key!=nextKey){
                val next=develop(input,input.rawPreview,recipe)
                small?.takeUnless { it===full }?.recycle()
                full?.takeUnless { it===input.bitmap||it===next||it===fullBase||it===rawPortraitSeed||it===rawPrefix||it.isRecycled }?.recycle()
                full=next;small=null;key=nextKey
            }
            val colored=requireNotNull(full)
            val layer=if(ratio==1f)colored else small?:scaledSource(colored,ratio).also { small=it }
            lastRoute=if(ratio==1f)"full" else "legacy-draft"
            return limit(PreviewShareExporter.renderLayers(
                layer, recipe, input.photo, assets, input.scale*ratio,input.bitmap,grainGrid23(recipe,layer)),size)
        }

        fun clearDraft(){
            mesh48=null;meshRecord48=null;personLease48=null
            prefix45.clear()
            guardedDrag45=false
            lastColor45=null
            skin44=null
            anchor25=null
            listOfNotNull(draftColor,draftGuide,draftSource,draftBase).distinct()
                .filter{it!==input.bitmap&&it!==full}.forEach(Bitmap::recycle)
            draftKey=null;draftColor=null;draftGuide=null;draftSource=null;draftRaw=null;draftBase=null;draftBaseKey=null
            if(draftEnabled)alpha.clear()
            listOfNotNull(rawPortraitSeed,rawPrefix).distinct().filter{it!==full&&!it.isRecycled}.forEach(Bitmap::recycle)
            rawPortraitSeed=null;rawPortraitGains=null;rawSeedOwner=null
            rawPrefix=null;rawPrefixInput=null;rawPrefixKey=null;rawPrefixOwner=null
            mapper=null;mapperKey=null
        }

        override fun close(){
            drop205();id205=null;base205=null;live205=null
            manual202?.detach(owner202)
            clearDraft()
            portrait?.close();portrait=null;portraitKey=null;portraitInfo=null
            listOfNotNull(full,small,fullBase).distinct().filter{it!==input.bitmap}.forEach(Bitmap::recycle)
            full=null;small=null;key=null;fullBase=null;fullBaseKey=null
        }
    }


    private fun useStandaloneGpu(recipe:FinishRecipe)=ExportPerf.current()==null&&BuildConfig.NLINK_GPU_CANDIDATE&&
        (recipe.export.sizeMode==SizeMode.SOURCE||recipe.color.aes?.active==true)&&!recipe.export.ultraHdr


    private fun aesExportRoute(recipe:FinishRecipe,observed:ExportPerf.Trace?):AesColorRoute {
        if(recipe.color.portrait?.nativeTexture==true && recipe.color.skinGuard?.active==true)
            return AesColorRoute() // Match the CPU preview and keep the protected reference separate.
        val scope=BuildConfig.NLINK_GPU_CANDIDATE&&
            recipe.color.aes?.active==true&&!recipe.export.ultraHdr&&
            (recipe.export.sizeMode==SizeMode.SOURCE||observed?.suppressOrdinaryRaw12!=true)
        val eligible=scope&&recipe.color.rawDevelop==RawDevelopMode.LINEAR&&recipe.color.detail.neutral&&
            recipe.color.finishing.neutral&&recipe.photoLocal.neutral&&recipe.photoCrop.isIdentity&&
            recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&recipe.color.portrait?.nativeTexture!=true
        // Explicit test overrides are scoped to one render. Merely attaching a trace changes nothing.
        val ready=eligible&&(observed?.aesReadyOverride?:true)&&observed?.aesForceCpu!=true
        val tryGpu=((scope&&(eligible||recipe.export.sizeMode==SizeMode.SOURCE))||
            observed?.aesBandGpu==true)&&observed?.aesForceCpu!=true
        val q=if(ready)observed?.aesReadyQuantMilliCode?.takeIf{it>=0}?:12 else 0
        return AesColorRoute(tryGpu,ready,q.coerceIn(0,25),observed?.aesMonitorJoinLease!=false,
            bitmapExport=ready&&recipe.export.sizeMode==SizeMode.SOCIAL)
    }
    internal fun standaloneExportTrace(recipe:FinishRecipe)=ExportPerf.Trace(gpuLabVariant(recipe)).also {
        // The renderer itself still rejects RAW, HDR, other dimensions / geometry or weak memory.
        it.review04ExactCpuMask=LocalBandGpu.reviewExact45Jpeg(context)
        it.review04SameCpuMixed=MixedOriginalRegion.wantsSameCpu(context,recipe.color.portrait?.selectedSource)
        // The isolated normal original-size route can use GLES after a real per-session
        // pixel check. Pressure, memory, shader failure or mismatch retain the same CPU result.
        it.aesBandGpu=recipe.color.aes?.active==true
    }

    private fun gpuLabVariant(recipe:FinishRecipe):String {
        if(recipe.photoLocal.masks.any{it.affectsPixels&&it.spatial}){
            // Qualified isolated candidate defaults to GPU. Explicit CPU choice
            // and unsupported/GLES failure retain the exact bounded CPU graph.
            if(LocalBandGpu.enabled(context))return "F-local-gpu"
            if(LocalBandGpu.cpuCandidate(context))return "F-local"
        }
        if(recipe.color.detail.clarity==0f)return "F"
        return if(context.getSharedPreferences("nlink_video_lab",0).getBoolean("resume_resident",false))"F-resume" else "F"
    }
    // Synchronous renderer only. The expected digest belongs to the opened source, not
    // to the output URI or to another worker sharing this FinishIo.
    private val expected150=ThreadLocal<Pair<Uri,String>>()
    internal fun <T> withEditorDigest150(uri:Uri,expected:String?,run:()->T):T {
        if(expected==null)return run()
        require(uri.scheme=="content" && expected.matches(Regex("[0-9a-f]{64}")))
        val prior=expected150.get()
        if(prior!=null){
            require(prior.first==uri && prior.second==expected)
            return run()
        }
        expected150.set(uri to expected)
        return try{run()}finally{expected150.remove()}
    }
    private fun expected150(uri:Uri):String?=expected150.get()?.let{
        check(it.first==uri){"导出原片与本次编辑不符，未生成副本。"}
        it.second
    }

    private fun checkEditorName150(uri:Uri,name:String,r:FinishRecipe){
        if(expected150(uri)!=null)check(name.endsWith(".nef",true) &&
            (!r.export.ultraHdr || r.export.format == StillFormat129.JPEG)){
            "原片类型已更改，请重新打开 NEF 原片。"
        }
    }

    // A publisher holds only an identity check, never the snapshot, P6 or render/session.
    private class Publication150 {var verify:(()->Unit)?=null}
    private inner class PublicRaw150(private val uri:Uri,private val local188:PrivateFace188?) {
        constructor(uri:Uri):this(uri,null)
        val private225 get()=local188!=null
        private val expected=expected150(uri)
        private val retained=editorProxy.retainedSha142(uri)
        private val revision=if(local188==null)editorProxy.revisionToken138(uri) else null
        private fun same(ok:Boolean){
            if(!ok)throw IllegalStateException(
                "原片在编辑或出片期间发生变化。请重新打开原片后再导出。")
        }
        fun editor198(sha:String):String?=
            if(local188==null && retained==null && expected==sha && uri.scheme=="content")uri.toString() else null
        fun acquired(sha:String?){
            if(sha==null)error("无法取得完整 NEF 快照。请确认原片可读且临时空间充足后重试。")
            local188?.attest(sha)
            same((expected==null||expected==sha) && (retained==null||retained==sha))
            same(editorProxy.retainedSha142(uri)==retained)
            if(revision!=null)same(editorProxy.revisionToken138(uri)==revision)
        }
        fun finalCheck(sha:String,bytes:Long,check:()->Unit) {
            check()
            // Providers without a reliable MediaStore generation need a final byte read.
            // A retained alias keeps its strict final check even on a regular MediaStore FD.
            if(revision==null || retained!=null){
                val input=local188?.open(uri)?:checkNotNull(resolver.openInputStream(uri)){"出片前无法重新读取原片。"}
                same(PublicationSeal12.bytesMatch(input,bytes,sha,Runnable{check()}))
            }
            acquired(sha)
            check()
        }
    }

    private class RawJobSnapshot(val file:File,val digest:String,
                                 private val owner:RawLease157):AutoCloseable {
        fun verifiedDigest(uri:Uri):String {
            // The single private file was hashed while copying, closed for data writes, and is still owned.
            // Do not accept a content URI, a metadata-only identity, or a digest cached before this copy.
            check(owner.isOpen&&uri==Uri.fromFile(file)){"portrait: source is not this live private ticket"}
            return digest
        }
        var draft123:RawNeutral123?=null
        override fun close(){
            try{ draft123?.close() }finally{owner.close()}
        }
    }
    /** Optional actual-IO trial. One private byte-identical source through all LibRaw passes.
     * Its copy and hash belong within the job clock, never in preview warm-up. */
    private fun rawJobSnapshot(uri:Uri,checkpoint:()->Unit,trace:ExportPerf.Trace,
                               journalEntry12:CaptureSourceJournal11.Entry?=null,local188:PrivateFace188?=null):RawJobSnapshot? {

        val owner=RawLease157.open(context.cacheDir){removed->
            trace.count("rawJobAbandonedTempRemoved",removed.toLong())
        }?:run{
            trace.count("rawJobSnapshotOpenDenied",1);return null
        }
        val file=owner.file
        var complete=false
        try {
            val limit=minOf(RawLease157.MAX_BYTES,GuidedBandTone.rawRoom157(context.cacheDir))
            if(limit<=0){trace.count("rawJobSnapshotSpaceDenied",1);return null}
            val hash=java.security.MessageDigest.getInstance("SHA-256")
            var copied=0L
            ExportPerf.measure(trace,"rawJobSnapshotCopyAndHash"){
                val stream=local188?.open(uri)?:if(journalEntry12==null)requireNotNull(resolver.openInputStream(uri))
                    else java.nio.file.Files.newInputStream(journalEntry12.source.toPath(),
                        java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                stream.use { from ->
                    copied=owner.copy(context.cacheDir,from,limit,hash,checkpoint)
                }
            }
            if(copied<=0||file.length()!=copied)throw java.io.EOFException("immutable RAW copy was not complete")
            checkpoint()
            val identity=hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            if(journalEntry12!=null){
                if(identity!=journalEntry12.sha||copied!=journalEntry12.bytes)
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,
                        "Preserved original changed before the private RAW snapshot")
                trace.count("raw12OwnedJournalSnapshotVerified",1)
            }
            trace.count("rawJobSnapshotCopiedBytes",copied);trace.count("rawJobSnapshotCopies",1)
            return RawJobSnapshot(file,identity,owner).also{complete=true}
        }catch(e:java.io.IOException){
            trace.count("rawJobSnapshotCopyDenied",1);return null
        }finally{if(!complete)owner.close()}
    }

    /** Ticket owner, not a static cache. Hold until all in-ticket retries/consumers have exited. */
    private class RawAheadTicket12(private val context:Context,private val uri:Uri,
        private val digest:String,private val trace:ExportPerf.Trace):java.io.Closeable {
        private val serial=NikonRaw.SerialP6(context,uri,digest)
        private var owner:RawP6Worker12<NikonRaw.FullGraphP6>?=null
        private var width=0
        private var height=0
        private var neutralReturnedNs=0L

        fun tryEarlier(sensor:NikonRaw.Info,before:Boolean){
            if(owner!=null)return
            val extra=if(before) NikonRaw.halfOverlapCost26(sensor)?:return else 0L
            startAfterHalf(sensor.width,sensor.height,extra)
            trace.count(if(owner==null)"early15Declined" else if(before)"early15Double" else "early15AfterJni",1)
        }
        fun startAfterHalf(w:Int,h:Int,extraHalfBytes:Long=0L){
            if(owner!=null||trace.raw12AheadPortraitNativeBytes<=0L)return
            val pixels=w.toLong()*h
            if(w<=0||h<=0||pixels !in 1L..65_000_000L||RenderMemory.remainingHeap()<(48L shl 20)||
                context.cacheDir.usableSpace<10L*pixels+(256L shl 20)){
                trace.count("raw12AheadGeometryHeapOrDiskDenied",1);return
            }
            val lease=ExportPressure.reserveRawAhead12(trace.raw12AheadPortraitNativeBytes+extraHalfBytes)
            if(lease==null){trace.count("raw12AheadSystemDenied",1);return}
            width=w;height=h
            val wkr=try{RawP6Worker12<NikonRaw.FullGraphP6>({ requestedStop ->
                val priority=if(trace.value("raw14Background")>0)android.os.Process.THREAD_PRIORITY_BACKGROUND
                    else if(ExportPressure.readyAesDecision().pressure==QueuedMonitorPressure.PASSIVE)
                        android.os.Process.THREAD_PRIORITY_DEFAULT else 3
                try{android.os.Process.setThreadPriority(priority)}
                catch(e:SecurityException){throw java.io.IOException("cannot establish RAW worker priority",e)}
                trace.count("raw14WorkerNice",android.os.Process.getThreadPriority(android.os.Process.myTid()).toLong())
                var resampleAt=0L
                fun childCheck() {
                    if(requestedStop.getAsBoolean())throw kotlinx.coroutines.CancellationException("private P6 owner stopped")
                    val ts=System.nanoTime()
                    if(ts>=resampleAt){
                        if(!lease.stillFits()){
                            trace.count("raw12AheadResourceRevoked",1)
                            throw kotlinx.coroutines.CancellationException("private P6 monitor or budget changed")
                        }
                        resampleAt=ts+100_000_000L
                    }
                }
                childCheck()
                NikonRaw.prepareFullGraphP6(context,uri,::childCheck,trace,digest)
            },lease)}catch(t:Throwable){lease.close();throw t}
            try{
                wkr.start()
                owner=wkr
                trace.count("raw12AheadStarted",1);trace.maximum("raw12AheadReservedBytes",lease.nativeAndModelBytes)
            }catch(e:RuntimeException){trace.count("raw12AheadCouldNotLaunch",1)}
        }

        fun markNeutralAnalysisReturned(){neutralReturnedNs=System.nanoTime()}

        fun borrow(expectedUri:Uri,checkpoint:()->Unit):NikonRaw.FullGraphP6? {
            check(expectedUri==uri){"RAW ticket source changed"}
            val w=owner?:return serial.borrow(checkpoint)
            val begin=System.nanoTime()
            val p=try{w.await(Runnable{checkpoint()})}
                finally{trace.time("raw12AheadJoinWait",System.nanoTime()-begin)}
            val start=w.startedNs();val end=w.finishedNs()
            if(start>0&&end>=start){
                trace.maximum("raw12AheadWholeWorkerNs",end-start)
                val lo=trace.value("raw26HalfBeginNs")
                val hi=trace.value("raw26HalfEndNs")
                if(hi>lo&&lo>0)trace.maximum("raw26OverlapHalfWorkerNs",(minOf(end,hi)-maxOf(start,lo)).coerceAtLeast(0L))
                if(neutralReturnedNs>=start)trace.maximum("raw12AheadSharedIntervalNs",minOf(end,neutralReturnedNs)-start)
            }
            if(p==null||!p.matches(uri,digest,width,height)){
                trace.count("raw12AheadSerialFallback",1)
                w.failureKind()?.let{trace.count("raw12AheadFailure"+it,1)}
                // No mismatching or dead P6 retains the single slot against exact serial fallback.
                w.close();owner=null
                return serial.borrow(checkpoint)
            }
            trace.count("raw12AheadVerifiedP6Borrow",1)
            return p
        }

        override fun close(){try{owner?.close()}finally{serial.close()}}
    }

    private fun verifyPlainJpeg52(uri:Uri,name:String) {
        require(name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg")){"此人像组合仅支持普通 SDR JPEG"}
        requireNotNull(resolver.openInputStream(uri)).buffered().use {
            ReshapeJpeg31.checkSdrHeader(java.io.DataInputStream(it))
        }
    }

    // Prepare a single full catalog before portrait selection. The shape detector uses
    // eye landmarks, so its indices are never passed to the skin/retouch detector.
    private fun shapeSkin53(d:Decoded,r:FinishRecipe,export:Boolean,prior:SkinGrade44?,check:()->Unit):SkinGrade44? {
        if(r.color.skinGuard?.active!=true)return null
        val uri=requireNotNull(d.sourceUri)
        val sha=d.editorSourceSha?:PortraitHost.digest(context,uri,check)
        val name=resolveSourceName(uri,d.photo.filename)
        return SkinGrade44.prepare(context,uri,name,r,sha,prior,check,isExport52=export,
            borrowedShape53=d.takeIf{export}){
            decode(uri,name,portraitNeutralRecipe12(),true,null,check)
        }
    }

    private fun <T> withShapeGrade52(d:Decoded,r:FinishRecipe,session:PortraitHost.Session?,skin:SkinGrade44?,
                                    export:Boolean,check:()->Unit,render:()->T):T {
        check()
        require((r.color.skinGuard?.active==true)==(skin!=null))
        require(session==null || skin==null || session.frame.sourceSha256==skin.info.first){"塑形与肤色保护原片不一致"}
        val prep=if(BaseColorRuntime.needs(r.color))prepareBase(requireNotNull(d.sourceUri),d.photo.filename,r,
            d.editorSourceSha?:session?.frame?.sourceSha256?:skin?.info?.first,check,isExport12=export,
            shapeSession52=session,shapeSkin53=skin)
            else null
        // Point operations consume absolute source rows. No intermediate file, no
        // independently fitted per-stripe Aes views and no geometry inside prediction.
        return BaseColorRuntime.use(prep,render)
    }

    @Synchronized
    private fun shapePreview48(d:Decoded,r:FinishRecipe,check:()->Unit):Bitmap {
        verifyPlainJpeg52(requireNotNull(d.sourceUri),d.photo.filename)
        val mesh=ShapeRender48.mesh(context,d,r,check)
        val skin=shapeSkin53(d,r,false,null,check)
        return portraitSession12(requireNotNull(d.sourceUri),d.photo.filename,r,d.sourceWidth,d.sourceHeight,
            d.originalOrientation,{},check,null,null,skin44=skin).use { session ->
            if(session!=null) {
                require(d.editorSourceSha==null || d.editorSourceSha==session.frame.sourceSha256){"原片已变更，请重新打开"}
            }
            withShapeGrade52(d,r,session,skin,false,check){ ShapeRender48.apply(d.bitmap,mesh,session,r,check) }
        }
    }

    private fun shapeJpeg48(uri:Uri,name:String,r:FinishRecipe,captured:Long?,warn:(String)->Unit,check:()->Unit):File {
        ShapeRender48.validate(r)
        verifyPlainJpeg52(uri,name)
        FinishProgress47.current()?.stage("分析塑形人物")
        val sha=PortraitHost.digest(context,uri,check)
        val d=decode(uri,name,r,true,captured,check).copy(editorSourceSha=sha)
        try {
            val mesh=ShapeRender48.mesh(context,d,r,check)
            val skin=shapeSkin53(d,r,true,null,check)
            val native=r.color.portrait?.takeIf{it.active && it.nativeTexture}
            // Native processing owns its own 832 field. Only prediction may prepare a proxy session.
            val ordinary=if(native!=null)null else portraitSession12(uri,name,r,d.sourceWidth,d.sourceHeight,
                d.originalOrientation,warn,check,"Shape48",null,borrowedNeutral12=d.bitmap,skin44=skin)
            return ordinary.use { session ->
                require(session==null || session.frame.sourceSha256==sha){"塑形分析期间原片发生变化"}
                check()
                withShapeGrade52(d,r,session,skin,true,check) {
                    FinishProgress47.current()?.stage("渲染塑形")
                    if(r.export.sizeMode==SizeMode.SOURCE){
                        if(native!=null)ReshapeJpeg31.stageNative54(context,d,r,mesh,
                            prepare={ source -> OriginalPortrait.prepare(context,uri,source,native,
                                {portraitNeutral(uri,name,check)},warn,check,d.originalOrientation,skin,
                                shapeSha54=sha,borrowed54=d.bitmap) },
                            stripes={ band -> ShapeRender48.stripes(null,r,d.sourceWidth,d.sourceHeight,band,check) },
                            checkpoint=check)
                        else if(ReshapeJpeg31.standalone52(r))ReshapeJpeg31.stage(context,d,r,mesh,checkpoint=check)
                        else ReshapeJpeg31.stagePortrait48(context,d,r,mesh,
                            ShapeRender48.stripes(session,r,d.sourceWidth,d.sourceHeight,check=check),check)
                    }else{
                        val exif=requireNotNull(resolver.openInputStream(uri)).use { ExifInterface(it) }
                        val social=decode(uri,name,r,false,captured,check)
                        val out=try {
                            require(PortraitHost.digest(context,uri,check)==sha){"原片已变化，请重新打开"}
                            ShapeRender48.apply(social.bitmap,mesh,session,r,check)
                        }finally{social.bitmap.recycle()}
                        try {
                            val file=File.createTempFile("finish-", ".jpg",context.cacheDir)
                            try {
                                file.outputStream().use { stream ->
                                    check(out.compress(Bitmap.CompressFormat.JPEG,r.export.jpegQuality,stream)){"JPEG 编码失败"}
                                }
                                FinishJpegExif.write(file,exif,r,out.width,out.height,false,true)
                                check()
                                file
                            }catch(t:Throwable){file.delete();throw t}
                        }finally{out.recycle()}
                    }
                }.also { staged ->
                    try {
                        check()
                        skin?.verifyExport(context,check)
                        check()
                    } catch(t:Throwable) { staged.delete();throw t }
                }
            }
        }finally{d.bitmap.recycle()}
    }

    /** Manual 1:1 inspection only. Use the same encoder as delivery and hold a single
     * private descriptor for all viewports. Never reserve a media row or enqueue a ticket. */
    internal fun openShapeDetail54(d:Decoded,r:FinishRecipe,checkpoint:()->Unit):EditorJpegOriginal {
        require(r.export.sizeMode==SizeMode.SOURCE && !d.editorOffline && d.rawPreview==null)
        val record=ShapeRender48.validate(r)
        val uri=requireNotNull(d.sourceUri)
        val epoch=aesPortraitEpoch12(r)
        val lease=if(ReshapeHistory48.needsPerson(record))MaskModels.lease12(MaskModel.PERSON) else null
        fun verify(){
            checkpoint()
            checkAesPortraitEpoch12(epoch)
            AutoMaskResolver.checkLease12(lease)
        }
        verify()
        val identity=d.editorSourceSha?:PortraitHost.digest(context,uri,::verify)
        val staged=renderStill98(uri,d.photo.filename,r,null,{},::verify,png=false)
        try {
            verify()
            require(PortraitHost.digest(context,uri,::verify)==identity){"原片已变化，请重新打开"}
            return EditorJpegOriginal.openStaged54(resolver,staged,d.sourceWidth,d.sourceHeight,::verify)
        }finally{staged.delete()}
    }

    internal fun renderJpeg(uri:Uri,name:String,recipe:FinishRecipe,captured:Long?,
        warn:(String)->Unit,checkpoint:()->Unit):File =
        withShareSource153(uri,name,recipe,checkpoint){source,actual->
            renderStill98(source,actual,recipe,captured,warn,checkpoint,png=false)
        }

    internal fun renderGalleryShare153(uri:Uri,name:String,recipe:FinishRecipe,
        warn:(String)->Unit,checkpoint:()->Unit):File = when(recipe.export.format){
        StillFormat129.JPEG -> renderJpeg(uri,name,recipe,null,warn,checkpoint)
        StillFormat129.PNG -> withShareSource153(uri,name,recipe,checkpoint){source,actual->
            renderNefPng(source,actual,recipe,warn,checkpoint)
        }
    }

    private fun withShareSource153(uri:Uri,name:String,recipe:FinishRecipe,
        checkpoint:()->Unit,render:(Uri,String)->File):File =
        if(uri.scheme!="content")render(uri,name)
        else {
            val expected=editorProxy.retainedSha142(uri)
            if(expected==null)render(uri,name)
            else {
                val actual=resolveSourceName(uri,name)
                checkEditorName150(uri,actual,recipe)
                expected150(uri)?.let{check(it==expected){"保留原片与本次编辑不符。"}}
                editorProxy.renderPinnedShare142(context,uri,expected,actual,checkpoint){copy->
                    render(copy,actual)
                }
            }
        }

    /** Manual, single-copy PNG. The caller supplies resolved masks; no queue reservation
     * or JPEG publication receipt can be reused. The private staging path never escapes. */
    @Synchronized
    internal fun publishNefPng(uri:Uri, name:String, recipe:FinishRecipe, warn:(String)->Unit,
        checkpoint:()->Unit, verifiedPending99:((Uri,String,Long)->Unit)?=null):Uri {
        OutputHold154.guard(recipe)
        val epoch=aesPortraitEpoch12(recipe)
        val check99=aesEpochCheckpoint12(epoch,checkpoint)
        check99()
        val path=prePublish12Path(name,recipe,null)
        val gate150=Publication150()
        return PngPublication99.publish(context,path.table,path.folder,path.name.removeSuffix(".jpg").removeSuffix(".png")+".png",
            render={stagePng150(uri,name,recipe,warn,check99,gate150)},checkpoint=check99,verified=verifiedPending99,
            commit={publish->
                gate150.verify?.invoke()
                fun finish(){
                    if(Thread.currentThread().isInterrupted)throw kotlinx.coroutines.CancellationException()
                    checkAesPortraitEpoch12(epoch)
                    publish()
                }
                if(epoch==null)finish() else PortraitHost.withModelMutation12(::finish)
            })
    }

    /** Private SDR staging output. Caller owns the returned file, including cancellation cleanup.
     * No JPEG scan, JPEG recovery or public MediaStore row is involved. */
    internal fun renderNefPng(uri:Uri,name:String,recipe:FinishRecipe,
        warn:(String)->Unit,checkpoint:()->Unit):File = stagePng150(uri,name,recipe,warn,checkpoint,null)
    private fun stagePng150(uri:Uri,name:String,recipe:FinishRecipe,
        warn:(String)->Unit,checkpoint:()->Unit,gate150:Publication150?):File {
        require(recipe.export.sizeMode==SizeMode.SOURCE && !recipe.export.ultraHdr &&
            recipe.color.reshape==null && recipe.automaticMasks.isEmpty()) {
            "PNG 仅支持已完成蒙版准备的原尺寸 SDR NEF 显影，不支持塑形或 HDR。"
        }
        return renderStill98(uri,name,recipe,null,warn,checkpoint,png=true,gate150=gate150)
    }

    private fun renderStill98(uri:Uri,name:String,request177:FinishRecipe,captured:Long?,
        warn:(String)->Unit,checkpoint:()->Unit,png:Boolean,gate150:Publication150?=null):File {
        OutputHold154.guard(request177)
        AutoMaskResolver.requireRenderable178(request177)
        // Resolve only after publication recovery. Never alter persisted recipe or ticket identity.
        val recipe=LookProof177.bind(request177,context.filesDir,checkpoint).effective254()
        if(useStandaloneGpu(recipe)){
            val meter=standaloneExportTrace(recipe)
            try{return ExportPerf.record(meter){renderStill98(uri,name,recipe,captured,warn,checkpoint,png,gate150)}}
            finally{
                Log.i("NLinkGpuCandidate",meter.describe())
                if(png && BuildConfig.DEBUG)Log.i("NLinkRaw12Default","PNG101 "+
                    listOf("pngSerial102","pngQueued101","pngHuff101","encodeSlots","encodeQueueHigh",
                        "cpu66Bands","rawSpool18Taken").joinToString(" "){"$it="+meter.value(it)})
            }
        }
        if(png && BuildConfig.DEBUG){
            ExportPerf.current()?.let { meter->
                if(File(context.cacheDir,"png-serial102").isFile())meter.maximum("pngSerial102",1L)
                if(File(context.cacheDir,"png-huff101").isFile())meter.maximum("pngHuff101",1L)
            }
        }
        // Sweep last process's abandoned look before space admission, never in UI/strip loops.
        if(!Thread.currentThread().isInterrupted &&
            android.os.Looper.myLooper()!==android.os.Looper.getMainLooper()){
            LookSpool.recoverOnce145(context.cacheDir.toPath())
        }
        val actualName=resolveSourceName(uri,name)
        if(uri.scheme=="content")checkEditorName150(uri,actualName,recipe)
        if(png)require(actualName.endsWith(".nef",true) && RawNative.available && NikonRaw.acceptsFullGraph(recipe,pngSink=png)) {
            "无法以当前设置对 NEF 做全尺寸 PNG 显影。"
        }
        if(BuildConfig.NLINK_RGB_HTP190)check(!Htp14.strictActive190()){"不允许嵌套出片。"}
        if(recipe.color.reshape!=null)return shapeJpeg48(uri,actualName,recipe,captured,warn,checkpoint)
        if(BuildConfig.NLINK_RGB_HTP190 && RawSpool145.ordinary255 &&
            (Htp14.daily249() || BuildConfig.BUILD_TYPE=="preview") && ExportPerf.current()==null &&
            (PortraitRoute190.eligible(actualName,recipe) ||
                (Htp14.daily249() && PortraitDaily249.eligible(actualName,recipe)) ||
                (PortraitRoute190.blemish216(actualName,recipe) && Htp14.opted216(context))) &&
            (!Htp14.daily249() || NpuPolicy253.allowed(context)) && Htp14.preview190(context)){
            val lease249=if(Htp14.daily249())Htp14.export249(PortraitDaily249.safe()) else null
            try {
            if(Htp14.daily249() && !Htp14.admitted249(lease249))
                return renderResolved190(uri,actualName,recipe,captured,warn,checkpoint,png,gate150)
            val use216=PortraitRoute190.blemish216(actualName,recipe) && Htp14.opted216(context)
            val selected197=recipe.color.portrait?.steps.orEmpty().filter{it.active &&
                (it.algorithm=="wrinkles_v2" || it.algorithm=="body_skin_unify" ||
                 (use216 && it.algorithm=="blemish_multihead"))}.map{it.algorithm}.distinct().toTypedArray()
            return PortraitRoute190.run(checkpoint,{
                Htp14.strict197(context,selected197){
                    val pressure=ExportPressure.packetPressure76()
                    pressure.status==QueuedMonitorPressure.PASSIVE && PortraitHost.fits125(
                        RenderMemory.remainingHeap(),pressure,ExportPressure.allowRawOverlap101())
                }
            },
                Htp14::strictActive190,Htp14::failed190) {
                if(Htp14.contexts197() && !png && recipe.color.aes?.active==true &&
                    (Htp14.daily249() || File(context.cacheDir,"htp14-ahead219").isFile)){
                    val first219=recipe.color.portrait?.steps.orEmpty().filter{it.active}.take(2)
                    if(first219.map{it.algorithm}==listOf("textured","face_skin_unify") &&
                       first219.all{it.minFacePercent==0 && it.target==com.nikonlink.portrait.api.Target.MAIN_FACE}){
                        checkpoint()
                        Htp14.preopen219(PortraitHost.root(context))
                    }
                }
                renderResolved190(uri,actualName,recipe,captured,warn,checkpoint,png,gate150)
            }
            }finally{lease249?.close()}
        }
        return renderResolved190(uri,actualName,recipe,captured,warn,checkpoint,png,gate150)
    }

    private fun renderResolved190(uri:Uri,actualName:String,recipe:FinishRecipe,captured:Long?,
        warn:(String)->Unit,checkpoint:()->Unit,png:Boolean,gate150:Publication150?):File {
        val trace=ExportPerf.current()
        if(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 && trace!=null && trace.audit79==null) {
            trace.audit79=AesGuard79.request{ File(context.cacheDir,it).isFile }
            if(trace.audit79==null){
                if(File(context.cacheDir,"aes-cache106").isFile)trace.maximum("reuse106",1L)
                if(File(context.cacheDir,"aes-exact106").isFile)trace.maximum("exactGpuLut14",1L)
                if(File(context.cacheDir,"aes-verify106").isFile)trace.maximum("exactGpuLut14Verify",1L)
            }
            if(File(context.cacheDir,"aes-math94").isFile &&
                (trace.audit79==null || trace.audit79?.mode==AesGuard79.REFERENCE)){
                trace.maximum("math94",1L)
            }
            if(File(context.cacheDir,"aes-neon86").isFile &&
                (trace.audit79==null || trace.audit79?.mode==AesGuard79.REFERENCE)){
                trace.count("neon86",1)
                if(File(context.cacheDir,"aes-bulk91").isFile)trace.count("bulk91",1)
            }
        }
        val initialRoute=aesExportRoute(recipe,trace)
        if(BuildConfig.NLINK_HTP14&&BuildConfig.DEBUG&&File(context.cacheDir,"paced15").isFile())
            trace?.count("paced15",1)
        val jpeg15=BuildConfig.NLINK_HTP14&&BuildConfig.DEBUG&&
            (actualName.endsWith(".jpg",true)||actualName.endsWith(".jpeg",true))
        // Profile switches only affect scheduling. All recipes use the same JPEG guide.
        if(jpeg15 && !File(context.cacheDir,"jpeg-guide27-reference").isFile())
            trace?.count("jpegGuide27",1)
        if(trace!=null && jpeg15){
            // Enable only the bounded JPEG guide's one-shot recovery. This does
            // not select a different tone algorithm, change admission or extend waits.
            val policy=GuideFence24.policy(jpeg15){ File(context.cacheDir,it).isFile }
            if(policy!=GuideFence24.Policy.DISABLED)trace.count("guideRecover24",1)
            if(policy==GuideFence24.Policy.INJECT)trace.count("guideTimeout24",1)
        }
        if(jpeg15 && trace!=null && trace.value("globalGuide15")==1L && File(context.cacheDir,"early-guide44").isFile())
            trace.count("earlyGuide44",1)
        if(BuildConfig.DEBUG && jpeg15 && trace!=null && trace.value("globalGuide15")==1L &&
            File(context.cacheDir,"guide-window46").isFile()){
            trace.count("guideWindow46",1)
            val serial=File(context.cacheDir,"guide-serial51").isFile
            val ahead=File(context.cacheDir,"guide-ahead51").isFile
            if(serial!=ahead)trace.count("guideSchedule51",if(ahead)2L else 1L)
        }
        if(jpeg15 && trace!=null && trace.value("globalGuide15")==1L && File(context.cacheDir,"guard23").isFile())
            trace.count("guard23",1)
        if(jpeg15 && trace!=null && trace.value("globalGuide15")==1L && File(context.cacheDir,"gamut43").isFile())
            trace.count("gamut43",1)
        if(BuildConfig.NLINK_HTP14 && File(context.cacheDir,"nonnegative17").isFile())trace?.count("nonnegative17",1)
        if(jpeg15 && trace!=null && trace.value("globalGuide15")==1L &&
            File(context.cacheDir,"jpeg-look-spool17").isFile()){
            trace.count("jpegLookSpool17",1)
            PairArm49.arm(context.cacheDir,trace)
            if(File(context.cacheDir,"jpeg-repair20").isFile()){
                trace.count("jpegRepair20",1)
                if(File(context.cacheDir,"jpeg-prefeed21").isFile())trace.count("jpegPrefeed21",1)
                if(File(context.cacheDir,"repair-ahead54").isFile())trace.count("repair54Request",1)
            }
            if(File(context.cacheDir,"jpeg-look-spool17-fail").isFile())trace.count("jpegLookSpool17Fail",1)
        }
        if(jpeg15 && File(context.cacheDir,"jpeg-ahead16").isFile())trace?.count("jpegAhead16",1)
        if(jpeg15 && File(context.cacheDir,"staged-jpeg16").isFile())trace?.count("stagedJpeg16",1)
        if(!jpeg15&&BuildConfig.NLINK_HTP14&&trace!=null&&trace.value("serialJpeg15")==0L)
            trace.count("serialJpeg15",1)
        val stream15=jpeg15&&initialRoute.ready&&recipe.export.sizeMode==SizeMode.SOURCE&&
            trace!=null&&trace.value("serialJpeg15")==0L&&trace.suppressOrdinaryRaw12!=true
        val route=if(stream15){
            trace?.count("jpegStream15",1)
            trace?.portraitNarrowBands12=true
            if(!File(context.cacheDir,"legacy14-cadence").isFile())trace?.count("raw14Budget",1)
            AesColorRoute(initialRoute.gpu,initialRoute.ready,initialRoute.quantMilliCode,initialRoute.join,jpegStream15=true)
        }else initialRoute
        val productIntent12=BuildConfig.NLINK_RAW12_PRODUCT&&trace?.suppressOrdinaryRaw12!=true&&
            RawGuideEligibility.supported(actualName,recipe,route,allowPointwise=BuildConfig.NLINK_HTP14 &&
                !File(context.cacheDir,"legacy15-point").isFile())
        // Social exports need the same verified portrait field, but no full-size guide.
        val socialReuse=recipe.export.sizeMode==SizeMode.SOCIAL&&route.ready&&
            trace?.suppressOrdinaryRaw12!=true&&recipe.color.portrait?.active==true&&actualName.endsWith(".nef",true)
        val trySnapshot12=productIntent12||socialReuse||((trace?.aesReusePortraitField==true||trace?.portraitLockedDraft12==true)&&
            route.ready&&recipe.color.portrait?.active==true&&actualName.endsWith(".nef",true))
        val journalRoot=File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)
        val local=if(trySnapshot12&&uri.scheme=="file"&&uri.authority.isNullOrEmpty()&&
            uri.query==null&&uri.fragment==null)uri.path?.let { File(it) } else null
        val journalEntry12=local?.let{CaptureSourceJournal11(journalRoot).rawSnapshotEntry12(it)}
        // A gallery file must not sidestep a damaged capture journal. Content URIs
        // and local imports use one hashed, job-owned copy for analysis + render.
        val imported=(productIntent12||socialReuse)&&local!=null&&RawGuideEligibility.importedFile(local,journalRoot)
        if(BuildConfig.NLINK_HTP14)recipe.color.portrait?.takeIf{it.active}?.let {
            Htp14.prewarm(context,PortraitHost.root(context),*it.steps.map{step->step.algorithm}.toTypedArray())
        }
        // HDR opens the source separately for EXIF, gain map and base image.
        // Give all of them the same owned bytes and recheck before release.
        val local188=if(!trySnapshot12 && trace==null && expected150.get()==null && uri.scheme=="file" &&
            actualName.endsWith(".nef",true) && recipe.color.portrait?.active==true && recipe.color.aes?.active==true)
            PrivateFace188.select(context,uri,recipe,route,ExportPressure.packetPressure76(),RenderMemory.remainingHeap())
            else null
        val public150=if(uri.scheme=="content" && actualName.endsWith(".nef",true))PublicRaw150(uri)
            else local188?.let{PublicRaw150(uri,it)}
        val snapshot=if(public150!=null || (trySnapshot12&&(uri.scheme=="content"||journalEntry12!=null||imported))){
            val meter=trace?:standaloneExportTrace(recipe)
            rawJobSnapshot(uri,checkpoint,meter,journalEntry12,local188)
        }else null
        if(public150==null&&trace?.portraitLockedDraft12==true&&snapshot==null)
            throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,
                "Required byte-verified private RAW snapshot was not acquired")
        return snapshot.use { owned->
        val input=owned?.let{Uri.fromFile(it.file)}?:uri
        val stable12=owned?.verifiedDigest(input)
        public150?.acquired(stable12)
        val normal12=productIntent12&&stable12!=null
        val selected12=if(normal12)AesColorRoute(route.gpu,route.ready,route.quantMilliCode,route.join,raw12Product=true)else route
        if(normal12){
            trace?.count("raw12ProductDefaultAdmitted",1)
            trace?.count(when {journalEntry12!=null->"raw12CaptureSource"; imported->"raw12FileSource"
                else->"raw12ContentSource"},1)
        }
        // The private export owns the immutable NEF and any retained P6 until every
        // consumer has stopped. Recheck memory, thermal and cadence on the worker.
        if((normal12||socialReuse)&&trace!=null&&trace.value("serialControl")==0L){
            if(BuildConfig.DEBUG&&BuildConfig.NLINK_HTP14){
                if(trace.value("disableEarly15")==0L&&trace.value("enableEarly15")==0L&&
                    !File(context.cacheDir,"legacy15-raw").isFile()) trace.count("enableEarly15",1)
                if(trace.value("legacyGuard15")==0L&&!File(context.cacheDir,"legacy15-guard").isFile())
                    trace.count("guard15",1)
                if(File(context.cacheDir,"parallel-guard15").isFile())trace.count("splitGuard15",1)
                if(normal12&&File(context.cacheDir,"raw-guide-index17").isFile())trace.count("rawGuideIndex17",1)
                if(normal12&&File(context.cacheDir,"raw-fence99").isFile())trace.maximum("rawFence99",1)
                if(normal12){
                    // Limit these to the verified NEF graph. Individual bands still
                    // re-check memory, thermal pressure, monitor cadence and CPU load.
                    val paired=!File(context.cacheDir,"legacy-final101").isFile()
                    if(paired||File(context.cacheDir,"raw-spool-ahead18").isFile())
                        trace.maximum("rawSpoolAhead18",1L)
                    if(paired||File(context.cacheDir,"raw-four99").isFile())
                        trace.maximum("cpu66Four",1L)
                }
                if(normal12 && trace.audit79==null && !File(context.cacheDir,"raw-photo19").isFile()){
                    if(File(context.cacheDir,"clock124").isFile())trace.clock124=RawClock124()
                    if(trace.value("reuse106")==1L && File(context.cacheDir,"vector124").isFile())
                        trace.maximum("vector124",1)
                    if(File(context.cacheDir,"compact124").isFile())trace.maximum("compact124",1)
                    if(File(context.cacheDir,"draft123").isFile())trace.maximum("draft123",1)
                    val verify123=when{
                        File(context.cacheDir,"observe123").isFile()->1
                        File(context.cacheDir,"check123").isFile()->{
                            val cool=runCatching { context.getSystemService(android.os.PowerManager::class.java)
                                ?.currentThermalStatus?.let{it in 0..1}==true }.getOrDefault(false)
                            if(cool && Runtime.getRuntime().availableProcessors()>=4)2 else 1
                        }
                        else->0
                    }
                    if(verify123!=0)trace.maximum("check123",verify123.toLong())
                    if(File(context.cacheDir,"guide122").isFile()){
                        trace.maximum("guide122",1)
                        if(File(context.cacheDir,"front125").isFile())trace.maximum("front125",1)
                    }
                    if(File(context.cacheDir,"portrait121").isFile()){
                        trace.maximum("portrait121",1)
                        if(File(context.cacheDir,"owned121").isFile()){
                            trace.maximum("owned121",1)
                            if(File(context.cacheDir,"write122").isFile())trace.maximum("write122",1)
                        }
                    }
                    val batch=when{
                        File(context.cacheDir,"lut121-refuse").isFile()->3L
                        File(context.cacheDir,"lut121-verify").isFile()->1L
                        File(context.cacheDir,"lut121-commit").isFile()->2L
                        else->0L
                    }
                    if(batch!=0L)trace.maximum("photo121",batch)
                }
                if(normal12&&File(context.cacheDir,"raw-photo19").isFile()){
                    trace.count("rawPhoto19",1)
                    if(File(context.cacheDir,"raw-photo19-verify").isFile())trace.count("rawPhoto19Verify",1)
                }
                if(File(context.cacheDir,"wide15").isFile())trace.count("wide15",1)
                if(File(context.cacheDir,"legacy15-guide").isFile())trace.count("serialGuide15",1)
                if(!File(context.cacheDir,"legacy14-cadence").isFile())trace.count("raw14Budget",1)
                if(!File(context.cacheDir,"legacy14-repair").isFile()&&trace.value("single14")==0L){
                    trace.raw12BandsPacked=2
                    trace.raw12KeepGuideProgress=true
                    if(trace.value("parallelRepair14")==0L)trace.count("parallelRepair14",1)
                }
            }
            trace.raw12NativeGuideStats=true
            trace.portraitNarrowBands12=true
            if(recipe.color.portrait?.active==true&&trace.raw12AheadPortraitNativeBytes==0L)
                trace.raw12AheadPortraitNativeBytes=512L shl 20
        }
        val ahead=if(trace!=null&&(normal12||trace.raw12AheadPortraitNativeBytes>0)&&stable12!=null&&
            actualName.endsWith(".nef",true)&&!recipe.export.ultraHdr&&
            recipe.color.rawDevelop==RawDevelopMode.LINEAR&&recipe.color.portrait?.nativeTexture!=true&&
            recipe.color.aes?.active==true&&(socialReuse||NikonRaw.acceptsFullGraph(recipe,pngSink=png)))
            RawAheadTicket12(context,input,stable12,trace)else null
        ahead.use {
        if(BaseColorRuntime.needs(recipe.color))FinishProgress47.current()?.stage(
            if(recipe.color.aes?.active==true)"分析智能底色" else "准备调色")
        val proof143=if(BuildConfig.BUILD_TYPE=="preview" && actualName.endsWith(".nef",true) &&
            !recipe.export.ultraHdr && recipe.export.sizeMode==SizeMode.SOURCE &&
            recipe.color.rawDevelop==RawDevelopMode.LINEAR && recipe.color.aes?.active==true &&
            recipe.color.portrait?.let{it.active && !it.nativeTexture}==true)
            FinishProgress47.current()?.begin143() else null
        val prep=prepareBase(input,actualName,recipe,stable12,checkpoint,
            stream15||(owned!=null&&(normal12||socialReuse||trace?.aesReusePortraitField==true)),
            ownedRaw12=owned,isExport12=true,product12=normal12||socialReuse,publicOwner156=public150,
            onVerifiedNeutral12=ahead?.let { x -> { w:Int,h:Int -> x.startAfterHalf(w,h) } },
            onHalfStage26=if(ahead!=null&&trace?.value("enableEarly15")==1L)ahead::tryEarlier else null)?.also { it.exportRoute=selected12 }
        proof143?.prepared(prep?.portraitField!=null)
        stage94?.let { Log.i("NLinkRaw12Default","PREP96 ready");it.ready() }
        ahead?.markNeutralAnalysisReturned()
        trace?.count("aesReadyRouteEnabled",if(route.ready)1L else 0L)
        BaseColorRuntime.use(prep){
            val staged44=try{renderJpegInternal(input,actualName,recipe,captured,warn,checkpoint,png,rawAhead12=ahead,png=png,draftOwner123=owned)}
            catch(retry:AesRetryWholeImage){
                retry.requireCleanRetry215()
                if(BuildConfig.BUILD_TYPE=="preview")Log.i("NLinkNikonRaw","AES147_WHOLE_RETRY discarded=1")
                proof143?.retry()
                FinishProgress47.current()?.stage("重新渲染图像")
                com.nikonlink.app.camera.liveview.video.Review04Avc.event("aes-whole-retry-before-publish")
                checkpoint()
                // Inner source encoder unwinds (including pending temporary JPEG and leases)
                // before re-entry; keep this source's already verified prediction, never reuse a different photo.
                val trace=ExportPerf.current()?:standaloneExportTrace(recipe)
                trace.count("aesExactWholeRetryBeforePublish",1)
                trace.count("aesDiscardedGpuPixels",trace.value("aesGpuPixels"))
                trace.count("aesDiscardedReadyPixels",trace.value("aesReadyGpuPixels"))
                trace.count("aesDiscardedGpuBands",trace.value("aesGpuBands"))
                trace.discardScanlineAttempt?.invoke()
                requireNotNull(prep).useCpuOnly()
                prep.skin44?.restart()
                if(retry.realLateCadence&&com.nikonlink.app.camera.liveview.video.SystemCoop.mode==
                    com.nikonlink.app.camera.liveview.video.SystemCoop.Mode.LOCAL_DELAY_CPU_RETRY){
                    val start=System.nanoTime()
                    var stableSince=0L
                    var terminal="deadline"
                    com.nikonlink.app.camera.liveview.video.Review04Avc.event("aes-cpu-retry-park-start")
                    while(true){
                        checkpoint()
                        val now=System.nanoTime()
                        val q=ExportPressure.readyAesDecision()
                        if(q.pressure==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED){terminal="hard-gate";break}
                        if(q.pressure==QueuedMonitorPressure.PASSIVE){terminal="monitor-detached";break}
                        if(q.pressure==QueuedMonitorPressure.READY&&q.backlog in 0L..1L){
                            if(stableSince==0L)stableSince=now
                            if(now-stableSince>=130_000_000L){terminal="stable-guard-window";break}
                        }else stableSince=0L
                        if(now-start>=2_600_000_000L)break
                        Thread.sleep(12)
                    }
                    trace.count("aesCpuRetryParkedFor"+terminal,1)
                    trace.time("aesCpuRetryParkWait",System.nanoTime()-start)
                    com.nikonlink.app.camera.liveview.video.Review04Avc.event("aes-cpu-retry-park-end "+terminal)
                }
                ExportPerf.record(trace){renderJpegInternal(input,actualName,recipe,captured,warn,checkpoint,png,rawAhead12=ahead,png=png,draftOwner123=owned)}
            }
            try{
                if(recipe.color.skinGuard?.active==true)requireNotNull(prep?.skin44).verifyExport(context,checkpoint)
                if(public150!=null){
                    val digest=checkNotNull(stable12)
                    val size=checkNotNull(owned).file.length()
                    if(prep?.hot149?.public195==true){
                        // Recheck this lease on success (including an all-CPU retry) before releasing it.
                        checkpoint()
                        val bytes=java.nio.file.Files.newInputStream(owned.file.toPath(),
                            java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        check(PublicationSeal12.bytesMatch(bytes,size,digest,Runnable { checkpoint() })){
                            "导出期间 NEF 临时原件已更改，未发布照片。"
                        }
                        prep.checkpoint()
                    }
                    if(gate150==null)public150.finalCheck(digest,size,checkpoint)
                    else gate150.verify={public150.finalCheck(digest,size,checkpoint)}
                }
                staged44
            }catch(failure:Throwable){staged44.delete();throw failure}
        }
        }
        }
    }

    private fun renderJpegInternal(
        uri: Uri, name: String, recipe: FinishRecipe, captured: Long?,
        warn: (String) -> Unit, checkpoint: () -> Unit,
        forceRawGraph:Boolean,
        hdrComponent:Boolean=false,
        rawAhead12:RawAheadTicket12?=null,
        png:Boolean=false,
        draftOwner123:RawJobSnapshot?=null,
    ): File {
        if(useStandaloneGpu(recipe)){
            val trace=standaloneExportTrace(recipe)
            try { return ExportPerf.record(trace) { renderJpegInternal(uri,name,recipe,captured,warn,checkpoint,forceRawGraph,hdrComponent,rawAhead12,png,draftOwner123) } }
            finally { Log.i("NLinkGpuCandidate",trace.describe()) }
        }
        fun open(): InputStream = requireNotNull(resolver.openInputStream(uri)) { "无法读取原片" }
        fun compressedBytes():Long = try{
            resolver.openAssetFileDescriptor(uri,"r")?.use{fd->
                fd.length.takeIf{it>0}?:fd.parcelFileDescriptor.statSize
            }?:-1L
        }catch(_:java.io.IOException){-1L}
        if(recipe.export.ultraHdr){
            require(android.os.Build.VERSION.SDK_INT>=34){"本系统仅支持 SDR JPEG 导出"}
            FinishProgress47.current()?.stage("生成 HDR 图像")
            return renderHdrJpeg(uri,name,recipe,captured,checkpoint)
        }
        val perf=ExportPerf.current()
        FinishProgress47.current()?.stage(if(name.endsWith(".nef",true))"RAW 显影" else "读取原片")
        val normalizedSrgb=!hdrComponent
        val originalExif=ExportPerf.measure(perf,"exifRead") { runCatching { open().use { ExifInterface(it) } }.getOrNull() }
        FinishProgress47.current()?.shot244?.read(originalExif)
        val angle = originalExif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)?.takeIf { it in 1..8 } ?: 1
        val captureTime=originalExif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: originalExif?.getAttribute(ExifInterface.TAG_DATETIME)
            ?: captured?.let { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(it)) }
        val photo=FinishPhoto(originalExif?.let { ExportFrame.readExif(it) }
            ?: ExportFrame.ExifSummary(null,null,null,null,null,null),
            captureTime.orEmpty().take(10).replace(':','-'),name,captureTime.orEmpty().drop(11).take(8))
        val portrait=recipe.color.portrait?.takeIf{it.active}
        val hasBase=BaseColorRuntime.needs(recipe.color)
        if(portrait!=null)PortraitHost.preflight(context,portrait)
        val native=portrait?.takeIf{it.nativeTexture}
        require(native==null||recipe.export.sizeMode==SizeMode.SOURCE){"原尺度磨皮需要原图输出；选择常规磨皮才可导出社交尺寸"}
        require(native==null||recipe.photoLocal.optics.neutral){"原尺度磨皮暂不支持镜头几何校正"}
        val binder:((Int,Int)->PortraitHost.Session?)?=if(portrait==null||native!=null)null
            else { w,h ->
                val proof143=FinishProgress47.current()?.proof143
                proof143?.beginBind()
                val prepared236=if(hasBase)BaseColorRuntime.current(recipe.color) else null
                val memo=prepared236?.portraitField
                val take=memo?.takeIf{ cached ->
                    if(cached.uri!=uri.toString()||PortraitHost.digest(context,uri,checkpoint)!=cached.session.frame.sourceSha256 ||
                        cached.capture140?.matches(cached.session.frame.sourceSha256)==false)
                        throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,
                            "原片在智能底色分析后已变化；不会把旧分析套在新照片上。请重新提交原片。")
                    if(cached.modelGeneration!=PortraitHost.exportModelGeneration12()||cached.layer!=portrait)
                        throw BaseColorUnavailable(BaseColorUnavailable.Reason.MODEL,
                            "人像模型或配方在分析后已改变；此票未生成，请重试。")
                    val frame=cached.session.frame
                    val sizeOk=frame.width==w&&frame.height==h
                    val angleOk=frame.originalExifOrientation==angle
                    if(!sizeOk)perf?.count("miss120Dimensions",1)
                    if(!angleOk)perf?.count("miss120Orientation",1)
                    sizeOk&&angleOk
                }
                val bound244=if(take!=null){
                    val proof236=prepared236?.public158
                    val empty=if(proof236!=null)proof236.copy236(take,checkpoint,warn)
                        else take.session.copyNoFaceForTicket(take.modelGeneration,checkpoint,warn)
                    if(empty!=null){
                        if(BuildConfig.BUILD_TYPE=="preview")Log.i("NLinkNikonRaw","FACE189 reused=empty")
                        proof143?.copiedEmpty()
                        perf?.count("portraitTicketNoFaceReused",1)
                        empty
                    }else{
                        take.session.borrowExport120(checkpoint,warn).also {
                            if(BuildConfig.BUILD_TYPE=="preview")Log.i("NLinkNikonRaw","FACE189 reused=field")
                            proof143?.borrowed()
                            perf?.count("portraitTicketSparseReused",1)
                        }
                    }
                }else{
                    if(memo!=null)perf?.count("portraitTicketSparseNotEligible",1)
                    else if(hasBase)perf?.count("miss120NoField",1)
                    val skin=BaseColorRuntime.current(recipe.color)?.skin44
                    val draft=if(memo==null)draftOwner123?.draft123 else null
                    val prepared123=if(draft!=null && draftOwner123!=null){
                        val id=RawNeutral123.Key(draftOwner123.verifiedDigest(uri),w,h,angle,
                            PortraitHost.exportModelGeneration12(),portrait)
                        draft.useOnce(id,{
                            // Move FinalBinder's independent hash here; a mismatch must fail
                            // before any old analysis can be applied to the new bytes.
                            val actual=ExportPerf.measure(perf,"draft123VerifyWall"){
                                PortraitHost.digest(context,uri,checkpoint)
                            }
                            if(actual!=id.sha)throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH,
                                "原片在智能底色分析后已变化，请重新提交原片。")
                            perf?.count("draft123Verified",1L)
                        }){neutral->
                            checkpoint()
                            check(id.epoch==PortraitHost.exportModelGeneration12()){"人像模型已变化，请重试。"}
                            requireNotNull(portraitSession12(uri,name,recipe,w,h,angle,warn,checkpoint,
                                "FinalBinder",draftOwner123,skin44=skin,verifiedNeutral123=neutral)).also {
                                perf?.count("draft123Reused",1L)
                            }
                        }.also{if(it==null)perf?.count("draft123Expired",1L)}
                    }else null
                    (prepared123?:portraitSession12(uri,name,recipe,w,h,angle,warn,checkpoint,"FinalBinder",null,skin44=skin))
                        ?.also { local ->
                            proof143?.preparedAgain()
                            try {
                                if(hasBase)BaseColorRuntime.current(recipe.color)?.hot149?.bind(local,uri,recipe.color)
                            }catch(t:Throwable){local.close();throw t}
                        }
                }
                if(bound244!=null)FinishProgress47.current()?.shot244?.observedFaces(bound244.faces.size)
                bound244
            }
        val full:((org.nlink.portrait.NativePhoto.Source)->OriginalPortrait.Band)?=if(native==null)null
            else { provider->OriginalPortrait.prepare(context,uri,provider,native,{portraitNeutral(uri,name,checkpoint)},warn,checkpoint,angle,
                skin44=BaseColorRuntime.current(recipe.color)?.skin44) }
        val strictGuidedRaw=recipe.export.sizeMode==SizeMode.SOURCE&&name.endsWith(".nef",true)&&
            (BasicTone.needsGuide(recipe.color.adjust.basic)||portrait!=null||hasBase)
        if(strictGuidedRaw)NikonRaw.fullGraphIssue(recipe,pngSink=png)?.let{
            error("无法保留 RAW 原尺寸：$it。原片未改；可手动选择社交尺寸。")
        }
        val sourceNef=recipe.export.sizeMode==SizeMode.SOURCE&&name.endsWith(".nef",true)&&RawNative.available
        val sensor254 by lazy(LazyThreadSafetyMode.NONE) {
            runCatching{NikonRaw.probe(context,uri,checkpoint)}.getOrElse{
                if(it is kotlinx.coroutines.CancellationException)throw it
                null
            }
        }
        if(sourceNef && NikonRaw.acceptsFullGraph(recipe,pngSink=png) &&
            (forceRawGraph||strictGuidedRaw||JpegStreaming.pipelined(perf?.variant)||
                sensor254?.let{exceedsBitmap254(it.width,it.height)}==true)){
            val raw=File.createTempFile("finish-raw-graph-",if(png)".png" else ".jpg",context.cacheDir)
            var complete=false
            try{
                val completeAhead12=rawAhead12?.borrow(uri,checkpoint)
                val pngMetadata:((Int,Int)->ByteArray)?=if(!png)null else { w,h ->
                    PngExif97.payload(originalExif,w,h,recipe.export.stripCaptureMetadata)
                }
                val size=ScanlineSrgb11.run(normalizedSrgb){ NikonRaw.streamFullGraph(context,uri,raw,recipe,photo,assets,checkpoint,binder,full,completeAhead12,pngMetadata) }
                if(size!=null){
                    if(!png)ExportPerf.measure(perf,"exifWrite") { FinishJpegExif.write(raw,originalExif,recipe,size.width,size.height,false,normalizedSrgb) }
                    checkpoint();complete=true;return raw
                }
            }finally{if(!complete)raw.delete()}
        }
        if(png)error("当前资源不足以完成原尺寸 NEF 显影，未生成 PNG。")
        if(strictGuidedRaw)error("无法在当前预算或几何条件下保持全图亮暗效果并输出 RAW 原尺寸。原片未改；可手动选择社交尺寸。")
        if(sourceNef){
            val sensor=sensor254
            if(sensor!=null&&!rawSourceFits(sensor.width,sensor.height,recipe)&&
                NikonRaw.rawStreamingSupported(recipe,RenderMemory.remainingHeap())){
                val raw=File.createTempFile("finish-raw-stream-",".jpg",context.cacheDir)
                var complete=false
                try{
                    val size=ScanlineSrgb11.run(normalizedSrgb){ NikonRaw.streamOriginalJpeg(context,uri,raw,recipe,checkpoint) }
                    if(size!=null){
                        FinishJpegExif.write(raw,originalExif,recipe,size.width,size.height,false,normalizedSrgb)
                        checkpoint();complete=true;return raw
                    }
                }finally{if(!complete)raw.delete()}
            }
        }
        // Plain integer turns use the existing EXIF-upright row decoder. The narrow point
        // colour plus local-mask path instead works in the original EXIF-upright coordinates;
        // do not move them ahead of this transform or silently export at preview resolution.
        val manualJpegTurn14=if(recipe.export.sizeMode==SizeMode.SOURCE&&recipe.photoCrop.turns!=0&&
            !name.endsWith(".nef",true)&&open().use{it.read()==255&&it.read()==216&&it.read()==255})
            requireNotNull(open().use{ExportRaster.jpegHeader(it)}){"无法校验 JPEG 源尺寸，未保存缩小副本。"} else null
        val originalMasks14=if(manualJpegTurn14!=null&&angle==1&&recipe.photoCrop.turns==1&&recipe.photoLocal.masks.isNotEmpty()&&
            recipe.photoLocal.optics.neutral&&recipe.photoLocal.repairs.isEmpty()&&
            recipe.photoLocal.masks.any{it.affectsPixels}&&recipe.photoLocal.masks.all{
                !it.spatial&&it.raster==null&&it.modelTag==null&&
                    (it.kind==LocalMaskKind.BRUSH||
                        (it.kind in setOf(LocalMaskKind.LINEAR,LocalMaskKind.RADIAL)&&it.strokes.isEmpty()))&&
                    it.shadows==0f&&it.highlights==0f&&it.temperature==0f&&it.saturation==0f&&
                    it.contrast==0f&&it.whites==0f&&it.blacks==0f&&it.tint==0f&&it.hue==0f
            }) recipe.photoLocal.masks else null
        val originalPointColor21=if(originalMasks14!=null&&recipe.color!=ColorLayer()&&
            recipe.automaticMasks.isEmpty()&&OriginalSdrPointColor21.eligible(recipe.color))recipe.color else null
        val streamAngle14=if(manualJpegTurn14!=null){
            if(!manualJpegTurn14.baseline||recipe.photoCrop!=PhotoCrop(turns=recipe.photoCrop.turns)||
                (recipe.color!=ColorLayer()&&originalPointColor21==null)||
                (!recipe.photoLocal.neutral&&originalMasks14==null)||recipe.layout!=LayoutLayer()||recipe.marks!=MarksLayer()||hdrComponent)
                error("此旋转组合暂不支持原尺寸。仅支持已验证范围的顺时针90°与几何曝光蒙版，或主动选较小尺寸；未保存缩小副本。")
            ExactExifQuarterTurn14.compose(angle,recipe.photoCrop.turns)
        }else angle
        // The pointwise factory applied validated colour and masks before rotating. Strip
        // them from the encoder recipe to avoid doing the same color or mask twice.
        val streamRecipe14=if(manualJpegTurn14!=null)recipe.copy(photoCrop=PhotoCrop(),
            color=if(originalPointColor21!=null)ColorLayer()else recipe.color,
            photoLocal=if(originalMasks14!=null)PhotoLocal()else recipe.photoLocal) else recipe
        if (recipe.export.sizeMode == SizeMode.SOURCE && !name.endsWith(".nef", true)) {
            val streamFile=JpegStreamScratch11.create(context)
            var completed=false
            try {
                val size=ScanlineSrgb11.run(normalizedSrgb){ JpegStreaming.write(streamFile,::open,streamRecipe14,streamAngle14,checkpoint,
                    bandRows=perf?.bandRows ?:96,force=(portrait!=null||hasBase)||perf?.scanline!=null||JpegStreaming.pipelined(perf?.variant)||GlobalJpeg56.active(recipe),photo=photo,assets=assets,
                    portrait=binder,nativePortrait=full,compressedBytes=::compressedBytes,
                    originalMaskRoute14=originalMasks14?.let{masks->JpegStreaming.OriginalMaskRoute14(angle,recipe.photoCrop.turns,masks,originalPointColor21?:ColorLayer(),
                        pointMemo24=originalPointColor21!=null&&OwnedPointMemo24.claim(context,uri,recipe))}) }
                if(size!=null){
                    manualJpegTurn14?.let { header ->
                        val swap=ExactExifQuarterTurn14.swaps(streamAngle14)
                        val expectW=if(swap)header.height else header.width
                        val expectH=if(swap)header.width else header.height
                        check(size.width==expectW&&size.height==expectH){
                            "未得到正确的原尺寸旋转：要求 "+expectW+"×"+expectH+"，未保存缩小副本。"
                        }
                        perf?.count("manualJpegQuarterTurnSourcePixels",expectW.toLong()*expectH)
                        perf?.count("manualJpegQuarterTurnEffectiveExif",streamAngle14.toLong())
                    }
                    // EXIF values come from the original, not the virtual input angle. This writer normalizes orientation.
                    ExportPerf.measure(perf,"exifWrite") { FinishJpegExif.write(streamFile,originalExif,recipe,size.width,size.height,false,normalizedSrgb) }
                    checkpoint(); completed=true
                    return streamFile
                }
            } finally { if(!completed)streamFile.delete() }
        }
        if(manualJpegTurn14!=null)
            error("当前设备未能按原尺寸完成 JPEG 旋转。未保存缩小副本；可手动选择社交尺寸。")
        if(recipe.export.sizeMode==SizeMode.SOURCE&&!name.endsWith(".nef",true)){
            // Header-only. Once an extended-size JPEG could not traverse the full source path,
            // do not silently funnel it through the old 8256 cap or preview resampler.
            val jpeg=open().use{ExportRaster.jpegHeader(it)}
            if(jpeg!=null&&JpegStreaming.wholeJpegGuide(jpeg.width,jpeg.height,recipe,angle)&&
                RenderMemory.legacy(jpeg.width,jpeg.height)>RenderMemory.remainingHeap()){
                error("当前内存不足，无法保留 JPEG 原尺寸和全图高光/阴影效果。原片未改，可选择社交尺寸。")
            }
            if(jpeg!=null&&ExportRaster.beyondJpeg(jpeg.width,jpeg.height)){
                val iw=if(angle in 5..8)jpeg.height else jpeg.width
                val ih=if(angle in 5..8)jpeg.width else jpeg.height
                val issue=JpegStreaming.extendedIssue(iw,ih,recipe,false)
                    ?:when{
                        !jpeg.baseline->"超大 JPEG 需要已验证的基线顺序输入"
                        compressedBytes() !in 1..(128L shl 20)->"压缩原件大小未知或超出当前分带预算"
                        else->"当前内存或几何条件不能完整分带"
                    }
                error("无法保留 ${iw}×${ih} JPEG 原尺寸：$issue。原片未改；可手动选择社交尺寸。")
            }
        }
        if(native!=null)error("无法在本版中以原尺度磨皮渲染该源文件。原片未修改；不自动降为代理。")
        val oriented = if (portrait==null&&!hasBase&&!recipe.color.finishing.optical && RenderMemory.plain(recipe) && recipe.export.sizeMode == SizeMode.SOURCE &&
            !name.endsWith(".nef", true)) JpegStrips.render(::open,recipe,angle,checkpoint) else null
        val input = if (oriented == null) ExportPerf.measure(perf,"legacyDecode") {
            val closed=if(recipe.export.sizeMode==SizeMode.SOCIAL)rawAhead12?.borrow(uri,checkpoint) else null
            decode(uri,name,recipe,false,captured,checkpoint,prepared=closed)
        } else null
        var result: Bitmap? = null
        val output = if (oriented != null) oriented else {
            val decoded = requireNotNull(input)
            try {
                if ((portrait!=null||hasBase)&&recipe.export.sizeMode==SizeMode.SOURCE&&
                    (decoded.bitmap.width!=decoded.sourceWidth||decoded.bitmap.height!=decoded.sourceHeight))
                    error("无法在当前预算下保留人像或底色的原尺寸输出。原片未改；可手动选择社交尺寸。")
                if (decoded.warning.isNotEmpty()) {
                    val reason=if(name.endsWith(".nef",true))NikonRaw.rawStreamingIssue(recipe,RenderMemory.remainingHeap())
                        else JpegStreaming.unsupported(recipe)
                    warn(decoded.warning + (reason?.let { "：" + it } ?: ""))
                }
                checkpoint()
                FinishProgress47.current()?.stage("渲染图像")
                ExportPerf.measure(perf,"legacyRender") { render(decoded,recipe,warn,checkpoint,binder,perf) }.also { result = it }
            } finally { if (result !== decoded.bitmap) decoded.bitmap.recycle() }
        }
        val file = try {
            File.createTempFile("finish-", ".jpg", context.cacheDir)
        } catch (t: Throwable) {
            output.recycle()
            throw t
        }
        try {
            val width=output.width; val height=output.height
            try {
                checkpoint()
                FinishProgress47.current()?.stage("JPEG 编码")
                ExportPerf.measure(perf,"legacyEncode") { file.outputStream().use {
                    check(output.compress(Bitmap.CompressFormat.JPEG, recipe.export.jpegQuality, it)) { "JPEG 编码失败" }
                } }
            } finally { output.recycle() }
            ExportPerf.measure(perf,"exifWrite") { FinishJpegExif.write(file, originalExif, recipe, width, height, input?.optics != null) }
            checkpoint()
            return file
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    @androidx.annotation.RequiresApi(34)
    private fun renderHdrJpeg(uri:Uri,name:String,recipe:FinishRecipe,captured:Long?,checkpoint:()->Unit):File {
        val isRaw=name.endsWith(".nef",true)
        val exif=runCatching{resolver.openInputStream(uri)?.use(::ExifInterface)}.getOrNull()
        FinishProgress47.current()?.shot244?.read(exif)
        HdrEditor.reason(recipe)?.let { error(it) }
        if(recipe.export.sizeMode==SizeMode.SOURCE)return renderHdrSource(uri,name,recipe,captured,isRaw,exif,checkpoint)
        val input=decode(uri,name,recipe,preview=isRaw,captured=captured,checkpoint=checkpoint)
        val file=File.createTempFile("finish-hdr-",".jpg",context.cacheDir)
        try {
            val b=renderHdr170(input,recipe,checkpoint,previewNotice=false)
            try {
                UltraHdrCodec.encodeVerified(b,file,recipe.export.jpegQuality)
                FinishJpegExif.write(file,exif,recipe,b.width,b.height,false)
                UltraHdrMpf.normalizeEncodedPair(file)
            }finally{if(b!==input.bitmap)b.recycle()}
            val reread=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
            try{check(UltraHdrCodec.inspect(reread)!=null){"元数据保存后没有可读取的 HDR 增益图"}}
            finally{reread.recycle()}
            checkpoint();return file
        }catch(t:Throwable){file.delete();throw t}
        finally{input.bitmap.recycle()}
    }

    @androidx.annotation.RequiresApi(34)
    private fun renderHdrSource(uri:Uri,name:String,r:FinishRecipe,captured:Long?,raw:Boolean,
        exif:ExifInterface?,checkpoint:()->Unit):File {
        HdrEditor.sourceReason(r)?.let{error(it)}
        if(raw) require(RawNative.available&&NikonRaw.acceptsFullGraph(r)){
            "此 RAW 配方无法保留 HDR 原尺寸；请选择较小的 HDR 档或导出 SDR"
        }
        val expected=if(raw)NikonRaw.probe(context,uri,checkpoint).let{ it.width to it.height }else{
            val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opt) }
            if(exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION,1) in 5..8)opt.outHeight to opt.outWidth
            else opt.outWidth to opt.outHeight
        }
        val ref=r.copy(export=r.export.copy(sizeMode=SizeMode.SOCIAL))
        val input=decode(uri,name,ref,preview=true,captured=captured,checkpoint=checkpoint)
        val scratch=File.createTempFile("hdr-preview-map-",".jpg",context.cacheDir)
        var base:File?=null
        var output:File?=null
        try {
            val b=renderHdr170(input,ref,checkpoint,previewNotice=false)
            try{UltraHdrCodec.encodeVerified(b,scratch,r.export.jpegQuality)}
            finally{if(b!==input.bitmap)b.recycle()}
        }catch(t:Throwable){scratch.delete();throw t}
        finally{input.bitmap.recycle()}
        try {
            base=renderJpegInternal(uri,name,r.copy(export=r.export.copy(ultraHdr=false)),captured,{},checkpoint,forceRawGraph=raw,hdrComponent=true)
            val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(base.absolutePath,opt)
            check((opt.outWidth to opt.outHeight)==expected){
                "HDR 原尺寸未生成：需要 ${expected.first}×${expected.second}；当前配方不允许降档"
            }
            val rounded=BitmapFactory.Options().apply{
                inSampleSize=1
                while(maxOf(opt.outWidth,opt.outHeight)/inSampleSize>1280)inSampleSize*=2
            }
            output=File.createTempFile("finish-source-hdr-",".jpg",context.cacheDir)
            UltraHdrMpf.graft(base,scratch,output,checkpoint)
            val verify=checkNotNull(BitmapFactory.decodeFile(output.absolutePath,rounded))
            try{check(UltraHdrCodec.inspect(verify)!=null){"原尺寸 JPEG 的增益图未能读回"}}
            finally{verify.recycle()}
            checkpoint();return output
        }catch(t:Throwable){output?.delete();throw t}
        finally{base?.delete();scratch.delete()}
    }

    @androidx.annotation.RequiresApi(34)
    internal fun previewHdr(input:Decoded,recipe:FinishRecipe,checkpoint:()->Unit={}):Bitmap =
        renderHdr170(input,recipe,checkpoint,previewNotice=true)

    // A gain-map reference is export data, even when prepared at preview resolution.
    @androidx.annotation.RequiresApi(34)
    private fun renderHdr170(input:Decoded,recipe:FinishRecipe,checkpoint:()->Unit,previewNotice:Boolean):Bitmap {
        HdrEditor.reason(recipe)?.let { error(it) }
        require(HdrEditor.supportsPixels(input.bitmap.width,input.bitmap.height,RenderMemory.remainingHeap())) {
            "HDR 成片超过当前配对缓冲预算；请选择较小尺寸，或导出 SDR"
        }
        val raw=input.rawPreview
        val master=raw?.let{UltraHdrCodec.Master(it.width,it.height,it.rgb)}
            ?: requireNotNull(UltraHdrCodec.read(input.bitmap,checkpoint)){"原片没有可解码的线性 HDR 或 sRGB 增益图"}
        checkpoint()
        val request=recipe.copy(export=recipe.export.copy(ultraHdr=false))
        val proxy=raw?.render(recipe.color.adjust.basic,checkpoint)
        var sdr:Bitmap?=null
        val result=try {
            val prepared=if(proxy==null)input else input.copy(bitmap=proxy,rawDeveloped=true)
            render(prepared,request,previewNotice=previewNotice).also{sdr=it}.let{
                if(it===input.bitmap)requireNotNull(it.copy(Bitmap.Config.ARGB_8888,true))else it
            }
        }finally{proxy?.takeIf{it!==sdr}?.recycle()}
        try{
            checkpoint()
            // Reuse the exact per-decode RAW maxima for peak/shoulder calibration. Gain-map
            // JPEG input still uses its original full linear scan, not the RAW-only index.
            val scene=HdrEditor.edit(master,result,recipe,input.photo,input.scale,checkpoint,
                raw?.prepareHdrIndex(checkpoint))
            val hdr=if(HdrEditor.isStyled(recipe))HdrEditor.withStyledHighlights(scene,result,checkpoint)else scene
            result.gainmap=null
            requireNotNull(UltraHdrCodec.attach(result,hdr,checkpoint)){"当前调整没有保留可证明的 HDR 高光，请导出 SDR"}
            return result
        }catch(e:Throwable){result.recycle();throw e}
    }

    private data class SealedPath(val table:Uri,val track:String,val folder:String,val name:String){
        val png get()=name.endsWith(".png")
        val mime get()=if(png)"image/png" else "image/jpeg"
    }
    private data class SealedRow(val key:Long,val columnVolume:String,val owner:String?,val name:String?,
        val folder:String?,val mime:String?,val pending:Int,val bytes:Long,val observation:Long)
    private val publicationReceipt12 by lazy { PublicationSeal12(context.noBackupFilesDir.toPath()) }
    private fun prePublish12Path(name:String,recipe:FinishRecipe,ticket:String?):SealedPath {
        val stem=name.substringAfterLast('/').substringBeforeLast('.').take(100)
        val id=ticket?.let{PublicationSeal12.toHex(PublicationSeal12.sha256().digest(it.toByteArray())).take(20)}
            ?:FinishJson.fingerprint(recipe)
        val leaf=stem+"_finish_"+id+(if(recipe.export.format==StillFormat129.PNG)".png" else ".jpg")
        return if(recipe.export.toDownloads)SealedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI,"downloads","Download/NLinkStudio/",leaf)
            else SealedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,"images","Pictures/NLinkStudio/",leaf)
    }
    private fun SealedPath.concrete12(volume:String,key:Long):Uri {
        val collection=if(track=="downloads")MediaStore.Downloads.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        return android.content.ContentUris.withAppendedId(collection,key)
    }
    @Suppress("DEPRECATION")
    private fun prePublish12Query(uri:Uri,where:String?,pins:Array<String>?):SealedRow? {
        val observation=if(android.os.Build.VERSION.SDK_INT>=30)MediaStore.MediaColumns.GENERATION_MODIFIED else MediaStore.MediaColumns.DATE_MODIFIED
        val cols=arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.IS_PENDING,MediaStore.MediaColumns.SIZE,observation)
        return checkNotNull(resolver.query(MediaStore.setIncludePending(uri),cols,where,pins,null)).use { c->
            if(!c.moveToFirst())null else SealedRow(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),
                c.getString(4),c.getString(5),c.getInt(6),c.getLong(7),c.getLong(8))
                .also{check(!c.moveToNext()){"同一出片票匹配了多条图库记录，未覆盖"}}
        }
    }
    private fun prePublish12Owned(path:SealedPath,row:SealedRow){
        check(row.key>0&&row.columnVolume!="external"&&row.owner==context.packageName&&
            row.name==path.name&&row.folder==path.folder&&row.mime==path.mime&&row.pending in 0..1){
            "图库记录不属于该出片票，未覆盖"
        }
    }
    private fun SealedRow.samePending129(other:SealedRow):Boolean =
        pending==1&&other.pending==1&&key==other.key&&columnVolume==other.columnVolume&&
            owner==other.owner&&name==other.name&&folder==other.folder&&mime==other.mime
    // Match the same app-owned reservation at the provider. Include the generation on
    // publication, but not during cleanup of an interrupted copy (it changes on write).
    @Suppress("DEPRECATION")
    private fun SealedRow.guard129(commit:Boolean):Pair<String,Array<String>>{
        val obs=if(android.os.Build.VERSION.SDK_INT>=30)MediaStore.MediaColumns.GENERATION_MODIFIED else MediaStore.MediaColumns.DATE_MODIFIED
        val terms=linkedMapOf(
            MediaStore.MediaColumns._ID to key.toString(), MediaStore.MediaColumns.VOLUME_NAME to columnVolume,
            MediaStore.MediaColumns.IS_PENDING to "1", MediaStore.MediaColumns.OWNER_PACKAGE_NAME to checkNotNull(owner),
            MediaStore.MediaColumns.RELATIVE_PATH to checkNotNull(folder), MediaStore.MediaColumns.MIME_TYPE to checkNotNull(mime),
            MediaStore.MediaColumns.DISPLAY_NAME to checkNotNull(name))
        if(commit)terms[obs]=observation.toString()
        return terms.keys.joinToString(" AND "){"$it=?"} to terms.values.toTypedArray()
    }
    private fun prePublish12Lookup(path:SealedPath,reserved:Uri?):SealedRow? {
        if(reserved!=null){
            val seg=reserved.pathSegments
            val kind=if(path.track=="downloads")listOf("downloads")else listOf("images","media")
            check(reserved.scheme=="content"&&reserved.authority=="media"&&reserved.query==null&&reserved.fragment==null&&
                seg.size>=3&&(seg.drop(1).dropLast(1) in setOf(kind,listOf("file")))&&seg.last().toLongOrNull()?.let{it>0}==true){
                "旧图库地址与本票类型不符，未覆盖"
            }
            prePublish12Query(reserved,null,null)?.let { row->
                check(row.key==seg.last().toLong()&&(seg.first()=="external"||seg.first()==row.columnVolume))
                prePublish12Owned(path,row)
                return row
            }
        }
        return prePublish12Query(path.table,
            MediaStore.MediaColumns.DISPLAY_NAME+"=? AND "+MediaStore.MediaColumns.RELATIVE_PATH+"=? AND "+
                MediaStore.MediaColumns.OWNER_PACKAGE_NAME+"=?",
            arrayOf(path.name,path.folder,context.packageName))?.also{
                prePublish12Owned(path,it)
                check(it.pending==0){"同名待发布文件没有本票预约地址，未覆盖。请另存副本。"}
            }
    }
    private fun prePublish12TicketPin(ticket:String)=PublicationSeal12.toHex(PublicationSeal12.sha256().digest(ticket.toByteArray()))
    private fun prePublish12Recover(path:SealedPath,ticket:String,row:SealedRow,checkpoint:()->Unit):Uri {
        check(row.pending==0)
        val uri=path.concrete12(row.columnVolume,row.key)
        val pin=checkNotNull(publicationReceipt12.read(prePublish12TicketPin(ticket))){
            "旧图片仍在图库，但没有本票的完整校验收据，未覆盖或重复发布"
        }
        check(pin.owner==row.owner&&pin.folder==row.folder&&pin.name==row.name&&pin.track==path.track&&
            pin.volume==row.columnVolume&&pin.id==row.key&&pin.bytes==row.bytes)
        check(PublicationSeal12.contentMatches(pin,checkNotNull(resolver.openInputStream(uri)),checkpoint)){
            "原已发布照片的字节已变化，未覆盖"
        }
        check(prePublish12Query(uri,null,null)==row){"读回期间图库记录已变化，未覆盖"}
        return uri
    }
    internal fun recoverVisiblePublishedVersion(name:String,recipe:FinishRecipe,ticket:String,reserved:Uri,checkpoint:()->Unit):Uri? {
        OutputHold154.guard(recipe)
        val path=prePublish12Path(name,recipe,ticket)
        val row=prePublish12Lookup(path,reserved)?.takeIf{it.pending==0}?:return null
        return prePublish12Recover(path,ticket,row,checkpoint)
    }

    @Synchronized
    fun publish(
        uri: Uri, name: String, recipe: FinishRecipe, captured: Long?,
        warn: (String) -> Unit, checkpoint: () -> Unit,
    ): Uri = publishVersion(uri, name, recipe, captured, warn, checkpoint)

    @Synchronized
    internal fun publishVersion(
        uri: Uri, name: String, recipe: FinishRecipe, captured: Long?,
        warn: (String) -> Unit, checkpoint: () -> Unit, ticket: String? = null,
        reserved: Uri? = null, renderReady: () -> Unit = {},
        reserve: (Uri) -> Unit = {},
        milestone: ((String)->Unit)?=null,
        publishCancelled12:()->Boolean={Thread.currentThread().isInterrupted},
        maskLease12:MaskEpochGuard12.Lease?=null,
        measuredSize240:((Int,Int)->Unit)?=null,
    ): Uri {
        OutputHold154.guard(recipe)
        if(useStandaloneGpu(recipe)){
            val trace=standaloneExportTrace(recipe)
            try { return ExportPerf.record(trace) {
                publishVersion(uri,name,recipe,captured,warn,checkpoint,ticket,reserved,renderReady,reserve,milestone,
                    publishCancelled12,maskLease12,measuredSize240)
            } } finally {
                trace.audit79?.let { Log.i("NLinkRaw12Default","AES79 job="+(ticket?:"manual")+" "+it.summary()) }
                if(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14) {
                    val keys106=listOf("reuse106","reuse106Init","reuse106Hit","reuse106Declined",
                        "exactGpuLut14","exactGpuLut14Active","exactGpuLut14Unavailable","exactGpuLut14Pixels",
                        "exactGpuLut14Verified","exactGpuLut14Mismatch","raw12PhotographyGpuPixels",
                        "raw12PhotographyOnlyCpuGuardPixels","raw12PhotographyAndAesCpuGuardPixels",
                        "raw12NativeSparseAesPixels","raw12NativeSparseFallbackPixels","raw12PhotoMemoHits","raw12PhotoMemoMisses")
                    Log.i("NLinkRaw12Default","GUARD106 job="+(ticket?:"manual")+" "+keys106.joinToString(" "){"$it="+trace.value(it)})
                }
                if(trace.value("math94")==1L){
                    val keys94=listOf("math94","math94Pixels","math94Vector","math94Declined","neon86","bulk91",
                        "raw12NativeSparseAesPixels","raw12NativeSparseFallbackPixels")
                    Log.i("NLinkRaw12Default","MATH94 job="+(ticket?:"manual")+" "+keys94.joinToString(" "){"$it="+trace.value(it)})
                }
                if(trace.value("neon86")>0L){
                    val keys86=listOf("neon86","neon86Batches","neon86Pixels","neon86Scalar","neon86Declined",
                        "raw12NativeSparseAesPixels","raw12NativeSparseFallbackPixels")
                    Log.i("NLinkRaw12Default","NEON86 job="+(ticket?:"manual")+" "+keys86.joinToString(" "){"$it="+trace.value(it)})
                    if(trace.value("bulk91")>0L){
                        val keys91=listOf("bulk91","bulk91Pixels","bulk91Fallback","bulk91Denied")
                        Log.i("NLinkRaw12Default","BULK91 job="+(ticket?:"manual")+" "+keys91.joinToString(" "){"$it="+trace.value(it)})
                    }
                }
                Log.i("NLinkGpuCandidate",trace.describe())
                if(BuildConfig.NLINK_HTP14&&trace.value("raw12ProductDefaultAdmitted")==0L){
                    if(trace.value("guideSchedule51")>0L){
                        val keys51=listOf("guideSchedule51","guide51Reserved","guide51Budget","guide51Fallback",
                            "guide51RequestNs","guide51ReadNs","guide51WorkerNs","guide51WorkerReads",
                            "raw15PrefetchIssued","raw15PrefetchConsumed","raw15PrefetchPressureSerial")
                        Log.i("NLinkRaw12Default","GUIDE51 job="+(ticket?:"manual")+" "+
                            keys51.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("guideWindow46")>0L){
                        val keys46=listOf("guideWindow46","guide46Rows","guide46Windows","guide46Peak","guide46Reserved",
                            "guide46Pressure","guide46Budget","guide46Order","guide46DecodeFailed","guide46Unsupported","guide46CropFailed")
                        Log.i("NLinkRaw12Default","GUIDE46 job="+(ticket?:"manual")+" "+
                            keys46.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("earlyGuide44")>0L){
                        val keys44=listOf("earlyGuide44","sharedRows44","firstReadyAfter44",
                            "recoveryRows44","jpegGuide27Rows","aesLookSpoolWriteFailed","aesLookSpoolSealFailed")
                        Log.i("NLinkRaw12Default","GUIDE44 job="+(ticket?:"manual")+" "+
                            keys44.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("gamut43")>0L){
                        val keys43=listOf("gamut43","gamut43AuditPixels","nativeGuard15",
                            "rawGuideSelectiveGpuPixels","rawGuideSelectiveCpuPixels")
                        Log.i("NLinkRaw12Default","GAMUT43 job="+(ticket?:"manual")+" "+
                            keys43.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("pair50Prepare")>0L){
                        val keys50=listOf("pair50Prepare","pair50Activated","pair50Groups","pair50PostRuns",
                            "pair50InputRows","pair50PreparedRefPeak","pair50GuardReject")
                        Log.i("NLinkRaw12Default","PAIR50 job="+(ticket?:"manual")+" "+
                            keys50.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("pair49Depth")>0L){
                        val keys66=listOf("guidePacked66","guidePacked66Pixels","aesLookSpoolWriteFailed","guideSchedule51","repair54Request","pair63Blocked","pair65Sharp","audit66",
                            "cpu66Four","cpu66Bands","cpu66Native","cpu66Pixels","cpu66Light","cpu66Pressure",
                            "cpu66Unavailable","cpu66Fallback")
                        Log.i("NLinkRaw12Default","SCHED66 job="+(ticket?:"manual")+" "+
                            keys66.joinToString(" "){"$it="+trace.value(it)})
                        if(trace.value("repair54Request")>0L){
                            val keys54=listOf("repair54Request","repair54Reserved","repair54Second","repair54Serial",
                                "repair54Taken","repair54OverlapNs","repair54WaitNs","repair54Skipped")
                            Log.i("NLinkRaw12Default","REPAIR54 job="+(ticket?:"manual")+" "+
                                keys54.joinToString(" "){"$it="+trace.value(it)})
                        }
                        val keys49=listOf("pair49Depth","pair49FailAfterSubmit","pair49FailAfterRead","pair49ReservedWorking",
                            "pair49ReservedDevice","pair49FedSourcePixels","pair49PeakCachedBands","pair49Submitted",
                            "pair49Readbacks","pair49AcceptedRows","pair49CopiedBytes","pair49ResumeCPU","pair49CpuRows","pair49Declined")
                        if(trace.value("pair53Epoch")>0L)
                            Log.i("NLinkRaw12Default","LINK53 job="+(ticket?:"manual")+" epoch="+trace.value("pair53Epoch"))
                        Log.i("NLinkRaw12Default","PAIR49 job="+(ticket?:"manual")+" "+
                            keys49.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("guard23")>0L){
                        val keys23=listOf("guard23","guard23Calls","guard23Eligible","guard23Paired",
                            "guard23PairRetry","guard23Fallback","nativeGuard15","rawGuideSelectiveCpuPixels")
                        Log.i("NLinkRaw12Default","GUARD23 job="+(ticket?:"manual")+" "+
                            keys23.joinToString(" "){"$it="+trace.value(it)})
                    }
                    val keys15=listOf("portraitStage94Consumed","jpegPrefeed21","prefeed21Feeds","jpegRepair20","repair20Issued","repair20Taken","repair20Denied","repair20Serial",
                        "repair20Backlog","repair20Pressure","repair20Slots","repair20Heap","repair20Lease","repair20NoCandidate","repair20Deferred","repair20WaitNs","repair20OverlapNs","repair20ReadFailed","repair20PostFailed","jpeg18SourceReservation","jpeg18Issued","jpeg18PressureSerial","raw15PrefetchConsumed","nonnegative17","nonnegative17Pixels","rawGuideGpuAuditPixels","stagedBitmap17","jpegStream15","jpeg15FusedCube","jpeg15Windows","jpeg15Reuse","jpeg15ServedPixels","jpeg15PressureSkip","jpeg15Fallback",
                        "jpeg15SerialChroma","jpeg15PeakBitmapBytes","portraitTicketNoFaceReused","jpegWindow15Fit","jpegWindow15Scalar","jpegLook15Hits","rawGuideSelectiveGpuPixels","rawGuideSelectiveCpuPixels","portraitTicketSparseReused","portraitAnalysisInvocations",
                        "portrait12AesSeedtexturedHtpPrefetchHit","portrait12AesSeedtexturedHtpReturned","portrait12AesSeedtexturedHtpWarmHit",
                        "aesReadyGpuChunks","aesReadyGpuPixels","aesSmallRecovery85","aesSingleRow86","aesOver9ms86","aesBacklog86","raw12PhotographyGpuPixels","raw12PhotoMemoHits","raw12NativeSparseAesPixels")
                    Log.i("NLinkRaw12Default","JPEG15 job="+(ticket?:"manual")+" "+keys15.joinToString(" "){"$it="+trace.value(it)})
                }
                if(trace.value("raw12ProductDefaultAdmitted")>0){
                    if(trace.value("rawFence99")>0L){
                        val keys99=listOf("rawFence99","f99Reserved","f99Denied","f99Kept","f99Pixels",
                            "f99Pairs","f99Serial","f99DeferredRepairs","f99CopyNs","f99DrainNs","f99MaxDrainNs",
                            "f99WaitNs","f99OccupiedNs","f99Over9ms","f99Timeout")
                        Log.i("NLinkRaw12Default","FENCE99 job="+(ticket?:"manual")+" "+keys99.joinToString(" "){"$it="+trace.value(it)})
                    }
                    val keys=listOf("rawPhoto19","rawPhoto19Verify","photo19Admitted","photo19Committed","photo19Checked",
                        "photo19Different","photo19Fallback","photo19Aes","photo19Only","photo19Hits","rawSpoolAhead18","rawSpool18Issued","rawSpool18Taken","rawSpool18Denied","rawSpool18WaitNs","nonnegative17","nonnegative17Pixels","rawGuideGpuAuditPixels","stagedBitmap17","rawGuideIndex17","rawIndex17Tables","rawIndex17Pixels","rawIndex17Rejected","paced15","splitGuard15","splitGuard15Batches","raw15PrefetchIssued","raw15PrefetchConsumed","raw15PrefetchPressureSerial","raw15PrefetchReady","serialGuide15","wide15","raw26OverlapHalfWorkerNs","early15AfterJni","nativeGuard15","early15Double","early15Declined","raw14Budget","raw14WorkerNice","aesReadyGpuChunks","aesReadyPeakChunkPixels","aesReadyCodecBacklog",
                        "rawGuideGpuReadyChunks","rawGuideGpuReadyChunkMaxOccupiedNs","raw12GuidePreservedRows",
                        "raw14ParallelBands","raw12FinalDirectPackedPixels","portrait12AesSeedtexturedHtpReturned","portrait12AesSeedtexturedHtpPrefetchHit",
                        "portrait12AesSeedtexturedHtpWarmHit","portrait12AesSeedtexturedHtpCpuFallback","raw12CaptureSource","raw12FileSource","raw12ContentSource",
                        "raw12OwnedJournalSnapshotVerified","raw135CaptureNeutralTransfer","raw12DraftReadSuccess","portraitAnalysisInvocations",
                        "portraitTicketNoFaceReused","portraitTicketSparseReused","aesAnalysis","aesGuidePassPixels","aesFinalPassPixels","aesFinalSpoolPixels",
                        "portraitChangedRgbChannels","aesReadyGpuPixels","rawGuideSelectiveGpuPixels","rawGuideSelectiveCpuPixels",
                        "raw12PhotographyGpuPixels","raw12PhotographyOnlyCpuGuardPixels","raw12PhotographyAndAesCpuGuardPixels",
                        "raw12PhotoMemoHits","raw12PhotoMemoMisses","raw12AheadStarted","raw12AheadSharedIntervalNs",
                        "raw12AheadVerifiedP6Borrow","raw12AheadSerialFallback","raw12NativeGuideAccumulatedPixels",
                        "portrait12NarrowRgbPixels","raw12BasicSelectiveScalarExactPixels",
                        "raw12GuardMaskSetBits","raw12NativeSparseAesPixels","raw12NativeSparseFallbackPixels",
                        "aesExactWholeRetryBeforePublish")
                    if(trace.value("cpu66Four")>0L || trace.value("rawSpoolAhead18")>0L){
                        val diagnostics99=listOf("cpu66Four","cpu66Bands","cpu66Native","cpu66Pixels","cpu66Light",
                            "cpu66Pressure","cpu66Unavailable","cpu66Fallback","rawSpoolAhead18","rawSpool18Issued",
                            "rawSpool18Taken","rawSpool18Denied","rawSpool18WaitNs","raw14ParallelBands",
                            "aesLookSpoolReadFailed","aesGuidePassPixels","aesFinalPassPixels","aesFinalSpoolPixels")
                        Log.i("NLinkRaw12Default","RAW99 job="+(ticket?:"manual")+" "+
                            diagnostics99.joinToString(" "){"$it="+trace.value(it)})
                    }
                    trace.clock124?.let{clock->
                        val id=ticket?:"manual"
                        val keys124=listOf("compact124","compact124Before","compact124After","compact124Unfit","compact124Pressure","vector124","vector124Pixels","reuse106Declined","raw12NativeSparseAesPixels",
                            "raw15PrefetchIssued","raw15PrefetchConsumed","raw15PrefetchPressureSerial")
                        Log.i("NLinkRaw12Default","SPAN124 job=$id "+clock.report())
                        Log.i("NLinkRaw12Default","WORK124 job=$id "+keys124.joinToString(" "){"$it="+trace.value(it)}+
                            " "+trace.summary124())
                    }
                    if(trace.value("draft123")!=0L || trace.value("check123")!=0L){
                        val k=listOf("draft123","draft123RetainedBytes","draft123Reused","draft123Denied",
                            "draft123Expired","draft123Verified","check123")
                        Log.i("NLinkRaw12Default","BATCH123 job="+(ticket?:"manual")+" "+
                            k.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("portrait121")>0L || trace.value("photo121")>0L){
                        val keys121=listOf("photo121","photo121Admitted","photo121Staged","photo121Recovered",
                            "photo121NoScratch","photo19Committed","photo19Checked","photo19Different","photo19Fallback",
                            "photo19AllocationDenied","photo19Aes","photo19Only","reuse106Hit","reuse106Declined",
                            "portrait121","portrait121OriginalPixels","portrait121PackedPixels","portrait121SkippedBands",
                            "portrait121ReadbackSaved","owned121","owned121Bands","owned121Pixels",
                            "write122","write122Bands","write122Reads","write122Writes","write122Rows",
                            "write122Pixels","write122ScratchInts")
                        Log.i("NLinkRaw12Default","POST121 job="+(ticket?:"manual")+" "+
                            keys121.joinToString(" "){"$it="+trace.value(it)})
                    }
                    if(trace.value("portraitAnalysisInvocations")>0L){
                        val keys120=listOf("ticket120Bytes","ticket120Wide","ticket120Warning",
                            "miss120Outcome","miss120Field","miss120Peer","miss120Size","miss120NoSink",
                            "miss120Heap","miss120Pressure","miss120Identity","miss120Dimensions","miss120Orientation",
                            "miss120NoField","portraitTicketSparseRetainedBytes","portraitTicketSparseReused",
                            "portraitAnalysisInvocations","portraitTicketNoFaceReused")
                        Log.i("NLinkRaw12Default","REUSE120 job="+(ticket?:"manual")+" mode="+PortraitHost.reuse120()+
                            " "+keys120.joinToString(" "){"$it="+trace.value(it)})
                    }
                    Log.i("NLinkRaw12Default","RAW12 job="+(ticket?:"manual")+
                        " recipe="+FinishJson.fingerprintSha256(recipe)+" "+keys.joinToString(" "){"$it="+trace.value(it)})
                }
            }
        }
        val path=prePublish12Path(name,recipe,ticket)
        val recovered=if(ticket!=null)prePublish12Lookup(path,reserved)else null
        if(recovered?.pending==0){
            val committed=prePublish12Recover(path,requireNotNull(ticket),recovered,checkpoint)
            milestone?.invoke("recovered_already_published_ns")
            return committed
        }
        if(recovered!=null){
            // Pending comes only from this Room ticket's URI, never a name lookup.
            check(reserved!=null&&recovered.pending==1)
            val pin=publicationReceipt12.read(prePublish12TicketPin(requireNotNull(ticket)))
            if(pin==null){
                check(recovered.bytes==0L){"旧预约含未校验的数据，已保留。请另存副本。"}
                checkNotNull(resolver.openInputStream(reserved)).use {
                    check(it.read()==-1){"旧预约并非空文件，已保留。请另存副本。"}
                }
            }else{
                check(pin.owner==recovered.owner&&pin.folder==recovered.folder&&pin.name==recovered.name&&
                    pin.track==path.track&&pin.volume==recovered.columnVolume&&pin.id==recovered.key){
                    "旧预约和本票收据不一致，未覆盖"
                }
                check(PublicationSeal12.contentMatches(pin,checkNotNull(resolver.openInputStream(reserved)),checkpoint)){
                    "旧预约内容已改变，未覆盖"
                }
            }
            check(prePublish12Query(reserved,null,null)==recovered){"检查期间预约记录已变化，未覆盖"}
        }
        val perf=ExportPerf.current()
        val epoch12=aesPortraitEpoch12(recipe)
        val lease48=if(recipe.color.reshape?.let(ReshapeHistory48::needsPerson)==true)
            MaskModels.lease12(MaskModel.PERSON) else maskLease12
        fun checked12(){
            checkpoint()
            checkAesPortraitEpoch12(epoch12)
            AutoMaskResolver.checkLease12(lease48)
        }
        checked12()
        FinishProgress47.current()?.stage("准备出片")
        val gate150=Publication150()
        val file = if(path.png)stagePng150(uri,name,recipe,warn,::checked12,gate150)
            else renderStill98(uri, name, recipe, captured, warn, ::checked12,png=false,gate150=gate150)
        try {
            checked12()
            FinishProgress47.current()?.stage("写入相册")
            val pngShape=if(path.png)file.inputStream().buffered().use{PublicationSeal12.pngHeader(it)}else null
            val jpegShape=if(path.png)null else file.inputStream().use{checkNotNull(ExportRaster.jpegHeader(it))}
            if(pngShape!=null)measuredSize240?.invoke(pngShape.width,pngShape.height)
            else if(jpegShape!=null)measuredSize240?.invoke(jpegShape.width,jpegShape.height)
            milestone?.invoke("encoded_with_metadata_ns")
            checked12()
            renderReady()
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, path.name)
                put(MediaStore.Images.Media.MIME_TYPE, path.mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, path.folder)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val createdHere=recovered==null
            val dest=ExportPerf.measure(perf,"mediaReserve") {
                if(recovered!=null)path.concrete12(recovered.columnVolume,recovered.key) else checkNotNull(resolver.insert(path.table,values))
            }
            var visible=false
            var owner129:SealedRow?=null
            var written129:SealedRow?=null
            var writeAttempted=false
            try {
                // Ticketless ordinary saves intentionally retain MediaStore auto-renaming.
                val seg=dest.pathSegments
                check(dest.scheme=="content"&&dest.authority=="media"&&dest.query==null&&dest.fragment==null&&
                    seg.size>=3&&seg.drop(1).dropLast(1) in setOf(path.table.pathSegments.drop(1),listOf("file")))
                check(seg.last().toLongOrNull()?.let{it>0L}==true&&
                    (if(createdHere)seg.first() in setOf("external","external_primary") else seg.first()==recovered?.columnVolume))
                // Persist the reservation before even the first query can lose its grant.
                if(createdHere)reserve(dest)
                val owner=checkNotNull(prePublish12Query(dest,null,null))
                check(owner.key==seg.last().toLong()&&(seg.first()=="external"||seg.first()==owner.columnVolume))
                val leaf=checkNotNull(owner.name)
                check(leaf.endsWith(if(path.png)".png" else ".jpg")&&'/' !in leaf&&'\\' !in leaf&&owner.pending==1)
                prePublish12Owned(path.copy(name=leaf),owner)
                check(recovered==null||recovered==owner)
                owner129=owner
                val pending=if(ticket!=null)owner.also{prePublish12Owned(path,it)}else null
                if(!createdHere)reserve(dest)
                checked12()
                check(prePublish12Query(dest,null,null)==owner){"预留记录在写入前已变化"}
                val digest=PublicationSeal12.sha256()
                val wanted=file.length()
                ExportPerf.measure(perf,"mediaCopy") {
                    writeAttempted=true
                    checkNotNull(resolver.openOutputStream(dest,"rwt")).use{out->
                        val sink=java.security.DigestOutputStream(out,digest)
                        file.inputStream().use{input->
                            val buffer=ByteArray(128*1024)
                            var left=wanted
                            while(true){
                                checked12()
                                val n=input.read(buffer)
                                if(n<0)break
                                check(n>0&&n<=left)
                                sink.write(buffer,0,n)
                                left-=n
                            }
                            check(left==0L)
                        }
                        sink.flush()
                    }
                }
                val written=checkNotNull(prePublish12Query(dest,null,null))
                check(owner.samePending129(written)){"写入时图库预约已变化"}
                written129=written
                // A pending row may still report 0 until MediaStore clears IS_PENDING.
                check(written.bytes==0L||written.bytes==wanted){"预留文件长度与编码输出不一致，未发布"}
                FinishProgress47.current()?.stage("确认保存")
                milestone?.invoke("output_stream_closed_ns")
                checked12()
                val hash=PublicationSeal12.toHex(digest.digest())
                if(pngShape!=null){
                    ExportPerf.measure(perf,"mediaPendingVerify134"){
                        check(PublicationSeal12.pngMatches(checkNotNull(resolver.openInputStream(dest)),
                            wanted,pngShape.width,pngShape.height,hash,::checked12)){"PNG 回读内容或格式不一致"}
                    }
                    checked12()
                }
                check(prePublish12Query(dest,null,null)==written){"回读期间图库记录发生变化"}
                val guard=written.guard129(commit=true)
                if(pending!=null){
                    val pin=prePublish12TicketPin(requireNotNull(ticket))
                    val prior=publicationReceipt12.read(pin)
                    // Permit a retry to change its receipt only when the old distinct pending
                    // destination is physically gone, never when an earlier copy remains visible.
                    val replace=prior?.takeIf{old->
                        old.owner==context.packageName&&old.track==path.track&&old.folder==path.folder&&
                            old.name==path.name&&run {
                                val earlier=prePublish12Query(path.concrete12(old.volume,old.id),null,null)
                                if(old.volume==pending.columnVolume&&old.id==pending.key)
                                    earlier==written
                                else earlier==null
                            }
                    }
                    publicationReceipt12.persist(PublicationSeal12.Entry(pin,context.packageName,pending.columnVolume,
                        path.track,pending.key,path.folder,path.name,wanted,
                        pngShape?.width?:requireNotNull(jpegShape).width,pngShape?.height?:requireNotNull(jpegShape).height,
                        hash),replace)
                    milestone?.invoke("sealed_pending_ns")
                    checked12()
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING,0)
                // Existing product visibility update is the only provider operation while
                // a model lock is held. Mask precedes portrait; neither model installer
                // acquires the other monitor. No IO/notify/inference/checkpoint callbacks here.
                fun commit12(){
                    if(publishCancelled12())throw kotlinx.coroutines.CancellationException()
                    checkAesPortraitEpoch12(epoch12)
                    check(resolver.update(dest,values,guard.first,guard.second)==1){"无法确认图库发布"}
                    visible=true
                }
                fun portraitCommit12(){
                    if(epoch12==null)commit12() else PortraitHost.withModelMutation12(::commit12)
                }
                milestone?.invoke("before_visibility_gate_ns")
                gate150.verify?.invoke()
                check(prePublish12Query(dest,null,null)==written){"提交前图库记录已变化，未覆盖"}
                ExportPerf.measure(perf,"mediaPublish"){
                    try{
                        if(lease48==null)portraitCommit12()
                        else lease48.committing {portraitCommit12()}
                    }catch(e:MaskEpochGuard12.Changed){throw AutoMaskResolver.stale12(e)}
                }
                milestone?.invoke("published_ns")
                // Visibility is irreversible. Do not mark Room done without a readable
                // copy. A lost reply or failed verification must never delete that copy.
                ExportPerf.measure(perf,"mediaVisibleVerify129"){
                    val finalRow=checkNotNull(prePublish12Query(dest,null,null))
                    check(finalRow.pending==0&&finalRow.bytes==wanted&&
                        owner.samePending129(finalRow.copy(pending=1))){"已发布记录的身份或长度变化，请检查图库"}
                    check(PublicationSeal12.bytesMatch(checkNotNull(resolver.openInputStream(dest)),
                        wanted,hash,if(ticket==null)Runnable{} else Runnable{checkpoint()})){"图库回读与生成内容不符，未标记为已完成"}
                    check(prePublish12Query(dest,null,null)==finalRow){"发布后读回期间图库记录变化"}
                }
                return dest
            }catch(t:Throwable){
                // A failed reporter/Room after visibility does not delete the gallery copy.
                if(!visible)runCatching{
                    // A provider can publish and then throw. Ticketless saves must also
                    // keep a visible row. Recheck ownership atomically at delete time.
                    val owned=written129?:owner129
                    if(owned!=null){
                        // Before the copy a borrowed reservation remains untouched if a
                        // callback aborts. Only undo our own interrupted unsealed write.
                        if(createdHere||writeAttempted){
                            val (where,args)=owned.guard129(commit=written129!=null||!writeAttempted)
                            resolver.delete(dest,where,args)
                        }
                    }else if(createdHere&&t !is SecurityException&&dest.scheme=="content"&&dest.authority=="media"&&
                        dest.query==null&&dest.fragment==null&&dest.pathSegments.size>=3&&
                        dest.pathSegments.first() in setOf("external","external_primary")&&
                        dest.pathSegments.drop(1).dropLast(1) in setOf(path.table.pathSegments.drop(1),listOf("file"))){
                        val id=dest.lastPathSegment?.toLongOrNull()
                        if(id!=null&&id>0){
                            val where=listOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.IS_PENDING,
                                MediaStore.MediaColumns.OWNER_PACKAGE_NAME,MediaStore.MediaColumns.RELATIVE_PATH,
                                MediaStore.MediaColumns.MIME_TYPE,MediaStore.MediaColumns.DISPLAY_NAME).joinToString(" AND "){"$it=?"}
                            resolver.delete(dest,where,arrayOf(id.toString(),"1",context.packageName,path.folder,path.mime,path.name))
                        }
                    }
                }
                throw t
            }
        } finally { file.delete() }
    }
}
