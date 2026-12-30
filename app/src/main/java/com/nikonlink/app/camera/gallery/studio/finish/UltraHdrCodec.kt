package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Gainmap
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import kotlin.math.*

/** The highlight shoulder component from RAWmakase a5d2db7, MIT, hdr_highlights.rs.
 * Neutral is an exact identity; this never lifts a sensor white inferred from an SDR JPEG.
 */
internal data class HdrHighlight(val sensorWhiteStops:Float) {
    init { require(sensorWhiteStops.isFinite()) }
    private val ceiling=sensorWhiteStops-.1f
    private val knee=sensorWhiteStops-1.5f
    private val start=knee-1f
    fun lift(own:Float,slider:Float,unit:Float):Float {
        val s=slider.coerceIn(0f,1f)
        if(s==0f||unit<=0f)return s*unit
        if(own>=knee)return shape(own,s,unit,1f)
        val rule=s*unit
        if(own<=start&&rule<=.5f*(knee-own))return rule
        val room=knee+shape(knee,s,unit,1f)-own
        val x=min(rule/room,100f)
        val held=if(x<=.5f)rule else {
            val x4=x*x*x*x;val x8=x4*x4
            room*x/(1f+x8*x8).pow(.0625f)
        }
        if(own<=start)return held
        val t=min(own-start,1f);val w=t*t*(3f-2f*t)
        return held+w*(max(shape(own,s,unit,w),held)-held)
    }
    private fun shape(own:Float,s:Float,unit:Float,w:Float):Float {
        val room=max(ceiling-own,0f)
        if(room<1e-4f)return 0f
        return room*min(s.pow(1f-.2f*w)*1.1f*unit/room,10f).let(::tanh)
    }
}

/** Optical code and preview colors remain untouched. This is the pre-SDR instrumentation adapter. */
internal object HdrLinearEvidence {
    data class Range(val count:Int,val overWhite:Int,val maximum:Double,val percentOver:Double)
    fun of(rgb:FloatArray, gainR:Double=1.0,gainG:Double=1.0,gainB:Double=1.0):Range {
        require(rgb.isNotEmpty()&&rgb.size%3==0)
        var n=0;var above=0;var max=Double.NEGATIVE_INFINITY
        for(i in rgb.indices step 3){
            val intensity=maxOf(rgb[i]*gainR,rgb[i+1]*gainG,rgb[i+2]*gainB)
            if(!intensity.isFinite())continue
            n++;if(intensity>1.0)above++;max=maxOf(intensity,max)
        }
        return Range(n,above,max, if(n>0)100.0*above/n else 0.0)
    }
}

/** API 34 implementation of the platform's Gainmap contract. The SDR proxy JPEG is never
 * mislabeled: encode requires an actual alternate linear master with extended pixels. */
@RequiresApi(34)
internal object UltraHdrCodec {
    val supported get()=Build.VERSION.SDK_INT>=34
    private const val EPS=1f/64
    private val sRgb=FloatArray(256){val f=it/255f;if(f<=.04045f) f/12.92f else ((f+.055f)/1.055f).pow(2.4f)}
    data class Master(val width:Int,val height:Int,val linear:FloatArray){
        init {require(width in 1..2560&&height in 1..2560&&linear.size==width*height*3)}
    }
    data class Meta(val width:Int,val height:Int,val mapW:Int,val mapH:Int,val min:FloatArray,val max:FloatArray,
        val gamma:FloatArray,val ratio:Float)
    fun inspect(b:Bitmap):Meta? = b.gainmap?.let { g ->
        val p=g.gainmapContents
        Meta(b.width,b.height,p.width,p.height,g.ratioMin,g.ratioMax,g.gamma,g.displayRatioForFullHdr)
    }

    /** Decodes to the source's normalized sRGB linear frame only when primaries are sRGB.
     * Other source primaries need the alternate RGB conversion, not a silently wrong gainmap. */
    fun read(b:Bitmap,checkpoint:()->Unit={}):Master? {
        val g=b.gainmap?:return null
        if(b.colorSpace?.isSrgb!=true||b.width>2560||b.height>2560)return null
        val gb=g.gainmapContents
        if(gb.width !in 1..4096||gb.height !in 1..4096)return null
        val mono=gb.config==Bitmap.Config.ALPHA_8
        val a=IntArray(gb.width*gb.height)
        gb.getPixels(a,0,gb.width,0,0,gb.width,gb.height)
        val r=IntArray(b.width)
        val result=FloatArray(b.width*b.height*3)
        val lo=g.ratioMin.map { log2(it) };val hi=g.ratioMax.map {log2(it)}
        val gamma=g.gamma
        val es=g.epsilonSdr;val eh=g.epsilonHdr
        if(lo.any{!it.isFinite()||abs(it)>16}||hi.any{!it.isFinite()||abs(it)>16}||
            gamma.any{!it.isFinite()||it<=0||it>16}||es.any{!it.isFinite()||it !in 0f..1f}||
            eh.any{!it.isFinite()||it !in 0f..1f})return null
        val table=Array(3){ch->FloatArray(256){ i->2f.pow(lo[ch]+(hi[ch]-lo[ch])*(i/255f).pow(gamma[ch])) }}
        val shifts=intArrayOf(16,8,0)
        fun mapCode(x:Int,y:Int,ch:Int):Float {
            val ax=((x+.5f)*gb.width/b.width-.5f).coerceIn(0f,(gb.width-1).toFloat())
            val ay=((y+.5f)*gb.height/b.height-.5f).coerceIn(0f,(gb.height-1).toFloat())
            val x0=ax.toInt();val x1=min(x0+1,gb.width-1);val y0=ay.toInt();val y1=min(y0+1,gb.height-1)
            val shift=if(mono)24 else shifts[ch]
            fun code(xx:Int,yy:Int)=a[yy*gb.width+xx] ushr shift and 255
            fun mix(u:Float,v:Float,f:Float)=u+(v-u)*f
            return mix(mix(code(x0,y0).toFloat(),code(x1,y0).toFloat(),ax-x0),
                mix(code(x0,y1).toFloat(),code(x1,y1).toFloat(),ax-x0),ay-y0)
        }
        for(y in 0 until b.height){
            checkpoint()
            b.getPixels(r,0,b.width,0,y,b.width,1)
            for(x in r.indices)for(c in 0..2){
                val m=mapCode(x,y,c);val p=m.toInt();val k=if(m==p.toFloat())table[c][p]
                    else 2f.pow(lo[c]+(hi[c]-lo[c])*(m/255f).pow(gamma[c]))
                result[(y*b.width+x)*3+c]=max(0f,(sRgb[r[x] ushr shifts[c] and 255]+es[c])*k-eh[c])
            }
        }
        return Master(b.width,b.height,result)
    }

    /** Pair aligned masters in linear sRGB. Gain is derived, never synthetically boosted.
     * For the codec proof use a full-resolution map to avoid approximating a measured boundary. */
    fun attach(sdr:Bitmap,hdr:Master,checkpoint:()->Unit={}):Meta? {
        require(sdr.width==hdr.width&&sdr.height==hdr.height&&sdr.colorSpace?.isSrgb==true)
        val stats=HdrLinearEvidence.of(hdr.linear)
        // A region of real extended pixels, not a math epsilon or solitary color-rounding outlier.
        if(stats.overWhite<max(8,stats.count/100000)||stats.maximum<1.01)return null
        val low=FloatArray(3){Float.POSITIVE_INFINITY};val high=FloatArray(3){Float.NEGATIVE_INFINITY}
        val row=IntArray(sdr.width);val shifts=intArrayOf(16,8,0)
        fun stop(p:Int,i:Int,c:Int):Float {
            val b=sRgb[p ushr shifts[c] and 255]
            val h=hdr.linear[i+c].coerceAtLeast(0f)
            require(h.isFinite())
            return log2((h+EPS)/(b+EPS)).coerceIn(-8f,8f)
        }
        for(y in 0 until sdr.height){
            checkpoint();sdr.getPixels(row,0,row.size,0,y,row.size,1)
            for(x in row.indices)for(c in 0..2){
                val v=stop(row[x],(y*row.size+x)*3,c)
                low[c]=min(low[c],v);high[c]=max(high[c],v)
            }
        }
        val pixels=Bitmap.createBitmap(sdr.width,sdr.height,Bitmap.Config.ARGB_8888)
        try{
            for(y in 0 until sdr.height){
                checkpoint();sdr.getPixels(row,0,row.size,0,y,row.size,1)
                for(x in row.indices){
                    var p=0xff000000.toInt()
                    for(c in 0..2){
                        val v=stop(row[x],(y*row.size+x)*3,c)
                        val q=if(high[c]-low[c]<1e-7f)0 else ((v-low[c])/(high[c]-low[c])*255).roundToInt().coerceIn(0,255)
                        p=p or (q shl shifts[c])
                    }
                    row[x]=p
                }
                pixels.setPixels(row,0,row.size,0,y,row.size,1)
            }
            sdr.gainmap=Gainmap(pixels).apply {
                setGamma(1f,1f,1f);setEpsilonSdr(EPS,EPS,EPS);setEpsilonHdr(EPS,EPS,EPS)
                setRatioMin(2f.pow(low[0]),2f.pow(low[1]),2f.pow(low[2]))
                setRatioMax(2f.pow(high[0]),2f.pow(high[1]),2f.pow(high[2]))
                setMinDisplayRatioForHdrTransition(1f)
                displayRatioForFullHdr=stats.maximum.toFloat().coerceIn(1.01f,16f)
            }
            return inspect(sdr)
        }catch(t:Throwable){pixels.recycle();throw t}
    }
    fun encodeVerified(base:Bitmap,file:File,quality:Int):Meta {
        val before=requireNotNull(inspect(base)){"没有可发布的 HDR 增益图"}
        try {
            check(file.outputStream().use{base.compress(Bitmap.CompressFormat.JPEG,quality.coerceIn(1,100),it)})
            val decoded=checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
            try {
                val after=requireNotNull(inspect(decoded)){"系统 JPEG 编码没有保留增益图"}
                check(before.width==after.width&&before.height==after.height&&after.mapW>0&&after.mapH>0)
                return after
            }finally{decoded.recycle()}
        }catch(t:Throwable){file.delete();throw t}
    }
}
