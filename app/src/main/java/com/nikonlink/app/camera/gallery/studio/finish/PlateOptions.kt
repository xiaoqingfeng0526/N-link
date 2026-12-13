package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.SystemFonts
import com.nikonlink.app.camera.gallery.studio.*
import java.io.File

internal object StudioFonts {
    @Volatile private var bundled: android.content.res.AssetManager? = null
    fun register(context: android.content.Context) { bundled = context.applicationContext.assets }
    private val weights = mutableMapOf<Int, Typeface?>()
    @Synchronized fun miSans(weight: Int): Typeface? {
        val assets = bundled ?: return null
        if (weight !in weights) weights[weight] = runCatching {
            Typeface.Builder(assets, "misans.ttf").setFontVariationSettings("'wght' " + weight).build()
        }.getOrNull()
        return weights[weight]
    }
    val hasMiSans get() = miSans(330) != null
    // Only open entries returned by Android, never a path provided by a recipe.
    private val catalog by lazy {
        runCatching { SystemFonts.getAvailableFonts().mapNotNull { f ->
            val file = f.file ?: return@mapNotNull null
            if (!file.canRead() || file.name.contains("Emoji", true)) return@mapNotNull null
            "system:" + file.name + ":" + f.ttcIndex to f
        }.toMap().toSortedMap() }.getOrDefault(emptyMap())
    }

    fun names() = catalog.mapValues { (_, font) ->
        font.file!!.nameWithoutExtension + if (font.ttcIndex > 0) " · ${font.ttcIndex + 1}" else ""
    }

    fun resolve(id: String, assets: File): Typeface? = runCatching {
        when {
            id == "misans" -> miSans(330)
            id.startsWith("system:") -> catalog[id]?.let { font ->
                Typeface.Builder(requireNotNull(font.file)).setTtcIndex(font.ttcIndex).build()
            }
            id.endsWith(".font") -> Typeface.Builder(assets.asset(id)).build()
            else -> null
        }
    }.getOrNull()
}

internal enum class PlateField(val title: String) {
    BODY("机身"), LENS("镜头"), FOCAL("焦距"), APERTURE("光圈"), SHUTTER("快门"),
    ISO("ISO"), DATE("日期"), TIME("时间"), FILE("文件名");

    fun format(p: FinishPhoto): String = when (this) {
        BODY -> p.exif.camera?.replace('_', ' ')?.replace(Regex("(?i)^NIKON +"), "Nikon ")
        LENS -> p.exif.lens
        FOCAL -> p.exif.focal
        APERTURE -> p.exif.aperture
        SHUTTER -> p.exif.shutter
        ISO -> p.exif.iso?.takeIf(String::isNotBlank)?.let { "ISO $it" }
        DATE -> p.date
        TIME -> p.time
        FILE -> p.filename
    }.orEmpty().trim()
}

internal fun LayoutLayer.option(key: String): String? = privateParams["$formatId.$key"] ?: privateParams[key]
internal fun LayoutLayer.setOption(key: String, value: String) =
    copy(privateParams = privateParams + ("$formatId.$key" to value))
internal val LayoutLayer.fields: List<PlateField> get() =
    option("fields")?.split(',')?.mapNotNull { key -> PlateField.entries.find { it.name == key } }?.distinct()
        ?: PlateField.entries.filter { it != PlateField.FILE &&
            (it != PlateField.LENS || infoLevel == InfoLevel.WITH_LENS || formatId == "NIKON_ULTRA") &&
            (formatId != "NIKON_STRIP" || it != PlateField.DATE && it != PlateField.TIME) &&
            (it != PlateField.TIME || formatId != "SIDE_NOTES") }
internal fun LayoutLayer.withFields(fields: List<PlateField>) =
    setOption("fields", fields.distinct().joinToString(",") { it.name })
internal fun LayoutLayer.number(key: String, fallback: Float, min: Float = 0f, max: Float = 1f) =
    option(key)?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(min, max) ?: fallback
internal val LayoutLayer.activeField: PlateField? get() =
    fields.firstOrNull { it.name == option("active") } ?: fields.firstOrNull()
internal fun LayoutLayer.move(field: PlateField, x: Float, y: Float) =
    setOption("$field.x", x.coerceIn(0f, 1f).toString()).setOption("$field.y", y.coerceIn(0f, 1f).toString())

/** Compose rows in the actual information band. The same plan drives preview and JPEG. */
internal fun LayoutLayer.arrange(plan: FramePlan, spec: FrameSpec, photo: FinishPhoto, face: Typeface): FramePlan {
    val info = spec.info ?: return plan
    val band = plan.infoBand ?: return plan
    val free = option("mode") == "free"
    if (!free && option("fields") == null) return plan
    val items = fields.map { it to it.format(photo) }.filter { it.second.isNotEmpty() }
    val layers = plan.layers.filterNot {
        it is FrameLayer.Text || (info.sideNotes && it is FrameLayer.Fill && it.rect.left >= band.left)
    }.toMutableList()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face }
    val scale = number("textSize", 1.2f, .8f, 1.8f)
    val left = band.left + band.width * info.inset
    val right = band.right - band.width * info.inset
    fun line(text: String, x: Float, y: Float, size: Float, room: Float, align: TextAlign, primary: Boolean) {
        paint.textSize = size.coerceAtLeast(1f)
        paint.textSize *= minOf(1f, room.coerceAtLeast(1f) / paint.measureText(text).coerceAtLeast(1f))
        val half = paint.measureText(text) / 2
        val center = if (!free) x else x.coerceIn(half, maxOf(half, plan.width - half))
        val h = (paint.descent() - paint.ascent()) / 2
        val cy = y.coerceIn(h, maxOf(h, plan.height - h))
        layers += FrameLayer.Text(text, center, cy - (paint.ascent() + paint.descent()) / 2,
            paint.textSize, if (primary) spec.palette.title else spec.palette.detail, align)
    }
    if (free) {
        items.forEachIndexed { index, (key, value) ->
            val defaultY = if (info.sideNotes || items.size <= 2)
                (band.top + band.height * (index + .5f) / items.size) / plan.height
            else .5f + (index - (items.size - 1) / 2f) * .075f
            val defaultX = (band.left + band.width / 2f) / plan.width
            val factor = number("$key.size", 1f, .5f, 3f)
            val size = minOf(plan.width, plan.height) * .028f * scale * factor
            line(value, number("$key.x", defaultX) * plan.width, number("$key.y", defaultY) * plan.height,
                size, plan.width * .95f, TextAlign.CENTER, true)
        }
    } else if (items.isNotEmpty()) {
        val groups = if (info.sideNotes) items.map { it.second } else {
            val (title, rest) = items.partition { it.first == PlateField.BODY || it.first == PlateField.LENS }
            listOf(title, rest).filter { it.isNotEmpty() }.map { row -> row.joinToString("   ") { it.second } }
        }
        val rowHeight = band.height.toFloat() / groups.size
        val base = if (info.sideNotes) minOf(rowHeight * .58f, band.width * .105f * scale)
            else minOf(rowHeight * .7f, rowHeight * .44f * scale)
        groups.forEachIndexed { i, value ->
            val align = if (i == 0) info.align else info.detailAlign ?: info.align
            val x = when (align) {
                TextAlign.START -> left
                TextAlign.END -> right
                TextAlign.CENTER -> (left + right) / 2
            }
            line(value, x, band.top + (i + .5f) * rowHeight, base * if (i == 0) 1f else .83f,
                right - left, align, i == 0)
        }
    }
    return plan.copy(layers = layers)
}
