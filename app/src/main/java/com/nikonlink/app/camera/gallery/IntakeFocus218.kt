package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishBatch47
import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only tiny associations from a completed journal commit. Never retain a recipe, bitmap or part. */
internal data class Delivery218(
    val row: Long, val visit: ManualEpoch186, val file: CameraFile,
    val source: String, val tickets: Set<String>,
) {
    fun allows219(row: com.nikonlink.app.shared.data.QueueRow47?): Boolean =
        row != null && row.automatic && row.source == source && row.ticket in tickets &&
            row.state in setOf("queued", "running", "blocked_base", "done")

    fun active(batch: FinishBatch47): FinishItem47? {
        val own = batch.items.filter { it.source == source && it.automatic && it.ticket in tickets }
        return own.firstOrNull { it.state == "running" } ?: own.firstOrNull { it.state == "queued" }
            ?: own.firstOrNull { it.state.startsWith("blocked_") || it.state == "waiting_pair" }
    }

    // Older cards with an ambiguous/weak record are still available in the local gallery.
    fun matches(other: CameraFile): Boolean = file.sameCard219(other)
}

// A weak metadata match is suitable for showing that a handle is busy, not for
// changing queue order or linking a different card object to the editor.
internal fun CameraFile.sameCard219(other: CameraFile): Boolean {
    val file = this
    return file === other || (file.handle == other.handle && file.storageId == other.storageId &&
        file.storageId != 0 && file.storageId != -1 && file.format == other.format && file.formatCode == other.formatCode &&
        file.fileName == other.fileName && file.size == other.size && file.size > 0 &&
        file.captureTimeMillis != null && file.captureTimeMillis == other.captureTimeMillis &&
        !file.captureProof158.isNullOrBlank() && !other.captureProof158.isNullOrBlank() &&
        !conflictingCapture159(file, other))
}

/** Written under TransferManager.queueMutex. Preference expires on a wire/card change.
 * No preemption, no resuming a paused queue, no altering physical queue order or USB commands. */
internal class IntakeFocus218 {
    private var preferred: Pair<Long, ManualEpoch186>? = null
    // Only the selected downloader may carry its place across an explicit pause.
    // No source, recipe, UI callback or previous session is held here.
    private var active233: Pair<Long, ManualEpoch186>? = null
    private val links = MutableStateFlow<List<Delivery218>>(emptyList())
    val deliveries = links.asStateFlow()

    fun select(shown: TransferTask, rows: List<TransferTask>, visit: ManualEpoch186?): Boolean {
        if (visit == null || visit.wire.channel != IntakeChannel.USB || !shown.current212(visit) ||
            !shown.waiting212() || shown.automatic?.usbSession45 == null) return false
        val row = rows.singleOrNull { it.sameRow191(shown) } ?: return false
        if (row.file != shown.file || !row.waiting212() || !row.snapshot216().current212(visit)) return false
        val key = row.rowKey212() to visit
        preferred = key.takeIf { row.status == TransferTaskStatus.PENDING }
        active233 = key.takeIf { row.status == TransferTaskStatus.DOWNLOADING }
        return true
    }

    fun requested() = preferred != null

    @Volatile var stopId219 = 0L
        private set

    // Invalidate outstanding UI actions on every pause. The scheduler alone
    // keeps an exact, one-use preference; take() rechecks the current visit.
    fun pause233(current: TransferTask?) {
        if (preferred == null) preferred = active233?.takeIf {
            current != null && current.rowKey212() == it.first && current.waiting212()
        }
        active233 = null
        stopId219++
    }

    fun stop219() {
        active233 = null
        preferred = null
        stopId219++
    }

    // A deliberate retry starts a new UI attempt. It retains the original
    // admission, authenticated receipt and spool. Never mutate old projections.
    fun retry219(row: TransferTask) {
        if (row.automatic?.usbSession45 == null) return
        val stale = row.rowKey212()
        if (active233?.first == stale) active233 = null
        if (preferred?.first == stale) preferred = null
        links.value = links.value.filterNot { it.row == stale }
        row.renew219()
    }

    fun take(rows: List<TransferTask>, visit: ManualEpoch186?): TransferTask? {
        val (key, then) = preferred ?: return null
        val row = if (then != visit) null else rows.singleOrNull {
            it.rowKey212() == key && it.status == TransferTaskStatus.PENDING && it.snapshot216().current212(then)
        }
        if (row?.admission131?.isCompleted == false) return null
        active233 = preferred.takeIf { row != null }
        preferred = null
        return row
    }

    fun link(task: TransferTask, source: String, visit: ManualEpoch186?, batch: FinishBatch47) {
        if (visit == null || visit.wire.channel != IntakeChannel.USB || !task.snapshot216().current212(visit) ||
            task.automatic?.usbSession45 == null || task.automatic?.studioQueue != true) return
        val tickets = batch.items.filter { it.automatic && it.source == source &&
            (it.state == "queued" || it.state == "running" || it.state.startsWith("blocked_") || it.state == "waiting_pair")
        }.mapTo(hashSetOf()) { it.ticket }
        val next = Delivery218(task.rowKey212(), visit, task.file, source, tickets)
        if (next.active(batch) == null) return
        val live = links.value.filter { it.visit == visit && it.row != next.row && it.active(batch) != null }
        links.value = (live + next).takeLast(256)
    }
}
