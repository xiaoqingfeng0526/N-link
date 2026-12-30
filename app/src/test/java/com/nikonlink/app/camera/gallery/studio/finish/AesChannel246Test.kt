package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.IntBuffer
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import com.nikonlink.app.BuildConfig

class AesChannel246Test {
    private val rng=Random(246)
    private val a=AesCoefficients(FloatArray(99){(it%33)/32f},
        FloatArray(12){rng.nextFloat()-.5f},FloatArray(12*8*16*16){rng.nextFloat()-.5f})
    private fun oracle(local:Float=1f)=AesRender.QuantizedBoundaryRepair(a,
        AesLook("firered_edit_v1p1",.7f,local),11,52,83,37)
    private fun arm(select:Boolean):RawAes147{
        val dir=java.nio.file.Files.createTempDirectory("test246").toFile()
        try{
            dir.resolve(if(select)"raw-channel246" else "raw-channel246-audit").createNewFile()
            return RawAes147(2).also{it.configure246(dir)}
        }finally{dir.deleteRecursively()}
    }
    @Test fun allMasksUseCrossChannelInputAndCorrectOnlyFlaggedOutput(){
        for(l in listOf(0f,.5f,1f)){
            val ref=oracle(l)
            val fast=oracle(l)
            for(y in listOf(0,50,82,51))for(x in 0 until 37)for(m in 1..7){
                val src=rng.nextInt() or -0x1000000
                val exact=ref.pixelAt(src,x,y)
                val change=(if(m and 4==0)0 else 0xff0000) or (if(m and 2==0)0 else 0xff00) or (if(m and 1==0)0 else 255)
                val proposal=((8+m) shl 24) or ((exact xor change) and 0xffffff)
                assertEquals(exact,fast.channels246(src,x,y,proposal))
                val other=change.inv() and 0xffffff
                assertEquals(exact xor other,fast.channels246(src,x,y,proposal xor other))
            }
        }
    }
    @Test fun invalidAndAlphaInputsNeverTrustGpuChannels(){
        val ref=oracle()
        for(v in listOf(0x12345678,0x00445566,-1)){
            assertEquals(ref.pixelAt(v,5,0),ref.channels246(v,5,0,0))
            if(v!=-1)assertEquals(ref.pixelAt(v,5,0),ref.channels246(v,5,0,0x0900ff00))
        }
        for(tag in listOf(0,1,8,16,254,255))
            assertTrue(runCatching{ref.channels246(-1,0,0,(tag shl 24) or 1)}.isFailure)
    }
    @Test fun previewLimitsAndConflictingSwitches(){
        val dir=java.nio.file.Files.createTempDirectory("mode246").toFile()
        try{
            fun mode(arm:Int=2)=RawAes147(arm).also{it.configure246(dir)}.mode246
            assertEquals(0,mode())
            dir.resolve("raw-channel246").createNewFile()
            assertEquals(if(BuildConfig.BUILD_TYPE=="preview")2 else 0,mode())
            assertEquals(0,mode(1))
            dir.resolve("raw-channel246-audit").createNewFile()
            assertEquals(0,mode())
        }finally{dir.deleteRecursively()}
    }
    @Test fun shadowReturnsOracleAndProbeRejectsWrongCompanion(){
        if(BuildConfig.BUILD_TYPE!="preview")return
        val r=oracle()
        val exact=r.pixelAt(-1,0,2)
        val v=0x09000000 or ((exact xor 0xff00) and 0xffffff)
        fun test(select:Boolean,probe:Boolean):Int{
            val p=intArrayOf(v)
            arm(select).repair246(r,IntBuffer.wrap(intArrayOf(-1)),p,0,1,1,2,probe){}
            return p[0]
        }
        assertEquals(exact,test(false,false))
        assertTrue(runCatching{test(true,true)}.exceptionOrNull() is IllegalStateException)
    }
    @Test fun chunkOffsetAndCancellation(){
        if(BuildConfig.BUILD_TYPE!="preview")return
        val r=oracle()
        val data=IntArray(22){if(it%2==0)-1 else 0}
        val src=IntBuffer.wrap(IntArray(18){it or -0x1000000})
        val copy=data.clone()
        val a=arm(true)
        var checks=0
        assertEquals(9L,a.repair246(r,src,data,2,9,2,6,false){checks++})
        assertEquals(2,checks)
        for(i in data.indices)assertEquals(if(i in 2..19 && i%2==1)r.pixelAt(src[i-2],1,6+(i-2)/2) else copy[i],data[i])
        val e=runCatching{a.repair246(r,src,copy,2,9,2,6,false){throw java.util.concurrent.CancellationException()}}
        assertTrue(e.exceptionOrNull() is java.util.concurrent.CancellationException)
    }
}
