package com.nikonlink.app.ui.component

import android.content.Context
import android.content.ContextWrapper
import com.nikonlink.app.MainActivity

/** Fragment and theme contexts wrap the host; a direct cast silently loses navigation. */
internal fun Context.mainActivity(): MainActivity? {
    var cursor: Context? = this
    while (cursor != null) {
        if (cursor is MainActivity) return cursor
        val base = (cursor as? ContextWrapper)?.baseContext
        if (base === cursor) return null
        cursor = base
    }
    return null
}
