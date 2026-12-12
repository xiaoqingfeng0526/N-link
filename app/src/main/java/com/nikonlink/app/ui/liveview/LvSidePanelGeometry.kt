package com.nikonlink.app.ui.liveview

/**
 * 横屏侧边栏几何计算（纯函数，无 Compose 依赖，可单测）。
 *
 * 为什么不能写死宽度：规格里「387 px」是小米 15 Ultra（2400×1080）**3:2 画幅**的实测黑边值，
 * 换屏幕或换相机画幅（3:2 / 4:3 / 16:9 …）就变了。所以每次布局都按运行期约束重算。
 */

/**
 * 首帧到达前的画面宽高比占位值（相机默认画幅 3:2）。
 * 只用于「还没有任何一帧」的那一小段时间，帧一到就换成实际帧的比例。
 */
internal const val LvFrameAspectFallback = 1.5f

/** 横屏侧边栏几何结果，长度单位都是 px。 */
internal data class LvSidePanelMetrics(
    val blackBarPx: Float,
    val panelPx: Float,
    val overlay: Boolean,
)

/**
 * 画面 fitCenter（不裁切）铺满高度后，两侧黑边各有多宽，以及侧边栏该多宽。
 *
 * ```
 * pictureW = min(screenW, screenH × frameAspect)
 * blackBar = (screenW − pictureW) / 2
 * panel    = blackBar                        // 落在黑边里，绝不压画面
 * ```
 * 黑边窄于 [minPanelWidthPx] 时改为覆盖式（`overlay = true`）：面板宽度取
 * `min(overlayWidthPx, screenW)`，浮在画面上（规格 §3 允许的例外，需带压暗遮罩）。
 */
internal fun lvLandscapePanelMetrics(
    screenWidthPx: Float,
    screenHeightPx: Float,
    frameAspect: Float,
    minPanelWidthPx: Float,
    overlayWidthPx: Float,
): LvSidePanelMetrics {
    if (screenWidthPx <= 0f || screenHeightPx <= 0f ||
        !screenWidthPx.isFinite() || !screenHeightPx.isFinite()
    ) {
        // 无界约束（例如被放进可滚动容器）不产出面板，免得算出 Infinity 宽度在测量阶段崩。
        return LvSidePanelMetrics(blackBarPx = 0f, panelPx = 0f, overlay = false)
    }
    val aspect =
        if (frameAspect.isFinite() && frameAspect > 0f) frameAspect else LvFrameAspectFallback
    val pictureWidth = (screenHeightPx * aspect).coerceAtMost(screenWidthPx)
    val blackBar = ((screenWidthPx - pictureWidth) / 2f).coerceAtLeast(0f)
    return if (blackBar >= minPanelWidthPx) {
        LvSidePanelMetrics(blackBarPx = blackBar, panelPx = blackBar, overlay = false)
    } else {
        LvSidePanelMetrics(
            blackBarPx = blackBar,
            panelPx = overlayWidthPx.coerceAtMost(screenWidthPx),
            overlay = true,
        )
    }
}
