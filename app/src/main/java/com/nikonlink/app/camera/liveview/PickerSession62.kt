package com.nikonlink.app.camera.liveview

/** Compare the camera that owns this action even when transport and visible labels are unchanged. */
internal class PickerSession62(
    private val intakeEpoch: Long,
    private val usb: Int,
    private val channel: MovieConfirm47?,
) {
    fun accepts(current: PickerSession62?) = current != null &&
        current.intakeEpoch == intakeEpoch && current.usb == usb &&
        (channel?.matches(current.channel) ?: (current.channel == null))
}
