package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import com.nikonlink.app.camera.gallery.RawPairStore47
import com.nikonlink.app.camera.gallery.StudioSource47
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Worker only. Content URIs, arbitrary file imports and JPEGs have no fallback here.
 * Never persist admission as an access grant. Revalidate at a new read/publication boundary. */
internal class EditorCapture137 private constructor(
    val source: Uri, val sha: String, val publicOriginal: Uri?
) {
    fun current(context: Context, checkpoint: () -> Unit): Boolean {
        val fresh = resolve(context, source, checkpoint) ?: return false
        return sha == fresh.sha && publicOriginal == fresh.publicOriginal
    }

    companion object {
        private val key = Regex("[0-9a-f]{64}")

        fun resolve(context: Context, source: Uri, checkpoint: () -> Unit): EditorCapture137? {
            checkpoint()
            if (source.scheme != "file" || !source.authority.isNullOrEmpty() ||
                source.query != null || source.fragment != null) return null
            val file = File(source.path ?: return null)
            val dir = file.parentFile ?: return null
            val base = context.noBackupFilesDir
            val root = File(base, CaptureSourceJournal11.DIRECTORY)
            if (!file.isAbsolute || Uri.fromFile(file) != source || file.name != "origin.nef" ||
                dir.parentFile != root || !key.matches(dir.name)) return null
            return try {
                val resolved = base.toPath().toRealPath().resolve(root.name).resolve(dir.name)
                fun isPlain(): Boolean {
                    if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) ||
                        !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS) || dir.toPath().toRealPath() != resolved) return false
                    for (leaf in arrayOf("origin.nef", "source-v1", "queued")) {
                        val path = dir.toPath().resolve(leaf)
                        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || path.toRealPath() != resolved.resolve(leaf)) return false
                    }
                    return true
                }
                if (!isPlain()) return null
                val journal = CaptureSourceJournal11(root)
                val entry = journal.rawSnapshotEntry12(file) ?: return null
                if (!journal.admitted49(entry)) return null
                val prefs = context.getSharedPreferences("capture-origin47", Context.MODE_PRIVATE)
                val ownedKey = sourceUri(source.toString())
                val alias = prefs.getString(ownedKey, null)
                val published = if (entry.publicOriginal) {
                    val link = JSONObject(alias ?: return null)
                    if (link.getString("owned") != source.toString() || link.getString("sha") != entry.sha) return null
                    Uri.parse(link.getString("original")).also {
                        if (it.scheme != "content" || it.authority != "media" ||
                            it.query != null || it.fragment != null) return null
                    }
                } else {
                    if (alias != null) return null
                    null
                }
                fun linked(): Boolean = prefs.getString(ownedKey, null) == alias &&
                    (published == null || prefs.getString(sourceUri(published.toString()), null) == alias)
                if (!linked() || StudioSource47.digest(file, checkpoint) != entry.sha) return null
                if (published != null) {
                    val records = RawPairStore47(context)
                    if (!records.existingNef47(published, entry.bytes) ||
                        records.sha(published, checkpoint) != entry.sha ||
                        !records.existingNef47(published, entry.bytes)) return null
                }
                if (!linked() || !isPlain() || journal.rawSnapshotEntry12(file) != entry ||
                    !journal.admitted49(entry)) return null
                EditorCapture137(source, entry.sha, published)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (interrupted: InterruptedException) {
                throw interrupted
            } catch (_: Exception) {
                null
            }
        }
    }
}
