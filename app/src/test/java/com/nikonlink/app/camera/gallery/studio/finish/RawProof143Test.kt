package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class RawProof143Test {
    private fun raw()=RawProof143().apply{supplier();seed();transfer()}
    private fun fields(p:RawProof143,ok:Boolean=true)=p.summary(ok).split(' ').drop(1)
        .associate{it.substringBefore('=') to it.substringAfter('=').toLong()}

    @Test fun eligibilityIsNotReuseAndHotLookupIsNotReanalysis(){
        val cold=raw().apply{admit();prepared(true);beginBind();borrowed()}
        val normal=fields(cold)
        assertEquals(1L,normal["reuse"]!!)
        assertEquals(0L,normal["fresh"]!!)
        val mismatch=fields(raw().apply{admit();prepared(true);beginBind();preparedAgain()})
        assertEquals(0L,mismatch["reuse"]!!)
        assertEquals(1L,mismatch["refused"]!!)
        val denied=fields(raw().apply{prepared(false);beginBind();preparedAgain()})
        assertEquals(0L,denied["admit"]!!)
        assertEquals(1L,denied["refused"]!!)
        val hot=fields(RawProof143().apply{prepared(false);beginBind();preparedAgain()})
        assertEquals(1L,hot["hot"]!!)
        assertEquals(0L,hot["refused"]!!)
        assertEquals(1L,hot["fresh"]!!)
        assertNotEquals(hot["ordinal"],normal["ordinal"])
    }
    @Test fun retryAndEmptyAreDistinctFromRealBorrow(){
        val copied=fields(raw().apply{admit();prepared(true);beginBind();copiedEmpty()})
        assertEquals(1L,copied["empty"]!!)
        assertEquals(0L,copied["reuse"]!!)
        val p=raw().apply{admit();prepared(true);beginBind();borrowed();retry();beginBind()}
        val aborted=fields(p,false)
        assertEquals(0L,aborted["done"]!!)
        assertEquals(1L,aborted["reuse"]!!)
        assertEquals(2L,aborted["bind"]!!)
        p.borrowed()
        assertEquals(2L,fields(p)["reuse"]!!)
        assertEquals(1L,fields(p)["retry"]!!)
    }
    @Test fun synchronousScopeIsolatedAndCleared(){
        val ledger=FinishLedger47()
        fun task(n:String)=ledger.begin(FinishPending47(n,"private content","secret-name",true))
        val a=task("test1")
        val b=task("test2")
        FinishProgress47.rendering(a){
            val proof=checkNotNull(FinishProgress47.current()).begin143()
            assertSame(proof,a.begin143())
            assertThrows(CancellationException::class.java){
                FinishProgress47.rendering<Unit>(b){
                    assertNotSame(proof,checkNotNull(FinishProgress47.current()).begin143())
                    throw CancellationException("expected")
                }
            }
            assertNull(b.proof143)
            assertSame(a,FinishProgress47.current())
            assertTrue(proof.summary(false).matches(Regex("PROOF143( [a-zA-Z]+=(-?[0-9]+))+")))
            assertFalse(proof.summary(false).contains("test1"))
        }
        assertNull(a.proof143)
        assertNull(FinishProgress47.current())
    }
}
