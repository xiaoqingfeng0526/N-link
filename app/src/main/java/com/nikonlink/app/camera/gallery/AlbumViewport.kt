package com.nikonlink.app.camera.gallery

/** Handles are only a hint until GetObjectInfo returns dates. */
internal fun newestObjectPages(cards: List<List<Int>>, pageSize: Int): List<List<Int>> {
    // Interleave both card tips so a high slot prefix cannot crowd out a newer capture.
    val sorted = cards.map { it.distinct().sortedDescending() }
    val order = LinkedHashSet<Int>()
    for (index in 0 until (sorted.maxOfOrNull { it.size } ?: 0)) {
        for (card in sorted) card.getOrNull(index)?.let(order::add)
    }
    return order.chunked(pageSize)
}

internal fun gridColumns(current: Int, zoom: Float): Int = when {
    zoom > 1.15f -> (current - 1).coerceAtLeast(1)
    zoom < 1f / 1.15f -> (current + 1).coerceAtMost(6)
    else -> current
}

internal fun remainingTiles(expected: Int, loaded: Int, loading: Boolean): Int = when {
    !loading -> 0
    expected <= 0 && loaded == 0 -> 18
    else -> (expected - loaded).coerceAtLeast(0)
}
