package com.nikonlink.app.camera.liveview.video

import java.util.Collections

/** One explicitly selected FF/41/03 interface. The endpoint values are bMaxBurst (zero for HS). */
internal data class LxConfig87(
    val value: Int, val interfaceId: Int, val alternate: Int, val packet: Int,
    val endpoints: Map<Int, Int>
)

/** Address and quota identity is role-based. Equality is independent of descriptor and MAP row order.
 * No implicit file reader or activation. The owner must also keep the physical connection valid. */
internal data class LxMap87(
    val session: Long, val epoch: Long, val config: LxConfig87,
    val monitor: Int, val monitorLimit: Long,
    val file: Int?, val fileLimit: Long?,
    val control: Int, val controlLimit: Long
) {
    val packet: Int get() = config.packet
    // Keep the original u32 in equality, even if the local reader cannot express that many bytes.
    val limit: Int get() = monitorLimit.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** Monitor-only v1 discovery on an already authorized, exclusively owned LxPort87.
 * No origin inference, probing other interfaces, legacy requests or stream activation. */
internal object LxDiscovery87 {
    private fun ByteArray.u(at: Int) = this[at].toInt() and 255
    private fun ByteArray.u16(at: Int) = u(at) or (u(at + 1) shl 8)
    private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

    fun config(raw: ByteArray, interfaceId: Int): LxConfig87 = with(raw) {
        require(size in 18..57 && u(0) == 9 && u(1) == 2 && u16(2) == size)
        require(u(4) == 1 && u(5) != 0 && u(9) == 9 && u(10) == 4 && u(11) == interfaceId)
        val count = u(13)
        // The historical EP0-only sample has no monitor and is invalid for this transport.
        require(count in 2..3 && u(14) == 255 && u(15) == 0x41 && u(16) == 3)
        val endpoints = mutableMapOf<Int, Int>()
        var p = 18
        var packet = 0
        repeat(count) {
            require(p + 7 <= size && u(p) == 7 && u(p + 1) == 5 && u(p + 3) == 2)
            val addr = u(p + 2)
            require((addr and 15) != 0 && (addr and 0x70) == 0 && addr !in endpoints)
            val n = u16(p + 4)
            require((n == 512 || n == 1024) && (packet == 0 || packet == n))
            packet = n
            p += 7
            var burst = 0
            if (packet == 1024) {
                require(p + 6 <= size && u(p) == 6 && u(p + 1) == 0x30)
                burst = u(p + 2)
                require(burst <= 15 && u(p + 3) == 0 && u16(p + 4) == 0)
                p += 6
            }
            endpoints[addr] = burst
        }
        require(p == size && endpoints.keys.count { it < 128 } == 1)
        LxConfig87(u(5), interfaceId, u(12), packet, Collections.unmodifiableMap(endpoints))
    }

    fun inspect(port: LxPort87): LxMap87 {
        check(port.valid)
        val raw = port.config.also { require(it.size in 18..57) }.copyOf()
        val cfg = config(raw, port.interfaceId)
        fun live() {
            check(port.interfaceId == cfg.interfaceId && raw.contentEquals(port.config) && port.valid)
        }
        fun read(req: Int, max: Int): ByteArray {
            live()
            val result = port.control(req, max)
            live()
            require(result.size in 1..max)
            return result.copyOf() // pin INFO-A even if the transport reuses a buffer
        }
        val info = read(0x56, 24)
        with(info) {
            require(size == 24 && u32(0) == 0x464e495aL && u16(4) == 0x1801 && u16(6) == 0x0101) // ZINF
            require(u32(8) != 0L && u32(12) != 0L && u32(20) == 60L)
            require(u(16) == (if (cfg.packet == 512) 2 else 3))
            require(u(17) == cfg.value && u(18) == cfg.interfaceId && u(19) == cfg.alternate)
        }
        val map = mapping(cfg, info, read(0x55, 60))
        require(info.contentEquals(read(0x56, 24)))
        live()
        return map
    }

    private fun mapping(cfg: LxConfig87, info: ByteArray, raw: ByteArray): LxMap87 = with(raw) {
        val count = cfg.endpoints.size
        require(size == 24 + count * 12 && u16(6) == size && u32(20) == count.toLong())
        require(u32(0) == 0x50414d5aL && u16(4) == 0x1801) // ZMAP
        require((8..19).all { this[it] == info[it] })
        val routes = arrayOfNulls<Pair<Int, Long>>(4)
        val remaining = cfg.endpoints.keys.toMutableSet()
        repeat(count) {
            val p = 24 + it * 12
            val role = u(p)
            val address = u(p + 1)
            require(role in 1..3 && routes[role] == null)
            require((role == 3) == (address < 128) && remaining.remove(address))
            require(u16(p + 2) == 2 && u16(p + 4) == cfg.packet && u16(p + 6) == 1)
            val quota = u32(p + 8)
            require(quota > 0)
            routes[role] = address to quota
        }
        val monitor = requireNotNull(routes[1])
        val control = requireNotNull(routes[3])
        val file = routes[2]
        require(remaining.isEmpty() && (count == 3) == (file != null))
        LxMap87(u32(8), u32(12), cfg, monitor.first, monitor.second, file?.first, file?.second,
            control.first, control.second)
    }
}
