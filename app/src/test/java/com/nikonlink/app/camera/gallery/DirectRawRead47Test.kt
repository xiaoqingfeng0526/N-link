package com.nikonlink.app.camera.gallery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DirectRawRead47Test {
    private val raw = CameraFile(81, "DSC_3851.NEF", 3_000_000L, 0xb103, 2, CameraFileFormat.RAW, 1000L)
    private val original = UsbBody47(777, rawHash47("cameraA"))
    private inner class Port : RawCardPort47 {
        var device: UsbBody47? = original
        var current: CameraFile? = raw
        var after: () -> Unit = {}
        override fun body() = device
        override suspend fun handles(card: Int): Set<Int>? = error("do not re-fetch whole card")
        override suspend fun names(): List<CameraFile>? = error("do not re-fetch metadata")
        override suspend fun info(handle: Int): CameraFile? { after(); return current }
    }

    @Test fun duplicatesCollapseAndWrongBodyCannotStart() {
        val port = Port()
        val request = DirectRawRead47(port, 777)
        assertEquals(listOf(raw), request.targets(listOf(raw, raw)))
        assertThrows(IllegalStateException::class.java) { DirectRawRead47(port, 776) }
        assertThrows(IllegalStateException::class.java) { request.targets(listOf(raw, raw.copy(size = 1))) }
        assertThrows(IllegalStateException::class.java) { request.targets(listOf(raw.copy(format = CameraFileFormat.JPEG))) }
        assertThrows(IllegalStateException::class.java) { request.targets(listOf(raw.copy(captureTimeMillis = null))) }
        port.device = null
        assertThrows(IllegalStateException::class.java) { DirectRawRead47(port, 777) }
    }

    @Test fun refuseChangedFileOrDeviceBeforePublication() = runBlocking {
        val port = Port()
        val request = DirectRawRead47(port, 777)
        request.verify(raw)
        for (changed in listOf(null, raw.copy(handle = 3), raw.copy(size = 13), raw.copy(storageId = 91),
            raw.copy(captureTimeMillis = 302L), raw.copy(formatCode = 0x3801))) {
            port.current = changed
            assertTrue(runCatching { request.verify(raw) }.isFailure)
        }
        port.current = raw
        port.after = { port.device = original.copy(digest = rawHash47("cameraB")) }
        assertTrue(runCatching { request.verify(raw) }.isFailure)
        port.device = original.copy(session = 778)
        assertTrue(runCatching { request.verify(raw) }.isFailure)
    }
}
