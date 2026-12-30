package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RawAes139Test {
    @Test fun hotReadSkipsInFlightPredictionAndCanceledResultIsNeverVisible() {
        val memo=AesPredictionMemo12<Int,String>()
        val before=CountDownLatch(1)
        val release=CountDownLatch(1)
        val pool=Executors.newFixedThreadPool(2)
        try {
            memo.obtain(0,{},{"zero"},{})
            val producer=pool.submit<String>{
                memo.obtain(1,{},{
                    before.countDown()
                    check(release.await(10,TimeUnit.SECONDS))
                    "one"
                },{})
            }
            assertTrue(before.await(5,TimeUnit.SECONDS))
            val read=pool.submit<Pair<String?,String?>>{memo.cached139(0) to memo.cached139(1)}
            assertEquals("zero" to null,read.get(3,TimeUnit.SECONDS))
            release.countDown()
            assertEquals("one",producer.get(3,TimeUnit.SECONDS))
            var aborted=false
            assertThrows(CancellationException::class.java){
                memo.obtain(2,{if(aborted)throw CancellationException()},{aborted=true;"invalid"},{})
            }
            assertNull(memo.cached139(2))
            for(i in 2..8)memo.obtain(i,{},{i.toString()},{})
            assertNull(memo.cached139(0))
            assertEquals("one",memo.cached139(1))
            assertEquals("2",memo.cached139(2))
        }finally{release.countDown();pool.shutdownNow()}
    }

    @Test fun aesInputHasExactlyRawGainsAndCannotFallThroughToPlainPoint() {
        val b=BasicAdjust(temperature=15f,tint=-3f,exposure=.5f)
        assertEquals(b,RawAes139.gains(b.copy(vibrance=12f,contrast=3f)))
        assertNotEquals(b,RawAes139.gains(b.copy(temperature=0f)))
        val q=FinishRecipe(color=ColorLayer(aes=AesLook(AesStyle.STEP.wireId)),export=ExportLayer(sizeMode=SizeMode.SOURCE))
        assertTrue(RawAes139.accepts(q))
        assertFalse(RawPoint138.accepts(q))
        assertFalse(RawAes139.accepts(q.copy(color=q.color.copy(aes=AesLook("unknown")))))
        assertFalse(RawAes139.accepts(q.copy(color=q.color.copy(aes=AesLook(AesStyle.STEP.wireId,0f)))))
        assertFalse(RawAes139.accepts(q.copy(color=q.color.copy(aes=AesLook(AesStyle.STEP.wireId,1f,Float.NaN)))))
        assertFalse(RawAes139.accepts(q.copy(color=q.color.copy(adjust=Adjust(basic=b.copy(shadows=50f))))))
        assertFalse(RawAes139.accepts(q.copy(export=q.export.copy(ultraHdr=true))))
    }
}
