package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawLease157Test {
    @get:Rule val temp=TemporaryFolder()
    private val base=560L shl 20
    private val chunk=128*1024
    private val data=ByteArray(chunk*2+17){(it*19).toByte()}
    private fun hash()=MessageDigest.getInstance("SHA-256")
    private fun available(room:()->Long)=object:File(temp.root.path){
        override fun getUsableSpace()=base+room()
    }
    private fun lease()=checkNotNull(RawLease157.open(temp.root){})
    private fun clean()=check(temp.root.listFiles()!!.none{it.name.startsWith("nlink-job-immutable-")})

    @Test fun sameDirectoryOwnerFreeToReadWhileSecondThreadStartsAndCloses() {
        val mount=available { data.size.toLong() }
        val pool=Executors.newSingleThreadExecutor()
        try{
            lease().use { a ->
                val digest=hash()
                val tiny=object:ByteArrayInputStream(data){
                    override fun available()=0
                    override fun read(b:ByteArray,off:Int,len:Int)=super.read(b,off,minOf(len,73))
                }
                check(a.copy(mount,tiny,data.size.toLong(),digest,{})==data.size.toLong())
                check(digest.digest().contentEquals(hash().digest(data)))
                val second=pool.submit<File> {
                    lease().use { b ->
                        check(a.file!=b.file && a.file.readBytes().contentEquals(data))
                        check(b.copy(mount,data.inputStream(),RawLease157.MAX_BYTES,hash(),{})==data.size.toLong())
                        check(b.file.readBytes().contentEquals(data))
                        b.file
                    }
                }.get(5,TimeUnit.SECONDS)
                check(!second.exists() && a.isOpen && a.file.readBytes().contentEquals(data))
            }
        }finally{pool.shutdownNow()}
        clean()
    }

    @Test fun lossBetweenWritesStopsBeforeSecondChunkAndRestoresClaim() {
        var pressure=false
        val mount=available { if(pressure)0L else 4L*chunk }
        lease().use { owner->
            val failure=runCatching{
                owner.copy(mount,data.inputStream(),RawLease157.MAX_BYTES,hash()){
                    if(owner.file.length()>=chunk)pressure=true
                }
            }.exceptionOrNull()
            check(failure is IOException && owner.file.length()==chunk.toLong())
        }
        clean()
        pressure=false
        check(GuidedBandTone.rawRoom157(mount)==4L*chunk)
    }

    @Test fun zeroReadOversizeCancelAndOtherReservationsFailClosed(){
        check(RawLease157.MAX_BYTES==256L*1024*1024)
        val mount=available { 2L*chunk }
        for(kind in listOf("zero","cancel","over","reserved")){
            val other=if(kind=="reserved")GuidedBandTone.reserveShare156(mount,chunk) else 0L
            try{
                lease().use { owner->
                    val source=object:ByteArrayInputStream(data){
                        override fun read(b:ByteArray,off:Int,len:Int)=if(kind=="zero")0 else super.read(b,off,len)
                    }
                    val error=runCatching{
                        owner.copy(mount,source,if(kind=="over")chunk.toLong() else RawLease157.MAX_BYTES,hash()){
                            if(kind=="cancel"&&owner.file.length()>0)throw CancellationException()
                        }
                    }.exceptionOrNull()
                    check(if(kind=="cancel")error is CancellationException else error is IOException)
                    check(owner.file.length()==if(kind=="cancel"||kind=="over")chunk.toLong() else 0L)
                }
            }finally{ if(other>0)GuidedBandTone.releaseShare156(other) }
            clean()
            check(GuidedBandTone.rawRoom157(mount)==2L*chunk)
        }
    }
}
