package com.nikonlink.app.camera.liveview.osd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsdRleDecoderTest {
    private fun putU32(buffer: ByteArray, offset: Int, value: Int) {
        repeat(4) { buffer[offset + it] = (value ushr (8 * it)).toByte() }
    }

    @Test
    fun parses_valid_z6or_v2_header_and_rejects_bad_magic() {
        val raw = ByteArray(64)
        putU32(raw, 0, OsdRleDecoder.MAGIC)
        putU32(raw, 4, OsdRleDecoder.VERSION_V2)
        putU32(raw, 8, 7)
        putU32(raw, 12, 0)
        putU32(raw, 16, 1024)
        putU32(raw, 20, 682)
        putU32(raw, 24, 0xC4100000.toInt())
        putU32(raw, 28, 1234)
        putU32(raw, 36, 0xDCBAF000.toInt())
        putU32(raw, 60, OsdRleDecoder.MAGIC.inv())

        val h = OsdRleDecoder.parseHeader(raw)
        assertNotNull(h)
        h!!
        assertEquals(2, h.version)
        assertEquals(7, h.seq)
        assertEquals(0, h.status)
        assertEquals(0xC4100000L, h.bufAddr)
        assertEquals(1234, h.rleBytes)
        assertEquals(0xDCBAF000L, h.bankColor)

        raw[0] = 0
        assertNull(OsdRleDecoder.parseHeader(raw))
    }

    @Test
    fun decodes_v2_compact_rle_pair_into_argb_transparent_buffer() {
        // 1 run at pair index 5 (pixels 10, 11), length 1 pair: Y0=255, Y1=255, U4=8, V4=8, A0=15(255), A1=8(136)
        val rle = ByteArray(4 + 4 + 4)
        putU32(rle, 0, 5 or (1 shl 20))
        rle[4] = 0xFF.toByte() // y0
        rle[5] = 0xFF.toByte() // y1
        rle[6] = 0x88.toByte() // u4=8, v4=8
        rle[7] = 0x8F.toByte() // a0=15 -> 255, a1=8 -> 136

        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertTrue(OsdRleDecoder.decodeIntoArgb(rle, rle.size, pixels, OsdRleDecoder.VERSION_V2))
        assertEquals(0, pixels[0])
        assertEquals(0xFF, (pixels[10] ushr 24) and 0xFF)
        assertEquals(136, (pixels[11] ushr 24) and 0xFF)
        assertEquals(0, pixels[12])
    }

    // ---------------------------------------------------------------- 负例（各针对一道闸门）

    /** 闸门：`runLen <= 0`（段头里 runLen 位段为 0，但不是结束符 0）。 */
    @Test
    fun rejects_run_with_zero_length() {
        val rle = ByteArray(8)
        putU32(rle, 0, 5) // runLen = 0，hdr != 0 → 非法，不能当成结束符
        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, rle.size, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, rle.size, pixels, OsdRleDecoder.VERSION_V2))
    }

    /** 闸门：`startPair + runLen > maxPairs`（段画到缓冲区外）。 */
    @Test
    fun rejects_run_past_last_pair() {
        val rle = ByteArray(12)
        val maxPairs = (OsdRleDecoder.OSD_W / 2) * OsdRleDecoder.OSD_H
        putU32(rle, 0, (maxPairs - 1) or (8 shl 20))
        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, rle.size, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, rle.size, pixels, OsdRleDecoder.VERSION_V2))
    }

    /** 闸门：`pos + runLen * bytesPerPair > rleLen`（读取越界，载荷被截断）。 */
    @Test
    fun rejects_truncated_run_payload() {
        val rle = ByteArray(4 + 4) // 声明 2 对 = 8 B，实际只剩 4 B
        putU32(rle, 0, 5 or (2 shl 20))
        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, rle.size, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, rle.size, pixels, OsdRleDecoder.VERSION_V2))
    }

    /** 闸门：`rleLen` 超长 / 为负 / 超过缓冲区大小。 */
    @Test
    fun rejects_out_of_range_rle_len() {
        val rle = ByteArray(16)
        putU32(rle, 0, 5 or (1 shl 20))
        putU32(rle, 8, 0) // 正常终止符
        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, rle.size + 1, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, 2, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, rle.size + 1, pixels, OsdRleDecoder.VERSION_V2))
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, 2, pixels, OsdRleDecoder.VERSION_V2))
    }

    /** 闸门：`outPixels` 太小（不能画到调用方的数组外面）。 */
    @Test
    fun rejects_too_small_out_pixels() {
        val rle = ByteArray(4 + 4 + 4)
        putU32(rle, 0, 5 or (1 shl 20))
        putU32(rle, 8, 0)
        val pixels = IntArray(11) // 至少要 1024*682
        assertFalse(OsdRleDecoder.decodeIntoArgb(rle, rle.size, pixels, OsdRleDecoder.VERSION_V2))
    }

    /** 闸门：缺 `0x00000000` 终止符（载荷被截断时最典型的表现，正是「坏帧画到屏上」的来源）。 */
    @Test
    fun rejects_payload_without_terminator() {
        val rle = ByteArray(4 + 4) // 一段合法数据，但后面没有终止符
        putU32(rle, 0, 5 or (1 shl 20))
        rle[4] = 0xFF.toByte()
        rle[5] = 0xFF.toByte()
        rle[6] = 0x88.toByte()
        rle[7] = 0x8F.toByte()
        val pixels = IntArray(OsdRleDecoder.OSD_W * OsdRleDecoder.OSD_H)
        assertFalse(OsdRleDecoder.isPayloadIntact(rle, rle.size, OsdRleDecoder.VERSION_V2))
    }

    /** hash==0（生成端未填）不算坏帧：结构合法的载荷必须放行。 */
    @Test
    fun accepts_structurally_valid_payload_with_zero_hash() {
        val raw = ByteArray(64)
        putU32(raw, 0, OsdRleDecoder.MAGIC)
        putU32(raw, 4, OsdRleDecoder.VERSION_V3)
        putU32(raw, 8, 11)
        putU32(raw, 16, 512)
        putU32(raw, 20, 341)
        putU32(raw, 24, 0xC4A00000.toInt())
        putU32(raw, 28, 12)
        putU32(raw, 32, 0) // hash 未填
        putU32(raw, 60, OsdRleDecoder.MAGIC.inv())
        val h = OsdRleDecoder.parseHeader(raw)
        assertNotNull(h)
        assertEquals(0, h!!.hash)

        val rle = ByteArray(12)
        putU32(rle, 0, 5 or (1 shl 20))
        putU32(rle, 8, 0)
        assertTrue(OsdRleDecoder.isPayloadIntact(rle, rle.size, h.version, h.width, h.height))
    }
}
