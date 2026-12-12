package com.nikonlink.app.camera.liveview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/** Main-thread collector. Copy a bounded snapshot before doing file or bitmap work on IO. */
internal class LvDiagnostics {
    data class Event(
        val timestamp: Long, val kind: String, val response: Int?, val frameBytes: Int,
        val width: Int, val height: Int, val fps: Int, val latencyMs: Long,
        val session: String, val usb: String, val usbBytesPerSecond: Long?,
    )

    data class Snapshot(
        val events: List<Event>, val phone: String, val camera: String, val firmware: String,
        val osd: String, val decoder: String,
    ) {
        fun text(): String = buildString {
            appendLine("N-Link · 监看异常")
            appendLine("手机 $phone")
            appendLine("相机 $camera · 固件 $firmware")
            appendLine("原厂 OSD $osd · 解码 $decoder")
            appendLine("USB 速率按最近一秒收到的取景数据估算，单位 B/s。未获得的字段记为 -。")
            appendLine("时间\t事件\tPTP\t帧字节\t解码尺寸\tFPS\t延迟ms\t会话\tUSB\tUSB速率")
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
            for (e in events) {
                val rc = e.response?.takeIf { it >= 0 }?.let { "0x" + it.toString(16).uppercase() } ?: "-"
                appendLine(listOf(formatter.format(Date(e.timestamp)), e.kind, rc, e.frameBytes,
                    "${e.width}×${e.height}", e.fps, e.latencyMs, e.session, e.usb,
                    e.usbBytesPerSecond ?: "-").joinToString("\t"))
            }
        }

        fun write(directory: File, frame: Bitmap?, overlay: Bitmap?): File {
            directory.mkdirs()
            val report = File.createTempFile("monitor-", ".txt", directory)
            try {
                report.bufferedWriter().use { writer ->
                    writer.write(text())
                    val jpeg = frame?.let { capture(it, overlay) }
                    if (jpeg == null) writer.appendLine("收到画面前发生异常，无可用截图")
                    else {
                        writer.appendLine("现场截图 · JPEG")
                        writer.appendLine("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg))
                    }
                }
                directory.listFiles()?.filter { it != report && it.name.startsWith("monitor-") && it.extension == "txt" }
                    ?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
                return report
            } catch (t: Throwable) {
                report.delete()
                throw t
            }
        }

        private fun capture(frame: Bitmap, overlay: Bitmap?): ByteArray {
            val factor = minOf(1f, 1600f / maxOf(frame.width, frame.height))
            val width = (frame.width * factor).toInt().coerceAtLeast(1)
            val height = (frame.height * factor).toInt().coerceAtLeast(1)
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val target = Rect(0, 0, width, height)
                val canvas = Canvas(result)
                canvas.drawBitmap(frame, null, target, null)
                if (overlay != null) canvas.drawBitmap(overlay, null, target, null)
                val bytes = ByteArrayOutputStream()
                check(result.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
                return bytes.toByteArray()
            } finally { result.recycle() }
        }
    }

    private val history = ArrayDeque<Event>(200)
    private var windowStart = -1L
    private var received = 0L
    private var speed: Long? = null
    var width = 0
    var height = 0
    var camera = ""
    var firmware = ""

    fun record(kind: String, session: String, usb: String, fps: Int, latency: Long,
               bytes: Int = 0, code: Int? = null, now: Long = System.currentTimeMillis()) {
        if (usb != "CONNECTED" || now < windowStart || now - windowStart > 3000L) {
            windowStart = -1L
            received = 0
            speed = null
        }
        if (usb == "CONNECTED" && bytes > 0) {
            if (windowStart < 0) windowStart = now
            if (now - windowStart >= 1000L) {
                speed = received * 1000 / (now - windowStart)
                received = 0
                windowStart = now
            }
            received += bytes
        }
        if (history.size >= 200) history.removeFirst()
        history.addLast(Event(now, kind.replace(RegexControls, " ").take(180), code, bytes,
            width, height, fps, latency, session, usb, speed))
    }

    fun snapshot(phone: String, osd: String, decoder: String) = Snapshot(
        history.toList(), phone, camera.ifBlank { "未知" }, firmware.ifBlank { "未知" }, osd, decoder,
    )

    companion object {
        private val RegexControls = Regex("[\\r\\n\\t]")
    }
}
