package com.nikonlink.app.camera.gallery

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.nikonlink.app.camera.gallery.studio.finish.FinishProgress47
import com.nikonlink.app.camera.gallery.studio.finish.RawEditReturn83
import com.nikonlink.app.camera.gallery.studio.finish.FinishStore
import com.nikonlink.app.camera.gallery.studio.finish.sourceUri
import com.nikonlink.app.camera.gallery.studio.finish.rawOutputMatches56
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class LocalRawDelete47(
    val name: String,
    val uri: String,
    val id: Long,
    val bytes: Long,
    val modified: Long,
    val generation: Long?,
    val sha: String,
    val selection: String,
    // Keep only the selected JPEG and origin proof(s) that authorized this RAW.
    val jpegProofs59: Set<Pair<String, String>> = emptySet(),
    val editSeal130: String = "",
)

internal fun localId47(file: CameraFile): Long? {
    val id = -file.handle.toLong()
    return id.takeIf {
        it in 1L..Int.MAX_VALUE.toLong() && file.storageId.toLong() == it && file.formatCode == 0 &&
            file.size > 0 && file.fileName.isNotBlank()
    }
}

internal fun rawSignature47(name: String, mime: String, header: ByteArray): Boolean {
    if (name.substringAfterLast('.', "").lowercase() !in setOf("nef", "nrw", "arw", "cr2", "dng")) return false
    if (mime.startsWith("video/", true) || mime.equals("image/jpeg", true) ||
        mime.equals("image/png", true) || mime.equals("image/heic", true)) return false
    return header.contentEquals(byteArrayOf(73, 73, 42, 0)) || header.contentEquals(byteArrayOf(77, 77, 0, 42))
}

internal fun deletionConfirmed47(before: List<LocalRawDelete47>, now: List<LocalRawDelete47>): Boolean =
    before.isNotEmpty() && before.size == now.size && before.map { it.uri }.distinct().size == before.size &&
        before.toSet() == now.toSet()

private fun media47(id: Long): Uri = Uri.withAppendedPath(MediaStore.Files.getContentUri("external"), id.toString())

private data class LocalMedia47(
    val id: Long, val name: String, val mime: String, val size: Long, val modified: Long, val generation: Long?
)

private fun stat47(context: Context, uri: Uri): LocalMedia47? {
    val id = uri.lastPathSegment?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (sourceUri(uri.toString()) != media47(id).toString()) return null
    val cols = mutableListOf("_id", "_display_name", "mime_type", "_size", "date_modified", "is_pending")
    if (Build.VERSION.SDK_INT >= 30) cols += listOf("generation_modified", "is_trashed")
    return context.contentResolver.query(media47(id), cols.toTypedArray(), null, null, null)?.use { c ->
        if (c.count != 1 || !c.moveToFirst() || c.getLong(0) != id || c.getLong(3) <= 0 || c.getInt(5) != 0 ||
            (c.columnCount > 6 && (c.isNull(6) || c.getInt(7) != 0))) return@use null
        LocalMedia47(id, c.getString(1), c.getString(2).orEmpty(), c.getLong(3), c.getLong(4),
            if (c.columnCount > 6) c.getLong(6) else null)
    }
}

private fun busy47(store: FinishStore, sources: Set<String>): Boolean {
    if (FinishProgress47.state.value.items.any {
        it.state in setOf("queued", "running", "blocked_base") && sourceUri(it.source) in sources
    }) return true
    val sql = "SELECT source,destination FROM studio_jobs WHERE state IN ('queued','running','blocked_base')"
    return store.database.openHelper.readableDatabase.query(sql).use { cursor ->
        while (cursor.moveToNext()) {
            if (sourceUri(cursor.getString(0)) in sources ||
                sourceUri(cursor.getString(1).orEmpty()) in sources) return@use true
        }
        false
    }
}

/** Recompute the whole plan on confirmation. Include selected JPEG bytes even for
 * unpaired rows, so replacing a selection member cannot reuse a previous consent. */
internal suspend fun planLocalRawDelete47(
    context: Context, transfers: TransferManager, store: FinishStore, selected: List<CameraFile>
): List<LocalRawDelete47> = withContext(Dispatchers.IO) {
    val job = currentCoroutineContext()
    val stamps = mutableListOf<String>()
    val targets = linkedMapOf<String, LocalRawDelete47>()
    val proofs59 = mutableMapOf<String, MutableSet<Pair<String, String>>>()
    try {
        for (item in selected) {
            job.ensureActive()
            val id = localId47(item) ?: return@withContext emptyList()
            val input = media47(id)
            val observed = stat47(context, input) ?: return@withContext emptyList()
            if (observed.name != item.fileName || observed.size != item.size) return@withContext emptyList()
            val origin = if (item.format == CameraFileFormat.JPEG) store.captureJpeg47(input) else null
            // Only this exact URI in this pass. A rendered copy still needs its own
            // selection hash. Confirmation always creates a new plan and proof.
            val same = if (origin == input) transfers.verifiedRawPair47(input) else null
            val localSha = same?.jpegSha256 ?: transfers.rawPairs47.sha(input) { job.ensureActive() }
            stamps += rawHash47(fileFingerprint(item) + ":" + localSha + ":" + observed)
            val rawUri: Uri
            val proof: String
            when (item.format) {
                CameraFileFormat.RAW -> {
                    rawUri = input
                    proof = localSha
                }
                CameraFileFormat.JPEG -> {
                    if (origin == null) continue
                    if (sourceUri(origin.toString()) != sourceUri(input.toString()) &&
                        !store.rawOutputMatches56(input, id, observed.name, observed.size, localSha)) continue
                    val ready = (if (origin == input) same else transfers.verifiedRawPair47(origin)) ?: continue
                    rawUri = Uri.parse(sourceUri(ready.raw.toString()))
                    proof = ready.rawSha256
                    proofs59.getOrPut(rawUri.toString()) { linkedSetOf() }.apply {
                        add(input.toString() to localSha)
                        add(origin.toString() to ready.jpegSha256)
                    }
                    stamps += rawHash47(origin.toString() + ":" + ready.jpegSha256 + ":" + proof)
                }
                else -> continue
            }
            val row = stat47(context, rawUri) ?: continue
            val header = checkNotNull(context.contentResolver.openInputStream(rawUri)).use {
                ByteArray(4).also { b -> java.io.DataInputStream(it).readFully(b) }
            }
            if (!rawSignature47(row.name, row.mime, header)) continue
            val sources = store.captureSources47(rawUri) + rawUri.toString()
            if (busy47(store, sources)) continue
            val edit=store.studio.get(rawUri.toString())
            // A previously viewed RAW may already have been replaced before this first dialog.
            // Never let two confirmations of the replacement supersede the saved source proof.
            com.nikonlink.app.camera.gallery.studio.finish.EditorBatch154.requireCurrent(edit,proof)
            val target = LocalRawDelete47(row.name, rawUri.toString(), row.id, row.size, row.modified,
                row.generation, proof, "", editSeal130 = RawEditReturn83.selection130(
                    context, rawUri.toString(), proof, edit))
            if (targets.put(target.uri, target)?.let { it != target } == true) return@withContext emptyList()
        }
        val key = rawHash47(stamps.sorted().joinToString(":"))
        targets.values.map { it.copy(selection = key, jpegProofs59 = proofs59[it.uri].orEmpty().toSet()) }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyList() }
}

internal suspend fun deleteLocalRaw47(
    context: Context, transfers: TransferManager, store: FinishStore, selected: List<CameraFile>,
    confirmed: List<LocalRawDelete47>
): Int = transfers.rawExclusive47 { withContext(Dispatchers.IO) {
    val fresh = planLocalRawDelete47(context, transfers, store, selected)
    if (!deletionConfirmed47(confirmed, fresh)) return@withContext 0
    var count = 0
    val job = currentCoroutineContext()
    for (row in fresh) {
        job.ensureActive()
        val uri = media47(row.id)
        try {
            if (uri.toString() != row.uri) break
            // Finish dispatch and alias lookup before final byte checks. A pending edit
            // can hold this lane while another app replaces the content in-place.
            val removed = withContext(store.editDispatcher) verify59@{
                val sources = store.captureSources47(uri) + row.uri
                val pairs = transfers.rawPairs47
                val prior = store.studio.get(row.uri)
                val pending = RawEditReturn83.prepare130(context, row.uri, row.sha, prior, row.editSeal130)
                var attempted = false
                var reply: Int? = null
                try {
                    for ((jpeg, sha) in row.jpegProofs59) {
                        if (pairs.sha(Uri.parse(jpeg)) { job.ensureActive() } != sha) return@verify59 false
                    }
                    if (pairs.sha(uri) { job.ensureActive() } != row.sha) return@verify59 false
                    // No coroutine suspension until delete. Digest work stays outside Room.
                    store.database.runInTransaction(java.util.concurrent.Callable {
                        if (busy47(store, sources)) return@Callable false
                        val args = mutableListOf(row.id.toString(), row.name, row.bytes.toString(), row.modified.toString())
                        var where = "_id=? AND _display_name=? AND _size=? AND date_modified=? AND is_pending=0"
                        row.generation?.let { where += " AND generation_modified=? AND is_trashed=0"; args += it.toString() }
                        if (prior != store.studio.get(row.uri) || pending?.current() == false) return@Callable false
                        job.ensureActive()
                        attempted = true
                        context.contentResolver.delete(uri, where, args.toTypedArray()).also { reply = it } == 1
                    })
                } finally {
                    // Missing provider reply may mean success. Leave the durable intent for
                    // a verified re-fetch. Never repeat a delete to find out.
                    when {
                        !attempted || reply == 0 -> pending?.refused()
                        reply == 1 && pending != null -> pending.confirmed()
                        reply == 1 && (prior == null || prior.revision <= 0L) ->
                            RawEditReturn83.removed(context, row.uri, row.sha, null)
                    }
                }
            }
            if (removed) count++ else break
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { break } // No permission, changed row, or unsupported provider. Never retry broadly.
    }
    count
} }
