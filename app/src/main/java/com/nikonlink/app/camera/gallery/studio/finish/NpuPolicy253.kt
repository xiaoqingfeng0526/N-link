package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import com.nikonlink.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.nlink.portrait.Htp14

/** Only an eligibility check. No provider is loaded to display Settings.
 * Runtime admission, graph identity, memory and temperature remain Htp14's job. */
internal object NpuPolicy253 {
    private const val KEY="portrait_npu_auto"
    private fun prefs(c:Context)=c.getSharedPreferences("editor_render",Context.MODE_PRIVATE)
    val revision=MutableStateFlow(0L)

    fun supported(c:Context)=Htp14.daily249() && Htp14.packaged255(c)

    fun auto(c:Context)=try{ prefs(c).getBoolean(KEY,true) }catch(_:ClassCastException){false}
    fun allowed(c:Context)=auto(c) && supported(c)
    @Synchronized fun select(c:Context,enabled:Boolean) {
        prefs(c).edit().putBoolean(KEY,enabled).apply()
        revision.value=revision.value+1
        if(!enabled && BuildConfig.NLINK_DAILY_HTP249)Htp14.releaseIdle253()
    }
}
