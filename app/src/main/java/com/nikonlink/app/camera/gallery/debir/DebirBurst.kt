package com.nikonlink.app.camera.gallery.debir

/**
 * Phone-side boundary for DEBIR stage 3 (woo525/DEBIR 7f16e58f).
 * Coordinates refer to the active Bayer mosaic before EXIF orientation.
 * Levels are supplied by the RAW decoder in raster order R, Gr, Gb, B.
 */
internal data class DebirFrame(
    val groupId: String,
    val index: Int,
    val sourceSha256: String,
    val timestampNs: Long,
    val exposureNs: Long,
    val iso: Int,
    val width: Int,
    val height: Int,
    val cfa: String,
    val exifOrientation: Int,
    val levels: List<Level>,
) {
    data class Level(val black: Float, val white: Float)
}

/** A reader bound to an immutable source snapshot. Return the sample count read. */
internal fun interface DebirRowReader {
    fun read(frame: DebirFrame, x: Int, y: Int, count: Int, dst: IntArray): Int
}

internal class DebirBurst(input: List<DebirFrame>) {
    private val frames = input.map { it.copy(levels = it.levels.toList()) }
    private val first = frames.firstOrNull() ?: throw IllegalArgumentException("Empty burst")
    val width = first.width
    val height = first.height
    val orientation = first.exifOrientation

    init {
        require(frames.size == FRAME_COUNT) { "DEBIR needs four captured frames" }
        require(first.groupId.isNotBlank() && orientation in 1..8)
        require(width in 2..MAX_AXIS && height in 2..MAX_AXIS && width % 2 == 0 && height % 2 == 0)
        val hashes = mutableSetOf<String>()
        frames.forEachIndexed { i, f ->
            require(f.groupId == first.groupId && f.index == i) { "Wrong capture group or order" }
            require(HASH.matches(f.sourceSha256) && hashes.add(f.sourceSha256.lowercase())) {
                "Invalid or repeated source"
            }
            require(f.timestampNs >= 0 && (i == 0 || f.timestampNs > frames[i - 1].timestampNs))
            require(f.exposureNs > 0 && f.iso > 0)
            require(f.timestampNs <= Long.MAX_VALUE - f.exposureNs) { "Exposure end exceeds sensor clock" }
            require(f.width == width && f.height == height && f.exifOrientation == orientation)
            require(f.cfa == "RGGB") { "Need RGGB at the active crop origin" }
            require(f.levels.size == PLANES && f.levels.all {
                it.black >= 0f && it.white <= 65535f && it.white > it.black
            }) { "Need four calibrated black and white levels" }
        }
    }

    /**
     * Pack a raw window in contiguous [1, 4, 4, rows/2, columns/2] order.
     * Caller owns the scratch buffer and must discard partial data on failure.
     * The right/bottom edge uses phase-preserving reflection for 8-alignment.
     * This only prepares input. Separate windows need validated context for inference.
     */
    fun pack(
        x: Int,
        y: Int,
        columns: Int,
        rows: Int,
        into: FloatArray,
        reader: DebirRowReader,
        checkActive: () -> Unit = {},
    ) {
        validateWindow(x, y, columns, rows)
        require(into.size.toLong() == FRAME_COUNT.toLong() * rows * columns)
        val w = columns / 2
        val plane = w * (rows / 2)
        val right = minOf(width, x + columns)
        // Include any reflected columns to the left of the final narrow window.
        val left = minOf(x, (right until x + columns).minOfOrNull { reflect(it, width) } ?: x)
        val line = IntArray(right - left)
        frames.forEachIndexed { i, frame ->
            val base = i * PLANES * plane
            for (row in 0 until rows) {
                checkActive()
                check(reader.read(frame, left, reflect(y + row, height), line.size, line) == line.size) {
                    "Short raw row"
                }
                val start = base + (row / 2) * w
                for (col in 0 until columns) {
                    val levelIndex = 2 * (row and 1) + (col and 1)
                    val level = frame.levels[levelIndex]
                    val sample = line[reflect(x + col, width) - left]
                    require(sample in 0..65535)
                    into[start + levelIndex * plane + col / 2] =
                        ((sample - level.black) / (level.white - level.black)).coerceIn(1e-8f, 1f)
                }
            }
        }
    }

    /**
     * PixelShuffle(2) + clamp of a single restored [1, 4, rows/2, columns/2] tile.
     * The receiver gets only original active pixels in sensor coordinates. It must
     * consume the scratch row synchronously and publish only after all tiles succeed.
     */
    fun unpack(
        x: Int,
        y: Int,
        columns: Int,
        rows: Int,
        restored: FloatArray,
        checkActive: () -> Unit = {},
        receive: (x: Int, y: Int, row: FloatArray) -> Unit,
    ) {
        validateWindow(x, y, columns, rows)
        require(restored.size.toLong() == rows.toLong() * columns)
        val w = columns / 2
        val plane = restored.size / PLANES
        val line = FloatArray(minOf(width - x, columns))
        for (row in 0 until minOf(height - y, rows)) {
            checkActive()
            val start = (row / 2) * w + 2 * (row and 1) * plane
            for (col in line.indices) {
                val v = restored[start + (col and 1) * plane + col / 2]
                require(v.isFinite()) { "Nonfinite restored pixel" }
                line[col] = v.coerceIn(0f, 1f)
            }
            receive(x, y + row, line)
        }
    }

    private fun validateWindow(x: Int, y: Int, columns: Int, rows: Int) {
        require(x in 0 until width && y in 0 until height && x % 2 == 0 && y % 2 == 0)
        require(columns > 0 && rows > 0 && columns % 8 == 0 && rows % 8 == 0)
        require(columns <= align(width) - x && rows <= align(height) - y)
    }

    private companion object {
        const val FRAME_COUNT = 4
        const val PLANES = 4
        const val MAX_AXIS = Int.MAX_VALUE / 2
        val HASH = Regex("[a-fA-F0-9]{64}")
        fun align(n: Int) = (n + 7) / 8 * 8
        fun reflect(p: Int, n: Int): Int {
            if (p < n) return p
            val offset = p % (2 * n - 2)
            return if (offset < n) offset else 2 * n - 2 - offset
        }
    }
}
