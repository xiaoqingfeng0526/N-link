package com.nikonlink.app.camera.gallery.studio.finish

import kotlin.math.roundToInt

/** CPU sRGB only. Preserve both 8-bit stage boundaries, including LUT-before-WB. */
internal class OriginalCurveGradeP1 private constructor(
    private val prefix: OriginalSdrPointColor21,
    curves: DevelopCurves
) {
    // With only the master curve enabled each channel has the same transfer.
    // Materialize it once so the rendering loop never consults mutable UI lists.
    private val codes = if (curves.neutral) null else LumenColor(DevelopColor(curves = curves)).let { transform ->
        IntArray(256) { code ->
            val v = code / 255.0
            (transform.pixel(v, v, v).r.coerceIn(0.0, 1.0) * 255).roundToInt()
        }
    }

    fun pixel(input: Int): Int {
        val c = prefix.pixel(input)
        val table = codes ?: return c
        return (c and -0x1000000) or (table[c ushr 16 and 255] shl 16) or
            (table[c ushr 8 and 255] shl 8) or table[c and 255]
    }

    companion object {
        fun accepts(c: ColorLayer): Boolean {
            if (c.source != ColorSource.CUBE || !c.adjust.isLegacyNeutral) return false
            val curves = c.develop.curves
            if ((curves.neutral && c.adjust.basic.exposure == 0f) ||
                c.develop != DevelopColor(curves = DevelopCurves(smooth = curves.smooth, master = curves.master))) return false
            return OriginalSdrPointColor21.eligible(c.copy(develop = DevelopColor()))
        }

        fun prepare(c: ColorLayer): OriginalCurveGradeP1 {
            require(accepts(c))
            val curves = c.develop.curves
            val frozen = DevelopCurves(smooth = curves.smooth, master = curves.master.toList())
            val prefix = requireNotNull(OriginalSdrPointColor21.prepare(c.copy(develop = DevelopColor())))
            return OriginalCurveGradeP1(prefix, frozen)
        }
    }
}
