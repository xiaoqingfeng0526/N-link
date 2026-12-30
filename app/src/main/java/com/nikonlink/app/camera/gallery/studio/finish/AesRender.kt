
package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tanh

internal class AesCoefficients(
    val curves:FloatArray, val affine:FloatArray, val grid:FloatArray,
    val knots:Int=33, val depth:Int=8, val height:Int=16, val width:Int=16,
) {
    init {
        require(knots in 2..257&&width in 2..64&&height in 2..64&&depth in 2..32)
        require(curves.size==3*knots&&affine.size==12&&grid.size==12*depth*height*width)
        require(curves.all{it.isFinite()&&it in -0.00001f..1.00001f}&&affine.all{it.isFinite()}&&grid.all{it.isFinite()})
    }
}

/** Strict FP32-format CPU oracle. The original source supplies luminance, never the adjusted base. */
internal object AesRender {
    private val ln2=ln(2f)
    private fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
    private fun curve(a:AesCoefficients,c:Int,v:Float):Float {
        val coord=v.coerceIn(0f,1f)*(a.knots-1)
        val k=minOf(coord.toInt(),a.knots-2)
        val i=c*a.knots+k
        return lerp(a.curves[i],a.curves[i+1],coord-k)
    }
    private class Axis(val low:Int,val high:Int,val f:Float)
    private fun axis(q:Float,size:Int):Axis {
        val v=(q*size-.5f).coerceIn(0f,(size-1).toFloat())
        val i=floor(v).toInt()
        return Axis(i,minOf(i+1,size-1),v-i)
    }
    private fun coefficient(a:AesCoefficients,c:Int,x:Axis,y:Axis,z:Axis):Float {
        fun node(px:Int,py:Int,pz:Int)=a.grid[((c*a.depth+pz)*a.height+py)*a.width+px]
        fun row(iy:Int,iz:Int)=lerp(node(x.low,iy,iz),node(x.high,iy,iz),x.f)
        val pre=lerp(row(y.low,z.low),row(y.high,z.low),y.f)
        val post=lerp(row(y.low,z.high),row(y.high,z.high),y.f)
        return lerp(pre,post,z.f)
    }
    internal fun blend(src:Float,base:Float,local:Float,total:Float,regional:Float):Float =
        lerp(src,lerp(base,local,regional),total).coerceIn(0f,1f)

    internal fun sampleAbsolute(a:AesCoefficients,c:Int,x:Int,y:Int,w:Int,h:Int,luma:Float):Float =
        coefficient(a,c,axis((x+.5f)/w,a.width),axis((y+.5f)/h,a.height),axis(luma,a.depth))

    private fun diagonal(raw:Float,ev:Float)=exp(ln2*ev*tanh(raw))
    private fun q8(v:Float):Int=Math.rint((v.coerceIn(0f,1f)*255f).toDouble()).toInt()
    private class Global(a:AesCoefficients) {
        val m=FloatArray(12){i-> val x=tanh(a.affine[i]); when {
            i%4==3 -> .10f*x
            i%4==i/4 -> exp(ln2*2f*x)
            else -> .25f*x
        } }
    }
    private fun pixel(code:Int,a:AesCoefficients,g:Global,x:Axis,y:Axis,s:Float,l:Float,mask:Int=7,proposal:Int=0):Int {
        val r=(code ushr 16 and 255)/255f;val gr=(code ushr 8 and 255)/255f;val b=(code and 255)/255f
        val cr=curve(a,0,r);val cg=curve(a,1,gr);val cb=curve(a,2,b)
        val v=g.m
        val br=v[0]*cr+v[1]*cg+v[2]*cb+v[3]
        val bg=v[4]*cr+v[5]*cg+v[6]*cb+v[7]
        val bb=v[8]*cr+v[9]*cg+v[10]*cb+v[11]
        var rr=br;var gg=bg;var lb=bb
        if(l>0f){
            val z=axis((r*.2126f+gr*.7152f+b*.0722f),a.depth)
            fun c(i:Int)=coefficient(a,i,x,y,z)
            if((mask and 4)!=0)rr=lerp(br,diagonal(c(0),1.5f)*br+.20f*tanh(c(1))*bg+.20f*tanh(c(2))*bb+.12f*tanh(c(3)),l)
            if((mask and 2)!=0)gg=lerp(bg,.20f*tanh(c(4))*br+diagonal(c(5),1.5f)*bg+.20f*tanh(c(6))*bb+.12f*tanh(c(7)),l)
            if((mask and 1)!=0)lb=lerp(bb,.20f*tanh(c(8))*br+.20f*tanh(c(9))*bg+diagonal(c(10),1.5f)*bb+.12f*tanh(c(11)),l)
        }
        // Keep the complete global matrix even if only one local channel is at risk.
        val red=if((mask and 4)!=0)q8(lerp(r,rr,s)) shl 16 else proposal and 0xff0000
        val green=if((mask and 2)!=0)q8(lerp(gr,gg,s)) shl 8 else proposal and 0xff00
        val blue=if((mask and 1)!=0)q8(lerp(b,lb,s)) else proposal and 0xff
        return (code and 0xff000000.toInt()) or red or green or blue
    }
    internal class QuantizedBoundaryRepair(private val params:AesCoefficients,private val style:AesLook,
        left:Int,width:Int,private val fullH:Int, n:Int){
        private val columns=Array(n){axis((left+it+.5f)/width,params.width)}
        private val global=Global(params)
        private var row=-1
        private var yAxis:Axis?=null
        /** Risk79 uses alpha 9..15 for an opaque proposal. Zero needs the full FP32 oracle. */
        fun channels246(orig:Int,x:Int,y:Int,proposal:Int):Int{
            if(proposal==0 || orig ushr 24!=255)return pixelAt(orig,x,y)
            val tag=proposal ushr 24
            require(tag in 9..15)
            if(row!=y){row=y;yAxis=axis((y+.5f)/fullH,params.height)}
            return pixel(orig,params,global,columns[x],requireNotNull(yAxis),style.strength,style.localStrength,tag and 7,proposal)
        }
        fun pixelAt(orig:Int,x:Int,y:Int):Int{
            if(row!=y){row=y;yAxis=axis((y+.5f)/fullH,params.height)}
            return pixel(orig,params,global,columns[x],requireNotNull(yAxis),style.strength,style.localStrength)
        }
    }
    internal fun row(pixels:IntArray,a:AesCoefficients,style:AesLook,left:Int,y:Int,width:Int,height:Int) {
        require(left>=0&&y in 0 until height&&pixels.size<=width-left)
        if(!style.active)return
        val g=Global(a);val yy=axis((y+.5f)/height,a.height)
        for(i in pixels.indices)pixels[i]=pixel(pixels[i],a,g,axis((left+i+.5f)/width,a.width),yy,style.strength,style.localStrength)
    }
    internal fun apply(src:Bitmap,a:AesCoefficients,style:AesLook,x:Int,y:Int,width:Int,height:Int,checkpoint:()->Unit):Bitmap {
        if(!style.active)return src
        require(src.colorSpace?.isSrgb==true&&src.config==Bitmap.Config.ARGB_8888)
        require(x>=0&&y>=0&&src.width<=width-x&&src.height<=height-y)
        val s=style.strength;val l=style.localStrength
        require(s in 0f..1f&&l in 0f..1f)
        val xs=Array(src.width){axis((x+it+.5f)/width,a.width)}
        val g=Global(a);val line=IntArray(src.width)
        val out=Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888).apply{setHasAlpha(src.hasAlpha())}
        try {
            for(j in 0 until src.height){
                checkpoint()
                val yy=axis((y+j+.5f)/height,a.height)
                src.getPixels(line,0,line.size,0,j,line.size,1)
                for(i in line.indices)line[i]=pixel(line[i],a,g,xs[i],yy,s,l)
                out.setPixels(line,0,line.size,0,j,line.size,1)
            }
            return out
        }catch(t:Throwable){out.recycle();throw t}
    }
}

