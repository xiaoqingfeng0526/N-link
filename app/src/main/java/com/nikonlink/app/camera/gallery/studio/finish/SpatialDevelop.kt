package com.nikonlink.app.camera.gallery.studio.finish

import android.content.res.AssetManager
import android.graphics.Bitmap
import androidx.annotation.Keep
import java.io.DataInputStream
import java.lang.ref.SoftReference
import kotlin.math.*

data class DevelopDetail(val dehaze: Float=0f, val clarity: Float=0f, val texture: Float=0f,
                         val sharpness: Float=0f, val denoise: Float=0f, val colorNoise: Float=0f) {
    init {
        require(listOf(dehaze,clarity,texture).all { it.isFinite() && it in -100f..100f })
        require(listOf(sharpness,denoise,colorNoise).all { it.isFinite() && it in 0f..100f })
    }
    val neutral get()=this==DevelopDetail()
    fun margin(short: Int, detailScale: Float): Int {
        var m=0.0
        if (denoise>0 || colorNoise>0) m+=5
        if (clarity!=0f) m+=4*max(1.0,short/90.0)
        if (texture!=0f) m+=4*3.5*max(.65,short/800.0)
        if (sharpness>0) m+=4*max(.45,detailScale.toDouble())
        return if(m==0.0) 0 else ceil(m).toInt()+4
    }
}
data class DevelopFinish(val vignette: Float=0f, val midpoint: Float=50f, val feather: Float=70f,
                         val grain: Float=0f,val grainSize: Float=30f,val highlightProtection:Float=0f,val bloom:Float=0f,val halation:Float=0f) {
    init { require(vignette.isFinite()&&vignette in -100f..100f)
        require(listOf(midpoint,feather,grain,grainSize,highlightProtection,bloom,halation).all { it.isFinite()&&it in 0f..100f }) }
    val optical get()=bloom!=0f||halation!=0f
    val neutral get()=vignette==0f&&grain==0f
}

@Keep
internal object SpatialNative {
    val available = try { System.loadLibrary("nlinkspatial"); true } catch (_:UnsatisfiedLinkError) { false }
    external fun atmosphere(pixels:IntArray,w:Int,h:Int,amount:Float):FloatArray
    external fun neighborhood(pixels:IntArray,w:Int,h:Int,fullw:Int,fullh:Int,gx:Int,gy:Int,
        x0:Int,y0:Int,ow:Int,oh:Int,denoise:Float,colorNoise:Float,dehaze:Float,clarity:Float,
        texture:Float,sharpness:Float,detailScale:Float,atmosphere:FloatArray?):IntArray
    external fun openExportGpu(forceFailure:Boolean):Long
    external fun closeExportGpu(token:Long):LongArray
    external fun neighborhoodTimed(token:Long,pixels:IntArray,w:Int,h:Int,fullw:Int,fullh:Int,gx:Int,gy:Int,
        x0:Int,y0:Int,ow:Int,oh:Int,denoise:Float,colorNoise:Float,dehaze:Float,clarity:Float,texture:Float,
        sharpness:Float,detailScale:Float,stats:LongArray):IntArray
    external fun neighborhoodGpu(token:Long,pixels:IntArray,w:Int,h:Int,fullw:Int,fullh:Int,gx:Int,gy:Int,
        x0:Int,y0:Int,ow:Int,oh:Int,denoise:Float,colorNoise:Float,dehaze:Float,clarity:Float,
        texture:Float,sharpness:Float,detailScale:Float):IntArray
}

/** Lumen RAW spatial_details, spatial_margin and finishing (MIT, ebe7a8a). */
internal object SpatialDevelop {
    @Volatile private var assets:AssetManager?=null
    @Volatile private var cached=SoftReference<FloatArray>(null)
    fun register(manager: AssetManager) { assets=manager }
    @Synchronized private fun noise(count:Int):FloatArray {
        cached.get()?.takeIf { it.size>=count }?.let { return it }
        val a=requireNotNull(assets) { "颗粒参考数据未初始化" }
        return FloatArray(count).also { x ->
            a.open("lumen/grain-seed17031.f32le").buffered(65536).use { inStream ->
                DataInputStream(inStream).use { input ->
                    for(i in x.indices) x[i]=Float.fromBits(Integer.reverseBytes(input.readInt()))
                }
            }
            cached=SoftReference(x)
        }
    }
    fun details(source:Bitmap, value:DevelopDetail, reuse:Boolean, detailScale:Float=1f):Bitmap {
        if (value.neutral) return source
        require(SpatialNative.available) { "此平台没有装入 OpenCV 细节滤波模块" }
        val w=source.width; val h=source.height
        val low=if(value.dehaze>0) {
            val ratio=minOf(1.0,900.0/max(w,h))
            val tiny=Bitmap.createScaledBitmap(source,round(w*ratio).toInt().coerceAtLeast(1),
                round(h*ratio).toInt().coerceAtLeast(1),true)
            try {
                val q=IntArray(tiny.width*tiny.height)
                tiny.getPixels(q,0,tiny.width,0,0,tiny.width,tiny.height)
                SpatialNative.atmosphere(q,tiny.width,tiny.height,value.dehaze)
            } finally { if(tiny!==source) tiny.recycle() }
        } else null
        val out=if (reuse&&source.isMutable) source else Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val inplace=out===source
        val margin=value.margin(min(w,h),detailScale)
        var previous=IntArray(0)
        var previousStart=0
        val blockH=96
        val blockW=512
        try {
            for (y in 0 until h step blockH) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val end=min(y+blockH,h)
                val output=IntArray(w*(end-y))
                val top=max(y-margin,0)
                val bottom=min(end+margin,h)
                fun read(data:IntArray,stride:Int,x:Int,start:Int,width:Int,height:Int) {
                    for(row in 0 until height) {
                        val gy=start+row
                        if(inplace&&gy<y) {
                            val from=(gy-previousStart)*w+x
                            previous.copyInto(data,row*stride,from,from+width)
                        } else source.getPixels(data,row*stride,stride,x,gy,width,1)
                    }
                }
                // Preserve the unprocessed halo across in-place tile-row commits.
                val nextStart=max(0,end-margin)
                val saved=if(inplace&&margin>0&&end<h) IntArray(w*(end-nextStart)).also {
                    read(it,w,0,nextStart,w,end-nextStart)
                } else IntArray(0)
                for(x in 0 until w step blockW) {
                    val right=min(w,x+blockW)
                    val left=max(0,x-margin)
                    val paddedRight=min(w,right+margin)
                    val tw=paddedRight-left
                    val th=bottom-top
                    val argb=IntArray(tw*th)
                    read(argb,tw,left,top,tw,th)
                    val tile=SpatialNative.neighborhood(argb,tw,th,w,h,left,top,x-left,y-top,right-x,end-y,
                        value.denoise,value.colorNoise,value.dehaze,value.clarity,value.texture,value.sharpness,detailScale,low)
                    val width=right-x
                    for(r in 0 until end-y) tile.copyInto(output,r*w+x,r*width,(r+1)*width)
                }
                out.setPixels(output,0,w,0,y,w,end-y)
                previous=saved
                previousStart=nextStart
            }
            return out
        } catch(t:Throwable) {
            if(out!==source) out.recycle()
            throw t
        }
    }

    private class Field(val width:Int,val height:Int,val v:DevelopFinish,val crop:PhotoCrop,grid23:GrainGrid23?=null) {
        private val cx=(crop.left+crop.right)/2.0
        private val cy=(crop.top+crop.bottom)/2.0
        private val cw=max((crop.right-crop.left)/2.0,.001)
        private val ch=max((crop.bottom-crop.top)/2.0,.001)
        private val xx=DoubleArray(width) { ((it.toDouble()/max(width-1,1)-cx)/cw).let { n -> n*n } }
        private val yy=DoubleArray(height) { ((it.toDouble()/max(height-1,1)-cy)/ch).let { n -> n*n } }
        private val mid=.05+v.midpoint/100*.75
        private val feather=.08+v.feather/100*.72
        private val cells=(1600/(1+v.grainSize/20)).toInt()
        private val gw=grid23?.width ?: round(cells*width.toDouble()/max(width,height)).toInt().coerceAtLeast(4)
        private val gh=grid23?.height ?: round(cells*height.toDouble()/max(width,height)).toInt().coerceAtLeast(4)
        private val grain=if(v.grain>0) noise(gw*gh) else null
        private val grainX=DoubleArray(width){((it+.5)*gw/width-.5).coerceIn(0.0,gw-1.0)}
        private val grainY=DoubleArray(height){((it+.5)*gh/height-.5).coerceIn(0.0,gh-1.0)}
        private fun sample(x:Int,y:Int):Double {
            val values=grain ?: return 0.0
            val nx=grainX[x]; val ny=grainY[y]
            val ix=nx.toInt(); val iy=ny.toInt(); val x2=min(ix+1,gw-1); val y2=min(iy+1,gh-1)
            val fx=nx-ix; val fy=ny-iy
            return (1-fy)*((1-fx)*values[iy*gw+ix]+fx*values[iy*gw+x2])+
                fy*((1-fx)*values[y2*gw+ix]+fx*values[y2*gw+x2])
        }
        fun pixel(code:Int,x:Int,y:Int):Int {
            var r=(code ushr 16 and 255)/255.0; var g=(code ushr 8 and 255)/255.0; var b=(code and 255)/255.0
            if(v.vignette!=0f) {
                val r0=sqrt(xx[x]+yy[y])/1.41421356
                val t=((r0-mid)/feather).coerceIn(0.0,1.0)
                val edge=t*t*(3-2*t)
                if(v.vignette<0) {
                    val s=2.0.pow(edge*v.vignette/55)
                    if(v.highlightProtection==0f){r*=s;g*=s;b*=s}
                    else {
                        // LightCraft 265248c finish.rs:510–514, MIT. Apply its linear
                        // light protection to the existing Lumen falloff/darkened base.
                        // Linear sRGB Y and linear Rec.2020 Y describe the same luminance.
                        fun lin(t:Double)=if(t<=.04045)t/12.92 else ((t+.055)/1.055).pow(2.4)
                        fun enc(t:Double)=if(t<=.0031308)t*12.92 else 1.055*t.pow(1/2.4)-.055
                        val l=.2126*lin(r)+.7152*lin(g)+.0722*lin(b)
                        val x=((l-.4)/.6).coerceIn(0.0,1.0)
                        if(x==0.0){r*=s;g*=s;b*=s}
                        else {
                            val keep=x*x*(3-2*x)*v.highlightProtection/100.0
                            fun protected(t:Double)=enc(lin(t*s)*(1-keep)+lin(t)*keep)
                            r=protected(r);g=protected(g);b=protected(b)
                        }
                    }
                } else {
                    val s=edge*v.vignette/170; r+=(1-r)*s;g+=(1-g)*s;b+=(1-b)*s
                }
            }
            if(grain!=null) {
                val lum=(r+g+b)/3.0
                val strength=sample(x,y)*(.35+.65*4*lum*(1-lum))*v.grain/2200
                r+=strength;g+=strength;b+=strength
            }
            fun q(a:Double)=(a.coerceIn(0.0,1.0)*255).roundToInt()
            return (code and (255 shl 24)) or (q(r) shl 16) or(q(g) shl 8) or q(b)
        }
    }
    internal data class GpuFinishing(val params:FloatArray,val field:FloatArray)
    /** Identical seeded grain lattice as CPU Field; only the final sampler runs on GPU. */
    internal fun gpuFinishing(w:Int,h:Int,v:DevelopFinish,crop:PhotoCrop):GpuFinishing {
        val cells=(1600/(1+v.grainSize/20)).toInt()
        val gw=round(cells*w.toDouble()/max(w,h)).toInt().coerceAtLeast(4)
        val gh=round(cells*h.toDouble()/max(w,h)).toInt().coerceAtLeast(4)
        val data=if(v.grain>0f)noise(gw*gh).copyOf(gw*gh) else FloatArray(0)
        return GpuFinishing(floatArrayOf(v.vignette,(.05+v.midpoint/100*.75).toFloat(),
            (.08+v.feather/100*.72).toFloat(),v.grain,v.highlightProtection,
            ((crop.left+crop.right)/2.0).toFloat(),((crop.top+crop.bottom)/2.0).toFloat(),
            max((crop.right-crop.left)/2.0,.001).toFloat(),max((crop.bottom-crop.top)/2.0,.001).toFloat(),
            gw.toFloat(),gh.toFloat()),data)
    }
    internal fun finishRows(width:Int,height:Int,value:DevelopFinish,crop:PhotoCrop): (IntArray,Int) -> Unit {
        if(value.neutral) return { _,_ -> }
        val field=Field(width,height,value,crop)
        return { pixels,y0 ->
            for(i in pixels.indices) pixels[i]=field.pixel(pixels[i],i%width,y0+i/width)
        }
    }

    fun finishing(source:Bitmap, value:DevelopFinish,crop:PhotoCrop,reuse:Boolean,grid23:GrainGrid23?=null):Bitmap {
        if(value.neutral) return source
        val w=source.width; val h=source.height
        val field=Field(w,h,value,crop,grid23)
        val output=if(reuse&&source.isMutable) source else Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try {
            val row=IntArray(w)
            for(y in 0 until h) {
                if(Thread.currentThread().isInterrupted) throw InterruptedException()
                source.getPixels(row,0,w,0,y,w,1)
                for(x in row.indices) row[x]=field.pixel(row[x],x,y)
                output.setPixels(row,0,w,0,y,w,1)
            }
            return output
        } catch(t:Throwable) {
            if(output!==source) output.recycle()
            throw t
        }
    }
}