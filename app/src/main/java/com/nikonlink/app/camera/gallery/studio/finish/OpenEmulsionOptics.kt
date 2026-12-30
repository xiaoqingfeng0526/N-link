// SPDX-License-Identifier: MPL-2.0
// Adapted for N-Link from OpenEmulsion 339c6bb006281d51f06ee4e9d204368b3b2c14c7:
// ofx/src/BloomConfig.h, BloomMath.h, BloomBlur.h, HalationConfig.h, HalationMath.h, HalationBlur.h.
// Grid and composition domains are documented in P0-Masks/SOURCES.md; no film profile is ported.
package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

internal object OpenEmulsionOptics {
    private val linear=FloatArray(256){decode(it/255f)}
    private val display=IntArray(65537){(encode(it/65536f)*255).roundToInt().coerceIn(0,255)}
    private fun decode(v:Float)=if(v<=.04045f)v/12.92f else ((v+.055f)/1.055f).pow(2.4f)
    private fun encode(v:Float)=if(v<=.0031308f)v*12.92f else 1.055f*v.pow(1f/2.4f)-.055f
    private fun s(a:Float,b:Float,x:Float):Float {
        val u=((x-a)/(b-a)).coerceIn(0f,1f)
        return u*u*(3f-2f*u)
    }
    private class Grid(val w:Int,val h:Int,val step:Int,val sigmas:FloatArray) {
        val cols=(w+step-1)/step;val rows=(h+step-1)/step
        val fields=Array(sigmas.size){FloatArray(cols*rows)}
        fun finish(checkpoint:()->Unit) {
            for(c in sigmas.indices) {
                val g=fields[c]
                val sigma=max(.5f,sigmas[c]);val rad=ceil(3*sigma).toInt()
                val k=FloatArray(rad*2+1){val i=it-rad;exp(-.5f*i*i/(sigma*sigma))}
                val sum=k.sum()
                for(i in k.indices)k[i]/=sum
                val xy=FloatArray(g.size)
                for(y in 0 until rows){
                    checkpoint()
                    for(x in 0 until cols){
                        val n=min(step,w-x*step)*min(step,h-y*step)
                        g[y*cols+x]/=n
                    }
                }
                for(y in 0 until rows){
                    checkpoint()
                    for(x in 0 until cols){
                        var sum=0f
                        for(i in -rad..rad)sum+=g[y*cols+(x+i).coerceIn(0,cols-1)]*k[i+rad]
                        xy[y*cols+x]=sum
                    }
                }
                for(y in 0 until rows){
                    checkpoint()
                    for(x in 0 until cols){
                        var sum=0f
                        for(i in -rad..rad)sum+=xy[(y+i).coerceIn(0,rows-1)*cols+x]*k[i+rad]
                        g[y*cols+x]=sum
                    }
                }
            }
        }
        fun sample(c:Int,x:Int,y:Int):Float{
            val fx=((x-(step-1)*.5f)/step).coerceIn(0f,(cols-1).toFloat())
            val fy=((y-(step-1)*.5f)/step).coerceIn(0f,(rows-1).toFloat())
            val x0=fx.toInt();val x1=min(x0+1,cols-1);val y0=fy.toInt();val y1=min(y0+1,rows-1)
            val a=fields[c]
            val top=a[y0*cols+x0]+(a[y0*cols+x1]-a[y0*cols+x0])*(fx-x0)
            val bottom=a[y1*cols+x0]+(a[y1*cols+x1]-a[y1*cols+x0])*(fx-x0)
            return top+(bottom-top)*(fy-y0)
        }
    }
    internal class Field(private val w:Int,private val h:Int,private val settings:DevelopFinish){
        // OpenEmulsion 1080-height scaling, solver defaults from HalationTests.cpp:71–83.
        private val resolution=max(h/1080f,.125f)
        private val bloomStep=(4*resolution.roundToInt()).coerceIn(4,32)
        private val haloStep=(2*resolution.roundToInt()).coerceIn(2,16)
        private val b=if(settings.bloom>0)Grid(w,h,bloomStep,FloatArray(3){max(.5f,(1.5f+5f)*resolution*4/bloomStep)})else null
        private val a=if(settings.halation>0)Grid(w,h,haloStep,floatArrayOf(3f*resolution*2/haloStep,6.5f*resolution*2/haloStep))else null
        private val bLow=decode(.65f)
        private val normal=.291827f/(.55f*.2126f+.24f*.7152f+.045f*.0722f)
        private var ingested=0
        private var ready=false
        init{require(w in 1..12000&&h in 1..12000&&(b!=null||a!=null))}
        private fun key(r:Float,g:Float,b:Float):Float=s(.48f,1f,maxOf(r,g,b,1.20f*(.2126f*r+.7152f*g+.0722f*b)))
        fun feed(src:IntArray,begin:Int,count:Int){
            check(!ready&&begin==ingested&&src.size>=w*count&&begin+count<=h)
            for(y in begin until begin+count)for(x in 0 until w){
                val p=src[(y-begin)*w+x]
                val r=linear[p ushr 16 and 255];val g=linear[p ushr 8 and 255];val blue=linear[p and 255]
                if(b!=null){
                    val peak=maxOf(r,g,blue)
                    val weight=s(bLow,1f,peak)/(1+peak)
                    val i=(y/b.step)*b.cols+x/b.step
                    b.fields[0][i]+=r*weight;b.fields[1][i]+=g*weight;b.fields[2][i]+=blue*weight
                }
                if(a!=null){
                    val i=(y/a.step)*a.cols+x/a.step
                    val k=key(r,g,blue)
                    a.fields[0][i]+=k;a.fields[1][i]+=k
                }
            }
            ingested+=count
        }
        fun finish(checkpoint:()->Unit){
            check(!ready&&ingested==h)
            b?.finish(checkpoint);a?.finish(checkpoint);ready=true
        }
        /** Exact existing output-space field samples; convolution setup stays on CPU. */
        internal fun gpuField():FloatArray {
            check(ready)
            val count=12+linear.size+display.size+(a?.fields?.sumOf{it.size}?:0)+(b?.fields?.sumOf{it.size}?:0)
            val p=FloatArray(count)
            p[0]=settings.halation/50f;p[1]=settings.bloom/50f*.35f;p[2]=normal
            p[3]=(a?.cols?:0).toFloat();p[4]=(a?.rows?:0).toFloat();p[5]=(a?.step?:0).toFloat()
            p[6]=(b?.cols?:0).toFloat();p[7]=(b?.rows?:0).toFloat();p[8]=(b?.step?:0).toFloat()
            linear.copyInto(p,12)
            for(i in display.indices)p[12+256+i]=display[i].toFloat()
            var off=12+256+display.size
            a?.fields?.forEach{it.copyInto(p,off);off+=it.size}
            b?.fields?.forEach{it.copyInto(p,off);off+=it.size}
            check(off==p.size)
            return p
        }
        internal val needsReference get()=a!=null
        fun row(pixels:IntArray,source:IntArray,y0:Int){
            check(ready&&pixels.size==source.size&&pixels.size%w==0&&y0+pixels.size/w<=h)
            for(i in pixels.indices){
                val p=pixels[i];val x=i%w;val y=y0+i/w
                val r=linear[p ushr 16 and 255];val g=linear[p ushr 8 and 255];val blue=linear[p and 255]
                var rr=r;var gg=g;var bb=blue
                if(a!=null) {
                    val q=source[i];val center=key(linear[q ushr 16 and 255],linear[q ushr 8 and 255],linear[q and 255])
                    val amount=settings.halation/50f
                    val signal=(max(0f,a.sample(0,x,y)-center*.20f)*1.45f+max(0f,a.sample(1,x,y)-center*.08f)*.85f)*amount
                    rr+=signal*.55f*normal;gg+=signal*.24f*normal;bb+=signal*.045f*normal
                }
                if(b!=null){
                    val scale=settings.bloom/50f*.35f*(1-.8f*s(.25f,1f,maxOf(rr,gg,bb)))
                    rr+=b.sample(0,x,y)*scale;gg+=b.sample(1,x,y)*scale;bb+=b.sample(2,x,y)*scale
                }
                if(rr==r&&gg==g&&bb==blue)continue
                fun e(x:Float)=display[(x.coerceIn(0f,1f)*65536).roundToInt()]
                pixels[i]=(p and 0xff000000.toInt()) or (e(rr) shl 16) or (e(gg) shl 8) or e(bb)
            }
        }
    }
    fun process(guide:Bitmap,color:Bitmap,settings:DevelopFinish):Bitmap {
        if(!settings.optical)return color
        val w=color.width;val h=color.height
        val exact=if(guide.width==w&&guide.height==h)guide else Bitmap.createScaledBitmap(guide,w,h,true)
        val output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val g=IntArray(w);val c=IntArray(w)
        fun cancel(){if(Thread.currentThread().isInterrupted) throw InterruptedException()}
        try{
            val field=Field(w,h,settings)
            for(y in 0 until h){cancel();exact.getPixels(g,0,w,0,y,w,1);field.feed(g,y,1)}
            field.finish(::cancel)
            for(y in 0 until h){
                cancel();exact.getPixels(g,0,w,0,y,w,1);color.getPixels(c,0,w,0,y,w,1)
                field.row(c,g,y);output.setPixels(c,0,w,0,y,w,1)
            }
            return output
        }catch(t:Throwable){output.recycle();throw t}
        finally{if(exact!==guide)exact.recycle()}
    }
}

