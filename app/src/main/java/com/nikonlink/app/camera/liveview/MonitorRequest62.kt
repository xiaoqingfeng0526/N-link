package com.nikonlink.app.camera.liveview

import com.nikonlink.app.ui.liveview.MonitorPanel

/** Recheck the Fragment view, exact video route and all active transport generations after exit. */
internal class MonitorOrigin62(private val view: Any, private val route: Any, private val session: PickerSession62) {
    fun matches(now: MonitorOrigin62?) = now != null && view === now.view && route === now.route &&
        session.accepts(now.session)
}

internal class MonitorRequest62(
    val panel: MonitorPanel,
    private val owner: MonitorOrigin62,
    private val action: (Int) -> Unit,
) {
    private var done = false
    fun finish(now: MonitorOrigin62?, id: Int?) {
        if (done) return
        done = true
        if (id != null && panel.allows(id) && owner.matches(now)) action(id)
    }
}
