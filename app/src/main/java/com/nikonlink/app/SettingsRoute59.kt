package com.nikonlink.app

internal data class SettingsStart59(val underlying: Int, val settings: Boolean, val connection: Boolean)

/** Z58 stored Settings as the active page. Restore its origin when upgrading.
 * An interrupted transition must never restore two modal surfaces together. */
internal fun settingsStart59(selected: Int, previous: Int?, drawer: Boolean, connection: Boolean): SettingsStart59 {
    val legacy = selected == StudioRoute.SETTINGS.id
    val origin = if (legacy) previous else selected
    val surface = StudioRoute.entries.firstOrNull { it.id == origin && it != StudioRoute.SETTINGS }
    val show = drawer || legacy
    return SettingsStart59((surface ?: StudioRoute.CAMERA).id, show, !show && connection)
}

internal fun canOpenGallery59(tab: Int, drawer: Boolean, connection: Boolean): Boolean =
    tab == StudioRoute.GALLERY.id && !drawer && !connection
