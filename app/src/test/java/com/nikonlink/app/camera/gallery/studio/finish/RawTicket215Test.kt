package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawTicket215Test {
    @get:Rule val temp=TemporaryFolder()
    private val preview=BuildConfig.BUILD_TYPE=="preview"

    @Test fun spoolDefaultsDoNotDependOnThePhotoOrOverrideCpuRecovery() {
        val current=BaseColorRuntime.Prepared(null,null){}
        val jpeg=File(temp.root,"finish-raw-graph-new.jpg")
        val png=File(temp.root,"finish-raw-graph-next.png")
        assertEquals(0,RawGpu194.spoolArm215(jpeg,null))
        for(f in listOf(jpeg,png))assertEquals(if(preview)2 else 0,RawGpu194.spoolArm215(f,current))
        current.useCpuOnly()
        assertEquals(0,RawGpu194.spoolArm215(jpeg,current))
        temp.newFile("raw-tail194-live")
        assertEquals(0,RawGpu194.spoolArm215(png,current))
        current.close()
    }

    @Test fun cpuOverrideAndAmbiguousProbeBothWinOverAutomaticDispatch() {
        val current=BaseColorRuntime.Prepared(null,null){}
        val output=File(temp.root,"finish-raw-graph-next.jpg")
        temp.newFile("raw-tail194-audit")
        assertEquals(if(preview)1 else 0,RawGpu194.spoolArm215(output,current))
        val cpu=temp.newFile("raw-tail215-cpu")
        assertEquals(0,RawGpu194.spoolArm215(output,current))
        check(cpu.delete())
        temp.newFile("raw-tail194-live")
        assertEquals(0,RawGpu194.spoolArm215(output,current))
        current.close()
    }

    @Test fun uncleanGpuReleaseCannotStartAnotherWholeImage() {
        AesRetryWholeImage().requireCleanRetry215()
        val retry=AesRetryWholeImage()
        val lost=RawGpu194.Lost195()
        retry.addSuppressed(lost)
        assertSame(lost,runCatching { retry.requireCleanRetry215() }.exceptionOrNull())
        val cancelled=java.util.concurrent.CancellationException()
        retry.addSuppressed(cancelled)
        assertSame(cancelled,runCatching { retry.requireCleanRetry215() }.exceptionOrNull())
    }

    @Test fun movingInteriorAndBandEdgesAreComparedIncludingOneRowTail() {
        for(w in listOf(1,4096,6064,8288)){
            for(x in 0 until w)assertTrue(RawGpu194.sample215(x,0,w,0,96))
            for(top in listOf(96,2400,5519)){
                val n=if(top==5519)1 else 96
                for(y in 0 until n){
                    assertTrue(RawGpu194.sample215(0,y,w,top,n))
                    assertTrue(RawGpu194.sample215(w-1,y,w,top,n))
                    if(w>512)assertTrue((1..512).any { RawGpu194.sample215(it,y,w,top,n) })
                }
            }
        }
        assertEquals(64,(1..64).map{y->(1..512).first{RawGpu194.sample215(it,y,6064,96,96)}}.distinct().size)
    }
}
