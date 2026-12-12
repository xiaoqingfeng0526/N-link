package com.nikonlink.app.camera.liveview

import com.nikonlink.app.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiveViewErrorResourceTest {
    @Test fun bothStartErrorsCanIncludeTheActualCameraMessage() {
        val context = RuntimeEnvironment.getApplication()
        for (id in listOf(R.string.lv_err_camera_hint, R.string.lv_err_start_exception)) {
            val detail = "USB 50% · busy"
            assertTrue(context.getString(id, detail).contains(detail))
        }
    }
}
