package com.nikonlink.app.camera.gallery.debir

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest

/** Reference-size window only. Calling this repeatedly on adjacent windows
 * does not reproduce full-frame spatial attention. Do not use as a tile exporter. */
internal class DebirWindowEngine(model: File) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    init {
        require(model.length() in 1L..(32L shl 20))
        val digest = MessageDigest.getInstance("SHA-256")
        model.inputStream().use { stream ->
            val scratch = ByteArray(65536)
            while (true) {
                val size = stream.read(scratch)
                if (size < 0) break
                digest.update(scratch,0,size)
            }
        }
        require(digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') } ==
            "655457ce8367eac9c0718c040079f3f008612e528550e73cc41a5ad302f97ce4") { "Unverified DEBIR graph" }
        session = OrtSession.SessionOptions().use {
            it.setIntraOpNumThreads(2)
            env.createSession(model.absolutePath,it)
        }
    }
    fun restore(group: DebirBurst, reader: DebirRowReader, x: Int, y: Int,
                checkActive: () -> Unit = {}, receive: (Int,Int,FloatArray) -> Unit) {
        val packed = FloatArray(4*64*64)
        group.pack(x,y,64,64,packed,reader,checkActive)
        val output = FloatArray(64*64)
        checkActive()
        OnnxTensor.createTensor(env,FloatBuffer.wrap(packed),longArrayOf(1,4,4,32,32)).use { input ->
            session.run(mapOf("burst" to input)).use { result ->
                val tensor = result.get("restored").orElseThrow() as OnnxTensor
                check(tensor.info.shape.contentEquals(longArrayOf(1,4,32,32)))
                tensor.floatBuffer.get(output)
            }
        }
        checkActive()
        group.unpack(x,y,64,64,output,checkActive,receive)
    }
    override fun close() = session.close()
}
