package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import org.junit.Test

class ShareStorage156Test {
    private val floor=512L shl 20
    private val size=4L shl 20
    private val cache=object:File("fake156"){
        override fun getUsableSpace()=floor+size
    }
    private fun free() {
        val n=GuidedBandTone.reserveShare156(cache,size.toInt())
        check(n==size)
        GuidedBandTone.releaseShare156(n)
    }
    @Test fun shortReadsNoLengthAndRevalidationBounds(){
        val bytes=ByteArray(127_753){(it*43).toByte()}
        val provider=object:ByteArrayInputStream(bytes){
            override fun available()=0
            override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(len,7))
        }
        val data=ByteArrayOutputStream()
        val copied=ShareCopy156.transfer(cache,provider,data,{})
        check(copied.first==bytes.size.toLong())
        check(data.toByteArray().contentEquals(bytes))
        check(copied==ShareCopy156.transfer(cache,bytes.inputStream(),null,{},copied.first))
        val tooLong=runCatching { ShareCopy156.transfer(cache,bytes.inputStream(),null,{},copied.first-1) }
        check(tooLong.isFailure)
        check(ShareCopy156.MAX_BYTES>=100_000_000L*8)
        free()
    }
    @Test fun noProgressOrPartialWriteOrCancelCannotKeepReservation(){
        val bytes=ByteArray(250_000)
        for(fault in listOf("stop","write","cancel")){
            val source=object:ByteArrayInputStream(bytes){
                override fun read(b:ByteArray,off:Int,len:Int):Int {
                    if(fault=="stop"&&pos>0)return 0
                    return super.read(b,off,len)
                }
            }
            var writes=0
            val sink=object:OutputStream(){
                override fun write(b:Int)=error("Unexpected single-byte")
                override fun write(b:ByteArray,off:Int,len:Int){
                    writes++
                    if(fault=="write")throw IOException("no space")
                }
            }
            val failure=runCatching{
                ShareCopy156.transfer(cache,source,sink,{
                    if(writes==1 && fault=="cancel")throw CancellationException()
                })
            }.exceptionOrNull()
            check(writes==1)
            check(when(fault){
                "stop" -> failure is IllegalStateException
                "write" -> failure is IOException
                else -> failure is CancellationException
            })
            free()
        }
    }
    @Test fun renewClaimMustNoticeNewPressureBeforeNextWrite(){
        var consumed=0L
        val rolling=object:File("fake rolling"){
            override fun getUsableSpace()=floor+size-consumed
        }
        val output=object:OutputStream(){
            override fun write(b:Int)=error("single byte")
            override fun write(b:ByteArray,off:Int,len:Int){
                check(runCatching{GuidedBandTone.reserveShare156(cache,1)}.exceptionOrNull() is IOException)
                consumed+=len
            }
        }
        val more=ByteArray(size.toInt()+1).inputStream()
        val failure=runCatching{ShareCopy156.transfer(rolling,more,output,{})}.exceptionOrNull()
        check(failure is IOException && consumed==size)
        free()
    }
}
