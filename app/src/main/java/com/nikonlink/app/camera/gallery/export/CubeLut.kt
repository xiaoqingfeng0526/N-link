package com.nikonlink.app.camera.gallery.export

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/**
 * `.cube` 3D LUT 的最小解析与 CPU 应用（PRD FR-51）。
 *
 * 边界：
 * - 只支持 `LUT_3D_SIZE`（常见 17/33/65）与默认 `DOMAIN_MIN 0 0 0` / `DOMAIN_MAX 1 1 1`；
 *   1D LUT、非默认 domain 一律返回 null —— 宁可拒绝，也不悄悄算错颜色。
 * - 只做 CPU 三线性插值：预览档长边 ≤2048，4M 像素约 0.5–2s，已在 IO 线程调用；
 *   不引第三方图像库，不碰 GPU（避免与监看渲染链抢资源）。
 * - 不写文件、不改 EXIF；调用方拿到新 Bitmap 后自行回收源图。
 */
class CubeLut private constructor(
    val size: Int,
    private val data: FloatArray,
    internal val domainMax:Float=1f
) {

    companion object {
        /** Model output [1,3,B,G,R]. Copy to the renderer’s interleaved RGB order. */
        internal fun fromPlanarRgb(size:Int,values:FloatArray):CubeLut {
            require(size in 2..128 && values.size==size*size*size*3 && values.all { it.isFinite() })
            val plane=values.size/3
            return CubeLut(size,FloatArray(values.size){ i->values[(i%3)*plane+i/3] })
        }

        private val SPACE = Regex("""\s+""")
        private const val EPS = 1e-6f

        private fun asciiFieldSeparator(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

        // Common photo LUT rows: three unsigned d.dddddd fields, one space apart.
        // Both integers are exactly representable (< 2^24), so one FP32 division
        // rounds the decimal once, like parseFloat. Do not multiply by a reciprocal.
        private fun fixedSixTriple(line: String, out: FloatArray): Boolean {
            if (line.length != 26 || line[8] != ' ' || line[17] != ' ') return false
            for (field in 0..2) {
                val start = field * 9
                var digits = line[start] - '0'
                if (digits !in 0..9 || line[start + 1] != '.') return false
                for (i in start + 2 until start + 8) {
                    val digit = line[i] - '0'
                    if (digit !in 0..9) return false
                    digits = digits * 10 + digit
                }
                out[field] = digits.toFloat() / 1_000_000f
            }
            return true
        }

        /** Hot path only for ordinary ASCII decimal triples. Any uncommon spelling
         * still goes through the old split/toFloatOrNull path without partial append. */
        private fun plainTriple(line: String, out: FloatArray): Boolean {
            var i = 0
            for (field in 0..2) {
                val start = i
                while(i < line.length && !asciiFieldSeparator(line[i])) {
                    val c = line[i++]
                    if(c !in '0'..'9' && c != '.' && c != '-' && c != '+' && c != 'e' && c != 'E') return false
                }
                if(i == start)return false
                // Same FP32 rounding as the existing String.toFloatOrNull after grammar validation.
                out[field] = try { java.lang.Float.parseFloat(line.substring(start,i)) }
                    catch (_:NumberFormatException){ return false }
                while(i < line.length && asciiFieldSeparator(line[i]))i++
            }
            return true
        }

        /** 解析失败返回 null；调用方应回退到「不加 LUT」而不是让整次导出失败。 */
        fun parse(text: String,allowAuthorDomain:Boolean=false): CubeLut? =
            parseImpl(text,allowAuthorDomain,false)

        internal fun parseVerifiedPhotoCube(text:String):CubeLut? = parseImpl(text,false,true)

        private fun parseImpl(text: String,allowAuthorDomain:Boolean,fastDecimal:Boolean): CubeLut? {
            var size = 0
            var domain=1f
            var values = FloatArray(3072)
            var count = 0
            val triple = FloatArray(3)

            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val upper = if(line[0].isLetter())line.uppercase(Locale.US) else ""
                when {
                    upper.startsWith("TITLE") -> continue
                    upper.startsWith("LUT_3D_SIZE") -> {
                        size = line.split(SPACE).lastOrNull()?.toIntOrNull() ?: return null
                        if (size !in 2..128) return null
                    }
                    upper.startsWith("DOMAIN_MIN") || upper.startsWith("DOMAIN_MAX") -> {
                        val expected = if (upper.startsWith("DOMAIN_MIN")) 0f else 1f
                        val parts = line.split(SPACE).drop(1).mapNotNull { it.toFloatOrNull() }
                        if(parts.size!=3||parts.any{!it.isFinite()})return null
                        if(allowAuthorDomain&&expected==1f&&parts.all{abs(it-1.0001f)<=EPS})domain=1.0001f
                        else if(parts.any{abs(it-expected)>EPS})return null
                    }
                    upper.startsWith("LUT_1D_SIZE") -> return null
                    else -> {
                        if (fixedSixTriple(line, triple) || (fastDecimal && plainTriple(line, triple))) {
                            if(count+3>128*128*128*3)return null
                            if(count+3>values.size)values=values.copyOf(minOf(values.size*2,128*128*128*3))
                            triple.copyInto(values,count)
                            count+=3
                            continue
                        }
                        val parts = line.split(SPACE, limit=4)
                        if (parts.size < 3) continue
                        if(count+3>128*128*128*3)return null
                        if(count+3>values.size)values=values.copyOf(minOf(values.size*2,128*128*128*3))
                        repeat(3) { i ->
                            values[count++]=parts[i].toFloatOrNull() ?: return null
                        }
                    }
                }
            }

            if (size < 2) return null
            if (count != size * size * size * 3) return null
            return CubeLut(size, values.copyOf(count),domain)
        }
    }

    internal fun gpuEntries(): FloatArray = data.copyOf()

    /**
     * 三线性插值。索引顺序按 .cube 规范：R 变化最快（r + g·N + b·N²）。
     * 逐像素批量取放，避免 getPixel/setPixel 的 JNI 往返。
     */
    fun apply(src:Bitmap):Bitmap=blend(src,1f)
    internal fun blend(src: Bitmap,intensity:Float): Bitmap {
        require(intensity.isFinite()&&intensity in 0f..1f)
        if(intensity==0f)return src
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src

        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            if(i%w==0&&Thread.currentThread().isInterrupted)throw InterruptedException()
            out[i]=packedExact(pixels[i],intensity)

        }

        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(out, 0, w, 0, 0, w, h)
        return dst
    }
    // Only standard normalized photography tables with tightly bounded coefficients
    // are admitted to the FP32 GLES guard. Other tables keep the original renderer.
    internal fun raw12FusionEligible():Boolean =
        domainMax==1f && size in 2..33 && data.all{it.isFinite()&&kotlin.math.abs(it)<=2f}
    internal fun packedExact(c:Int,intensity:Float=1f):Int {
        val n = size - 1
        val nf = n.toFloat()/domainMax
        val d = data
        val grid = size
        val rf = ((c ushr 16) and 0xFF) / 255f * nf
        val gf = ((c ushr 8) and 0xFF) / 255f * nf
        val bf = (c and 0xFF) / 255f * nf

        val r0 = floor(rf).toInt().coerceIn(0, n)
        val g0 = floor(gf).toInt().coerceIn(0, n)
        val b0 = floor(bf).toInt().coerceIn(0, n)
        val r1 = min(r0 + 1, n)
        val g1 = min(g0 + 1, n)
        val b1 = min(b0 + 1, n)
        val fr = rf - r0
        val fg = gf - g0
        val fb = bf - b0

        val w000 = (1 - fr) * (1 - fg) * (1 - fb)
        val w100 = fr * (1 - fg) * (1 - fb)
        val w010 = (1 - fr) * fg * (1 - fb)
        val w110 = fr * fg * (1 - fb)
        val w001 = (1 - fr) * (1 - fg) * fb
        val w101 = fr * (1 - fg) * fb
        val w011 = (1 - fr) * fg * fb
        val w111 = fr * fg * fb

        val i000 = ((b0 * grid + g0) * grid + r0) * 3
        val i100 = ((b0 * grid + g0) * grid + r1) * 3
        val i010 = ((b0 * grid + g1) * grid + r0) * 3
        val i110 = ((b0 * grid + g1) * grid + r1) * 3
        val i001 = ((b1 * grid + g0) * grid + r0) * 3
        val i101 = ((b1 * grid + g0) * grid + r1) * 3
        val i011 = ((b1 * grid + g1) * grid + r0) * 3
        val i111 = ((b1 * grid + g1) * grid + r1) * 3

        val ri = d[i000] * w000 + d[i100] * w100 + d[i010] * w010 + d[i110] * w110 +
            d[i001] * w001 + d[i101] * w101 + d[i011] * w011 + d[i111] * w111
        val gi = d[i000 + 1] * w000 + d[i100 + 1] * w100 + d[i010 + 1] * w010 + d[i110 + 1] * w110 +
            d[i001 + 1] * w001 + d[i101 + 1] * w101 + d[i011 + 1] * w011 + d[i111 + 1] * w111
        val bi = d[i000 + 2] * w000 + d[i100 + 2] * w100 + d[i010 + 2] * w010 + d[i110 + 2] * w110 +
            d[i001 + 2] * w001 + d[i101 + 2] * w101 + d[i011 + 2] * w011 + d[i111 + 2] * w111

        fun mixed(value:Float,src:Int):Int {
            val out=value.coerceIn(0f,1f)*255f
            return if(intensity==1f)(out+.5f).toInt() else (src+intensity*(out-src)+.5f).toInt()
        }
        val rr=mixed(ri,c ushr 16 and 255)
        val gg=mixed(gi,c ushr 8 and 255)
        val bb=mixed(bi,c and 255)
        return (c and 0xFF000000.toInt()) or (rr shl 16) or (gg shl 8) or bb
    }

}
