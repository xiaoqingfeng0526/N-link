package com.nikonlink.app

/** Persist IDs, never positions in the dock. The device destination is an overlay. */
internal enum class StudioRoute(val id: Int) {
    GALLERY(1), CAMERA(2), AUTO(3), SETTINGS(4), EDITOR(5);

    companion object {
        fun legacy(tab: Int, hasPhoto: Boolean = false): StudioRoute? = when (tab) {
            0, 2 -> CAMERA
            1 -> GALLERY
            3 -> if (hasPhoto) EDITOR else AUTO
            4 -> SETTINGS
            else -> null
        }
    }
}

internal class ColdConnection(var pending: Boolean) {
    fun decide(disconnected: Boolean?, cameraVisible: Boolean): Boolean {
        if (!cameraVisible) pending = false
        if (!pending || disconnected == null) return false
        pending = false
        return disconnected
    }
}
