package com.nikonlink.app.camera.liveview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 退出全屏页后「拍摄页取景自动恢复」的判定。
 *
 * 真机缺陷：进全屏 → 退出 → 拍摄页停在最后一帧 + 「实时取景启动失败」。
 * 这里钉死三件事：
 * 1. ERROR（被请求过、然后死了）必须抢救；
 * 2. 用户主动停的、或者相机根本没连上的，一律不自动启动；
 * 3. STOPPED（冷启动进页面、本来就没开）不替用户打开。
 */
class LvResumePolicyTest {

    @Test
    fun `error with a live channel resumes automatically`() {
        assertTrue(
            LvResumePolicy.shouldResume(
                state = LiveViewState.ERROR,
                userStopped = false,
                channelConnected = true,
            )
        )
    }

    @Test
    fun `user initiated stop is respected`() {
        assertFalse(
            LvResumePolicy.shouldResume(
                state = LiveViewState.ERROR,
                userStopped = true,
                channelConnected = true,
            )
        )
    }

    @Test
    fun `no channel means nothing to resume`() {
        // 相机断电/拔线后的场景：只提示，不启动。
        assertFalse(
            LvResumePolicy.shouldResume(
                state = LiveViewState.ERROR,
                userStopped = false,
                channelConnected = false,
            )
        )
    }

    @Test
    fun `stopped is not an error to recover from`() {
        assertFalse(
            LvResumePolicy.shouldResume(
                state = LiveViewState.STOPPED,
                userStopped = false,
                channelConnected = true,
            )
        )
    }

    @Test
    fun `running and starting are left alone`() {
        assertFalse(
            LvResumePolicy.shouldResume(
                state = LiveViewState.RUNNING,
                userStopped = false,
                channelConnected = true,
            )
        )
        assertFalse(
            LvResumePolicy.shouldResume(
                state = LiveViewState.STARTING,
                userStopped = false,
                channelConnected = true,
            )
        )
    }
}
