package com.nikonlink.app.camera.gallery.studio.finish

/** One Preview RAW publication. No global owner, perf route, additional I/O, or frame retention.
 * Owner bins are disjoint. CRC, channel, Basic and Develop are nested. The optional encoder
 * worker is joined by QueuedBands101.finish before done. Nothing here is a GPU timer. */
internal class RawSpan192 {
    private var origin=0L;private var guideEnd=0L;private var loop=0L;private var stop=0L;private var done=0L
    private var startRead=0L;private var read=0L;private var basic=0L;private var develop=0L
    private var render=0L;private var submit=0L;private var slots=0;private var png=false
    private var written=0L;private var bands=0;private var toned=0L;private var developed=0L
    private var readIo=0L;private var writeIo=0L;private var readCheck=0L;private var writeCheck=0L
    private var rowsIn=0L;private var rowsOut=0L
    private var workerWrite=0L;private var workerFinish=0L;private var workerRows=0L

    fun begin(){origin=System.nanoTime()}
    fun guided(){guideEnd=System.nanoTime()}
    fun loop(mark:Long,queue:Int,lossless:Boolean){loop=mark;slots=queue;png=lossless}
    fun reading(){startRead=System.nanoTime()}
    fun received(){read+=System.nanoTime()-startRead}
    fun body(mark:Long){render+=System.nanoTime()-mark}
    fun frame(mark:Long,n:Int){submit+=System.nanoTime()-mark;written+=n;bands++}
    fun finishing(){stop=System.nanoTime()}
    fun complete(){done=System.nanoTime()}
    fun clock()=System.nanoTime()
    fun basic(mark:Long,n:Int){basic+=System.nanoTime()-mark;toned+=n}
    fun develop(mark:Long,n:Int){develop+=System.nanoTime()-mark;developed+=n}
    fun io(mark:Long,write:Boolean){val dt=System.nanoTime()-mark;if(write)writeIo+=dt else readIo+=dt}
    fun crc(mark:Long,write:Boolean,n:Int){
        val dt=System.nanoTime()-mark
        if(write){writeCheck+=dt;rowsIn+=n}else{readCheck+=dt;rowsOut+=n}
    }
    fun worker(mark:Long,n:Int){
        val dt=System.nanoTime()-mark
        if(n>0){workerWrite+=dt;workerRows+=n}else workerFinish+=dt
    }
    // The report exists only on a successfully finished encoder, never on a canceled/partial ticket.
    fun summary():String? {
        if(origin==0L || guideEnd==0L || loop==0L || stop==0L || done==0L)return null
        return "SPAN192 guideNs="+(guideEnd-origin)+" setupNs="+(loop-guideEnd)+" loopNs="+(done-loop)+
            " slots=$slots png="+(if(png)1 else 0)+" bands=$bands rows=$written"+
            " readNs=$read basicNs=$basic basicRows=$toned bodyNs=$render developNs=$develop developRows=$developed"+
            " frameNs=$submit flushNs="+(done-stop)+" otherNs="+(stop-loop-read-render-submit)+
            " channelWriteNs=$writeIo channelReadNs=$readIo writeCrcNs=$writeCheck readCrcNs=$readCheck"+
            " writeCrcRows=$rowsIn readCrcRows=$rowsOut workerRows=$workerRows codecWriteNs=$workerWrite codecFinishNs=$workerFinish"
    }
}

/** The worker clocks overlap producer activity. A synchronous codec is covered by frame/flush. */
internal fun ExportBandSink.job192(span:RawSpan192?):ExportBandSink {
    if(span==null)return this
    val sink=this
    return try{
        object:ExportBandSink{
            override fun write(pixels:IntArray,rows:Int){
                val t=span.clock();sink.write(pixels,rows);span.worker(t,rows)
            }
            override fun finish(){
                val t=span.clock();sink.finish();span.worker(t,0)
            }
            override fun close()=sink.close()
        }
    }catch(t:Throwable){sink.close();throw t}
}
