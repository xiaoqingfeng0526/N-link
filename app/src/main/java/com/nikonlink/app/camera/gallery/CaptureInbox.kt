package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Main-thread inbox. Keep handles across hide/show and interrupted loads, not USB sessions.
 * The auto-downloader may have consumed its own handle diff before this album became visible.
 * Never use that cursor, or treat an empty result during card write as deletion.
 */
internal class CaptureInbox {
    private var session: Int? = null
    private val handles = linkedSetOf<Int>()
    private var signalled = false

    fun resetFor(current: Int?) {
        if (session == current) return
        session = current
        signalled = false
        handles.clear()
    }

    fun signal(current: Int, handle: Int? = null) {
        resetFor(current)
        signalled = true
        if (handle != null && handle > 0 && handle != PtpConstants.NIKON_EVENT_HANDLE_NONE) {
            handles.add(handle)
            if (handles.size > MAX_HINTS) handles.remove(handles.first())
        }
    }

    /**
     * Delay is outside PTP. No timer polling previewActive: the 5 fps tab stream may
     * stay open for 30 seconds. Only handle IDs and missing metadata cross the wire.
     * If a newer capture arrives the owner cancels this pass, preserving the inbox.
     */
    suspend fun drain(
        current: Int,
        valid: () -> Boolean,
        known: () -> Set<Int>,
        list: suspend () -> List<Int>,
        fetch: suspend (Int) -> CameraFile?,
        append: (List<CameraFile>) -> Unit,
        reloadEmpty: () -> Unit,
    ): Boolean {
        val requested = handles.toList()
        val attempts = if (signalled || known().isEmpty()) 3 else 1
        for (attempt in 0 until attempts) {
            if (attempt > 0) delay(if (attempt == 1) 700L else 1_800L)
            if (current != session || !valid()) return false
            val existing = known()
            val missing = requested.filterNot { it in existing }
            if (requested.isNotEmpty() && missing.isEmpty()) break
            val candidates = if (missing.isNotEmpty() && attempt < 2) missing else {
                val listed = list()
                currentCoroutineContext().ensureActive()
                if (current != session || !valid()) return false
                if (existing.isEmpty() && listed.isNotEmpty()) {
                    // First listing hit an empty/busy card. After enumeration succeeds,
                    // request its base once, not a truncated "latest 20" as the whole album.
                    reloadEmpty()
                    break
                }
                // Metadata reads stay bounded even when the card includes many folders.
                val delta = listed.asReversed().asSequence().filter { it > 0 && it !in existing }
                    .take(20).toList()
                (delta + missing).distinct()
            }
            val files = mutableListOf<CameraFile>()
            for (handle in candidates) {
                currentCoroutineContext().ensureActive()
                if (current != session || !valid()) return false
                val file = fetch(handle) ?: continue
                if (file.size > 0L && file.format in DISPLAYABLE) files.add(file)
            }
            currentCoroutineContext().ensureActive()
            if (current != session || !valid()) return false
            if (files.isNotEmpty()) {
                append(files)
                if (existing.isEmpty()) reloadEmpty()
                if (missing.isEmpty() || missing.all { id -> files.any { it.handle == id } }) break
            }
        }
        handles.clear()
        signalled = false
        return true
    }

    private companion object {
        const val MAX_HINTS = 64
        val DISPLAYABLE = setOf(CameraFileFormat.RAW, CameraFileFormat.JPEG, CameraFileFormat.VIDEO)
    }
}
