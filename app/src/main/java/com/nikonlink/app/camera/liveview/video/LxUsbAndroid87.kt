package com.nikonlink.app.camera.liveview.video

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Explicitly selected experimental identity only. The owner supplies a cheap,
 * detach/reset-latched authorization for this exact enumeration. Android's
 * UsbDevice equality alone only compares names, which can be reused. */
internal object LxUsbAndroid87 {
    private val held = mutableSetOf<String>()

    private class Route(val config: Int, val face: UsbInterface, val endpoints: Map<Int, UsbEndpoint>)

    private fun route(device: UsbDevice): Route {
        require(device.vendorId != 0x04b0 || device.productId != 0x044c) { "原厂 PTP 不使用专用监看" }
        require(device.configurationCount == 1 && device.interfaceCount == 1) { "专用监看接口不唯一" }
        val configuration = device.getConfiguration(0)
        require(configuration.id in 1..255 && configuration.interfaceCount == 1)
        val face = configuration.getInterface(0)
        require(face.id in 0..255 && face.alternateSetting == 0 &&
            face.interfaceClass == 0xff && face.interfaceSubclass == 0x41 &&
            face.interfaceProtocol == 3 && face.endpointCount in 2..3) { "未选择专用监看接口" }
        val endpoints = (0 until face.endpointCount).map { face.getEndpoint(it) }
        require(endpoints.all {
            it.attributes == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                (it.address in 1..15 || it.address in 129..143) &&
                it.maxPacketSize in setOf(512, 1024)
        } && endpoints.map { it.address }.distinct().size == endpoints.size &&
            endpoints.map { it.maxPacketSize }.distinct().size == 1 &&
            endpoints.count { it.address < 128 } == 1) { "专用接口端点类型、地址或包长无效" }
        return Route(configuration.id, face, endpoints.associateBy { it.address })
    }

    private fun validateRaw(device: UsbDevice, route: Route, raw: ByteArray): ByteArray {
        fun u(i: Int) = raw[i].toInt() and 255
        fun word(i: Int) = u(i) or (u(i + 1) shl 8)
        require(raw.size >= 27 && u(0) == 18 && u(1) == 1 && u(17) == 1 &&
            word(8) == device.vendorId && word(10) == device.productId) { "连接设备描述符不匹配" }
        val bytes = raw.copyOfRange(18, raw.size)
        val cfg = LxDiscovery87.config(bytes, route.face.id)
        require(cfg.value == route.config && cfg.alternate == 0 &&
            cfg.endpoints.keys == route.endpoints.keys &&
            route.endpoints.values.all { it.maxPacketSize == cfg.packet }) { "专用接口映射不匹配" }
        return bytes
    }

    /** Selection-time checks only. No permission request, open, claim, control or sideband. */
    fun preflight(manager: UsbManager, device: UsbDevice, authorized: (UsbDevice) -> Boolean) {
        current(manager, device, authorized, route(device))
    }

    private fun current(
        manager: UsbManager, device: UsbDevice, authorized: (UsbDevice) -> Boolean, route: Route
    ) {
        val key = device.deviceName
        require(key.isNotBlank())
        require(authorized(device) && manager.hasPermission(device)) { "未获本次专用设备授权" }
        val present = requireNotNull(manager.deviceList[key]) { "专用设备已断开" }
        require(present.deviceName == key && present.vendorId == device.vendorId &&
            present.productId == device.productId) { "专用连接已变更" }
        val now = route(present)
        require(now.config == route.config && now.face.id == route.face.id &&
            now.endpoints.keys == route.endpoints.keys &&
            now.endpoints.all { (addr, ep) -> ep.maxPacketSize == route.endpoints[addr]?.maxPacketSize })
    }

    /** No permission prompts, scan, alternate switching, driver detach or activation.
     * sideband may only use the supplied claimed connection. It owns no USB lifetime. */
    fun open(
        manager: UsbManager, device: UsbDevice, authorized: (UsbDevice) -> Boolean,
        sideband: (UsbDeviceConnection, UsbInterface) -> LxSide87
    ): LxPort87 {
        val route = route(device)
        val key = device.deviceName
        check(synchronized(held) { held.add(key) }) { "专用接口已使用" }
        var connection: UsbDeviceConnection? = null
        var claimed = false
        var side: LxSide87? = null
        try {
            current(manager, device, authorized, route)
            val link = manager.openDevice(device) ?: throw IOException("专用设备打开失败")
            connection = link
            val cfg = validateRaw(device, route, link.rawDescriptors)
            current(manager, device, authorized, route)
            check(link.claimInterface(route.face, false)) { "专用接口认领失败" }
            claimed = true
            current(manager, device, authorized, route)
            val control = sideband(link, route.face)
            side = control
            current(manager, device, authorized, route)
            return Port(key, route, link, cfg, control) { authorized(device) }.also {
                check(it.valid) { "专用连接已过期" }
            }
        } catch (e: Throwable) {
            try {
                retire(key, side, connection, route.face.takeIf { claimed })
            } catch (cleanup: Throwable) {
                e.addSuppressed(cleanup)
            }
            throw e
        }
    }

    private fun retire(key: String, side: LxSide87?, link: UsbDeviceConnection?, face: UsbInterface?) {
        try {
            try {
                side?.close()
            } finally {
                try {
                    if (face != null) link?.releaseInterface(face)
                } finally {
                    link?.close()
                }
            }
        } finally {
            synchronized(held) { held.remove(key) }
        }
    }

    private class Port(
        private val key: String,
        private val route: Route,
        private val link: UsbDeviceConnection,
        private val bytes: ByteArray,
        private val channel: LxSide87,
        private val authorized: () -> Boolean
    ) : LxPort87, LxSide87 {
        private val closed = AtomicBoolean()
        private val stale = AtomicBoolean()
        private val io = Any()
        override val interfaceId = route.face.id
        override val config: ByteArray get() = bytes.copyOf()
        override val side: LxSide87 get() = this
        override val valid: Boolean
            get() {
                if (closed.get() || stale.get()) return false
                if (!authorized() || !channel.valid) stale.set(true)
                return !closed.get() && !stale.get()
            }

        private inline fun <T> transfer(op: () -> T): T = synchronized(io) {
            try {
                if (!valid) throw IOException("专用连接已失效")
                val result = op()
                if (!valid) throw IOException("拒绝已失效连接的迟到数据")
                result
            } catch (e: Throwable) {
                stale.set(true)
                throw e
            }
        }

        override fun control(request: Int, length: Int): ByteArray = transfer {
            require((request == 0x56 && length == 24) || (request == 0x55 && length == 60))
            val data = ByteArray(length)
            val n = link.controlTransfer(0xc1, request, 0, interfaceId, data, length, 1000)
            if (n !in 1..length) throw IOException("专用发现读取失败")
            data.copyOf(n)
        }

        override fun read(address: Int, data: ByteArray): Int = transfer {
            val ep = requireNotNull(route.endpoints[address]) { "未认领的端点" }
            require(address in 129..143 && data.isNotEmpty())
            val n = link.bulkTransfer(ep, data, data.size, 200)
            if (n < 0 || n > data.size) throw IOException("专用监看读取失败")
            n // zero is not EOF or proof of a successful read. The owner checks a pending offer first.
        }

        override fun bind(route:LxMap87) = transfer { channel.bind(route) }
        override fun poll(): ByteArray? = transfer { channel.poll()?.copyOf() }
        override fun isolated(generation: Long) = transfer { channel.isolated(generation) }
        override fun reply(bytes: ByteArray) = transfer { channel.reply(bytes.copyOf()) }
        override fun close() {
            if (closed.compareAndSet(false, true)) synchronized(io) {
                retire(key, channel, link, route.face)
            }
        }
    }
}
