package com.nikonlink.app.camera.monitor

/**
 * 待机黑屏上「已等待多久」的文案格式化（纯函数，可单测，秒级刷新用它）。
 *
 * 规格给的样例是「等待相机 · 已等待 3 分 12 秒」，所以：
 * - 不足 1 分钟只报秒；
 * - 不足 1 小时报「分 秒」；
 * - 超过 1 小时补上小时，避免出现「95 分 12 秒」这种不直观的读法。
 */
internal object StandbyWaitClock {

    fun formatElapsed(totalSeconds: Long): String {
        val seconds = if (totalSeconds < 0) 0 else totalSeconds
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "$h 时 $m 分 $s 秒"
            m > 0 -> "$m 分 $s 秒"
            else -> "$s 秒"
        }
    }
}
