package com.nikonlink.app.ui.transfer

/** Resolve every pointer position from the immutable gesture anchor. Headers aren't handles. */
internal class AlbumDrag(
    private val handles: List<Int>,
    selected: Set<Int>,
    private val anchor: Int,
) {
    private val baseline = selected.toSet()
    private val select = handles[anchor] !in baseline
    private var last = -1

    fun move(end: Int): Set<Int>? {
        if (end !in handles.indices || last == end) return null
        last = end
        val updated = baseline.toMutableSet()
        for (index in minOf(anchor, end)..maxOf(anchor, end)) {
            if (select) updated.add(handles[index]) else updated.remove(handles[index])
        }
        return updated
    }

    companion object {
        fun edgeSpeed(y: Float, bottom: Float, zone: Float): Float {
            val edge = minOf(zone, bottom / 2f)
            if (edge <= 0f) return 0f
            return when {
                y < edge -> (y / edge - 1f).coerceAtLeast(-1f)
                y > bottom - edge -> (1f - (bottom - y) / edge).coerceAtMost(1f)
                else -> 0f
            }
        }
    }
}
