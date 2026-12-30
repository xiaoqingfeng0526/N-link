package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import androidx.annotation.Keep
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.Closeable
import java.io.File
import kotlin.math.*

/** Experimental streaming SDR band accelerator. Recipe validation/fallback are left with the CPU path.
 * Only opaque JPEG bands enter this backend: Android Bitmap is RGBA_8888 on the native side. */
@Keep
internal object ExportColorGpu {
    private const val BASE=32
    private const val HEADER=64
    private const val CURVES=3*256
    private const val MIXER=3*361
    private const val MASK=24
    private const val MAX_FLOATS=4_000_000

    private external fun nativeOpen(context:Long,base:FloatArray?,post:FloatArray?):Long
    private external fun nativeBase(token:Long,src:Bitmap,dst:Bitmap):Boolean
    private external fun nativeBaseArgb(token:Long,src:Bitmap,out:IntArray):Boolean
    private external fun nativePost(token:Long,src:Bitmap,reference:Bitmap?,y:Int,out:IntArray):Boolean
    private external fun nativePostRegion(token:Long,src:Bitmap,x:Int,y:Int,out:IntArray):Boolean
    private external fun nativeClose(token:Long):LongArray

    internal data class Prepared(val base:FloatArray?,val post:FloatArray?,val reference:Boolean,val optical:Boolean)
    internal fun baseConfig(color:ColorLayer,previewCube:CubeLut?=null):FloatArray? {
        val v=color.adjust.basic
        if(v.shadows!=0f||v.highlights!=0f)return null // guide is bound to the CPU source window
        var legacy=color.adjust.copy(contrast=color.adjust.contrast.takeIf{v.contrast==0f}?:0f,
            saturation=color.adjust.saturation.takeIf{v.saturation==0f}?:0f)
        var look=0
        var size=0
        val data=when(color.source) {
            ColorSource.NONE -> FloatArray(0)
            ColorSource.BUILTIN -> {
                if(color.filter!=BuiltinFilter.NONE&&color.filterIntensity>0f)look=3
                FloatArray(0)
            }
            ColorSource.CUBE -> {
                val lut=previewCube?:ColorPipeline.readCube(color)
                if(lut.domainMax!=1f)return null // Non-standard author domain uses the exact CPU lookup.
                size=lut.size;look=1;lut.gpuEntries()
            }
            ColorSource.NP3 -> {
                val f=requireNotNull(color.np3)
                val c=Np3Curve.parseCurve(File(f.path),f.sha256)
                if(c==null)FloatArray(0) else {
                    legacy=legacy.copy(brightness=0f,contrast=0f)
                    look=2;c.mapping.gpuEntries()
                }
            }
        }
        if(look==0&&legacy.isLegacyNeutral&&v.isNeutral)return null
        if(data.size+BASE>MAX_FLOATS||data.any{!it.isFinite()})return null
        val wb=BasicTone.gains(v).scale(2.0.pow(v.exposure.coerceIn(-5f,5f).toDouble()))
        return FloatArray(BASE+data.size).also {
            it[0]=look.toFloat();it[1]=size.toFloat();it[2]=color.filter.ordinal.toFloat()
            it[3]=color.filterIntensity.coerceIn(0f,1f)
            it[4]=legacy.brightness.coerceIn(-1f,1f);it[5]=legacy.contrast.coerceIn(-1f,1f)
            it[6]=legacy.saturation.coerceIn(-1f,1f);it[7]=if(v.isNeutral)0f else 1f
            it[8]=wb.r.toFloat();it[9]=wb.g.toFloat();it[10]=wb.b.toFloat()
            it[11]=(v.blacks.coerceIn(-100f,100f)/85.0).toFloat()
            it[12]=(v.whites.coerceIn(-100f,100f)/85.0).toFloat()
            it[13]=(1+v.contrast.coerceIn(-100f,100f)/125.0).toFloat()
            it[14]=(1+v.saturation.coerceIn(-100f,100f)/100.0).toFloat()
            it[15]=(v.vibrance.coerceIn(-100f,100f)/100.0).toFloat()
            data.copyInto(it,BASE)
        }
    }
    /** Resident preview updates just the small header once the immutable look has been uploaded. */
    internal fun liveBaseHeader(color:ColorLayer,look:FloatArray?):FloatArray {
        val b=color.adjust.basic
        val p=FloatArray(BASE)
        if(look!=null)look.copyInto(p,0,0,4)
        val legacy=color.adjust
        p[4]=if(p[0]==2f)0f else legacy.brightness.coerceIn(-1f,1f)
        p[5]=if(p[0]==2f||b.contrast!=0f)0f else legacy.contrast.coerceIn(-1f,1f)
        p[6]=if(b.saturation!=0f)0f else legacy.saturation.coerceIn(-1f,1f)
        p[7]=if(b.isNeutral)0f else 1f
        val wb=BasicTone.gains(b).scale(2.0.pow(b.exposure.coerceIn(-5f,5f).toDouble()))
        p[8]=wb.r.toFloat();p[9]=wb.g.toFloat();p[10]=wb.b.toFloat()
        p[11]=(b.blacks.coerceIn(-100f,100f)/85.0).toFloat()
        p[12]=(b.whites.coerceIn(-100f,100f)/85.0).toFloat()
        p[13]=(1+b.contrast.coerceIn(-100f,100f)/125.0).toFloat()
        p[14]=(1+b.saturation.coerceIn(-100f,100f)/100.0).toFloat()
        p[15]=(b.vibrance.coerceIn(-100f,100f)/100.0).toFloat()
        return p
    }
    internal fun livePost(c:DevelopColor,local:PhotoLocal,w:Int,h:Int)=postConfig(
        FinishRecipe(color=ColorLayer(develop=c),photoLocal=local),w,h,null).first
    private fun postConfig(r:FinishRecipe,w:Int,h:Int,glow:OpenEmulsionOptics.Field?):Pair<FloatArray?,Boolean> {
        val m=r.photoLocal.masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
        if(m.any{it.spatial||it.kind==LocalMaskKind.BRUSH||it.strokes.isNotEmpty()})return null to false
        val finish=if(r.color.finishing.optical&&glow==null)DevelopFinish() else r.color.finishing
        if(r.color.develop.neutral&&m.isEmpty()&&finish.neutral&&glow==null)return null to false
        val sizes=m.sumOf { it.raster?.let{row -> row.w*row.h}?:0 }
        val develop=LumenColor(r.color.develop).gpuRecipe()
        val f=SpatialDevelop.gpuFinishing(w,h,finish,r.photoCrop)
        val first=HEADER+CURVES+MIXER
        val offset=first+MASK*m.size
        val optical=glow?.gpuField()
        val opticalAt=offset+sizes+f.field.size
        if(opticalAt+(optical?.size?:0)>MAX_FLOATS)return null to false
        val table=FloatArray(opticalAt+(optical?.size?:0))
        if(optical!=null){table[16]=opticalAt.toFloat();optical.copyInto(table,opticalAt)}
        table[0]=develop.flags.toFloat();table[1]=m.size.toFloat();table[2]=w.toFloat();table[3]=h.toFloat()
        table[15]=(offset+sizes).toFloat()
        f.params.copyInto(table,4);develop.grade.copyInto(table,20)
        develop.curve.copyInto(table,HEADER);develop.mixer.copyInto(table,HEADER+CURVES)
        var at=offset
        for((i,x) in m.withIndex()){
            val k=first+i*MASK;val raster=x.raster;val decoded=LocalDevelop.rasterPixels(x)
            table[k]=if(raster!=null&&decoded!=null)4f else when(x.kind) {
                LocalMaskKind.LINEAR->1f;LocalMaskKind.RADIAL->2f;LocalMaskKind.LUMINANCE->3f;else->0f
            }
            table[k+1]=x.start.x;table[k+2]=x.start.y;table[k+3]=x.end.x;table[k+4]=x.end.y
            table[k+5]=x.feather;table[k+6]=x.opacity;table[k+7]=if(x.invert)1f else 0f
            table[k+8]=x.low;table[k+9]=x.high;table[k+10]=x.falloff
            if(decoded!=null&&raster!=null){
                table[k+11]=raster.w.toFloat(); table[k+12]=raster.h.toFloat();table[k+13]=at.toFloat()
                for(v in decoded)table[at++]=(v.toInt() and 255).toFloat()
            }
            val gain=BasicTone.gains(BasicAdjust(temperature=x.temperature,tint=x.tint)).scale(2.0.pow(x.exposure.toDouble()))
            table[k+14]=gain.r.toFloat();table[k+15]=gain.g.toFloat();table[k+16]=gain.b.toFloat()
            table[k+17]=x.shadows;table[k+18]=x.highlights;table[k+19]=x.blacks;table[k+20]=x.whites
            table[k+21]=x.contrast;table[k+22]=x.saturation;table[k+23]=x.hue
        }
        f.field.copyInto(table,at)
        return table to (glow?.needsReference==true||m.any{it.kind==LocalMaskKind.LUMINANCE})
    }
    fun prepare(recipe:FinishRecipe,w:Int,h:Int,glow:OpenEmulsionOptics.Field?=null,includeBase:Boolean=true,
        sameTicketCube:CubeLut?=null):Prepared {
        val (p,ref)=postConfig(recipe,w,h,glow)
        return Prepared(if(includeBase)baseConfig(recipe.color,sameTicketCube)else null,p,ref,glow!=null&&p!=null)
    }
    fun open(context:Long,p:Prepared):Session? {
        if(context==0L||(p.base==null&&p.post==null))return null
        val v=try { nativeOpen(context,p.base,p.post) } catch(_:UnsatisfiedLinkError){0L}
        return if(v==0L)null else Session(v,p.base!=null,p.post!=null,p.reference,p.optical)
    }
    class Session(private var token:Long,val hasBase:Boolean,val hasPost:Boolean,val reference:Boolean,val optical:Boolean):Closeable {
        internal val graphHandle get()=if(postEnabled)token else 0L
        internal val baseGraphHandle get()=if(baseEnabled)token else 0L
        private var baseEnabled=hasBase
        private var postEnabled=hasPost
        fun base(src:Bitmap):Bitmap? {
            if(!baseEnabled)return null
            val dst=Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888)
            if(nativeBase(token,src,dst))return dst
            dst.recycle();baseEnabled=false
            return null
        }
        fun baseArgb(src:Bitmap,out:IntArray):Boolean {
            if(!baseEnabled)return false
            if(nativeBaseArgb(token,src,out))return true
            baseEnabled=false
            return false
        }
        fun post(src:Bitmap,ref:Bitmap?,y:Int,out:IntArray):Boolean {
            if(!postEnabled)return false
            if(nativePost(token,src,ref,y,out))return true
            postEnabled=false;return false
        }
        internal fun postRegion(src:Bitmap,x:Int,y:Int,out:IntArray):Boolean {
            if(!postEnabled||reference||optical)return false
            if(nativePostRegion(token,src,x,y,out))return true
            postEnabled=false
            return false
        }
        fun stop():LongArray {
            val t=token;if(t==0L)return LongArray(12)
            token=0L
            return nativeClose(t)
        }
        override fun close(){stop()}
    }
}