package com.nikonlink.app.ui.processing

/**
 * 输出规格·尺寸上限的档位换算（纯函数，便于单测）。
 *
 * 存的是**长边像素**（`AppSettings.processingMaxLongEdge`），`0` 表示原图不缩放；
 * 界面用一条离散 M3 Slider 表达，索引与像素在这张表里一一对应。
 * 只做换算，不做缩放——真正的重编码要等流水线执行链落地。
 */
object ProcessingOutputSpec {

    /** 档位表：索引越小上限越大（0 在最左 = 不缩放） */
    val longEdgeSteps: List<Int> = listOf(0, 4096, 3200, 2560, 2048, 1440, 1080)

    /**
     * 像素 → 档位索引。
     *
     * 存量值可能不在表里（旧版本写过的、或将来加了新档位）：取**最接近**的档位，
     * 距离相同取上限更大的那个 —— 宁可少缩一点，不要悄悄多缩。
     */
    fun indexOf(px: Int): Int {
        if (px <= 0) return 0
        var best = 1
        var bestDiff = Int.MAX_VALUE
        for (i in 1 until longEdgeSteps.size) {
            val diff = kotlin.math.abs(longEdgeSteps[i] - px)
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
        return best
    }

    /** 档位索引 → 像素；越界夹到两端（Slider 浮点取整后可能越界） */
    fun pxAt(index: Int): Int = longEdgeSteps[index.coerceIn(0, longEdgeSteps.lastIndex)]

    /** Slider 的档位数（M3 `steps` 要的是中间档数，不是总档数） */
    val sliderSteps: Int get() = longEdgeSteps.size - 2
}
