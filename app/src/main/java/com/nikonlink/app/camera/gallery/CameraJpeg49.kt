package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Optional camera identity, committed in the very same rename as the JPEG.
 * The old source-v1 manifest stays readable and anonymous captures stay anonymous.
 * The card JPEG digest is the journal digest of the exact bytes copied from USB.
 */
internal class CameraJpeg49 private constructor(private val body: String, private val file: CameraFile) {
    private fun checksum(e: CaptureSourceJournal11.Entry) = rawHash47(
        "usb49:" + e.receipt + ":" + e.sha + ":" + body + ":" + file.handle + ":" +
            file.storageId + ":" + file.formatCode + ":" + file.size + ":" + file.captureTimeMillis + ":" + file.fileName +
            (file.captureProof158?.let { ":proof162:$it" } ?: "")
    )

    fun stage(dir: File, entry: CaptureSourceJournal11.Entry) {
        require(!entry.raw && file.fileName == entry.name && file.size == entry.bytes)
        FileOutputStream(File(dir, NAME)).use { sink ->
            DataOutputStream(sink).apply {
                writeUTF(body)
                writeInt(file.handle)
                writeInt(file.storageId)
                writeInt(file.formatCode)
                writeLong(checkNotNull(file.captureTimeMillis))
                writeUTF(checksum(entry))
                file.captureProof158?.let { writeUTF(it) }
                flush()
            }
            sink.fd.sync()
        }
    }

    companion object {
        const val NAME = "jpeg-usb49"
        private val hex = Regex("[0-9a-f]{64}")

        fun confirmed(
            pinned: UsbBody47?, current: UsbBody47?, requested: CameraFile, actual: CameraFile?,
            name: String, received: Long
        ): CameraJpeg49? {
            if (pinned == null || pinned != current || !hex.matches(pinned.digest) || actual == null ||
                !usableCardFile47(actual) || actual.format != CameraFileFormat.JPEG ||
                requested.format != CameraFileFormat.JPEG || actual.handle != requested.handle || conflictingCapture159(requested,actual) ||
                actual.fileName != requested.fileName || actual.fileName != name || actual.size != received ||
                (requested.storageId != 0 && actual.storageId != requested.storageId) ||
                (requested.size > 0 && requested.size != received) ||
                (requested.captureTimeMillis?.let { it > 0 && it != actual.captureTimeMillis } == true)) return null
            return CameraJpeg49(pinned.digest, actual)
        }

        // Never consult the camera currently attached when recovering an old ticket.
        // Damaged optional evidence must not prevent recovering the actual photo.
        fun recover(entry: CaptureSourceJournal11.Entry): RawSource47? {
            if (entry.raw) return null
            val meta = File(entry.dir, NAME)
            return try {
                if (!Files.isRegularFile(meta.toPath(), NOFOLLOW_LINKS) || meta.length() !in 1L..512L) return null
                DataInputStream(meta.inputStream().buffered()).use { input ->
                    val body = input.readUTF()
                    val handle = input.readInt()
                    val storage = input.readInt()
                    val code = input.readInt()
                    val time = input.readLong()
                    val seal=input.readUTF()
                    // The optional tail belongs to the original checksum. Old entries have no tail.
                    val proof=if(input.available()==0)null else input.readUTF()
                    val jpeg = CameraFile(handle, entry.name, entry.bytes, code, storage, CameraFileFormat.JPEG, time,
                        captureProof158=proof)
                    if (!hex.matches(body) || !usableCardFile47(jpeg) ||
                        seal != CameraJpeg49(body, jpeg).checksum(entry) || input.read() != -1) null
                    else RawSource47(body, jpeg, entry.sha)
                }
            } catch (_: java.io.IOException) { null }
        }
    }
}
