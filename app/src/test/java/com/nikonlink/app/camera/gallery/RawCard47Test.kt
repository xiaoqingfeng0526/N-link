package com.nikonlink.app.camera.gallery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RawCard47Test {
    private val jpeg = CameraFile(41, "DSC_0123.JPG", 100, 0x3801, 2, CameraFileFormat.JPEG, 1_731_000_000_000L)
    private val raw = jpeg.copy(handle = 42, fileName = "dsc_0123.nef", size = 700,
        formatCode = 0xb103, format = CameraFileFormat.RAW)
    private val body = UsbBody47(50, rawHash47("usb:123456"))
    private val src = RawSource47(body.digest, jpeg, rawHash47("camera bytes"))
    private val unrelated = jpeg.copy(handle = 43, fileName = "DSC_0002.JPG")

    private inner class Port : RawCardPort47 {
        var serial: UsbBody47? = this@RawCard47Test.body
        var objects = listOf(raw, jpeg, unrelated)
        var rows: List<CameraFile>? = objects
        var failList = false
        var onInfo: (Int) -> Unit = {}
        val reads = mutableListOf<Int>()
        override fun body() = serial
        override suspend fun handles(card: Int) = if (failList) null else objects.map { it.handle }.toSet()
        var nameReads = 0
        override suspend fun names(): List<CameraFile>? {
            nameReads++
            return rows
        }
        override suspend fun info(handle: Int): CameraFile? {
            onInfo(handle)
            reads += handle
            return objects.singleOrNull { it.handle == handle }
        }
    }

    private suspend fun failSafe(action: suspend () -> Any?) {
        try {
            action()
            fail("expected rejection")
        } catch (_: IllegalStateException) {}
    }

    @Test fun publicationRechecksCardAndContentAfterStaging49() = runBlocking {
        val port = Port()
        val batch = RawCardBatch47(port)
        val pair = batch.locate(src)
        val stamp = StoredJpeg47(src, rawHash47("same length A"), 13L)
        var published = 0
        suspend fun commit(current: StoredJpeg47? = stamp, sha: String = stamp.localSha, stop: Boolean = false) {
            batch.confirmSource49(pair, stamp, { current }, { sha }) {
                if (stop) throw CancellationException("cancel")
                batch.checkSession()
            }
            published++
        }
        val stable = port.objects
        port.objects = listOf(jpeg, raw, raw.copy(handle = unrelated.handle))
        port.rows = port.objects
        failSafe { commit() }
        port.objects = stable
        port.rows = stable
        failSafe { commit(sha = rawHash47("same length B")) }
        failSafe { commit(stamp.copy(source = src.copy(body = rawHash47("another body")))) }
        failSafe { commit(null) }
        try {
            commit(stop = true)
            fail("cancel ignored")
        } catch (_: CancellationException) {}
        assertEquals(0, published)
        commit()
        assertEquals(1, published)
        port.serial = null
        failSafe { commit() }
        assertEquals(1, published)
    }

    @Test fun legacyCameraRequiresPositiveSerialMatch() {
        assertTrue(sameSerial47("1234", " 0001234 "))
        assertFalse(sameSerial47(null, null))
        assertFalse(sameSerial47("00000", "00000"))
        assertFalse(sameSerial47("unknown", "unknown"))
        assertFalse(sameSerial47("1234", "1235"))
        assertFalse(sameSerial47("abc123", "123"))
    }

    @Test fun strictCameraPair() {
        assertEquals(raw, pairedNefOnCard47(jpeg, listOf(raw, jpeg)))
        assertNull(pairedNefOnCard47(jpeg, listOf(raw)))
        assertNull(pairedNefOnCard47(jpeg, listOf(jpeg)))
        assertNull(pairedNefOnCard47(jpeg, listOf(jpeg, raw, raw.copy(handle = 99))))
        assertNull(pairedNefOnCard47(jpeg, listOf(jpeg, jpeg.copy(handle = 99), raw)))
        assertNull(pairedNefOnCard47(jpeg, listOf(jpeg, raw, unrelated.copy(handle = raw.handle))))
    }

    @Test fun rejectsUnknownIdentityAndOtherExtensions() {
        listOf(raw.copy(storageId = 3), raw.copy(storageId = 0), raw.copy(handle = jpeg.handle),
            raw.copy(captureTimeMillis = null), raw.copy(captureTimeMillis = jpeg.captureTimeMillis!! + 1000),
            raw.copy(size = 0L), raw.copy(fileName = "DSC_0123.ARW"), raw.copy(fileName = "../DSC_0123.NEF"),
            raw.copy(format = CameraFileFormat.JPEG), raw.copy(handle = 0)).forEach {
            assertNull(pairedNefOnCard47(jpeg, listOf(jpeg, it)))
        }
    }

    @Test fun freshProofAndColdFallbackWithoutProperties() = runBlocking {
        val port = Port()
        val batch = RawCardBatch47(port)
        val pair = batch.locate(src)
        assertEquals(raw, pair.raw)
        assertEquals(listOf(42, 41), port.reads)
        batch.confirm(pair)
        assertEquals(listOf(42, 41, 41, 42), port.reads)
        val fallback = Port().apply { rows = null }
        assertEquals(raw, RawCardBatch47(fallback).locate(src).raw)
        assertEquals(setOf(41, 42, 43), fallback.reads.toSet())
    }

    @Test fun rejectsDifferentBodySameHandlesAndReconnect() = runBlocking {
        val port = Port()
        val batch = RawCardBatch47(port)
        failSafe { batch.locate(src.copy(body = rawHash47("usb:other"))) }
        assertTrue(port.reads.isEmpty())
        port.serial = body.copy(session = body.session + 1)
        failSafe { batch.locate(src) }
        port.serial = null
        failSafe { RawCardBatch47(port).locate(src) }
    }

    @Test fun refusesHotSwapInsideMetadataRead() = runBlocking {
        val port = Port()
        port.onInfo = { port.serial = body.copy(digest = rawHash47("other")) }
        failSafe { RawCardBatch47(port).locate(src) }
    }

    @Test fun shortReadAndCardChangesAbortBeforePublish() = runBlocking {
        val port = Port()
        val batch = RawCardBatch47(port)
        val pair = batch.locate(src)
        port.failList = true
        failSafe { batch.confirm(pair) }
        failSafe { batch.locate(src) }
        port.failList = false
        port.objects = listOf(jpeg, raw)
        failSafe { batch.confirm(pair) }
        port.objects = listOf(jpeg, raw.copy(size = 70), unrelated)
        failSafe { batch.confirm(pair) }
        port.objects = listOf(jpeg.copy(captureTimeMillis = null), raw, unrelated)
        failSafe { batch.confirm(pair) }
        failSafe { batch.locate(src) }
    }

    @Test fun missingOrDuplicateRowsNeverAuthorizeAmbiguity() = runBlocking {
        val port = Port()
        port.objects = port.objects + raw.copy(handle = 49)
        port.rows = port.objects.filterNot { it.handle == 49 } + unrelated
        failSafe { RawCardBatch47(port).locate(src) }
        assertTrue(49 in port.reads)
    }

    @Test fun burstKeepsObjectInfoBounded48() = runBlocking {
        val port = Port()
        val batch = RawCardBatch47(port)
        val pairs = (0 until 4).map { n ->
            jpeg.copy(handle = 10 + 2*n, fileName = "BURST_$n.JPG") to
                raw.copy(handle = 11 + 2*n, fileName = "BURST_$n.NEF")
        }
        val card = pairs.flatMap { listOf(it.first, it.second) } +
            List(2040) { jpeg.copy(handle = 100 + it, fileName = "FILL_$it.JPG") }
        pairs.forEachIndexed { n, (j, r) ->
            // 2045 -> 2048 objects. Every batch member sees a new capture.
            port.objects = card.take(2045 + n)
            port.rows = port.objects
            val pair = batch.locate(src.copy(jpeg = j))
            assertEquals(r, pair.raw)
            batch.confirm(pair)
        }
        assertTrue("serial reads=" + port.reads.size, port.reads.size <= 16)
        assertTrue("bulk reads=" + port.nameReads, port.nameReads <= 8)
        pairs.forEach { (j, r) ->
            assertEquals(2, port.reads.count { it == j.handle })
            assertEquals(2, port.reads.count { it == r.handle })
        }
    }

    @Test fun confirmationRequiresFreshProofForSameHandles48() = runBlocking {
        for (coverage in listOf("complete", "partial", "none")) {
            val port = Port()
            val batch = RawCardBatch47(port)
            fun refresh() {
                port.rows = when (coverage) {
                    "complete" -> port.objects
                    "partial" -> port.objects.filterNot { it.handle == unrelated.handle }
                    else -> null
                }
            }
            refresh()
            batch.confirm(batch.locate(src))
            val pair = batch.locate(src)
            // Unchanged handle set, a new duplicate while the NEF was in transit.
            port.objects = listOf(raw, jpeg, unrelated.copy(fileName = jpeg.fileName))
            refresh()
            port.reads.clear()
            failSafe { batch.confirm(pair) }
            if (coverage != "complete") assertTrue(unrelated.handle in port.reads)
        }
    }

    @Test fun hashAndCancellationWhileCheckingContent() {
        val bytes = ByteArray(700_000) { (it % 251).toByte() }
        val sha = shaOfStream47(bytes.inputStream())
        assertEquals(64, sha.length)
        bytes[bytes.lastIndex]++
        assertNotEquals(sha, shaOfStream47(bytes.inputStream()))
        var count = 0
        assertThrows(CancellationException::class.java) {
            shaOfStream47(bytes.inputStream()) { if (++count == 2) throw CancellationException("user") }
        }
        assertEquals(2, count)
    }
}
