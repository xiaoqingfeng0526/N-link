package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit
import org.json.JSONObject

/** An unedited auto seed is not an order for a second, full-size copy.
 * Only for a new single-NEF QUICK seed; never tag an existing manual edit.
 * The quick JPEG ticket tracks its own completion. Never mark the PNG exported.
 * A real change writes a new recipe via StudioDao.save, dropping this local tag. */
internal object Quick169 {
    private const val KEY = "_onlyQuick169"

    private fun stamp(edit: PhotoEdit, ticket: String, payload: JSONObject) =
        FinishJson.sha256("169|$ticket|${edit.source}|${edit.revision}|$payload".toByteArray())

    fun attach(edit: PhotoEdit, ticket: String): PhotoEdit {
        val doc = JSONObject(edit.recipe)
        doc.put(KEY, ticket + "|" + stamp(edit, ticket, doc))
        return edit.copy(recipe = doc.toString())
    }

    fun seed(edit: PhotoEdit): Boolean {
        if (edit.revision != 1L || edit.exported != 0L || KEY !in edit.recipe) return false
        val doc = try { JSONObject(edit.recipe) } catch (_: org.json.JSONException) { return false }
        val value = doc.remove(KEY) as? String ?: return false
        val ticket = value.substringBefore('|')
        return CaptureVersions11.quick(ticket) && value == ticket + "|" + stamp(edit, ticket, doc)
    }
}
