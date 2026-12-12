package com.nikonlink.app.device.usb

/**
 * USB 相机上电（`USB_DEVICE_ATTACHED`）后的自动入场决策。
 *
 * 纯函数、无 Android 依赖，只回答一个问题：**这次上电该不该把用户送到「拍摄」页**。
 * 具体动作（跳 tab / 开始取景 / 起 StandbyActivity）留给调用方。
 *
 * 三种结论：
 * - [Decision.FINISH_DUPLICATE]：栈上已经有 MainActivity 了。`MainActivity` 是 `singleTop`，
 *   只有它自己就在栈顶时才会走 `onNewIntent`；否则系统会**再起一个实例盖在栈顶**。
 *   预览 / 分享 / 全屏监看 / 机身详情这些页面都处在这种情形下 —— 那时唯一正确的动作是
 *   让这个新实例当场退场（后台连接不依赖 Activity，照旧进行），不要去抢用户的屏。
 * - [Decision.QUIET_CONNECT_ONLY]：用户正停在「相册」tab（图库、多选、传输队列都在这一页）。
 *   此时只做后台连接，不跳页、不取景。
 * - [Decision.OPEN_MONITOR]：其余情况（设备 / 拍摄 / 设置 tab，或刚从桌面点进来）——
 *   按「插上相机就能当监视器用」的意图切到「拍摄」页并自动开始取景。
 */
internal object UsbAutoEntryPolicy {

    enum class Decision { FINISH_DUPLICATE, QUIET_CONNECT_ONLY, OPEN_MONITOR }

    /**
     * @param tabIndex       当前 MainActivity 选中的 tab
     * @param quietTabIndex  「相册」tab 的下标（调用方传 `MainActivity.TAB_ALBUM`，避免本文件依赖 UI 层）
     * @param duplicateLaunch 本次是否在**已有实例**的情况下又新建了 MainActivity
     */
    fun decide(tabIndex: Int, quietTabIndex: Int, duplicateLaunch: Boolean): Decision = when {
        duplicateLaunch -> Decision.FINISH_DUPLICATE
        tabIndex == quietTabIndex -> Decision.QUIET_CONNECT_ONLY
        else -> Decision.OPEN_MONITOR
    }
}
