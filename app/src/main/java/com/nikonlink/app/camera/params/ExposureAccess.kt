package com.nikonlink.app.camera.params

/** A dial mode can forbid a write even on a camera reporting GetSet=1 in all modes. */
internal data class ExposureAccess(
    val standardShutter: Boolean = false,
    val nikonShutter: Boolean = false,
    val aperture: Boolean = false,
) {
    val shutter: Boolean get() = standardShutter || nikonShutter

    companion object {
        fun from(mode: Int, standard: Boolean?, vendor: Boolean?, aperture: Boolean?): ExposureAccess {
            val manualShutter = mode == 1 || mode == 4
            val manualAperture = mode == 1 || mode == 3
            val custom = mode in 0x8012..0x8014
            return ExposureAccess(
                standardShutter = (manualShutter && standard != false) || (custom && standard == true),
                nikonShutter = (manualShutter || custom) && vendor == true,
                aperture = (manualAperture && aperture != false) || (custom && aperture == true),
            )
        }

        fun writable(code: Int, desc: ByteArray?): Boolean? {
            if (desc == null || desc.size < 5 ||
                ((desc[0].toInt() and 255) or ((desc[1].toInt() and 255) shl 8)) != code) return null
            return (desc[4].toInt() and 1) != 0
        }
    }
}

/** Never use a configured ISO, floor, or ceiling in place of metered sensitivity. */
internal fun isoLabel(setting: Int, actual: Int? = null): String = when (setting) {
    IsoCatalog.AUTO_ISO_RAW -> actual?.takeIf { it > 0 }?.let { "ISO $it AUTO" } ?: "AUTO｜实值不可读"
    0xfffe -> "Lo"
    else -> "ISO $setting"
}
