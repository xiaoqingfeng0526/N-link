package com.nikonlink.app.camera.gallery

/** One shared USB bulk pair. Release the command mutex between short PTP transactions. */
internal class PreviewTransfer {
    private var limit = 256 * 1024
    fun size(normal: Int, preview: Boolean, pressured: Boolean = false) = when {
        !preview -> normal
        pressured -> minOf(normal, limit, 128 * 1024)
        else -> minOf(normal, limit)
    }

    // Feed only time under the PTP command lock. Voluntary frame reservations and queue
    // wait must not force a fast link down to 64 KiB and cause more protocol round trips.
    fun observe(bytes: Int, millis: Long) {
        if (bytes < limit) {
            if (millis > 16 && bytes >= 128 * 1024) limit = bytes / 2
            return
        }
        limit = when {
            millis > 16 -> maxOf(64 * 1024, limit / 2)
            millis < 6 -> minOf(512 * 1024, limit * 2)
            else -> limit
        }
    }
}
