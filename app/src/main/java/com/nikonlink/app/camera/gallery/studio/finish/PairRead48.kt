package com.nikonlink.app.camera.gallery.studio.finish

/** Offline API draft. One owner thread per resident/color pair, never shared with another ticket.
 * Driver maps the two GL ranges together. The caller does not own a row until read() succeeds.
 */
internal class PairRead48(
    private val epoch: Long,
    private val plan: Plan,
    private val height: Int,
    private val native: Driver,
    private val checkpoint: () -> Unit,
    private val publish: (Band,IntArray) -> Unit,
) : AutoCloseable {
    data class Plan(val width:Int,val rows:Int,val pitch:Int,val reservation:Long)
    data class Band(val y:Int,val rows:Int,val offset:Int)
    interface Driver {
        // submit: call resident.render and color.enqueueIntoRange on the existing EGL owner.
        fun submit(epoch:Long, band:Band):Boolean
        // read: one GL fence, one map, copy ranges, unmap, check JNI and GL errors.
        fun read(epoch:Long, first:IntArray, second:IntArray?):Boolean
        // retire: never reuse a still-busy slot. A timed-out context must be isolated.
        fun retire(epoch:Long)
    }
    companion object {
        // existing credit: the current Color output buffer and one Java pixel array.
        // Extra debit includes a second Java result (QueuedJpeg keeps both by reference).
        // Reserve encoders, their queue and retained source halos *before* spare is reported.
        fun admit(width:Int,rows:Int,alignment:Int,maxBlock:Long,spare:Long):Plan? {
            if(width<=0||rows<=0||alignment<=0||maxBlock<=0L||spare<=0L)return null
            val area=width.toLong()*rows
            if(area>4L*1024*1024)return null
            val bytes=area*4L
            val pitch=((bytes+alignment-1)/alignment)*alignment
            val total=2L*pitch
            if(total>minOf(maxBlock,16L*1024*1024) || total>spare)return null
            return Plan(width,rows,pitch.toInt(),total)
        }
    }
    private val owner=Thread.currentThread()
    private var sealed=false
    private var queued=0
    private var head:Band?=null
    private var tail:Band?=null
    var accepted=0
        private set
    private fun verify(){check(!sealed && owner===Thread.currentThread())}
    private fun stop():Boolean { close();return false }
    /** False always means stop admission and resume at accepted, not at the latest y.
     * If the caller cannot reproduce the outstanding source without seeking, fail the temp file. */
    fun submit(y:Int, rows:Int, pairStillAllowed:Boolean=true):Boolean {
        verify();checkpoint()
        require(rows in 1..plan.rows && y==queued && y<=height-rows)
        if(!pairStillAllowed) { drain(); return stop() }
        val band=Band(y,rows,if(head==null)0 else plan.pitch)
        if(!native.submit(epoch,band))return stop()
        if(head==null)head=band else tail=band
        queued+=rows
        return if(tail!=null||queued==height)drain() else true
    }
    fun drain():Boolean {
        verify();checkpoint()
        val a=head?:return true
        val b=tail
        val first=IntArray(plan.width*a.rows)
        val second=b?.let { IntArray(plan.width*it.rows) }
        if(!native.read(epoch,first,second))return stop()
        // Never retry a sink exception. Let the outer file/MediaStore transaction abort.
        checkpoint();check(accepted==a.y);publish(a,first);accepted+=a.rows
        if(b!=null){checkpoint();check(accepted==b.y);publish(b,requireNotNull(second));accepted+=b.rows}
        head=null;tail=null
        return true
    }
    fun finish(){verify();check(queued==height&&accepted==height&&head==null&&tail==null)}
    override fun close(){
        check(owner===Thread.currentThread())
        if(!sealed){sealed=true;native.retire(epoch)}
    }
}
