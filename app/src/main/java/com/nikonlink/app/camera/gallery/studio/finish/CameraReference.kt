package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

enum class RawDevelopMode { LINEAR, CAMERA_REFERENCE }

/** Lumen develop.camera_reference and tone.table, ebe7a8a, MIT. */
internal class CameraReference private constructor(
    val table:FloatArray,val chroma:Float,val source:String,
) {
    fun display(r:Double,g:Double,b:Double):BasicTone.Rgb {
        val rgb=BasicTone.Rgb(r,g,b)
        val lum=rgb.luma()
        val pos=lum.coerceIn(0.0,4.0)*16384
        val i=pos.toInt().coerceAtMost(65535)
        val level=table[i]+(table[i+1]-table[i])*(pos-i)
        val developed=BasicTone.gamut(rgb.scale(level/max(lum,1e-7)))
        val mapped=if(chroma==1f) developed else {
            val lab=developed.lab()
            BasicTone.gamut(BasicTone.Lab(lab.l,lab.a*chroma,lab.b*chroma).rgb())
        }
        return mapped.map(::encode)
    }

    companion object {
        internal fun restoreEditorProxy(table:FloatArray,chroma:Float,source:String):CameraReference {
            require(table.size==65537&&table.all{it.isFinite()}&&chroma.isFinite()&&chroma in .75f..2f)
            return CameraReference(table,chroma,source)
        }
        private fun decode(x:Double)=if(x<=.04045) x/12.92 else ((x+.055)/1.055).pow(2.4)
        private fun encode(x:Double):Double {
            val v=x.coerceIn(0.0,1.0)
            return if(v<=.0031308) v*12.92 else 1.055*v.pow(1/2.4)-.055
        }
        private fun percentile(data:FloatArray,q:Double):Float {
            val position=(data.size-1)*q
            val i=position.toInt()
            return (data[i]+(data[min(i+1,data.lastIndex)]-data[i])*(position-i)).toFloat()
        }
        private fun table(points:List<CurvePoint>):FloatArray {
            val curve=LumenCurve(points,true)
            val axis=FloatArray(65537){ curve.value(min(1.0,it/16384.0)).toFloat() }
            val knee=axis.indexOfFirst { it>=.92f }
            if(knee in 1..16381) {
                val entry=knee/16384.0
                val level=axis[knee].toDouble()
                val slope=max(.001,(axis[knee+1]-axis[knee-1])*8192.0)
                for(i in knee+1..axis.lastIndex) {
                    val x=i/16384.0
                    axis[i]=(1-(1-level)*exp(-slope*(x-entry)/(1-level))).toFloat()
                }
            }
            return axis
        }
        private fun colourfulness(w:Int,h:Int,rgb:FloatArray):Double? {
            val ratio=min(1.0,96.0/max(w,h))
            val nw=round(w*ratio).toInt().coerceAtLeast(1)
            val nh=round(h*ratio).toInt().coerceAtLeast(1)
            val dx=w.toDouble()/nw; val dy=h.toDouble()/nh
            var used=0; var ch=0.0
            for(iy in 0 until nh) for(ix in 0 until nw) {
                val l=ix*dx; val r=(ix+1)*dx; val t=iy*dy; val b=(iy+1)*dy
                var m0=0.0;var m1=0.0;var m2=0.0
                for(y in t.toInt() until min(h,ceil(b).toInt())) for(x in l.toInt() until min(w,ceil(r).toInt())) {
                    val wt=(min(r,x+1.0)-max(l,x.toDouble()))*(min(b,y+1.0)-max(t,y.toDouble()))
                    val i=(y*w+x)*3
                    m0+=rgb[i]*wt;m1+=rgb[i+1]*wt;m2+=rgb[i+2]*wt
                }
                val k=1/(dx*dy)
                val lab=BasicTone.Rgb(decode(m0*k),decode(m1*k),decode(m2*k)).lab()
                if(lab.l>.2&&lab.l<.95) { used++;ch+=hypot(lab.a,lab.b) }
            }
            return if(used>=.1*nw*nh) ch/used else null
        }
        fun derive(w:Int,h:Int,rgb:FloatArray,reference:Bitmap?):CameraReference {
            val luma=FloatArray(w*h){ n ->
                val i=n*3
                (.2126*rgb[i].coerceIn(0f,1f)+.7152*rgb[i+1].coerceIn(0f,1f)+.0722*rgb[i+2].coerceIn(0f,1f)).toFloat()
            }
            luma.sort()
            if(reference==null) {
                val v=(.8f/max(percentile(luma,.995),.02f)).coerceIn(1f,8f)
                return CameraReference(table(listOf(CurvePoint(0f,0f),CurvePoint(.8f/v,.8f),CurvePoint(1f,1f))),
                    1f,"标准亮度（相机参考不可用）")
            }
            val codes=IntArray(reference.width*reference.height)
            reference.getPixels(codes,0,reference.width,0,0,reference.width,reference.height)
            val display=FloatArray(codes.size*3)
            val target=FloatArray(codes.size)
            for(i in codes.indices) {
                val p=codes[i]
                val r=(p ushr 16 and 255)/255.0; val g=(p ushr 8 and 255)/255.0; val b=(p and 255)/255.0
                display[i*3]=r.toFloat();display[i*3+1]=g.toFloat();display[i*3+2]=b.toFloat()
                target[i]=(.2126*decode(r)+.7152*decode(g)+.0722*decode(b)).toFloat()
            }
            target.sort()
            val curve=mutableListOf(CurvePoint(0f,0f))
            val quantiles=doubleArrayOf(.005,.02,.05,.1,.2,.35,.5,.65,.8,.9,.95,.98,.995)
            for (q in quantiles) {
                val x=percentile(luma,q)
                if(x>curve.last().x+.0001f&&x<.999f) {
                    val high=min(1f,x*16)
                    val y=percentile(target,q).coerceIn(min(max(curve.last().y,x/8),high),high)
                    curve.add(CurvePoint(x,y))
                }
            }
            curve.add(CurvePoint(1f,1f))
            val base=CameraReference(table(curve),1f,"相机预览亮度参考")
            val developed=FloatArray(rgb.size)
            for(i in 0 until w*h) {
                val at=i*3
                val p=base.display(rgb[at].toDouble(),rgb[at+1].toDouble(),rgb[at+2].toDouble())
                developed[at]=p.r.toFloat();developed[at+1]=p.g.toFloat();developed[at+2]=p.b.toFloat()
            }
            val ours=colourfulness(w,h,developed)
            val cam=colourfulness(reference.width,reference.height,display)
            val chroma=if(ours==null||cam==null||ours<.012||cam<.25*ours) 1f else
                (round((cam/ours).coerceIn(.75,2.0)*1000)/1000).toFloat()
            return if(chroma==1f) base else CameraReference(base.table,chroma,"相机预览亮度与色彩参考")
        }
    }
}