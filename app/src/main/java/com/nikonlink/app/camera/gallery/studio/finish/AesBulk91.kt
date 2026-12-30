package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.IntBuffer

/** Ticket-local staging for the existing synchronous sparse JNI call. */
internal class AesBulk91(capacity: Int) {
    init { require(capacity in 1..8192) }
    val positions = IntArray(capacity)
    private val output = IntArray(capacity)

    fun upload(view: IntBuffer, size: Int) {
        require(size in 1..positions.size)
        view.clear()
        try {
            view.put(positions, 0, size)
        } finally {
            view.clear()
        }
    }

    @PublishedApi internal fun results(view: IntBuffer, size: Int): IntArray {
        view.clear()
        try {
            view.get(output, 0, size)
        } finally {
            view.clear()
        }
        return output
    }

    inline fun scatter(view: IntBuffer, size: Int, rc: Int, fallback: (Int) -> Int,
                       write: (Int, Int) -> Unit) {
        require(size in 1..positions.size)
        // Partial native returns invalidate the entire dispatch, including its first words.
        if (rc == size) {
            val computed = results(view, size)
            for (i in 0 until size) write(positions[i], computed[i])
        } else {
            for (i in 0 until size) write(positions[i], fallback(positions[i]))
        }
    }

    companion object {
        const val RESERVED_BYTES = 65L * 1024L // 2 x 8192 ints plus headers
    }
}
