package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.MtpDataType
import com.nikonlink.app.device.ptp.MtpObjectProp
import com.nikonlink.app.device.ptp.MtpObjectPropListParser
import com.nikonlink.app.device.ptp.MtpObjectProps
import io.mockk.mockk
import io.mockk.spyk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class CaptureStamp161Test {
    private val manager = spyk(mockk<TransferManager>())
    private val date = "20240229T125959"
    private val full = "$date.012345678Z"
    private fun ByteBuffer.text(s: String, count: Int = s.length + 1, end: Boolean = true) {
        put(count.toByte())
        put(s.toByteArray(Charsets.UTF_16LE))
        if (end) putShort(0)
    }
    private fun info(raw: String, parent: Int = 17, count: Int = raw.length + 1, end: Boolean = true,
                     modified: String? = null): CameraFile {
        val b = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(65537).putShort(0x3801).putShort(0).putInt(4096)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        b.text("DSC_0001.JPG")
        b.text(raw, count, end)
        if (modified != null) b.text(modified)
        val method = TransferManager::class.java.getDeclaredMethod(
            "parseObjectInfo", Int::class.javaPrimitiveType, ByteArray::class.java)
        method.isAccessible = true
        return method.invoke(manager, 21, b.array().copyOf(b.position())) as CameraFile
    }
    private fun fromProps(p: MtpObjectProps): CameraFile {
        val method = TransferManager::class.java.getDeclaredMethod("cameraFileFromProps", MtpObjectProps::class.java)
        method.isAccessible = true
        return method.invoke(manager, p) as CameraFile
    }
    private fun ByteBuffer.header(code: Int, type: Int, id: Int = 21) {
        putInt(id).putShort(code.toShort()).putShort(type.toShort())
    }
    private fun ByteBuffer.parent(p: Int, id: Int = 21) {
        header(MtpObjectProp.PARENT_OBJECT, MtpDataType.UINT32, id)
        putInt(p)
    }
    private fun ByteBuffer.created(raw: String, id: Int = 21) {
        header(MtpObjectProp.DATE_CREATED, MtpDataType.STRING, id)
        text(raw)
    }
    private fun frame(n: Int? = null, write: ByteBuffer.() -> Unit): ByteArray {
        val b = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        if (n != null) b.putInt(n)
        b.write()
        return b.array().copyOf(b.position())
    }
    private fun list(n: Int? = null, write: ByteBuffer.() -> Unit) =
        MtpObjectPropListParser.parseUsb(frame(n, write))!!.map(::fromProps)

    @Test fun preservesRawFractionParentAndSortAcrossReaders() {
        for (p in listOf(17, Int.MIN_VALUE)) for (s in listOf(date, full, "$date.0", date + "Z")) {
            val expected = "$p:$s"
            val single = info(s, p)
            assertEquals(expected, single.captureProof158)
            for (n in listOf(null, 4)) {
                val batch = list(n) { parent(p); created(s); parent(p); created(s) }.single()
                assertEquals(expected, batch.captureProof158)
                assertEquals(single.captureTimeMillis, batch.captureTimeMillis)
            }
        }
    }
    @Test fun truncatedOrUnterminatedObjectInfoStillSortsButNeverProves() {
        val ref = info(date).captureTimeMillis
        assertNotNull(ref)
        for (v in listOf(info(date, count = 20), info(date, count = 16, end = false),
            info(date, count = 15, end = false), info(date + '\u0000'))) {
            assertEquals(ref, v.captureTimeMillis)
            assertNull(v.captureProof158)
        }
    }
    @Test fun noProofForModifiedOnlyInvalidCalendarOrSentinel() {
        val a = info("", modified = date)
        val b = list(2) { parent(17); header(MtpObjectProp.DATE_MODIFIED, MtpDataType.STRING); text(date) }.single()
        assertEquals(info(date).captureTimeMillis, a.captureTimeMillis)
        assertEquals(a.captureTimeMillis, b.captureTimeMillis)
        assertNull(a.captureProof158)
        assertNull(b.captureProof158)
        for (s in listOf("20230229T125959", "20240228T240000", "$date.0000000000", "$date.")) {
            assertNull(info(s).captureProof158)
            assertNull(list(2) { parent(17); created(s) }.single().captureProof158)
        }
        for (p in listOf(0, -1, 21)) {
            assertNull(info(full, p).captureProof158)
            assertNull(list(2) { parent(p); created(full) }.single().captureProof158)
        }
    }
    @Test fun conflictingEntriesOnlyInvalidateThatHandle() {
        val files = list(8) {
            parent(17); created(full); parent(22); parent(17)
            parent(17, 22); created(full, 22)
            parent(17, 23); created(full, 23)
        }
        assertEquals(listOf(null, "17:$full", "17:$full"), files.map { it.captureProof158 })
        assertNotNull(files.first().captureTimeMillis)
        assertNull(list(4) { parent(17); created(full); created(date); created(full) }.single().captureProof158)
        assertNull(list(4) {
            parent(17); created(full)
            for (sid in 1..2) { header(MtpObjectProp.STORAGE_ID, MtpDataType.UINT32); putInt(sid) }
        }.single().captureProof158)
    }
    @Test fun suspectBulkIdentityDoesNotBecomeEvidence() {
        val broken = listOf(
            list(2) { parent(17); header(MtpObjectProp.DATE_CREATED, MtpDataType.STRING); text(date, 15, false) },
            list(2) { parent(17); created("\u0000$date") },
            list(2) { header(MtpObjectProp.PARENT_OBJECT, MtpDataType.UINT64); putLong(0x100000011L); created(date) },
            list { parent(17); created(date); putInt(123) }
        )
        for (files in broken) {
            assertNotNull(files.single().captureTimeMillis)
            assertNull(files.single().captureProof158)
        }
        val complete = frame(2) { parent(17); created(date) }
        assertNull(MtpObjectPropListParser.parseUsb(complete.copyOf(complete.size - 1)))
    }
}
