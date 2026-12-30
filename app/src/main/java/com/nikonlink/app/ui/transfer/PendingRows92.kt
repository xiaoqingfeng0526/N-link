package com.nikonlink.app.ui.transfer

import com.nikonlink.app.camera.gallery.studio.finish.FinishBatch47
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

private val receipt92 = Regex("[0-9a-f]{64}")

/** Off-main. Only committed private originals in the app's capture journal.
 * Path ownership is separate from the ticket and byte-identity checks on opening. */
internal fun privateSource92(noBackupFilesDir: File, file: File): Boolean {
    if (!file.isAbsolute || (file.name != "origin.jpg" && file.name != "origin.nef")) return false
    val folder = file.parentFile ?: return false
    val root = File(noBackupFilesDir, "capture-source-v11")
    if (folder.parentFile != root || !receipt92.matches(folder.name)) return false
    val meta = File(folder, "source-v1")
    return try {
        Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            Files.isRegularFile(meta.toPath(), LinkOption.NOFOLLOW_LINKS) && meta.length() > 0 &&
            Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() > 0
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

internal data class PendingPhoto92(val source: String, val ticket: String, val name: String)

/** Progress labels and percentages must not trigger a rescan of the album or restart a decode. */
internal fun FinishBatch47.pendingPhotos92(): List<PendingPhoto92> = items.asSequence()
    .filter { it.state == "running" || it.state == "queued" ||
        it.state == "waiting_pair" || it.state.startsWith("blocked_") }
    .filter { it.source.startsWith("file:///") || it.source.startsWith("content://") }
    .distinctBy { it.source }
    .map { PendingPhoto92(it.source, it.ticket, it.name) }
    .toList()

internal fun unlisted92(pending: List<PendingPhoto92>, represented: Set<String>): List<PendingPhoto92> =
    pending.filterNot { it.source in represented }

internal data class PendingLayout92(
    val sources: Map<Int, String> = emptyMap(),
    val extras: List<PendingPhoto92> = emptyList(),
)

/** Match only MediaStore IDs already in the local grid. Never use a name or a camera handle. */
internal fun pendingLayout92(
    rows: List<PendingPhoto92>,
    localHandles: Set<Int>,
    aliases: Map<String, String>,
    canonical: (String) -> String,
): PendingLayout92 {
    if (rows.isEmpty()) return PendingLayout92()
    val live = rows.mapTo(hashSetOf()) { it.source }
    val sources = mutableMapOf<Int, String>()
    fun associate(key: String, source: String) {
        val id = key.removePrefix("content://media/external/file/").toIntOrNull() ?: return
        if (id > 0 && -id in localHandles && key == "content://media/external/file/$id")
            sources[-id] = source
    }
    for ((key, source) in aliases) if (source in live) associate(key, source)
    for (row in rows) if (row.source.startsWith("content://")) associate(canonical(row.source), row.source)
    return PendingLayout92(sources, unlisted92(rows, sources.values.toSet()))
}
