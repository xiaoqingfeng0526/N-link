package com.nikonlink.app.camera.liveview.video

import java.io.Closeable

/** Independent NB91 transport on this exact connection. No USB request number
 * is allocated here. poll is nonblocking. isolated attests that old reads are
 * drained/cancelled; reply returns true only on confirmed transfer, not an echo. */
internal interface LxSide87 : Closeable {
    val valid: Boolean
    fun bind(route:LxMap87) {}
    fun poll(): ByteArray?
    fun isolated(generation: Long): Boolean
    fun reply(bytes: ByteArray): Boolean
}

/** Exclusive, single-owner, single-use port. config starts at the config descriptor.
 * read fills at most data.size. A failed Android read is never treated as clean EOF. */
internal interface LxPort87 : Closeable {
    val config: ByteArray
    val interfaceId: Int
    val valid: Boolean
    val side: LxSide87
    fun control(request: Int, length: Int): ByteArray
    fun read(address: Int, data: ByteArray): Int
}
