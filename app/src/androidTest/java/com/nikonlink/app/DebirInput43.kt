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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.abs

/** Opt-in instrumentation only. Google HDR+ burst 0006_20160727_185921_651, fixed exposure, no capture or file publishing. */
class DebirInput43 : Instrumentation() {
    private lateinit var crop: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        crop = requireNotNull(arguments?.getString("crop"))
        require(Regex("nlink-debir43-[a-f0-9]{16}").matches(crop))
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
        val log = StringBuilder("DEBIR43 publicHDRplus abi=$abi pid="+Process.myPid()+" initial "+mem())
        val size = 128 * 128 * 2
        val source = file("")
        check(source.length() == 4L * size)
        val raw = ByteBuffer.wrap(source.readBytes())
        check(sha(raw) == "096c4910b058c2fe1ad40c99edb1d538f771e0a2ab17e4577ce596a989fb03df")
        // Published payload order. No synthetic timestamps or camera receipts.
        // Rotate even-sized BGGR window 180 degrees to RGGB before plane packing.
        raw.order(ByteOrder.LITTLE_ENDIAN)
        val packed = FloatArray(4*128*128)
        for (i in 0..3) for (y in 0..127) for (x in 0..127) {
            val c = (y%2)*2 + x%2
            val black = if (c == 0 || c == 3) 63.75f else 63.5f
            val v = raw.getShort(i*size + 2*((127-y)*128 + 127-x)).toInt() and 65535
            packed[i*16384 + c*4096 + (y/2)*64 + x/2] = ((v-black)/(1023f-black)).coerceIn(1e-8f,1f)
        }
        val bytes = ByteBuffer.allocate(4*packed.size).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(packed)
        check(sha(bytes) == "45b374597507094c53ef08670e32b53b52d9a2a70ea61869c668267477e0c662")
        val g32 = gold(32,"e8c93ed3fed10c4606c606da46ddd25767434f2abf2d13c6ddc9927f0ba4e62b")
        val g64 = gold(64,"23400c522c541d244d19f72795e40be65bc25d2ae853cc02f7a0414038091cb9")
        val g96 = gold(96,"f7fc70fbd84e9fa4de1ea6d18acf0e1b4b50d6cc07f1034acdc42362f22f7039")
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
                        // Read back in native BGGR raster order, undo the same half-turn.
                        for (nativeY in 0..127) {
                            val y = 127-nativeY
                            for (nativeX in 0..127) {
                                val x = 127-nativeX
                                val c = 2*(y%2)+x%2
                                val j = y/2
                                val i = x/2
                                val value = output[c*4096+j*64+i]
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
                        check(abs(peak[1]-0.0064777434f)<1e-4f && abs(peak[2]-0.0025995895f)<1e-4f)
                        log.append(" count=$count max="+peak[0]+" mean="+sum[0]/count)
                            .append(" center32max="+peak[1]+" center32mean="+sum[1]/region)
                            .append(" center96max="+peak[2]+" center96mean="+sum[2]/region)
                    }
                }
            }
        }
        log.append(" closed ").append(mem()).append(" DEBIR43 OK")
        finish(Activity.RESULT_OK,Bundle().apply { putString("stream",log.toString()) })
    }
}
