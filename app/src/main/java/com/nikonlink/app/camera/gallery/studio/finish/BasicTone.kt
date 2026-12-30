package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * Post-look display sRGB adaptation of LUMEN RAW tone.py, color.py, engine.sample_white_balance.
 * Upstream ebe7a8ac86a0f56f27232139e4aa4df09a9feefe, MIT, see third-party notices.
 * No camera develop curve, HDR highlight recovery, RAW decode or camera Kelvin conversion.
 */
data class BalanceSample(val red: Float = 1f, val green: Float = 1f, val blue: Float = 1f)

data class BasicAdjust(
    val temperature: Float = 0f, val tint: Float = 0f, val sample: BalanceSample = BalanceSample(),
    val exposure: Float = 0f, val contrast: Float = 0f,
    val highlights: Float = 0f, val shadows: Float = 0f, val whites: Float = 0f, val blacks: Float = 0f,
    val saturation: Float = 0f, val vibrance: Float = 0f,
) {
    val isNeutral get() = this == BasicAdjust()
}

internal object BasicTone {
    private const val FLOOR = 1.0 / 65536
    private const val EPS = 1e-6
    private fun pow2(v: Double) = 2.0.pow(v)
    private fun lin(v: Double) = if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
    private fun enc(v: Double) = if (v <= .0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - .055
    private fun signedLin(v: Double) = lin(abs(v)) * sign(v)
    private fun signedEnc(v: Double) = enc(abs(v)) * sign(v)
    private val linear = DoubleArray(256) { lin(it / 255.0) }
    private val encoded = IntArray(65537) { (enc(it / 65536.0) * 255).roundToInt().coerceIn(0, 255) }
    private val skin = DoubleArray(361) {
        val d = ((it - 58 + 540) % 360 - 180) / 22.0
        1 - .5 * exp(-d * d)
    }

    internal data class Rgb(val r: Double, val g: Double, val b: Double) {
        fun luma() = .2126*r + .7152*g + .0722*b
        fun scale(v: Double) = Rgb(r*v,g*v,b*v)
        fun map(f: (Double) -> Double) = Rgb(f(r),f(g),f(b))
        fun excess() = max(maxOf(r, g, b) - 1, -minOf(r, g, b))
        fun lab(): Lab {
            val l = Math.cbrt(.4122214708*r + .5363325363*g + .0514459929*b)
            val m = Math.cbrt(.2119034982*r + .6806995451*g + .1073969566*b)
            val s = Math.cbrt(.0883024619*r + .2817188376*g + .6299787005*b)
            return Lab(.2104542553*l + .7936177850*m - .0040720468*s,
                1.9779984951*l - 2.4285922050*m + .4505937099*s,
                .0259040371*l + .7827717662*m - .8086757660*s)
        }
    }

    internal data class Lab(val l: Double, val a: Double, val b: Double) {
        fun rgb(): Rgb {
            fun cube(x: Double) = x*x*x
            val lhs = cube(l + .3963377774*a + .2158037573*b)
            val m = cube(l - .1055613458*a - .0638541728*b)
            val s = cube(l - .0894841775*a - 1.2914855480*b)
            return Rgb(4.0767416621*lhs - 3.3077115913*m + .2309699292*s,
                -1.2684380046*lhs + 2.6097574011*m - .3413193965*s,
                -.0041960863*lhs - .7034186147*m + 1.7076147010*s)
        }
    }

    internal fun gamut(rgb: Rgb): Rgb {
        val outside = rgb.excess()
        if (outside <= EPS) return rgb
        val (light, a, b) = rgb.lab()
        val offset = light - .5
        val x = .5 + abs(offset) + .4 * hypot(a, b)
        val gray = .5 * (1 + sign(offset) * (x - sqrt(max(0.0, x*x - 2*abs(offset)))))
        fun at(t: Double) = Lab(gray + (light-gray)*t, a*t, b*t).rgb()
        var low = 0.0; var high = 1.0
        var lowErr = at(low).excess(); var highErr = outside
        repeat(10) {
            val middle = (low + high) / 2
            val err = at(middle).excess()
            if (err <= EPS) { low = middle; lowErr = err } else { high = middle; highErr = err }
        }
        return at(low + (high-low) * (-lowErr / max(highErr-lowErr, 1e-12)).coerceIn(0.0, 1.0))
    }

    /** Same finite FP64 gamut bisection as stock. Trial values don't need Lab/Rgb
     * objects; preserve all evaluation, thresholds, signs and 10 iterations. */
    internal fun gamutSparse25(rgb: Rgb): Rgb {
        val outside=rgb.excess()
        if(outside<=EPS)return rgb
        val (light,a,b)=rgb.lab()
        val offset=light-.5
        val x=.5+abs(offset)+.4*hypot(a,b)
        val gray=.5*(1+sign(offset)*(x-sqrt(max(0.0,x*x-2*abs(offset)))))
        val lightDelta=light-gray
        fun excessAt(t:Double):Double {
            val L=gray+lightDelta*t
            val A=a*t
            val B=b*t
            val l=L+.3963377774*A+.2158037573*B
            val m=L-.1055613458*A-.0638541728*B
            val s=L-.0894841775*A-1.2914855480*B
            val lc=l*l*l
            val mc=m*m*m
            val sc=s*s*s
            val r=4.0767416621*lc-3.3077115913*mc+.2309699292*sc
            val g=-1.2684380046*lc+2.6097574011*mc-.3413193965*sc
            val v=-.0041960863*lc-.7034186147*mc+1.7076147010*sc
            return max(maxOf(r,g,v)-1,-minOf(r,g,v))
        }
        var low=0.0
        var high=1.0
        var lowErr=excessAt(low)
        var highErr=outside
        repeat(10){
            val middle=(low+high)/2
            val e=excessAt(middle)
            if(e<=EPS){low=middle;lowErr=e}else{high=middle;highErr=e}
        }
        val t=low+(high-low)*(-lowErr/max(highErr-lowErr,1e-12)).coerceIn(0.0,1.0)
        return Lab(gray+lightDelta*t,a*t,b*t).rgb()
    }

    internal fun gains(a: BasicAdjust): Rgb {
        val temp = a.temperature.coerceIn(-100f,100f) / 100.0
        val tint = a.tint.coerceIn(-100f,100f) / 100.0
        return Rgb(a.sample.red * pow2(.4*temp + .15*tint), a.sample.green * pow2(-.15*tint),
            a.sample.blue * pow2(-.4*temp + .15*tint))
    }

    private fun input(pixel: Int) = Rgb(linear[pixel ushr 16 and 255], linear[pixel ushr 8 and 255], linear[pixel and 255])
    internal fun sample(bitmap: Bitmap, x: Float, y: Float): BalanceSample {
        require(x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) { "请在原片内取样" }
        val w = bitmap.width
        val h = bitmap.height
        val ix = (x * (w-1)).roundToInt()
        val iy = (y * (h-1)).roundToInt()
        val radius = max(2, (min(w,h) / 150.0).roundToInt())
        val l = max(0, ix-radius); val t = max(0, iy-radius)
        val pw = min(w, ix+radius+1)-l; val ph = min(h, iy+radius+1)-t
        val pixels = IntArray(pw*ph)
        bitmap.getPixels(pixels,0,pw,l,t,pw,ph)
        fun median(shift: Int): Double {
            val bins = IntArray(256)
            var n = 0
            for (pixel in pixels) if (pixel ushr 24 >= 128) { bins[pixel ushr shift and 255]++; n++ }
            require(n > 0) { "透明区域无法取样" }
            fun at(rank: Int): Double {
                var cumulative = 0
                for (i in bins.indices) { cumulative += bins[i]; if (rank < cumulative) return linear[i] }
                return 0.0
            }
            return (at((n-1)/2) + at(n/2))/2
        }
        val rgb = Rgb(median(16), median(8), median(0))
        require(minOf(rgb.r,rgb.g,rgb.b) >= .002 && maxOf(rgb.r,rgb.g,rgb.b) < .985) {
            "这个区域太暗或过曝，请换有细节的中性灰或白色区域。"
        }
        val target = rgb.luma()
        fun gain(value: Double) = (target/value).coerceIn(.125, 8.0).toFloat()
        return BalanceSample(gain(rgb.r), gain(rgb.g), gain(rgb.b))
    }

    internal class Guide(val sourceWidth:Int,val sourceHeight:Int,val w:Int,val h:Int,
        val a:DoubleArray,val b:DoubleArray) {
        // Each coordinate is rounded exactly as the old pixel-centre expression.
        // Read-only and shared by this specific immutable coefficient field.
        private class Axis(n:Int, grid:Int) {
            private val idx=IntArray(n)
            private val hi=IntArray(n)
            private val fraction=DoubleArray(n)
            init {
                for(x in 0 until n) {
                    val u=((x+.5)/n*grid-.5).coerceIn(0.0,grid-1.0)
                    val i=u.toInt();idx[x]=i;hi[x]=min(i+1,grid-1);fraction[x]=u-i
                }
            }
            fun low(x:Int)=idx[x]
            fun high(x:Int)=hi[x]
            fun frac(x:Int)=fraction[x]
        }
        private val lattice by lazy { Axis(sourceWidth,w) to Axis(sourceHeight,h) }
        fun pixelBase(x:Int,y:Int,logY:Double,ev:Double):Double {
            if(x !in 0 until sourceWidth||y !in 0 until sourceHeight)
                return base((x+.5)/sourceWidth,(y+.5)/sourceHeight,logY,ev)
            val (X,Y)=lattice
            val i=X.low(x);val i2=X.high(x);val fx=X.frac(x)
            val j=Y.low(y)*w;val j2=Y.high(y)*w;val fy=Y.frac(y)
            fun at(values:DoubleArray):Double {
                val p=values[j+i];val q=values[j2+i]
                val top=p+(values[j+i2]-p)*fx
                val bottom=q+(values[j2+i2]-q)*fx
                return top+(bottom-top)*fy
            }
            val m=at(a)
            return pow2(m*logY + at(b) + ev*(1-m))
        }
        /** Owner-confined and allocated only for the exact guide comparison. Reuses the
         * same two horizontal lerps across source rows; each arithmetic operand and
         * evaluation order matches base(), including reflected grid-edge clamping. */
        internal inner class ScanRows {
            private val aTop=DoubleArray(sourceWidth)
            private val aBottom=DoubleArray(sourceWidth)
            private val bTop=DoubleArray(sourceWidth)
            private val bBottom=DoubleArray(sourceWidth)
            private var top=-1
            private var bottom=-1
            private var atY=-1
            private var fy=0.0
            private val x=lattice.first
            private val y=lattice.second
            private fun row(offset:Int, plane:DoubleArray, dst:DoubleArray) {
                for(c in dst.indices){
                    val p=plane[offset+x.low(c)]
                    dst[c]=p+(plane[offset+x.high(c)]-p)*x.frac(c)
                }
            }
            fun pixel(c:Int,r:Int,logY:Double,ev:Double):Double {
                if(c !in aTop.indices||r !in 0 until sourceHeight)
                    return base((c+.5)/sourceWidth,(r+.5)/sourceHeight,logY,ev)
                if(atY!=r){
                    val lo=y.low(r)*w
                    val hi=y.high(r)*w
                    if(top!=lo){row(lo,a,aTop);row(lo,b,bTop);top=lo}
                    if(bottom!=hi){row(hi,a,aBottom);row(hi,b,bBottom);bottom=hi}
                    atY=r;fy=y.frac(r)
                }
                val aa=aTop[c]
                val bb=bTop[c]
                val m=aa+(aBottom[c]-aa)*fy
                return pow2(m*logY + (bb+(bBottom[c]-bb)*fy) + ev*(1-m))
            }
        }
        fun base(x: Double, y: Double, logY: Double, ev: Double): Double {
            val gx = (x*w - .5).coerceIn(0.0, w-1.0)
            val gy = (y*h - .5).coerceIn(0.0, h-1.0)
            val i=gx.toInt(); val j=gy.toInt()
            val i2=min(i+1,w-1); val j2=min(j+1,h-1)
            val fx=gx-i; val fy=gy-j
            fun at(values: DoubleArray): Double {
                val p=values[j*w+i]; val q=values[j2*w+i]
                val top=p+(values[j*w+i2]-p)*fx
                val bottom=q+(values[j2*w+i2]-q)*fx
                return top+(bottom-top)*fy
            }
            val m=at(a)
            return pow2(m*logY + at(b) + ev*(1-m))
        }
    }

    internal fun gpuAuditTables(a:BasicAdjust):FloatArray {
        val wb=gains(a)
        val ev=pow2(a.exposure.coerceIn(-5f,5f).toDouble())
        val out=FloatArray(768+255)
        for(i in 0..255){
            out[i]=(linear[i]*wb.r*ev).toFloat();out[i+256]=(linear[i]*wb.g*ev).toFloat()
            out[i+512]=(linear[i]*wb.b*ev).toFloat()
        }
        var prev=0;var index=0
        for(q in 1 until encoded.size)if(encoded[q]!=prev){
            check(encoded[q]==prev+1)
            out[768+index++]=(q-.5f)/65536f
            prev=encoded[q]
        }
        check(index==255)
        return out
    }

    internal fun needsGuide(a:BasicAdjust)=a.shadows!=0f||a.highlights!=0f

    private fun guide(bitmap:Bitmap,wb:Rgb):Guide =
        guide(bitmap.width,bitmap.height,wb){y,row->bitmap.getPixels(row,0,row.size,0,y,row.size,1)}

    internal fun guide(w:Int,h:Int,adjust:BasicAdjust,read:(Int,IntArray)->Unit):Guide =
        guide(w,h,gains(adjust),read)

    // A full image is not required; request every corrected/source-oriented row
    // exactly once in ascending order. Keep the original P3 summation order.
    private fun guide(w:Int,h:Int,wb:Rgb,read:(Int,IntArray)->Unit):Guide {
        require(w>0&&h>0)
        val scale=min(1.0, 512.0/max(w,h))
        val gw=max(1,(w*scale).roundToInt()); val gh=max(1,(h*scale).roundToInt())
        val sx=w.toDouble()/gw; val sy=h.toDouble()/gh
        val row=IntArray(w)
        val gx=Array(w) { x ->
            val a=(x/sx).toInt().coerceAtMost(gw-1)
            val b=min(a+1,gw-1)
            val wa=min(1.0,(a+1)*sx-x).coerceIn(0.0,1.0)
            Triple(a,b,wa)
        }
        val log=DoubleArray(gw*gh)
        val scaleArea=1/(sx*sy)
        for (y in 0 until h) {
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val a=(y/sy).toInt().coerceAtMost(gh-1)
            val b=min(a+1,gh-1)
            val wa=min(1.0,(a+1)*sy-y).coerceIn(0.0,1.0)
            val wbY=1-wa
            read(y,row)
            for (x in row.indices) {
                val (i,j,t)=gx[x]
                val r=linear[row[x] ushr 16 and 255]; val g=linear[row[x] ushr 8 and 255]; val blue=linear[row[x] and 255]
                val v=(r*wb.r*.2126 + g*wb.g*.7152 + blue*wb.b*.0722)*scaleArea
                log[a*gw+i]+=v*wa*t; log[a*gw+j]+=v*wa*(1-t)
                log[b*gw+i]+=v*wbY*t; log[b*gw+j]+=v*wbY*(1-t)
            }
        }
        return finishGuide(w,h,gw,gh,log)
    }

    internal fun newJpegGuide44(w:Int,h:Int,a:BasicAdjust) =
        JpegGuideRows44.create(w,h,gains(a),linear)

    // Streamed JPEG experiment. Keep scalar order, including fragments from adjacent
    // columns or rows. Only skip +0.0 contributions for whole pixels, as in windowGuide16.
    internal fun jpegGuide27(w:Int,h:Int,adjust:BasicAdjust,read:(Int,IntArray)->Unit):Guide {
        require(w>0 && h>0)
        val wb=gains(adjust)
        if(!wb.r.isFinite() || !wb.g.isFinite() || !wb.b.isFinite() ||
            wb.r<=0 || wb.g<=0 || wb.b<=0) return guide(w,h,wb,read)
        val scale=min(1.0,512.0/max(w,h))
        val gw=max(1,(w*scale).roundToInt())
        val gh=max(1,(h*scale).roundToInt())
        val sx=w.toDouble()/gw
        val sy=h.toDouble()/gh
        val area=1/(sx*sy)
        val red=DoubleArray(256){linear[it]*wb.r*.2126}
        val green=DoubleArray(256){linear[it]*wb.g*.7152}
        val blue=DoubleArray(256){linear[it]*wb.b*.0722}
        val col=IntArray(w){min((it/sx).toInt(),gw-1)}
        val weight=DoubleArray(w){min(1.0,(col[it]+1)*sx-it).coerceIn(0.0,1.0)}
        // Weight cannot increase within the same source-to-guide column.
        val end=IntArray(gw)
        for(x in 0 until w) if(weight[x]==1.0) end[col[x]]=x+1
        val cells=DoubleArray(gw*gh)
        val row=IntArray(w)
        for(y in 0 until h) {
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val a=min((y/sy).toInt(),gh-1)
            val top=a*gw
            val bottom=min(a+1,gh-1)*gw
            val wa=min(1.0,(a+1)*sy-y).coerceIn(0.0,1.0)
            read(y,row)
            var x=0
            while(x<w) {
                val i=col[x]
                val stop=end[i]
                if(wa==1.0 && x<stop) {
                    // Start with the full prior sum. No reduction, FMA or reassociation.
                    var sum=cells[top+i]
                    do {
                        val p=row[x++]
                        sum+=(red[p ushr 16 and 255]+green[p ushr 8 and 255]+blue[p and 255])*area
                    } while(x<stop)
                    cells[top+i]=sum
                } else {
                    val p=row[x]
                    val t=weight[x++]
                    val j=min(i+1,gw-1)
                    val v=(red[p ushr 16 and 255]+green[p ushr 8 and 255]+blue[p and 255])*area
                    cells[top+i]+=v*wa*t
                    cells[top+j]+=v*wa*(1-t)
                    cells[bottom+i]+=v*(1-wa)*t
                    cells[bottom+j]+=v*(1-wa)*(1-t)
                }
            }
        }
        return finishGuide(w,h,gw,gh,cells)
    }

    // Only the per-window JPEG fit. Re-read every actual decoded pixel, including
    // chroma context, and keep the row-major order of contributions to each cell.
    internal fun windowGuide16(w:Int,h:Int,adjust:BasicAdjust,pixels:IntArray):Guide {
        require(w>0 && h>0 && pixels.size.toLong()==w.toLong()*h)
        val wb=gains(adjust)
        if(!wb.r.isFinite() || !wb.g.isFinite() || !wb.b.isFinite() ||
            wb.r<=0 || wb.g<=0 || wb.b<=0)
            return guide(w,h,wb){y,row->pixels.copyInto(row,0,y*w,(y+1)*w)}
        val scale=min(1.0,512.0/max(w,h))
        val gw=max(1,(w*scale).roundToInt())
        val gh=max(1,(h*scale).roundToInt())
        val sx=w.toDouble()/gw
        val sy=h.toDouble()/gh
        val area=1/(sx*sy)
        // Preserve both multiplications and rounding before RGB addition.
        val red=DoubleArray(256){linear[it]*wb.r*.2126}
        val green=DoubleArray(256){linear[it]*wb.g*.7152}
        val blue=DoubleArray(256){linear[it]*wb.b*.0722}
        val col=IntArray(w){min((it/sx).toInt(),gw-1)}
        val weight=DoubleArray(w){min(1.0,(col[it]+1)*sx-it).coerceIn(0.0,1.0)}
        val cells=DoubleArray(gw*gh)
        for(y in 0 until h) {
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val a=min((y/sy).toInt(),gh-1)
            val top=a*gw
            val bottom=min(a+1,gh-1)*gw
            val wa=min(1.0,(a+1)*sy-y).coerceIn(0.0,1.0)
            val offset=y*w
            // A pixel wholly inside a cell adds only its own value. All skipped
            // terms are +0.0 and each cell starts at +0.0.
            for(x in 0 until w) {
                val p=pixels[offset+x]
                val v=(red[p ushr 16 and 255]+green[p ushr 8 and 255]+blue[p and 255])*area
                val i=col[x]
                val t=weight[x]
                if(wa==1.0 && t==1.0) {
                    cells[top+i]+=v
                } else {
                    val j=min(i+1,gw-1)
                    cells[top+i]+=v*wa*t
                    cells[top+j]+=v*wa*(1-t)
                    if(wa!=1.0) {
                        cells[bottom+i]+=v*(1-wa)*t
                        cells[bottom+j]+=v*(1-wa)*(1-t)
                    }
                }
            }
        }
        return finishGuide(w,h,gw,gh,cells)
    }


    // Unchanged reflection/filter/fitting stage. Input log buffer still holds the
    // ordered weighted linear accumulation, not logs or a resized preview.
    private fun finishGuide(w:Int,h:Int,gw:Int,gh:Int,log:DoubleArray):Guide {
        for (i in log.indices) log[i]=log2(max(FLOOR,log[i]))
        val radius=max(2,(min(gw,gh)/20.0).roundToInt())
        fun reflected(i: Int, n: Int): Int {
            val j = Math.floorMod(i,n*2)
            return if(j<n) j else 2*n-1-j
        }
        fun blur(values: DoubleArray): DoubleArray {
            val temp=DoubleArray(values.size); val result=DoubleArray(values.size)
            val divisor=(2*radius+1).toDouble()
            for(y in 0 until gh) {
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                var sum=0.0
                for(j in -radius..radius) sum+=values[y*gw+reflected(j,gw)]
                for(x in 0 until gw) {
                    temp[y*gw+x]=sum/divisor
                    sum+=values[y*gw+reflected(x+radius+1,gw)]-values[y*gw+reflected(x-radius,gw)]
                }
            }
            for(x in 0 until gw) {
                var sum=0.0
                for(j in -radius..radius) sum+=temp[reflected(j,gh)*gw+x]
                for(y in 0 until gh) {
                    result[y*gw+x]=sum/divisor
                    sum+=temp[reflected(y+radius+1,gh)*gw+x]-temp[reflected(y-radius,gh)*gw+x]
                }
            }
            return result
        }
        val mean=blur(log)
        val m2=blur(DoubleArray(log.size){log[it]*log[it]})
        val a=DoubleArray(log.size){i -> max(0.0,m2[i]-mean[i]*mean[i]).let { it/(it+.05) } }
        val b=DoubleArray(log.size){i -> mean[i]*(1-a[i]) }
        return Guide(w,h,gw,gh,blur(a),blur(b))
    }

    internal class OrderedGuideBands12(private val w:Int,private val h:Int,a:BasicAdjust,private val maxRows:Int) {
        private val scale=min(1.0,512.0/max(w,h))
        private val gw=max(1,(w*scale).roundToInt())
        private val gh=max(1,(h*scale).roundToInt())
        private val sx=w.toDouble()/gw
        private val sy=h.toDouble()/gh
        private val area=1/(sx*sy)
        private val wb=gains(a)
        private val contrib=DoubleArray(768){i->
            when(i/256){
                0->linear[i%256]*wb.r*.2126
                1->linear[i%256]*wb.g*.7152
                else->linear[i%256]*wb.b*.0722
            }
        }
        private val xa=IntArray(w){minOf((it/sx).toInt(),gw-1)}
        private val xb=IntArray(w){minOf(xa[it]+1,gw-1)}
        private val xw=DoubleArray(w){min(1.0,(xa[it]+1)*sx-it).coerceIn(0.0,1.0)}
        private val words=IntArray(w*maxRows)
        private val packed=ByteBuffer.allocateDirect(4*w*maxRows).order(ByteOrder.nativeOrder())
        private val state=ByteBuffer.allocateDirect(8*gw*gh).order(ByteOrder.nativeOrder())
        private val px=packed.asIntBuffer()
        private val cells=state.asDoubleBuffer()
        private var next=0
        private var loadedRows=0
        init{require(w>0&&h>0&&maxRows in 1..128)}
        fun load(src:Bitmap,top:Int) {
            require(top==next&&src.width==w&&src.height in 1..minOf(h-top,maxRows))
            loadedRows=src.height
            src.getPixels(words,0,w,0,0,w,loadedRows)
        }
        fun row(relative:Int,out:IntArray){
            require(relative in 0 until loadedRows&&out.size==w)
            System.arraycopy(words,relative*w,out,0,w)
        }
        fun append(top:Int,checkpoint:()->Unit,trace:ExportPerf.Trace?) {
            require(top==next&&loadedRows>0)
            val n=loadedRows*w
            val ok=if(Raw12NativeGuideStats.available)ExportPerf.wallAndOwnerCpu(trace,"raw12NativeGuideAccumulate"){
                px.clear();px.put(words,0,n);px.rewind()
                Raw12NativeGuideStats.add(packed,w,h,gw,gh,top,loadedRows,state,contrib)
            }else false
            if(ok)trace?.count("raw12NativeGuideAccumulatedPixels",n.toLong())
            else {
                trace?.count("raw12NativeGuideFallbackPixels",n.toLong())
                for(j in 0 until loadedRows){
                    checkpoint()
                    val y=top+j;val a=minOf((y/sy).toInt(),gh-1);val b=minOf(a+1,gh-1)
                    val wa=min(1.0,(a+1)*sy-y).coerceIn(0.0,1.0);val wbY=1-wa
                    fun add(at:Int,value:Double){cells.put(at,cells.get(at)+value)}
                    for(x in 0 until w){
                        val v=words[j*w+x]
                        val l=(contrib[v ushr 16 and 255]+contrib[256+(v ushr 8 and 255)]+contrib[512+(v and 255)])*area
                        val t=xw[x]
                        add(a*gw+xa[x],l*wa*t);add(a*gw+xb[x],l*wa*(1-t))
                        add(b*gw+xa[x],l*wbY*t);add(b*gw+xb[x],l*wbY*(1-t))
                    }
                }
            }
            next+=loadedRows;loadedRows=0
        }
        fun finish():Guide {
            check(next==h&&loadedRows==0)
            val actual=DoubleArray(gw*gh)
            cells.rewind();cells.get(actual)
            return finishGuide(w,h,gw,gh,actual)
        }
    }

    /** Same coefficient field as the settled reference. The GPU only samples this field. */
    internal fun liveGuide(bitmap:Bitmap,a:BasicAdjust):FloatArray {
        val g=guide(bitmap,gains(a))
        val data=FloatArray(2+g.w*g.h*2)
        data[0]=g.w.toFloat();data[1]=g.h.toFloat()
        for(i in g.a.indices){data[2+i*2]=g.a[i].toFloat();data[3+i*2]=g.b[i].toFloat()}
        return data
    }

    /**
     * For existing selective-precision pixels only: same original FP64 order,
     * guide and 16-bit encode map, but no RGB/lambda object for in-gamut pixels.
     * Zero means the old Operator owns the pixel, including all gamut searches.
     */
    internal class SelectiveScalar12(private val a:BasicAdjust,private val guide:Guide,
        private val finishExactGamut25:Boolean=false) {
        var exactGamutPixels25=0L
            private set
        companion object {
            fun supports(a:BasicAdjust)= needsGuide(a)&&a.contrast==0f&&a.saturation==0f&&a.vibrance==0f
        }
        init{require(supports(a))}
        private val wb=gains(a)
        private val ev=a.exposure.coerceIn(-5f,5f).toDouble()
        private val exp=pow2(ev)
        private val gainR=DoubleArray(256){linear[it]*wb.r*exp}
        private val gainG=DoubleArray(256){linear[it]*wb.g*exp}
        private val gainB=DoubleArray(256){linear[it]*wb.b*exp}
        private val shadows=a.shadows.coerceIn(-100f,100f)/65.0
        private val highlights=a.highlights.coerceIn(-100f,100f)/65.0
        private val blacks=a.blacks.coerceIn(-100f,100f)/85.0
        private val whites=a.whites.coerceIn(-100f,100f)/85.0
        private fun encode(x:Double)=encoded[(x.coerceIn(0.0,1.0)*65536).roundToInt()]
        private val guardParams by lazy { gainR + gainG + gainB + doubleArrayOf(ev,shadows,highlights,blacks,whites) }
        private val guardCodes by lazy {
            ByteBuffer.allocateDirect(encoded.size).also{codes ->
                for(i in encoded.indices)codes.put(i,encoded[i].toByte())
            }
        }
        fun guard15(candidate:IntArray,raw:IntArray,top:Int,n:Int,parity:Int,trace:ExportPerf.Trace):Long {
            if(!CodedGuard15.available||finishExactGamut25)return -1L
            if(parity>=2){
                val result=try{
                    CodedGuard65.repair(candidate,raw,guide.sourceWidth,guide.sourceHeight,top,n,parity-2,
                        guide.w,guide.h,guide.a,guide.b,guardParams,guardCodes)
                }catch(_:UnsatisfiedLinkError){-1L}
                if(result<0L)trace.count("cpu66Fallback",1) else trace.count("cpu66Native",result and 0xffffffffL)
                return result
            }
            if(trace.value("guard23")==1L){
                if(CodedGuard23.available)try{
                    val counts=LongArray(3)
                    val result=CodedGuard23.repair(candidate,raw,guide.sourceWidth,guide.sourceHeight,top,n,parity,
                        guide.w,guide.h,guide.a,guide.b,guardParams,guardCodes,counts)
                    if(result>=0L){
                        trace.count("guard23Calls",1)
                        trace.count("guard23Eligible",counts[0])
                        trace.count("guard23Paired",counts[1])
                        trace.count("guard23PairRetry",counts[2])
                        return result
                    }
                    // A native failure may follow a partial write. Reuse the original
                    // scalar continuation for remaining sentinels, never reprocess a row.
                    trace.count("guard23Fallback",1)
                    return -1L
                }catch(_:UnsatisfiedLinkError){ /* Optional companion unavailable. */ }
                trace.count("guard23Fallback",1)
            }
            return try {
                CodedGuard15.repair(candidate,raw,guide.sourceWidth,guide.sourceHeight,top,n,parity,
                    guide.w,guide.h,guide.a,guide.b,guardParams,guardCodes)
            }catch(_:UnsatisfiedLinkError){-1L}
        }
        fun opaqueOrStock(pixel:Int,x:Int,y:Int):Int {
            if((pixel ushr 24)!=255||x !in 0 until guide.sourceWidth||y !in 0 until guide.sourceHeight)return 0
            var r=gainR[pixel ushr 16 and 255];var g=gainG[pixel ushr 8 and 255];var b=gainB[pixel and 255]
            var lum=.2126*r+.7152*g+.0722*b
            val local=guide.pixelBase(x,y,log2(max(lum,FLOOR)),ev)
            val q=local.coerceIn(0.0,1.0).pow(.45)
            var stops=(1-q)*(1-q)*shadows+q*q*q*highlights
            if(blacks!=0.0||whites!=0.0){
                val z=lum.coerceIn(0.0,1.0).pow(.45)
                val low=(1-z)*(1-z)*(1-z);val high=z*z*z
                stops+=low*low*blacks+high*high*whites
            }
            if(stops!=0.0){val k=pow2(stops);r*=k;g*=k;b*=k;lum*=k}
            val k=lum.coerceIn(0.0,1.0)/max(1e-7,lum)
            r*=k;g*=k;b*=k
            if(!r.isFinite()||!g.isFinite()||!b.isFinite())return 0
            if(max(maxOf(r,g,b)-1,-minOf(r,g,b))>EPS){
                if(!finishExactGamut25)return 0
                val exact=gamutSparse25(Rgb(r,g,b))
                if(!exact.r.isFinite()||!exact.g.isFinite()||!exact.b.isFinite())return 0
                r=exact.r;g=exact.g;b=exact.b
                exactGamutPixels25++
            }
            return 0xff000000.toInt() or (encode(r) shl 16) or (encode(g) shl 8) or encode(b)
        }
    }

    internal class Operator(private val a: BasicAdjust, bitmap:Bitmap?=null,prepared:Guide?=null,
        private val exactFast:Boolean=false, cachedRows:Boolean=false) {
        private class LogMemo{
            private val keys=IntArray(1 shl 15){-1}
            private val log=DoubleArray(keys.size)
            fun value(rgb:Int,luma:Double):Double{
                val k=rgb and 0xffffff
                val i=(k * -1640531527).ushr(17)
                if(keys[i]!=k){log[i]=log2(luma);keys[i]=k}
                return log[i]
            }
        }
        private val memo=if(exactFast)LogMemo()else null
        private val owner=if(exactFast||cachedRows)Thread.currentThread()else null
        private val neutral = a.isNeutral
        private val wb = gains(a)
        private val ev = a.exposure.coerceIn(-5f,5f).toDouble()
        private val exposure = pow2(ev)
        private val shadows = a.shadows.coerceIn(-100f,100f)/65.0
        private val highlights = a.highlights.coerceIn(-100f,100f)/65.0
        private val blacks = a.blacks.coerceIn(-100f,100f)/85.0
        private val whites = a.whites.coerceIn(-100f,100f)/85.0
        private val guide = prepared ?: if(bitmap!=null&&needsGuide(a))guide(bitmap,wb)else null
        private val scanRows=if(cachedRows&&guide!=null)guide.ScanRows()else null
        private val contrast = 1 + a.contrast.coerceIn(-100f,100f)/125.0
        private val saturation = 1 + a.saturation.coerceIn(-100f,100f)/100.0
        private val vibrance = a.vibrance.coerceIn(-100f,100f)/100.0

        private val gainsR=if(exactFast)DoubleArray(256){linear[it]*wb.r*exposure}else null
        private val gainsG=if(exactFast)DoubleArray(256){linear[it]*wb.g*exposure}else null
        private val gainsB=if(exactFast)DoubleArray(256){linear[it]*wb.b*exposure}else null
        fun pixel(pixel: Int, x: Int = 0, y: Int = 0): Int {
            if (neutral) return pixel
            var rgb=if(gainsR!=null)
                Rgb(gainsR[pixel ushr 16 and 255],gainsG!![pixel ushr 8 and 255],gainsB!![pixel and 255])
            else {
                val decoded=input(pixel)
                Rgb(decoded.r*wb.r*exposure, decoded.g*wb.g*exposure, decoded.b*wb.b*exposure)
            }
            var lum=rgb.luma()
            var stops=0.0
            if (shadows != 0.0 || highlights != 0.0) {
                val luma=max(lum,FLOOR)
                val local=guide?.let{
                    if(scanRows!=null&&Thread.currentThread()===owner) {
                        scanRows.pixel(x,y,log2(luma),ev)
                    }else if(exactFast) {
                        val log=if(Thread.currentThread()===owner)memo!!.value(pixel,luma)else log2(luma)
                        it.pixelBase(x,y,log,ev)
                    }else it.base((x+.5)/it.sourceWidth,(y+.5)/it.sourceHeight,log2(luma),ev)
                }?:luma
                val q = local.coerceIn(0.0,1.0).pow(.45)
                stops=(1-q)*(1-q)*shadows+q*q*q*highlights
            }
            if (blacks != 0.0 || whites != 0.0) {
                val q = lum.coerceIn(0.0,1.0).pow(.45)
                val low=(1-q)*(1-q)*(1-q); val high=q*q*q
                stops+=low*low*blacks+high*high*whites
            }
            if (stops != 0.0) {
                val k=pow2(stops)
                rgb=rgb.scale(k); lum*=k
            }
            rgb=rgb.scale(lum.coerceIn(0.0,1.0)/max(1e-7,lum))
            if (contrast != 1.0) rgb=rgb.map { signedLin((signedEnc(it)-.5)*contrast+.5) }
            rgb=gamut(rgb).map { it.coerceIn(0.0,1.0) }
            if (saturation != 1.0 || vibrance != 0.0) {
                val lab=rgb.lab()
                val c=hypot(lab.a,lab.b)
                val h=(atan2(lab.b,lab.a)*180/PI+360)%360
                val i=h.toInt()
                val skinWeight=skin[i]+(skin[i+1]-skin[i])*(h-i)
                val factor=max(0.0,saturation+vibrance*(1-min(1.0,c/.3))*skinWeight)
                rgb=gamut(lab.copy(a=lab.a*factor,b=lab.b*factor).rgb())
            }
            fun channel(v: Double) = encoded[(v.coerceIn(0.0,1.0)*65536).roundToInt()]
            return (pixel and 0xff000000.toInt()) or (channel(rgb.r) shl 16) or (channel(rgb.g) shl 8) or channel(rgb.b)
        }
    }

    internal fun apply(src:Bitmap,a:BasicAdjust,reuse:Boolean,prepared:Guide?=null,top:Int=0,operator:Operator?=null):Bitmap {
        if (a.isNeutral) return src
        if(prepared!=null)require(src.width==prepared.sourceWidth&&top>=0&&top+src.height<=prepared.sourceHeight)
        val op=operator?:RapidPreviewLab.measure("p5-guide-prepare"){
            Operator(a,if(prepared==null)src else null,prepared,
                exactFast=RapidPreviewLab.review04ExactGuide&&needsGuide(a))
        }
        val parallel=RapidPreviewLab.measure("p5-guide-parallel-attempt"){P5ExactRawRows.apply(src,reuse,top,op::pixel)}
        if(parallel!=null){
            RapidPreviewLab.record("p5-guide-parallel-used",0)
            return parallel
        }
        var x=0;var y=top
        return RapidPreviewLab.measure("p5-guide-pixel-serial"){ColorPipeline.transform(src,reuse) {
            val result=op.pixel(it,x,y)
            if(++x==src.width) { x=0; y++ }
            result
        }}
    }
}
