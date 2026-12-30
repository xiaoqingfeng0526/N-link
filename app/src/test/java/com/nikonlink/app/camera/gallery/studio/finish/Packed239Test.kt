package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

class Packed239Test {
    @Test fun syncJpegOnlyNeverWorkerOrPng() {
        for(packed in listOf(false,true)) for(slots in listOf(-1,0,1,2,3)) for(png in listOf(false,true))
            assertEquals(packed && slots==0 && !png, Packed239.open(packed,slots,png)!=null)
    }

    @Test fun onlyReusableAfterWriteReturnsOnOwner() {
        val pool=requireNotNull(Packed239.open(true,0,false))
        val band=IntArray(12){it}
        assertNull(pool.take())
        pool.written(band)
        val ex=AtomicReference<Throwable?>()
        Thread{ex.set(runCatching{pool.take()}.exceptionOrNull())}.apply { start();join() }
        assertTrue(ex.get() is IllegalStateException)
        assertThrows(IllegalStateException::class.java){pool.written(IntArray(12))}
        assertSame(band,pool.take())
        assertNull(pool.take())
        assertNull(Packed239.open(true,0,false)!!.take())
    }

    @Test fun interruptedWriterCannotSupplyTheRetry() {
        val pool=Packed239.open(true,0,false)!!
        val first=IntArray(9){it}
        pool.written(first)
        fun write(rows:IntArray, encoder:()->Unit) {
            encoder()
            pool.written(rows)
        }
        assertThrows(CancellationException::class.java) {
            write(requireNotNull(pool.take())) {
                assertNull(pool.take())
                throw CancellationException()
            }
        }
        assertNull(pool.take())
        assertNull(Packed239.open(true,0,false)!!.take())
    }
}
