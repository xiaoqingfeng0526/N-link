package com.nikonlink.app.camera.gallery.debir

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.nio.FloatBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs

/** Opt-in instrumentation. No USB, public storage, network, gallery writes or capture calls.
 * Prestage the pinned synthetic package under cacheDir/debir54/{fixed,compensated,base}.
 * Cache models separately. Each invocation accepts only one small direct-frame graph. */
class DebirReplay54 : Instrumentation() {
    private var name = ""
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        name = arguments?.getString("case").orEmpty()
        start()
    }
    override fun onStart() {
        val status = Bundle()
        val ok = runCatching {
            val root = File(targetContext.cacheDir,"debir54")
            val id = when (name) {
                "fixed" -> "SIM-5401"
                "compensated" -> "SIM-5402"
                "base" -> "MOBILE-SIM-base"
                else -> error("case")
            }
            val src = File(root,name)
            val x = when (name) { "base" -> 74; "fixed" -> 0; else -> 68 }
            val y = when (name) { "base" -> 46; "fixed" -> 0; else -> 34 }
            val clock = SystemClock::elapsedRealtimeNanos
            val startNs = clock()
            val local = DebirV1.fixture(File(root,if (name == "base") "lab.json" else "camera.json")
                .bounded54(262144),id,startNs)
            val out = Files.createTempDirectory(root.toPath(),"synthetic-").toFile()
            val receiver = DebirReceive54(File(out,"claims"),now=clock)
            val lease = receiver.begin(local,120_000_000_000)
            val pending = File(out,"pending")
            val dest = File(out,"SYNTHETIC_ONLY.png")
            try {
                receiver.run(lease,src,x,y,listOf(3,0,2,1),{ input ->
                    val w = input.burst.width
                    val h = input.burst.height
                    val cols = (w+7)/8*8
                    val rows = (h+7)/8*8
                    val packed = input.pack(0,0,cols,rows)
                    val probe = FloatArray(4*64*64)
                    input.window.pack(probe)
                    check(probe.contentEquals(input.pack(x,y,64,64)))
                    val raw = FloatArray(w*h)
                    val model = File(root,"$name.onnx").bounded54(20 shl 20)
                    val restored = direct(model,cols,rows,packed,input.guard)
                    val reference = File(src,"full.out").bounded54(4*cols*rows)
                    val pin = when (name) {
                        "base" -> "81ea67a59124f4de771d6c0d52bab3aaf9b9a7a510481f63e60538bd7ed243d7"
                        "fixed" -> "b2ca3a6228df1e29d41c4d2fa0dd615c46d381fec0ea7d32a1c4aecca14d06b8"
                        else -> "cfc54db2a932c2904e770e5624ad7b5be8ed34e58dd49480ff9c412131da6545"
                    }
                    check(reference.digest54() == pin)
                    val gold = ByteBuffer.wrap(reference)
                        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    check(gold.remaining() == restored.size)
                    val delta = restored.maxOf { abs(it-gold.get()) }
                    check(delta <= 1e-5f)
                    input.paste(raw,0,0,cols,rows,restored)
                    val picture = DebirDevelop54.render(raw,w,h,input.burst.orientation,input.guard)
                    val bitmap = Bitmap.createBitmap(picture.argb,picture.width,picture.height,Bitmap.Config.ARGB_8888)
                    try {
                        pending.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                    } finally { bitmap.recycle() }
                    status.putFloat("maxAbs",delta)
                    pending
                },{ Files.move(it.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE) },{ throw it })
            } finally { pending.delete() }
            status.putString("file",dest.absolutePath)
            status.putString("purpose","SYNTHETIC_ONLY")
            status.putLong("elapsedNs",clock()-startNs)
            status.putString("peak",File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") })
        }.onFailure { status.putString("failure",it.toString()) }.isSuccess
        finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED,status)
    }

    private fun direct(model: ByteArray, w: Int, h: Int, x: FloatArray, guard: () -> Unit): FloatArray {
        val hash = when (w to h) {
            128 to 128 -> "66262461b6a26251b755cf2a0f496804303542b53591462882a9dad20a9cd205"
            160 to 112 -> "0051f4b66861d28d43429862a71687b6f17d48706640f82d5db4e13f9fdc3aad"
            256 to 192 -> "f01bb15da7d2bc3e8d62b58b36301573643278d9099ef6ca58ff3fdaf323d7a0"
            else -> error("unvalidated size")
        }
        require(model.digest54() == hash)
        val env = OrtEnvironment.getEnvironment()
        val out = FloatArray(w*h)
        val hh = h/2L
        val ww = w/2L
        guard()
        OrtSession.SessionOptions().use { opt ->
            opt.setIntraOpNumThreads(2)
            opt.setInterOpNumThreads(1)
            opt.setCPUArenaAllocator(false)
            opt.setMemoryPatternOptimization(false)
            opt.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
            opt.addConfigEntry("session.intra_op.allow_spinning","0")
            env.createSession(model,opt).use { session ->
                guard()
                OnnxTensor.createTensor(env,FloatBuffer.wrap(x),longArrayOf(1,4,4,hh,ww)).use { tensor ->
                    session.run(mapOf("burst" to tensor)).use { result ->
                        val y = result.get("restored").get() as OnnxTensor
                        check(y.info.shape.contentEquals(longArrayOf(1,4,hh,ww)))
                        y.floatBuffer.get(out)
                    }
                }
            }
        }
        guard()
        return out
    }
}
