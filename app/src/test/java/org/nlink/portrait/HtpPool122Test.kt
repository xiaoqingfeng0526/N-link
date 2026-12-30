package org.nlink.portrait

import org.junit.Assert.*
import org.junit.Test

class HtpPool122Test {
    private class Graph(val broken:Boolean=false) : AutoCloseable {
        var closes=0
        override fun close(){closes++;if(broken)throw IllegalStateException("release")}
    }
    private val pool=HtpPool122<Graph>()
    private val owner=Any()
    private val first="wrinkles_v2"
    private fun save(graph:Graph=Graph(),id:String=first,cap:Int=3,stamp:Long=3) =
        pool.put(owner,7,id,"graphHash:ctxHash",graph,cap,stamp)
    @Test fun requiresCoolDeviceAndStrictSpareMemory(){
        val g=1L shl 30
        fun limit(spare:Long,hot:Int=1,low:Boolean=false,enabled:Boolean=true)=
            HtpPool122.limit(enabled,low,g+spare,g,hot)
        assertEquals(0,limit(3*g))
        assertEquals(1,limit(3*g+1))
        assertEquals(1,limit(5*g))
        assertEquals(3,limit(5*g+1))
        assertEquals(0,limit(8*g,2))
        assertEquals(0,limit(8*g,-1))
        assertEquals(0,limit(8*g,low=true))
        assertEquals(0,limit(8*g,enabled=false))
        assertEquals(0,HtpPool122.limit(true,false,Long.MAX_VALUE,-1,0))
    }
    @Test fun aHitIsBorrowedExclusivelyAndOldTimerCannotKillAnotherUse(){
        val e=save()!!
        val graph=pool.take(owner,7,first,e.identity,3,4)
        assertSame(e.value,graph)
        assertNull(pool.take(owner,7,first,e.identity,3,4))
        val newer=save(graph,stamp=7)!!
        pool.expire(e)
        assertEquals(0,graph.closes)
        pool.expire(newer)
        pool.expire(newer)
        assertEquals(1,graph.closes)
        assertEquals(0,pool.size())
    }
    @Test fun staleIdentityEpochClockOrLeaseIsNeverBorrowed(){
        for(i in 0..5){
            val e=save()!!
            assertNull(pool.take(if(i==0) Any() else owner,if(i==1) 8L else 7L,first,
                if(i==2)"changed" else e.identity, if(i==5)0 else 3,
                when(i){3->2L;4->3L+HtpPool122.TTL_MS;else->4L}))
            assertEquals(1,e.value.closes)
            assertEquals(0,pool.size())
        }
    }
    @Test fun shrinkingReleasesOtherSessionsAndRefusalKeepsCallerOwnership(){
        val a=save()!!
        val b=save(id="blemish_multihead")!!
        val c=save(id="body_skin_unify")!!
        assertEquals(3,pool.size())
        val other=Graph()
        assertNull(save(other))
        pool.trim(owner,7,1,4)
        assertEquals(1,pool.size())
        assertEquals(0,a.value.closes)
        assertEquals(1,b.value.closes)
        assertEquals(1,c.value.closes)
        assertNull(save(other,id="body_skin_unify",cap=1,stamp=5))
        assertNull(save(other,id="textured",stamp=5))
        assertEquals(0,other.closes)
        pool.trim(null,8,0,5)
        assertEquals(1,a.value.closes)
        assertEquals(3,pool.closed)
    }
    @Test fun closeErrorIsReportedWithoutLeakingOtherEntries(){
        val stale=save(Graph(true))!!
        val fine=save(id="body_skin_unify")!!
        pool.trim(null,8,0,100)
        assertEquals(0,pool.size())
        assertEquals(1,pool.closed)
        assertEquals(1,pool.errors)
        assertEquals(1,stale.value.closes)
        assertEquals(1,fine.value.closes)
    }
}
