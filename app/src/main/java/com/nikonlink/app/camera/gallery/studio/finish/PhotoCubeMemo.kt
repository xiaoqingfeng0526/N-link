package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut

/** One GL session, one immutable LUT. Only the post-Aes, already quantized code
 * is a valid key: the preceding Aes transformation depends on image coordinates. */
internal class PhotoCubeMemo(private val cube: CubeLut) {
    companion object {
        private const val SIZE = 1 shl 16
        const val RESERVED_BYTES = 8L * SIZE + 1024L // two IntArrays plus object headers
    }

    private val keys = IntArray(SIZE) // zero cannot be an opaque ARGB word
    private val results = IntArray(SIZE)
    var hits = 0L
        private set
    var misses = 0L
        private set

    fun packedExact(argb: Int): Int {
        if (argb ushr 24 != 255) return cube.packedExact(argb)
        val slot = (argb * -1640531527) ushr 16
        if (keys[slot] == argb) {
            hits++
            return results[slot]
        }
        misses++
        val result = cube.packedExact(argb)
        keys[slot] = argb
        results[slot] = result
        return result
    }
}
