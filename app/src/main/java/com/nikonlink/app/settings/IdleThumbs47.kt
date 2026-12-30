package com.nikonlink.app.settings

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

/** Match only ThumbnailCache.diskFile. No recursion or directory deletion. */
internal object IdleThumbs47 {
    private const val QUIET = 24L * 60 * 60 * 1000
    private val leaf = Regex("oriented_(-?[0-9]{1,10})[.]jpg")
    data class Result(val remaining: Long, val removed: Long)
    private data class Stamp(val bytes: Long, val modified: Long, val accessed: Long, val key: String?)

    private fun stamp(f: File, now: Long): Stamp? {
        val name = leaf.matchEntire(f.name)?.groupValues?.get(1) ?: return null
        if (name.toIntOrNull()?.toString() != name) return null
        val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        val modified = a.lastModifiedTime().toMillis()
        val accessed = a.lastAccessTime().toMillis()
        if (!a.isRegularFile || modified <= 0 || maxOf(accessed, modified) > now - QUIET) return null
        return Stamp(a.size(), modified, accessed, a.fileKey()?.toString())
    }

    private fun idle(cache: File, now: Long): Map<File, Stamp> {
        val dir = File(cache, "thumbnails_v2")
        if (!Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS) ||
            !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) return emptyMap()
        val open = File("/proc/self/fd").listFiles()?.mapNotNull { fd ->
            runCatching { Files.readSymbolicLink(fd.toPath()).toFile().name }.getOrNull()
        }?.toSet().orEmpty()
        val result = linkedMapOf<File, Stamp>()
        for (f in checkNotNull(dir.listFiles())) {
            if (f.name in open) continue
            runCatching { stamp(f, now) }.getOrNull()?.let { result[f] = it }
        }
        return result
    }

    @Synchronized fun inspect(cache: File, clear: Boolean, now: Long = System.currentTimeMillis(),
                              checkpoint: () -> Unit = {}): Result {
        val snapshot = idle(cache, now)
        var removed = 0L
        if (clear) for ((file, before) in snapshot) {
            checkpoint()
            val ok = runCatching {
                Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS) &&
                    Files.isDirectory(file.parentFile!!.toPath(), NOFOLLOW_LINKS) &&
                    stamp(file, now) == before && file.delete()
            }.getOrDefault(false)
            if (ok) removed += before.bytes
        }
        val after = if (clear) idle(cache, now) else snapshot
        return Result(after.values.sumOf { it.bytes }, removed)
    }
}
