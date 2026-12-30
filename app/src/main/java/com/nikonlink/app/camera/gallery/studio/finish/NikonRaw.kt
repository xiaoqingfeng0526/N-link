package com.nikonlink.app.camera.gallery.studio.finish

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.Keep
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import kotlin.math.*

@Keep
internal fun interface RawStop { fun stopped(): Boolean }

@Keep
internal object RawNative {
    val available = try { System.loadLibrary("nlinkraw"); true }
        catch (_: UnsatisfiedLinkError) { false }
    external fun version(): String
    external fun extract(fd: Int, ppm: String?, half: Boolean, allowance: Long, stop: RawStop?): DoubleArray
    external fun extractTraced(fd: Int, ppm: String?, half: Boolean, allowance: Long, stop: RawStop?, receipt:LongArray): DoubleArray
}

/** Nikon Bayer sensor output, oriented by LibRaw once; spool is app-private and temporary. */
internal object NikonRaw {
    data class Info(val width: Int, val height: Int, val flip: Int, val bps: Int,
                    val nativeBytes: Long, val whiteBalance: DoubleArray, val matrix: FloatArray?)
    data class Preview(val width: Int, val height: Int, val rgb: FloatArray, val camera:CameraReference?=null) {
        // Loaded pixels are immutable; a per-Preview cache is never shared across photos or decodes.
        @Volatile private var hdrIndex:RawHdrIndex?=null
        internal fun prepareHdrIndex(checkpoint:()->Unit):RawHdrIndex {
            hdrIndex?.let{RapidPreviewLab.record("hdr-index-hit",0);return it}
            val now=System.nanoTime()
            val index=RawHdrIndex.build(rgb,checkpoint)
            checkpoint()
            hdrIndex=index
            RapidPreviewLab.record("hdr-index-build",System.nanoTime()-now)
            return index
        }
        internal fun hdrEvidence(basic:BasicAdjust=BasicAdjust()):HdrLinearEvidence.Range {
            val gain=BasicTone.gains(basic)
            val ev=2.0.pow(basic.exposure.toDouble().coerceIn(-5.0,5.0))
            return HdrLinearEvidence.of(rgb,gain.r*ev,gain.g*ev,gain.b*ev)
        }
        fun render(basic: BasicAdjust,checkpoint:()->Unit={}): Bitmap = renderRows(width, height, basic, camera) { y, out ->
            checkpoint()
            rgb.copyInto(out, 0, y * width * 3, (y + 1) * width * 3)
        }
        /** Cached linear draft, center-aligned area resampling before tone mapping. */
        internal fun draft(w:Int,h:Int):Preview {
            require(w in 1..width&&h in 1..height)
            if(w==width&&h==height)return this
            val out=FloatArray(w*h*3)
            fun range(i:Int,from:Int,to:Int)=Pair(i*from.toDouble()/to,(i+1)*from.toDouble()/to)
            val xs=Array(w){range(it,width,w)}
            for(y in 0 until h){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val (top,bottom)=range(y,height,h)
                for(x in 0 until w){
                    val (left,right)=xs[x];val at=(y*w+x)*3
                    var r=0.0;var g=0.0;var b=0.0
                    for(sy in floor(top).toInt() until ceil(bottom).toInt().coerceAtMost(height)){
                        val wy=min(bottom,(sy+1).toDouble())-max(top,sy.toDouble())
                        for(sx in floor(left).toInt() until ceil(right).toInt().coerceAtMost(width)){
                            val weight=wy*(min(right,(sx+1).toDouble())-max(left,sx.toDouble()))
                            val i=(sy*width+sx)*3
                            r+=rgb[i]*weight;g+=rgb[i+1]*weight;b+=rgb[i+2]*weight
                        }
                    }
                    val area=(right-left)*(bottom-top)
                    out[at]=(r/area).toFloat();out[at+1]=(g/area).toFloat();out[at+2]=(b/area).toFloat()
                }
            }
            return Preview(w,h,out,camera)
        }
        fun tone(basic: BasicAdjust): LumenAutoTone.Values {
            val g = BasicTone.gains(basic)
            return LumenAutoTone.estimate(LumenAutoTone.sampleLinear(width, height) { x, y ->
                val i = 3 * (y * width + x)
                (.2126 * g.r * rgb[i] + .7152 * g.g * rgb[i+1] + .0722 * g.b * rgb[i+2]).toFloat()
            },camera?.table)
        }
    }
    data class Raster(val bitmap: Bitmap, val preview: Preview?, val info: Info, val reference:String?)

    private val matrixXyz = doubleArrayOf(.412453,.357580,.180423, .212671,.715160,.072169, .019334,.119193,.950227)
    internal fun conversion(camera: DoubleArray): FloatArray? {
        require(camera.size == 9)
        val m = DoubleArray(9) { i ->
            val x = i % 3; val y = i / 3 * 3
            camera[y]*matrixXyz[x] + camera[y+1]*matrixXyz[3+x] + camera[y+2]*matrixXyz[6+x]
        }
        repeat(3) { y ->
            val i = y*3
            val s = m[i] + m[i+1] + m[i+2]
            if (!s.isFinite() || abs(s) < 1e-9) return null
            for (j in i until i+3) m[j] /= s
        }
        val a=m[0]; val b=m[1]; val c=m[2]
        val d=m[3]; val e=m[4]; val f=m[5]
        val g=m[6]; val h=m[7]; val i=m[8]
        val det = a*(e*i-f*h) - b*(d*i-f*g) + c*(d*h-e*g)
        if (!det.isFinite() || abs(det) < 1e-9) return null
        return doubleArrayOf(e*i-f*h,c*h-b*i,b*f-c*e,f*g-d*i,a*i-c*g,c*d-a*f,d*h-e*g,b*g-a*h,a*e-b*d)
            .map { (it / det).toFloat() }.toFloatArray()
    }
    private fun info(d: DoubleArray): Info {
        require(d.size==21||d.size==28)
        if(d.size==28&&d[22]>0){
            val labels=listOf("libRawOpen","libRawUnpack","libRawProcess","libRawRgb16Write",
                "libRawHookScaleColorsSpan","libRawHookInterpolateSpan","libRawHookConvertRgbSpan")
            labels.forEachIndexed{i,name->
                if(d[21+i]>0)ExportPerf.current()?.time(name,d[21+i].toLong())
            }
            Log.i("NLinkRawStages",labels.mapIndexed { i,name -> "$name=${d[21+i].toLong()}" }.joinToString(" "))
        }
        return Info(d[0].toInt(), d[1].toInt(), d[2].toInt(), d[5].toInt(), d[6].toLong(),
            d.copyOfRange(8, 12), if (d[7] == 1.0) requireNotNull(conversion(d.copyOfRange(12, 21))) {
                "NEF 颜色矩阵无效"
            } else null)
    }

    // MediaStore/DocumentProvider may return a readable proxy FD whose /proc alias
    // cannot be reopened by LibRaw. Preserve original bytes in the app cache only
    // after that precise open failure; ordinary files keep the zero-copy path.
    private fun source(context:Context,uri:Uri,checkpoint:()->Unit,editorStage:EditorRawStage?=null,
                       decode:(Int)->DoubleArray):DoubleArray {
        fun staged(file:File)=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use {
            checkpoint();EditorOpenTelemetry.withStaged { decode(it.fd) }
        }
        editorStage?.current(uri.toString())?.let { return staged(it) }
        try {
            return requireNotNull(context.contentResolver.openFileDescriptor(uri,"r")){"无法读取 NEF 原件"}.use {
                checkpoint();decode(it.fd)
            }
        } catch(e:IllegalStateException){
            if(uri.scheme!="content"||e.message?.startsWith("LibRaw open:")!=true)throw e
            Log.i("NLinkNikonRaw","readable-provider-FD requires local reopen, preserving original bytes")
        }
        val lease=editorStage?:EditorRawStage(uri.toString(),null)
        try {
            val file=lease.capture(uri.toString(),context.cacheDir,checkpoint) {
                EditorOpenTelemetry.stream(
                    requireNotNull(context.contentResolver.openInputStream(uri)){"无法读取 NEF 原件"},
                    EditorOpenTelemetry.Phase.RAW_STAGING
                )
            }
            return staged(file)
        }finally{if(editorStage==null)lease.close()}
    }

    private fun extractCounted(fd:Int,out:String?,preview:Boolean,allowance:Long,stop:RawStop?):DoubleArray {
        EditorOpenTelemetry.rawAttempt(out!=null)
        if(!EditorOpenTelemetry.nativeEnabledForRequest())return RawNative.extract(fd,out,preview,allowance,stop)
        val receipt=longArrayOf(-1L)
        return try { RawNative.extractTraced(fd,out,preview,allowance,stop,receipt) }
        catch (_:UnsatisfiedLinkError) {
            // Unified app retains the previously qualified native LibRaw binary. If
            // the optional diagnostic JNI is absent, report unknown and decode normally.
            RawNative.extract(fd,out,preview,allowance,stop)
        }finally { EditorOpenTelemetry.rawKnown(receipt[0]) }
    }

    fun probe(context: Context, uri: Uri, checkpoint:()->Unit={}): Info = probeSource(context,uri,null,checkpoint)

    fun probeSource(context: Context, uri: Uri, editorStage:EditorRawStage?, checkpoint:()->Unit): Info {
        require(RawNative.available) { "此 ABI 没有 LibRaw 解码器" }
        return info(source(context,uri,checkpoint,editorStage){extractCounted(it,null,false,0L,null)})
    }

    fun nativeAllowance(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        return if (memory.lowMemory) 0L else minOf(576L shl 20, (memory.availMem - memory.threshold - (96L shl 20)).coerceAtLeast(0))
    }

    private fun cameraLook(context:Context,uri:Uri,spool:File,matrix:FloatArray?,checkpoint:()->Unit):CameraReference {
        return DataInputStream(BufferedInputStream(spool.inputStream(),128*1024)).use { stream ->
            val p=Ppm(stream)
            val ratio=min(1.0,800.0/max(p.width,p.height))
            val w=round(p.width*ratio).toInt().coerceAtLeast(1)
            val h=round(p.height*ratio).toInt().coerceAtLeast(1)
            val reader=LinearRows(stream,p,w,h,matrix,checkpoint)
            val values=FloatArray(w*h*3); val row=FloatArray(w*3)
            for(y in 0 until h){reader.row(y,row);row.copyInto(values,y*w*3)}
            val thumb=NefEmbeddedPreview.extract(context,uri)?.let { bytes ->
                val opt=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
                if(opt.outWidth<1||opt.outHeight<1) null else {
                    var sample=1
                    while(max(opt.outWidth,opt.outHeight)/(sample*2)>=800) sample*=2
                    opt.inSampleSize=sample; opt.inJustDecodeBounds=false
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)?.let { original ->
                        val q=min(1.0,800.0/max(original.width,original.height))
                        if(q>=1) original else Bitmap.createScaledBitmap(original,
                            round(original.width*q).toInt().coerceAtLeast(1),round(original.height*q).toInt().coerceAtLeast(1),true)
                            .also { if(it!==original) original.recycle() }
                    }
                }
            }
            try { CameraReference.derive(w,h,values,thumb) } finally { thumb?.recycle() }
        }
    }

    // Probe (half=false) and both decodes are bound to the same immutable, private
    // NEF. Native returns upright dimensions even for 90/270-degree sensor flips.
    // See nlink_raw.cpp: the half estimate uses 3, not 9, bytes per visible pixel.
    internal fun halfOverlapCost26(probe:Info):Long? {
        if(probe.width !in 22..12000||probe.height !in 22..12000||
            probe.flip !in setOf(0,3,5,6)||probe.nativeBytes !in 1L..(576L shl 20))return null
        val area=probe.width.toLong()*probe.height
        val sensorBytes=probe.nativeBytes-9L*area-(50L shl 20)
        if(sensorBytes !in (2L*area)..(2L*14000*14000)||sensorBytes%2L!=0L)return null
        return probe.nativeBytes-6L*area+(64L shl 20)
    }

    // Guard the transient half + full overlap separately from the full + model
    // lease. The ordinary decoder keeps its original, independently checked limit.
    internal fun halfOverlapFits26(extra:Long,available:Long,threshold:Long,low:Boolean):Boolean {
        if(low||extra !in 1L..(512L shl 20)||threshold<0L||available<=threshold)return false
        return available-threshold>=((576L+512L+384L) shl 20)+extra
    }

    fun read(context: Context, uri: Uri, targetEdge: Int, preview: Boolean, basic: BasicAdjust,
             mode: RawDevelopMode = RawDevelopMode.LINEAR, checkpoint: () -> Unit = {},
             prepared:FullGraphP6?=null,halfSensor26:Info?=null,
             onHalfStage26:((Info,Boolean)->Unit)?=null,editorStage:EditorRawStage?=null): Raster {
        require(editorStage==null || (preview && prepared==null))
        require(prepared==null||(!preview&&mode==RawDevelopMode.LINEAR&&prepared.sourceUri==uri))
        require(RawNative.available) { "此 ABI 没有 LibRaw 解码器" }
        val fixedCamera=if(!preview&&mode==RawDevelopMode.CAMERA_REFERENCE) {
            val low=read(context,uri,800,true,BasicAdjust(),mode,checkpoint)
            try { low.preview?.camera } finally { low.bitmap.recycle() }
        } else null
        val spool = prepared?.file ?: File.createTempFile("nlink-bayer-", ".ppm", context.cacheDir)
        try {
            val stop = RawStop { try { checkpoint(); false } catch (_: InterruptedException) { true }
                catch (_: kotlinx.coroutines.CancellationException) { true } }
            val sensor26=halfSensor26?.takeIf {
                preview && prepared==null && mode==RawDevelopMode.LINEAR && onHalfStage26!=null &&
                    uri.scheme=="file" && uri.lastPathSegment?.startsWith("nlink-job-immutable-")==true
            }
            val trace26=if(sensor26!=null)ExportPerf.current() else null
            if(sensor26!=null){
                val extra=halfOverlapCost26(sensor26)
                val m=ActivityManager.MemoryInfo()
                context.getSystemService(ActivityManager::class.java).getMemoryInfo(m)
                if(extra!=null && halfOverlapFits26(extra,m.availMem,m.threshold,m.lowMemory)){
                    checkpoint()
                    trace26?.maximum("raw26ReservedHalfEstimate",extra)
                    onHalfStage26?.invoke(sensor26,true)
                }else trace26?.count("raw26HalfMemoryOrGeometryDenied",1L)
            }
            val halfStart26=if(trace26!=null)System.nanoTime() else 0L
            val decoded = prepared?.info ?: info(source(context,uri,checkpoint,editorStage) {
                extractCounted(it, spool.absolutePath, preview, nativeAllowance(context), stop)
            })
            checkpoint()
            if(sensor26!=null){
                if(trace26!=null){
                    val end=System.nanoTime()
                    trace26.maximum("raw26HalfBeginNs",halfStart26)
                    trace26.maximum("raw26HalfEndNs",end)
                    trace26.time("raw26HalfReadAndDecode",end-halfStart26)
                }
                check(sensor26.width==decoded.width && sensor26.height==decoded.height &&
                    sensor26.flip==decoded.flip && sensor26.nativeBytes-decoded.nativeBytes==
                    6L*decoded.width*decoded.height) { "RAW draft no longer matches the private probe" }
                // Lower-pressure fallback can hide P6 downsampling even when two
                // simultaneous LibRaw instances were not admitted.
                onHalfStage26?.invoke(sensor26,false)
            }
            // Probe dimensions are pre-half; do not compare a draft against native full dimensions.
            if(!preview)RawSpool09.verify(spool,decoded.width,decoded.height,100_000_000L)
            val camera=fixedCamera ?: if(preview&&mode==RawDevelopMode.CAMERA_REFERENCE)
                cameraLook(context,editorStage?.current(uri.toString())?.let{Uri.fromFile(it)}?:uri,
                    spool,decoded.matrix,checkpoint) else null
            return DataInputStream(BufferedInputStream(spool.inputStream(), 128 * 1024)).use { stream ->
                val header = Ppm(stream)
                val factor = minOf(1.0, targetEdge.toDouble() / maxOf(header.width, header.height))
                val w = round(header.width * factor).toInt().coerceAtLeast(1)
                val h = round(header.height * factor).toInt().coerceAtLeast(1)
                val reader = LinearRows(stream, header, w, h, decoded.matrix, checkpoint)
                val raster = if (preview) {
                    val linear = FloatArray(w*h*3)
                    val row = FloatArray(w*3)
                    for (y in 0 until h) { reader.row(y, row); row.copyInto(linear, y*w*3) }
                    val frame = Preview(w,h,linear,camera)
                    Raster(frame.render(BasicAdjust()), frame, decoded,camera?.source)
                } else Raster(renderRows(w,h,basic,camera,reader::row),null,decoded,camera?.source)
                val summary = "sensor=true decoder=" + RawNative.version() + " bits=" + decoded.bps +
                    " full=" + decoded.width + "x" + decoded.height + " libraw=" + header.width + "x" + header.height +
                    " raster=" + w + "x" + h + " flip=" + decoded.flip + " wb=" + decoded.whiteBalance.joinToString(",") +
                    " matrix=" + (decoded.matrix?.joinToString(",") ?: "LibRaw sRGB") +
                    " linearRGB16=true half=" + preview + " projectedNativeBytes=" + decoded.nativeBytes +
                    " develop=" + mode.name + " reference=" + (camera?.source ?: "linear") +
                    " referenceChroma=" + (camera?.chroma ?: 1f)
                Log.i("NLinkNikonRaw", summary)
                raster
            }
        } finally { if(prepared==null)spool.delete() }
    }

    /** One original, oriented native spool per explicit detail session. Pans seek this spool
     * rather than repeatedly opening/decompressing the NEF. This is not a proxy or export input. */
    internal class EditorOriginal internal constructor(
        private val spool:File, private val pixels:java.io.RandomAccessFile, val width:Int,val height:Int,
        private val dataOffset:Long,private val rgbMatrix:FloatArray?,private val camera:CameraReference?,
        val nativeFlip138:Int=0
    ):AutoCloseable{
        private var closed=false
        @Synchronized fun read(view:EditorRegionGeometry.Box,halo:Int,checkpoint:()->Unit):EditorJpegOriginal.Tile =
            readLinear138(view,halo,BasicAdjust(),checkpoint)

        @Synchronized fun readLinear138(view:EditorRegionGeometry.Box,halo:Int,basic138:BasicAdjust,checkpoint:()->Unit):EditorJpegOriginal.Tile{
            require(basic138.copy(exposure=0f,temperature=0f,tint=0f,sample=BalanceSample())==BasicAdjust())
            check(!closed)
            // LibRaw has already oriented its raster. PPM offsets address upright coordinates.
            val plan=EditorRegionGeometry.plan(width,height,1,view,halo)
            val area=plan.uprightHalo
            require(area.width.toLong()*area.height<=4L*1024*1024){"细节视窗超出安全内存预算"}
            val bytes=ByteArray(area.width*6)
            val rgb=renderRows(area.width,area.height,basic138,camera){row,out->
                checkpoint()
                pixels.seek(dataOffset+(((area.t+row)*width.toLong()+area.l)*6))
                pixels.readFully(bytes)
                fun code(i:Int)=(((bytes[i].toInt() and 255) shl 8) or (bytes[i+1].toInt() and 255)).toDouble()
                val matrix=rgbMatrix
                for(x in 0 until area.width){
                    val i=x*6;val a=code(i);val b=code(i+2);val c=code(i+4);val j=x*3
                    val k=1.0/65535.0
                    if(matrix==null){out[j]=(a*k).toFloat();out[j+1]=(b*k).toFloat();out[j+2]=(c*k).toFloat()}
                    else for(ch in 0..2){
                        val at=ch*3
                        out[j+ch]=((matrix[at]*a+matrix[at+1]*b+matrix[at+2]*c)*k).toFloat()
                    }
                }
            }
            try{checkpoint();return EditorJpegOriginal.Tile(rgb,plan,width,height)}
            catch(t:Throwable){rgb.recycle();throw t}
        }
        @Synchronized override fun close(){
            if(closed)return
            closed=true
            try{pixels.close()}finally{spool.delete()}
        }
    }

    internal fun openEditorOriginal(context:Context,uri:Uri,camera:CameraReference?,checkpoint:()->Unit):EditorOriginal =
        openEditorRaster138(context,camera,checkpoint) { decode -> source(context,uri,checkpoint,decode=decode) }

    /** Read from the same open descriptor that was hashed. Never resolve the content URI a second time here. */
    internal fun openVerified138(context:Context,fd:java.io.FileDescriptor,checkpoint:()->Unit,
                                 camera:CameraReference?=null):EditorOriginal =
        openEditorRaster138(context,camera,checkpoint) { decode ->
            ParcelFileDescriptor.dup(fd).use { decode(it.fd) }
        }

    private fun openEditorRaster138(context:Context,camera:CameraReference?,checkpoint:()->Unit,
                                    from:((Int)->DoubleArray)->DoubleArray):EditorOriginal{
        require(RawNative.available){"此设备无法解码 RAW 原图区域"}
        require(ExportPressure.queuedMonitorPressure()==QueuedMonitorPressure.PASSIVE){"监看优先，请稍后查看 RAW 原图细节"}
        require(android.os.StatFs(context.cacheDir.path).availableBytes>=768L*1024*1024){"暂存 RAW 原图的空间不足"}
        val dir=File(context.cacheDir,"p5-raw-editor-tmp")
        dir.mkdirs()
        val cutoff=System.currentTimeMillis()-3_600_000L
        dir.listFiles()?.filter{it.isFile&&it.name.startsWith("nlink-p5-original-")&&it.name.endsWith(".ppm")&&it.lastModified()<cutoff}
            ?.forEach { it.delete() }
        val file=File.createTempFile("nlink-p5-original-",".ppm",dir)
        try{
            val stop=RawStop{try{checkpoint();false}catch(_:InterruptedException){true}
                catch(_:kotlinx.coroutines.CancellationException){true}}
            val native=info(from{
                extractCounted(it,file.absolutePath,false,nativeAllowance(context),stop)
            })
            checkpoint()
            val p=RawSpool09.verify(file,native.width,native.height,100_000_000L)
            val offset=p.payload
            val backing=java.io.RandomAccessFile(file,"r")
            Log.i("NLinkEditorOriginal","raw-spool opened "+p.width+"x"+p.height+" bytes="+file.length())
            return EditorOriginal(file,backing,p.width,p.height,offset,native.matrix,camera,native.flip)
        }catch(t:Throwable){file.delete();checkpoint();throw t}
    }

    private class Ppm(private val stream: DataInputStream) {
        fun token(): String {
            var c = stream.readUnsignedByte()
            while (c <= 32 || c == 35) {
                if (c == 35) while (c != 10) c = stream.readUnsignedByte()
                c = stream.readUnsignedByte()
            }
            val s = StringBuilder()
            while (c > 32 && s.length < 16) {
                s.append(c.toChar())
                c = stream.readUnsignedByte()
            }
            require(c <= 32) { "LibRaw PPM header invalid" }
            return s.toString()
        }
        val kind = token()
        val width = token().toInt()
        val height = token().toInt()
        init { require(kind == "P6" && width in 22..12000 && height in 22..12000 && token() == "65535") }
    }

    /** Streaming rectangular resample; no full-frame Java Float/Short arrays at export. */
    private class LinearRows(val stream: DataInputStream, val src: Ppm, val w: Int, val h: Int,
                             val matrix: FloatArray?, val check: () -> Unit) {
        private val codes = ByteArray(src.width*6)
        private val scaled = FloatArray(w*3)
        private var lastY = -1
        private val dx = src.width.toDouble()/w
        private val dy = src.height.toDouble()/h
        // The horizontal support of each output pixel is identical across sensor rows.
        // Keep the old FP64 overlap expression and the original left-to-right summation.
        private val horizontal=RawAreaAxis(src.width,w)
        private fun code(x: Int, c: Int): Int {
            val i = (x*3+c)*2
            return ((codes[i].toInt() and 255) shl 8) or (codes[i+1].toInt() and 255)
        }
        private fun read() {
            check()
            stream.readFully(codes)
            lastY++
            for (x in 0 until w) {
                var a=0.0; var b=0.0; var c=0.0
                var n=horizontal.starts[x]
                for (at in horizontal.offsets[x] until horizontal.offsets[x+1]) {
                    val weight=horizontal.weights[at]
                    a += weight*code(n,0); b += weight*code(n,1); c += weight*code(n,2)
                    n++
                }
                val k = 1.0 / (dx*65535.0)
                val j = x*3
                val rgb = matrix
                if (rgb == null) {
                    scaled[j]=(a*k).toFloat(); scaled[j+1]=(b*k).toFloat(); scaled[j+2]=(c*k).toFloat()
                } else for (ch in 0..2) {
                    val i = ch*3
                    scaled[j+ch] = ((rgb[i]*a + rgb[i+1]*b + rgb[i+2]*c)*k).toFloat()
                }
            }
        }
        // A full-resolution P6 row only depends on the corresponding sensor row.
        // Do not recompute discarded prefixes each time a reversed band reopens it.
        fun seekFull182(top:Int) {
            if(top==0 || w!=src.width || h!=src.height)return
            require(lastY== -1 && top in 0 until h)
            var remaining=top.toLong()*codes.size
            while(remaining>0L){
                check()
                val skipped=stream.skip(remaining)
                if(skipped<=0L){
                    val n=minOf(codes.size.toLong(),remaining).toInt()
                    stream.readFully(codes,0,n)
                    remaining-=n
                }else remaining-=skipped
            }
            lastY=top-1
        }
        fun row(y: Int, out: FloatArray) {
            out.fill(0f)
            val lo = y*dy; val hi = (y+1)*dy
            for (sy in floor(lo).toInt() until ceil(hi).toInt().coerceAtMost(src.height)) {
                while (sy > lastY) read()
                val overlap = ((min(hi,sy+1.0)-max(lo,sy.toDouble()))/dy).toFloat()
                for (i in out.indices) out[i] += scaled[i]*overlap
            }
        }
    }

    internal fun rawStreamingIssue(recipe:FinishRecipe,heap:Long):String? {
        val c=recipe.color
        return when{
            recipe.export.sizeMode!=SizeMode.SOURCE -> "不是原寸档"
            !RawNative.available||!ScanlineJpeg.available -> "缺少原始显影或分带 JPEG 组件"
            recipe.layout!=LayoutLayer()||recipe.marks!=MarksLayer()||!recipe.photoCrop.isIdentity -> "RAW 版式、标注或几何需完整画布"
            !recipe.photoLocal.neutral -> "RAW 光学校正、蒙版或修复需跨带像素"
            BasicTone.needsGuide(c.adjust.basic) -> "旧 RAW 快速分带链不支持全图亮暗影调引导，请改走 RAW 完整分带"
            c.source!=ColorSource.NONE||c.rawDevelop!=RawDevelopMode.LINEAR -> "旧 RAW 快速分带链不支持该校准或摄影色表"
            !c.detail.neutral||c.finishing!=DevelopFinish() -> "RAW 空间细节或光效需未截断的完整邻域"
            heap<48L*1024*1024 -> "RAW 原尺寸分带剩余内存不足"
            else -> null
        }
    }
    internal fun rawStreamingSupported(recipe:FinishRecipe,heap:Long)=rawStreamingIssue(recipe,heap)==null

    /** Full native LibRaw demosaic, then PPM row resampling, rendering and scanline JPEG. Keeps
     * only one rendered band and one native output spool; this is never a decoded preview JPEG. */
    internal fun streamOriginalJpeg(context:Context,uri:Uri,file:File,recipe:FinishRecipe,
        checkpoint:()->Unit):JpegStreaming.Size? {
        if(!rawStreamingSupported(recipe,RenderMemory.remainingHeap()))return null
        val spool=File.createTempFile("nlink-bayer-stream-",".ppm",context.cacheDir)
        val perf=ExportPerf.current()
        try {
            val stop=RawStop { try{checkpoint();false}catch(_:InterruptedException){true}
                catch(_:kotlinx.coroutines.CancellationException){true} }
            val info=ExportPerf.measure(perf,"libRawDecodeAndSpool") {
                info(source(context,uri,checkpoint){
                    extractCounted(it,spool.absolutePath,false,nativeAllowance(context),stop)
                })
            }
            checkpoint()
            RawSpool09.verify(spool,info.width,info.height,100_000_000L)
            return DataInputStream(BufferedInputStream(spool.inputStream(),128*1024)).use { stream->
                val src=Ppm(stream)
                val w=src.width;val h=src.height
                require(!ExportRaster.beyondRaw(w,h)&&ExportRaster.output(w,h)){"该 RAW 暂无已验证的原尺寸分带出口；原片未改。"}
                require(maxOf(w,h)>=2560){"原始 RAW 尺寸与探测不符"}
                val reader=LinearRows(stream,src,w,h,info.matrix,checkpoint)
                val a=recipe.color.adjust.basic
                val rgb=IntArray(w*32);val linear=FloatArray(w*3)
                val gains=BasicTone.gains(a)
                val ev=2.0.pow(a.exposure.toDouble().coerceIn(-5.0,5.0))
                val controls=recipe.color.afterRawExposureAndBalance()
                val tone=ColorPipeline.baseTransform(controls)
                val develop=LumenColor.prepare(controls.develop)
                fun code(v:Float,k:Double)=gamma[(v*k*ev).coerceIn(0.0,1.0).times(65536).roundToInt()]
                ScanlineJpeg.open(file,w,h,recipe.export.jpegQuality).use{ enc->
                    for(y in 0 until h step 32){
                        checkpoint()
                        val n=min(h-y,32)
                        // JNI requires exact width*rows, including the last short band.
                        val band=if(n==32)rgb else IntArray(w*n)
                        for(j in 0 until n){
                            reader.row(y+j,linear)
                            for(x in 0 until w){
                                val x3=x*3
                                band[j*w+x]=0xff000000.toInt() or (code(linear[x3],gains.r) shl 16) or
                                    (code(linear[x3+1],gains.g) shl 8) or code(linear[x3+2],gains.b)
                            }
                        }
                        if(controls.adjust.isNeutral&&controls.develop.neutral)enc.write(band,n)
                        else {
                            val initial=Bitmap.createBitmap(w,n,Bitmap.Config.ARGB_8888)
                            var toned=initial;var finished=initial
                            try{
                                initial.setPixels(band,0,w,0,0,w,n)
                                toned=tone(initial)
                                finished=develop(toned,toned!==initial)
                                finished.getPixels(band,0,w,0,0,w,n)
                                enc.write(band,n)
                            }finally{listOf(initial,toned,finished).distinct().forEach(Bitmap::recycle)}
                        }
                    }
                    checkpoint();ExportPerf.measure(perf,"rawStreamEncodeClose"){enc.finish()}
                }
                Log.i("NLinkNikonRaw","raw-stream:true sensor="+info.width+"x"+info.height+
                    " bps="+info.bps+" demosaiced="+src.width+"x"+src.height+" output="+w+"x"+h+
                    " half=false rows=32 estimatedNative="+info.nativeBytes)
                JpegStreaming.Size(w,h)
            }
        }finally{spool.delete()}
    }

    // The actual sink determines whether JPEG JNI is required. A PNG recipe can
    // also be used to request JPEG sharing, so never infer this from its fields.
    internal fun fullGraphIssue(recipe:FinishRecipe,pngSink:Boolean=false):String? =
        rawGraphIssue137(recipe,pngSink,RawNative.available) { ScanlineJpeg.available }
    internal fun acceptsFullGraph(recipe:FinishRecipe,pngSink:Boolean=false):Boolean =
        fullGraphIssue(recipe,pngSink)==null

    /** Only a completely closed, oriented P6 belongs here. Open readers never escape the consumer. */
    internal class FullGraphP6 internal constructor(
        val sourceUri:Uri,val sourceSha:String?,val file:File,val info:Info,val layout:RawSpool09.Layout,
        private val scratch12:RawP6ScratchOwner12.Sensor?=null
    ):java.io.Closeable {
        internal fun matches(uri:Uri,digest:String,w:Int,h:Int)=sourceUri==uri&&sourceSha==digest&&
            layout.width==w&&layout.height==h&&file.isFile&&file.length()==layout.bytes
        override fun close(){
            if(scratch12!=null){scratch12.close();return}
            if(!file.delete()&&file.exists()){
                if(sourceSha!=null)throw java.io.IOException("exact private full P6 cleanup")
                else Log.w("NLinkNikonRaw","serial full P6 cleanup failed")
            }
        }
    }

    /**
     * Serial fallback for a single verified source ticket. A GPU retry can borrow the
     * same sealed sensor spool, but never the first attempt's colour, readers or output.
     * The caller joins/cleans any failed ahead worker before taking this slot and
     * closes it before dropping the immutable NEF snapshot. Only the render owner calls it.
     */
    internal class SerialP6(
        private val uri:Uri, private val digest:String,
        private val load:(()->Unit)->FullGraphP6
    ):java.io.Closeable {
        constructor(context:Context,uri:Uri,digest:String):this(uri,digest,{ check ->
            prepareFullGraphP6(context,uri,check,sourceSha=digest,isAhead=false)
        })

        private var retained:FullGraphP6?=null
        private var closed=false

        fun borrow(checkpoint:()->Unit):FullGraphP6 {
            check(!closed) { "closed RAW ticket" }
            checkpoint()
            val prior=retained
            val sensor=prior ?: load(checkpoint).also { retained=it }
            checkpoint()
            check(sensor.matches(uri,digest,sensor.info.width,sensor.info.height)) {
                "ticket RAW source or sensor spool changed"
            }
            // streamFullGraph verifies the exact P6 header and size anew on each open.
            ExportPerf.current()?.count(if(prior==null)"raw26SerialP6Created" else "raw26SerialP6Reused",1)
            return sensor
        }

        override fun close(){
            if(closed)return
            closed=true
            val previous=retained
            retained=null
            previous?.close()
        }
    }

    internal fun prepareFullGraphP6(context:Context,uri:Uri,checkpoint:()->Unit,
        explicitTrace:ExportPerf.Trace?=null,sourceSha:String?=null,
        isAhead:Boolean=sourceSha!=null):FullGraphP6 {
        val perf=explicitTrace?:ExportPerf.current()
        val owned12=RawP6Scratch12.reserveIfEnabled(context,!isAhead,checkpoint)
        val spool=owned12?.file()?:File.createTempFile("nlink-sensor-graph-",".ppm",context.cacheDir)
        var complete=false
        try{
            val stop=RawStop { try{checkpoint();false}catch(_:InterruptedException){true}
                catch(_:kotlinx.coroutines.CancellationException){true} }
            if(!isAhead)com.nikonlink.app.camera.liveview.video.Review04Avc.event("raw-graph-native-decode-start")
            val decoded=try{ExportPerf.measure(perf,if(isAhead)"raw12AheadDecodeAndSpool" else "libRawDecodeAndSpool") {
                val d=source(context,uri,checkpoint){extractCounted(it,spool.absolutePath,false,nativeAllowance(context),stop)}
                if(isAhead&&d.size==28) {
                    listOf("RawOpen","RawUnpack","RawProcess","RawWriteRows").forEachIndexed { i,k ->
                        if(d[21+i]>0) perf?.time("raw12Ahead"+k,d[21+i].toLong())
                    }
                }
                info(d)
            }}finally{if(!isAhead)com.nikonlink.app.camera.liveview.video.Review04Avc.event("raw-graph-native-decode-end")}
            checkpoint()
            val layout=RawSpool09.verify(spool,decoded.width,decoded.height,100_000_000L)
            owned12?.checkClosedSize(layout.bytes)
            if(sourceSha!=null&&!spool.setReadOnly())throw java.io.IOException("immutable full P6 sealing failed")
            val p=FullGraphP6(uri,sourceSha,spool,decoded,layout,owned12)
            complete=true
            return p
        }finally{if(!complete){
            if(owned12!=null)try{owned12.close()}catch(e:java.io.IOException){
                Log.w("NLinkNikonRaw","private P6 failed cleanup: "+e.javaClass.simpleName)
            }else if(!spool.delete()&&spool.exists())Log.w("NLinkNikonRaw","private P6 failed cleanup")
        }}
    }

    internal fun streamFullGraph(context:Context,uri:Uri,file:File,recipe:FinishRecipe,photo:FinishPhoto,
        assets:File,checkpoint:()->Unit,portrait:((Int,Int)->PortraitHost.Session?)?=null,
        nativePortrait:((org.nlink.portrait.NativePhoto.Source)->OriginalPortrait.Band)?=null,
        preclosed:FullGraphP6?=null,pngMetadata:((Int,Int)->ByteArray)?=null):JpegStreaming.Size? {
        if(!acceptsFullGraph(recipe,pngSink=pngMetadata!=null))return null
        val perf=ExportPerf.current()
        val started=android.os.SystemClock.elapsedRealtime()
        require(preclosed==null||preclosed.sourceUri==uri)
        val p=preclosed?:prepareFullGraphP6(context,uri,checkpoint)
        try{
            val spool=p.file
            val decoded=p.info
            val head=if(preclosed==null)p.layout else RawSpool09.verify(spool,decoded.width,decoded.height,100_000_000L)
            val w=head.width;val h=head.height
            val a=recipe.color.adjust.basic
            val gains=BasicTone.gains(a)
            val ev=2.0.pow(a.exposure.toDouble().coerceIn(-5.0,5.0))
            val controls=recipe.copy(color=recipe.color.afterRawExposureAndBalance())
            val fast=ExportRawBands.open(spool,w,h,gamma,decoded.matrix,doubleArrayOf(gains.r,gains.g,gains.b,ev))
            var slow:DataInputStream?=null
            var reader:LinearRows?=null
            var next=-1
            val linear=FloatArray(w*3)
            fun resolve(top:Int,bottom:Int,cache:Boolean):Bitmap {
                checkpoint()
                val bmp=Bitmap.createBitmap(w,bottom-top,Bitmap.Config.ARGB_8888).apply{setHasAlpha(false)}
                try{
                    val ok=fast?.let { ExportPerf.measure(perf,"rawNativeLinearRows") { it.read(top,bmp) } }==true
                    if(!ok) ExportPerf.measure(perf,"rawJvmLinearRows") {
                        if(reader==null||top<next){
                            slow?.close()
                            val stream=DataInputStream(BufferedInputStream(spool.inputStream(),128*1024));slow=stream
                            reader=LinearRows(stream,Ppm(stream),w,h,decoded.matrix,checkpoint).also{it.seekFull182(top)}
                        }
                        val band=IntArray(w*(bottom-top))
                        for(y in top until bottom){
                            reader!!.row(y,linear)
                            fun code(v:Float,g:Double)=gamma[(v*g*ev).coerceIn(0.0,1.0).times(65536).roundToInt()]
                            for(x in 0 until w){val k=x*3
                                band[(y-top)*w+x]=0xff000000.toInt() or (code(linear[k],gains.r) shl 16) or
                                    (code(linear[k+1],gains.g) shl 8) or code(linear[k+2],gains.b)
                            }
                        }
                        next=bottom
                        bmp.setPixels(band,0,w,0,0,w,bottom-top)
                    }
                    perf?.count(if(ok)"rawNativePixels" else "rawJvmPixels",w.toLong()*(bottom-top))
                    return bmp
                }catch(t:Throwable){bmp.recycle();throw t}
            }
            val style=recipe.color.portrait?.takeIf{it.active}
            val faceWorking=if(style!=null)14L shl 20 else 0L
            val faceBandBytesPerRow=if(style!=null)w.toLong()*14 else 0L
            var face:PortraitHost.Session?=null
            var original:OriginalPortrait.Band?=null
            var prefix18:Raw12PrefixNative18.Reader?=null
            val result=try {
                if(style!=null&&nativePortrait==null)face=requireNotNull(portrait?.invoke(w,h))
                if(nativePortrait!=null){
                    val srgb=requireNotNull(ExportRawBands.open(spool,w,h,gamma,decoded.matrix,doubleArrayOf(1.0,1.0,1.0,1.0))){
                        "原尺度 RAW 磨皮缺少中性 SDR 窗口提供器"
                    }
                    srgb.use { neutral->
                        val provider=object:org.nlink.portrait.NativePhoto.Source{
                            override fun width()=w
                            override fun height()=h
                            override fun read(r:android.graphics.Rect):Bitmap {
                                require(r.left>=0&&r.top>=0&&r.right<=w&&r.bottom<=h)
                                val out=Bitmap.createBitmap(r.width(),r.height(),Bitmap.Config.ARGB_8888)
                                val bytes=IntArray(r.width()*32)
                                try{
                                    for(top in r.top until r.bottom step 32){
                                        checkpoint()
                                        val n=minOf(32,r.bottom-top)
                                        val strip=Bitmap.createBitmap(w,n,Bitmap.Config.ARGB_8888)
                                        try{
                                            check(neutral.read(top,strip))
                                            strip.getPixels(bytes,0,r.width(),r.left,0,r.width(),n)
                                            out.setPixels(bytes,0,r.width(),0,top-r.top,r.width(),n)
                                        }finally{strip.recycle()}
                                    }
                                    return out
                                }catch(e:Throwable){out.recycle();throw e}
                            }
                        }
                        original=nativePortrait(provider)
                    }
                }
                val prepared149=if(face!=null && controls.color.aes?.active==true)
                    BaseColorRuntime.current(controls.color) else null
                val hot149=prepared149?.hot149
                val public158=prepared149?.public158
                val trial145=if(preclosed==null && face==null && nativePortrait==null &&
                    controls.color.portrait==null && controls.color.aes?.active==true)
                    RawSpool145.noFace187(uri,recipe,controls,p,context.cacheDir,jpegSink248=pngMetadata==null)
                else RawSpool145.begin(face,controls.color) ?:
                    if(public158!=null && preclosed==null && face!=null && nativePortrait==null)
                        public158.begin(face,uri,recipe,controls,p,context.cacheDir) else
                    if(hot149!=null && preclosed==null && face!=null && nativePortrait==null &&
                        prepared149.prediction!=null && prepared149.portraitField==null &&
                        RawSpool145.hotEligible149(controls,perf!=null))
                        hot149.begin(face,uri,controls.color,p,context.cacheDir) else null
                fun posed(top:Int,bottom:Int,cache:Boolean):Bitmap {
                    trial145?.let{it.source+=w.toLong()*(bottom-top)}
                    val b=resolve(top,bottom,cache)
                    val session=face;val native=original
                    if(session==null&&native==null)return b
                    try {
                        val out=if(native!=null)native.render(b,top,requireNotNull(style).strength,checkpoint)
                        else requireNotNull(session).renderFreshRaw121(b,com.nikonlink.portrait.api.RectPx(0,top,w,bottom-top),requireNotNull(style),checkpoint)
                        if(out!==b)b.recycle()
                        return out
                    }catch(e:Throwable){b.recycle();throw e}
                }
                val bandRows=perf?.bandRows?:96
                // Keep one bounded input+result slab, accounted independently of the existing renderer.
                val reserve18=10L*w*bandRows+4L*65537+96
                if(perf?.raw18DirectPrefix==true&&nativePortrait==null&&original==null&&
                    bandRows in 1..128&&decoded.flip==0&&controls.color.aes?.active==true&&
                    controls.color.source==ColorSource.CUBE&&BasicTone.needsGuide(controls.color.adjust.basic)&&
                    controls.photoCrop.isIdentity&&controls.photoLocal.neutral&&controls.layout==LayoutLayer()&&
                    controls.marks==MarksLayer()&&!controls.export.ultraHdr&&reserve18<RenderMemory.remainingHeap()/8L){
                    prefix18=Raw12PrefixNative18.Reader.open(spool,head,bandRows,gamma,decoded.matrix,
                        doubleArrayOf(gains.r,gains.g,gains.b,ev))
                    perf.count(if(prefix18!=null)"raw18DirectP6ReaderOpened" else "raw18DirectP6ReaderUnavailable",1)
                    if(prefix18!=null)perf.maximum("raw18DirectP6SeparateReservation",reserve18)
                }
                val prefixSource:((Int,Int)->Raw12PrefixBand18?)?=prefix18?.let { bridge->
                    {top,bottom->
                        val pStyle=style
                        // Covered or uncertain bands still run the actual original Portrait+Bitmap code.
                        if(pStyle!=null&&face?.noPortraitWorkInRawRows18(top,bottom,pStyle)!=true){
                            perf?.count("raw18PortraitProtectedRows",(bottom-top).toLong())
                            null
                        }else bridge.read(top,bottom,checkpoint)
                    }
                }
                JpegStreaming.writeSource(file,w,h,controls.pngBands182(pngMetadata!=null),checkpoint,bandRows,true,photo,assets,1,started,true,
                    pngMetadata=pngMetadata,
                    extraWorking=faceWorking+(original?.workingBytes?:0L)+(if(prefix18==null)0 else reserve18),
                    guideReadAhead15=com.nikonlink.app.BuildConfig.NLINK_HTP14 && perf!=null &&
                        perf.value("serialGuide15")==0L && fast!=null && prefix18==null && original==null &&
                        (style==null||face?.canReadSparseAhead15()==true) &&
                        !File(context.cacheDir,"legacy15-guide").exists(),
                    rawBandExtra=faceBandBytesPerRow,nativeBand18=prefixSource,trial145=trial145,read=::posed)
                    .also { if(it!=null){
                        hot149?.checkEnd(requireNotNull(face))
                        public158?.checkEnd(requireNotNull(face))
                    } }
            }finally{try{prefix18?.close()}finally{try{original?.close();face?.close()}finally{fast?.close();slow?.close()}}}
            if(result!=null)Log.i("NLinkNikonRaw","raw-full-graph:true sensor="+decoded.width+"x"+decoded.height+
                " oriented="+w+"x"+h+" bps="+decoded.bps+" flip="+decoded.flip+" half=false output="+result.width+"x"+result.height)
            return result
        }finally{if(preclosed==null)p.close()}
    }

    private val gamma = IntArray(65537) {
        val x = it / 65536.0
        ((if (x <= .0031308) x * 12.92 else 1.055 * x.pow(1.0/2.4) - .055) * 255.0).roundToInt()
    }
        private fun renderRows(w: Int,h: Int,basic: BasicAdjust,camera: CameraReference?,next: (Int,FloatArray)->Unit): Bitmap {
        val output = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        try {
            val row=FloatArray(w*3); val rgb=IntArray(w)
            val gains=BasicTone.gains(basic)
            val ev=2.0.pow(basic.exposure.toDouble().coerceIn(-5.0,5.0))
            fun channel(v:Float,gain:Double) = gamma[(v*gain*ev).coerceIn(0.0,1.0).times(65536).roundToInt()]
            for (y in 0 until h) {
                next(y,row)
                for (x in 0 until w) {
                    val i=x*3
                    rgb[x]= if(camera==null) (255 shl 24) or (channel(row[i],gains.r) shl 16) or
                        (channel(row[i+1],gains.g) shl 8) or channel(row[i+2],gains.b) else {
                        val p=camera.display(row[i]*gains.r*ev,row[i+1]*gains.g*ev,row[i+2]*gains.b*ev)
                        fun q(v:Double)=(v.coerceIn(0.0,1.0)*255).roundToInt()
                        (255 shl 24) or (q(p.r) shl 16) or (q(p.g) shl 8) or q(p.b)
                    }
                }
                output.setPixels(rgb,0,w,0,y,w,1)
            }
            return output
        } catch (t: Throwable) {
            output.recycle()
            throw t
        }
    }
}

internal fun ColorLayer.afterRawExposureAndBalance() = copy(adjust = adjust.copy(basic = adjust.basic.copy(
    exposure = 0f, temperature = 0f, tint = 0f, sample = BalanceSample(),
)))
