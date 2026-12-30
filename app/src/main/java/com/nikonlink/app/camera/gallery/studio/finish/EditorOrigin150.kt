package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import com.nikonlink.app.shared.data.StudioJob
import org.json.JSONObject

/** Source identity travels with this manual queue row, never with reusable settings. */
internal object EditorOrigin150 {
    private const val KEY = "_editorNef150"
    private val digest = Regex("[0-9a-f]{64}")

    fun capture(photo: Uri?, decoded: Uri?, sha: String?, displayedName: String?): String? {
        if (displayedName?.endsWith(".nef", true) != true) return null
        if (photo?.scheme != "content" || decoded?.scheme != "content" || sha == null) return null
        if (sourceUri(photo.toString()) != sourceUri(decoded.toString())) return null
        return sha.takeIf(digest::matches)
    }

    // The opened NEF, not the export format, determines source identity.
    @Suppress("UNUSED_PARAMETER")
    fun select(source: String, hdr: Boolean, sha: String?): String? {
        if (sha == null || !source.startsWith("content://")) return null
        require(digest.matches(sha))
        return sha
    }

    fun attach(document: JSONObject, sha: String?): String {
        if (sha != null) {
            require(digest.matches(sha))
            document.put(KEY, sha)
        }
        return document.toString()
    }

    // This suffix cannot be a legacy revision or a hex-only digest. No names, time or
    // queue fields enter it. The existing media receipt is keyed by the entire ticket.
    private const val HDR = "hdr155-"
    private const val TAG = "_hdr155"

    fun tagged155(ticket: String) = (ticket.startsWith("manual:") || ticket.startsWith("gallery-copy:")) &&
        ticket.substringAfterLast(':').startsWith(HDR)

    private fun sealed155(id: String, source: String, revision: Long, json: String): String {
        val wire = "${id.length}:$id${source.length}:$source$revision:$json"
        return "$id:$HDR" + FinishJson.sha256(wire.encodeToByteArray())
    }

    fun hdr155(id: String, source: String, revision: Long, recipe: String, sha: String): Pair<String, String> {
        val json = attach(JSONObject(recipe).put(TAG, true), sha)
        return sealed155(id, source, revision, json) to json
    }

    fun read(job: StudioJob): String? {
        val tagged = tagged155(job.ticket)
        if (job.automatic || !job.source.startsWith("content://")) {
            require(!tagged) { "HDR 原片来源记录已变化。" }
            return null
        }
        val document = JSONObject(job.recipe)
        if (tagged || document.has(TAG)) {
            require(tagged && document.has(KEY) && document.opt(TAG) == true &&
                job.ticket == sealed155(job.ticket.substringBeforeLast(':'), job.source, job.revision, job.recipe)) {
                "HDR 导出记录不匹配，未使用该副本。"
            }
        }
        if (!document.has(KEY)) return null
        val value = document.get(KEY)
        require(value is String && digest.matches(value)) { "原片校验记录无效，请重新打开原片。" }
        return value
    }

    // Keep previous publications intact. Re-use only an explicitly matching publication.
    fun ticket(original: String, old: StudioJob?, expected: String?): String =
        if (expected != null && old?.state == "done" && read(old) != expected)
            "$original:origin150:$expected"
        else original

    fun existing(job: StudioJob, expected: String?): StudioJob {
        if (expected != null) {
            val saved = read(job)
            check(saved == expected) {
                "同一位置已有其他原片或未核验的导出任务，未复用该任务。"
            }
        }
        return job
    }
}
