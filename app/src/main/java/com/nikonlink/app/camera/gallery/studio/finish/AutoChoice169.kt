package com.nikonlink.app.camera.gallery.studio.finish

/** Validate a new, explicit choice before configuring auto; not for persisted settings or tickets.
 * The existing confirmAutoOutput154 flow is the only recovery for damaged preferences. */
internal fun AutoStudio.outputConflict169(): String? = when {
    output.pendingOutput154 -> OutputHold154.MESSAGE
    output.format != StillFormat129.PNG -> null
    delivery == AutoDelivery11.QUICK ->
        "仅快速只生成 JPEG。如需 PNG，请选择高画质或快速＋高画质，并提供 NEF 原片。"
    output.sizeMode != SizeMode.SOURCE -> "PNG 需要选择原尺寸和 NEF 原片。"
    output.ultraHdr -> "PNG 仅支持 SDR，请先关闭 HDR。"
    else -> null
}

/** Validate just the user transition; do not "repair" a persisted preference on load.
 * Switching delivery with damaged preferences must stay possible to reach PNG recovery. */
internal fun AutoStudio.outputChangeConflict169(next: AutoStudio): String? {
    if (output.pendingOutput154)
        return if (next.output == output) null else OutputHold154.MESSAGE
    val changed = delivery != next.delivery || output.format != next.output.format ||
        output.pendingOutput154 != next.output.pendingOutput154 ||
        output.sizeMode != next.output.sizeMode || output.ultraHdr != next.output.ultraHdr
    return if (changed || (!enabled && next.enabled)) next.outputConflict169() else null
}
