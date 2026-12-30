package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

private fun discoveryBytes87(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class LxDiscovery87Test {
    // The nonzero-interface fixture intentionally orders file, control, monitor on the wire.
    internal class Port(
        override val config: ByteArray = discoveryBytes87("0902390001010080010904040103ff410300070502020004000630000000000705810200040006300000000007058302000400063000000000"),
        val first: ByteArray = discoveryBytes87("5a494e4601180101010000f003000080030104013c000000"),
        val map: ByteArray = discoveryBytes87("5a4d415001183c00010000f0030000800301040103000000028102000004010000000400030202000004010000400000018302000004010000000100"),
        val last: ByteArray = first.copyOf(),
        override var interfaceId: Int = 4,
        override var valid: Boolean = true,
        val after: Port.(Int) -> Unit = {}
    ) : LxPort87 {
        override val side: LxSide87 get() = throw AssertionError("discovery is not activation")
        val requests = mutableListOf<Pair<Int, Int>>()
        override fun control(request: Int, length: Int): ByteArray {
            requests.add(request to length)
            after(requests.size)
            return when (requests.size) {
                1 -> first
                2 -> map
                3 -> last
                else -> throw AssertionError("unexpected control")
            }
        }
        override fun read(address: Int, data: ByteArray) = throw AssertionError("unexpected bulk read")
        override fun close() { valid = false }
    }

    private fun reject(port: Port, count: Int) {
        val ex = runCatching { LxDiscovery87.inspect(port) }.exceptionOrNull()
        assertTrue("unexpected result: " + ex, ex is IllegalArgumentException || ex is IllegalStateException)
        assertEquals(listOf(0x56 to 24, 0x55 to 60, 0x56 to 24).take(count), port.requests)
    }

    @Test fun highSpeedSingleChecksActual48BytesWithoutPadding() {
        val p = Port(
            discoveryBytes87("0902200001010080010904000002ff4103000705020200020007058102000200"),
            discoveryBytes87("5a494e46011801010700000002000000020100003c000000"),
            discoveryBytes87("5a4d41500118300007000000020000000201000002000000018102000002010000400000030202000002010000200000"),
            interfaceId = 0
        )
        val routes = LxDiscovery87.inspect(p)
        assertEquals(listOf(0x56 to 24, 0x55 to 60, 0x56 to 24), p.requests)
        assertEquals(512, routes.packet)
        assertEquals(0x81, routes.monitor)
        assertEquals(16384, routes.limit)
        assertEquals(2, routes.control)
        assertNull(routes.file)
        assertNull(routes.fileLimit)
        reject(Port(p.config, p.first, p.map.copyOf(60), interfaceId = 0), 2)
    }

    @Test fun dualUsesRoleAndStaticQuotaRegardlessOfOrder() {
        val p = Port()
        val routes = LxDiscovery87.inspect(p)
        assertEquals(0xf0000001L, routes.session)
        assertEquals(0x80000003L, routes.epoch)
        assertEquals(4, routes.config.interfaceId)
        assertEquals(1, routes.config.alternate)
        assertEquals(1024, routes.packet)
        assertEquals(0x83, routes.monitor)
        assertEquals(0x81, routes.file)
        assertEquals(65536, routes.limit)
        assertEquals(262144L, routes.fileLimit)
        assertEquals(16384L, routes.controlLimit)
        val reordered = Port()
        p.map.copyInto(reordered.map, 24, 48, 60)
        p.map.copyInto(reordered.map, 48, 24, 36)
        p.config.copyInto(reordered.config, 31, 44, 57)
        p.config.copyInto(reordered.config, 44, 31, 44)
        assertEquals(routes, LxDiscovery87.inspect(reordered))
        val swapped = Port().apply { map[25] = 0x83.toByte(); map[49] = 0x81.toByte() }
        assertNotEquals(routes, LxDiscovery87.inspect(swapped))
        for (k in listOf(32, 44, 56)) {
            val adjusted = Port().apply { map[k]++ }
            assertNotEquals(routes, LxDiscovery87.inspect(adjusted))
        }
        val wide = Port().apply { map.fill((-1).toByte(), 56, 60) }
        val big = LxDiscovery87.inspect(wide)
        assertEquals(0xffffffffL, big.monitorLimit)
        assertEquals(Int.MAX_VALUE, big.limit)
        wide.map[56]--
        assertNotEquals(big, LxDiscovery87.inspect(Port(map = wide.map)))
    }

    @Test fun rejectInvalidConnectionTreeAndSpeedBeforeFurtherReads() {
        reject(Port(valid = false), 0)
        reject(Port(interfaceId = 0), 0)
        for ((at, value) in listOf(2 to 0, 4 to 2, 5 to 0, 10 to 5, 13 to 0, 16 to 1,
            20 to 0x82, 21 to 3, 26 to 0, 27 to 16, 28 to 1, 29 to 1, 33 to 0x83,
            46 to 0x80, 46 to 0x93, 46 to 3, 49 to 2)) {
            reject(Port().apply { config[at] = value.toByte() }, 0)
        }
        for (n in 1..3) {
            reject(Port { if (it == n) valid = false }, n)
            reject(Port { if (it == n) interfaceId = 5 }, n)
            reject(Port { if (it == n) config[27]++ }, n)
        }
        reject(Port().apply { first[16] = 2 }, 1)
        reject(Port().apply { first.fill(0, 12, 16) }, 1)
        reject(Port(first = ByteArray(23)), 1)
        reject(Port(first = ByteArray(25)), 1)
    }

    @Test fun mapRequiresExactLinkRoutesQuotasAndStableInfo() {
        for (at in listOf(0, 4, 5, 6, 7, 8, 12, 16, 17, 18, 19, 20, 21, 22, 23, 24,
            26, 27, 28, 29, 30, 31, 36, 38, 48, 50)) {
            reject(Port().apply { map[at]++ }, 2)
        }
        reject(Port().apply { map[25] = map[49] }, 2)
        reject(Port().apply { map[25] = 2; map[37] = 0x81.toByte() }, 2)
        for (quota in listOf(32, 44, 56)) reject(Port().apply { map.fill(0, quota, quota + 4) }, 2)
        reject(Port(map = ByteArray(61)), 2)
        reject(Port(map = ByteArray(23)), 2)
        reject(Port().apply { last[8]++ }, 3)
        reject(Port(last = ByteArray(23)), 3)
        val shared = Port().first
        reject(Port(first = shared, last = shared) { if (it == 3) shared[8]++ }, 3)
    }
}
