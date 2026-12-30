package com.nikonlink.app.camera.gallery.debir

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption as Option
import java.security.MessageDigest
import com.nikonlink.app.camera.gallery.debir.DebirWindowInbox98.Record

/** Worker-confined. Each immutable external file is consumed once. Small planes use the
 * existing reader. Large planes use auto-deleted private scratch with positional row IO. */
internal class DebirCache54(private val dir: File, private val threshold: Long) : Closeable, DebirRowReader {
    private val memory = arrayOfNulls<ByteArray>(4)
    private val planes = arrayOfNulls<DebirU16Reader.Plane>(4)
    private val records = arrayOfNulls<Record>(4)
    private val files = arrayOfNulls<FileChannel>(4)
    private var scratch = ByteBuffer.allocate(0)
    var externalOpens = 0
        private set
    var scratchRead = 0L
        private set
    fun open(file: File, rec: Record, guard: () -> Unit): InputStream {
        val i = rec.frame.index
        check(records[i] == null)
        require(file.isFile && rec.frameBytes == file.length() && rec.frameBytes in 1..(256L shl 20))
        require(rec.frame.width in 2..65536 && rec.frame.height in 2..65536)
        records[i] = rec
        externalOpens++
        if (rec.frameBytes <= threshold) {
            val bytes = file.bounded54(rec.frameBytes.toInt())
            memory[i] = bytes
            planes[i] = DebirU16Reader.Plane(rec.frame,ByteBuffer.wrap(bytes),rec.strideBytes)
            return bytes.inputStream()
        }
        val path = Files.createTempFile(dir.toPath(),"plane-",".tmp")
        val channel = try {
            FileChannel.open(path,Option.READ,Option.WRITE,Option.DELETE_ON_CLOSE)
        } catch (e: Exception) {
            Files.deleteIfExists(path)
            throw e
        }
        files[i] = channel
        val buf = ByteArray(65536)
        file.inputStream().buffered(65536).use { source ->
            var left = rec.frameBytes
            while (left > 0) {
                guard()
                val n = source.read(buf,0,minOf(buf.size.toLong(),left).toInt())
                check(n > 0)
                val src = ByteBuffer.wrap(buf,0,n)
                while (src.hasRemaining()) check(channel.write(src) > 0)
                left -= n
            }
            require(source.read() == -1)
        }
        check(channel.size() == rec.frameBytes)
        channel.position(0)
        val stream = java.nio.channels.Channels.newInputStream(channel)
        return object : InputStream() {
            override fun read() = stream.read()
            override fun read(b: ByteArray, off: Int, len: Int) = stream.read(b,off,len)
            // The private channel remains owned by this cache until the last pack.
            override fun close() = Unit
        }.buffered(65536)
    }
    private fun disk(i: Int, pos: Long, count: Int): ByteBuffer {
        val channel = checkNotNull(files[i])
        if (scratch.capacity() < count) scratch = ByteBuffer.allocate(count).order(ByteOrder.LITTLE_ENDIAN)
        scratch.clear()
        scratch.limit(count)
        while (scratch.hasRemaining()) check(channel.read(scratch,pos+scratch.position()) > 0)
        scratchRead += count
        scratch.flip()
        return scratch
    }
    fun audit(item: DebirV1.Item, group: MessageDigest, guard: () -> Unit) {
        val rec = item.record
        val f = rec.frame
        val i = f.index
        val digest = MessageDigest.getInstance("SHA-256")
        val below = IntArray(4)
        val sat = IntArray(4)
        val buf = memory[i]?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
        for (j in 0 until f.height) {
            guard()
            val pos = j*rec.strideBytes
            val row = buf ?: disk(i,pos.toLong(),2*f.width)
            val start = if (buf != null) pos else 0
            digest.update(row.array(),start,2*f.width)
            group.update(row.array(),start,2*f.width)
            for (k in 0 until f.width) {
                val c = j%2*2+k%2
                val value = row.getShort(start+2*k).toInt() and 65535
                if (value < f.levels[c].black) below[c]++
                if (value >= f.levels[c].white) sat[c]++
            }
        }
        require(digest.digest().hex54() == item.event.active)
        require(below.toList() == item.below && sat.toList() == item.saturated)
    }
    override fun read(frame: DebirFrame,x: Int,y: Int,count: Int,dst: IntArray): Int {
        val i = frame.index
        val rec = checkNotNull(records[i])
        require(frame == rec.frame && y in 0 until frame.height && x >= 0 &&
            count in 1..dst.size && x <= frame.width-count)
        val plane = planes[i]
        if (plane != null) plane.copyRow(x,y,count,dst)
        else {
            val b = disk(i,y.toLong()*rec.strideBytes+2*x,2*count)
            for (j in 0 until count) dst[j] = b.getShort(j*2).toInt() and 65535
        }
        return count
    }
    override fun close() {
        records.fill(null)
        planes.fill(null)
        memory.fill(null)
        var failure: Exception? = null
        files.forEach { try { it?.close() } catch (e: Exception) { failure = e } }
        failure?.let { throw it }
    }
}
