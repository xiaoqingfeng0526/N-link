package com.nikonlink.app.camera.gallery.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** FR-51：.cube 解析的边界。apply() 依赖 Bitmap，留给真机走查。 */
class CubeLutTest {

    @Test
    fun sixDecimalPhotoRowsMatchFloatParserBitForBit() {
        val n = 17
        val expected = IntArray(n * n * n * 3)
        val text = buildString {
            append("LUT_3D_SIZE $n\n")
            for (i in expected.indices) {
                val digits = when (i) {
                    0 -> 0
                    1 -> 1
                    2 -> 9_999_999
                    3 -> 1_000_000
                    else -> (i * 7919) % 10_000_000
                }
                val field = "${digits / 1_000_000}." + (digits % 1_000_000).toString().padStart(6, '0')
                expected[i] = java.lang.Float.parseFloat(field).toRawBits()
                append(field).append(if (i % 3 == 2) '\n' else ' ')
            }
        }
        for (lut in listOf(CubeLut.parse(text), CubeLut.parseVerifiedPhotoCube(text))) {
            val actual = requireNotNull(lut).gpuEntries()
            assertArrayEquals(expected, IntArray(actual.size) { actual[it].toRawBits() })
        }
    }

    @Test
    fun sixDecimalNearMissFallsBackWithoutAppendingPartialRows() {
        val row = "0.123456 1.000000 0.000001"
        val prefix = "LUT_3D_SIZE 2\n" + "$row\n".repeat(7)
        for (parse in listOf<(String) -> CubeLut?>({ CubeLut.parse(it) }, { CubeLut.parseVerifiedPhotoCube(it) })) {
            assertNull(parse(prefix + row.dropLast(1) + "x"))
            val mixed = requireNotNull(parse(prefix + "0.123456 1.000000 -0.00e00"))
            val entries = mixed.gpuEntries()
            assertEquals(0.123456f.toRawBits(), entries[21].toRawBits())
            assertEquals(1f.toRawBits(), entries[22].toRawBits())
            assertEquals((-0.0f).toRawBits(), entries[23].toRawBits())
            assertNull(parse(prefix + row.replace(' ', ',')))
        }
    }

    private val identity2 = """
        # 2x2x2 identity
        TITLE "identity"
        LUT_3D_SIZE 2
        DOMAIN_MIN 0.0 0.0 0.0
        DOMAIN_MAX 1.0 1.0 1.0
        0.0 0.0 0.0
        1.0 0.0 0.0
        0.0 1.0 0.0
        1.0 1.0 0.0
        0.0 0.0 1.0
        1.0 0.0 1.0
        0.0 1.0 1.0
        1.0 1.0 1.0
    """.trimIndent()

    @Test
    fun `解析标准三维 LUT`() {
        val lut = CubeLut.parse(identity2)
        assertEquals(2, lut?.size)
    }

    @Test
    fun `条目数与 size 不匹配时拒绝`() {
        val broken = identity2.replace("0.0 1.0 1.0\n1.0 1.0 1.0", "0.0 1.0 1.0")
        assertNull(CubeLut.parse(broken))
    }

    @Test
    fun `非默认 domain 拒绝，避免悄悄算错颜色`() {
        val text = identity2.replace("DOMAIN_MAX 1.0 1.0 1.0", "DOMAIN_MAX 2.0 2.0 2.0")
        assertNull(CubeLut.parse(text))
    }

    @Test
    fun `一维 LUT 拒绝`() {
        assertNull(CubeLut.parse("LUT_1D_SIZE 4\n0 0 0\n1 1 1"))
    }

    @Test
    fun `缺 size 或非法 size 拒绝`() {
        assertNull(CubeLut.parse("0.0 0.0 0.0"))
        assertNull(CubeLut.parse("LUT_3D_SIZE 1\n0 0 0"))
        assertNull(CubeLut.parse("LUT_3D_SIZE 999\n0 0 0"))
    }

    @Test
    fun `注释与空行不影响解析`() {
        val text = "\n# comment\n\n" + identity2
        assertEquals(2, CubeLut.parse(text)?.size)
    }
}
