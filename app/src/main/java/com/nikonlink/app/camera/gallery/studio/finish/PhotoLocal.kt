package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

/** EXIF-upright, optically rectified full-frame coordinates, before crop or layout. */
data class LocalPoint(val x: Float, val y: Float) {
    init { require(x in 0f..1f && y in 0f..1f) }
}
enum class LocalMaskKind { BRUSH, LINEAR, RADIAL, LUMINANCE, COLOR, SUBJECT, BACKGROUND, PERSON, SKY, OBJECT;
    internal val requiresRaster get()=this==COLOR||this==SUBJECT||this==BACKGROUND||this==PERSON||this==SKY||this==OBJECT
}
data class LocalRaster(val w:Int,val h:Int,val packed:String) {
    init { require(w in 1..960 && h in 1..960 && packed.length in 1..400_000) }
    fun decode(): ByteArray {
        val z=java.util.Base64.getDecoder().decode(packed)
        return java.util.zip.InflaterInputStream(z.inputStream()).use { input ->
            val out=ByteArray(w*h)
            var n=0
            while(n<out.size) {
                val v=input.read(out,n,out.size-n)
                require(v>0){"颜色范围蒙版大小无效"}; n+=v
            }
            require(input.read()==-1){"颜色范围蒙版数据超长"}
            out
        }
    }
    companion object {
        // Lumen RAW selection.automatic(background): invert the refined subject, never the empty result.
        internal fun background(subject:LocalRaster?):LocalRaster? = subject?.let { ref ->
            val x=ref.decode()
            if(x.none{(it.toInt() and 255)>0}||x.all{(it.toInt() and 255)==255})return null
            for(i in x.indices)x[i]=(255-(x[i].toInt() and 255)).toByte()
            of(ref.w,ref.h,x)
        }
        fun of(w:Int,h:Int,v:ByteArray):LocalRaster {
            require(v.size==w*h)
            val b=java.io.ByteArrayOutputStream()
            java.util.zip.DeflaterOutputStream(b).use { it.write(v) }
            return LocalRaster(w,h,java.util.Base64.getEncoder().encodeToString(b.toByteArray()))
        }
    }
}
data class LocalStroke(val points: List<LocalPoint>, val radius: Float=.04f, val erase: Boolean=false) {
    init { require(points.size in 1..256 && radius in .003f.. .2f) }
}
data class LocalMask(
    val kind: LocalMaskKind,
    val start: LocalPoint = LocalPoint(.25f,.25f),
    val end: LocalPoint = LocalPoint(.75f,.75f),
    val strokes: List<LocalStroke> = emptyList(),
    val exposure: Float=0f,
    val feather: Float=50f,
    val opacity: Float=100f,
    val invert: Boolean=false,
    val low: Float=50f,
    val high: Float=100f,
    val falloff: Float=20f,
    val raster:LocalRaster?=null,
    val tolerance: Float=22f,
    val enabled:Boolean=true,
    val shadows:Float=0f,val highlights:Float=0f,val temperature:Float=0f,val saturation:Float=0f,
    val clarity:Float=0f,val sharpness:Float=0f,
    val modelTag:String?=null,
    val contrast:Float=0f,val whites:Float=0f,val blacks:Float=0f,val tint:Float=0f,
    val hue:Float=0f,val texture:Float=0f,val dehaze:Float=0f,val denoise:Float=0f,
) {
    init {
        require(modelTag==null||modelTag.matches(Regex("[a-zA-Z0-9.-]{1,90}")))
        require(listOf(contrast,whites,blacks,tint,hue,texture,dehaze).all{it.isFinite()&&it in -100f..100f})
        require(denoise.isFinite()&&denoise in 0f..100f)
        require(strokes.size<=64 && exposure in -5f..5f && listOf(shadows,highlights,temperature,saturation,clarity).all { it in -100f..100f } && sharpness in 0f..100f && feather in 0f..100f && opacity in 0f..100f &&
            low in 0f..100f && high in low..100f && falloff in 0f..100f && tolerance in 1f..70f)
    }
    val affectsPixels get()=enabled&&opacity>0f&&listOf(exposure,shadows,highlights,temperature,saturation,clarity,
        sharpness,contrast,whites,blacks,tint,hue,texture,dehaze,denoise).any{it!=0f}
    internal val spatial get()=clarity!=0f||sharpness!=0f||texture!=0f||dehaze!=0f||denoise!=0f
    internal fun detail()=DevelopDetail(dehaze=dehaze,clarity=clarity,texture=texture,sharpness=sharpness,denoise=denoise)
}
/** Transfer only the typed request and controls. A selection raster, brush or point never crosses photos. */
data class AutoMaskCommand(val parameters:LocalMask) {
    init {
        require(supports(parameters.kind)&&parameters.raster==null&&parameters.strokes.isEmpty())
        val blank=LocalMask(parameters.kind)
        require(parameters.start==blank.start&&parameters.end==blank.end)
    }
    companion object {
        internal fun supports(kind:LocalMaskKind)=kind in setOf(LocalMaskKind.SUBJECT,LocalMaskKind.BACKGROUND,
            LocalMaskKind.PERSON,LocalMaskKind.SKY)
        internal fun from(photo:LocalMask):AutoMaskCommand {
            val blank=LocalMask(photo.kind)
            return AutoMaskCommand(photo.copy(raster=null,strokes=emptyList(),start=blank.start,end=blank.end))
        }
    }
}
enum class LocalRepairKind { HEAL, CLONE }
data class LocalRepair(val kind: LocalRepairKind, val stroke: LocalStroke, val source: LocalPoint?=null,
    val feather: Float=50f, val opacity: Float=100f) {
    init {
        require(kind!=LocalRepairKind.CLONE || source!=null)
        require(!stroke.erase && feather in 0f..100f && opacity in 0f..100f)
    }
}
data class PhotoLocal(
    val optics: OpticsChoice=OpticsChoice(),
    val masks: List<LocalMask> = emptyList(),
    val repairs: List<LocalRepair> = emptyList(),
) {
    init { require(masks.size<=12&&repairs.size<=32) }
    val neutral get()=optics.neutral&&masks.isEmpty()&&repairs.isEmpty()
    val painted get()=masks.isNotEmpty()||repairs.isNotEmpty()
}

internal object LocalCoverage {
    private fun unit(n:Float)=n.coerceIn(0f,1f)
    private fun smooth(n:Float)=unit(n).let { it*it*(3-2*it) }
    fun shape(m:LocalMask,x:Float,y:Float,lum:Float):Float {
        val a=when(m.kind) {
            LocalMaskKind.LINEAR -> {
                val dx=m.end.x-m.start.x; val dy=m.end.y-m.start.y
                smooth(((x-m.start.x)*dx+(y-m.start.y)*dy)/max(dx*dx+dy*dy,1e-6f))
            }
            LocalMaskKind.RADIAL -> {
                val dx=(x-(m.start.x+m.end.x)*.5f)/max(abs(m.end.x-m.start.x)*.5f,.001f)
                val dy=(y-(m.start.y+m.end.y)*.5f)/max(abs(m.end.y-m.start.y)*.5f,.001f)
                unit((1-sqrt(dx*dx+dy*dy))/max(m.feather*.01f,.01f))
            }
            LocalMaskKind.LUMINANCE -> {
                val f=max(.0001f,m.falloff*.01f)
                smooth((lum-m.low*.01f+f)/f)*smooth((m.high*.01f+f-lum)/f)
            }
            LocalMaskKind.BRUSH,LocalMaskKind.COLOR,LocalMaskKind.SUBJECT,LocalMaskKind.BACKGROUND,LocalMaskKind.PERSON,LocalMaskKind.SKY,LocalMaskKind.OBJECT -> 0f
        }
        return finish(m,a)
    }
    private fun finish(m:LocalMask,a:Float)=(if(m.invert) 1-a else a)*m.opacity*.01f

    /** Same Float intermediates as shape(): no approximation, mask quantization, or large alpha cache. */
    internal class GeometryAxes(private val mask:LocalMask,private val w:Int,private val h:Int){
        private val line=mask.kind==LocalMaskKind.LINEAR
        private val dx=mask.end.x-mask.start.x
        private val dy=mask.end.y-mask.start.y
        private val lineDenom=max(dx*dx+dy*dy,1e-6f)
        private val centerX=(mask.start.x+mask.end.x)*.5f
        private val centerY=(mask.start.y+mask.end.y)*.5f
        private val radiusX=max(abs(dx)*.5f,.001f)
        private val radiusY=max(abs(dy)*.5f,.001f)
        private val feather=max(mask.feather*.01f,.01f)
        private val col=FloatArray(w){ i ->
            val x=i.toFloat()/max(w-1,1)
            if(line)(x-mask.start.x)*dx else ((x-centerX)/radiusX).let{it*it}
        }
        fun rows(top:Int,n:Int,checkpoint:()->Unit):FloatArray {
            require(n>0&&top>=0&&top+n<=h)
            val a=FloatArray(w*n)
            val zero=finish(mask,0f)
            for(row in 0 until n){
                if(row%16==0)checkpoint()
                val p=row*w
                val y=(top+row).toFloat()/max(h-1,1)
                if(line){
                    val yy=(y-mask.start.y)*dy
                    for(i in 0 until w)a[p+i]=finish(mask,smooth((col[i]+yy)/lineDenom))
                }else{
                    val y0=(y-centerY)/radiusY
                    val yy=y0*y0
                    if(yy>=1f)java.util.Arrays.fill(a,p,p+w,zero)
                    else for(i in 0 until w)
                        a[p+i]=finish(mask,unit((1-sqrt(col[i]+yy))/feather))
                }
            }
            return a
        }
    }
    internal fun axes(m:LocalMask,w:Int,h:Int):GeometryAxes? =
        if(w in 1..12000&&h>0&&m.raster==null&&m.strokes.isEmpty()&&
           (m.kind==LocalMaskKind.LINEAR||m.kind==LocalMaskKind.RADIAL))GeometryAxes(m,w,h) else null

    /** Same ordered add/erase coverage and stamp spacing as Lumen engine.mask_alpha. */
    fun stamps(m:LocalMask,w:Int,h:Int,y0:Int,rows:Int,fast:Boolean=false):FloatArray {
        val a=FloatArray(w*rows)
        val f=max(m.feather*.01f,.01f)
        for(s in m.strokes) {
            val radius=max(1f,s.radius*min(w,h))
            val hard=(radius*(1-f)-.001f).coerceAtLeast(0f)
            val inner=hard*hard
            val outer=(radius+.001f)*(radius+.001f)
            fun stamp(cx:Float,cy:Float) {
                val x0=max(0,(cx-radius).toInt()); val x1=min(w,(cx+radius+2).toInt())
                val sy=max(y0,(cy-radius).toInt()); val ey=min(y0+rows,(cy+radius+2).toInt())
                for(y in sy until ey) for(x in x0 until x1) {
                    val i=(y-y0)*w+x
                    if(fast&&((!s.erase&&a[i]==1f)||(s.erase&&a[i]==0f)))continue
                    val dx=x-cx;val dy=y-cy
                    val q=dx*dx+dy*dy
                    if(fast&&q>outer)continue
                    val v=if(fast&&q<inner)1f else unit((1-sqrt(q)/radius)/f)
                    a[i]=if(s.erase)a[i]*(1-v) else max(a[i],v)
                }
            }
            var prev:LocalPoint?=null
            for(p in s.points) {
                val x=p.x*(w-1); val y=p.y*(h-1)
                val q=prev
                if(q==null) stamp(x,y) else {
                    val sx=q.x*(w-1); val sy=q.y*(h-1)
                    val count=max(1,(hypot(x-sx,y-sy)/max(1f,radius*.25f)).toInt())
                    for(i in 1..count)stamp(sx+(x-sx)*i/count,sy+(y-sy)*i/count)
                }
                prev=p
            }
        }
        for(i in a.indices)a[i]=finish(m,a[i])
        return a
    }

    /** Same original full-frame centers/radius and order. Only clip writes, never renormalize. */
    internal fun stampsWindow14(m:LocalMask,w:Int,h:Int,left:Int,y0:Int,columns:Int,rows:Int,fast:Boolean=false,checkpoint:()->Unit={}):FloatArray {
        require(w>0&&h>0&&left>=0&&y0>=0&&columns in 1..(w-left)&&rows in 1..(h-y0))
        require(columns.toLong()*rows<=Int.MAX_VALUE)
        val a=FloatArray(columns*rows)
        val f=max(m.feather*.01f,.01f)
        for(s in m.strokes) {
            val radius=max(1f,s.radius*min(w,h))
            val hard=(radius*(1-f)-.001f).coerceAtLeast(0f)
            val inner=hard*hard
            val outer=(radius+.001f)*(radius+.001f)
            fun stamp(cx:Float,cy:Float) {
                checkpoint()
                val x0=max(left,(cx-radius).toInt()); val x1=min(left+columns,(cx+radius+2).toInt())
                val sy=max(y0,(cy-radius).toInt()); val ey=min(y0+rows,(cy+radius+2).toInt())
                for(y in sy until ey) for(x in x0 until x1) {
                    val i=(y-y0)*columns+x-left
                    if(fast&&((!s.erase&&a[i]==1f)||(s.erase&&a[i]==0f)))continue
                    val dx=x-cx;val dy=y-cy
                    val q=dx*dx+dy*dy
                    if(fast&&q>outer)continue
                    val v=if(fast&&q<inner)1f else unit((1-sqrt(q)/radius)/f)
                    a[i]=if(s.erase)a[i]*(1-v) else max(a[i],v)
                }
            }
            var prev:LocalPoint?=null
            for(p in s.points) {
                val x=p.x*(w-1); val y=p.y*(h-1)
                val q=prev
                if(q==null) stamp(x,y) else {
                    val sx=q.x*(w-1); val sy=q.y*(h-1)
                    val count=max(1,(hypot(x-sx,y-sy)/max(1f,radius*.25f)).toInt())
                    for(i in 1..count)stamp(sx+(x-sx)*i/count,sy+(y-sy)*i/count)
                }
                prev=p
            }
        }
        for(i in a.indices)a[i]=finish(m,a[i])
        return a
    }
}

internal object LocalDevelop {
    private val linear=FloatArray(256){n-> (n/255.0).let { (if(it<=.04045)it/12.92 else ((it+.055)/1.055).pow(2.4)).toFloat() } }
    private val encoded=IntArray(32769){n-> (n/32768.0).let { ((if(it<=.0031308)it*12.92 else 1.055*it.pow(1/2.4)-.055)*255).roundToInt().coerceIn(0,255) } }
    private val native by lazy { runCatching { System.loadLibrary("nlinkspatial") }.isSuccess }
    private external fun colorComponent(argb:IntArray,w:Int,h:Int,x:Int,y:Int,tolerance:Float):ByteArray
    private external fun editPatch(argb:IntArray,w:Int,h:Int,points:FloatArray,radius:Float,feather:Float,
        strength:Float,source:IntArray?,sw:Int,sh:Int,dx:Float,dy:Float):Boolean

    /** Fixed-seed CIELAB distance and 8-connected fill, identical selection logic to LumenRAW. */
    fun colorRegion(reference:Bitmap,point:LocalPoint,tolerance:Float):LocalRaster {
        check(native){"颜色范围本地引擎不可用"}
        val scale=min(1f,960f/max(reference.width,reference.height))
        val w=max(1,(reference.width*scale).roundToInt());val h=max(1,(reference.height*scale).roundToInt())
        val sample=if(w==reference.width&&h==reference.height)reference else Bitmap.createScaledBitmap(reference,w,h,true)
        try {
            val p=IntArray(w*h).also{sample.getPixels(it,0,w,0,0,w,h)}
            return LocalRaster.of(w,h,colorComponent(p,w,h,(point.x*(w-1)).roundToInt(),(point.y*(h-1)).roundToInt(),tolerance))
        } finally {if(sample!==reference)sample.recycle()}
    }
    private fun rasterAt(r:LocalRaster,values:ByteArray,x:Int,y:Int,w:Int,h:Int):Float {
        val fx=((x+.5f)*r.w/w-.5f).coerceIn(0f,(r.w-1).toFloat())
        val fy=((y+.5f)*r.h/h-.5f).coerceIn(0f,(r.h-1).toFloat())
        val l=fx.toInt();val t=fy.toInt();val rr=min(l+1,r.w-1);val b=min(t+1,r.h-1)
        fun q(x:Int,y:Int)=values[y*r.w+x].toInt() and 255
        val a=q(l,t)+(q(rr,t)-q(l,t))*(fx-l)
        val c=q(l,b)+(q(rr,b)-q(l,b))*(fx-l)
        return (a+(c-a)*(fy-t))/255f
    }

    /** Repairs run sequentially before global color. A clone reads current pixels before its write. */
    fun repair(input:Bitmap,ops:List<LocalRepair>):Bitmap {
        if(ops.none { it.opacity>0f })return input
        check(native){"本地修复依赖未就绪"}
        val bitmap=input.copy(Bitmap.Config.ARGB_8888,true)
        val w=bitmap.width;val h=bitmap.height
        try {
            for(op in ops) {
                if(op.opacity==0f)continue
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val r=max(1f,op.stroke.radius*min(w,h))
                val margin=ceil(r*2+8).toInt()
                val points=op.stroke.points
                val l=max(0,floor(points.minOf{it.x}*(w-1)).toInt()-margin)
                val t=max(0,floor(points.minOf{it.y}*(h-1)).toInt()-margin)
                val right=min(w,ceil(points.maxOf{it.x}*(w-1)).toInt()+margin+1)
                val bottom=min(h,ceil(points.maxOf{it.y}*(h-1)).toInt()+margin+1)
                val pw=right-l; val ph=bottom-t
                require(pw.toLong()*ph<=2_500_000){"修复画笔跨度过大，请分段绘制"}
                val coords=FloatArray(points.size*2){ i -> points[i/2].let { if(i%2==0)it.x*(w-1)-l else it.y*(h-1)-t } }
                val pix=IntArray(pw*ph).also{bitmap.getPixels(it,0,pw,l,t,pw,ph)}
                var sample:IntArray?=null;var sw=0;var sh=0;var dx=0f;var dy=0f
                val origin=op.source
                if(origin!=null) {
                    val x=(origin.x-points[0].x)*(w-1); val y=(origin.y-points[0].y)*(h-1)
                    val sl=floor(l+x).toInt().coerceIn(0,w-1);val st=floor(t+y).toInt().coerceIn(0,h-1)
                    val sr=(ceil(right+x).toInt()+1).coerceIn(sl+1,w)
                    val sb=(ceil(bottom+y).toInt()+1).coerceIn(st+1,h)
                    sw=sr-sl;sh=sb-st;dx=l+x-sl;dy=t+y-st
                    sample=IntArray(sw*sh).also{bitmap.getPixels(it,0,sw,sl,st,sw,sh)}
                }
                check(editPatch(pix,pw,ph,coords,r,op.feather,op.opacity,sample,sw,sh,dx,dy)){"不能完成本地修复"}
                bitmap.setPixels(pix,0,pw,l,t,pw,ph)
            }
            return bitmap
        } catch(e:Throwable){bitmap.recycle();throw e}
    }

    /** On the already tone-mapped image Lumen uses an identity/base-free tone spec.
     * Blending is in display space; only neighborhood work crosses the bounded Android 8bpc bitmap. */
    private fun fromSrgb(v:Double)=if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4)
    private fun encode(v:Double)=if(v<=.0031308)v*12.92 else 1.055*v.pow(1/2.4)-.055
    private fun linearFromPixel(p:Int)=BasicTone.Rgb(linear[p ushr 16 and 255].toDouble(),
        linear[p ushr 8 and 255].toDouble(),linear[p and 255].toDouble())
    private fun display(p:Int)=BasicTone.Rgb((p ushr 16 and 255)/255.0,(p ushr 8 and 255)/255.0,(p and 255)/255.0)
    private fun toCode(p:BasicTone.Rgb)=((p.r.coerceIn(0.0,1.0)*255).roundToInt() shl 16) or
        ((p.g.coerceIn(0.0,1.0)*255).roundToInt() shl 8) or (p.b.coerceIn(0.0,1.0)*255).roundToInt()

    private class MaskTone(private val m:LocalMask) {
        private val gain=BasicTone.gains(BasicAdjust(temperature=m.temperature,tint=m.tint)).scale(2.0.pow(m.exposure.toDouble()))
        // LightCraft colorops local hue: an OkLCh angular offset, not an sRGB HSV shift.
        private val radians=m.hue/100.0*.5
        private val ch=cos(radians);private val sh=sin(radians)
        fun gpuArgs()=FloatArray(24).also {
            it[14]=gain.r.toFloat();it[15]=gain.g.toFloat();it[16]=gain.b.toFloat()
            it[17]=m.shadows;it[18]=m.highlights;it[19]=m.blacks;it[20]=m.whites
            it[21]=m.contrast;it[22]=m.saturation;it[23]=m.hue
        }
        fun apply(p:Int):BasicTone.Rgb {
            val c=linearFromPixel(p)
            var x=BasicTone.Rgb(c.r*gain.r,c.g*gain.g,c.b*gain.b)
            val y=x.luma().coerceAtLeast(1e-7)
            if(m.shadows!=0f||m.highlights!=0f){
                val v=y.coerceIn(0.0,1.0).pow(.45)
                x=x.scale(2.0.pow((m.shadows*(1-v).pow(2)+m.highlights*v.pow(3))/65))
            }
            // Lumen tone.py/BasicTone: separate white and black endpoints from high/low midrange.
            if(m.whites!=0f||m.blacks!=0f){
                val q=y.coerceIn(0.0,1.0).pow(.45)
                val low=(1-q).pow(3);val high=q.pow(3)
                x=x.scale(2.0.pow((low*low*m.blacks+high*high*m.whites)/85))
            }
            val adjustedY=x.luma().coerceAtLeast(1e-7)
            val clamped=x.scale(adjustedY.coerceAtMost(1.0)/adjustedY)
            if(m.contrast==0f)return BasicTone.gamut(clamped).map(::encode)
            val contrast=1+m.contrast/125.0
            fun signedTransfer(v:Double,tf:(Double)->Double)=sign(v)*tf(abs(v))
            return BasicTone.gamut(clamped.map { signedTransfer((signedTransfer(it,::encode)-.5)*contrast+.5,::fromSrgb) }).map(::encode)
        }
        fun saturation(p:BasicTone.Rgb):BasicTone.Rgb {
            if(m.saturation==0f&&m.hue==0f)return p
            val lab=p.map(::fromSrgb).lab()
            val k=1+m.saturation/100.0
            if(m.hue==0f)return BasicTone.gamut(BasicTone.Lab(lab.l,lab.a*k,lab.b*k).rgb()).map(::encode)
            return BasicTone.gamut(BasicTone.Lab(lab.l,(lab.a*ch-lab.b*sh)*k,(lab.a*sh+lab.b*ch)*k).rgb()).map(::encode)
        }
    }

    private external fun softenRaster(data:ByteArray,w:Int,h:Int,sigma:Float):ByteArray
    internal fun rasterPixels(m:LocalMask):ByteArray? = m.raster?.let { r ->
        val pixels=r.decode()
        val sigma=m.feather*.01f*min(r.w,r.h)*.008f
        if(sigma>.2f&&native)softenRaster(pixels,r.w,r.h,sigma)else pixels
    }
    private fun preparedAlpha(m:LocalMask,w:Int,h:Int,y0:Int,rows:Int,reference:Bitmap,
        raster:ByteArray?,referenceY0:Int=y0,fast:Boolean=false):FloatArray {
        val r=m.raster
        if(m.kind==LocalMaskKind.BRUSH)return LocalCoverage.stamps(m,w,h,y0,rows,fast)
        if(r!=null&&raster!=null) {
            val values=FloatArray(w*rows){i->rasterAt(r,raster,i%w,y0+i/w,w,h)}
            for(s in m.strokes){
                val paint=LocalCoverage.stamps(m.copy(kind=LocalMaskKind.BRUSH,strokes=listOf(s.copy(erase=false)),
                    opacity=100f,invert=false),w,h,y0,rows,fast)
                for(i in values.indices)values[i]=if(s.erase)values[i]*(1-paint[i]) else max(values[i],paint[i])
            }
            for(i in values.indices)values[i]=(if(m.invert)1-values[i] else values[i])*m.opacity*.01f
            return values
        }
        val ref=if(m.kind==LocalMaskKind.LUMINANCE)
            IntArray(w*rows).also{reference.getPixels(it,0,w,0,referenceY0,w,rows)} else null
        return FloatArray(w*rows){ i->
            val l=ref?.get(i)?.let{(.2126f*(it ushr 16 and 255)+.7152f*(it ushr 8 and 255)+.0722f*(it and 255))/255f}?:0f
            LocalCoverage.shape(m,(i%w).toFloat()/max(w-1,1),(y0+i/w).toFloat()/max(h-1,1),l)
        }
    }

    /** Preview only: float coverage depends on shape/resolution, not the local tone sliders. */
    internal class PreviewAlphas(private val budget:Int=8 shl 20) {
        private data class Key(val kind:LocalMaskKind,val w:Int,val h:Int,val start:LocalPoint,val end:LocalPoint,
            val strokes:List<LocalStroke>,val feather:Float,val opacity:Float,val invert:Boolean,
            val raster:LocalRaster?,val modelTag:String?, val tolerance:Float)
        private val alpha=LinkedHashMap<Key,FloatArray>(8,.75f,true)
        private var bytes=0L
        var hits=0L; private set
        var misses=0L; private set

        fun get(m:LocalMask,w:Int,h:Int,reference:Bitmap):FloatArray?{
            val cost=w.toLong()*h*Float.SIZE_BYTES
            if(m.kind==LocalMaskKind.LUMINANCE||cost>budget)return null
            val key=Key(m.kind,w,h,m.start,m.end,m.strokes,m.feather,m.opacity,m.invert,
                m.raster,m.modelTag,m.tolerance)
            alpha[key]?.let { hits++; return it }
            misses++
            val out=preparedAlpha(m,w,h,0,h,reference,rasterPixels(m))
            while(bytes+cost>budget&&alpha.isNotEmpty()){
                val first=alpha.entries.iterator();val row=first.next()
                bytes-=row.value.size.toLong()*Float.SIZE_BYTES;first.remove()
            }
            alpha[key]=out;bytes+=cost
            return out
        }
        fun clear(){alpha.clear();bytes=0}
    }

    // Geometry and source reference are immutable for the lifetime of a live surface.
    // Tone-only edits reuse exact CPU-generated complex coverage; no input image readback.
    internal class LiveLocalPlan(private val reference:Bitmap) {
        private val alphas=PreviewAlphas(32 shl 20)
        private val luminance=object:LinkedHashMap<LocalMask,FloatArray>(4,.75f,true){}
        private var prior=emptyList<FloatArray?>()
        data class Packet(val args:FloatArray,val alpha:Array<FloatArray?>)
        fun prepare(masks:List<LocalMask>):Packet {
            val w=reference.width;val h=reference.height
            val args=FloatArray(masks.size*27)
            val all=masks.mapIndexed { i,m ->
                val p=MaskTone(m).gpuArgs()
                val simple=m.raster==null&&m.strokes.isEmpty()&&(m.kind==LocalMaskKind.LINEAR||m.kind==LocalMaskKind.RADIAL)
                if(simple){
                    p[0]=if(m.kind==LocalMaskKind.LINEAR)1f else 2f
                    p[1]=m.start.x;p[2]=m.start.y;p[3]=m.end.x;p[4]=m.end.y;p[5]=m.feather
                    p[6]=m.opacity;p[7]=if(m.invert)1f else 0f;p[8]=w.toFloat();p[9]=h.toFloat()
                }
                p.copyInto(args,i*27)
                args[i*27+24]=m.clarity;args[i*27+25]=m.texture;args[i*27+26]=m.sharpness
                when {
                    simple->null
                    m.kind==LocalMaskKind.LUMINANCE->{
                        val key=LocalMask(LocalMaskKind.LUMINANCE,start=m.start,end=m.end,
                            feather=m.feather,invert=m.invert,opacity=m.opacity,low=m.low,high=m.high)
                        luminance.getOrPut(key){
                            if(luminance.size>=2)luminance.remove(luminance.keys.first())
                            preparedAlpha(m,w,h,0,h,reference,null)
                        }
                    }
                    else->alphas.get(m,w,h,reference)?:preparedAlpha(m,w,h,0,h,reference,rasterPixels(m))
                }
            }
            val data=Array<FloatArray?>(all.size){i->all[i].takeUnless{it===prior.getOrNull(i)}}
            prior=all
            return Packet(args,data)
        }
    }

    /** UI selection overlay only. Relative coverage never enters recipe/export pixels. */
    fun overlay(m:LocalMask,source:Bitmap):Bitmap? {
        if(!m.enabled||m.opacity==0f||m.kind.requiresRaster&&m.raster==null)return null
        val s=min(1f,360f/max(source.width,source.height))
        val w=max(1,(source.width*s).roundToInt());val h=max(1,(source.height*s).roundToInt())
        val resized=if(w==source.width&&h==source.height)source else Bitmap.createScaledBitmap(source,w,h,true)
        try {
            val alpha=preparedAlpha(m,w,h,0,h,resized,rasterPixels(m))
            val argb=IntArray(alpha.size){i->((alpha[i]*112).roundToInt() shl 24) or 0x00f86644}
            return Bitmap.createBitmap(argb,w,h,Bitmap.Config.ARGB_8888)
        }finally{if(resized!==source)resized.recycle()}
    }

    /** The verified initial mixed-original path uses only exposure radial/linear geometry.
     * A colour/brush/raster recipe must use the ordinary proxy until independently qualified.
     */
    internal fun maskGeometricRegion(pixels:IntArray,box:EditorRegionGeometry.Box,w:Int,h:Int,
                                     masks:List<LocalMask>,checkpoint:()->Unit){
        require(pixels.size==box.width*box.height&&box.r<=w&&box.b<=h)
        val active=masks.filter{it.affectsPixels}
        require(active.none{it.spatial||it.raster!=null||it.kind !in setOf(LocalMaskKind.LINEAR,LocalMaskKind.RADIAL)})
        for(m in active){
            checkpoint()
            val tone=MaskTone(m)
            for(y in 0 until box.height){
                checkpoint()
                for(x in 0 until box.width){
                    val i=y*box.width+x
                    val alpha=LocalCoverage.shape(m,(box.l+x).toFloat()/max(w-1,1),(box.t+y).toFloat()/max(h-1,1),0f)
                    if(alpha==0f)continue
                    val current=display(pixels[i])
                    val changed=tone.saturation(tone.apply(pixels[i]))
                    val blend=BasicTone.Rgb(current.r+alpha*(changed.r-current.r),
                        current.g+alpha*(changed.g-current.g),current.b+alpha*(changed.b-current.b))
                    pixels[i]=(pixels[i] and (255 shl 24)) or toCode(blend)
                }
            }
        }
    }

    /** Point effects on an ORIGINAL EXIF-upright pixel window; do not rotate mask geometry.
     * Actual current RGB word enters each mask; display blend and 8-bit round happen at every stage.
     * No cropped-width normalization, 8-bit alpha, tone remap, or halo simulation. */
    internal fun originalGeometricMaskTile14(masks:List<LocalMask>,w:Int,h:Int):
        (IntArray,Int,Int,Int,Int,()->Unit)->Unit {
        require(w>0&&h>0&&!masks.isEmpty())
        val active=masks.filter{it.affectsPixels}
        require(active.isNotEmpty()&&active.all{
            !it.spatial&&it.raster==null&&it.modelTag==null&&
                (it.kind==LocalMaskKind.BRUSH||
                    (it.kind in setOf(LocalMaskKind.LINEAR,LocalMaskKind.RADIAL)&&it.strokes.isEmpty()))
        })
        val prepared=active.map{it to MaskTone(it)}
        return { pixels,left,top,columns,rows,checkpoint ->
            require(left>=0&&top>=0&&columns in 1..(w-left)&&rows in 1..(h-top)&&
                pixels.size.toLong()==columns.toLong()*rows)
            for((m,tone) in prepared){
                checkpoint()
                val alpha=if(m.kind==LocalMaskKind.BRUSH)
                    LocalCoverage.stampsWindow14(m,w,h,left,top,columns,rows,checkpoint=checkpoint)else null
                for(y in 0 until rows){
                    if(y%16==0)checkpoint()
                    val ny=(top+y).toFloat()/max(h-1,1)
                    val offset=y*columns
                    for(x in 0 until columns){
                        val i=offset+x
                        val a=alpha?.get(i)?:
                            LocalCoverage.shape(m,(left+x).toFloat()/max(w-1,1),ny,0f)
                        if(a==0f)continue
                        val src=display(pixels[i])
                        val adjusted=tone.saturation(tone.apply(pixels[i]))
                        val blend=BasicTone.Rgb(src.r+a*(adjusted.r-src.r),src.g+a*(adjusted.g-src.g),src.b+a*(adjusted.b-src.b))
                        pixels[i]=(pixels[i] and (255 shl 24)) or toCode(blend)
                    }
                }
            }
        }
    }

    /** Band counterpart of mask(), only for recipes with no mask neighborhoods. */
    internal fun maskRows(masks:List<LocalMask>,w:Int,h:Int): (IntArray,Bitmap,Int) -> Unit {
        val active=masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
        require(active.none { it.spatial })
        val stages=active.map { Triple(it,MaskTone(it),rasterPixels(it)) }
        return { pixels,ref,y ->
            val rows=pixels.size/w
            for((m,tone,raster) in stages){
                val alpha=preparedAlpha(m,w,h,y,rows,ref,raster,0)
                for(i in pixels.indices){
                    val a=alpha[i]
                    if(a==0f)continue
                    val src=display(pixels[i])
                    val adjusted=tone.saturation(tone.apply(pixels[i]))
                    val blend=BasicTone.Rgb(src.r+a*(adjusted.r-src.r),src.g+a*(adjusted.g-src.g),src.b+a*(adjusted.b-src.b))
                    pixels[i]=(pixels[i] and (255 shl 24)) or toCode(blend)
                }
            }
        }
    }

    /**
     * Optional finite-neighborhood streaming selection. Work is restricted to nonzero
     * coverage plus the actual kernel halo. Each ordered mask reads a frozen incoming band.
     */
    internal class StreamLocal(private val masks:List<LocalMask>,private val w:Int,private val h:Int,
        private val memoize:Boolean=true,private val reviewAxes:Boolean=false) {
        private class ExactTone(val tone:MaskTone,private val spatial:Boolean,enabled:Boolean){
            private val slots=1 shl 15
            private val keys=if(enabled)IntArray(slots){-1}else IntArray(0)
            private val codes=if(enabled&&spatial)IntArray(slots)else IntArray(0)
            private val triples=if(enabled&&!spatial)DoubleArray(3*slots)else DoubleArray(0)
            private fun slot(key:Int):Int=(key * -1640531527).ushr(17)
            fun packed(p:Int):Int {
                if(keys.isEmpty())return toCode(tone.apply(p))
                val key=p and 0xffffff;val i=slot(key)
                if(keys[i]!=key){codes[i]=toCode(tone.apply(p));keys[i]=key}
                return codes[i]
            }
            fun complete(p:Int):BasicTone.Rgb{
                if(keys.isEmpty())return tone.saturation(tone.apply(p))
                val key=p and 0xffffff;val i=slot(key);val j=i*3
                if(keys[i]!=key){ val rgb=tone.saturation(tone.apply(p))
                    triples[j]=rgb.r;triples[j+1]=rgb.g;triples[j+2]=rgb.b;keys[i]=key }
                return BasicTone.Rgb(triples[j],triples[j+1],triples[j+2])
            }
        }
        private val stages=masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}.map {
            Triple(it,ExactTone(MaskTone(it),it.spatial,memoize),rasterPixels(it))
        }
        private val coverageAxes by lazy(LazyThreadSafetyMode.NONE) {
            if(reviewAxes) stages.map{ LocalCoverage.axes(it.first,w,h) }else emptyList()
        }
        val margin=stages.sumOf{it.first.detail().margin(min(w,h),1f)}
        init {
            require(stages.any{it.first.spatial}&&stages.none { (x,_,_) ->
                x.clarity!=0f||x.dehaze!=0f||x.denoise!=0f||x.kind==LocalMaskKind.LUMINANCE
            }&&margin<=168)
        }
        private data class AlphaWindow(val top:Int,val bottom:Int,val values:FloatArray)
        private val alphaWindows=LinkedHashMap<Int,AlphaWindow>(4,.75f,true)
        private var alphaMemory=0L
        private fun gpuAlpha(id:Int,m:LocalMask,w:Int,h:Int,top:Int,bottom:Int,ref:Bitmap,raster:ByteArray?,trace:ExportPerf.Trace?):FloatArray{
            val n=bottom-top
            val prev=alphaWindows.remove(id)
            if(prev!=null)alphaMemory-=4L*prev.values.size
            val cost=4L*w*n
            val cachedFrom=max(top,prev?.top?:bottom)
            val cachedTo=min(bottom,prev?.bottom?:top)
            val out=if(prev!=null&&cachedFrom<cachedTo){
                FloatArray(w*n).also {
                    prev.values.copyInto(it,(cachedFrom-top)*w,(cachedFrom-prev.top)*w,(cachedTo-prev.top)*w)
                    trace?.count("localGpuCachedAlphaPixels",(cachedTo-cachedFrom).toLong()*w)
                    if(cachedFrom>top)preparedAlpha(m,w,h,top,cachedFrom-top,ref,raster,0,fast=true).copyInto(it)
                    if(cachedTo<bottom)preparedAlpha(m,w,h,cachedTo,bottom-cachedTo,ref,raster,0,fast=true).copyInto(it,(cachedTo-top)*w)
                }
            }else preparedAlpha(m,w,h,top,n,ref,raster,0,fast=true)
            if(cost<=ALPHA_WINDOW_BUDGET){
                while(alphaMemory+cost>ALPHA_WINDOW_BUDGET&&alphaWindows.isNotEmpty()){
                    val i=alphaWindows.entries.iterator();alphaMemory-=4L*i.next().value.values.size;i.remove()
                }
                alphaWindows[id]=AlphaWindow(top,bottom,out);alphaMemory+=cost
            }
            return out
        }
        private fun geometry(m:LocalMask)=m.kind in setOf(LocalMaskKind.LINEAR,LocalMaskKind.RADIAL)&&m.raster==null
        fun openGpu(inject:Boolean):Long {
            val config=FloatArray(stages.size*24)
            stages.forEachIndexed{i,(mask,tone,_)->
                val p=tone.tone.gpuArgs()
                if(geometry(mask)){
                    p[0]=if(mask.kind==LocalMaskKind.LINEAR)1f else 2f
                    p[1]=mask.start.x;p[2]=mask.start.y;p[3]=mask.end.x;p[4]=mask.end.y
                    p[5]=mask.feather;p[6]=mask.opacity;p[7]=if(mask.invert)1f else 0f
                    p[8]=w.toFloat();p[9]=h.toFloat()
                }
                p.copyInto(config,i*24)
            }
            return try {LocalBandGpu.open(w,h,config,inject)}catch(_:UnsatisfiedLinkError){0L}
        }
        fun gpuBand(handle:Long,argb:IntArray,ref:Bitmap,top:Int,bottom:Int,y:Int,n:Int,
            pixels:IntArray,trace:ExportPerf.Trace?,checkpoint:()->Unit):Boolean {
            if(!ExportPerf.measure(trace,"localGpuInputOuter"){LocalBandGpu.begin(handle,argb)})return false
            var low=0;var high=bottom-top
            stages.forEachIndexed { i,(m,_,raster)->
                checkpoint()
                val halo=m.detail().margin(min(w,h),1f)
                val nextLow=if(top==0)low else low+halo
                val nextHigh=if(bottom==h)high else high-halo
                check(nextLow<=y-top&&nextHigh>=y+n-top){"local GPU strip halo was not reserved"}
                val isGeometry=geometry(m)
                val alpha=if(isGeometry)null else ExportPerf.measure(trace,"localGpuCpuCoverage"){
                    gpuAlpha(i,m,w,h,top,bottom,ref,raster,trace)
                }
                if(isGeometry)trace?.count("localGpuGeometricStages",1L)
                if(!ExportPerf.measure(trace,"localGpuStageOuter"){
                    LocalBandGpu.stage(handle,i,alpha,top,nextLow,nextHigh,low,high,halo,m.texture,m.sharpness)
                })return false
                low=nextLow;high=nextHigh
            }
            checkpoint()
            return ExportPerf.measure(trace,"localGpuFinishOuter"){LocalBandGpu.end(handle,y-top,n,pixels)}
        }
        fun run(argb:IntArray,ref:Bitmap,top:Int,bottom:Int,y:Int,n:Int,trace:ExportPerf.Trace?=null,
            checkpoint:()->Unit):IntArray {
            val rows=bottom-top
            require(w*rows==argb.size&&y in top until bottom&&y+n<=bottom)
            var validTop=0;var validBottom=rows
            for((index,stage) in stages.withIndex()){
                val (m,tone,raster)=stage
                checkpoint()
                val alpha=ExportPerf.measure(trace,"localCpuCoverage"){
                    val exact=coverageAxes.getOrNull(index)
                    if(exact==null)preparedAlpha(m,w,h,top,rows,ref,raster,0)
                    else exact.rows(top,rows,checkpoint).also{trace?.count("r04CpuAxisPixels",w.toLong()*rows)}
                }
                val halo=m.detail().margin(min(w,h),1f)
                fun blend(p:Int,modified:BasicTone.Rgb,weight:Float):Int {
                    val q=display(p);val a=modified
                    val mix=BasicTone.Rgb(q.r+weight*(a.r-q.r),q.g+weight*(a.g-q.g),q.b+weight*(a.b-q.b))
                    return (p and (255 shl 24)) or toCode(mix)
                }
                if(halo==0){
                    val pointStart=System.nanoTime()
                    for(iy in validTop until validBottom){
                        if(iy%16==0)checkpoint()
                        for(i in iy*w until (iy+1)*w){
                            val a=alpha[i]
                            if(a!=0f)argb[i]=blend(argb[i],tone.complete(argb[i]),a)
                        }
                    }
                    trace?.time("localCpuPointToneAndBlend",System.nanoTime()-pointStart)
                    continue
                }
                // Only real image edges may use the algorithm's border reflection.
                val nextTop=if(top==0)validTop else validTop+halo
                val nextBottom=if(bottom==h)validBottom else validBottom-halo
                check(nextTop<=y-top&&nextBottom>=y+n-top){"local strip halo was not reserved"}
                val incoming=argb.copyOf()
                for(ty in nextTop until nextBottom step 72) for(tx in 0 until w step 448){
                    checkpoint()
                    val roiStart=System.nanoTime()
                    var left=w;var right=0;var first=rows;var last=0
                    for(iy in ty until min(ty+72,nextBottom))for(ix in tx until min(tx+448,w)){
                        if(alpha[iy*w+ix]==0f)continue
                        left=min(left,ix);right=max(right,ix+1);first=min(first,iy);last=max(last,iy+1)
                    }
                    trace?.time("localCpuFindRoi",System.nanoTime()-roiStart)
                    if(left>=right||first>=last)continue
                    val l=max(0,left-halo);val r=min(w,right+halo)
                    val t=max(validTop,first-halo);val b=min(validBottom,last+halo)
                    val width=r-l;val toneStart=System.nanoTime()
                    val d=IntArray(width*(b-t)){i->
                        val p=incoming[(t+i/width)*w+l+i%width]
                        (p and (255 shl 24)) or tone.packed(p)
                    }
                    trace?.time("localCpuSpatialTone",System.nanoTime()-toneStart)
                    val result=if(trace!=null) {
                        val breakdown=LongArray(8)
                        SpatialNative.neighborhoodTimed(0,d,width,b-t,w,h,l,top+t,left-l,first-t,right-left,last-first,
                            0f,0f,0f,0f,m.texture,m.sharpness,1f,breakdown).also {
                            arrayOf("localCpuDecode","localCpuNativeDenoise","localCpuNativeDehaze","localCpuNativeClarity",
                                "localCpuTexture","localCpuSharpen","localCpuSpatialQuantize","localCpuJniOut").forEachIndexed { i,k->
                                trace.time(k,breakdown[i])
                            }
                        }
                    }else SpatialNative.neighborhood(d,width,b-t,w,h,l,top+t,left-l,first-t,right-left,last-first,
                        0f,0f,0f,0f,m.texture,m.sharpness,1f,null)
                    val blendStart=System.nanoTime()
                    for(iy in first until last)for(ix in left until right){
                        val at=iy*w+ix;val opacity=alpha[at]
                        if(opacity!=0f)argb[at]=blend(incoming[at],tone.tone.saturation(display(result[(iy-first)*(right-left)+ix-left])),opacity)
                    }
                    trace?.time("localCpuSaturationAndBlend",System.nanoTime()-blendStart)
                }
                validTop=nextTop;validBottom=nextBottom
            }
            return argb.copyOfRange((y-top)*w,(y+n-top)*w)
        }
    }

    fun mask(colored:Bitmap,reference:Bitmap,masks:List<LocalMask>,detailScale:Float=1f,
        previewAlphas:PreviewAlphas?=null):Bitmap {
        val active=masks.filter{it.affectsPixels&&(!it.kind.requiresRaster||it.raster!=null)}
        if(active.isEmpty())return colored
        val out=colored.copy(Bitmap.Config.ARGB_8888,true)
        val w=colored.width;val h=colored.height
        val band=max(1,min(128,280_000/w))
        try {
            for(m in active){
                val tone=MaskTone(m)
                var spatial:Bitmap?=null
                if(m.spatial){
                    val toneBase=out.copy(Bitmap.Config.ARGB_8888,true)
                    try {
                        for(y in 0 until h step band){
                            if(Thread.currentThread().isInterrupted)throw InterruptedException()
                            val rows=min(band,h-y)
                            val row=IntArray(w*rows)
                            out.getPixels(row,0,w,0,y,w,rows)
                            for(i in row.indices)row[i]=(row[i] and (255 shl 24)) or toCode(tone.apply(row[i]))
                            toneBase.setPixels(row,0,w,0,y,w,rows)
                        }
                        spatial=SpatialDevelop.details(toneBase,m.detail(),true,detailScale)
                    }catch(e:Throwable){toneBase.recycle();throw e}
                }
                try {
                    val cached=previewAlphas?.get(m,w,h,reference)
                    val raster=if(cached==null)rasterPixels(m)else null
                    for(y in 0 until h step band){
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                        val rows=min(band,h-y)
                        val alpha=cached?:preparedAlpha(m,w,h,y,rows,reference,raster)
                        val origin=if(cached==null)0 else y*w
                        var nonzero=false
                        for(i in origin until origin+rows*w)if(alpha[i]!=0f){nonzero=true;break}
                        if(!nonzero)continue
                        val row=IntArray(w*rows).also{out.getPixels(it,0,w,0,y,w,rows)}
                        val d=spatial?.let{bm->IntArray(row.size).also{bm.getPixels(it,0,w,0,y,w,rows)}}
                        for(i in row.indices){
                            val a=alpha[origin+i]
                            if(a==0f)continue
                            val src=display(row[i])
                            val adjusted=tone.saturation(if(d!=null)display(d[i])else tone.apply(row[i]))
                            val blend=BasicTone.Rgb(src.r+a*(adjusted.r-src.r),src.g+a*(adjusted.g-src.g),src.b+a*(adjusted.b-src.b))
                            row[i]=(row[i] and (255 shl 24)) or toCode(blend)
                        }
                        out.setPixels(row,0,w,0,y,w,rows)
                    }
                }finally{spatial?.recycle()}
            }
            return out
        } catch(e:Throwable){out.recycle();throw e}
    }
}
