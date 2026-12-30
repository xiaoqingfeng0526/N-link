
package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File
import java.io.InputStream

enum class StaticBaseScope { SOURCE, PORTABLE }

/** A user-owned colour asset, independent of the photographic CUBE/NP3 choice. */
data class StaticColorBase(
    val path:String,
    val digest:String,
    val sourceDigest:String,
    val amount:Float,
    val scope:StaticBaseScope,
    // Preserve an unreadable historical reference. Turning it into a no-op would change old exports.
    val retainedRecord:String?=null,
    val migratedDomain:Boolean=false,
) {
    val active get()=amount>0f||retainedRecord!=null
    fun forOtherPhoto()=takeIf{scope==StaticBaseScope.PORTABLE||retainedRecord!=null}
}

enum class AesStyle(val wireId:String,val label:String) {
    FLUX("flux2_dev","FLUX.2 dev"),
    FIRERED("firered_edit_v1p1","FireRed Edit 1.1"),
    STEP("step1x_v1p2","Step1X 1.2"),
    HUNYUAN("hunyuan3_distil","混元 3 Distil");
    companion object { fun fromWireId(id:String)=entries.firstOrNull{it.wireId==id} }
}
data class AesLook(val styleId:String,val strength:Float=1f,val localStrength:Float=1f) {
    val active get()=strength>0f
    val style get()=AesStyle.fromWireId(styleId)
}

internal class BaseColorUnavailable(val reason:Reason,message:String):IllegalStateException(message) {
    enum class Reason { STATIC_REFERENCE, STATIC_MISSING, STATIC_DIGEST, SOURCE_MISMATCH, MODEL, STYLE, UNSUPPORTED }
}

internal object StaticColorAssets {
    private const val MAX_BYTES=5*1024*1024
    private val hex=Regex("[0-9a-f]{64}")
    internal fun digestValid(x:String)=hex.matches(x)
    internal fun decode(ref:StaticColorBase, bytes:ByteArray):CubeLut {
        if(!digestValid(ref.digest)||FinishJson.sha256(bytes)!=ref.digest)throw BaseColorUnavailable(
            BaseColorUnavailable.Reason.STATIC_DIGEST,"历史底色校验失败，已保留配方和票据。请重新选择原色表。")
        val grid=CubeLut.parse(bytes.decodeToString(),allowAuthorDomain=ref.migratedDomain)
        if(grid==null||(ref.migratedDomain&&(grid.size!=33||grid.domainMax!=1.0001f)))throw BaseColorUnavailable(
            BaseColorUnavailable.Reason.STATIC_REFERENCE,"历史底色色表格式不可用，已保留配方。请选择原色表或明确替换底色。")
        return grid
    }
    /** An imported recipe cannot use this reference to read outside the app's colour library. */
    internal fun read(assets:File, ref:StaticColorBase):CubeLut {
        if(ref.retainedRecord!=null||!digestValid(ref.digest))throw BaseColorUnavailable(
            BaseColorUnavailable.Reason.STATIC_REFERENCE,"历史底色记录无法无损读取。已保留原配方；请明确重选底色。")
        val allowed=assets.canonicalFile
        val original=runCatching{File(ref.path).canonicalFile}.getOrNull()
            ?.takeIf{it.toPath().startsWith(allowed.toPath())&&it.extension.equals("cube",true)}
        val restored=File(File(allowed,"static-bases"),ref.digest+".cube").canonicalFile
            .takeIf{it.toPath().startsWith(allowed.toPath())}
        // A restored same-digest file is authoritative, but an existing damaged file is never trusted.
        val selected=restored?.takeIf{it.isFile}?:original
        if(selected==null||!selected.isFile||selected.length() !in 1..MAX_BYTES.toLong())throw BaseColorUnavailable(
            BaseColorUnavailable.Reason.STATIC_MISSING,"历史底色色表缺失。已保留配方和票据；请重新选择原色表。")
        return decode(ref,selected.inputStream().use(::bounded))
    }
    private fun bounded(input:InputStream):ByteArray {
        val out=java.io.ByteArrayOutputStream()
        val b=ByteArray(32768)
        while(true) {
            val n=input.read(b)
            if(n<0)break
            if(out.size()+n>MAX_BYTES)throw BaseColorUnavailable(BaseColorUnavailable.Reason.STATIC_REFERENCE,"色表超过容量限制。")
            out.write(b,0,n)
        }
        return out.toByteArray()
    }
    internal fun restore(assets:File,ref:StaticColorBase,input:InputStream) {
        if(ref.retainedRecord!=null)throw BaseColorUnavailable(BaseColorUnavailable.Reason.STATIC_REFERENCE,"缺少原始摘要，不能自动认定同一色表。")
        val bytes=bounded(input);decode(ref,bytes)
        val home=assets.canonicalFile
        val dir=File(home,"static-bases").canonicalFile
        require(dir.toPath().startsWith(home.toPath())&&(dir.isDirectory||dir.mkdirs()))
        val dest=File(dir,ref.digest+".cube")
        val tmp=File.createTempFile("checked-",".cube",dir)
        try{tmp.outputStream().use{it.write(bytes);it.fd.sync()};android.system.Os.rename(tmp.path,dest.path)}
        finally{tmp.delete()}
    }
}

/** No persisted or queued parameter volumes are ever made portable across originals. */
internal class AesRetryWholeImage(val realLateCadence:Boolean=false):
    RuntimeException("Guarded Aes GPU withdrew; retry original before MediaStore") {
    /** A close failure invalidates the owner. A numerical retry never grants a
     * second use after EGL loss, a cancellation or an unclean encoder shutdown. */
    internal fun requireCleanRetry215(){
        val failures=suppressed
        failures.firstOrNull{it is Error || it is java.util.concurrent.CancellationException || it is InterruptedException}?.let{throw it}
        failures.firstOrNull()?.let{throw it}
    }
}
/** A product decision scoped to one source export. This identity may join only its own tasks. */
internal class AesColorRoute(val gpu:Boolean=false,val ready:Boolean=false,val quantMilliCode:Int=0,val join:Boolean=true,
                            val raw12Product:Boolean=false,val bitmapExport:Boolean=false,
                            val jpegStream15:Boolean=false) {
    internal var guard147:RawAes147?=null
}

internal class PortraitTicketField(val uri:String,val layer:PortraitLayer,val modelGeneration:Long,
                                   val session:PortraitHost.Session):AutoCloseable {
    // Set before publication on this one preparation. Never part of the prediction memo.
    internal var capture140:CaptureSourceJournal11.Seed135?=null
    override fun close()=session.close()
}

internal object BaseColorRuntime {
    class Prepared(val cube:CubeLut?,val prediction:AesCoefficients?,val checkpoint:()->Unit):AutoCloseable {
        internal var exportRoute=AesColorRoute()
        internal var guide147:RawAes147?=null
        internal var preview25:AesPreview25.Measure?=null
        internal var skin44:SkinGrade44?=null
        internal var prefix45:SkinPrefix45?=null
        internal var posed25:((Bitmap)->Unit)?=null
        private var hardware:AesBandGpu.TicketSession?=null
        private var hardwareCube:CubeLut?=null
        internal var portraitField:PortraitTicketField?=null
        internal var hot149:RawSpool145.Hot149?=null
        internal var public158:RawSpool145.Public158?=null
        private var gpuCommitted=false
        private var ticketCpuOnly=false
        internal val permitsRawTail215:Boolean get() = !ticketCpuOnly
        // Experimental JPEG stage only. TicketSession.close waits for its EGL owner to
        // relinquish the graph lease. Keep the portrait field and CPU retry state alive.
        internal fun releaseStagedHardware16() {
            val session=hardware?:return
            session.close()
            hardware=null
            hardwareCube=null
        }
        internal fun useCpuOnly(){try{hardware?.close()}finally{hardware=null;ticketCpuOnly=true}}
        internal fun keepTailIfDenied(trace:ExportPerf.Trace?) {
            if(gpuCommitted&&!ticketCpuOnly&&exportRoute.ready){
                trace?.count("aesReadyRetryToPreservePostLease",1)
                throw AesRetryWholeImage()
            }
        }
        override fun close(){try{hardware?.close()}finally{hardware=null;hot149=null;public158=null;portraitField?.close();portraitField=null}}
        fun auditionGuide(src:Bitmap,top:Int,guide:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace)=
            hardware?.auditGuide(src,top,guide,a,trace,checkpoint)
        fun auditionPackedGuide(src:IntArray,w:Int,n:Int,top:Int,guide:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace)=
            hardware?.auditGuidePacked(src,w,n,top,guide,a,trace,checkpoint)
        /** Exact packed-source experiment. A denied initial band returns control to ordinary
         * Bitmap+CPU; after any GPU commit, the existing whole-image retry contract is unchanged. */
        fun applyPacked18(color:ColorLayer,src:Raw12PrefixBand18,y:Int,w:Int,h:Int,postCube:CubeLut):Bitmap? {
            if(cube!=null||color.staticBase?.active==true||!exportRoute.gpu||!exportRoute.ready||
                exportRoute.quantMilliCode<=0||ticketCpuOnly||w!=src.width)return null
            val aes=color.aes?.takeIf{it.active}?:return null
            val coefficients=prediction?:return null
            val trace=ExportPerf.current()
            check(hardware==null||hardwareCube===postCube)
            val gpu=hardware?:AesBandGpu.TicketSession(coefficients,exportRoute,
                trace?.aes11OwnerOverride?:com.nikonlink.app.BuildConfig.NLINK_11_GPU_OWNER,postCube).also{
                hardware=it;hardwareCube=postCube
            }
            val out=gpu.renderPacked18(src,aes,0,y,w,h,checkpoint,trace?.aesInjectGpuFailure==true)
            if(out!=null){gpuCommitted=true;return out}
            if(gpuCommitted)throw AesRetryWholeImage(gpu.exitedOnRealCadence)
            trace?.count("aesTicketCpuBeforeGpuCommit",1)
            useCpuOnly()
            return null
        }
        /** The social/legacy renderer hands us one full bitmap. Keep global coordinates
         * for the spatial grid. Only point transforms run here, before any neighbourhood pass. */
        private fun renderStrips(src:Bitmap,look:AesLook,coeff:AesCoefficients,gpu:AesBandGpu.TicketSession,
                                 x:Int,y:Int,w:Int,h:Int,lut:CubeLut?,t:ExportPerf.Trace?):Bitmap? {
            val rows=ExportBandPlan.rows(src.width)
            val buffer=IntArray(rows*src.width)
            var out:Bitmap?=null
            var complete=false
            try {
                for(top in 0 until src.height step rows){
                    checkpoint()
                    val n=minOf(rows,src.height-top)
                    val band=Bitmap.createBitmap(src,0,top,src.width,n)
                    var rendered:Bitmap?=null
                    try{
                        if(!ticketCpuOnly) rendered=gpu.render(band,look,x,y+top,w,h,checkpoint,t?.aesInjectGpuFailure==true)
                        if(rendered==null){
                            if(top==0)return null
                            // An exact prefix is already committed to our private destination.
                            // Repair only the remaining strips on withdrawal, keeping the same coefficients.
                            if(!ticketCpuOnly)useCpuOnly()
                            val adjusted=AesRender.apply(band,coeff,look,x,y+top,w,h,checkpoint)
                            rendered=if(lut==null)adjusted else try{lut.apply(adjusted)}finally{
                                if(adjusted!==band&&!adjusted.isRecycled)adjusted.recycle()
                            }
                            t?.count("aesCpuPixels",n.toLong()*src.width)
                            t?.count("aesSplitCpuTail",1)
                        }
                        val target=out?:Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888).also{it.setHasAlpha(src.hasAlpha());out=it}
                        requireNotNull(rendered).getPixels(buffer,0,src.width,0,0,src.width,n)
                        target.setPixels(buffer,0,src.width,0,top,src.width,n)
                        t?.count("aesSplitStrips",1)
                    }finally{
                        rendered?.takeIf{it!==band&&it!==src&&!it.isRecycled}?.recycle()
                        if(band!==src&&!band.isRecycled)band.recycle()
                    }
                }
                complete=true
                return out
            }finally{if(!complete)out?.recycle()}
        }
        fun apply(color:ColorLayer,bmp:Bitmap,x:Int,y:Int,width:Int,height:Int,postCube:CubeLut?=null):Bitmap {
            val result=if(cube==null)bmp else cube.blend(bmp,requireNotNull(color.staticBase).amount)
            val aes=color.aes?.takeIf{it.active}?:return result
            val coefficients=requireNotNull(prediction)
            var out:Bitmap?=null
            val trial147=guide147
            val start147=if(trial147!=null)System.nanoTime()else 0L
            try{
                val trace=ExportPerf.current()
                posed25?.invoke(result)
                if(guide147!=null && trace==null && !ticketCpuOnly && postCube==null && cube==null){
                    guide147?.apply(result,coefficients,aes,x,y,width,height,checkpoint)?.let{
                        out=it;return it
                    }
                }
                if(exportRoute.gpu&&!ticketCpuOnly){
                    val mark25=if(preview25!=null)System.nanoTime() else 0L
                    check(hardware==null||hardwareCube===postCube) { "one GLES prefix contract per ticket" }
                    val gpu=hardware?:AesBandGpu.TicketSession(coefficients,exportRoute,
                        trace?.aes11OwnerOverride?:com.nikonlink.app.BuildConfig.NLINK_11_GPU_OWNER,postCube).also{
                        hardware=it;hardwareCube=postCube
                    }
                    val rendered=if (exportRoute.bitmapExport && result.height>ExportBandPlan.rows(result.width)) {
                        renderStrips(result,aes,coefficients,gpu,x,y,width,height,postCube,trace)
                    } else gpu.render(result,aes,x,y,width,height,checkpoint,trace?.aesInjectGpuFailure==true)
                    preview25?.let {
                        it.gpuNs+=System.nanoTime()-mark25
                        if(rendered!=null)it.gpuCells+=result.width.toLong()*result.height
                    }
                    rendered?.let{
                        if(exportRoute.ready)gpuCommitted=true
                        out=it;return it
                    }
                    if(exportRoute.ready){
                        if(gpuCommitted)throw AesRetryWholeImage(gpu.exitedOnRealCadence)
                        trace?.count("aesTicketCpuBeforeGpuCommit",1)
                        useCpuOnly()
                    }
                }
                trace?.count("aesCpuBands",1)
                trace?.count("aesCpuPixels",result.width.toLong()*result.height)
                trace?.count("aes"+(trace?.aesGpuPass?:"Standalone")+"CpuPixels",result.width.toLong()*result.height)
                val cpuStart25=if(preview25!=null)System.nanoTime() else 0L
                val aesCpu=ExportPerf.wallAndOwnerCpu(trace,"aesCpuBand"){
                    AesRender.apply(result,coefficients,aes,x,y,width,height,checkpoint)
                }
                preview25?.let {
                    it.cpuNs+=System.nanoTime()-cpuStart25
                    it.cpuCells+=result.width.toLong()*result.height
                }
                if(postCube==null){out=aesCpu;return aesCpu}
                try {
                    return ExportPerf.wallAndOwnerCpu(trace,"raw12PrefixPhotographyFallbackCpu"){
                        postCube.apply(aesCpu)
                    }.also{out=it}
                } finally {if(aesCpu!==result&&!aesCpu.isRecycled)aesCpu.recycle()}
            }
            finally{
                if(trial147!=null)trial147.aesNs+=System.nanoTime()-start147
                if(result!==bmp&&out!==result&&!result.isRecycled)result.recycle()
            }
        }
    }
    private val slot=ThreadLocal<Prepared>()
    fun needs(color:ColorLayer)=color.staticBase?.active==true||color.aes?.active==true||color.skinGuard?.active==true
    fun current(color:ColorLayer):Prepared?=if(!needs(color))null else slot.get()?:throw BaseColorUnavailable(
        BaseColorUnavailable.Reason.UNSUPPORTED,"此渲染路径不能验证智能底色；未生成缺少效果的副本。")
    fun <T> use(prepared:Prepared?,task:()->T):T {
        if(prepared==null)return task()
        val previous=slot.get();slot.set(prepared)
        try{return task()}finally{
            try{prepared.close()}finally{if(previous==null)slot.remove()else slot.set(previous)}
        }
    }
}

