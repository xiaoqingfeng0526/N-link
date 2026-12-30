package com.nikonlink.app.camera.gallery.studio.finish
import com.nikonlink.portrait.pixelmaster.Dx3Portrait77
import org.junit.Assert.*
import org.junit.Test

class Portrait79Test {
    @Test fun sessionFixedAcrossBorrowAndRetry(){
        for(first in listOf(true,false)){
            val tr=ExportPerf.Trace("F")
            assertEquals(first,PortraitHost.legacy79(tr){first})
            assertEquals(first,PortraitHost.legacy79(tr){error("reread within same task")})
            assertEquals(!first,PortraitHost.legacy79(ExportPerf.Trace("F")){!first})
        }
    }
    @Test fun nestingAndThrowDoNotLeakCounterOrMode(){
        val a=Dx3Portrait77(true)
        val b=Dx3Portrait77(false)
        assertNull(Dx3Portrait77.current())
        Dx3Portrait77.scoped(a){
            assertSame(a,Dx3Portrait77.current())
            try{
                Dx3Portrait77.scoped(b){
                    assertSame(b,Dx3Portrait77.current())
                    throw InterruptedException()
                }
            }catch(expected:InterruptedException){}
            assertSame(a,Dx3Portrait77.current())
        }
        assertNull(Dx3Portrait77.current())
    }
    @Test fun differentWorkerIsIndependent(){
        val a=Dx3Portrait77(true)
        Dx3Portrait77.scoped(a){
            val other=java.util.concurrent.FutureTask { Dx3Portrait77.current() }
            Thread(other).start()
            assertNull(other.get(5,java.util.concurrent.TimeUnit.SECONDS))
            assertSame(a,Dx3Portrait77.current())
        }
    }
}
