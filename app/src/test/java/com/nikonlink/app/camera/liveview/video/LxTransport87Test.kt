package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** No Android or file fixture dependency. A port instance is one already-owned connection. */
internal class PortFixture87 : LxPort87 {
    fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    override var config = hex("0902200001010080000904030002ff4103000705020200020007058102000200")
    override val interfaceId: Int get() = 3
    override var valid = true
    var info = hex("5a494e46011801010100000001000000020103003c000000")
    var map: ByteArray = hex("5a4d41500118300001000000010000000201030002000000030202000002010000040000018102000002010000040000")
    var offer = hex("4e423931010000000100000001000000030000000100000000040000aa0200001e00000001000000")
    var expectedAddress = 0x81
    var reads = 0
    var polls = 0
    var closes = 0
    var stopped = false
    var now = 1L
    var readyAccepted = true
    var isolated = true
    var pending: ByteArray? = null
    val controls = mutableListOf<Pair<Int, Int>>()
    val replies = mutableListOf<ByteArray>()
    val steps = mutableListOf<String>()
    val kinds get() = replies.map { it[4].toInt() }
    var nextRead: (ByteArray) -> Int = { -1 }
    override val side = object : LxSide87 {
        override val valid: Boolean get() = this@PortFixture87.valid
        override fun poll(): ByteArray? {
            if (++polls == 1) return offer
            return pending.also { pending = null }
        }
        override fun isolated(generation: Long): Boolean {
            steps += "isolated$generation"
            return this@PortFixture87.isolated
        }
        override fun reply(bytes: ByteArray): Boolean {
            check(valid)
            replies += bytes.copyOf()
            steps += "reply" + bytes[4]
            return readyAccepted
        }
        override fun close() = Unit
    }
    override fun control(request: Int, length: Int): ByteArray {
        controls += request to length
        return when (request) {
            0x56 -> info
            0x55 -> map
            else -> error("unexpected request")
        }.copyOf()
    }
    override fun read(address: Int, data: ByteArray): Int {
        check(valid && readyAccepted && replies.last()[4].toInt() == 2 && address == expectedAddress)
        reads++
        if (reads == 1) steps += "read"
        return nextRead(data)
    }
    override fun close() { closes++; valid = false }
    fun start(mode: LxMode = LxMode(1024,682,30,1,31,65536), limit: Int = 1024) =
        LxLive87.open(this, mode, 3L, limit, { stopped }, { now })
}

/** Monitor data is separate from NB91. File lane markers exercise the actual LX65 parser
 * without claiming the availability of a MediaCodec or a camera. */
class LxTransport87Test {
    private fun marker(g: Int, at: Long, value: Int = 11) =
        ByteBuffer.allocate(33).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x3536584c).putInt(1).putInt(1).putInt(g).putInt(2).putInt(1)
            .putLong(at).put(value.toByte()).array()
    private fun runPort(p: PortFixture87, prepare: (Long)->Unit = {}): List<Int> {
        val live = p.start()
        try {
            val seen = mutableListOf<Int>()
            val wire = Lx65Wire(live.binding,live.mode.maxAu,LxFile { pos,b,i,n ->
                p.steps += "file$pos"
                check(pos == seen.size.toLong() && n == 1)
                seen += b[i].toInt()
            },object : LxSink {
                override fun reset(generation: Long) {
                    p.steps += "prepare$generation"
                    prepare(generation)
                }
                override fun packet(au: LxPacket) = error("unexpected video data")
            },1024)
            live.receive(wire) { if (p.reads >= 2) p.stopped = true }
            return seen
        } finally {
            live.close()
            live.close()
        }
    }
    private fun mustFail(p: PortFixture87, prepare: (Long)->Unit = {}) {
        val failed = runCatching { runPort(p, prepare) }.exceptionOrNull()
        assertNotNull(failed)
        assertEquals(1,p.closes)
    }
    @Test fun nonDiscoveryAndRouteOverclaimStopBeforeBusiness() {
        for (p in listOf(PortFixture87().apply { config[14] = 6 },
                         PortFixture87().apply { config[16] = 1 })) {
            mustFail(p)
            assertTrue(p.controls.isEmpty() && p.polls == 0 && p.reads == 0)
        }
        val p = PortFixture87()
        assertTrue(runCatching { p.start(limit=4096) }.isFailure)
        assertTrue(p.replies.isEmpty() && p.reads == 0)
        assertEquals(1,p.closes)
    }
    @Test fun invalidSidebandIsSilent() {
        for (i in listOf(0,4,8,12,16,20,24,28,32,36)) {
            val p = PortFixture87()
            p.offer.fill(0,i,i+4)
            mustFail(p)
            assertEquals(listOf(86 to 24,85 to 60,86 to 24),p.controls)
            assertTrue("offset $i",p.replies.isEmpty() && p.reads == 0)
        }
    }
    @Test fun noReadsUntilPreparedIsolatedAndConfirmed() {
        val a = PortFixture87()
        mustFail(a) { error("no codec slot") }
        assertEquals(listOf(3),a.kinds)
        assertEquals(0,a.reads)
        val b = PortFixture87().apply { isolated = false }
        mustFail(b)
        assertTrue(2 !in b.kinds && b.reads == 0)
        val c = PortFixture87().apply { readyAccepted = false }
        mustFail(c)
        assertEquals(listOf(2),c.kinds)
        assertEquals(0,c.reads)
    }
    @Test fun resetOnAcknowledgedBoundaryPreservesOffsets() {
        val p = PortFixture87()
        p.nextRead = { b ->
            val mark = if (p.reads == 1) {
                p.pending = p.offer.copyOf().apply { this[16]=4 }
                marker(3,0)
            } else marker(4,1,22)
            mark.copyInto(b)
            mark.size
        }
        assertEquals(listOf(11,22),runPort(p))
        assertEquals(listOf(2,2),p.kinds)
        assertEquals(listOf(3,4),p.replies.map { it[16].toInt() })
        assertEquals(listOf("prepare3","reply2","read","file0","prepare4","reply2","file1"),
            p.steps.filterNot { it.startsWith("isolated") })
        assertEquals(1,p.closes)
    }
    @Test fun partialRecordCannotBeApprovedForSwitch() {
        for (n in listOf(1,31,32)) {
            val p = PortFixture87()
            p.nextRead = { b ->
                p.pending = p.offer.copyOf().apply { this[16] = 4 }
                marker(3,0).copyInto(b)
                n
            }
            mustFail(p)
            assertEquals(1,p.reads)
            assertEquals(1,p.kinds.count { it == 2 })
            assertTrue(p.steps.none { it.startsWith("file") })
        }
    }
    @Test fun failedReadOrConnectionChangeCannotPublish() {
        for (n in listOf(0,-1,Int.MAX_VALUE,33)) {
            val p = PortFixture87()
            p.nextRead = { b ->
                marker(3,0).copyInto(b)
                if (n==33) p.valid=false
                n
            }
            mustFail(p)
            assertEquals(1,p.reads)
            assertTrue(p.steps.none { it.startsWith("file") })
        }
    }
    @Test fun rejectOverBudgetAndUnconfirmedGenerationBeforeDelivery() {
        for (header in listOf(marker(4,0),marker(3,0).apply { this[20]=0; this[21]=4 })) {
            val p = PortFixture87()
            p.nextRead = { b -> header.copyInto(b); header.size }
            mustFail(p)
            assertEquals(1,p.reads)
            assertTrue(p.steps.none { it.startsWith("file") })
        }
    }
    @Test fun epochSwitchDuringPreparationSuppressesOldReply() {
        val p = PortFixture87()
        mustFail(p) {
            p.info[12]=2
            p.map[12]=2
        }
        assertEquals(0,p.reads)
        assertTrue("old epoch response "+p.kinds,p.replies.isEmpty())
    }
    @Test fun deadlineAndCancellationSuppressReadAndLateReply() {
        for (expire in listOf(true,false)) {
            val p = PortFixture87()
            mustFail(p) { if (expire) p.now+=1000 else p.stopped=true }
            assertEquals(0,p.reads)
            assertTrue(p.replies.isEmpty())
        }
    }
    @Test fun retargetRequiresFreshBindingWithoutApprovingOldGeneration() {
        for (rep in listOf(true,false)) {
            val p = PortFixture87()
            p.nextRead = { b ->
                p.pending=p.offer.copyOf().apply {
                    if (!rep) {
                        this[16]=4
                        this[20]=2
                        this[28]=0x40 // 1024x576, valid but not the selected photo mode
                    }
                }
                marker(3,0).copyInto(b)
                33
            }
            mustFail(p)
            assertEquals(1,p.reads)
            assertEquals(if(rep) listOf(2) else listOf(2,3), p.kinds)
            assertEquals(listOf("file0"),p.steps.filter { it.startsWith("file") })
        }
    }
    @Test fun unmodifiedUnsignedSessionMustMatchAtEveryLayer() {
        for (at in listOf(-1,0,1,2)) {
            val p = PortFixture87()
            for (x in listOf(p.info,p.map,p.offer)) {
                x[11]=0x80.toByte()
                x[15]=0xff.toByte()
            }
            when (at) {
                0 -> p.map[11]=0
                1 -> p.offer[15]=0
            }
            p.nextRead = { b ->
                marker(3,p.reads-1L,22).copyInto(b)
                b[7]=0x80.toByte()
                if (at!=2) b[11]=0xff.toByte()
                33
            }
            if(at<0) assertEquals(listOf(22,22),runPort(p)) else {
                mustFail(p)
                assertEquals(if (at==2) 1 else 0,p.reads)
                assertTrue(p.steps.none { it.startsWith("file") })
            }
        }
    }
    @Test fun firstFragmentRejectsWrongIdentityAndOverSizedAccessUnit() {
        for (field in listOf(36,40,52)) {
            val p = PortFixture87()
            p.nextRead = { b ->
                val h = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                for (word in intArrayOf(0x3536584c,1,1,3,1,37,0,0,
                         0x58564c4e,1,1,1,0,2,0,1,1)) h.putInt(word)
                h.put(11.toByte())
                h.putInt(field, if(field==52) 65537 else 2)
                69
            }
            mustFail(p)
            assertEquals(1,p.reads)
            assertEquals(listOf(2),p.kinds)
        }
    }
    @Test fun zeroLengthOnlyAdvancesOnNewOfferAtRecordBoundary() {
        val p = PortFixture87()
        p.nextRead = { b ->
            if(p.reads == 1) {
                p.pending = p.offer.copyOf().apply { this[16]=4 }
                0
            } else {
                marker(4,0).copyInto(b)
                33
            }
        }
        assertEquals(listOf(11),runPort(p))
        assertEquals(listOf(3,4),p.replies.map { it[16].toInt() })
        assertEquals(listOf(2,2),p.kinds)
    }
}
