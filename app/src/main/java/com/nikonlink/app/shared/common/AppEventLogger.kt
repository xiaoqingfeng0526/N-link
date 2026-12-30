package com.nikonlink.app.shared.common

import android.content.Context
import com.nikonlink.app.shared.metrics.ConnEventTap
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 全链路事件日志（设置页可导出）。
 *
 * - 结构化打点：event(phase="download", "handle" to 1, "chunk" to 4MB, ...)，落盘为
 *   「时间 phase key=value key=value」行，便于问题排查与回归分析。
 * - 环形文件：logs/ 下最多 3 个文件 × 512KB，滚动覆盖，避免无限增长。
 * - 崩溃落盘：installCrashHandler() 后未捕获异常写 crash 段，导出的日志可直接定位。
 *
 * ## 同键去重
 *
 * 2026-10-11 一份真机导出里 3132 行有 3011 行（96.1%）是同一句
 * `data_fail op=0x1008 code=访问被拒绝…`，把连接、会话、设置变更全部冲出 3×512KB
 * 环形缓冲 —— 结果我们失去了回答「相机为什么拒绝」的唯一现场。
 *
 * 判定逻辑在 [LogBurstWindow]（纯逻辑，有 JVM 单测）；这里只负责"哪些事件不参与合并"
 * 与落盘。规则很窄：**不重复的事件一行都不会掉**。
 */
@Singleton
class AppEventLogger @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "EventLogger"
        private const val MAX_FILES = 3
        private const val MAX_FILE_BYTES = 512 * 1024L

        /**
         * 永不合并的事件 —— 它们是排障骨架，合并等于丢判据。
         * `conn_*` / `metric_conn` 每一轮都是独立样本；`setting` 是变更审计；
         * `link_state` / `link_error` 是一次一事的现场快照。
         */
        private val NEVER_MERGE = setOf(
            "conn_attempt", "conn_stage", "conn_result", "conn_fail", "metric_conn",
            "usb_session", "usb_open", "link_state", "link_error", "setting",
            "device_model", "device_caps", "model_raw", "ap_panel", "lv_stop", "meta_breaker",
            // AP 连接全程打点：每一轮握手/重试都是独立样本，合并等于丢现场
            "ap_kit", "usb_lv_window", "usb_photo_gap", "usb_next_photo", "photo_publish", "usb_batch_rate",
            "usb_timing", "usb_capture_scan", "usb_publish_stage", "usb_af_window", "usb_return"
        )
        // ADB field diagnostics for non-debuggable Preview builds. Keep normal release
        // quiet and never forward an arbitrary event body or user-controlled strings.
        private val USB_PHASES = setOf(
            "usb_timing", "usb_lv_window", "usb_detach", "usb_monitor_lost", "usb_session",
            "usb_capture_scan", "usb_publish_stage", "usb_photo_gap", "usb_next_photo",
            "usb_batch_rate", "photo_publish", "usb_return", "usb_iso", "usb_gallery",
        )
        private val USB_STAGES = setOf(
            "enum_granted", "enum_no_grant", "grant_ready", "grant_result_yes", "grant_result_no",
            "explicit_request", "grant_still_absent", "open_ptp", "ptp_ready", "connected",
            "start_lv", "first_frame", "first_decoded", "stable_33", "stable_50", "stable_66",
            "recipe", "media", "prepare", "handles_ready", "batch_ready", "first_rows",
        )
        private val USB_FIELDS = setOf(
            "enum_id", "session", "attempt", "pending", "ms", "delta_ms", "handles", "found", "fallback",
            "ok", "bytes", "slot", "batch_bps", "preview", "usb", "saved", "idle", "frames", "fps_x10",
            "min_fps", "gap_avg_ms", "freeze_ms", "body_busy", "tx_err", "capture_rounds", "blackouts",
            "duplicates", "gap_p95_ms", "af_requests", "af_intervals", "af_p95_ms", "af_freeze_ms",
            "requests", "wait_ms", "wait_max_ms", "chunks", "chunk_wait_ms", "chunk_hold_ms", "chunk_max_ms",
            "other_max_ms", "catalog_requests", "catalog_ms", "yield_ms", "wait_p95_ms", "frame_hold_p95_ms",
            "chunk_wait_p95_ms", "chunk_hold_p95_ms", "frame_first_p95_ms", "chunk_first_p95_ms",
            "frame_hold_ms", "frame_bytes", "chunk_bytes", "bulk_reads", "sink_us", "decoded", "drawn",
            "draw_p95_ms", "draw_freeze_ms", "iso_auto", "iso_set", "iso_candidate", "iso_prop",
        )

        internal fun previewUsbLine(phase: String, pairs: Array<out Pair<String, Any?>>): String? {
            if (phase !in USB_PHASES || phase == "photo_publish" && pairs.none { it.first == "usb" && it.second == true })
                return null
            return buildString {
                append(phase)
                for ((name, value) in pairs) {
                    val metric = name in USB_FIELDS && (value is Long || value is Int || value is Boolean)
                    if (metric || name == "stage" && value is String && value in USB_STAGES)
                        append(' ').append(name).append('=').append(value)
                }
            }
        }
    }

    internal val usbDiagnostics = UsbDiagnostics()
    private val logDir = File(context.filesDir, "logs").apply { mkdirs() }
    private val writerLock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val burst = LogBurstWindow()

    data class MonitorEvent(val kind: String, val code: Int?, val timestamp: Long)
    private val monitor = MutableSharedFlow<MonitorEvent>(
        extraBufferCapacity = 200, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val monitorEvents = monitor.asSharedFlow()

    private fun activeFile(): File {
        return logDir.listFiles { f -> f.name.startsWith("log_") && f.extension == "log" }
            ?.maxByOrNull { it.lastModified() }
            ?: File(logDir, "log_0.log")
    }

    /** 链路打点：phase 为链路节点（connect/init/event/opensession/capture/lv/list/thumb/download/save） */
    fun event(phase: String, vararg pairs: Pair<String, Any?>) {
        // Only forward monitor status and return codes. Never include serials, file paths or network identifiers.
        when (phase) {
            "lv_fail", "lv_stop", "lv_start", "lv_probe", "lv_start_retry", "lv_restart",
            "lv_blackout", "lv_stop_fail", "usb_session", "data_fail" -> {
                val code = (pairs.firstOrNull { it.first == "code" }?.second as? Number)?.toInt()
                val detail = pairs.firstOrNull { it.first == "reason" || it.first == "kind" }?.second
                    ?.toString()?.takeIf { it.matches(Regex("[a-zA-Z_]{1,48}")) }
                monitor.tryEmit(MonitorEvent(if (detail == null) phase else "$phase/$detail", code,
                    System.currentTimeMillis()))
            }
        }
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val body = buildString {
            pairs.forEach { (k, v) ->
                append(' ').append(k).append('=').append(v)
            }
        }
        val line = "$ts $phase$body"
        // BK-05：连接域 5 类事件旁路给指标层。未安装 sink 时只有一次 Set 查询，
        // 不落盘、不改连接行为；放在写盘之前，保证写盘失败也不丢统计。
        ConnEventTap.publish(phase, pairs)
        Timber.tag(TAG).i(line)
        val usbLine = usbDiagnostics.metric(phase, pairs)
        if (usbLine != null && com.nikonlink.app.BuildConfig.BUILD_TYPE == "preview" && usbDiagnostics.detailActive())
            android.util.Log.i("NLinkUsbPerf", usbLine)
        synchronized(writerLock) {
            if (phase in NEVER_MERGE) {
                writeLocked(line)
                return
            }
            burst.accept(phase, body, ts, line, System.currentTimeMillis())
                .forEach { writeLocked(it) }
        }
    }

    private fun writeLocked(line: String) {
        runCatching {
            var file = activeFile()
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                rotate()
                file = activeFile()
            }
            FileWriter(file, true).use { it.appendLine(line) }
        }.onFailure { Timber.tag(TAG).w("log write failed: ${it.message}") }
    }

    private fun rotate() {
        val files = logDir.listFiles { f -> f.name.startsWith("log_") } ?: return
        for (f in files.sortedByDescending { it.name }) {
            val num = f.nameWithoutExtension.substringAfter("log_").toIntOrNull() ?: return
            if (num >= MAX_FILES - 1) {
                f.delete()
            } else {
                f.renameTo(File(logDir, "log_${num + 1}.log"))
            }
        }
    }

    fun logFileList(): List<File> {
        return logDir.listFiles { f -> f.name.startsWith("log_") && f.extension == "log" }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    /** 打包当日全部日志为单文件路径（供导出），失败返回 null */
    fun packLogsForExport(): File? {
        return try {
            val out = File(logDir, "n-link_logs_export.txt")
            synchronized(writerLock) {
                // 风暴刚停就导出的话，未冲刷的计数会整段消失 —— 先落盘再打包
                burst.flush().forEach { writeLocked(it) }
                out.outputStream().use { stream ->
                    logFileList().sortedBy { it.name }.forEach { f ->
                        stream.write("\n===== ${f.name} =====\n".toByteArray())
                        f.inputStream().use { it.copyTo(stream) }
                    }
                }
            }
            if (out.length() > 0) out else null
        } catch (e: Exception) {
            Timber.tag(TAG).w("pack logs failed: ${e.message}")
            null
        }
    }

    /** 安装全局崩溃处理器：崩溃栈落盘到日志目录，保留系统默认行为 */
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                synchronized(writerLock) {
                    FileWriter(File(logDir, "crash.log"), true).use { it.appendLine(sw.toString()) }
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
        Timber.tag(TAG).i("Crash handler installed")
    }
}
