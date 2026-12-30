package com.nikonlink.app.camera.gallery.export

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** NP3 TLVs are big-endian. Keep opaque parameter values and their order when exporting. */
object Np3Parser {
    const val LIMIT = 65536
    internal const val MAGIC = 0x4e435000

    data class Recipe(
        val name: String, val version: String, val base: Int, val bytes: Int,
        val fields: Map<Int, ByteArray>, val parameters: Map<String, String>,
        val curve: Np3Curve?, val note: String,
    ) {
        val parameterCount get() = fields.keys.count { it in 0x400..0x2000 && it % 256 == 0 }
        val summary get() = listOf(
            if (curve == null) "仅参数，无曲线" else "含曲线 257 点",
            "$parameterCount 项参数（含保留字段）", "$bytes 字节", "版本 $version",
        ).joinToString(" · ")
    }

    internal fun records(bytes: ByteArray): Map<Int, ByteArray> {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(bytes.size in 12..LIMIT && data.int == MAGIC) { "NP3 文件头或大小无效" }
        val fields = linkedMapOf<Int, ByteArray>()
        while (data.remaining() >= 4) {
            val tag = data.int
            if (tag == 0) {
                require(!data.hasRemaining() && fields.isNotEmpty()) { "NP3 结束标记异常" }
                return fields
            }
            require(tag !in fields && data.remaining() >= 4) { "NP3 记录重复或不完整" }
            val size = data.int
            require(size in 0..data.remaining()) { "NP3 记录长度无效" }
            fields[tag] = ByteArray(size).also { data.get(it) }
        }
        throw IllegalArgumentException("NP3 缺少结束标记")
    }

    fun parse(bytes: ByteArray): Recipe {
        val fields = records(bytes)
        val version = fields[0x100]?.decodeToString()
        require(version == "0300" || version == "0310") { "NP3 版本不支持或缺失" }
        val last = if (version == "0310") 32 else 22
        for (index in 1..last) {
            val expected = when (index) { 1 -> 4; 2 -> 20; 31 -> 28; 32 -> 20; else -> 2 }
            require(fields[index shl 8]?.size == expected) { "NP3 第 $index 项缺失或长度错误" }
        }
        fun ByteArray.u(i: Int) = this[i].toInt() and 255
        fun ByteArray.s(i: Int) = (u(i) - 128).coerceIn(-100, 100)
        val base = fields.getValue(0x300).let { (it.u(0) shl 8) or it.u(1) }
        val params = linkedMapOf<String, String>()
        fun scalar(tag: Int, title: String, low: Int, high: Int) {
            val raw = fields[tag]?.u(0) ?: return
            params[title] = when {
                low == 0 -> (raw - 128).coerceIn(0, high).takeIf { raw != 255 }?.toString() ?: "0"
                raw == 0 || raw == 1 || raw == 255 -> "未设定"
                else -> (raw - 128).coerceIn(low, high).toString()
            }
        }
        scalar(0x600, "锐化", -12, 36)
        scalar(0x1600, "中等锐化", -20, 20)
        scalar(0x700, "清晰度", -20, 20)
        scalar(0x800, "对比度", -12, 12)
        scalar(0x900, "亮度", -6, 6)
        scalar(0xa00, "饱和度", -12, 12)
        scalar(0xb00, "色相", -12, 12)
        scalar(0xc00, "滤镜", 0, 4)
        scalar(0xd00, "调色", 0, 9)
        scalar(0xe00, "调色浓度", 0, 28)
        listOf("对比度", "高光", "阴影", "白色", "黑色", "饱和度").forEachIndexed { i, key ->
            scalar(0x1900 + i * 256, "灵活颜色 · $key", -100, 100)
        }
        fields[0x1f00]?.let { block ->
            require(block.size == 28) { "颜色混合记录无效" }
            listOf("红", "橙", "黄", "绿", "青", "蓝", "紫", "洋红").forEachIndexed { i, key ->
                params["混色 · $key"] = (0..2).joinToString(" / ") { block.s(3 * i + it).toString() }
            }
        }
        fields[0x2000]?.let { block ->
            require(block.size == 20) { "色彩分级记录无效" }
            listOf("阴影", "中间调", "高光").forEachIndexed { i, key ->
                val j = i * 4
                val hue = (((block.u(j) and 15) shl 8) or block.u(j+1)).coerceAtMost(359)
                params["分级 · $key"] = "$hue° / ${block.s(j+2).coerceAtLeast(0)} / ${block.s(j+3)}"
            }
            params["混合"] = block.s(16).coerceAtLeast(0).toString()
            params["平衡"] = block.s(18).toString()
        }
        return Recipe(fields.getValue(0x200).decodeToString().substringBefore('\u0000').trim(),
            version, base, bytes.size, fields, params, fields[2]?.let(Np3Curve::readCurve),
            fields[0x10100]?.decodeToString()?.trimEnd('\u0000').orEmpty())
    }
}

object Np3Stripper {
    fun stripCurve(bytes: ByteArray): ByteArray {
        val source = Np3Parser.parse(bytes)
        val curve = source.fields[2] ?: return bytes.copyOf()
        val out = ByteBuffer.allocate(bytes.size - 8 - curve.size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(Np3Parser.MAGIC)
        source.fields.forEach { (tag, data) ->
            if (tag != 2) out.putInt(tag).putInt(data.size).put(data)
        }
        return out.putInt(0).array().also { check(Np3Parser.parse(it).curve == null) }
    }
}
