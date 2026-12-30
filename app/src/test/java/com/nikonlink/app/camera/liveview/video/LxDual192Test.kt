package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** USB.md does not define dual-IN media framing. Discovery alone must not authorise LX65 file traffic. */
class LxDual192Test {
    private fun port(dual:Boolean, swap:Boolean=false)=PortFixture87().apply {
        if (dual) {
            config=(config+hex("07058202000200")).also { it[2]=39; it[13]=3 }
            map=(map+hex("028202000002010000040000")).also {
                it[6]=60; it[20]=3
                if (swap) { it[37]=0x82.toByte(); it[49]=0x81.toByte(); expectedAddress=0x82 }
            }
        }
        val bytes=ByteBuffer.allocate(33).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x3536584c).putInt(1).putInt(1).putInt(3).putInt(2).putInt(1)
            .putLong(0L).put(0x4f).array()
        nextRead={ data -> bytes.copyInto(data); bytes.size }
    }

    @Test fun discoverySeparatesBothRolesButProtocolHasNoDualMediaContract() {
        for (swap in listOf(false,true)) {
            val disk=mutableListOf<Int>()
            val discovery=port(true,swap)
            val roles=LxDiscovery87.inspect(discovery)
            assertEquals(discovery.expectedAddress,roles.monitor)
            assertEquals(if(swap) 0x81 else 0x82,roles.file)
            assertTrue(discovery.reads==0 && discovery.polls==0)
            discovery.close()
            val p=port(true,swap)
            val ex=runCatching { consume(p,disk) }.exceptionOrNull()
            println("DUAL192 swap=$swap claims="+roles.monitor+","+roles.file+" controls="+p.controls.size+" polls="+p.polls+" replies="+p.kinds+" reads="+p.reads+" file="+disk+" closes="+p.closes+" error="+ex?.javaClass?.simpleName)
            assertTrue(ex is IllegalArgumentException)
            assertTrue(disk.isEmpty() && p.reads==0 && p.replies.isEmpty() && p.polls==0)
            assertEquals(1,p.closes)
        }
    }
    @Test fun oneInV1StillAllowsAnOffsetCheckedFileRecord() {
        val p=port(false)
        val disk=mutableListOf<Int>()
        consume(p,disk)
        assertEquals(listOf(0x4f),disk)
        assertEquals(listOf(2),p.kinds)
        assertEquals(1,p.closes)
    }
    private fun consume(p:PortFixture87, disk:MutableList<Int>) {
        p.start().use { live ->
            val wire=Lx65Wire(live.binding,live.mode.maxAu,LxFile { pos,b,i,n ->
                check(pos==0L && n==1); disk+=b[i].toInt()
            },object:LxSink{
                override fun reset(generation:Long){ check(generation==3L) }
                override fun packet(au:LxPacket)=error("not a video record")
            },1024)
            live.receive(wire){p.stopped=true}
        }
    }
}
