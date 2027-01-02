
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

// Read-only wire IDs for schema 1. Keep old jobs editable without silently changing their pixels.
internal enum class AesStyle(val wireId:String) {
    FLUX("flux2_dev"), FIRERED("firered_edit_v1p1"), STEP("step1x_v1p2"), HUNYUAN("hunyuan3_distil");
    companion object { fun fromWireId(id:String)=entries.firstOrNull{it.wireId==id} }
}
data class AesLook(val styleId:String,val strength:Float=1f,val localStrength:Float=1f) {
    val active get()=strength>0f
    internal fun requireSupported() {
        if(!isFormer)throw BaseColorUnavailable(BaseColorUnavailable.Reason.STYLE,RETIRED)
        require(strength in 0f..1f && localStrength==1f){"智能调色参数无效"}
    }
    internal val style get()=AesStyle.fromWireId(styleId) // historical schema only
    val isFormer get()=styleId==LUT_FORMER
    companion object {
        const val RETIRED="此配方使用的旧调色模型已移除。请应用 LUTFormer 或关闭智能底色，再重新出片。"
        const val LUT_FORMER="lutformer_fivek_expert_c_v1"
        fun former(strength:Float=1f)=AesLook(LUT_FORMER,strength)
    }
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
        internal var former:CubeLut?=null
        internal var formerGpu:FormerGpu279?=null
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
        internal fun useCpuOnly(){try{releaseFormer();hardware?.close()}finally{hardware=null;ticketCpuOnly=true}}
        internal fun keepTailIfDenied(trace:ExportPerf.Trace?) {
            if(gpuCommitted&&!ticketCpuOnly&&exportRoute.ready){
                trace?.count("aesReadyRetryToPreservePostLease",1)
                throw AesRetryWholeImage()
            }
        }
        internal fun releaseFormer(){val g=formerGpu;formerGpu=null;g?.close()}
        override fun close(){try{try{releaseFormer()}finally{hardware?.close()}}finally{hardware=null;hot149=null;public158=null;portraitField?.close();portraitField=null}}
        fun auditionGuide(src:Bitmap,top:Int,guide:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace)=
            hardware?.auditGuide(src,top,guide,a,trace,checkpoint)
        fun auditionPackedGuide(src:IntArray,w:Int,n:Int,top:Int,guide:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace)=
            hardware?.auditGuidePacked(src,w,n,top,guide,a,trace,checkpoint)
        fun apply(color:ColorLayer,bmp:Bitmap,x:Int,y:Int,width:Int,height:Int,postCube:CubeLut?=null):Bitmap {
            val look=color.aes?.takeIf{it.active}
                ?:return if(cube==null)bmp else cube.blend(bmp,requireNotNull(color.staticBase).amount)
            look.requireSupported()
            check(cube==null && prediction==null)
            checkpoint()
            val adjusted=formerGpu?.blend(bmp,checkpoint)?:requireNotNull(former).blend(bmp,look.strength)
            var returned=false
            try {
                checkpoint()
                val result=postCube?.apply(adjusted)?:adjusted
                returned=result===adjusted
                return result
            } finally {
                if(!returned&&adjusted!==bmp&&!adjusted.isRecycled)adjusted.recycle()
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

