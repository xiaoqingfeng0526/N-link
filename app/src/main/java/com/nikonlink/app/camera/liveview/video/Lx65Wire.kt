package com.nikonlink.app.camera.liveview.video

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class LxMode(
    val width:Int, val height:Int, val fpsNum:Int, val fpsDen:Int, val levelIdc:Int,
    val maxAu:Int = 262144
) {
    val codedWidth get() = ((width + 15) / 16) * 16
    val codedHeight get() = ((height + 15) / 16) * 16
    val rate get() = fpsNum.toDouble() / fpsDen
    init {
        require(width in 16..3840 && height in 16..2160 && width%2==0 && height%2==0)
        require((fpsDen==1 && fpsNum in 1..60) ||
            (fpsDen==1001 && fpsNum in setOf(24000,30000,60000)))
        require((width<=2560 && height<=1440) || rate<=30.0)
        require(maxAu in 1..2097152 && levelIdc in setOf(30,31,32,40,41,42,50,51,52))
        val limits=when(levelIdc){
            30->1620 to 40500;31->3600 to 108000;32->5120 to 216000
            40,41->8192 to 245760;42->8704 to 522240;50->22080 to 589824
            51->36864 to 983040;else->36864 to 2073600
        }
        val blocks=codedWidth/16 * (codedHeight/16)
        require(blocks<=limits.first && blocks.toLong()*fpsNum<=limits.second.toLong()*fpsDen)
    }
    companion object {
        fun targets()=listOf(1280 to 720,1920 to 1080,2560 to 1440,3840 to 2160).flatMap { (w,h) ->
            val f=if(h==1080 || h==1440) 60 else 30
            val level=when(h){720->31;1080->42;else->51}
            listOf(LxMode(w,h,f,1,level),LxMode(w,h,1000*f,1001,level))
        }
    }
}

internal data class LxBinding(val profile:String,val session:Long,val epoch:Long,val initialGeneration:Long){
    init {
        require(profile==PROFILE)
        require(session in 1L..0xffffffffL && epoch in 1L..0xffffffffL && initialGeneration in 1L..0xffffffffL)
    }
    companion object {const val PROFILE="nlink.lx65.nlvx.avc-ip.v1"}
}

// Buffer borrowed until the callback returns. The file lane has an independent absolute offset.
internal fun interface LxFile { fun consume(position:Long,data:ByteArray,offset:Int,count:Int) }
internal data class LxPacket(val generation:Long,val seq:Long,val rawPts:Long,val key:Boolean,
                             val data:ByteArray,val length:Int)
internal interface LxSink {
    fun reset(generation:Long)
    fun checkAuSize(size:Int) {} // Optional per-generation bound, before copying the first fragment.
    fun begin(seq:Long,rawPts:Long) {} // transport-only probes need not interpret the IP clock
    fun packet(au:LxPacket)
}

internal class Lx65Wire(private val binding:LxBinding, private val maxAu:Int, private val file:LxFile,
                         private val sink:LxSink, internal val maxRecordBytes:Int=4096) {
    init { require(maxRecordBytes==1024 || maxRecordBytes==4096) }
    internal fun matches87(route:LxBinding,capacity:Int)=binding==route && maxAu==capacity
    private val record=ByteArray(4096)
    private val fields=ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
    private fun u(pos:Int)=fields.getInt(pos).toLong() and 0xffffffffL
    private val buf=ByteArray(maxAu.also{require(it in 1..2097152)})
    private var terminal=false
    private var filled=0
    private var target=32
    private var lane=0
    private var generation=0L
    private var seq=0L
    private var pts=0L
    private var key=false
    private var total=0
    private var received=0
    private var offered = false
    // Explicit OFFER-first input only. A partial LX65 record has no safe boundary.
    // A partial NLVX AU is discarded on switch while the file offset stays continuous.
    fun prepareOffered93(g: Long) {
        check(!terminal)
        terminal = true
        require(filled == 0 && target == 32) { "LX65 记录跨越未确认边界" }
        require(g in binding.initialGeneration..0xffffffffL && g > generation &&
            (if (offered) true else generation == 0L && g == binding.initialGeneration))
        offered = true
        if (received != 0) truncatedAus++
        received = 0
        seq = 0
        generation = g
        sink.reset(g)
        terminal = false
    }
    var fileOffset=0L; private set
    var videoRecords=0L; private set
    var fileRecords=0L; private set
    var truncatedAus=0L; private set
    var completed=0L; private set

    fun feed(data:ByteArray,offset:Int=0,count:Int=data.size-offset) {
        check(!terminal)
        terminal=true // no resync or reentrant callback on a malformed stream
        require(offset>=0 && count>=0 && offset<=data.size-count)
        var p=offset
        while(p<offset+count) {
            val n=minOf(offset+count-p,target-filled)
            data.copyInto(record,filled,p,p+n)
            p+=n;filled+=n
            if(filled!=target) continue
            if(target==32) {
                require(u(0)==0x3536584cL && u(4)==binding.session && u(8)==binding.epoch)
                val g=u(12)
                require(g>=binding.initialGeneration && g>=generation)
                require(!offered || g == generation) { "LX65 数据不属于已确认代次" }
                lane=fields.getInt(16)
                val len=fields.getInt(20)
                require(len in 1..(maxRecordBytes-32) && lane in 1..2)
                require(if(lane==1) len>36 && fields.getLong(24)==0L else fields.getLong(24)==fileOffset)
                target=32+len
            } else {
                val g=u(12)
                if(g!=generation) {
                    if(received!=0) truncatedAus++
                    generation=g;seq=0;received=0
                    sink.reset(g)
                }
                if(lane==2) {
                    val n=target-32
                    require(fileOffset<=Long.MAX_VALUE-n)
                    file.consume(fileOffset,record,32,n)
                    fileOffset+=n;fileRecords++
                } else fragment()
                filled=0;target=32
            }
        }
        terminal=false
    }

    private fun fragment(){
        require(u(32)==0x58564c4eL && u(36)==binding.session && u(40)==binding.epoch)
        val j=u(44);val t=u(48)
        val z=fields.getInt(52);val off=fields.getInt(56)
        val size=fields.getInt(60);val flags=fields.getInt(64)
        require(j!=0L && z in 1..maxAu && off in 0 until z && flags in 0..1)
        require(size==target-68 && size in 1..4028 && size<=z-off)
        if(off==0){
            require(j>seq)
            if(received!=0) truncatedAus++
            sink.checkAuSize(z)
            sink.begin(j,t)
            seq=j;pts=t;total=z;key=flags==1;received=0
        }
        require(j==seq && t==pts && z==total && key==(flags==1) && off==received)
        record.copyInto(buf,off,68,target)
        received+=size;videoRecords++
        if(received==total) {
            sink.packet(LxPacket(generation,seq,pts,key,buf,total))
            received=0;completed++
        }
    }
    fun end(){
        check(!terminal)
        terminal=true
        require(filled==0 && received==0){"truncated LX65 or NLVX"}
    }
}

// The only path to MediaCodec. A rejected reference invalidates dependent P pictures.
internal class LxIp(private val mode:LxMode, private val change:(Long)->Unit,
                    private val reject:(Long,Long,String)->Unit,private val submit:(LxPacket,Long)->Boolean):LxSink{
    private var seq=0L
    private var lastPts=0L
    private var time=0L
    private var waiting=true
    private var sets:LxSets?=null
    private var lostCount=0L
    private var partial=false
    override fun reset(generation:Long){
        seq=0;waiting=true;sets=null;partial=false
        change(generation)
    }
    fun lostReference(){ waiting=true;lostCount++ }
    override fun begin(seq:Long,rawPts:Long){
        if(this.seq==0L) time=rawPts else {
            val dt=(rawPts-lastPts) and 0xffffffffL
            require(dt in 1L..1000000L && time<=Long.MAX_VALUE-dt){"invalid AU timestamp"}
            time+=dt
            if(partial || seq!=this.seq+1) waiting=true
        }
        partial=true
        lastPts=rawPts
        this.seq=seq
    }
    override fun packet(au:LxPacket){
        check(partial && au.seq==seq && au.rawPts==lastPts)
        partial=false
        sets=LxSets.inspect(mode,au,sets,waiting)
        if(!au.key && waiting) {reject(au.generation,seq,"need-idr");return}
        val stamp=lostCount
        val sent=submit(au,time)
        waiting=!sent || lostCount!=stamp
        if(!sent) reject(au.generation,seq,"busy")
    }
}
