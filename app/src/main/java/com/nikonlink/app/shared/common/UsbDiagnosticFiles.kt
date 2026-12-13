package com.nikonlink.app.shared.common

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.ui.NlFeedback
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A click outlives the shooting Fragment or standby overlay. Never keep an Activity,
 * launch a chooser, enumerate user files, write to the camera, or wait for PTP.
 */
internal object UsbDiagnosticFiles {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writer = Mutex()
    private val queued = AtomicInteger()
    private val folder = "${Environment.DIRECTORY_DOWNLOADS}/N-Link"

    fun save(context: Context, logger: AppEventLogger, usb: UsbPtpManager, standby: Boolean = false) {
        val app = context.applicationContext
        if (queued.incrementAndGet() > 8) {
            queued.decrementAndGet()
            NlFeedback.show(app, "诊断保存队列已满，请稍后再试")
            return
        }
        val snapshot = logger.usbDiagnostics.snapshot(usb.usbState.value, usb.previewActive, standby)
        scope.launch {
            try {
                val message = try {
                    writer.withLock { publish(app.contentResolver, snapshot) }
                    "诊断 #${snapshot.id} · ${snapshot.localTime} 已保存\n$folder"
                } catch (_: Exception) {
                    "诊断 #${snapshot.id} 保存失败，请检查本机可用空间"
                }
                withContext(Dispatchers.Main) { NlFeedback.show(app, message, long = true) }
            } finally {
                queued.decrementAndGet()
            }
        }
    }

    internal fun publish(resolver: ContentResolver, snapshot: UsbDiagnostics.Snapshot) {
        val columns = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, snapshot.filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val ownPending = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, columns))
        try {
            checkNotNull(resolver.openOutputStream(ownPending)).bufferedWriter(Charsets.UTF_8).use {
                it.write(snapshot.render())
            }
            columns.clear()
            columns.put(MediaStore.MediaColumns.IS_PENDING, 0)
            check(resolver.update(ownPending, columns, null, null) == 1)
        } catch (failure: Exception) {
            // Only roll back this pending text file; never touch a pre-existing entry.
            runCatching { resolver.delete(ownPending, null, null) }
            throw failure
        }
    }
}
