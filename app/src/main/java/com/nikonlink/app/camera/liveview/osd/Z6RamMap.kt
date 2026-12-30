package com.nikonlink.app.camera.liveview.osd

/**
 * 相机 DRAM 只读地址表（唯一入口：0x94FF / 子命令 0xF032 读内存，**只用读，绝不用 0xF033 写**）。
 *
 * ## ⚠ 这些地址绑定固件版本
 *
 * 当前标定基准：**Z6 II C 1.70**（`master.bin` sha256 前缀 `BB836131`；阿古斯侧载模块
 * `z62_osd_rle.h` 的 `Z6OR` v3 在同一固件上取数）。
 *
 * **换固件必须重新标定这五个地址。** 失效表现是**原屏 OSD 静默失效**而不是崩溃：
 * 读回的数据不再匹配（`Z6OR` 魔数对不上 / 全是 0 / 读操作返回不支持），探测路径只是
 * 少打几行日志、把 `argusOsdSupported` 置 false，屏幕上什么都不出现，App 照常实时取景。
 * 所以调不出 OSD 时先怀疑这里，而不是先怀疑 UI。
 *
 * 五个地址原先散落在 [OsdRleDecoder.TELEM_ADDR] 与 `LvPreviewSession` 的探测分支里
 * （后者的行号一改就漂），统一收在这里，便于换固件时一次改完、一次核对。
 */
object Z6RamMap {

    /**
     * Z6OR 遥测头：64 字节 = 小端 u32[16]（见 `z62_osd_rle.h` 的 `z62_osd_publish_header`）。
     * 每 `LvPreviewSession.ARGUS_OSD_POLL_INTERVAL`（= 8）帧读一次。
     * 校验方式：u32[0] == 'Z6OR' 且 u32[15] == ~'Z6OR'。
     *
     * 验证固件：Z6 II C 1.70 / BB836131。
     * 失效表现：`OsdRleDecoder.parseHeader` 恒返回 null → 连续 5 次探测后
     * `argusOsdSupported = false`，原屏 OSD 静默不出现（无崩溃、无弹窗）。
     */
    const val TELEM_HEADER = 0xC5EFFF00L

    /**
     * TOUCH_PROBE ctrl 字（4 B）。仅用于诊断日志 `TOUCH_PROBE ctrl=...`，
     * 用来判断阿古斯触摸/对焦桥接有没有被宿主拉起。
     *
     * 验证固件：Z6 II C 1.70 / BB836131。
     * 失效表现：日志里变成 `ctrl=null`，其余功能不受影响（纯诊断）。
     */
    const val TOUCH_PROBE_CTRL = 0xC1821B6CL

    /**
     * TOUCH_PROBE slot 字（4 B）。与 [TOUCH_PROBE_CTRL] 成对，仅诊断日志用。
     *
     * 验证固件：Z6 II C 1.70 / BB836131。
     * 失效表现：日志里 `slot=null`，其余功能不受影响（纯诊断）。
     */
    const val TOUCH_PROBE_SLOT = 0xC181DA00L

    /**
     * z6cp 前置抓取标记（此处只读前 16 B，日志里打印前 8 B）。
     * 遥测头解析失败时用它判断「模块加载到哪一步了」。
     *
     * 验证固件：Z6 II C 1.70 / BB836131。
     * 失效表现：日志里 `z6cp=[null]` 或打印出明显无关的字节，OSD 仍然静默不出现（纯诊断）。
     */
    const val Z6CP_PRECAP_FLAG = 0xC5EFFE80L

    /**
     * 阿古斯宿主锚点（8 B = `{ptr, ~ptr}`，小端 u32 对）。
     *
     * 用法是**二次解引用**：先读本地址拿到 `ptr`，再把 `ptr` 当地址读 0x90 B 的 struct state
     * （`last_status @0x28` / `last_result @0x2C` / `fail_stage @0x78` / `fail_state @0x7C`）。
     * 因为第二个地址来自相机内存，必须先过 [isReadableRange] 的范围闸门，
     * 不能只靠 `ptr xor ~ptr == 0xFFFFFFFF` 兜底（那只能证明这对值是自洽的，不能证明可读）。
     *
     * 验证固件：Z6 II C 1.70 / BB836131。
     * 失效表现：日志里 `anchor(0x.../0x...)` 或 `host(ptr=0x...,readFail)`，
     * 探测继续，原屏 OSD 静默不出现（无崩溃）。
     */
    const val ARGUS_HOST_ANCHOR = 0xC18AEDB8L

    /** struct state 读取长度（0x90 B，覆盖到 0x7C 的 fail_state）。 */
    const val ARGUS_HOST_STATE_BYTES = 0x90

    /**
     * 已实测「确能读回数据」的相机地址窗口（闭区间）。**这不是内存布局图**，
     * 只是把 0xF032 真读通过、且值合理的地址范围圈起来，作为二次解引用的闸门：
     *
     * - `0xC0000000..0xC7FFFFFF`：固件线性映射区。遥测头 `0xC5EFFF00`、锚点 `0xC18AEDB8`、
     *   OSD 状态块 `0xC202BF40`（生成端 `Z62_OSD_STATE_BASE`）、RLE 缓冲地址（遥测头 u32[6]
     *   读出来的 `bufAddr`，实测落在 `0xC4xxxxxx`）都在这一段。
     * - `0xD8000000..0xDFFFFFFF`：OSD bank 区。生成端三个 bank 基址
     *   `0xDC4A7000 / 0xDC82B000 / 0xDCBAF000`，alpha 平面在 `bank + 0x155000`，都落在这段。
     *
     * 换固件时这两个窗口要跟着重新标定。窗口取宽一点是刻意的：宁可让一个真能读的地址通过
     * （最坏就是读失败、日志里出现 readFail），也不要误杀一个本可用的探测点。
     */
    private val READABLE_WINDOWS = arrayOf(
        0xC0000000L..0xC7FFFFFFL,
        0xD8000000L..0xDFFFFFFFL,
    )

    /**
     * 范围闸门：判断 `[addr, addr + size)` 是否整段落在已确认可读的窗口内。
     * 用于任何「从相机读出的指针再当地址读」的二次解引用，越界即放弃该路探测。
     */
    fun isReadableRange(addr: Long, size: Int): Boolean {
        if (size <= 0 || addr <= 0L) return false
        val end = addr + size.toLong() - 1L
        if (end < addr) return false // 加法溢出
        for (w in READABLE_WINDOWS) {
            if (addr >= w.first && end <= w.last) return true
        }
        return false
    }
}
