package com.nikonlink.app.camera.gallery.studio.finish

import androidx.room.RoomDatabase
import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import org.json.JSONObject

/** Only an initial edit actually created by this automatic full-size capture may receive
 * its resolved RAW masks. A normal save drops the local stamp; a rating leaves it intact. */
internal object RawMask180 {
    private const val KEY = "_rawMask180"
    private fun raw(job: StudioJob) = job.automatic && job.name.endsWith(".nef", true) &&
        !CaptureVersions11.quick(job.ticket) && job.source.startsWith("file:///") &&
        job.source.endsWith("origin.nef") && job.source.contains(CaptureSourceJournal11.DIRECTORY) &&
        (CaptureVersions11.full(job.ticket) ||
            job.ticket.startsWith("auto:bytes:") || job.ticket.startsWith("auto:png129:bytes:") ||
            job.ticket.startsWith("auto:held154:bytes:"))

    private fun stamp(job: StudioJob, edit: PhotoEdit, doc: JSONObject) =
        FinishJson.sha256("180|${job.ticket}|${job.name}|${job.source}|${job.revision}|${job.recipe}|${edit.revision}|$doc".toByteArray())

    private fun tag(job: StudioJob, edit: PhotoEdit): PhotoEdit {
        val doc = JSONObject(edit.recipe)
        check(!doc.has(KEY))
        return edit.copy(recipe = doc.put(KEY, stamp(job, edit, doc)).toString())
    }

    fun owns(job: StudioJob, edit: PhotoEdit): Boolean {
        if (!raw(job) || edit.revision != 1L || edit.source != job.source || KEY !in edit.recipe) return false
        val doc = JSONObject(edit.recipe)
        val saved = doc.remove(KEY) as? String ?: return false
        return stamp(job, edit, doc) == saved
    }

    // Called from a Room transaction only when this admission created both the edit and job.
    fun seed(dao: StudioDao, job: StudioJob, created: PhotoEdit?) {
        if (created == null || created.revision != 1L || created.exported != 0L ||
            !raw(job) || created.source != job.source || "\"automaticMasks\"" !in job.recipe) return
        val request = job.value()
        if (request.export.sizeMode != SizeMode.SOURCE || request.automaticMasks.none { it.parameters.affectsPixels } ||
            created.value().copy(export = request.export) != request) return
        dao.put(tag(job, created))
    }

    // Rendered from rawPreview, after encoding and the original receipt's second content check.
    fun retain(db: RoomDatabase, dao: StudioDao, job: StudioJob, request: FinishRecipe, actual: FinishRecipe) {
        if (!raw(job) || request.export.sizeMode != SizeMode.SOURCE) return
        check(job.value() == request && actual.automaticMasks.isEmpty())
        check(actual == request.copy(automaticMasks = emptyList(), photoLocal = request.photoLocal.copy(
            masks = actual.photoLocal.masks, repairs = emptyList())) && dao.retainedMasks173(request, actual))
        db.runInTransaction(Runnable {
            val live = dao.job(job.ticket) ?: return@Runnable
            if (live != job.copy(state = "running")) return@Runnable
            val old = dao.get(job.source) ?: return@Runnable
            if (!owns(job, old)) return@Runnable
            if (old.exported != 0L) {
                // BOTH with a SOCIAL target may have signed QUICK already. Keep its format and
                // status, but use only its actual RAW sibling for the editable coordinates.
                if (job.revision >= 0L || !job.ticket.contains(":f:") || old.exported != old.revision) return@Runnable
                val quick = dao.job(job.ticket.replace(":f:", ":q:")) ?: return@Runnable
                if (!quick.automatic || quick.source != job.source || quick.revision != old.revision ||
                    quick.state != "done" || quick.destination.isEmpty() || quick.value().export != old.value().export) return@Runnable
            }
            val next = actual.copy(export = old.value().export,
                meta = request.meta.copy(fingerprint = ""))
            val fresh = tag(job, old.copy(recipe = FinishJson.toJson(next).toString()))
            require(fresh.recipe.toByteArray().size <= 1536 * 1024) { "局部配方超过本机安全存储大小" }
            dao.put(fresh)
        })
    }
}
