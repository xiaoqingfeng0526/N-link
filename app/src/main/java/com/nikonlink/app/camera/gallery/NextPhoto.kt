package com.nikonlink.app.camera.gallery

import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield

/** Only whole, acknowledged USB chunks may be reused by the next queued photo.
 * A speculative read never publishes to MediaStore or records a completion. */
internal object NextPhoto {
    const val MIB = 1024 * 1024
    // At most two private files, never an unbounded in-memory RAW queue.
    fun depth(preview: Boolean, latencyMs: Long, hot: Boolean, spareBytes: Long): Int = when {
        hot || spareBytes < 96L * MIB || preview && latencyMs > 40 -> 0
        preview || spareBytes < 224L * MIB -> 1
        else -> 2
    }

    suspend fun readPrefix(
        target: File, bytes: Long, quickNef: Boolean, saving: () -> Boolean,
        budget: () -> Int, resumeFrom: Long = 0L,
        read: suspend (Int, Int, OutputStream) -> Boolean,
    ): Long {
        val limit = minOf(bytes, if (quickNef) MIB.toLong() else 64L * MIB)
        require(resumeFrom in 0L..limit && (resumeFrom == 0L || target.length() == resumeFrom))
        var offset = resumeFrom.toInt()
        java.io.FileOutputStream(target, resumeFrom != 0L).use { stream ->
            while (offset < limit && saving()) {
                currentCoroutineContext().ensureActive()
                val count = minOf(limit.toInt() - offset, budget().coerceIn(1, 4 * MIB))
                val accepted = try {
                    read(offset, count, stream)
                } catch (e: Exception) {
                    stream.channel.truncate(offset.toLong())
                    throw e
                }
                if (!accepted || stream.channel.position() != (offset + count).toLong()) {
                    stream.channel.truncate(offset.toLong())
                    break
                }
                offset += count
                yield()
            }
        }
        return offset.toLong()
    }
}
