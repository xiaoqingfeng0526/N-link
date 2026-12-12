package com.nikonlink.app.device.usb

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * USB 上电自动入场的决策（「插上相机就能当监视器用」这条体验的护栏）。
 *
 * 钉死三件事：
 * 1. 栈上已有页面压着（预览 / 分享 / 全屏监看）时，新起的那个 MainActivity 必须当场退场 ——
 *    否则用户正在看的照片会被一张拍摄页顶掉。
 * 2. 停在「相册」tab（图库 + 多选 + 传输队列都在这一页）时只做后台连接，不跳页不取景。
 * 3. 其余 tab 一律进拍摄页。
 */
class UsbAutoEntryPolicyTest {

    private val albumTab = 1
    private val remoteTab = 2

    @Test
    fun `duplicate launch never takes over the screen`() {
        // 即使当前 tab 是「拍摄」，只要这次是重复实例，也必须退场：
        // 重复实例出现的前提就是栈顶站着别的页面。
        assertEquals(
            UsbAutoEntryPolicy.Decision.FINISH_DUPLICATE,
            UsbAutoEntryPolicy.decide(tabIndex = remoteTab, quietTabIndex = albumTab, duplicateLaunch = true),
        )
    }

    @Test
    fun `album tab only connects in background`() {
        assertEquals(
            UsbAutoEntryPolicy.Decision.QUIET_CONNECT_ONLY,
            UsbAutoEntryPolicy.decide(tabIndex = albumTab, quietTabIndex = albumTab, duplicateLaunch = false),
        )
    }

    @Test
    fun `device tab opens the monitor page`() {
        assertEquals(
            UsbAutoEntryPolicy.Decision.OPEN_MONITOR,
            UsbAutoEntryPolicy.decide(tabIndex = 0, quietTabIndex = albumTab, duplicateLaunch = false),
        )
    }

    @Test
    fun `remote tab keeps the user where they are and still starts live view`() {
        // 拍摄入口仍允许开始取景。
        assertEquals(
            UsbAutoEntryPolicy.Decision.OPEN_MONITOR,
            UsbAutoEntryPolicy.decide(tabIndex = remoteTab, quietTabIndex = albumTab, duplicateLaunch = false),
        )
    }

    @Test
    fun `settings tab opens the monitor page`() {
        assertEquals(
            UsbAutoEntryPolicy.Decision.OPEN_MONITOR,
            UsbAutoEntryPolicy.decide(tabIndex = 3, quietTabIndex = albumTab, duplicateLaunch = false),
        )
    }

    @Test
    fun `duplicate launch wins over the album guard`() {
        // 两个条件同时成立时，退场优先：不做任何取景/跳页。
        assertEquals(
            UsbAutoEntryPolicy.Decision.FINISH_DUPLICATE,
            UsbAutoEntryPolicy.decide(tabIndex = albumTab, quietTabIndex = albumTab, duplicateLaunch = true),
        )
    }
}
