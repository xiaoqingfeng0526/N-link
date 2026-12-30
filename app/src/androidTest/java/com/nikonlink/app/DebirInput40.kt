package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.nikonlink.app.camera.gallery.debir.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Exercise transport and input packing on device without opening the camera. */
class DebirInput40 : Instrumentation() {
    private lateinit var crop: String
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        crop = requireNotNull(arguments?.getString("crop"))
        require(Regex("nlink-debir-[a-f0-9]{16}").matches(crop))
        start()
    }
    private fun sha(buf: ByteBuffer): String = MessageDigest.getInstance("SHA-256").run {
        update(buf.duplicate())
        digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
    override fun onStart() {
        val w = 386
        val h = 254
        val size = w*h*2
        val f = File(targetContext.cacheDir, crop)
        check(f.length() == 4L*size)
        val buf = ByteBuffer.wrap(f.readBytes())
        val source = sha(buf)
        check(source == "265ced902346235641649a380857cd2616fb75a070f311bbf8ff9098c09a07ff")
        val planes = List(4) { i ->
            val view = buf.duplicate().apply { position(i*size); limit((i+1)*size) }
            val frame = DebirFrame("fixture",i,sha(view),i.toLong(),1,100,w,h,"RGGB",1,
                List(4) { DebirFrame.Level(1008f,16383f) })
            DebirU16Reader.Plane(frame,view,2*w)
        }
        val group = DebirBurst(planes.map { it.frame })
        val reader = DebirU16Reader(planes)
        fun run(x: Int,y: Int,width: Int,height: Int): String {
            val packed = FloatArray(width*height*4)
            group.pack(x,y,width,height,packed,reader)
            val bytes = ByteBuffer.allocate(packed.size*4).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asFloatBuffer().put(packed)
            return sha(bytes)
        }
        val full = run(0,0,392,256)
        val corner = run(376,240,16,16)
        check(full == "e4709fefa17c7f1e9828924aadbcd2d0ca3acb27237fe2d18f4e8baff1d31d58")
        check(corner == "d48dfad892b2da0fca151ace8fa9796c6c665f9f4e272db431aa307e45cd3035")
        val model = File(targetContext.cacheDir,"$crop.onnx")
        val oracle = ByteBuffer.wrap(File(targetContext.cacheDir,"$crop.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(sha(oracle)=="5b15fc8b7c31d9a8e2839ca3cd396dbf5c12163074c80d819146f3aae47afaf5")
        val gold = oracle.asFloatBuffer()
        var maxError = 0f
        var totalError = 0.0
        var count = 0
        DebirWindowEngine(model).use { engine ->
            engine.restore(group,reader,160,96) { start,y,row ->
                val iy = y-96
                check(start==160 && row.size==64 && count==64*iy)
                row.forEachIndexed { ix, value ->
                    val k = 1024*(2*(iy%2)+ix%2)+32*(iy/2)+ix/2
                    val err = kotlin.math.abs(value-gold.get(k))
                    maxError = maxOf(maxError,err)
                    totalError += err
                    count++
                }
            }
        }
        check(count==4096 && maxError < 1e-4f) { "DEBIR count=$count maxError=$maxError" }
        finish(Activity.RESULT_OK,Bundle().apply {
            putString("stream","DEBIR40 OK synthetic group input=$source packed=$full window=$corner count=$count maxError=$maxError meanError="+totalError/count)
        })
    }
}
