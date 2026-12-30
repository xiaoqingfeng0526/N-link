package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

/** Lumen RAW lens.py _sample, fill_zoom and remap in linear working sRGB, MIT ebe7a8a. */
internal object LensWarp {
    private val linear=DoubleArray(256) {
        val v=it/255.0
        if(v<=.04045) v/12.92 else ((v+.055)/1.055).pow(2.4)
    }
    private val encoded=IntArray(65537) {
        val v=it/65536.0
        ((if(v<=.0031308) v*12.92 else 1.055*v.pow(1/2.4)-.055)*255).roundToInt()
    }
    private val weights=Array(32){ n ->
        val d=n/32.0;val a=-.75
        fun p(x:Double):Double {val t=abs(x);return if(t<=1) ((a+2)*t-(a+3))*t*t+1
            else if(t<2) ((a*t-5*a)*t+8*a)*t-4*a else 0.0}
        DoubleArray(4){ p(it-1.0-d) }
    }
    internal class Map(
        private val p:OpticsCalibration,private val option:OpticsChoice,val width:Int,val height:Int,
    ) {
        private val distortion=p.distortion?.takeIf {option.distortion>0}?.map{it*option.distortion/100}
        private val tca=p.chromatic?.takeIf{option.chromatic}
        private val v=p.vignette?.takeIf{option.vignette>0}
        private val radius=hypot(width.toDouble(),height.toDouble())/2
        private val cx=(width-1)*.5+p.cx*min(width,height)*.5
        private val cy=(height-1)*.5+p.cy*min(width,height)*.5
        val geometric=distortion!=null||tca!=null
        val neutral=!geometric&&v==null
        val zoom=fill()
        fun coords(x:Double,y:Double,out:DoubleArray,ratio:Double=zoom) {
            var u=(x-cx)*ratio/radius
            var b=(y-cy)*ratio/radius
            var rho=hypot(u,b)
            distortion?.let { c ->
                val k=1+rho*(c[0]+rho*(c[1]+rho*(c[2]+rho*c[3])))
                u*=k;b*=k;rho*=abs(k)
            }
            out[2]=cx+u*radius;out[3]=cy+b*radius
            if(tca==null) {
                out[0]=out[2];out[1]=out[3];out[4]=out[2];out[5]=out[3]
            } else {
                fun scale(c:List<Double>)=(c[0]+rho*(c[1]+rho*c[2]))*radius
                val r=scale(tca[0]);val z=scale(tca[1])
                out[0]=cx+u*r;out[1]=cy+b*r;out[4]=cx+u*z;out[5]=cy+b*z
            }
            out[6]=if(v==null) 1.0 else {
                val r=rho*rho
                max(.05,1+r*(v[0]+r*(v[1]+r*v[2]))).pow(-option.vignette/100.0)
            }
        }
        private fun fill():Double {
            if(!geometric)return 1.0
            val tmp=DoubleArray(7)
            fun inside(z:Double):Boolean {
                fun test(x:Double,y:Double):Boolean {
                    coords(x,y,tmp,z)
                    return (0..2).all { i -> tmp[2*i] in -.5..(width-.5) && tmp[2*i+1] in -.5..(height-.5) }
                }
                for(i in 0..128) {
                    val x=(width-1)*i/128.0; val y=(height-1)*i/128.0
                    if(!test(x,0.0)||!test(x,height-1.0)||!test(0.0,y)||!test(width-1.0,y))return false
                }
                return true
            }
            var low=.3;var high=2.0
            if(!inside(low))return low
            repeat(40) {
                val m=(low+high)/2
                if(inside(m))low=m else high=m
            }
            return low
        }
    }
    fun apply(src:Bitmap,terms:OpticsCalibration?,option:OpticsChoice):Bitmap {
        if(option.neutral)return src
        val profile=requireNotNull(terms){"此照片没有可确认的镜头校准"}
        val m=Map(profile,option,src.width,src.height)
        if(m.neutral)return src
        val w=src.width;val h=src.height
        val out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val scratch=DoubleArray(7)
        val tileW=448;val tileH=72
        fun channel(v:Double)=encoded[(v.coerceIn(0.0,1.0)*65536).roundToInt()]
        try {
            for(y0 in 0 until h step tileH){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                for(x0 in 0 until w step tileW) {
                    val pw=min(tileW,w-x0);val ph=min(tileH,h-y0)
                    val maps=FloatArray(pw*ph*7)
                    var left=w-1;var right=0;var top=h-1;var bottom=0
                    for(y in 0 until ph)for(x in 0 until pw) {
                        val p=(y*pw+x)*7
                        m.coords((x0+x).toDouble(),(y0+y).toDouble(),scratch)
                        for(c in 0..5) maps[p+c]=(round(scratch[c]*32)/32).toFloat()
                        maps[p+6]=scratch[6].toFloat()
                        for(c in 0..2) {
                            val sx=maps[p+2*c].toInt().coerceIn(0,w-1);val sy=maps[p+2*c+1].toInt().coerceIn(0,h-1)
                            left=min(left,sx);right=max(right,sx);top=min(top,sy);bottom=max(bottom,sy)
                        }
                    }
                    left=max(0,left-2);right=min(w-1,right+3);top=max(0,top-2);bottom=min(h-1,bottom+3)
                    val tw=right-left+1;val th=bottom-top+1
                    require(tw>0&&th>0&&tw.toLong()*th<=2_500_000) {"镜头校准块超出内存预算"}
                    val block=IntArray(tw*th)
                    src.getPixels(block,0,tw,left,top,tw,th)
                    fun at(x:Int,y:Int)=block[(y.coerceIn(0,h-1)-top)*tw+x.coerceIn(0,w-1)-left]
                    fun sample(x:Float,y:Float,shift:Int):Double {
                        val qx=(x*32).toInt();val qy=(y*32).toInt()
                        val xx=qx shr 5;val yy=qy shr 5
                        val cx=weights[qx and 31];val cy=weights[qy and 31]
                        var sum=0.0
                        for(i in 0..3) for(j in 0..3)
                            sum+=cx[j]*cy[i]*linear[at(xx+j-1,yy+i-1) ushr shift and 255]
                        return sum
                    }
                    val output=IntArray(pw*ph)
                    for(i in output.indices) {
                        val s=i*7
                        val p=at(maps[s+2].roundToInt(),maps[s+3].roundToInt())
                        val g=maps[s+6].toDouble()
                        fun apply(c:Int,shift:Int)=channel((if(m.geometric) sample(maps[s+2*c],maps[s+2*c+1],shift)
                            else linear[p ushr shift and 255])*g)
                        output[i]=(p and (255 shl 24)) or (apply(0,16) shl 16) or (apply(1,8) shl 8) or apply(2,0)
                    }
                    out.setPixels(output,0,pw,x0,y0,pw,ph)
                }
            }
            return out
        } catch(error:Throwable) {
            out.recycle()
            throw error
        }
    }
}