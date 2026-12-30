package com.nikonlink.app.ui.liveview

/** Stable action IDs remain independent of the order or visibility of rows. */
internal data class MonitorItem(
    val id: Int,
    val title: String,
    val summary: String? = null,
    val enabled: Boolean = true,
    val next: Boolean = false,
)

internal data class MonitorPanel(
    val title: String,
    val detail: String?,
    val items: List<MonitorItem>,
) {
    fun allows(id: Int) = items.any { it.id == id && it.enabled }
}

internal fun monitorShootingPanel(
    video: Boolean = false, chart: String = "左上", source: Boolean = true,
    connected: Boolean = true, busy: Boolean = false,
    activeId: Int? = null, usb: Boolean = connected,
): MonitorPanel {
    val idle = !busy && activeId == null
    val camera = connected && idle
    return MonitorPanel("拍摄选项", when {
        !idle -> "拍摄或录像任务尚未结束，暂时无法切换工作方式。"
        !connected -> "未连接相机。连接后可使用机身控制。"
        else -> null
    }, buildList {
        add(MonitorItem(0, if (video) "切换到照片" else "切换到视频", enabled = idle))
        add(MonitorItem(1, if (activeId == 1) "取消定时拍摄" else "定时拍摄",
            enabled = camera || activeId == 1, next = activeId != 1))
        add(MonitorItem(2, if (activeId == 2) "停止间隔拍摄" else "间隔拍摄",
            enabled = camera || activeId == 2, next = activeId != 2))
        add(MonitorItem(3, if (activeId == 3) "结束 B 门曝光" else "B 门长曝光",
            enabled = camera || activeId == 3, next = activeId != 3))
        add(MonitorItem(4, "画面模式", enabled = camera, next = true))
        add(MonitorItem(5, "重新读取机身参数", enabled = camera))
        add(MonitorItem(6, "交还机身控制", "停止监看并断开 USB 会话", usb && idle, next = true))
        add(MonitorItem(7, "直方图位置", "$chart · 可拖动", next = true))
        add(MonitorItem(8, "测光与白平衡", "机身能力", next = true))
        add(MonitorItem(9, "内录与监看规格", next = true))
        add(MonitorItem(10, "画面适应、旋转和亮部警示", next = true))
        add(MonitorItem(11, "对焦微调", enabled = camera, next = true))
        add(MonitorItem(12, "联机方式", "手机监看或 USB 仅收片", idle, next = true))
        if (source) add(MonitorItem(13, "视频来源", "本地文件", idle, next = true))
    })
}

internal const val IMPORT_LOOK62 = -1
internal const val VIDEO_SOURCE62 = -2

/** The same index as MonitorLooks47.available. Keep duplicate names addressable by index. */
internal fun monitorLookPanel62(encoded: Boolean, names: List<String>): MonitorPanel =
    MonitorPanel(if (encoded) "SDR 视频 · 监看 LUT" else "JPEG 取景 · 监看滤镜",
        "滤镜仅作用于监看画面，不含 AI 调色，不写入照片。RAW 以显影结果为准。", buildList {
            add(MonitorItem(0, "未套滤镜", "关闭监看滤镜"))
            names.forEachIndexed { index, label ->
                add(MonitorItem(index + 1, label.substringBefore('\n'), label.substringAfter('\n', "").ifBlank { null }))
            }
            if (encoded) add(MonitorItem(names.size + 1, "暖调示例", "内置监看 LUT"))
            add(MonitorItem(IMPORT_LOOK62, "去自动出片导入", next = true))
        })

internal fun monitorVideoPanel62(options: List<String>, filePicker: Boolean) =
    MonitorPanel("视频显示", null, buildList {
        options.forEachIndexed { index, label -> add(MonitorItem(index, label)) }
        if (filePicker) add(MonitorItem(VIDEO_SOURCE62, "视频来源", "本地文件", next = true))
    })
