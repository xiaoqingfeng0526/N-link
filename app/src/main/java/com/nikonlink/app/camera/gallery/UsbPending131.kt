package com.nikonlink.app.camera.gallery

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * Recovery hints only. Never grants permission to download or publish a card object.
 * Supply app.noBackupFilesDir, one UUID per process and only identities from usbBody47().
 * All methods perform blocking IO. Call from IO, outside camera/event dispatch.
 */
internal class UsbPending131(private val noBackup: File, private val process: UUID) {
    data class Entry(
        val token: String, val name: String, val storageId: Int, val handle: Int,
        val bytes: Long, val captured: Long, val automatic: Boolean
    )

    private data class Row(val run: UUID, val body: String, val receipt: String, val entry: Entry)
    private data class Key(val run: UUID, val body: String, val receipt: String)
    private fun Row.key() = Key(run, body, receipt)

    fun begin(body: UsbBody47?, file: CameraFile, output: AutoOutput?): String? =
        beginBatch(body, listOf(file to output)).single()

    /** Snapshot all admitted, trustworthy entries in one atomic replacement, or none. */
    fun beginBatch(body: UsbBody47?, items: List<Pair<CameraFile, AutoOutput?>>,
                   newAdmission: Boolean = false): List<String?> {
        val empty = List<String?>(items.size) { null }
        if (items.isEmpty() || !valid(body) || process == ZERO) return empty
        return safely(empty) {
            val trusted = checkNotNull(body)
            val proposed = items.map { (file, output) ->
                val receipt = output?.captureReceipt
                if (output == null || receipt == null || !hex(receipt) || output.usbSession45 != trusted.session ||
                    output.manualCopy || output.captureEpoch == null || !usableCardFile47(file) ||
                    output.captureFingerprint != captureFile(file, null).fingerprint) null
                else Row(process, trusted.digest, receipt, Entry(UUID.randomUUID().toString(),
                    file.fileName, file.storageId, file.handle, file.size, checkNotNull(file.captureTimeMillis),
                    output.studioQueue && output.recipe != null && !output.preserveOriginal))
            }
            if (proposed.none { it != null }) return@safely empty
            locked { path ->
                val rows = read(path)
                val index = rows.associateByTo(linkedMapOf()) { it.key() }
                val claimed = hashSetOf<Key>()
                val tokens = proposed.map { row ->
                    if (row == null) null else {
                        val key = row.key()
                        val old = index[key]
                        if (newAdmission && claimed.add(key)) {
                            // A queue task removed under queueMutex can still be retiring on IO.
                            // Its old pin must never erase the next task for the same object.
                            if (old != null) check(old.entry == row.entry.copy(
                                token = old.entry.token, automatic = old.entry.automatic))
                            index[key] = row
                            row.entry.token
                        } else {
                            val existing = index.getOrPut(key) { row }
                            check(existing.entry == row.entry.copy(token = existing.entry.token))
                            existing.entry.token
                        }
                    }
                }
                if (claimed.isNotEmpty() || index.size != rows.size) write(path, index.values.toList())
                tokens
            }
        }
    }

    /** Successful durable handoff or explicit dismissal, never pause/disconnect/stop. */
    fun finish(token: String?): Boolean {
        if (token == null || token.length != 36) return false
        return safely(false) {
            locked { path ->
                val rows = read(path)
                val keep = rows.filterNot { it.entry.token == token }
                if (keep.size == rows.size) false else {
                    write(path, keep)
                    true
                }
            }
        }
    }

    fun previous(body: UsbBody47?, seen: Set<String> = emptySet()): List<Entry> =
        safely(emptyList()) { candidates(body, seen) }

    fun notice(body: UsbBody47?, seen: Set<String> = emptySet()): String? =
        safely("待核对记录暂时无法读取，请核对相机卡和本机图库。") {
            val prior = candidates(body, seen)
            if (prior.isEmpty()) null else {
                val names = prior.take(2).joinToString("、") { it.name.take(40) }
                "上次收片有 ${prior.size} 项待核对（$names）。请对照相机卡和本机图库，未自动补传。"
            }
        }

    private fun candidates(body: UsbBody47?, seen: Set<String>): List<Entry> {
        if (!valid(body) || process == ZERO) return emptyList()
        return locked { path ->
            read(path).filter { it.run != process && it.body == body?.digest && it.receipt !in seen }
                .map { it.entry }
        }
    }

    private inline fun <T> safely(fallback: T, action: () -> T): T =
        try { action() } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { fallback }

    // Locks one tiny private snapshot across manager instances and process boundaries.
    private fun <T> locked(action: (Path) -> T): T = synchronized(lock) {
        val base = noBackup.toPath()
        check(Files.isDirectory(base, NOFOLLOW_LINKS))
        val root = base.toRealPath().resolve("usb-pending131")
        Files.createDirectories(root)
        check(Files.isDirectory(root, NOFOLLOW_LINKS) && root.toRealPath() == root)
        FileChannel.open(root.resolve(".lock"), CREATE, WRITE, NOFOLLOW_LINKS).use { gate ->
            gate.lock().use { action(root.resolve("pending.v1")) }
        }
    }

    private fun read(path: Path): List<Row> {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return emptyList()
        check(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val length = Files.size(path)
        check(length in 40L..MAX_BYTES.toLong())
        val raw = ByteArray(length.toInt() - 32)
        val expected = ByteArray(32)
        DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { stream ->
            stream.readFully(raw)
            stream.readFully(expected)
            check(stream.read() == -1 && MessageDigest.isEqual(expected, sha(raw)))
        }
        return DataInputStream(raw.inputStream()).use { stream ->
            val keys = hashSetOf<Key>()
            val tokens = hashSetOf<String>()
            check(stream.readInt() == MAGIC)
            val count = stream.readInt()
            check(count in 0..MAX_ROWS)
            val rows = List(count) {
                val run = UUID(stream.readLong(), stream.readLong())
                val body = stream.readUTF()
                val receipt = stream.readUTF()
                val token = UUID(stream.readLong(), stream.readLong())
                val entry = Entry(token.toString(), stream.readUTF(), stream.readInt(), stream.readInt(),
                    stream.readLong(), stream.readLong(), stream.readBoolean())
                check(run != ZERO && token != ZERO && hex(body) && hex(receipt))
                check(entry.name.length in 1..255 && entry.name.none { it.isISOControl() || it in "/\\:" })
                check(entry.storageId != 0 && entry.storageId != -1 && entry.handle != 0 && entry.handle != -1)
                check(entry.bytes > 0 && entry.captured > 0 && tokens.add(entry.token))
                Row(run, body, receipt, entry).also { check(keys.add(it.key())) }
            }
            check(stream.read() == -1)
            rows
        }
    }

    private fun write(path: Path, rows: List<Row>) {
        check(rows.size <= MAX_ROWS)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { stream ->
            stream.writeInt(MAGIC)
            stream.writeInt(rows.size)
            for (row in rows) {
                stream.writeLong(row.run.mostSignificantBits)
                stream.writeLong(row.run.leastSignificantBits)
                stream.writeUTF(row.body)
                stream.writeUTF(row.receipt)
                val token = UUID.fromString(row.entry.token)
                stream.writeLong(token.mostSignificantBits)
                stream.writeLong(token.leastSignificantBits)
                with(row.entry) {
                    stream.writeUTF(name)
                    stream.writeInt(storageId)
                    stream.writeInt(handle)
                    stream.writeLong(this.bytes)
                    stream.writeLong(captured)
                    stream.writeBoolean(automatic)
                }
            }
        }
        val raw = bytes.toByteArray()
        check(raw.size <= MAX_BYTES - 32)
        val temp = path.resolveSibling(".new")
        if (Files.exists(temp, NOFOLLOW_LINKS)) {
            check(Files.isRegularFile(temp, NOFOLLOW_LINKS))
            Files.delete(temp)
        }
        try {
            FileChannel.open(temp, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { output ->
                for (block in listOf(raw, sha(raw))) {
                    val buffer = ByteBuffer.wrap(block)
                    while (buffer.hasRemaining()) check(output.write(buffer) > 0)
                }
                output.force(true)
            }
            check(read(temp) == rows)
            Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            check(read(path) == rows)
        } finally {
            if (Files.isRegularFile(temp, NOFOLLOW_LINKS)) Files.deleteIfExists(temp)
        }
    }

    private companion object {
        const val MAGIC = 0x55503131
        const val MAX_ROWS = 2048
        const val MAX_BYTES = 2 * 1024 * 1024
        val ZERO = UUID(0, 0)
        val lock = Any()
        fun sha(raw: ByteArray) = MessageDigest.getInstance("SHA-256").digest(raw)
        fun valid(body: UsbBody47?) = body != null && body.session > 0 && hex(body.digest)
        fun hex(value: String) = value.length == 64 && value.any { it != '0' } &&
            value.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
