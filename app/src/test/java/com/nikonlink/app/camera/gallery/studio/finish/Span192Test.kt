package com.nikonlink.app.camera.gallery.studio.finish

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class Span192Test {
    private class Sink(val broken:Boolean=false):ExportBandSink{
        val rows=mutableListOf<Int>();var done=false;var closed=false
        override fun write(pixels:IntArray,rows:Int){
            if(broken)throw IOException("write fault")
            this.rows.addAll(pixels.take(rows))
        }
        override fun finish(){done=true}
        override fun close(){closed=true}
    }
    @Test fun joinsWorkerBeforeReporting(){
        assertNull(RawSpool145(2).also{it.request(false)}.span192)
        assertNull(RawSpool145(1).also{it.request(true)}.span192)
        val sink=Sink()
        assertSame(sink,sink.job192(null))
        val watch=RawSpan192()
        watch.begin();watch.guided();watch.loop(watch.clock(),2,false)
        QueuedBands101(5,2,null,{},{1},"trace192"){sink.job192(watch)}.use { output->
            for(pixels in listOf(intArrayOf(1,2,3),intArrayOf(4,5))){
                val n=pixels.size
                watch.reading();watch.basic(watch.clock(),n);watch.received()
                val s=watch.clock();watch.develop(watch.clock(),n);watch.body(s)
                val t=watch.clock();output.write(pixels,n);watch.frame(t,n)
            }
            watch.finishing();output.finish()
        }
        assertNull(watch.summary())
        watch.complete()
        val fields=checkNotNull(watch.summary()).split(" ").drop(1).associate{
            it.substringBefore("=") to it.substringAfter("=").toLong()}
        assertEquals(listOf(1,2,3,4,5),sink.rows)
        assertTrue(sink.done&&sink.closed)
        assertTrue(fields.values.all{it>=0})
        assertEquals(2L,fields.getValue("bands"))
        listOf("rows","workerRows","basicRows","developRows").forEach{assertEquals(5L,fields.getValue(it))}
        assertEquals(fields.getValue("loopNs"),
            listOf("readNs","bodyNs","frameNs","flushNs","otherNs").sumOf{fields.getValue(it)})
    }
    @Test fun failedEncoderIsNotACompletedTicket(){
        val w=RawSpan192()
        val sink=Sink(true)
        assertThrows(IOException::class.java){
            sink.job192(w).use{it.write(intArrayOf(12),1)}
        }
        assertTrue(sink.closed);assertFalse(sink.done);assertNull(w.summary())
    }
}
