package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.nikonlink.app.camera.liveview.video.*
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

/**
 * Explicitly instrumented build only. No USB identity, camera, file publication, or activation.
 * The codec producer and the PRIVATE image consumer are real. This is NOT a display test.
 */
class LxSurface44 : Instrumentation() {
    private data class Vector(
        val bytes:Long, val sha:String, val fileSha:String, val mode:LxMode,
        val completion:String
    )
    private var sample=""
    private var token=""
    private val wire=mapOf(
        "video" to Vector(740395,"e8155008ed768021b62120270118b004fa989a3ad88ad350c27cff5780743d5f",
            "524da9d39b8651ab3fc403a9218995e9d6376f9e2cd4f5bf997676526b38958f",LxMode(1024,576,30,1,31),
            "complete=30 partial=0 videoBlocks=157 fileBlocks=39 fileBytes=158496"),
        "photo" to Vector(906332,"dc8265850e484c4a8b0317190d987237212a8fe7a53e1f4c613b62f7ab4b7a01",
            "b748a6cb71f2ffcf183b384eb9aefe66c95f970148efaf254dcdfb87c9430305",LxMode(1024,682,30,1,31),
            "complete=30 partial=0 videoBlocks=189 fileBlocks=47 fileBytes=191008"),
        "photo-resume" to Vector(592236,"5d8005bb930a5bc7a3e6b266313080007f77dc7b7cc6e140ec9daf4678def1d6",
            "991e01ca6db2277591f722da6327d6d6d1bca95fd347eeab70e0abfe4cbb0b1f",LxMode(1024,682,30,1,31),
            "complete=19 partial=1 videoBlocks=124 fileBlocks=30 fileBytes=121920"),
        "video-resume" to Vector(477545,"2337f04cd91fc49da725f38a2634351cf57a04973faba1215f07edf9c367cba4",
            "f0ddd605f271c3c9cd9e53306fae2064bcb37d4a53689ff05efca3b183eb7b59",LxMode(1024,576,30,1,31),
            "complete=19 partial=1 videoBlocks=103 fileBlocks=24 fileBytes=97536"),
        "uhd" to Vector(5007292,"dd0c992a4599c57e402975a27dcf16841b44fc169c7640930fbf746a59abb508",
            "150d3bd0859f144180c9db405edf285117a29f7842580031de056771ae2bee46",LxMode(3840,2160,30,1,51),
            "complete=30 partial=0 videoBlocks=990 fileBlocks=247 fileBytes=1003808")
    )
    private val result=StringBuilder()
    private var verdict="FAIL"
    override fun onCreate(arguments:Bundle?){
        super.onCreate(arguments)
        sample=arguments?.getString("sample").orEmpty()
        token=arguments?.getString("token").orEmpty()
        start()
    }

    private fun digest()=MessageDigest.getInstance("SHA-256")
    private fun MessageDigest.hex()=digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}

    override fun onStart(){
        var code=Activity.RESULT_CANCELED
        try {
            require(sample in wire || sample=="probe" || sample=="reject"){"expected video/photo/video-resume/photo-resume/uhd/probe/reject"}
            result.appendLine("LX44 sample=$sample device="+Build.MODEL+" api="+Build.VERSION.SDK_INT+
                " scope=PRIVATE-offscreen physicalScreen=NOT_TESTED camera=NOT_TESTED")
            for(m in (LxMode.targets()+wire.values.map{it.mode}).distinct()){
                val c=LxHardware.probe(m)
                result.appendLine("DECLARED $m decoders="+c.decoders+" reason="+c.reason+" measuredSlot=unknown")
            }
            if(sample=="probe"){
                verdict="DECLARATIONS_ONLY"
                code=Activity.RESULT_OK
            } else if(sample=="reject"){
                refusals()
                verdict="REJECTIONS_ONLY"
                code=Activity.RESULT_OK
            } else {
                replay(wire.getValue(sample))
                verdict="OFFSCREEN_OK"
                code=Activity.RESULT_OK
            }
        }catch(e:Exception){
            result.appendLine("FAILURE "+e.javaClass.simpleName+" "+e.message+" cause="+e.cause)
        }finally{
            result.appendLine("LX44 verdict=$verdict")
            finish(code,Bundle().apply { putString("stream",result.toString()) })
        }
    }

    private fun refusals(){
        val m=wire.getValue("video").mode
        require(token.matches(Regex("[0-9a-f]{16}")))
        val path=File(targetContext.cacheDir,"nlink-lx44-$token-video.bin")
        require(path.canonicalFile.parentFile==targetContext.cacheDir.canonicalFile &&
            path.isFile && path.length()==wire.getValue("video").bytes)
        val bytes=path.readBytes()
        check(digest().apply{ update(bytes) }.hex()==wire.getValue("video").sha)
        fun refuse(reason:String,action:()->Unit) {
            check(runCatching{action()}.exceptionOrNull() is IllegalArgumentException){reason}
            result.appendLine("EXPECTED_REFUSAL "+reason)
        }
        refuse("profile"){LxBinding("NLV1",1,1,1)}
        refuse("uhd60"){LxMode(3840,2160,60,1,51)}
        refuse("level"){LxMode(3840,2160,30,1,42)}
        refuse("over-2MiB"){m.copy(maxAu=2097153)}
        var delivered=0
        fun receive(size:Int,epoch:Long,mode:LxMode=m) {
            val ip=LxIp(mode,{},{_,_,_->}){_,_->delivered++;true}
            val rx=Lx65Wire(LxBinding(LxBinding.PROFILE,1,epoch,1),mode.maxAu,LxFile{_,_,_,_->},ip)
            rx.feed(bytes,0,size);rx.end()
        }
        refuse("epoch"){receive(bytes.size,2)}
        refuse("partial-EOF"){receive(4096,1)}
        refuse("wrong-visible-area"){receive(bytes.size,1,m.copy(height=574))}
        refuse("small-slot"){receive(bytes.size,1,m.copy(maxAu=2048))}
        check(delivered==0)
        result.appendLine("parserOnly=true submitted=0 hardware=NOT_ATTEMPTED")
    }

    private fun replay(v:Vector) {
        require(token.matches(Regex("[0-9a-f]{16}"))){"missing token"}
        val path=File(targetContext.cacheDir,"nlink-lx44-$token-$sample.bin")
        require(path.canonicalFile.parentFile==targetContext.cacheDir.canonicalFile &&
            path.isFile && path.length()==v.bytes){"expected pinned fixture"}
        val pin=digest()
        path.inputStream().use { f->
            val buf=ByteArray(16384)
            while(true){val n=f.read(buf);if(n<0)break;pin.update(buf,0,n)}
        }
        check(pin.hex()==v.sha){"fixture sha"}
        result.appendLine("wire=${v.sha} mode=${v.mode}")
        val declared=LxHardware.probe(v.mode)
        if(declared.decoders.isEmpty()){
            verdict="NO_DECLARED_HARDWARE"
            throw IOException(declared.toString())
        }

        val resume=sample.endsWith("-resume")
        val expected=if(resume)(1..4).map{1 to it}+(16..30).map{2 to it} else (1..30).map{1 to it}
        val queues=mutableListOf<Pair<Int,Int>>()
        val message=Regex("queued g=([0-9]+) seq=([0-9]+) pts=([0-9]+) n=([0-9]+)")
        var complete=""
        var position=0L
        val file=digest()
        val actual=digest()
        var cap=declared
        val callbackNs=java.util.Collections.synchronizedList(mutableListOf<Long>())
        val consumerNs=java.util.Collections.synchronizedList(mutableListOf<Long>())
        val consumerFailure=AtomicReference<Exception?>()
        val stats=VideoMetrics("lx44-$sample"){callbackNs.add(System.nanoTime())}
        val src=Lx65Source(LxBinding(LxBinding.PROFILE,1,1,1),v.mode,
            ByteInput{DigestInputStream(path.inputStream(),actual)},
            LxFile{p,bytes,start,n->
                check(p==position);file.update(bytes,start,n);position+=n
            },
            {c->cap=c;result.appendLine("CAP slot="+c.slotBytes+" effective="+c.capacity+" reason="+c.reason)},
            {event->
                result.appendLine("EVENT "+System.nanoTime()+" "+event)
                if(event.startsWith("complete="))complete=event
                if(event.startsWith("queued ")){
                    val fields=checkNotNull(message.matchEntire(event)).groupValues
                    queues.add(fields[1].toInt() to fields[2].toInt())
                }
            })
        val thread=HandlerThread("lx44-private-consumer").apply{start()}
        var reading=false
        val started=System.nanoTime()
        try{
            ImageReader.newInstance(v.mode.width,v.mode.height,ImageFormat.PRIVATE,4).use { output->
                output.setOnImageAvailableListener({reader->
                    try {
                        reader.acquireNextImage()?.use{ consumerNs.add(System.nanoTime()) }
                    }catch(e:Exception){consumerFailure.compareAndSet(null,e)}
                },Handler(thread.looper))
                try{
                    LxReplay.play(src,output.surface,stats,{consumerFailure.get()!=null},{reading=it!=null},{_,_->})
                    val deadline=SystemClock.elapsedRealtime()+500
                    while(consumerNs.size<stats.decoded.get() && SystemClock.elapsedRealtime()<deadline &&
                        consumerFailure.get()==null)SystemClock.sleep(5)
                } finally {
                    output.setOnImageAvailableListener(null,null)
                    thread.quitSafely()
                    thread.join(1500)
                }
            }
        } catch(e:Exception){
            verdict=when {
                cap.slotBytes!=null && checkNotNull(cap.slotBytes)<v.mode.maxAu -> "INSUFFICIENT_SLOT"
                cap.reason!=null && cap.capacity==null -> "HARDWARE_OPEN_OR_SESSION_FAILURE"
                else -> "PLAYBACK_OR_CONSUMER_FAILURE"
            }
            result.appendLine("LOWER declared-only="+cap.lower)
            throw e
        } finally {
            thread.quitSafely()
            thread.join(1500)
            result.appendLine("METRICS "+stats.read())
            result.appendLine("COUNT submitted="+stats.offered.get()+" decoded="+stats.decoded.get()+
                " matchedCallback="+stats.rendered.get()+" consumer="+consumerNs.size+
                " hardware="+stats.hardware+" decoder="+stats.backend+" pumpActive=$reading readerActive="+thread.isAlive+
                " wallNs="+(System.nanoTime()-started))
            result.appendLine("callbackMonotonicNs="+synchronized(callbackNs){callbackNs.toList()})
            result.appendLine("consumerMonotonicNs="+synchronized(consumerNs){consumerNs.toList()})
            result.appendLine("consumerError="+consumerFailure.get())
        }
        val observedWire=actual.hex()
        val observedFiles=file.hex()
        result.appendLine("wireRead=$observedWire bytes="+stats.bytes.get()+" fileRead=$observedFiles fileBytes=$position")
        check(!thread.isAlive && !reading && consumerFailure.get()==null){"consumer cleanup"}
        check(observedWire==v.sha && stats.bytes.get()==v.bytes && observedFiles==v.fileSha && complete==v.completion){"wire/file validation"}
        check(stats.hardware && cap.capacity==v.mode.maxAu && cap.reason==null && stats.errors.get()==0L){"hardware and slot"}
        check(queues==expected && stats.offered.get()==expected.size.toLong() && stats.rejected.get()==(if(resume)1L else 0L)){"AU acceptance"}
        if(stats.decoded.get()!=stats.offered.get() || stats.rendered.get()!=stats.offered.get() ||
            callbackNs.size!=queues.size || consumerNs.size!=queues.size) {
            verdict=if(resume)"HANDOVER_COUNTS_INCOMPLETE" else "OUTPUT_COUNTS_INCOMPLETE"
            error("counts incomplete, do not infer presentation or assign missing callbacks to a generation")
        }
    }
}
