package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

data class CurvePoint(val x: Float, val y: Float) {
    init { require(x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) }
}
val identityCurve = listOf(CurvePoint(0f,0f),CurvePoint(1f,1f))
enum class CurveChannel(val text: String) { RGB("RGB"), RED("红"), GREEN("绿"), BLUE("蓝") }
data class DevelopCurves(val smooth: Boolean = true, val master: List<CurvePoint> = identityCurve,
                         val red: List<CurvePoint> = identityCurve,val green: List<CurvePoint> = identityCurve,
                         val blue: List<CurvePoint> = identityCurve) {
    init { listOf(master,red,green,blue).forEach {
        require(it.size in 2..64 && it.zipWithNext().all { (a,b) -> b.x > a.x })
    } }
    val neutral get() = listOf(master,red,green,blue).all { it == identityCurve }
    operator fun get(key: CurveChannel) = when (key) {
        CurveChannel.RGB -> master; CurveChannel.RED -> red; CurveChannel.GREEN -> green; CurveChannel.BLUE -> blue
    }
    fun with(key: CurveChannel, points: List<CurvePoint>) = when (key) {
        CurveChannel.RGB -> copy(master=points); CurveChannel.RED -> copy(red=points)
        CurveChannel.GREEN -> copy(green=points); CurveChannel.BLUE -> copy(blue=points)
    }
}

data class DevelopHsl(val hue: Float = 0f,val chroma: Float = 0f,val light: Float = 0f) {
    init { require(listOf(hue,chroma,light).all { it.isFinite() && it in -100f..100f }) }
}
enum class MixerColor(val label: String, val hsv: Int) {
    RED("红",0), ORANGE("橙",30), YELLOW("黄",60), GREEN("绿",120), CYAN("青",180),
    BLUE("蓝",240), PURPLE("紫",280), MAGENTA("洋红",320)
}
data class DevelopWheel(val hue: Float, val strength: Float = 0f, val luminance:Float=0f) {
    init { require(hue.isFinite() && hue in 0f..360f && strength.isFinite() && strength in 0f..100f && luminance.isFinite()&&luminance in -100f..100f) }
}
enum class DevelopZone(val label: String) { SHADOWS("阴影"), MIDTONES("中间调"), HIGHLIGHTS("高光"), GLOBAL("全局") }
data class DevelopGrading(val shadows: DevelopWheel = DevelopWheel(220f),
                          val midtones: DevelopWheel = DevelopWheel(30f),
                          val highlights: DevelopWheel = DevelopWheel(45f), val balance: Float = 0f,
                          val global:DevelopWheel=DevelopWheel(0f), val blending:Float?=null) {
    init { require(balance.isFinite() && balance in -100f..100f)
        require(blending==null||blending.isFinite()&&blending in 0f..100f) }
    val wheels get() = listOf(shadows,midtones,highlights)
    val neutral get() = (wheels+global).all { it.strength == 0f&&it.luminance==0f }
    internal val extended get() = blending!=null||global.strength!=0f||global.luminance!=0f||wheels.any {it.luminance!=0f}
    operator fun get(zone: DevelopZone) = if(zone==DevelopZone.GLOBAL)global else wheels[zone.ordinal]
    fun with(zone: DevelopZone, wheel: DevelopWheel) = when (zone) {
        DevelopZone.SHADOWS -> copy(shadows=wheel); DevelopZone.MIDTONES -> copy(midtones=wheel)
        DevelopZone.HIGHLIGHTS -> copy(highlights=wheel); DevelopZone.GLOBAL -> copy(global=wheel)
    }
}
data class DevelopColor(val curves: DevelopCurves = DevelopCurves(),
                        val mixer: List<DevelopHsl> = List(8) { DevelopHsl() },
                        val monochrome: Boolean = false,val grading: DevelopGrading = DevelopGrading()) {
    init { require(mixer.size == 8) }
    val neutral get() = curves.neutral && mixer.all { it == DevelopHsl() } && !monochrome && grading.neutral
    fun with(color: MixerColor, value: DevelopHsl) = copy(mixer=mixer.mapIndexed { i,v -> if (i == color.ordinal) value else v })
}

/** MIT Lumen RAW curves.evaluate / engine.color_stage v2 (ebe7a8a). */
internal class LumenCurve(points: List<CurvePoint>, smooth: Boolean) {
    private val x = points.map { it.x.toDouble() }.toDoubleArray()
    private val y = points.map { it.y.toDouble() }.toDoubleArray()
    private val h = DoubleArray(x.size - 1) { x[it+1]-x[it] }
    private val d = DoubleArray(h.size) { (y[it+1]-y[it])/h[it] }
    private val slope = if (!smooth || x.size == 2) null else DoubleArray(x.size).also {
        it[0]=d[0]; it[it.lastIndex]=d[d.lastIndex]
        for (i in 1 until it.lastIndex) if (d[i-1]*d[i] > 0.0) {
            val w1=2*h[i]+h[i-1]; val w2=h[i]+2*h[i-1]
            it[i]=(w1+w2)/(w1/d[i-1]+w2/d[i])
        }
    }
    fun value(v: Double): Double {
        val j = x.binarySearch(v)
        val i = (if (j < 0) -j-2 else j).coerceIn(0,h.lastIndex)
        val t = ((v-x[i])/h[i]).coerceIn(0.0,1.0)
        val s = slope ?: return y[i] + (y[i+1]-y[i])*t
        val t2=t*t; val t3=t2*t
        return ((2*t3-3*t2+1)*y[i]+(t3-2*t2+t)*h[i]*s[i]+(-2*t3+3*t2)*y[i+1]+(t3-t2)*h[i]*s[i+1])
            .coerceIn(0.0,1.0)
    }
}

internal class LumenColor(private val edit: DevelopColor) {
    private val tone = CurveChannel.entries.map { channel ->
        val v=edit.curves[channel]
        if (v == identityCurve) null else LumenCurve(v,edit.curves.smooth).let { curve ->
            if (edit.curves.smooth) DoubleArray(4097) { curve.value(it/4096.0) } else null
        }
    }
    private val linearTone = CurveChannel.entries.map {
        val p=edit.curves[it]
        if (p == identityCurve || edit.curves.smooth) null else LumenCurve(p,false)
    }
    private val mix = edit.mixer.any { it != DevelopHsl() }
    private val graded = !edit.grading.neutral
    private val color = mix || edit.monochrome || graded
    private val hueShift = DoubleArray(361)
    private val chroma = DoubleArray(361)
    private val light = DoubleArray(361)
    private val tint = edit.grading.wheels.map {
        val t=okHue(it.hue.toDouble())*PI/180
        val k=it.strength * .001
        cos(t)*k to sin(t)*k
    }
    private val lightCraftGrade=if(graded&&edit.grading.extended)LightCraftGrade(edit.grading,::okHue) else null
    init {
        if (mix) for (i in 0..360) {
            val virtual = wrap(interp(wrap(i-centresOk[0])+centresOk[0],centresOk,centresHsv))
            val buckets = edit.mixer + edit.mixer.first()
            val moved = interp(wrap(virtual+interp(virtual,centresHsv,buckets.map { it.hue.toDouble() }.toDoubleArray())*.45),centresHsv,centresOk)
            hueShift[i] = wrap(moved-i+180) - 180
            chroma[i] = interp(virtual,centresHsv,buckets.map { it.chroma.toDouble() }.toDoubleArray())/100
            light[i] = interp(virtual,centresHsv,buckets.map { it.light.toDouble() }.toDoubleArray())*.0066
        }
    }
    internal data class GpuRecipe(val flags:Int,val curve:FloatArray,val mixer:FloatArray,val grade:FloatArray)
    /** CPU-calculated exact transfer tables; GPU consumes them in the same encoded domain. */
    internal fun gpuRecipe():GpuRecipe {
        val flags=(if(mix)1 else 0) or (if(edit.monochrome)2 else 0) or
            (if(lightCraftGrade!=null)8 else if(graded)4 else 0)
        val c=FloatArray(3*256) { i -> curve(curve((i%256)/255.0,0),i/256+1).toFloat() }
        val m=FloatArray(3*361) { i -> (when(i/361){0->hueShift;1->chroma;else->light})[i%361].toFloat() }
        val g=lightCraftGrade?.gpuCoefficients() ?: FloatArray(14).also {
            it[0]=(edit.grading.balance/300.0).toFloat()
            tint.forEachIndexed { i,t -> it[2+i*3+1]=t.first.toFloat();it[2+i*3+2]=t.second.toFloat() }
        }
        return GpuRecipe(flags,c,m,g)
    }
    private fun curve(x:Double,c:Int) = tone[c]?.let { lookup(it,x*4096) } ?: linearTone[c]?.value(x) ?: x

    /** Adaptation boundary: normalized encoded sRGB, preserving the project's pre-existing BasicTone. */
    internal fun pixel(r:Double,g:Double,b:Double): BasicTone.Rgb {
        val rr=curve(curve(r,0),1); val gg=curve(curve(g,0),2); val bb=curve(curve(b,0),3)
        if (!color) return BasicTone.Rgb(rr,gg,bb)
        val lab=BasicTone.Rgb(linear(rr),linear(gg),linear(bb)).lab()
        var l=lab.l; var a=lab.a; var ob=lab.b
        if (mix) {
            val c=hypot(a,ob)
            val h=wrap(atan2(ob,a)*180/PI)
            l *= 2.0.pow(lookup(light,h)*min(c/.04,1.0))
            val rad=(h+lookup(hueShift,h))*PI/180
            val cf=c*(1+lookup(chroma,h)).coerceAtLeast(0.0)
            a=cf*cos(rad); ob=cf*sin(rad)
        }
        if (edit.monochrome) { a=0.0; ob=0.0 }
        val grade=lightCraftGrade
        if(grade!=null) {
            val n=grade.apply(l,a,ob)
            l=n.l;a=n.a;ob=n.b
        } else if (graded) {
            val level=(l+edit.grading.balance/300.0).coerceIn(0.0,1.0)
            val y=1-level
            val protection=.2+.8*sin(PI*l.coerceIn(0.0,1.0))
            a += protection*(y*y*tint[0].first + 2*level*y*tint[1].first + level*level*tint[2].first)
            ob += protection*(y*y*tint[0].second + 2*level*y*tint[1].second + level*level*tint[2].second)
        }
        return BasicTone.gamut(BasicTone.Lab(l,a,ob).rgb()).map(::encode)
    }

    companion object {
        private fun wrap(d:Double):Double = (d%360+360)%360
        private fun linear(v:Double) = if (v <= .04045) v/12.92 else ((v+.055)/1.055).pow(2.4)
        private fun encode(v:Double):Double {
            val x=v.coerceIn(0.0,1.0)
            return if (x <= .0031308) x*12.92 else 1.055*x.pow(1/2.4)-.055
        }
        private fun okHue(h:Double):Double {
            val q=wrap(h)/60; val k=q.toInt(); val f=q-k
            val rgb=when(k) {
                0->BasicTone.Rgb(1.0,f,0.0); 1->BasicTone.Rgb(1-f,1.0,0.0)
                2->BasicTone.Rgb(0.0,1.0,f); 3->BasicTone.Rgb(0.0,1-f,1.0)
                4->BasicTone.Rgb(f,0.0,1.0); else->BasicTone.Rgb(1.0,0.0,1-f)
            }.map(::linear).lab()
            return wrap(atan2(rgb.b,rgb.a)*180/PI)
        }
        private val centresHsv=MixerColor.entries.map { it.hsv.toDouble() }.plus(360.0).toDoubleArray()
        private val centresOk=DoubleArray(9).apply {
            for (i in 0..7) {
                this[i]=okHue(centresHsv[i])
                if (i>0) while (this[i]<=this[i-1]) this[i]+=360
            }
            this[8]=this[0]+360
        }
        private fun lookup(a:DoubleArray,x:Double): Double {
            val n=x.coerceIn(0.0,a.lastIndex.toDouble()); val i=n.toInt().coerceAtMost(a.size-2)
            return a[i]+(a[i+1]-a[i])*(n-i)
        }
        private fun interp(x:Double,axis:DoubleArray,v:DoubleArray):Double {
            val i=axis.indexOfLast { it <= x }.coerceIn(0,axis.size-2)
            return v[i]+(v[i+1]-v[i])*((x-axis[i])/(axis[i+1]-axis[i])).coerceIn(0.0,1.0)
        }
        internal const val EXACT_MIXER_BYTES=2L*1024*1024
        /** One owner/recipe. Integer source codes are the exact mathematical input; a cache
         * miss executes the original FP64 transform and quantization, never a sparse approximation. */
        internal fun prepare(settings:DevelopColor,memoize:Boolean=false):(Bitmap,Boolean)->Bitmap =
            prepare225(settings,memoize,null)
        internal fun prepare225(settings:DevelopColor,memoize:Boolean,
                                counted:((Long,Long)->Unit)?):(Bitmap,Boolean)->Bitmap {
            if(settings.neutral)return { b,_ -> b }
            val transform=LumenColor(settings)
            fun byte(v:Double) = (v.coerceIn(0.0,1.0)*255).roundToInt()
            if(!transform.color){
                // Exact same two curves and 8-bit rounding as pixel(), tabulated once for
                // each encoded input code. No approximation or LUT application order change.
                val tables=Array(3){c->IntArray(256){v->byte(transform.curve(transform.curve(v/255.0,0),c+1))}}
                return { src,reuse -> ColorPipeline.transform(src,reuse) { code ->
                    (code and (255 shl 24)) or (tables[0][code ushr 16 and 255] shl 16) or
                        (tables[1][code ushr 8 and 255] shl 8) or tables[2][code and 255]
                } }
            }
            val colors=if(memoize)LongArray(1 shl 18)else null
            return { src,reuse ->
                var hits=0L
                var misses=0L
                val perf=ExportPerf.current()
                try{
                    ColorPipeline.transform(src,reuse) { code ->
                        val rgb=code and 0xffffff
                        val key=rgb+1
                        val idx=(rgb*0x9e3779b9.toInt()) ushr 14
                        val entry=colors?.get(idx)?:0L
                        val result=if((entry ushr 24).toInt()==key){
                            hits++;entry.toInt() and 0xffffff
                        }else{
                            val o=transform.pixel((rgb ushr 16)/255.0,(rgb ushr 8 and 255)/255.0,(rgb and 255)/255.0)
                            val value=(byte(o.r) shl 16) or (byte(o.g) shl 8) or byte(o.b)
                            if(colors!=null){colors[idx]=(key.toLong() shl 24) or value.toLong();misses++}
                            value
                        }
                        (code and (255 shl 24)) or result
                    }
                }finally{
                    if(colors!=null)counted?.invoke(hits,misses)
                    if(colors!=null&&perf!=null){perf.count("exactMixerHits",hits);perf.count("exactMixerMisses",misses)}
                }
            }
        }
        fun apply(src: Bitmap, settings: DevelopColor, reuse: Boolean): Bitmap = prepare(settings)(src,reuse)
    }
}