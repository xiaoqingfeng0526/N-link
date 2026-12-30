package com.nikonlink.app.camera.gallery.studio.finish
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
class SparseBatch15Test {
    private fun direct()=ByteBuffer.allocateDirect(8192*4).order(ByteOrder.nativeOrder())
    @Test fun partitionPreservesGlobalIndicesAndOriginalViews(){
        val a=direct()
        val b=direct()
        for(i in 0 until 8192)a.putInt(4*i,17*i)
        a.position(9);b.position(5)
        SparseBatch15().use { test ->
            for(n in listOf(2,4096,4097,8191,8192)){
                assertEquals(n,test.repair(a,b,n){x,y,k->
                    assertEquals(k*4,x.capacity())
                    assertEquals(k*4,y.capacity())
                    repeat(k){i-> y.putInt(4*i,x.getInt(4*i)+n)}
                    k
                })
                repeat(n){assertEquals(17*it+n,b.getInt(it*4))}
                assertEquals(9,a.position());assertEquals(5,b.position())
            }
            assertEquals(-1,test.repair(a,b,4096){x,_,n->if(x.getInt(0)==0)n else -1})
        }
    }
    @Test fun failureDrainsOtherWriterBeforeLeaving(){
        val a=direct();val b=direct()
        a.putInt(4096*4,1)
        SparseBatch15().use{test->
            val ex=runCatching {test.repair(a,b,8192){x,y,n->
                check(x.getInt(0)!=0)
                Thread.sleep(10)
                y.putInt(0,761)
                n
            }}
            assertTrue(ex.exceptionOrNull() is IllegalStateException)
            assertEquals(761,b.getInt(4096*4))
        }
    }
}
