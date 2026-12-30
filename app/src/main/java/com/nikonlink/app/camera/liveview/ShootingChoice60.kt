package com.nikonlink.app.camera.liveview

/** A tap may complete after the drawer's exit animation. Never act on a replaced route. */
internal class ShootingChoice60(
    val intake: Boolean,
    private val epoch: Long,
    private val usbGeneration: Int,
    private val channel: MovieConfirm47?,
    private val owner: Any,
    private val route: Any
) {
    fun accepts(current: ShootingChoice60?, requested: Boolean): Boolean =
        requested != intake && current != null && current.intake == intake &&
            current.epoch == epoch && current.usbGeneration == usbGeneration &&
            current.owner === owner && current.route === route &&
            (channel?.matches(current.channel) ?: (current.channel == null))
}
