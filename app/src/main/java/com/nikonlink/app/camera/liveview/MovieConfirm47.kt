package com.nikonlink.app.camera.liveview

/** Capture exactly one route, in RemoteShootingManager priority order. AP has no numeric
 * generation, so equal device metadata must never substitute for the same Connected instance. */
internal class MovieConfirm47 private constructor(
    private val usb: Long? = null, private val ap: Any? = null, private val wifi: Long? = null
) {
    fun matches(now: MovieConfirm47?): Boolean = now != null &&
        usb == now.usb && ap === now.ap && wifi == now.wifi

    companion object {
        fun capture(usb: Long?, apConnected: Boolean, ap: Any?, wifi: Long?): MovieConfirm47? = when {
            usb != null -> MovieConfirm47(usb = usb)
            apConnected -> ap?.let { MovieConfirm47(ap = it) }
            wifi != null -> MovieConfirm47(wifi = wifi)
            else -> null
        }
    }
}
