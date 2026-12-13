package com.nikonlink.app.device.usb

import android.content.Context
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import com.nikonlink.app.device.connect.ConnFlags
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.shared.common.AppEventLogger
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsbPtpTransactionTest {
    private val connection = mockk<UsbDeviceConnection>(relaxed = true)
    private val input = mockk<UsbEndpoint>()
    private val output = mockk<UsbEndpoint>()
    private val writes = mutableListOf<ByteArray>()
    private val reads = ArrayDeque<ByteArray>()
    private var readCount = 0
    private val requested = mutableListOf<Int>()
    private val manager: UsbPtpManager

    init {
        val context = mockk<Context>()
        every { context.getSystemService(Context.USB_SERVICE) } returns mockk<UsbManager>()
        val flags = mockk<ConnFlags>()
        every { flags.isEnabled(any()) } returns true
        manager = UsbPtpManager(context, mockk<AppEventLogger>(relaxed = true), flags, mockk(relaxed = true))
        setField("usbConnection", connection)
        setField("bulkIn", input)
        setField("bulkOut", output)
        every { connection.bulkTransfer(output, any(), any(), any()) } answers {
            val bytes = secondArg<ByteArray>().copyOf(thirdArg())
            writes.add(bytes)
            bytes.size
        }
        every { connection.bulkTransfer(output, any(), any(), any(), any()) } answers {
            val buffer = secondArg<ByteArray>()
            val offset = thirdArg<Int>()
            val length = arg<Int>(3)
            writes.add(buffer.copyOfRange(offset, offset + length))
            length
        }
        every { connection.bulkTransfer(input, any(), any(), any()) } answers {
            readCount++
            requested.add(thirdArg<Int>())
            if (reads.isEmpty()) -1 else {
                val bytes = reads.removeFirst()
                bytes.copyInto(secondArg())
                bytes.size
            }
        }
    }

    @Test
    fun `发送数据容器保留操作码和事务号`() = runBlocking {
        reads.add(container(UsbPtpProtocol.TYPE_RESPONSE, PtpConstants.RESPONSE_OK, 1))
        assertTrue(manager.setDevicePropValue(0x5007, byteArrayOf(8, 0)))
        val command = UsbPtpProtocol.parseContainerHeader(writes[0])!!
        val data = UsbPtpProtocol.parseContainerHeader(writes[1])!!
        assertEquals(command.code, data.code)
        assertEquals(command.transactionId, data.transactionId)
    }

    @Test
    fun `大数据出阶段按十六KiB分块写出`() = runBlocking {
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        assertTrue(manager.setDevicePropValue(0x5007, ByteArray(40 * 1024) { 3 }))
        assertEquals(4, writes.size)
        assertEquals(12 + 40 * 1024, writes.drop(1).sumOf { it.size })
        assertTrue(writes.drop(1).all { it.size <= 16 * 1024 })
    }

    @Test
    fun `打开会话事务号为零随后从一递增`() = runBlocking {
        reads.add(container(3, PtpConstants.RESPONSE_OK, 0))
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        assertTrue(manager.sendCommand(PtpConstants.OP_OPEN_SESSION, listOf(1))!!.isOk)
        assertTrue(manager.sendCommand(PtpConstants.OP_NIKON_DEVICE_READY)!!.isOk)
        assertEquals(listOf(0, 1), writes.map { UsbPtpProtocol.parseContainerHeader(it)!!.transactionId })
    }

    @Test
    fun `拒绝响应不能作为空数据成功返回`() = runBlocking {
        reads.add(container(3, PtpConstants.RESPONSE_ACCESS_DENIED, 1))
        assertNull(manager.sendCommandWithData(PtpConstants.OP_GET_DEVICE_INFO, allowRetry = false))
    }

    @Test
    fun `分段数据事务号错误时不能写入目标`() = runBlocking {
        val data = container(2, PtpConstants.OP_GET_OBJECT, 99, ByteArray(40) { 7 })
        reads.add(data.copyOfRange(0, 20))
        reads.add(data.copyOfRange(20, data.size))
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        val sink = ByteArrayOutputStream()
        assertNull(manager.sendCommandWithData(PtpConstants.OP_GET_OBJECT, sink = sink))
        assertEquals(0, sink.size())
        assertEquals(1, writes.size)
    }

    @Test
    fun `流式输出部分成功后失败不能自动重放`() = runBlocking {
        val data = container(2, PtpConstants.OP_GET_OBJECT, 1, ByteArray(40) { 7 })
        reads.add(data.copyOfRange(0, 20))
        val sink = ByteArrayOutputStream()
        assertNull(manager.sendCommandWithData(PtpConstants.OP_GET_OBJECT, sink = sink))
        assertEquals(8, sink.size())
        assertEquals(1, writes.size)
    }

    @Test
    fun `流式传输取消后不再读取或写入剩余数据`() = runBlocking {
        val data = container(2, PtpConstants.OP_GET_OBJECT, 1, ByteArray(100) { 7 })
        reads.add(data.copyOfRange(0, 20))
        reads.add(data.copyOfRange(20, data.size) + container(3, PtpConstants.RESPONSE_OK, 1))
        val sink = ByteArrayOutputStream()
        val job = launch {
            val transferContext = currentCoroutineContext()
            manager.sendCommandWithData(
                PtpConstants.OP_GET_OBJECT,
                sink = sink,
                onProgress = { _, _ -> transferContext.cancel() }
            )
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(8, sink.size())
        assertEquals(1, readCount)
        assertEquals(1, writes.size)
    }

    @Test
    fun `连续零长度读取必须有界退出`() = runBlocking {
        repeat(100) { reads.add(ByteArray(0)) }
        assertNull(manager.sendCommandWithData(PtpConstants.OP_GET_DEVICE_INFO, allowRetry = false))
        assertTrue(readCount <= 65)
    }

    @Test
    fun `分段数据及粘连响应可完整重组`() = runBlocking {
        val payload = ByteArray(100) { it.toByte() }
        val data = container(2, PtpConstants.OP_GET_OBJECT, 1, payload)
        reads.add(data.copyOfRange(0, 5))
        reads.add(data.copyOfRange(5, 30))
        reads.add(data.copyOfRange(30, data.size) + container(3, PtpConstants.RESPONSE_OK, 1))
        assertArrayEquals(payload, manager.sendCommandWithData(PtpConstants.OP_GET_OBJECT))
    }

    @Test fun partialStreamWidensOnlyKnownSpansAndPreservesJoinedResponse() = runBlocking {
        manager.setKeepAlivePaused(true)
        val partial = PtpConstants.OP_GET_PARTIAL_OBJECT
        val payload = ByteArray(148_000) { (it * 13 + 99).toByte() }
        val data = container(2, partial, 1, payload)
        reads.add(data.copyOfRange(0, 16_384))
        reads.add(data.copyOfRange(16_384, 81_920))
        reads.add(data.copyOfRange(81_920, 147_456))
        reads.add(data.copyOfRange(147_456, data.size) + container(3, PtpConstants.RESPONSE_OK, 1))
        val sink = ByteArrayOutputStream()
        assertNotNull(manager.sendCommandWithData(partial, listOf(11, 0, payload.size), sink = sink))
        assertEquals(listOf(16_384, 65_536, 65_536, 16_384), requested)
        assertArrayEquals(payload, sink.toByteArray())
        val report = manager.frameBudget.drain().toMap()
        assertEquals(4, report["bulk_reads"])
        assertEquals(payload.size.toLong(), report["chunk_bytes"])
        assertEquals(1, report["chunks"])
        assertTrue((report["chunk_first_p95_ms"] as Long) >= 0)
    }

    @Test fun shortBulkRepliesRemainValidWhenWiderReadsAreRequested() = runBlocking {
        val op = PtpConstants.OP_GET_PARTIAL_OBJECT
        val payload = ByteArray(98_304) { it.toByte() }
        val data = container(2, op, 1, payload)
        var at = 0
        while (at < data.size) {
            val end = minOf(at + 8192, data.size)
            reads.add(data.copyOfRange(at, end))
            at = end
        }
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        val sink = ByteArrayOutputStream()
        assertNotNull(manager.sendCommandWithData(op, listOf(11, 0, payload.size), sink = sink))
        assertTrue(65_536 in requested)
        assertArrayEquals(payload, sink.toByteArray())
    }

    @Test fun locationLosesAdmissionWhileQueuedWithoutWritingOrConsumingTxId() = runBlocking {
        setField("_usbState", kotlinx.coroutines.flow.MutableStateFlow(UsbConnectionState.CONNECTED))
        var checks = 0
        val code = manager.sendCommandDataOut(PtpConstants.OP_NIKON_UPDATE_LOCATION,
            emptyList(), ByteArray(41), manager.sessionGeneration) { ++checks == 1 }
        assertEquals(2, checks)
        assertEquals(UsbPtpManager.NOT_SUBMITTED, code)
        assertTrue(writes.isEmpty())
        assertEquals(0, readCount)
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        assertTrue(manager.sendCommand(PtpConstants.OP_NIKON_DEVICE_READY)!!.isOk)
        assertEquals(1, UsbPtpProtocol.parseContainerHeader(writes.single())!!.transactionId)
    }

    @Test fun locationCannotUsePreviewOrAnEarlierSessionAndCanClearWhenIdle() = runBlocking {
        setField("_usbState", kotlinx.coroutines.flow.MutableStateFlow(UsbConnectionState.CONNECTED))
        val op = PtpConstants.OP_NIKON_UPDATE_LOCATION
        val packet = ByteArray(41)
        manager.setKeepAlivePaused(true)
        assertEquals(UsbPtpManager.NOT_SUBMITTED, manager.sendCommandDataOut(op, emptyList(), packet))
        manager.setKeepAlivePaused(false)
        assertEquals(UsbPtpManager.NOT_SUBMITTED, manager.sendCommandDataOut(op, emptyList(), packet, -1))
        assertTrue(writes.isEmpty())
        reads.add(container(3, PtpConstants.RESPONSE_OK, 1))
        assertEquals(PtpConstants.RESPONSE_OK, manager.sendCommandDataOut(op, emptyList(), packet))
        assertEquals(2, writes.size)
        assertArrayEquals(packet, writes.last().drop(12).toByteArray())
    }

    @Test fun cancelAlbumBetweenDataAndResponseDoesNotPoisonNextLiveFrame() = runBlocking {
        // 2296/2297: a tab change while GetObjectInfo was already on the bus.
        var tx = 0
        for (op in listOf(0x1008, 0x1007, 0x100a, 0x90c4, 0x9805, 0x1005)) {
            val payload = ByteArray(40) { 7 }
            val objectData = container(2, op, ++tx, payload)
            reads.add(objectData.copyOfRange(0, 23))
            reads.add(objectData.copyOfRange(23, objectData.size))
            reads.add(container(3, 0x2001, tx))
            val frame = byteArrayOf(23, 24, 25)
            reads.add(container(2, 0x9203, ++tx, frame) + container(3, 0x2001, tx))
            val page = launch {
                val caller = currentCoroutineContext()
                manager.sendCommandWithData(op, onProgress = { _, _ -> caller.cancel() })
            }
            page.join()
            assertTrue(page.isCancelled)
            assertArrayEquals(frame, manager.getLiveViewImage())
            assertTrue(reads.isEmpty())
            assertEquals(tx, writes.size)
        }
    }

    @Test fun readinessProbeIsNotBuriedBehindPropertyTimeoutsAfterAFailedFrame() = runBlocking {
        manager.setKeepAlivePaused(true)
        assertNull(manager.getLiveViewImage())
        repeat(2) { assertNull(manager.getDevicePropValue(0x500f)) }
        assertEquals(1, writes.size)
        reads.add(container(3, PtpConstants.RESPONSE_DEVICE_BUSY, 2))
        assertTrue(manager.probeLinkAlive())
        reads.add(container(2, 0x1015, 3, byteArrayOf(7)) + container(3, 0x2001, 3))
        assertArrayEquals(byteArrayOf(7), manager.getDevicePropValue(0x500f))
        assertEquals(3, writes.size)
    }

    @Test fun cancelledOrOlderCatalogWorkCannotSendToNewSession() = runBlocking {
        val lock = UsbPtpManager::class.java.getDeclaredField("commandMutex")
            .apply { isAccessible = true }.get(manager) as kotlinx.coroutines.sync.Mutex
        lock.lock()
        val old = launch(kotlinx.coroutines.Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            assertNull(manager.getObjectInfo(1))
        }
        val cancelled = launch(kotlinx.coroutines.Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            manager.getObjectInfo(2)
        }
        cancelled.cancel()
        setField("connectionGeneration", manager.sessionGeneration + 1)
        lock.unlock()
        old.join()
        cancelled.join()
        assertTrue(writes.isEmpty())
        reads.add(container(2, 0x9203, 1, byteArrayOf(10)) + container(3, 0x2001, 1))
        assertArrayEquals(byteArrayOf(10), manager.getLiveViewImage())
    }

    private fun setField(name: String, value: Any) {
        UsbPtpManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
    }

    private fun container(type: Int, code: Int, tx: Int, payload: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(12 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(12 + payload.size).putShort(type.toShort()).putShort(code.toShort())
            .putInt(tx).put(payload).array()
}
