package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.shared.data.StudioJob
import org.json.JSONObject
import java.util.concurrent.Callable

/** Local PhotoEdit metadata only. Never travels in a FinishRecipe, preset or sync. */
internal object EditorBatch154 {
    private const val KEY = "_editorSource154"
    private const val WAIT = "waiting"
    private const val ERROR = "原片与编辑记录不一致，请重新确认原片。"
    private val digest = Regex("[0-9a-f]{64}")

    private fun seal(edit: PhotoEdit, sha: String): String {
        require(edit.source.startsWith("content://") && (sha == WAIT || digest.matches(sha))) { ERROR }
        val stamp = FinishJson.sha256("154|${edit.revision}|$sha|${edit.source}".toByteArray())
        return "$sha:$stamp"
    }

    private fun read(edit: PhotoEdit): String? {
        val doc = JSONObject(edit.recipe)
        if (!doc.has(KEY)) return null
        val str = doc.get(KEY)
        require(str is String && str == seal(edit, str.substringBefore(':'))) { ERROR }
        return str.substringBefore(':')
    }

    private fun attach(edit: PhotoEdit, sha: String?): PhotoEdit {
        val doc = JSONObject(edit.recipe)
        if (sha == null) doc.remove(KEY) else doc.put(KEY, seal(edit, sha))
        return edit.copy(recipe = doc.toString())
    }

    /** A newly paired NEF has a verified local digest, independent of the JPEG.
     * Never call this for a pre-existing edit or a historical unsigned row. */
    fun paired158(first: PhotoEdit, rawSha: String): PhotoEdit {
        require(first.revision==1L && first.exported==0L && read(first)==null && digest.matches(rawSha))
        return attach(first,rawSha)
    }

    /** Preserve only this target's own binding on ordinary writes, including sync. */
    fun preserve(old: PhotoEdit?, next: PhotoEdit): PhotoEdit {
        val saved = old?.let(::read) ?: return next
        require(old.source == next.source) { ERROR }
        return attach(next, saved)
    }

    fun identity(row: PhotoEdit?): String? = row?.let(::read)?.also { require(it != WAIT) { ERROR } }

    fun requireCurrent(edit: PhotoEdit?, sha: String?) {
        val expected = identity(edit) ?: return
        require(expected == sha) { ERROR }
    }

    fun save(db: NLinkDatabase, source: String, recipe: FinishRecipe, ready: Boolean, sha: String?) {
        db.runInTransaction {
            val dao = db.studioDao()
            val old = dao.get(source)
            val public = source.startsWith("content://")
            require(!public || ready) { "请等原片加载完成后再调整这张照片。" }
            requireCurrent(old, sha)
            val row = dao.save(source, recipe)
            if (public && sha != null && identity(row) == null) {
                // A prior unsigned ticket must not sign off on this newly bound edit.
                val fresh = if (old?.revision == row.revision) row.copy(revision = row.revision + 1) else row
                dao.put(attach(fresh, sha))
            }
        }
    }

    /** Keep proof inspection and job creation in a single transaction. */
    fun enqueue(db: NLinkDatabase, source: String, name: String, blocks: ManualBlocks202? = null): StudioJob? =
        db.runInTransaction(Callable {
            val dao = db.studioDao()
            val edit = dao.get(source)?.takeIf { it.pending } ?: return@Callable null
            val recipe = edit.value()
            val sha = read(edit)
            require(sha != WAIT) { "请等原片加载完成后再调整这张照片。" }
            fun admit(): StudioJob = if (sha == null) dao.enqueue(source, name, recipe, false)
            else {
                require(EditorOrigin150.select(source, recipe.export.ultraHdr, sha) == sha) { ERROR }
                dao.enqueueEditor150(source, name, recipe, sha)
            }
            if (blocks == null) admit() else blocks.checked(edit.source,recipe,::admit)
        })

    /** Only a confirmed same-byte RAW may be sealed again for its new row and revision. */
    fun restored(old: PhotoEdit, rawSha: String, source: String): String? {
        val sha = read(old) ?: return old.recipe
        if (sha != rawSha || source == old.source) return null
        return attach(PhotoEdit(source, old.recipe), rawSha).recipe
    }

    suspend fun every(sources: List<String>, original: suspend (String) -> String,
        queue: (String) -> Unit): Exception? {
        var first: Exception? = null
        fun note(e: Exception) {
            if (e is java.util.concurrent.CancellationException || e is InterruptedException) throw e
            if (first == null) first = e
        }
        val seen = LinkedHashSet<String>()
        for (item in sources) try { seen.add(original(item)) } catch (e: Exception) { note(e) }
        for (source in seen) try { queue(source) } catch (e: Exception) { note(e) }
        return first
    }
}
