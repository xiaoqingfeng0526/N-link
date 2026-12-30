package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import com.nikonlink.app.shared.data.StudioJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A completed ticket can outlive its MediaStore destination. A rendered JPEG
 * may nominate a RAW for deletion only if it is still the file we published.
 * Caller already computed the digest for this phase of the confirmation. */
internal fun FinishStore.rawOutputMatches56(
    input: Uri, id: Long, name: String, size: Long, sha: String
): Boolean {
    val source = sourceUri(input.toString())
    val job = studio.result(source) ?: return false
    val key = PublicationSeal12.toHex(PublicationSeal12.sha256().digest(job.ticket.toByteArray()))
    val pin = PublicationSeal12(context.noBackupFilesDir.toPath()).read(key) ?: return false
    return pin.owner == context.packageName && pin.id == id && pin.name == name &&
        pin.bytes == size && pin.sha == sha &&
        sourceUri("content://media/" + pin.volume + "/file/" + pin.id) == source
}

/** A published URI alone does not prove ownership of the bytes currently there.
 * Missing legacy receipts and unreadable files stay independent in the editor.
 * Only destinations of completed jobs take this path. No bitmap or durable cache. */
internal suspend fun FinishStore.publishedOrigin83(input: Uri, job: StudioJob): Boolean {
    val source = sourceUri(input.toString())
    if (job.destination != source || input.scheme != "content" || input.authority != "media" ||
        input.query != null || input.fragment != null) return false
    val path = input.pathSegments.drop(1).dropLast(1)
    if (path !in setOf(listOf("file"), listOf("images", "media"), listOf("downloads"))) return false
    val trusted = withContext(Dispatchers.IO) {
        try {
            ensureActive()
            val key = PublicationSeal12.toHex(PublicationSeal12.sha256().digest(job.ticket.toByteArray()))
            val pin = PublicationSeal12(context.noBackupFilesDir.toPath()).read(key) ?: return@withContext false
            if (pin.owner != context.packageName ||
                sourceUri("content://media/" + pin.volume + "/file/" + pin.id) != source) return@withContext false
            val stream = context.contentResolver.openInputStream(input) ?: return@withContext false
            PublicationSeal12.contentMatches(pin, stream) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
    // The serial edit dispatcher can run another operation during the stream read.
    return trusted && studio.result(source) == job
}
