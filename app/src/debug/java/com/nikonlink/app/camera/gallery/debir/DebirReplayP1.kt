package com.nikonlink.app.camera.gallery.debir

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs

/** Debug instrumentation. Only the pinned synthetic burst, never a shutter or gallery action. */
class DebirReplayP1 : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }
    override fun onStart() {
        val result = Bundle()
        val ok = runCatching {
            val clock = SystemClock::elapsedRealtimeNanos
            val start = clock()
            val root = File(targetContext.cacheDir,"debirP1")
            val local = DebirV1.fixture(File(root,"lab.json").bounded54(262144),"MOBILE-SIM-base",start)
            val run = Files.createTempDirectory(root.toPath(),"trial-").toFile()
            val receiver = DebirReceive54(File(run,"claims"),now=clock)
            val lease = receiver.begin(local,300_000_000_000L)
            val tmp = File(run,"pending")
            val output = File(run,"SYNTHETIC_ONLY-250x186-RGGB.f32le")
            try {
                receiver.run(lease,File(root,"base"),74,46,null,{ input ->
                    val w = input.burst.width
                    val h = input.burst.height
                    check(w==250 && h==186)
                    val diagnostic = DebirExposureP1.measure(input,DebirExposureP1.Roi(16,14,52,40))
                    result.putString("greyEV",diagnostic.samples.map { it.evFromReference }.toString())
                    val ref = File(root,"base.2.image").bounded54(4*w*h)
                    require(ref.digest54()=="f60bbe41fe336d1dd087122e1571d4d238ac83b130c8b514af61a6b1c0448178")
                    val gold = ByteBuffer.wrap(ref).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    var maxError = 0f
                    val buf = ByteBuffer.allocate(4*w).order(ByteOrder.LITTLE_ENDIAN)
                    val view = buf.asFloatBuffer()
                    val report = DebirOrtP1(File(root,"pool.onnx"),input.guard) { x,y,dst ->
                        input.burst.pack(x,y,128,128,dst,input.reader,input.guard)
                    }.use { ort ->
                        tmp.outputStream().buffered().use { sink ->
                            DebirBandsP1(w,h).run(3,input.guard,ort) { y,row ->
                                for (x in row.indices) {
                                    val c = (y%2)*2+x%2
                                    val i = c*(w*h/4)+(y/2)*(w/2)+x/2
                                    maxError = maxOf(maxError,abs(row[x]-gold.get(i)))
                                }
                                view.rewind()
                                view.put(row)
                                sink.write(buf.array())
                            }
                        }
                    }
                    require(maxError <= 5e-5f && tmp.length()==4L*w*h)
                    result.putFloat("vsDesktopSameMethod",maxError)
                    result.putString("bands",report.toString())
                    tmp
                },{ Files.move(it.toPath(),output.toPath(),StandardCopyOption.ATOMIC_MOVE) },{ throw it })
            } finally { tmp.delete() }
            result.putString("file",output.absolutePath)
            result.putString("purpose","SYNTHETIC_ONLY")
            result.putLong("elapsedNs",clock()-start)
            result.putString("peak",File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") })
        }.onFailure { result.putString("error",it.toString()) }.isSuccess
        finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
