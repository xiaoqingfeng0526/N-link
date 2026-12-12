package com.nikonlink.app.ui.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import com.nikonlink.app.shared.ui.glass.UiFlags
import com.nikonlink.app.ui.theme.NLinkSpacing
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R

private data class NLinkNavDestination(
    val labelRes: Int,
    @DrawableRes val iconRes: Int,
    @DrawableRes val selectedIconRes: Int,
    val contentDescription: String,
)

private val NLinkNavDestinations = listOf(
    NLinkNavDestination(
        labelRes = R.string.label_dashboard_text,
        iconRes = R.drawable.ic_nav_home,
        selectedIconRes = R.drawable.ic_nav_home_filled,
        contentDescription = "设备",
    ),
    NLinkNavDestination(
        labelRes = R.string.label_transfer_text,
        iconRes = R.drawable.ic_nav_album,
        selectedIconRes = R.drawable.ic_nav_album_filled,
        contentDescription = "相机照片",
    ),
    NLinkNavDestination(
        labelRes = R.string.label_remote_text,
        iconRes = R.drawable.ic_nav_camera,
        selectedIconRes = R.drawable.ic_nav_camera_filled,
        contentDescription = "拍摄",
    ),
    NLinkNavDestination(
        labelRes = R.string.label_processing_text,
        iconRes = R.drawable.ic_nav_processing,
        selectedIconRes = R.drawable.ic_nav_processing_filled,
        contentDescription = "处理",
    ),
    NLinkNavDestination(
        labelRes = R.string.label_settings_text,
        iconRes = R.drawable.ic_nav_settings,
        selectedIconRes = R.drawable.ic_nav_settings_filled,
        contentDescription = "设置",
    ),
)

/**
 * 底部导航栏（规范 §4.5）：
 * - M3 NavigationBar + NavigationBarItem
 * - 高度 64dp + 系统导航条 insets
 * - 容器 surfaceContainerLow + 顶部 hairline 分隔线
 * - 选中态 primaryContainer 指示器 + onSurface 图标与文字
 * - 5 项（设备 / 相册 / 拍摄 / 处理 / 设置）：每项宽度按屏宽均分，1080px 下约 54–78dp，
 *   扣掉 M3 的 8dp 侧内衬后只剩 38–62dp；`labelSmall`（11sp）下一个汉字约 11dp，
 *   因此标签最多容得下 3 个字——4 字标签在 560dpi 及以上会被省略号截断。
 *   取舍：缩短文案到 2 字（不降字号，字阶必须留在令牌里；换图标解决不了文字溢出）。
 */
@Composable
fun NLinkNavigationBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val glass = glassAppearance()
    val capsule = RoundedCornerShape(NLinkSpacing.space32)
    val treatment = if (glass) Modifier.padding(horizontal = NLinkSpacing.inlineGap, vertical = NLinkSpacing.tightGap)
        .clip(capsule).background(Brush.linearGradient(listOf(colorScheme.surfaceBright.copy(alpha = .92f),
            colorScheme.surfaceVariant.copy(alpha = .67f), colorScheme.surfaceBright.copy(alpha = .86f))))
        .border(Dp.Hairline, colorScheme.outline.copy(alpha = .7f), capsule) else Modifier
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surfaceContainerLow),
    ) {
        if (!glass) HorizontalDivider(
            thickness = Dp.Hairline,
            color = colorScheme.outlineVariant,
        )
        NavigationBar(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding().then(treatment)
                .height(if (glass) NLinkSpacing.space48 + NLinkSpacing.inlineGap else NLinkSpacing.space64),
            containerColor = if (glass) Color.Transparent else colorScheme.surfaceContainerLow,
            contentColor = colorScheme.onSurface,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            NLinkNavDestinations.forEachIndexed { index, dest ->
                val selected = index == selectedIndex
                val label = stringResource(dest.labelRes)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(index) },
                    icon = {
                        Icon(
                            painter = painterResource(
                                if (selected) dest.selectedIconRes else dest.iconRes,
                            ),
                            contentDescription = dest.contentDescription,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colorScheme.onSurface,
                        selectedTextColor = colorScheme.onSurface,
                        indicatorColor = if (glass) colorScheme.surfaceContainerLowest else colorScheme.primaryContainer,
                        unselectedIconColor = colorScheme.onSurfaceVariant,
                        unselectedTextColor = colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}


@Composable
internal fun glassAppearance(): Boolean {
    val context = LocalContext.current
    fun enabled() = UiFlags.glassEnabled(context) && !UiFlags.reduceTransparency(context)
    var glass by remember(context) { mutableStateOf(enabled()) }
    DisposableEffect(context) {
        val token = Any()
        UiFlags.observe(token) { glass = enabled() }
        onDispose { UiFlags.unobserve(token) }
    }
    return glass
}
