package com.nikonlink.app.camera.gallery

import android.content.Intent
import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.CaptureVersions11
import com.nikonlink.app.camera.gallery.studio.finish.FinishJson
import com.nikonlink.app.camera.gallery.studio.finish.StillFormat129
import com.nikonlink.app.shared.data.StudioJob
import java.io.DataInputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Resolve a paired destination, not the camera source's name or current output settings.
 * A header check is a cheap format guard for viewing only, not proof of original ownership. */
internal suspend fun publishedView174(
    job: StudioJob, typeOf: (Uri) -> String?, open: (Uri) -> InputStream?
): Intent? = withContext(Dispatchers.IO) {
    try {
        val quick = CaptureVersions11.quick(job.ticket)
        if (!job.automatic || job.state != "done" || (!quick && !CaptureVersions11.full(job.ticket)))
            return@withContext null
        val uri = Uri.parse(job.destination)
        if (uri.scheme != "content" || uri.authority != "media" || uri.query != null || uri.fragment != null ||
            (uri.lastPathSegment?.toLongOrNull() ?: 0L) <= 0L ||
            uri.pathSegments.drop(1).dropLast(1) !in setOf(listOf("file"), listOf("images","media"), listOf("downloads")))
            return@withContext null
        val recipe = JSONObject(job.recipe)
        if (recipe.has("waitForAutoOutput154")) return@withContext null
        // Older completed JPEG jobs predate export.format. Unknown explicit values must fail.
        val png = recipe.has("export") &&
            FinishJson.readExportLayer(recipe.getJSONObject("export")).format == StillFormat129.PNG
        if (quick && png) return@withContext null
        val mime = if (png) "image/png" else "image/jpeg"
        val provided = try { typeOf(uri) } catch (_: UnsupportedOperationException) { null }
        val normalized = provided?.substringBefore(';')?.trim()?.lowercase()
        if (!normalized.isNullOrBlank() && normalized != mime &&
            normalized !in setOf("*/*","image/*","application/octet-stream") &&
            !(normalized == "image/jpg" && !png)) return@withContext null
        ensureActive()
        val stream = open(uri) ?: return@withContext null
        val header = DataInputStream(stream).use { it.readLong() }
        val matches = if (png) header == 0x89504e470d0a1a0aUL.toLong() else (header ushr 40) == 0xffd8ffL
        if (!matches) return@withContext null
        ensureActive()
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
