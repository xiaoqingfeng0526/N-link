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
fun WifiApPanel(
    apWifiStateText: String,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    var guideExpanded by rememberSaveable { mutableStateOf(false) }

    NLinkCard(modifier = modifier) {
        Text(
            text = "WiFi AP 相机热点直连",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (apWifiStateText.isNotBlank()) {
            Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
            Text(
                text = apWifiStateText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                text = "WiFi AP 连接教程",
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
                text = "1. 在相机网络菜单开启 Wi-Fi 热点（连接至智能设备 / Wi-Fi 连接）。\n" +
                    "2. 点击下方「连接相机 Wi-Fi」连上相机热点（密码见相机屏幕）。\n" +
                    "3. 连上热点后点击「连接相机」，在相机配对画面按 OK 确认。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
