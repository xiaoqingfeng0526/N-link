package com.nikonlink.app.ui.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 尺寸上限档位的换算：滑杆索引 ↔ 长边像素。
 *
 * 这一层是纯函数，值得钉住的部分是**存量值不在档位表里时的回退方向**——
 * 宁可少缩一点（取上限更大的邻近档），也不要因为换算写错而多缩一档。
 */
class ProcessingOutputSpecTest {

    @Test
    fun `zero means original size and sits at index zero`() {
        assertEquals(0, ProcessingOutputSpec.indexOf(0))
        // 负数（脏数据）按原图处理，不跑到表尾去
        assertEquals(0, ProcessingOutputSpec.indexOf(-5))
        assertEquals(0, ProcessingOutputSpec.pxAt(0))
    }

    @Test
    fun `every step round-trips between index and pixels`() {
        ProcessingOutputSpec.longEdgeSteps.forEachIndexed { index, px ->
            assertEquals(index, ProcessingOutputSpec.indexOf(px))
            assertEquals(px, ProcessingOutputSpec.pxAt(index))
        }
    }

    @Test
    fun `off-table value snaps to the nearest step`() {
        // 3000：到 3200 差 200，到 2560 差 440 → 3200（索引 2）
        assertEquals(2, ProcessingOutputSpec.indexOf(3000))
        // 2500：到 2560 差 60 → 索引 3
        assertEquals(3, ProcessingOutputSpec.indexOf(2500))
        // 1234：到 1080 差 154 最近 → 索引 6
        assertEquals(6, ProcessingOutputSpec.indexOf(1234))
        // 任何正数都必须落到表内的某一档，不能返回 0（0 是「不缩放」）
        assertTrue(ProcessingOutputSpec.indexOf(777) in 1 until ProcessingOutputSpec.longEdgeSteps.size)
    }

    @Test
    fun `out of range index clamps to the ends`() {
        assertEquals(ProcessingOutputSpec.longEdgeSteps.last(), ProcessingOutputSpec.pxAt(99))
        assertEquals(0, ProcessingOutputSpec.pxAt(-1))
    }

    @Test
    fun `slider steps is the count of in-between stops`() {
        // M3 Slider 的 steps 是中间档数：7 个位置 → 5 个中间档
        assertEquals(ProcessingOutputSpec.longEdgeSteps.size - 2, ProcessingOutputSpec.sliderSteps)
        assertTrue(ProcessingOutputSpec.sliderSteps > 0)
    }
}
