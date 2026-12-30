package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File

/** Reuse the ordinary display-sRGB point operations before original-coordinate masks.
 * No look adjustment can depend on pixel position, a neighborhood or a fitted guide. */
internal class OriginalSdrPointColor21 private constructor(private val lut:CubeLut?,private val adjust:Adjust,memoize:Boolean,memoHeapForTest:Long?) {
    private val legacy=!adjust.isLegacyNeutral
    private val basic=if(adjust.basic.isNeutral)null else BasicTone.Operator(adjust.basic)
    // Ticket-local: only this immutable, digest-verified point chain. No spatial masks,
    // cached results from another recipe, or nonopaque pixel keys may enter the table.
    private var memo: OpaqueMemo? = null
    private val memoOwner=if (memoize&&(basic!=null||legacy||lut!=null)&&
        canReserveMemo(memoHeapForTest ?: RenderMemory.remainingHeap())) Thread.currentThread() else null
    internal val memoReservedBytes:Long=if(memoOwner!=null) MEMO_BYTES else 0L
    internal fun memoCounts():LongArray?=memo?.let{longArrayOf(it.visits,it.misses,it.nonopaque)}
    private class OpaqueMemo(private val point:OriginalSdrPointColor21){
        private val keys=IntArray(1 shl SLOT_BITS)
        private val values=IntArray(keys.size)
        var visits=0L
        var misses=0L
        var nonopaque=0L
        fun apply(row:IntArray,first:Int,count:Int) {
            var miss=0
            var incompatible=0
            for(i in first until first+count) {
                val input=row[i]
                if(input ushr 24!=255){ incompatible++;row[i]=point.pixel(input);continue }
                val k=(input and 0xffffff)+1
                val s=(k * -1640531527).ushr(32-SLOT_BITS)
                if(keys[s]==k)row[i]=values[s]
                else {
                    val value=point.pixel(input)
                    keys[s]=k
                    values[s]=value
                    row[i]=value
                    miss++
                }
            }
            visits+=count
            misses+=miss
            nonopaque+=incompatible
        }
    }
    internal val retainedBytes:Long=(lut?.size?:0).toLong().let { 12L*it*it*it }+4096+memoReservedBytes
    internal fun pixel(input:Int):Int {
        val looked=lut?.packedExact(input)?:input
        val legacyColor=if(legacy)ColorPipeline.adjustPixel(looked,adjust)else looked
        return basic?.pixel(legacyColor)?:legacyColor
    }
    internal fun apply(pixels:IntArray,w:Int,h:Int,checkpoint:()->Unit) {
        require(w>0&&h>0&&w.toLong()*h==pixels.size.toLong())
        val cache=if(Thread.currentThread()===memoOwner) {
            // The caller's existing strip admission must include retainedBytes prior to read().
            checkpoint()
            memo ?: OpaqueMemo(this).also{memo=it}
        }else null
        if(cache==null){
            for(y in 0 until h){
                if(y%16==0)checkpoint()
                val begin=y*w
                for(i in begin until begin+w)pixels[i]=pixel(pixels[i])
            }
        }else{

            for(y in 0 until h){
                if(y%16==0)checkpoint()
                cache.apply(pixels,y*w,w)
            }
        }
    }

    companion object {
        private const val SLOT_BITS=18
        private const val MEMO_BYTES=8L*(1 shl SLOT_BITS)+256L
        // Leave two 32 MiB strip safety margins before opting in. The actual strip
        // planner still accounts for the full table via retainedBytes before apply().
        internal fun canReserveMemo(heap:Long)=heap>=(64L shl 20)+MEMO_BYTES
        private val sha256=Regex("[a-fA-F0-9]{64}")
        fun eligible(c:ColorLayer):Boolean {
            if(c.source!=ColorSource.NONE&&c.source!=ColorSource.CUBE)return false
            if(c.source==ColorSource.NONE&&(c.cubePath!=null||c.cubeSha256.isNotEmpty()))return false
            if(c.source==ColorSource.CUBE&&(c.cubePath.isNullOrBlank()||!c.cubeSha256.matches(sha256)))return false
            val a=c.adjust;val b=a.basic
            if(c!=ColorLayer(source=c.source,cubePath=c.cubePath,cubeSha256=c.cubeSha256,adjust=a))return false
            if(b!=BasicAdjust(temperature=b.temperature,tint=b.tint,sample=b.sample,exposure=b.exposure))return false
            return b.exposure in -5f..5f&&b.temperature in -100f..100f&&b.tint in -100f..100f&&
                b.sample.red in .25f..4f&&b.sample.green in .25f..4f&&b.sample.blue in .25f..4f&&
                a.brightness in -1f..1f&&a.contrast in -1f..1f&&a.saturation in -1f..1f
        }
        fun prepare(c:ColorLayer,memoize:Boolean=false):OriginalSdrPointColor21? =
            prepare(c,memoize,null)
        // One immutable budget for this test instance. Production still samples
        // the live heap after the LUT and operators have been constructed.
        internal fun prepareWithMemoBudgetForTest(c:ColorLayer,bytes:Long):OriginalSdrPointColor21? =
            prepare(c,true,bytes)
        private fun prepare(c:ColorLayer,memoize:Boolean,memoHeapForTest:Long?):OriginalSdrPointColor21? {
            require(eligible(c)){"Unsupported point colour for original-size manual rotation"}
            if(c==ColorLayer())return null
            val lut=if(c.source==ColorSource.CUBE){
                val f=File(requireNotNull(c.cubePath))
                require(f.length() in 1L..2L*1024*1024){"Original-size rotated JPEG needs a .cube of at most 2 MiB"}
                // readCube checks the captured digest. Use its normal parser, not a
                // newly interpreted interpolation/domain or a GPU approximation.
                ColorPipeline.readCube(c).also {
                    require(it.raw12FusionEligible()){"Original-size JPEG rotation needs a finite normalized 3D LUT (size 2–33)"}
                }
            }else null
            return OriginalSdrPointColor21(lut,c.adjust,memoize,memoHeapForTest)
        }
    }
}
