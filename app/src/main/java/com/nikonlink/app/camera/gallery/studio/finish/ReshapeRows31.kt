package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.abs

/** Upright original coordinates only. The reader supplies consecutive, non-overlapping
 * rows exactly once. Decoding partitions stay independent of the output stripe size.
 * Output is borrowed for a synchronous write and must never escape the callback. */
internal class ReshapeRows31(
    private val mesh:Reshape24.Mesh,val w:Int,val h:Int,private val lines:Int,
    checkpoint:()->Unit={}
) {
    init {
        require(w>=32 && h>=32 && ExportRaster.source(w,h) && lines in 8..128)
        require(abs(w.toDouble()*mesh.refHeight-h.toDouble()*mesh.refWidth)<=maxOf(w,h)*1.01)
    }
    private val support=mesh.stripeSupport31(h,checkpoint)
    val halo=support.second
    private val capacity=minOf(h,lines+2*halo)
    // Use the exact view height required by renderRows, including the final short stripe.
    val scratchBytes=4L*w*(capacity+minOf(h,lines)+h%lines)+h+mesh.ny+4096L
    /** In addition to the mesh scratch: packed input and final partial block, the
     * portrait/mask working set, a CUBE input/output pair plus bitmap, Aes output
     * and per-column axes. Prepared LUT/model data is already live at admission. */
    internal fun preprocessBytes52(cube:Boolean,aes:Boolean,skin:Boolean=false,native:Boolean=false):Long {
        val n=minOf(lines,h)
        val packed=4L*w*(n+if(h>lines)h%lines else 0)
        val cubeBytes=if(cube)12L*w*n else 0L
        val aesBytes=if(aes)4L*w*n+64L*w else 0L
        // SkinGrade44 borrows two packed windows and tracks original rows.
        val skinBytes=if(skin)8L*maxOf(w,131072)+(h+7L)/8+128L else 0L
        // Band.render may need a packed copy, a smoothed bitmap, a protected
        // reference and the scanline of native 16-bit deltas.
        val nativeBytes=if(native)12L*w*n+6L*w else 0L
        return packed+32L*w*n+cubeBytes+aesBytes+skinBytes+nativeBytes
    }

    /** The second heap sample already includes retained deltas. Never subtract
     * those twice, and never enlarge the original budget after a GC. */
    internal fun admitNative54(initial:Long,remaining:Long,retained:Long):Long {
        require(retained>=0L && retained<=initial)
        val available=minOf(initial-retained,remaining)
        require(available>=scratchBytes){"原片磨皮和塑形内存不足，未生成降级副本"}
        return available
    }

    /** Present a compact stream to the portrait operator, even when the first
     * mesh read needs a halo or the last read spans only part of a block. */
    fun portraitReader(checkpoint:()->Unit,portrait:(IntArray,Int,Int)->Unit,
                       read:(Int,Int,IntArray,Int)->Unit):(Int,Int,IntArray,Int)->Unit {
        checkpoint()
        val full=IntArray(w*minOf(lines,h))
        var buffer=full
        var next=0
        var end=0
        return {top,bottom,dst,offset->
            require(top==next && bottom in top..h && offset>=0 && offset<=dst.size-(bottom-top)*w)
            checkpoint()
            while(next<bottom){
                checkpoint()
                if(next==end){
                    end=minOf(h,next+lines)
                    val count=(end-next)*w
                    buffer=if(count==full.size)full else IntArray(count)
                    read(next,end,buffer,0)
                    checkpoint()
                    portrait(buffer,next,end-next)
                    checkpoint()
                }
                val stop=minOf(end,bottom)
                val start=buffer.size-(end-next)*w
                buffer.copyInto(dst,offset+(next-top)*w,start,start+(stop-next)*w)
                next=stop
            }
        }
    }

    /** A halo may cause prefetch, but the grade and skin guard must see every
     * original row exactly once, including stripes outside the deformation. The
     * staging caller already reserved preprocessBytes52 before passing budget. */
    fun runPrepared53(budget:Long,checkpoint:()->Unit,operator:((IntArray,Int,Int)->Unit)?,
                      read:(Int,Int,IntArray,Int)->Unit,write:(Int,IntArray)->Unit) {
        if(operator==null)return run(budget,checkpoint,read,write)
        require(budget>=scratchBytes){"内存不足，未执行原尺寸塑形"}
        var processed=0
        val stream=portraitReader(checkpoint,{pixels,top,count->
            check(top==processed && count in 1..(h-top) && pixels.size==w*count){"塑形前处理行不连续"}
            operator(pixels,top,count)
            checkpoint()
            processed+=count
        },read)
        run(budget,checkpoint,stream,write)
        check(processed==h){"塑形前处理未覆盖完整原图，已取消保存"}
    }

    fun run(budget:Long,checkpoint:()->Unit,
            read:(top:Int,bottom:Int,dst:IntArray,offset:Int)->Unit,
            write:(top:Int,pixels:IntArray)->Unit) {
        require(budget>=scratchBytes){"内存不足，未执行原尺寸塑形"}
        checkpoint()
        val input=IntArray(w*capacity)
        val full=IntArray(w*minOf(lines,h))
        var first=0
        var loaded=0
        for(top in 0 until h step lines) {
            checkpoint()
            val n=minOf(lines,h-top)
            val start=(top-halo).coerceIn(0,h-capacity)
            val limit=start+capacity
            check(start in first..loaded)
            if(first!=start) {
                System.arraycopy(input,(start-first)*w,input,0,(loaded-start)*w)
                first=start
            }
            if(loaded<limit) {
                read(loaded,limit,input,(loaded-start)*w)
                loaded=limit
            }
            checkpoint()
            val out=if(n*w==full.size)full else IntArray(w*n)
            if((top until top+n).any{support.first[it]}) {
                mesh.renderRows(input,w,h,start,top,out,checkpoint)
            } else {
                System.arraycopy(input,(top-start)*w,out,0,n*w)
            }
            checkpoint()
            write(top,out)
        }
        checkpoint()
        check(loaded==h)
    }
}
