package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.util.AtomicFile
import com.nikonlink.app.camera.gallery.rawHash47
import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.shared.data.StudioDao
import java.io.File
import kotlinx.coroutines.CancellationException

/** Only a pointer to an existing Room row plus identity digests. Never write
 * photo bytes, a recipe, a raster, a thumbnail or a copy of a deleted edit. */
internal class RawEditReturn83(
    private val context: Context, private val source: String, private val rawSha: String, private val capture: String,
    jpegEdit: PhotoEdit?
) {
    private val binding = boundFile(context, source, rawSha)
    private val intent130 = intentFile130(context, capture)
    private val marker = markerFile(context, capture).let { if(read(it) != null) it else intent130 }
    private val jpeg = jpegEdit?.let { rawHash47(it.source+"|"+it.revision+"|"+it.recipe) } ?: "-"
    private val pending = read(marker)
    private val pointer = pending?.split('|')?.takeIf {
        (it.size == 4 || (it.size == 6 && it[4] == "intent130" && it[5] == rawSha)) &&
            it[0] == capture && it[1] == jpeg && it[2].matches(media) && it[2] != source
    }

    val hasMarker: Boolean get() = pending != null
    val expected: Boolean get() = pointer != null

    /** Called from the edit lane after a successful verified association. */
    fun attached() = safe {
        val old = read(binding)
        // Two different captures sharing a physical target cannot nominate one another.
        val token = when {
            old == null -> "$capture|$jpeg"
            old.substringBefore('|') == capture -> old
            else -> "ambiguous"
        }
        if (old != token) write(binding, token)
        if (pending != null && read(marker) == pending) {
            if (marker !== intent130 && read(intent130)?.substringBefore("|intent130|") == pending) intent130.delete()
            marker.delete()
        }
    }

    /** Recheck the old row again in the same transaction as the destination write.
     * Ratings already assigned to the new URI always win. No exported job follows. */
    fun restore(dao: StudioDao): PhotoEdit? {
        val proof = pointer ?: return null
        if (proof.size == 6) {
            // An interrupted delete could have failed before the provider ran.
            // Require the same pending token and attachment, and an absent old row.
            if (read(marker) != pending ||
                read(boundFile(context, proof[2], rawSha)) != "$capture|$jpeg" ||
                !oldRowGone130(context, proof[2])) return null
        }
        val old = dao.get(proof[2]) ?: return null
        if (stamp(old) != proof[3] || old.revision <= 0L || !RawRecipe47.shouldFlush(old.value())) return null
        val dest = dao.get(source)
        if (dest != null && (dest.revision != 0L || dest.exported != 0L)) return null
        val rebound = EditorBatch154.restored(old, rawSha, source) ?: return null
        return PhotoEdit(source, rebound, stars=dest?.stars ?: old.stars, favorite=dest?.favorite ?: old.favorite)
    }

    /** Expose the old URI only after the full receipt and edit stamp have been rechecked. */
    fun restoredSource205(dao: StudioDao, expected: PhotoEdit): String? =
        if (restore(dao) == expected) pointer?.get(2) else null

    internal class Pending130(
        private val marker: AtomicFile, private val committed: AtomicFile, private val text: String,
        private val binding: AtomicFile, private val evidence: String
    ) {
        fun current() = read(marker) == text && read(binding) == evidence && checked130(committed) == null
        fun refused() = safe { if (read(marker) == text) marker.delete() }
        fun confirmed() = safe {
            if (current()) {
                write(committed, text.substringBefore("|intent130|"))
                marker.delete()
                binding.delete()
            }
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun oldRowGone130(context: Context, source: String): Boolean {
            val uri = android.net.Uri.parse(source)
            val columns = arrayOf("_id")
            val cursor = if (android.os.Build.VERSION.SDK_INT >= 30) {
                val options = android.os.Bundle().apply {
                    putInt(android.provider.MediaStore.QUERY_ARG_MATCH_PENDING, android.provider.MediaStore.MATCH_INCLUDE)
                    putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, android.provider.MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(uri, columns, options, null)
            } else {
                context.contentResolver.query(android.provider.MediaStore.setIncludePending(uri), columns, null, null, null)
            }
            return cursor?.use { it.count == 0 } == true
        }

        fun selection130(context: Context, source: String, rawSha: String, edit: PhotoEdit?): String {
            return seal130(checked130(boundFile(context, source, rawSha)), edit)
        }

        private fun seal130(record: String?, edit: PhotoEdit?) =
            rawHash47((record ?: "-") + "|" + (edit?.let(::stamp) ?: "-"))

        private fun intentFile130(context: Context, capture: String) = index(context, "intent130-$capture")

        private fun checked130(index: AtomicFile): String? {
            if (java.nio.file.Files.notExists(index.baseFile.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null
            return checkNotNull(read(index)) { "RAW 调整索引不可读，未删除" }
        }

        /** Persist a pointer before deleting the only local copy. No image or recipe bytes. */
        fun prepare130(context: Context, source: String, rawSha: String, edit: PhotoEdit?,
                       selection: String): Pending130? {
            val binding = boundFile(context, source, rawSha)
            val evidence = checked130(binding)
            check(seal130(evidence, edit) == selection)
            // A standalone RAW has no paired edit identity.
            if (evidence == null || edit == null || edit.revision <= 0L) return null
            val pair = evidence.split('|')
            check(edit.source == source && media.matches(source) && sha.matches(rawSha) &&
                pair.size == 2 && sha.matches(pair[0]) && (pair[1] == "-" || sha.matches(pair[1])))
            val marker = intentFile130(context, pair[0])
            val committed = markerFile(context, pair[0])
            check(checked130(committed) == null) { "已有另一份 RAW 调整待核对，未删除" }
            val text = evidence + "|" + source + "|" + stamp(edit) + "|intent130|" + rawSha
            val previous = checked130(marker)
            check(previous == null || previous == text) { "已有另一份 RAW 调整待核对，未删除" }
            if (previous == null) write(marker, text)
            return Pending130(marker, committed, text, binding, evidence).also { check(it.current()) }
        }

        private val media = Regex("content://media/external/file/[1-9][0-9]*")
        private val sha = Regex("[0-9a-f]{64}")
        private fun stamp(edit: PhotoEdit) = rawHash47(
            "${edit.source}|${edit.revision}|${edit.exported}|${edit.stars}|${edit.favorite}|${edit.recipe}")
        private fun index(context: Context, name: String) =
            AtomicFile(File(File(context.noBackupFilesDir,"raw-edit-refs83"),name))
        private fun boundFile(context: Context, source: String, rawSha: String) =
            index(context,"bound-"+rawHash47("$source|$rawSha"))
        private fun markerFile(context: Context, capture: String) = index(context,"deleted-$capture")
        private fun read(f: AtomicFile): String? = try {
            if (f.baseFile.length() !in 1L..512L) null else f.readFully().decodeToString()
        } catch (_: java.io.IOException) { null }
        private fun write(f: AtomicFile, value: String) {
            val stream = f.startWrite()
            try {
                stream.write(value.encodeToByteArray())
                stream.fd.sync()
                f.finishWrite(stream)
            } catch (e: Exception) {
                f.failWrite(stream)
                throw e
            }
            // AtomicFile.finishWrite can report a failed rename only through logcat.
            check(read(f) == value) { "RAW 调整引用写入失败" }
        }
        private inline fun safe(f: () -> Unit) {
            try { f() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A missing optional index must not turn a completed operation into a retry. */ }
        }
        /** Only after a successful, user-confirmed, revalidated local delete. */
        fun removed(context: Context, source: String, rawSha: String, edit: PhotoEdit?) = safe {
            val binding = boundFile(context, source, rawSha)
            val record = read(binding)?.split('|') ?: return@safe
            if (record.size != 2 || !sha.matches(record[0])) return@safe
            if (edit != null && edit.source == source && edit.revision > 0L && media.matches(source)) {
                write(markerFile(context,record[0]),record.joinToString("|")+"|"+source+"|"+stamp(edit))
            }
            binding.delete()
        }
    }
}
