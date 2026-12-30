package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri

/** MediaStore Images, Downloads and Files are different views over the same volume. */
internal fun sourceUri(value: String): String {
    val uri = Uri.parse(value)
    if (uri.authority != "media" || uri.lastPathSegment?.toLongOrNull() == null) return value
    val volume = uri.pathSegments.firstOrNull() ?: return value
    val canonical = if (volume == "external_primary") "external" else volume
    return "content://media/$canonical/file/${uri.lastPathSegment}"
}

internal data class StudioPhoto(val uri: Uri, val name: String = "", val source: String = sourceUri(uri.toString()))

internal data class FilmSession(
    val film: List<String> = emptyList(), val current: String? = null,
    val follow: Boolean = false, val paused: Boolean = false, val unseen: Int = 0,
) {
    fun seed(sources: Iterable<String>) = copy(film = (film + sources).distinct())
    fun manual(next: String? = current) = copy(current = next, paused = follow)
    fun toggle() = when {
        paused -> copy(current = if (unseen > 0) film.firstOrNull() else current, paused = false, unseen = 0)
        else -> copy(follow = !follow, paused = false, unseen = 0)
    }
    fun arrived(source: String): FilmSession {
        if (source in film) return this
        return copy(film = listOf(source) + film,
            current = if (follow && !paused) source else current,
            unseen = if (paused && follow) unseen + 1 else unseen)
    }
}
