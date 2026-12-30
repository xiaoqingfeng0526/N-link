package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Test
import org.junit.Assert.*

class GuideFence24Test {
    @Test fun recoveryIsIndependentOfFaultInjection() {
        fun select(vararg flags:String)=GuideFence24.policy(true){it in flags}
        assertEquals(GuideFence24.Policy.DISABLED,GuideFence24.policy(false){error("no disk reads")})
        assertEquals(GuideFence24.Policy.RECOVER,select())
        assertEquals(GuideFence24.Policy.RECOVER,select("guide-timeout24"))
        assertEquals(GuideFence24.Policy.RECOVER,select("guide-recover24"))
        assertEquals(GuideFence24.Policy.INJECT,select("guide-recover24","guide-timeout24"))
        assertEquals(GuideFence24.Policy.DISABLED,select("guide-recover24-off"))
        assertEquals(GuideFence24.Policy.DISABLED,select("guide-recover24-off","guide-recover24","guide-timeout24"))
    }
    @Test fun busyDoesNotReleaseOrPermitAnUpload(){
        val f=GuideFence24()
        val released=mutableListOf<Long>()
        assertTrue(f.defer(9L,100L))
        repeat(7){i->
            assertEquals(GuideFence24.Result.SCALAR,
                f.beforeUpload(100L+i,{assertEquals(9L,it);GuideFence24.Wait.PENDING},{released.add(it)}))
            assertTrue(f.pinned)
            assertTrue(released.isEmpty())
        }
        assertEquals(GuideFence24.Result.READY,f.beforeUpload(108L,
            {assertEquals(9L,it);GuideFence24.Wait.SIGNAL},{released.add(it)}))
        assertFalse(f.pinned)
        assertEquals(GuideFence24.Result.READY,f.beforeUpload(109L,{error("unexpected poll")},{error("release twice")}))
        f.close{released.add(it)}
        assertEquals(listOf(9L),released)
    }

    @Test fun repeatedDeadlineDoesNotRearm(){
        val f=GuideFence24(true)
        assertTrue(f.injectOnce)
        assertTrue(f.defer(30L,0L))
        assertFalse(f.injectOnce)
        assertEquals(GuideFence24.Result.READY,f.beforeUpload(777L,{GuideFence24.Wait.SIGNAL},{assertEquals(30L,it)}))
        assertFalse(f.defer(31L,800L)) // caller owns and deletes this one
        assertEquals(GuideFence24.Result.STOP,f.beforeUpload(900L,{error("poll")},{error("release")}))
        f.close{error("double delete")}
    }

    @Test fun hungGpuDisablesUntilClose(){
        val f=GuideFence24()
        assertFalse(f.injectOnce)
        assertTrue(f.defer(45L,-1L))
        assertEquals(GuideFence24.Result.SCALAR,f.beforeUpload(499_999_998L,{GuideFence24.Wait.PENDING},{error("release")}))
        assertEquals(GuideFence24.Result.STOP,f.beforeUpload(499_999_999L,{GuideFence24.Wait.PENDING},{error("release")}))
        assertEquals(GuideFence24.Result.STOP,f.beforeUpload(600_000_000L,{error("poll")},{error("release")}))
        var deletes=0
        repeat(2){f.close{assertEquals(45L,it);deletes++}}
        assertEquals(1,deletes)
    }

    @Test fun glErrorCannotResume(){
        val f=GuideFence24()
        assertTrue(f.defer(1L,0L))
        assertThrows(IllegalStateException::class.java){
            f.beforeUpload(1L,{GuideFence24.Wait.ERROR},{error("release")})
        }
        assertEquals(GuideFence24.Result.STOP,f.beforeUpload(2L,{error("poll")},{error("release")}))
        assertTrue(f.pinned)
        f.close{assertEquals(1L,it)}
    }

    @Test fun cancellationKeepsOwnerUntilClose(){
        val f=GuideFence24()
        assertThrows(IllegalArgumentException::class.java){f.defer(0L,1L)}
        assertTrue(f.defer(123L,2L))
        assertThrows(IllegalStateException::class.java){f.defer(456L,3L)}
        assertThrows(java.util.concurrent.CancellationException::class.java){
            f.beforeUpload(5L,{throw java.util.concurrent.CancellationException()},{error("release")})
        }
        assertTrue(f.pinned)
        f.close{assertEquals(123L,it)}
        assertFalse(f.pinned)
        assertEquals(GuideFence24.Result.STOP,f.beforeUpload(6L,{error("poll")},{error("release")}))
    }
}
