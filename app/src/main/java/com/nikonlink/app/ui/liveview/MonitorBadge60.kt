package com.nikonlink.app.ui.liveview

internal enum class MonitorBadge60(val title: String) {
    DETACHED("等待相机"), CHECKING("检查连接"), PERMISSION("等待授权"),
    RECOVERING("恢复中"), RETRY("取景中断"), USB("等待 USB"),
    START("启动中"), ERROR("监看异常"), IDLE("未监看"), LIVE("监看中");

    val danger get() = this == ERROR || this == RETRY
    val openConnection get() = this == DETACHED || this == CHECKING

    fun showRate(text: String) = this == LIVE && text.isNotBlank() && !text.startsWith("0/")

    companion object {
        fun from(label: String, recovery: String?, running: Boolean, starting: Boolean, error: Boolean) = when {
            recovery == "重试取景会话" -> RETRY
            recovery == "正在重建取景会话" || recovery == "正在连接相机" -> RECOVERING
            recovery == "授权并恢复监看" || recovery == "等待系统授权" -> PERMISSION
            recovery != null -> USB
            starting -> START
            running -> LIVE
            label == "连接设备" -> DETACHED
            label == "检查连接" || label == "连接中" || label == "连接状态" -> CHECKING
            error -> ERROR
            else -> IDLE
        }
    }
}

internal fun deliveryLabel60(enabled: Boolean?) = when (enabled) {
    null -> "自动出片"
    true -> "自动出片 · 开"
    false -> "自动出片 · 关"
}
