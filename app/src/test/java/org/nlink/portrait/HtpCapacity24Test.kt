package org.nlink.portrait

import org.junit.Assert.assertEquals
import org.junit.Test

class HtpCapacity24Test {
    @Test fun cacheShrinksBeforeTheSystemRunsLow() {
        val g=1L shl 30
        assertEquals(0,HtpCapacity24.limit(true,10*g,g,false))
        assertEquals(0,HtpCapacity24.limit(false,2*g,g,false))
        assertEquals(1,HtpCapacity24.limit(false,3*g,g,false))
        assertEquals(1,HtpCapacity24.limit(false,4*g,g,true))
        assertEquals(2,HtpCapacity24.limit(false,4*g,g,false))
        assertEquals(0,HtpCapacity24.limit(false,0,-1,false))
    }
    @Test fun onlyIndependentWorkerCanExpandWithAdequateResources(){
        assertEquals(2,HtpCapacity24.workerThreads36(0,8,false))
        assertEquals(2,HtpCapacity24.workerThreads36(1,8,false))
        assertEquals(2,HtpCapacity24.workerThreads36(2,5,false))
        assertEquals(2,HtpCapacity24.workerThreads36(2,8,true))
        assertEquals(4,HtpCapacity24.workerThreads36(2,6,false))
        assertEquals(4,HtpCapacity24.workerThreads36(2,8,false))
    }
}
