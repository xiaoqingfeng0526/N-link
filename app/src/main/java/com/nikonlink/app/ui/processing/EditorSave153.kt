package com.nikonlink.app.ui.processing

import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.EditorOrigin150
import com.nikonlink.app.camera.gallery.studio.finish.FinishIo
import java.lang.ref.WeakReference

/** UI-thread only. A loaded recipe does not establish which bytes the editor opened. */
internal class EditorSave153(private val photo: Uri?) {
    class Ready(val sha: String?)
    class Ticket(frame: FinishIo.Decoded) {
        private val ref = WeakReference(frame)
        fun owns(input: FinishIo.Decoded?) = input != null && ref.get() === input
    }
    var menu: Ticket? = null
        private set
    private var live: (() -> FinishIo.Decoded?)? = null

    fun attach(input: () -> FinishIo.Decoded?) {
        menu = null
        live = input
    }

    fun release() {
        live = null
        menu = null
    }

    fun ready(input: FinishIo.Decoded?): Ready? {
        if (photo == null || input == null || input.sourceUri != photo || input.bitmap.isRecycled) return null
        if (photo.scheme != "content") return Ready(null)
        if (input.rawPreview == null && !input.photo.filename.endsWith(".nef", true)) return Ready(null)
        if (input.rawPreview == null) return null
        // Use the resolved label from this decode, including normalized numeric picker names.
        val sha = EditorOrigin150.capture(photo, input.sourceUri, input.editorSourceSha, input.photo.filename)
        return sha?.let(::Ready)
    }

    fun current(): Ready? = ready(live?.invoke())

    fun open(frame: FinishIo.Decoded?): Boolean {
        if (frame == null || frame !== live?.invoke() || ready(frame) == null) return false
        menu = Ticket(frame)
        return true
    }

    fun dismiss() { menu = null }

    fun take(ticket: Ticket): Ready? {
        if (menu !== ticket) return null
        val now = live?.invoke()
        menu = null
        return if (ticket.owns(now)) ready(now) else null
    }
}
