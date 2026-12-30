package com.nikonlink.app.ui.dashboard.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun UsbPanel(
    usbStatusText: String,
    usbErrorText: String?,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    var guideExpanded by rememberSaveable { mutableStateOf(false) }

    NLinkCard(modifier = modifier) {
        Text(
            text = "USB 有线直连",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
        Text(
            text = usbStatusText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!usbErrorText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
            Text(
                text = usbErrorText,
                style = MaterialTheme.typography.labelMedium,
                color = c.stateDanger,
            )
        }
        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { guideExpanded = !guideExpanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "USB 连接教程",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (guideExpanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = c.textTertiary,
            )
        }
        if (guideExpanded) {
            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
            Text(
                text = "1. 使用支持数据传输的 C to C 数据线连接手机与相机。\n" +
                    "2. 相机菜单中将 USB 模式设为 MTP/PTP 并保持开机。\n" +
                    "3. 在系统弹窗中允许 N-Link 访问 USB 设备，点击「连接相机」。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
