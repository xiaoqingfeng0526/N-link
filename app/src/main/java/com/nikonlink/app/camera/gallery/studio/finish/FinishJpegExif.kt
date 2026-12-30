package com.nikonlink.app.camera.gallery.studio.finish

import androidx.exifinterface.media.ExifInterface
import java.io.File

/** Output-only, allowlisted EXIF. Never clones an IFD or a source APP1 segment. */
internal object FinishJpegExif {
    private val textTags = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MODEL)
    private val timeTags = listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED)
    private val date = Regex("""[0-9]{4}:[0-9]{2}:[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}""")

    internal fun text(raw: String?): String? = raw?.trim { it.isWhitespace() || it == '\u0000' }
        ?.takeIf { it.isNotEmpty() && it.length <= 240 && it.all { c -> c in ' '..'~' } }

    // AndroidX's compatibility API expects decimals for FNumber and ExposureTime.
    internal fun positiveDecimal(raw: String?): Double? {
        val s = text(raw) ?: return null
        val parts = s.split('/', limit=3)
        val number = if (parts.size == 1) s.toDoubleOrNull() else if (parts.size == 2) {
            val top=parts[0].trim().toDoubleOrNull() ?: return null
            val bottom=parts[1].trim().toDoubleOrNull() ?: return null
            if (top<=0 || bottom<=0 || !top.isFinite() || !bottom.isFinite()) return null
            top/bottom
        } else return null
        return number?.takeIf { it.isFinite() && it in (1.0/1_000_000)..100_000.0 }
    }

    // Signed rational EXIF tag. Preserve exact rationals where available.
    internal fun captureBias(raw:String?):String? {
        val s=text(raw)?:return null
        val parts=s.split('/',limit=3)
        if(parts.size==2){
            val a=parts[0].trim().toIntOrNull()?:return null
            val b=parts[1].trim().toIntOrNull()?:return null
            if(b<=0||a.toDouble()/b !in -128.0..128.0)return null
            return "$a/$b"
        }
        if(parts.size!=1)return null
        val v=s.toDoubleOrNull()?:return null
        if(!v.isFinite()||v !in -128.0..128.0)return null
        return kotlin.math.round(v*1_000_000).toInt().toString()+"/1000000"
    }

    internal fun capture(normalizedSrgb:Boolean=false,raw: (String) -> String?): Map<String,String> = buildMap {
        for (tag in textTags) text(raw(tag))?.let { put(tag, it) }
        for (tag in timeTags) text(raw(tag))?.takeIf(date::matches)?.let { put(tag, it) }
        if(normalizedSrgb){
            text(raw(ExifInterface.TAG_LENS_MAKE))?.let { put(ExifInterface.TAG_LENS_MAKE,it) }
            captureBias(raw(ExifInterface.TAG_EXPOSURE_BIAS_VALUE))?.let { put(ExifInterface.TAG_EXPOSURE_BIAS_VALUE,it) }
        }
        for (tag in listOf(ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_F_NUMBER)) {
            positiveDecimal(raw(tag))?.let { put(tag, it.toBigDecimal().stripTrailingZeros().toPlainString()) }
        }
        text(raw(ExifInterface.TAG_FOCAL_LENGTH))?.let { value ->
            positiveDecimal(value)?.let { parsed ->
                val rational = value.replace(" ","").takeIf { it.matches(Regex("""[0-9]{1,9}/[0-9]{1,9}""")) }
                    ?: (parsed*1_000_000).toLong().toString()+"/1000000"
                put(ExifInterface.TAG_FOCAL_LENGTH, rational)
            }
        }
        text(raw(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY))?.toIntOrNull()
            ?.takeIf { it in 1..65535 }?.let { put(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,it.toString()) }
    }

    fun write(file: File, source: ExifInterface?, recipe: FinishRecipe, width: Int, height: Int, opticsApplied:Boolean,
              normalizedSrgb:Boolean=false) {
        ExifInterface(file).apply {
            if (!recipe.export.stripCaptureMetadata && source!=null) {
                capture(normalizedSrgb) { tag -> source.getAttribute(tag) }.forEach { (tag,value) -> setAttribute(tag,value) }
            }
            // Set for the normalized SDR scanline encoder only, never copy source color space.
            if(normalizedSrgb&&!recipe.export.ultraHdr) setAttribute(ExifInterface.TAG_COLOR_SPACE,"1")
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            setAttribute(ExifInterface.TAG_IMAGE_WIDTH,width.toString())
            setAttribute(ExifInterface.TAG_IMAGE_LENGTH,height.toString())
            setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION,width.toString())
            setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION,height.toString())
            setAttribute(ExifInterface.TAG_USER_COMMENT,"N-Link Studio "+recipe.color.notice()+
                if (!recipe.photoLocal.optics.neutral && opticsApplied) " [OPTICS_APPLIED_V1]" else "")
            saveAttributes()
        }
    }
}
