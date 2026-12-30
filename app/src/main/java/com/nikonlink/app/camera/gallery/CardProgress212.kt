package com.nikonlink.app.camera.gallery

import java.util.concurrent.atomic.AtomicLong

// The UI key and visit belong to a queue *row*, copied unchanged into snapshots.
// Neither is a file receipt, a permission or a resumable download.
internal class CardRow212(val visit: ManualEpoch186?) {
    val key: Long = next.incrementAndGet()
    private companion object { val next = AtomicLong() }
}

internal data class Download212(
    val text: String, val percent: Int?, val spinning: Boolean, val stage: String? = null,
)

internal fun TransferTask.current212(scope: ManualEpoch186?): Boolean {
    if (scope == null || visit212() != scope) return false
    val plan = automatic ?: return true
    if (plan.captureEpoch != null && plan.captureEpoch != scope.camera) return false
    val usb = plan.usbSession45 ?: return true
    return scope.wire == IntakeWire(IntakeChannel.USB, usb)
}

internal fun TransferTask.waiting212(): Boolean =
    status == TransferTaskStatus.PENDING || status == TransferTaskStatus.DOWNLOADING

// A queued task is never a percentage, even while a previous attempt's signal is
// still in the collector. Staged bytes belong to a different photo, not this one.
internal fun TransferTask.download212(signal: TransferState): Download212? {
    if (!waiting212()) return null
    if (signal == TransferState.Paused) return Download212("已暂停", null, false)
    if (status == TransferTaskStatus.PENDING) return Download212("正在排队", null, true)
    // A saved URI can precede the COMPLETED queue snapshot. A final signal,
    // stale byte tick or the next file must not return this row to downloading.
    if (!outputPath.isNullOrBlank()) return Download212("正在保存", null, true)
    if (signal !is TransferState.Downloading || signal.file !== file)
        return Download212("正在下载", null, true)
    if (signal.processing) return Download212("正在保存", null, true)
    val whole = signal.total
    val done = signal.received
    val percent = if (whole > 0L && whole != 0xffffffffL && done in 0..whole) {
        if (done == whole) 100 else (100.0 * done / whole).toInt().coerceIn(0, 99)
    } else null
    return Download212("正在下载", percent, percent == null)
}

// A card can reuse a handle. Never use a basename, order, or paired JPEG's
// progress for the visible NEF. A weak list row needs one unique match.
internal class CardProgress212(rows: List<TransferTask>, visit: ManualEpoch186?) {
    private val byHandle = rows.filter { it.current212(visit) &&
        (it.waiting212() || it.status == TransferTaskStatus.COMPLETED && !it.outputPath.isNullOrBlank()) }
        .groupBy { it.file.handle }

    fun find(file: CameraFile): TransferTask? {
        val group = byHandle[file.handle] ?: return null
        return group.singleOrNull { row ->
            val candidate = row.file
            candidate === file || (file.storageId != 0 && file.storageId != -1 && file.fileName.isNotBlank() &&
                candidate.storageId == file.storageId && candidate.format == file.format &&
                candidate.formatCode == file.formatCode && candidate.fileName == file.fileName &&
                candidate.size == file.size && candidate.captureTimeMillis == file.captureTimeMillis &&
                !conflictingCapture159(candidate, file))
        }
    }
}
