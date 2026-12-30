package com.nikonlink.app.camera.liveview.video

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** lab154-side/wire154.h. No device, no discovery probe, no wall-clock expiry. */
class LxSide154Test {
    private val link = mockk<UsbDeviceConnection>()
    private val face = mockk<UsbInterface>()
    private val output = mockk<UsbEndpoint>()
    private val input = mockk<UsbEndpoint>()
    private val route = LxMap87(
        0xfa021021L, 0xabc00008L, LxConfig87(1, 4, 0, 1024, mapOf(0x85 to 0, 6 to 0)),
        0x85, 4096, null, null, 6, 4096
    )
    private val generation = 103L
    private var armed = true
    private var now = 7500L
    private val trace = mutableListOf<String>()
    private val writes = mutableListOf<ByteArray>()
    private var offer = message(1)
    private var confirm = message(2)
    private var getOffer: () -> Int = { 40 }
    private var write: () -> Int = { 40 }
    private var getConfirm: () -> Int = { 40 }

    private fun message(kind: Int): ByteArray = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0x3139424e).putInt(kind)
        .putInt(route.session.toInt()).putInt(route.epoch.toInt()).putInt(generation.toInt())
        .putInt(2).putInt(1024).putInt(576).putInt(30).putInt(1).array()

    init {
        every { face.id } returns 4
        every { face.alternateSetting } returns 0
        every { face.interfaceClass } returns 255
        every { face.interfaceSubclass } returns 0x41
        every { face.interfaceProtocol } returns 3
        every { face.endpointCount } returns 2
        // Endpoint roles must come from the mapping rather than numerical order.
        every { face.getEndpoint(0) } returns output
        every { face.getEndpoint(1) } returns input
        for ((ep, address) in listOf(output to 6, input to 0x85)) {
            every { ep.address } returns address
            every { ep.direction } returns (address and 128)
            every { ep.type } returns 2
            every { ep.attributes } returns 2
            every { ep.maxPacketSize } returns 1024
        }
        every { link.controlTransfer(0xc1, any(), any(), 4, any(), 40, any()) } answers {
            val request = arg<Int>(1)
            val setup = arg<Int>(2)
            assertTrue(arg<Int>(6) in 1..1000)
            trace += request.toString(16) + "/" + setup
            val n = when (request) {
                0x57 -> getOffer()
                0x58 -> getConfirm()
                else -> error("Unexpected control request $request")
            }
            if (n > 0) (if (request == 0x57) offer else confirm)
                .copyInto(arg<ByteArray>(4), endIndex = minOf(n, 40))
            n
        }
        every { link.bulkTransfer(output, any(), 40, any()) } answers {
            assertTrue(arg<Int>(3) in 1..1000)
            trace += "OUT"
            writes += arg<ByteArray>(1).copyOf()
            write()
        }
    }

    private fun candidate(record: Int = 4096) = LxSide154(link, face, record, { armed }, { now })
    private fun bound(record: Int = 4096) = candidate(record).also { it.bind(route) }

    private fun offered(): LxSide154 = bound().also {
        assertArrayEquals(offer, it.poll())
        assertTrue(it.isolated(generation))
    }

    private fun terminal(s: LxSide154, op: () -> Unit) {
        assertThrows(Exception::class.java) { op() }
        assertFalse(s.valid)
        val before = trace.toList()
        runCatching { s.reply(message(2)) }
        runCatching { s.poll() }
        s.close()
        s.close()
        assertEquals("retired session performed I/O", before, trace)
    }

    @Test fun waitsForOfferAndSeparateConfirmationThenPollsLocally() {
        var offers = 0
        var confirmations = 0
        getOffer = { if (++offers == 1) 0 else 40 }
        getConfirm = { now += 6; if (++confirmations == 1) 0 else 40 }
        val side = candidate()
        assertTrue(side.valid) // Neither open nor discovery should have to poll to authorize the sideband.
        side.bind(route)
        assertTrue(trace.isEmpty())
        assertNull(side.poll())
        val result = side.poll()
        assertArrayEquals(message(1), result)
        result!!.fill(0) // The caller cannot mutate the proposal retained for the reply.
        assertTrue(side.isolated(generation))
        assertTrue(side.reply(message(2)))
        assertTrue(side.valid)
        repeat(3) { assertNull(side.poll()) }
        assertEquals(listOf("57/4096", "57/4096", "OUT", "58/4096", "58/4096"), trace)
        assertArrayEquals(message(2), writes.single())
        side.close()
        assertFalse(side.valid)
        verify(exactly = 0) { link.close(); link.releaseInterface(any()) }
    }

    @Test fun declineIsAlsoConfirmedAndUsesNegotiated1024Record() {
        val side = bound(1024)
        confirm = message(3)
        assertArrayEquals(offer, side.poll())
        // Receiver can reject a parsed proposal before old-frame isolation.
        assertTrue(side.reply(message(3)))
        assertArrayEquals(message(3), writes.single())
        assertEquals(listOf("57/1024", "OUT", "58/1024"), trace)
        side.close()
    }

    @Test fun rejectsWrongDescriptorAndUnsupportedRecordBeforeAnyTraffic() {
        assertThrows(IllegalArgumentException::class.java) { candidate(2048) }
        every { face.interfaceProtocol } returns 1
        assertThrows(IllegalArgumentException::class.java) { candidate() }
        every { face.interfaceProtocol } returns 3
        every { face.alternateSetting } returns 1
        assertThrows(IllegalArgumentException::class.java) { candidate() }
        every { face.alternateSetting } returns 0
        every { face.getEndpoint(2) } returns input
        every { face.endpointCount } returns 3
        assertThrows(IllegalArgumentException::class.java) { candidate() }
        every { face.endpointCount } returns 2
        every { input.type } returns 3
        every { input.attributes } returns 3
        assertThrows(IllegalArgumentException::class.java) { candidate() }
        assertTrue(trace.isEmpty())
    }

    @Test fun bindMustPinBothRolesInterfaceAndLimitsBeforePolling() {
        val raw = candidate()
        terminal(raw) { raw.poll() }
        for (wrong in listOf(
            route.copy(control = 7), route.copy(monitor = 0x86),
            route.copy(file = 0x87, fileLimit = 4096),
            route.copy(monitorLimit = 4095), route.copy(controlLimit = 39),
            route.copy(config = route.config.copy(interfaceId = 5))
        )) {
            val side = candidate()
            terminal(side) { side.bind(wrong) }
        }
        val twice = bound()
        terminal(twice) { twice.bind(route) }
        assertTrue(trace.isEmpty())
    }

    @Test fun isolatedIsBoundToPendingGeneration() {
        val side = bound()
        assertArrayEquals(offer, side.poll())
        assertFalse(side.isolated(generation + 1))
        assertEquals(listOf("57/4096"), trace)
        side.close()
    }

    @Test fun truncatedOrFailedOfferCannotProduceAnOut() {
        for (n in listOf(39, -1)) {
            getOffer = { n }
            val side = bound()
            terminal(side) { side.poll() }
        }
        assertEquals(listOf("57/4096", "57/4096"), trace)
    }

    @Test fun pendingOfferPollingDoesNotResetHandshakeClock() {
        getOffer = { now += 450; 0 }
        val side = bound()
        assertNull(side.poll())
        assertNull(side.poll())
        terminal(side) { side.poll() }
        assertEquals(List(3) { "57/4096" }, trace)
    }

    @Test fun foreignSessionEpochOrMalformedOfferNeverStartsOutput() {
        for (offset in listOf(0, 4, 8, 12)) {
            offer = message(1).also { it[offset] = (it[offset].toInt() xor 1).toByte() }
            val side = bound()
            terminal(side) { side.poll() }
        }
        assertEquals(List(4) { "57/4096" }, trace)
        assertTrue(writes.isEmpty())
    }

    @Test fun foreignOrChangedReplyIsNotTransmitted() {
        for (offset in listOf(4, 8, 12, 16, 24, 36)) {
            val side = offered()
            val wrong = message(2).also { it[offset] = (it[offset].toInt() xor 4).toByte() }
            terminal(side) { side.reply(wrong) }
        }
        assertTrue(writes.isEmpty())
    }

    @Test fun shortFailedOrEmptyWriteNeverRetriesOrReadsConfirmation() {
        for (n in listOf(39, -1, 0)) {
            write = { n }
            val side = offered()
            terminal(side) { side.reply(message(2)) }
        }
        assertEquals(List(3) { listOf("57/4096", "OUT") }.flatten(), trace)
        assertEquals(3, writes.size)
    }

    @Test fun confirmationMustEchoEveryByteOfSuppliedResponse() {
        for (offset in listOf(0, 4, 8, 12, 16, 20, 24, 28, 32, 39)) {
            val side = offered()
            confirm = message(2).also { it[offset] = (it[offset].toInt() xor 1).toByte() }
            terminal(side) { side.reply(message(2)) }
        }
        assertEquals(10, writes.size)
        assertEquals(10, trace.count { it == "58/4096" })
    }

    @Test fun shortOrFailedConfirmationDoesNotSendASecondReply() {
        for (n in listOf(39, -1)) {
            getConfirm = { n }
            val side = offered()
            terminal(side) { side.reply(message(2)) }
        }
        assertEquals(List(2) { listOf("57/4096", "OUT", "58/4096") }.flatten(), trace)
    }

    @Test fun expiryBeforeSendDoesNotWrite() {
        val side = offered()
        now += 1000
        terminal(side) { side.reply(message(2)) }
        assertEquals(listOf("57/4096"), trace)
    }

    @Test fun confirmationPollingSharesDeadlineWithPendingOffer() {
        val side = offered()
        now += 980
        getConfirm = { now += 21; 0 }
        terminal(side) { side.reply(message(2)) }
        assertEquals(listOf("57/4096", "OUT", "58/4096"), trace)
    }

    @Test fun correctConfirmationReceivedAfterDeadlineIsRejected() {
        val side = offered()
        getConfirm = { now += 1001; 40 }
        terminal(side) { side.reply(message(2)) }
        assertEquals(1, writes.size)
    }

    @Test fun connectionLossAtEachTransferRejectsLateBytes() {
        for (lost in 1..3) {
            armed = true
            trace.clear()
            getOffer = { if (lost == 1) armed = false; 40 }
            write = { if (lost == 2) armed = false; 40 }
            getConfirm = { if (lost == 3) armed = false; 40 }
            val side = bound()
            terminal(side) {
                side.poll()
                side.isolated(generation)
                side.reply(message(2))
            }
            assertEquals(listOf("57/4096", "OUT", "58/4096").take(lost), trace)
            armed = true
            assertFalse(side.valid)
        }
    }
}
