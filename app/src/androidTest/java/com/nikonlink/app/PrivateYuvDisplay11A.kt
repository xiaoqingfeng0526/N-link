package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Rect
import android.hardware.DataSpace
import android.hardware.HardwareBuffer
import android.hardware.SyncFence
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.SurfaceControl
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Ordinary public SurfaceControl and app-owned ImageReader; not a physical composition witness. */
internal object PrivateYuvDisplay11A {
    private const val W=1024; private const val H=576
    private const val FRAMES=4
    private val names=listOf("nv12","nv21","p010")
    private fun sha(f:File):String {
        val d=MessageDigest.getInstance("SHA-256")
        f.inputStream().use{r->val b=ByteArray(65536);while(true){val n=r.read(b);if(n<0)break;d.update(b,0,n)}}
        return d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun format(rgb:IntArray):String=rgb.joinToString(":"){"%06x".format(it)}
    private fun fits(rgb:IntArray,frame:Int):Boolean {
        if(rgb.size!=4)return false
        fun vivid(q:Int,colour:Int):Boolean {
            val codes=intArrayOf(q shr 16 and 255,q shr 8 and 255,q and 255)
            if(colour==3)
                return codes.minOrNull()!! in 75..165&&codes.maxOrNull()!!-codes.minOrNull()!!<=6
            return codes[colour]>=173&&(0..2).all{it==colour||codes[colour]-codes[it]>=100}
        }
        return rgb.indices.all{vivid(rgb[it],(frame+it)%4)}
    }
    private class Release {
        val callback=CountDownLatch(1)
        val valid=AtomicBoolean(false)
        val signaled=AtomicBoolean(false)
        val at=AtomicLong(0L)
        val fenceTime=AtomicLong(0L)
        fun released(f:SyncFence) {
            try {
                valid.set(f.isValid)
                // Public API: an invalid fence carries no pending dependency.
                val passed=!f.isValid || f.await(Duration.ofMillis(550))
                if(passed&&f.isValid)fenceTime.set(f.signalTime)
                signaled.set(passed)
            }finally{
                f.close();at.set(System.nanoTime());callback.countDown()
            }
        }
        fun reusable()=callback.await(1,TimeUnit.SECONDS)&&signaled.get()
        fun receipt()="returnedNs="+at.get()+" valid="+valid.get()+" ready="+signaled.get()+" signalNs="+fenceTime.get()
    }
    private data class Pixel(val at:Long,val imageTime:Long,val rgb:IntArray)
    fun run(inst:Instrumentation,args:Bundle,out:Bundle) {
        check(inst.targetContext.packageName=="com.nikonlink.app.p12raw42051"&&Build.DEVICE=="xuanyuan"&&Build.VERSION.SDK_INT>=34)
        val kind=args.getString("private11Yuv").orEmpty()
        val lowBits=kind=="p010-lowbits"
        val mode=(if(lowBits)2 else names.indexOf(kind)).also{require(it in 0..2)}
        val usage=if(lowBits)4 else (args.getString("private11YuvUsage")?:"0").toInt().also{require(it in 0..3)}
        out.putInt("yuv11RequestedUsageVariant",usage)
        val bytes=(W*H*3/2L)*(if(mode==2)2 else 1)
        val f=File(inst.targetContext.filesDir,"video-hdr-fixtures/common1024-$kind.yuv")
        val wanted=requireNotNull(args.getString("private11YuvSha")).also{require(it.matches(Regex("[a-f0-9]{64}")))}
        check(f.isFile&&f.length()==bytes*FRAMES&&sha(f)==wanted){"STRICT_YUV_SOURCE"}
        out.putString("yuv11Source","kind=$kind shape="+W+"x"+H+" packedFrames=$FRAMES sourceSha256=$wanted BT709=limited synthetic=true")
        out.putString("yuv11Claims","one app ingress copy; producer synchronous completion; not physical HWC/DPU or panel proof; driver/compositor copies unknown")
        val buffers=arrayOfNulls<HardwareBuffer>(2)
        val pending=arrayOfNulls<Release>(2)
        val receipts=ArrayList<String>()
        val pixels=LinkedBlockingDeque<Pixel>(8)
        var own:PrivateVideoSurface11?=null
        var layer:SurfaceControl?=null
        var previous:Throwable?=null
        try {
            for(slot in buffers.indices){
                val m=LongArray(9)
                buffers[slot]=HardwareBufferWitness11A.nativeAllocate(W,H,mode,usage,m)
                out.putString("yuv11Allocate$slot",m.joinToString())
                val b=checkNotNull(buffers[slot]){"STRICT_YUV_AHB_ALLOCATION kind=$kind rc="+m[0]+" supported="+m[1]}
                check(m[1]==1L&&m[5]==W.toLong()&&m[6]==H.toLong()&&m[8]>0&&m[8]==b.id)
            }
            check(buffers[0]!!.id!=buffers[1]!!.id)
            inst.runOnMainSync{own=PrivateVideoSurface11(inst.targetContext)}
            val display=checkNotNull(own)
            check(display.awaitSurface())
            inst.runOnMainSync{
                val parent=display.confirmLayer11A {stamp,imageTime,rgb->
                    val p=Pixel(stamp,imageTime,rgb)
                    if(!pixels.offerLast(p)){pixels.pollFirst();pixels.offerLast(p)}
                }
                layer=SurfaceControl.Builder().setName("NLink-11A-raw-YUV-owned").setParent(parent).setHidden(true).build()
            }
            val control=checkNotNull(layer)
            out.putString("yuv11Display",display.stats())
            RandomAccessFile(f,"r").use { file ->
                for(frame in 0 until FRAMES){
                    val slot=frame%buffers.size
                    val b=checkNotNull(buffers[slot])
                    pending[slot]?.let {
                        val ok=it.reusable()
                        receipts.add("beforeReuse frame=$frame "+it.receipt())
                        check(ok){"STRICT_YUV_POOL_FENCE_TIMEOUT"}
                    }
                    val src=file.channel.map(FileChannel.MapMode.READ_ONLY,frame*bytes,bytes)
                    val m=LongArray(16)
                    val rc=HardwareBufferWitness11A.nativeImport(src,b,mode,bytes,m)
                    receipts.add("import frame=$frame result=$rc data="+m.joinToString(","))
                    check(rc==0&&m[0]==b.id&&m[6]==bytes&&m[7]==0L){"STRICT_YUV_NATIVE_IMPORT"}
                    if(lowBits){
                        val bits=LongArray(12)
                        val result=HardwareBufferWitness11A.nativeVerifyP010(src,b,bytes,bits)
                        receipts.add("lowBitRead frame=$frame result=$result data="+bits.joinToString(","))
                        check(result==0&&bits[0]==0L&&bits[1]==bytes/2&&bits[2]==0L&&bits[7]==0L&&bits[8]==b.id
                            &&(3..6).all{bits[it]>0}&&(3..6).sumOf{bits[it]}==bits[1]){"STRICT_YUV_P010_LOW_BITS_UNPROVEN"}
                    }
                    val release=Release()
                    pending[slot]=release
                    pixels.clear()
                    val start=System.nanoTime()
                    SurfaceControl.Transaction().use { t ->
                        t.setGeometry(control,Rect(0,0,W,H),Rect(0,0,W,H),0)
                            .setDataSpace(control,DataSpace.DATASPACE_BT709)
                            .setLayer(control,1).setVisibility(control,true)
                            .setBuffer(control,b,null){release.released(it)}
                            .apply()
                    }
                    var matching:Pixel?=null
                    var last:Pixel?=null
                    val waitUntil=SystemClock.elapsedRealtime()+1600
                    while(SystemClock.elapsedRealtime()<waitUntil&&matching==null){
                        val next=pixels.pollFirst(40,TimeUnit.MILLISECONDS)?:continue
                        if(next.at<start)continue
                        last=next
                        if(fits(next.rgb,frame))matching=next
                    }
                    if(matching==null){
                        receipts.add("missing frame=$frame lastPts="+last?.imageTime+" rgba="+(last?.rgb?.let{format(it)}?:"no frame"))
                    }
                    val proof=checkNotNull(matching){"STRICT_YUV_COMPOSITOR_NO_CORRECT_PIXELS"}
                    receipts.add("presented frame=$frame bufferId="+b.id+" submitNs=$start witnessNs="+proof.at+
                            " imageTimestampNs="+proof.imageTime+" rgba="+format(proof.rgb))
                }
            }
            SurfaceControl.Transaction().use{it.setBuffer(control,null).setVisibility(control,false).apply()}
            for(i in pending.indices) {
                val p=checkNotNull(pending[i]);val ok=p.reusable()
                receipts.add("finalRelease slot=$i "+p.receipt());check(ok){"STRICT_YUV_LAST_FENCE_TIMEOUT"}
            }
            out.putBoolean("yuv11PresentVerified",true)
        }catch(t:Throwable){
            previous=t
            throw t
        }finally{
            try{
                val c=layer
                if(c!=null)SurfaceControl.Transaction().use{ it.reparent(c,null).apply() }
            }finally{
                layer?.release()
                try{
                    val display=own
                    if(display!=null){
                        inst.runOnMainSync{display.close()}
                        val until=SystemClock.elapsedRealtime()+1500
                        while(!display.screenRemoved()&&SystemClock.elapsedRealtime()<until)Thread.sleep(20)
                        out.putBoolean("ownDisplayRemoved",display.screenRemoved())
                        if(previous==null)check(display.screenRemoved())
                    }
                }finally{
                    buffers.forEach{it?.close()}
                    out.putString("yuv11Transactions",receipts.joinToString(" | "))
                }
            }
        }
    }
}
