package com.nikonlink.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.debir.DebirBurst
import com.nikonlink.app.camera.gallery.debir.DebirFrame
import com.nikonlink.app.camera.gallery.debir.DebirU16Reader
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.abs

/** Opt-in instrumentation only. One Z8 image, four different crops, no capture or file publishing. */
class DebirInput42 : Instrumentation() {
    private lateinit var crop: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        crop = requireNotNull(arguments?.getString("crop"))
        require(Regex("nlink-debir42-[a-f0-9]{16}").matches(crop))
        start()
    }

    private fun sha(buf: ByteBuffer): String = MessageDigest.getInstance("SHA-256").run {
        update(buf.duplicate())
        digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    private fun file(suffix: String) = File(targetContext.cacheDir, crop + suffix)

    private fun gold(side: Int, hash: String): FloatBuffer {
        val f = file(".g$side")
        check(f.length() == 16L * side * side)
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(sha(b) == hash)
        return b.asFloatBuffer()
    }

    private fun mem(): String {
        val values = File("/proc/self/status").readLines()
        fun kb(field: String) = values.first { it.startsWith("$field:") }
            .substringAfter(':').trim().substringBefore(' ').toLong().also { check(it > 0L) }
        return "rssKiB="+kb("VmRSS")+" peakKiB="+kb("VmHWM")
    }

    override fun onStart() {
        val abi = Build.SUPPORTED_ABIS.first()
        check(abi == "arm64-v8a" && Process.is64Bit())
        val log = StringBuilder("DEBIR42 synthetic abi=$abi pid="+Process.myPid()+" initial "+mem())
        val size = 386 * 254 * 2
        val source = file("")
        check(source.length() == 4L * size)
        val raw = ByteBuffer.wrap(source.readBytes())
        check(sha(raw) == "265ced902346235641649a380857cd2616fb75a070f311bbf8ff9098c09a07ff")
        val planes = List(4) { i ->
            val view = raw.duplicate().apply { position(i*size); limit((i+1)*size) }
            val frame = DebirFrame("synthetic",i,sha(view),i.toLong(),1L,100,386,254,"RGGB",1,
                List(4) { DebirFrame.Level(1008f,16383f) })
            DebirU16Reader.Plane(frame,view,772)
        }
        val group = DebirBurst(planes.map { it.frame })
        val reader = DebirU16Reader(planes)
        val packed = FloatArray(4*128*128)
        group.pack(128,64,128,128,packed,reader)
        val bytes = ByteBuffer.allocate(4*packed.size).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(packed)
        check(sha(bytes) == "61d17c241abbcd9257cb0dd2c05c7babbe89c1bc9366260b9218b8a1d480cbd0")
        val g32 = gold(32,"5b15fc8b7c31d9a8e2839ca3cd396dbf5c12163074c80d819146f3aae47afaf5")
        val g64 = gold(64,"1cb8e47a67289a0c4c55a00cfad00074efebadc401d8982ebcb8ccafe7b2acd0")
        val g96 = gold(96,"2dc9a89735bc8095755ef710a535ae925b2efd24c82026795b6e6a2bf060fc92")
        val model = file(".onnx")
        check(model.length() == 13753783L)
        val hash = MessageDigest.getInstance("SHA-256")
        model.inputStream().use { stream ->
            val scratch = ByteArray(65536)
            while (true) {
                val n = stream.read(scratch)
                if (n < 0) break
                hash.update(scratch,0,n)
            }
        }
        check(hash.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') } ==
            "66262461b6a26251b755cf2a0f496804303542b53591462882a9dad20a9cd205")
        val env = OrtEnvironment.getEnvironment()
        log.append(" loaded ").append(mem())
        val start = SystemClock.elapsedRealtimeNanos()
        OrtSession.SessionOptions().use { opt ->
            opt.setIntraOpNumThreads(2)
            opt.setInterOpNumThreads(1)
            opt.setCPUArenaAllocator(false)
            opt.setMemoryPatternOptimization(false)
            opt.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
            opt.addConfigEntry("session.intra_op.allow_spinning","0")
            env.createSession(model.absolutePath,opt).use { session ->
                log.append(" readyNs=").append(SystemClock.elapsedRealtimeNanos()-start).append(' ').append(mem())
                val output = FloatArray(128*128)
                OnnxTensor.createTensor(env,FloatBuffer.wrap(packed),longArrayOf(1,4,4,64,64)).use { input ->
                    repeat(2) { trial ->
                        val t = SystemClock.elapsedRealtimeNanos()
                        session.run(mapOf("burst" to input)).use { result ->
                            val tensor = result.get("restored").orElseThrow() as OnnxTensor
                            check(tensor.info.shape.contentEquals(longArrayOf(1,4,64,64)))
                            tensor.floatBuffer.get(output)
                        }
                        log.append(" trial=$trial runReadNs=").append(SystemClock.elapsedRealtimeNanos()-t)
                            .append(' ').append(mem())
                        var count = 0
                        var region = 0
                        val peak = FloatArray(3)
                        val sum = DoubleArray(3)
                        fun diff(i: Int, v: Float) {
                            val e = abs(v)
                            check(e.isFinite())
                            peak[i] = maxOf(peak[i],e)
                            sum[i] += e.toDouble()
                        }
                        group.unpack(128,64,128,128,output) { left,top,row ->
                            val y = top-64
                            check(left==128 && row.size==128 && count==128*y)
                            row.forEachIndexed { x,value ->
                                val c = 2*(y%2)+x%2
                                val j = y/2
                                val i = x/2
                                diff(0,value-g64.get(c*4096+j*64+i))
                                if (i in 16..47 && j in 16..47) {
                                    diff(1,value-g32.get(c*1024+(j-16)*32+i-16))
                                    diff(2,value-g96.get(c*9216+(j+16)*96+i+16))
                                    region++
                                }
                                count++
                            }
                        }
                        check(count==16384 && region==4096 && peak[0]<1e-4f)
                        check(abs(peak[1]-0.053429715f)<1e-4f && abs(peak[2]-0.015067179f)<1e-4f)
                        log.append(" count=$count max="+peak[0]+" mean="+sum[0]/count)
                            .append(" center32max="+peak[1]+" center32mean="+sum[1]/region)
                            .append(" center96max="+peak[2]+" center96mean="+sum[2]/region)
                    }
                }
            }
        }
        log.append(" closed ").append(mem()).append(" DEBIR42 OK")
        finish(Activity.RESULT_OK,Bundle().apply { putString("stream",log.toString()) })
    }
}
