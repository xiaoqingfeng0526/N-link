package com.nikonlink.portrait.pixelmaster

import org.nlink.portrait.PortraitCore
import kotlin.math.roundToInt

/** Per render, not a capability cache. No face, image, selection or frame survives the call. */
internal class Dx3Portrait77(val enabled:Boolean) {
    var aligned=0L
    var overlap=0L
    var resized=0L
    var bypass=0L
    var fastRows=0L
    var fastPixels=0L
    companion object {
        private val local=ThreadLocal<Dx3Portrait77>()
        fun current()=local.get()
        fun <T> scoped(session:Dx3Portrait77?, fn:()->T):T {
            if(session==null)return fn()
            val before=local.get()
            local.set(session)
            try{return fn()}finally{if(before==null)local.remove()else local.set(before)}
        }

        // Called only for one patch on an aligned output row, copied from input by caller.
        // Do not fold sx or replace divisions, even on exact source pixels.
        inline fun scan(q:PortraitCore.Patch, fy:Float, fw:Int, imageWidth:Int,
                        left:Int,width:Int, emit:(Int,Float)->Unit):Int {
            val r=q.face.rect
            if(fy<r.top || fy>r.bottom-1)return 0
            val y0=fy.toInt()
            val v=fy-y0
            val tv=1f-v
            val row=(y0-r.top)*r.width()
            val k=if(y0+1<r.bottom)r.width()*3 else 0
            val a=q.delta
            var count=0
            for(x in 0 until width){
                val sx=left+(x+.5)*width/width
                val fx=(sx*fw/imageWidth-.5).toFloat()
                if(fx<r.left)continue
                if(fx>r.right-1)break
                val x0=fx.toInt()
                val u=fx-x0
                val tu=1f-u
                val j=(row+x0-r.left)*3
                val h=if(x0+1<r.right)j+3 else j
                for(c in 0..2){
                    val d=((tu*a[j+c]+u*a[h+c])*tv+(tu*a[j+k+c]+u*a[h+k+c])*v)/128f
                    emit(x*3+c,d)
                }
                count++
            }
            return count
        }
    }

    fun row(q:PortraitCore.Patch,fy:Float,fw:Int,imageWidth:Int,left:Int,width:Int,
            out:ByteArray,dst:Int,strength:Float){
        val changed=scan(q,fy,fw,imageWidth,left,width){ offset,d->
            val i=dst+offset
            val base=(out[i].toInt() and 255).toDouble()
            out[i]=(base+d*strength).roundToInt().coerceIn(0,255).toByte()
        }
        fastPixels+=changed
        fastRows++
    }
}
