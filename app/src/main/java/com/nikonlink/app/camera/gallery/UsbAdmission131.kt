package com.nikonlink.app.camera.gallery

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/** One group of freshly admitted transfers. Existing tickets retain their own snapshot. */
internal class UsbAdmission131(private val body: UsbBody47, tasks: List<TransferTask>) {
    private val items=tasks.map { it.file to it.automatic }
    private val pins=tasks.map {
        check(it.admission131==null)
        CompletableDeferred<String?>().also { pin->it.admission131=pin }
    }
    private val consumed = AtomicBoolean()
    fun commit(journal: UsbPending131): Boolean {
        if (!consumed.compareAndSet(false, true)) return false
        try {
            val receipt = journal.beginBatch(body, items, newAdmission = true)
            check(receipt.size == pins.size)
            pins.forEachIndexed { i, pin -> pin.complete(receipt[i]) }
            return receipt.all { it != null }
        } finally {
            pins.forEach { it.complete(null) }
        }
    }
    fun release() {
        if (consumed.compareAndSet(false, true)) pins.forEach { it.complete(null) }
    }
}
