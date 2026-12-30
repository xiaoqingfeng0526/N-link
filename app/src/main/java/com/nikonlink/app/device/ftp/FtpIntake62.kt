package com.nikonlink.app.device.ftp

import kotlinx.coroutines.CancellationException
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.IdentityHashMap

/** One object per listening lifetime. Closing a coroutine alone cannot unblock accept/read. */
internal class FtpSession62 : Closeable {
    @Volatile var active: Boolean = true
        private set
    private val owned = Collections.newSetFromMap(IdentityHashMap<Closeable, Boolean>())

    /** Ownership transfers even if stop happened between opening and registration. */
    fun own(connection: Closeable): Boolean {
        synchronized(this) {
            if (active) {
                owned.add(connection)
                return true
            }
        }
        closeQuietly(connection)
        return false
    }

    fun release(connection: Closeable?) {
        if (connection != null && synchronized(this) { owned.remove(connection) }) closeQuietly(connection)
    }

    /** Used while detaching the server state, before any new session is admitted. */
    fun retire() { active = false }

    /** No storage/network work under the registration lock. */
    override fun close() {
        val snapshot = synchronized(this) {
            active = false
            owned.toList().also { owned.clear() }
        }
        snapshot.forEach(::closeQuietly)
    }

    private fun closeQuietly(connection: Closeable) {
        try { connection.close() } catch (_: Exception) { /* already detached */ }
    }

    fun checkpoint() {
        if (!active) throw FtpDisconnected62()
    }
}

internal class FtpDisconnected62(cause: Exception? = null) : IOException("FTP data interrupted", cause)

/**
 * An orderly EOF is the only end marker on this path. STOR supplies no original
 * byte count. A shorter stream ending with a normal EOF cannot be distinguished
 * from a complete one unless a separate size/digest contract becomes available.
 */
internal fun receiveBytes62(input: InputStream, output: OutputStream, session: FtpSession62): Long {
    var total = 0L
    val buffer = ByteArray(64 * 1024)
    while (true) {
        session.checkpoint()
        val n = try {
            input.read(buffer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw FtpDisconnected62(e)
        }
        session.checkpoint()
        if (n == -1 && total > 0L) return total
        if (n !in 1..buffer.size) throw FtpDisconnected62()
        output.write(buffer, 0, n)
        total += n
    }
}
