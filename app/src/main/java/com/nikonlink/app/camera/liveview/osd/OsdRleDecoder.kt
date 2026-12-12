package com.nikonlink.app.camera.liveview.osd

/**
 * 阿古斯侧载模块 `z62_osd_rle.h`（魔数 `Z6OR` v1）的纯 Kotlin 解码器（无 android 依赖）。
 *
 * 协议约定：
 *  - 64 字节遥测头位于 [Z6RamMap.TELEM_HEADER]（小端 u32[16]），地址绑定固件版本，见 [Z6RamMap]；
 *  - RLE 载荷按 2 像素对（YYUV422 4B + alpha 2B = 6B/对）编码，仅包含 `alpha != 0` 的连续段；
 *  - 每段头为 u32 LE：`(startPair & 0xFFFFF) | ((runLen & 0xFFF) << 20)`，以 `0x00000000` 结束。
 */
object OsdRleDecoder {
    private object Le {
        fun getU32(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8) or
                ((bytes[offset + 2].toInt() and 255) shl 16) or (bytes[offset + 3].toInt() shl 24)
        fun getU32AsLong(bytes: ByteArray, offset: Int) = getU32(bytes, offset).toLong() and 0xffffffffL
    }

    /** 遥测头地址的唯一来源在 [Z6RamMap]（绑定固件版本的地址集中在那一处）。 */
    const val TELEM_ADDR = Z6RamMap.TELEM_HEADER
    const val TELEM_BYTES = 64
    const val MAGIC = 0x524F365A // 'Z6OR'
    const val VERSION_V1 = 1
    const val VERSION_V2 = 2
    const val VERSION_V3 = 3
    const val OSD_W = 1024
    const val OSD_H = 682
    const val MAX_RLE_BYTES = 512 * 1024

    data class Header(
        val version: Int,
        val seq: Int,
        val status: Int,
        val width: Int,
        val height: Int,
        val bufAddr: Long,
        val rleBytes: Int,
        /**
         * 生成端 `z62_osd_rle.h` 的 `t[8]`：**相机源 bank 指纹，不是 RLE 载荷的校验和**。
         * 本地无法复算，校验策略见 [isPayloadIntact]。
         */
        val hash: Int,
        val bankColor: Long,
        val nonzeroPx: Int,
        val packTicks: Int,
    )

    fun parseHeader(data: ByteArray): Header? {
        if (data.size < TELEM_BYTES) return null
        val magic = Le.getU32(data, 0)
        val invMagic = Le.getU32(data, 60)
        if (magic != MAGIC || invMagic != MAGIC.inv()) return null
        val ver = Le.getU32(data, 4)
        if (ver !in VERSION_V1..VERSION_V3) return null
        val seq = Le.getU32(data, 8)
        val status = Le.getU32(data, 12)
        val width = Le.getU32(data, 16)
        val height = Le.getU32(data, 20)
        if (!((width == 1024 && height == 682) || (width == 512 && height == 341))) return null
        val bufAddr = Le.getU32AsLong(data, 24)
        val rleBytes = Le.getU32(data, 28)
        if (rleBytes < 0 || rleBytes > MAX_RLE_BYTES) return null
        val hash = Le.getU32(data, 32)
        val bankColor = Le.getU32AsLong(data, 36)
        val nonzeroPx = Le.getU32(data, 44)
        val packTicks = Le.getU32(data, 48)
        return Header(
            version = ver,
            seq = seq,
            status = status,
            width = width,
            height = height,
            bufAddr = bufAddr,
            rleBytes = rleBytes,
            hash = hash,
            bankColor = bankColor,
            nonzeroPx = nonzeroPx,
            packTicks = packTicks,
        )
    }

    /**
     * 载荷完整性闸门（解码前调用）。
     *
     * ## [Header.hash] 到底是什么（读生成端 `Z62-Argus-v2/src/plugin/z62_osd_rle.h` 的结论）
     *
     * 头部 `t[8]` 写的是 `picked_fp`，即 `z62_osd_bank_fingerprint(picked_bank, &nz)` 的结果：
     * 对**相机 DRAM 里 OSD 源 bank** 做的素数步长指纹 ——
     * `h = 2166136261u ^ bank_color`，`p` 以 **257** 步进遍历 `512*682 = 349,184` 个源像素对，
     * 对 alpha（位于 `bank_color + 0x00155000`）非 0 的样点做
     * `h ^= (p ^ (a16 << 16) ^ color_u32[p]); h *= 16777619u;`。
     *
     * 它**不是** RLE 载荷的校验和：本地要复算同一个值，得额外从相机读 ≈1,358 个非连续的
     * 6 字节样点（每个都要一次 0xF032 事务），还依赖我们这边没有的常量 —— 偏移 `0x155000`
     * 与三个 bank 基址 `0xDC4A7000/0xDC82B000/0xDCBAF000`。生成端自己也已经用同一个指纹
     * 在 `post_fp != picked_fp` 时丢弃本次打包（源 bank 在编码期间被改写）。
     *
     * ## 因此采用的策略（宁可先不校验，也不要写一个错算法把好帧全丢掉）
     *
     * - `hash == 0`（生成端 init 之后首次 publish、或 seq==0）→ 不校验；
     * - `hash != 0` → **不做数值比对**（本地算不出来，硬比会 100% 误杀好帧），
     *   由调用方打一行一次性诊断日志说明原因；
     * - 真正能挡坏帧的是本函数的结构闸门，全部可从载荷本地验证：
     *   1. `rleLen` 合法（`4..rle.size`）；
     *   2. 每段 `runLen` 必须 > 0，且 `startPair + runLen <= maxPairs`（不能画到缓冲区外）；
     *   3. `pos + runLen * bytesPerPair <= rleLen`（读取不能越过实际读回的字节数）；
     *   4. 必须以 `0x00000000` 终止符收尾 —— 生成端总是把这 4 B 写进 `rle_bytes`，
     *      缺终止符 = 载荷被截断 / 读歪了，正是「坏帧一路画到屏上」的那类。
     *
     * @return `true` = 通过闸门，可以解码；`false` = 判为坏帧，调用方应丢弃该帧。
     */
    fun isPayloadIntact(
        rle: ByteArray,
        rleLen: Int,
        version: Int,
        width: Int = OSD_W,
        height: Int = OSD_H,
    ): Boolean {
        if (rleLen < 4 || rleLen > rle.size) return false
        val maxPairs = (width / 2) * height
        if (maxPairs <= 0) return false
        val bytesPerPair = if (version == VERSION_V1) 6 else 4
        var pos = 0
        while (pos + 4 <= rleLen) {
            val hdr = Le.getU32(rle, pos)
            pos += 4
            if (hdr == 0) return true // 生成端结束符
            val startPair = hdr and 0xFFFFF
            val runLen = (hdr ushr 20) and 0xFFF
            if (runLen <= 0 || startPair + runLen > maxPairs) return false
            val need = runLen * bytesPerPair
            if (pos + need > rleLen) return false
            pos += need
        }
        return false // 没找到终止符
    }

    /**
     * 载荷的本地 32 位 FNV-1a（与生成端指纹同族但**不是同一个值**），
     * 仅用于坏帧日志里给出「实际值」，方便事后拿固件侧数据比对。
     */
    fun payloadFingerprint(rle: ByteArray, rleLen: Int): Int {
        var h = 2166136261u.toInt()
        val n = if (rleLen < rle.size) rleLen else rle.size
        var i = 0
        while (i < n) {
            h = h xor (rle[i].toInt() and 0xFF)
            h *= 16777619
            i++
        }
        return h
    }

    /**
     * 将 RLE 流解码到 `outPixels`（大小至少 `width * height`，ARGB_8888）。
     * 兼容 v1（6B/对）与 v2/v3（4B/对紧凑编码，支持 1024×682 与 512×341）。
     */
    fun decodeIntoArgb(
        rle: ByteArray,
        rleLen: Int,
        outPixels: IntArray,
        version: Int = VERSION_V3,
        width: Int = OSD_W,
        height: Int = OSD_H,
    ): Boolean {
        val totalPx = width * height
        val maxPairs = (width / 2) * height
        if (outPixels.size < totalPx || rleLen < 4 || rleLen > rle.size) return false
        outPixels.fill(0, 0, totalPx)
        val bytesPerPair = if (version == VERSION_V1) 6 else 4

        var pos = 0
        while (pos + 4 <= rleLen) {
            val hdr = Le.getU32(rle, pos)
            pos += 4
            if (hdr == 0) return true
            val startPair = hdr and 0xFFFFF
            val runLen = (hdr ushr 20) and 0xFFF
            if (runLen <= 0 || startPair + runLen > maxPairs) return false
            if (pos + runLen * bytesPerPair > rleLen) return false

            var px = startPair * 2
            for (k in 0 until runLen) {
                val y0 = rle[pos].toInt() and 0xFF
                val y1 = rle[pos + 1].toInt() and 0xFF
                val u: Int
                val v: Int
                val a0: Int
                val a1: Int
                if (version == VERSION_V1) {
                    u = (rle[pos + 2].toInt() and 0xFF) - 128
                    v = (rle[pos + 3].toInt() and 0xFF) - 128
                    a0 = rle[pos + 4].toInt() and 0xFF
                    a1 = rle[pos + 5].toInt() and 0xFF
                    pos += 6
                } else {
                    val uv = rle[pos + 2].toInt() and 0xFF
                    val aa = rle[pos + 3].toInt() and 0xFF
                    u = ((uv and 0x0F) shl 4) + 8 - 128
                    v = ((uv ushr 4) shl 4) + 8 - 128
                    val a0n = aa and 0x0F
                    val a1n = aa ushr 4
                    a0 = a0n * 17
                    a1 = a1n * 17
                    pos += 4
                }

                // BT.601 YUV -> RGB (integer approximation)
                val rOff = (359 * v) shr 8
                val gOff = (88 * u + 183 * v) shr 8
                val bOff = (454 * u) shr 8

                if (a0 != 0) {
                    val r0 = clampByte(y0 + rOff)
                    val g0 = clampByte(y0 - gOff)
                    val b0 = clampByte(y0 + bOff)
                    outPixels[px] = (a0 shl 24) or (r0 shl 16) or (g0 shl 8) or b0
                }
                if (a1 != 0) {
                    val r1 = clampByte(y1 + rOff)
                    val g1 = clampByte(y1 - gOff)
                    val b1 = clampByte(y1 + bOff)
                    outPixels[px + 1] = (a1 shl 24) or (r1 shl 16) or (g1 shl 8) or b1
                }
                px += 2
            }
        }
        return false
    }

    private fun clampByte(v: Int): Int = when {
        v < 0 -> 0
        v > 255 -> 255
        else -> v
    }
}
