package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Only TIFF IFDs and the largest candidate JPEG are read. Never decode the RAW strips. */
object NefEmbeddedPreview {
    fun extract(context: Context, uri: Uri): ByteArray? =
        context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { extract(it.channel) }
        }

    internal fun extract(channel: FileChannel): ByteArray? = find(channel, channel.size())

    /** During transfer use the original TIFF length to avoid accepting a small thumbnail
     * while a larger JPEG or a SubIFD has not arrived yet. Never read the RAW strips. */
    internal fun completePreview(channel: FileChannel, originalLength: Long): ByteArray? =
        find(channel, originalLength)?.takeIf {
            it.size >= 64 * 1024 && it[it.lastIndex - 1] == 0xff.toByte() && it.last() == 0xd9.toByte()
        }

    private fun find(channel: FileChannel, length: Long): ByteArray? = runCatching {
        val available = channel.size()
        var endian = ByteOrder.LITTLE_ENDIAN
        fun read(offset: Long, size: Int): ByteBuffer {
            require(offset >= 0 && offset + size <= available)
            val data = ByteBuffer.allocate(size).order(endian)
            while (data.hasRemaining()) {
                val n=channel.read(data,offset+data.position())
                EditorOpenTelemetry.embeddedRead(n)
                require(n>0)
            }
            return data.apply { flip() }
        }
        fun ByteBuffer.u16() = short.toInt() and 65535
        fun ByteBuffer.u32() = int.toLong() and 0xffffffffL
        val header = read(0, 8)
        endian = when (header.u16()) {
            0x4949 -> ByteOrder.LITTLE_ENDIAN
            0x4d4d -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        require(header.order(endian).u16() == 42)
        val pending = ArrayDeque<Long>()
        val seen = mutableSetOf<Long>()
        pending.add(header.u32())
        var best = 0L
        var size = 0
        while (pending.isNotEmpty() && seen.size < 32) {
            val offset = pending.removeFirst()
            if (offset !in 8..length - 2 || !seen.add(offset)) continue
            val count = read(offset, 2).u16()
            if (count > 4096 || offset + count * 12 + 6 > length) continue
            val directory = read(offset + 2, count * 12 + 4)
            var start = 0L
            var bytes = 0L
            repeat(count) {
                val tag = directory.u16()
                val type = directory.u16()
                val elements = directory.u32()
                val value = directory.u32()
                if (type == 4 || type == 13) when (tag) {
                    0x201 -> if (elements == 1L) start = value
                    0x202 -> if (elements == 1L) bytes = value
                    0x14a -> if (elements == 1L) pending.add(value)
                        else if (elements in 2..32 && value + elements * 4 <= length) {
                            val sub = read(value, elements.toInt() * 4)
                            repeat(elements.toInt()) { pending.add(sub.u32()) }
                        }
                }
            }
            pending.add(directory.u32())
            if (bytes in 4..(32L shl 20) && bytes > size && start + bytes <= length &&
                read(start, 2).order(ByteOrder.BIG_ENDIAN).u16() == 0xffd8) {
                best = start
                size = bytes.toInt()
            }
        }
        if (size == 0) null else read(best, size).array()
    }.getOrNull()
}
