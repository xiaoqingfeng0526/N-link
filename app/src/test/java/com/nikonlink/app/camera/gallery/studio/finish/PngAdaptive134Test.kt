package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.util.Random
import java.util.concurrent.CancellationException
import java.util.zip.InflaterInputStream
import org.junit.Test

class PngAdaptive134Test {
    private val tiff=byteArrayOf(73,73,42,0,8,0,0,0,0,0,0,0,0,0)
    private val w=901
    private val h=624
    private fun photo():IntArray {
        val random=Random(134L)
        fun n()=120+random.nextInt(4)
        return IntArray(w*h){ i->
            if(i/w in 224..391)0xff191919.toInt()
            else (n() shl 16) or (n() shl 8) or n()
        }
    }
    private fun encode(input:IntArray,rows:Int,huffman:Boolean,adaptive:Boolean,queue:Boolean=false):Pair<ByteArray,ExportPerf.Trace>{
        val t=ExportPerf.Trace("F")
        if(huffman)t.maximum("pngHuff101",1)
        if(adaptive)t.maximum("pngAdaptive134",1)
        val plan=PngPolicy134.plan(t,w,h,1L shl 20){true}
        val f=File.createTempFile("png-adapt", ".png")
        try {
            val sink=if(queue)QueuedBands101(h,1,t,{},{1},"test-encoder134"){poll->
                PngBandSink97(f,w,h,tiff,Runnable {poll()},huffman,plan)
            }else PngBandSink97(f,w,h,tiff,null,huffman,plan)
            sink.use{
                for(top in 0 until h step rows){
                    val n=minOf(rows,h-top)
                    it.write(input.copyOfRange(top*w,(top+n)*w),n)
                }
                it.finish()
            }
            val image=f.readBytes()
            val digest=PublicationSeal12.toHex(PublicationSeal12.sha256().digest(image))
            check(PublicationSeal12.pngMatches(image.inputStream(),image.size.toLong(),w,h,digest){})
            val packed=ByteArrayOutputStream()
            val bytes=DataInputStream(image.inputStream())
            bytes.readLong()
            var exif=0
            while(bytes.available()>0){
                val chunk=ByteArray(bytes.readInt())
                val key=bytes.readInt()
                bytes.readFully(chunk)
                bytes.readInt()
                if(key==0x65584966){check(chunk.contentEquals(tiff));exif++}
                if(key==0x49444154)packed.write(chunk)
            }
            check(exif==1)
            DataInputStream(InflaterInputStream(packed.toByteArray().inputStream())).use{ stream->
                val row=ByteArray(w*3)
                for(y in 0 until h){
                    check(stream.read()==1)
                    stream.readFully(row)
                    for(i in row.indices){
                        val original=input[y*w+i/3]
                        val value=((row[i].toInt()+(if(i<3)0 else row[i-3].toInt())) and 255)
                        row[i]=value.toByte()
                        check(value==((original ushr (16-i%3*8)) and 255))
                    }
                }
                check(stream.read()==-1)
            }
            return image to t
        } finally { f.delete() }
    }

    @Test fun unchangedRasterAcrossStreamingAndQueuedBands(){
        val a=photo()
        val (serial,t)=encode(a,64,false,true)
        check(t.value("pngAdaptive134Active")==1L&&t.value("pngAdaptive134High")>0L)
        check(t.value("pngAdaptive134Low")>0L&&t.value("pngAdaptive134Switch")>=2L)
        check(t.value("pngAdaptive134Sampled")<=h*(3L*w+1)/16)
        check(serial.contentEquals(encode(a,96,false,true,true).first))
        check(encode(a,64,true,true).first.contentEquals(encode(a,96,true,false).first))
    }

    @Test fun solidAndPeriodicInputsRetainNormalDeflate(){
        val random=Random(91)
        val line=IntArray(w){random.nextInt()}
        for(input in listOf(IntArray(w*h),IntArray(w*h){line[it%w]})){
            val old=encode(input,64,false,false).first
            val (current,t)=encode(input,96,false,true)
            check(t.value("pngAdaptive134High")==0L)
            check(old.contentEquals(current))
        }
    }

    @Test fun policyRequiresExplicitOptInSpaceAndPressureAndHonoursHuffPriority(){
        val trace=ExportPerf.Trace("F")
        val sum=1L shl 20
        fun pass():Boolean=error("pressure check should not run")
        check(PngPolicy134.plan(trace,w,h,sum,::pass)==null)
        trace.maximum("pngAdaptive134",1)
        check(PngPolicy134.plan(trace,w,h,sum-1,::pass)==null)
        check(PngPolicy134.plan(trace,32,h,sum,::pass)==null)
        check(PngPolicy134.plan(trace,12000,h,sum,::pass)==null)
        check(PngPolicy134.plan(trace,w,h,sum){false}==null)
        check(PngPolicy134.plan(trace,w,h,sum){true}!=null)
        trace.maximum("pngHuff101",1)
        check(PngPolicy134.plan(trace,w,h,sum,::pass)==null)
        check(trace.value("pngAdaptive134Declined")==5L)
        check(trace.value("pngAdaptive134Active")==0L)
        check(trace.value("pngAdaptive134Budget")==sum)
    }

    @Test fun cancelledOrIncompleteNeverReportsOrLeaksPartialOutput(){
        val input=photo()
        for(cancel in listOf(true,false)){
            val file=File.createTempFile("png-adapt",".png")
            var polls=0
            var reports=0
            try{
                val failure=runCatching{
                    PngBandSink97(file,w,h,tiff,Runnable{
                        if(cancel&&++polls==20)throw CancellationException()
                    },false){reports++}.use{
                        it.write(input,h-1)
                        it.finish()
                    }
                }.exceptionOrNull()
                check(if(cancel)failure is CancellationException else failure is IllegalStateException)
                check(file.length()==0L&&reports==0)
            }finally{file.delete()}
        }
    }
}
