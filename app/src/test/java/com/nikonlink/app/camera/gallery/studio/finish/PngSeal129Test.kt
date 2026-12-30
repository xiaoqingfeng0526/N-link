package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class PngSeal129Test {
    private val exif=byteArrayOf(73,73,42,0,8,0,0,0,0,0,0,0,0,0)
    private fun hash(b:ByteArray)=PublicationSeal12.toHex(PublicationSeal12.sha256().digest(b))
    private fun sample():ByteArray{
        val file=File.createTempFile("seal129",".png")
        try{
            val r=java.util.Random(129L)
            PngBandSink97(file,513,399,exif,null).use { sink->
                repeat(7){sink.write(IntArray(57*513){r.nextInt()},57)}
                sink.finish()
            }
            return file.readBytes()
        }finally{file.delete()}
    }
    @Test fun multipartAndSameLengthSubstitution(){
        val image=sample()
        assertTrue(image.size>3*131072)
        fun verify(b:ByteArray,sha:String=hash(b),h:Int=399):Boolean = try{
            PublicationSeal12.pngMatches(b.inputStream(),b.size.toLong(),513,h,sha){}
        }catch(_:java.io.IOException){false}
        assertTrue(verify(image))
        assertFalse(verify(image,h=398))
        assertFalse(verify(image,sha="a".repeat(64)))
        // Recompute the outer digest even for malformed streams so rejection tests the parser.
        for(index in listOf(0,18,29,40,65,131090,image.size-13,image.size-1)){
            val bad=image.clone()
            bad[index]=(bad[index].toInt() xor 1).toByte()
            assertFalse("CRC or structure at $index",verify(bad))
        }
        assertFalse(verify(image.copyOf(image.size-1)))
        assertFalse(verify(image+byteArrayOf(0)))
    }

    @Test fun interruptedReadClosesFileAndFails(){
        val image=sample()
        var closed=false
        val stream=object:ByteArrayInputStream(image){
            override fun close(){ closed=true;super.close() }
        }
        var steps=0
        assertThrows(CancellationException::class.java) {
            PublicationSeal12.pngMatches(stream,image.size.toLong(),513,399,hash(image)){
                if(++steps==9)throw CancellationException()
            }
        }
        assertTrue(closed)
    }
}
