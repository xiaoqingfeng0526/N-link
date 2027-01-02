package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Opt-in still-photo profiles only. The caller owns the returned unit vectors.
 * Neither the bitmap nor a per-face lookup survives in this model session.
 * IDs only distinguish detections for this call. Bind to the renderer by geometry.
 */
internal object FaceEncoder282 {
    const val MODEL = "sface-2021dec-int8-2b0e941e6f16-rgb112-v1"
    const val DIM = 128
    const val ASSET = "faceid282/face_recognition_sface_2021dec_int8.onnx"
    const val SHA = "2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a"
    private const val SIZE = 9_896_933
    private const val SIDE = 112
    private const val AREA = SIDE * SIDE
    // Five-point SFace alignment reference, OpenCV FaceRecognizerSF, Apache 2.0.
    private val canonical = doubleArrayOf(38.2946,51.6963,73.5318,51.5014,56.0252,71.7366,41.5493,92.3655,70.7299,92.2041)
    private var engine: OrtSession? = null
    private val lock = Any()

    private fun open(context: Context): OrtSession {
        val bytes = ByteArray(SIZE)
        DirectModels283.open(context,ASSET).use { stream ->
            var offset = 0
            while (offset < SIZE) {
                val n = stream.read(bytes, offset, SIZE - offset)
                check(n > 0) { "人物匹配模型文件不完整" }
                offset += n
            }
            check(stream.read() == -1 && FinishJson.sha256(bytes) == SHA) { "人物匹配模型文件校验失败" }
        }
        return OrtSession.SessionOptions().use { options ->
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            options.addConfigEntry("session.intra_op.allow_spinning", "0")
            OrtEnvironment.getEnvironment().createSession(bytes, options)
        }
    }

    internal fun normalize(v: FloatArray): FloatArray {
        require(v.size == DIM)
        val norm = sqrt(v.sumOf { it.toDouble() * it })
        check(norm.isFinite() && norm > 1e-8) { "人物匹配结果无效" }
        for (i in v.indices) v[i] = (v[i] / norm).toFloat()
        return v
    }

    private fun infer(context: Context, rgb: FloatArray, checkpoint: () -> Unit): FloatArray =
        synchronized(lock) {
            checkpoint()
            val session = engine ?: open(context).also { engine = it }
            checkpoint()
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(rgb),
                longArrayOf(1,3,SIDE.toLong(),SIDE.toLong())).use { input ->
                session.run(mapOf("data" to input)).use { outputs ->
                    val tensor = outputs.get("fc1").orElseThrow() as OnnxTensor
                    check(tensor.info.shape.contentEquals(longArrayOf(1,DIM.toLong()))) { "人物匹配模型输出不正确" }
                    normalize(FloatArray(DIM).also { tensor.floatBuffer.get(it) })
                }
            }
        }

    /** Inverse similarity maps a coordinate on the 112-square template to the upright input. */
    internal class Warp(val a: Double, val b: Double, val tx: Double, val ty: Double) {
        fun x(u: Int, v: Int) = tx + a * u - b * v
        fun y(u: Int, v: Int) = ty + b * u + a * v
    }

    /** Fit the forward least-squares similarity first, then invert it for sampling. */
    internal fun align(points: DoubleArray, w: Int, h: Int): Warp? {
        if (points.size != 10 || points.indices.any { points[it] < 0 || !points[it].isFinite() ||
                    points[it] >= (if (it % 2 == 0) w else h) }) return null
        val dx = points[2] - points[0]
        val dy = points[3] - points[1]
        val gap = hypot(dx, dy)
        if (gap < 10 || dx < .6 * gap) return null
        fun depth(i: Int) = (dx * (points[i + 1] - points[1]) - dy * (points[i] - points[0])) / (gap * gap)
        if (depth(4) < .12 || (depth(6) + depth(8)) * .5 <= depth(4) ||
            dx * (points[8] - points[6]) + dy * (points[9] - points[7]) <= 0) return null
        fun mean(p: DoubleArray, k: Int) = (0..4).sumOf { p[2 * it + k] } / 5.0
        val cx = mean(points, 0); val cy = mean(points, 1)
        val ux = mean(canonical, 0); val uy = mean(canonical, 1)
        var dot = 0.0; var cross = 0.0; var energy = 0.0
        for (i in 0..8 step 2) {
            val x = points[i] - cx; val y = points[i + 1] - cy
            val u = canonical[i] - ux; val v = canonical[i + 1] - uy
            dot += u*x + v*y
            cross += v*x - u*y
            energy += x*x + y*y
        }
        val a = dot / energy; val b = cross / energy
        val scale2 = a*a + b*b
        if (scale2 < 1e-10 || !scale2.isFinite()) return null
        var error = 0.0
        for (i in 0..8 step 2) {
            val x = points[i] - cx; val y = points[i + 1] - cy
            val du = ux + a*x - b*y - canonical[i]
            val dv = uy + b*x + a*y - canonical[i + 1]
            error += du*du + dv*dv
        }
        if (error > 5 * 6.25 * 6.25) return null
        val ia = a / scale2; val ib = -b / scale2
        return Warp(ia, ib, cx - ia*ux + ib*uy, cy - ib*ux - ia*uy)
    }

    /** RGB code values, NCHW, 1/32 bilinear weights and zero outside the source. */
    internal fun sample(warp: Warp, pixels: IntArray, w: Int, h: Int, checkpoint: () -> Unit): FloatArray {
        require(w > 0 && h > 0 && pixels.size.toLong() == w.toLong()*h)
        val rgb = FloatArray(3 * AREA)
        fun argb(x: Int, y: Int) = if (x in 0 until w && y in 0 until h) pixels[y*w+x] else 0
        for (v in 0 until SIDE) {
            if ((v and 15) == 0) checkpoint()
            for (u in 0 until SIDE) {
                val sx = (warp.x(u, v)*32).roundToInt()
                val sy = (warp.y(u, v)*32).roundToInt()
                val x = sx shr 5; val y = sy shr 5
                val k = sx and 31; val l = sy and 31
                val tl = argb(x,y); val tr = argb(x+1,y)
                val bl = argb(x,y+1); val br = argb(x+1,y+1)
                for (plane in 0..2) {
                    val shift = 16 - 8*plane
                    val top = ((tl ushr shift) and 255)*(32-k) + ((tr ushr shift) and 255)*k
                    val bot = ((bl ushr shift) and 255)*(32-k) + ((br ushr shift) and 255)*k
                    rgb[plane * AREA + v * SIDE + u] = ((top*(32-l) + bot*l + 512) shr 10).toFloat()
                }
            }
        }
        return rgb
    }

    /** Same eye-centred box as Faces.Region before projecting onto the full frame. */
    internal fun region(p: DoubleArray, w: Int, h: Int): RectPx {
        val gap = hypot(p[2]-p[0], p[3]-p[1]).toFloat()
        val side = maxOf(40, (3.95f * gap).roundToInt())
        val sx = ((p[0] + p[2]) * .5 - side * .5).roundToInt()
        val sy = ((p[1] + p[3]) * .5 - 1.70f * gap).roundToInt()
        val left = maxOf(sx, 0); val top = maxOf(sy, 0)
        return RectPx(left, top, minOf(w, sx + side) - left, minOf(h, sy + side) - top)
    }

    fun encode(context: Context, bitmap: Bitmap, checkpoint: () -> Unit): List<Pair<Face,FloatArray>> {
        checkpoint()
        require(!bitmap.isRecycled && bitmap.config != Bitmap.Config.HARDWARE) { "请选择可读取的人像照片" }
        val w = bitmap.width; val h = bitmap.height
        // Bound the temporary copy on full-size input, and project the selected boxes back.
        val ratio = minOf(1.0, 1600.0 / maxOf(w,h))
        if (ratio < 1.0) {
            val small = Bitmap.createScaledBitmap(bitmap, maxOf(1,(w*ratio).roundToInt()), maxOf(1,(h*ratio).roundToInt()), true)
            return try {
                encode(context,small,checkpoint).map { (face,vector) ->
                    val b = face.bounds
                    val left = b.left.toLong()*w/small.width; val top = b.top.toLong()*h/small.height
                    val right = (b.right*w + small.width - 1) / small.width
                    val bottom = (b.bottom*h + small.height - 1) / small.height
                    face.copy(bounds=RectPx(left.toInt(),top.toInt(),(right-left).toInt(),(bottom-top).toInt())) to vector
                }
            } finally { small.recycle() }
        }
        val detections = ReshapeBitmap24.detect(context, bitmap, checkpoint)
        if (detections.isEmpty()) return emptyList()
        val pixels = IntArray(w*h)
        val results = ArrayList<Pair<Face,FloatArray>>()
        try {
            bitmap.getPixels(pixels,0,w,0,0,w,h)
            for ((id, face) in detections.withIndex()) {
                checkpoint()
                val p = DoubleArray(10)
                for ((i,point) in listOf(face.eyeL,face.eyeR,face.nose,face.lipL,face.lipR).withIndex()) {
                    p[2*i] = point.x.toDouble() * w
                    p[2*i+1] = point.y.toDouble() * h
                }
                val warp = align(p,w,h) ?: continue
                val input = sample(warp,pixels,w,h,checkpoint)
                val embedding = try { infer(context,input,checkpoint) } finally { input.fill(0f) }
                results.add(Face(id,region(p,w,h),face.confidence) to embedding)
            }
            checkpoint()
            return results
        } catch (t: Throwable) {
            results.forEach { it.second.fill(0f) }
            throw t
        } finally { pixels.fill(0) }
    }
}
