package com.nikonlink.app.camera.liveview

internal fun focalLabel(mm: Double?, min: Double, max: Double): String {
    fun Double.display() = String.format(java.util.Locale.US, "%.1f", this).removeSuffix(".0")
    return when {
        mm != null && mm in 0.1..10000.0 -> mm.display() + " mm"
        min in 0.1..10000.0 && max == min -> min.display() + " mm"
        min > 0 && max > min && max <= 10000 -> min.display() + "–" + max.display() + " mm"
        else -> "— mm"
    }
}
