package com.nikonlink.app.camera.gallery.debir

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One serial CPU session for every tile and pass. The graph and history never leave the lab. */
internal class DebirOrtP1(model: File, private val guard: () -> Unit,
                        private val pack: (Int,Int,FloatArray) -> Unit) : Closeable, DebirBandsP1.Infer {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input = FloatArray(4*128*128)
    private fun buffer(n: Int) = ByteBuffer.allocateDirect(n*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val burst = buffer(input.size)
    private val mask = buffer(4096)
    private val momentsIn = buffer(DebirBandsP1.WORDS)
    private var current = -1
    init {
        guard()
        val bytes = model.bounded54(20 shl 20)
        require(bytes.digest54()=="5846640d9d84a880f1cbbdd097a88b4c6e9f4e673326775a32d456f7771dbc4f")
        session = OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(2)
            opts.setInterOpNumThreads(1)
            opts.setCPUArenaAllocator(false)
            opts.setMemoryPatternOptimization(false)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
            opts.addConfigEntry("session.intra_op.allow_spinning","0")
            env.createSession(bytes,opts)
        }
    }
    override fun predict(pass: Int,x: Int,y: Int,weight: FloatArray,history: FloatArray,
                         restored: FloatArray,moments: FloatArray) {
        guard()
        pack(x,y,input)
        guard()
        burst.clear()
        burst.put(input).rewind()
        mask.clear()
        mask.put(weight).rewind()
        if (pass != current) {
            check(pass==current+1)
            momentsIn.clear()
            momentsIn.put(history).rewind()
            current=pass
        }
        OnnxTensor.createTensor(env,burst.duplicate(),longArrayOf(1,4,4,64,64)).use { b ->
            OnnxTensor.createTensor(env,mask.duplicate(),longArrayOf(1,1,64,64)).use { m ->
                OnnxTensor.createTensor(env,momentsIn.duplicate(),longArrayOf(history.size.toLong())).use { h ->
                    OnnxTensor.createTensor(env,booleanArrayOf(pass>0)).use { flag ->
                        session.run(mapOf("burst" to b,"weight" to m,"history" to h,"shared" to flag)).use { r ->
                            val a = r.get("restored").get() as OnnxTensor
                            val z = r.get("moments").get() as OnnxTensor
                            check(a.info.shape.contentEquals(longArrayOf(1,4,64,64)))
                            check(z.info.shape.contentEquals(longArrayOf(moments.size.toLong())))
                            a.floatBuffer.get(restored)
                            z.floatBuffer.get(moments)
                        }
                    }
                }
            }
        }
        guard()
    }
    override fun close() = session.close()
}
