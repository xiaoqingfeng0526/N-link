package com.nikonlink.portrait.api

/** Interface and primitive-only types, not a second ORT dependency. */
const val PORTRAIT_API_VERSION: Int = 1
enum class Outcome { READY, BYPASS, NO_FACE, LOW_CONFIDENCE, MODEL_MISSING, MODEL_CORRUPT, CANCELED, UNSUPPORTED, FAILED }
enum class Target { ALL_RELIABLE, MAIN_FACE, SELECTED_THIS_IMAGE }

fun interface CancelSignal { fun isCanceled(): Boolean }

data class RectPx(val left: Int, val top: Int, val width: Int, val height: Int) {
    init { require(left >= 0 && top >= 0 && width > 0 && height > 0) }
    val right: Long get() = left.toLong() + width
    val bottom: Long get() = top.toLong() + height
    fun contains(r: RectPx): Boolean =
        r.left >= left && r.top >= top && r.right <= right && r.bottom <= bottom
}

data class FrameKey(val sourceSha256: String, val width: Int, val height: Int,
    val originalExifOrientation: Int, val opticsKey: String, val analysisPreprocess: String) {
    init {
        require(sourceSha256.matches(Regex("[0-9a-f]{64}")) && width > 0 && height > 0)
        require(originalExifOrientation in 1..8 && opticsKey.isNotBlank() && analysisPreprocess.isNotBlank())
    }
    val bounds: RectPx get() = RectPx(0, 0, width, height)
}

/** row stride may include untouched padding; channel/pixel stride fixed at R,G,B / 3 bytes. */
data class Rgb8(val data: ByteArray, val width: Int, val height: Int, val rowStride: Int, val offset: Int = 0) {
    init {
        require(width > 0 && height > 0 && offset >= 0 && rowStride.toLong() >= width.toLong() * 3)
        require(offset.toLong() + (height-1L)*rowStride + width.toLong()*3 <= data.size)
    }
}
data class MappedRgb8(val pixels: Rgb8, val sourceRect: RectPx)

data class Algorithm(val id: String, val revision: String, val modelPackSha256: String, val minimumHaloPx: Int)
data class ModelState(val result: Outcome, val missingIds: List<String> = emptyList(), val diagnostic: String = "")
data class Face(val id: Int, val bounds: RectPx, val confidence: Float)
data class Selection(val strategy: Target, val faceIds: List<Int> = emptyList()) {
    init { require(faceIds.distinct().size == faceIds.size && (strategy == Target.SELECTED_THIS_IMAGE || faceIds.isEmpty())) }
}

data class AnalysisRequest(val frame: FrameKey, val neutral: MappedRgb8, val algorithm: Algorithm, val cancel: CancelSignal) {
    init { require(frame.bounds.contains(neutral.sourceRect)) }
}
data class RenderRequest(val frame: FrameKey, val input: MappedRgb8, val outputSourceRect: RectPx,
    val output: Rgb8, val strength: Float, val selection: Selection, val cancel: CancelSignal) {
    init {
        require(frame.bounds.contains(input.sourceRect) && input.sourceRect.contains(outputSourceRect))
        require(strength.isFinite() && strength in 0f..1f)
        require(input.pixels.data !== output.data)
    }
}
data class Status(val outcome: Outcome, val diagnostic: String = "")
data class Preparation(val outcome: Outcome, val prepared: PreparedPortrait? = null, val diagnostic: String = "") {
    init { require((outcome == Outcome.READY) == (prepared != null)) }
}

/** Calls serial per instance, any worker; no main-thread calls. Distinct instances do not share buffers. */
interface PortraitEngine : AutoCloseable {
    fun capabilities(): List<Algorithm>
    fun probe(modelRoot: java.io.File, algorithm: Algorithm): ModelState
    fun prepare(modelRoot: java.io.File, request: AnalysisRequest): Preparation
    override fun close()
}

interface PreparedPortrait : AutoCloseable {
    val frame: FrameKey
    val algorithm: Algorithm
    val faces: List<Face>
    fun render(request: RenderRequest): Status
    override fun close()
}
