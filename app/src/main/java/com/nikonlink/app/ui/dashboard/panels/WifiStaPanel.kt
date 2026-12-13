package com.nikonlink.app.ui.dashboard.panels

import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.component.NLinkChip
import com.nikonlink.app.ui.component.NLinkSecondaryButton
import com.nikonlink.app.ui.component.NLinkTonalButton
import com.nikonlink.app.ui.dashboard.DashboardUiState
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun WifiStaPanel(
    state: DashboardUiState,
    onSelectArch: (isFtp: Boolean) -> Unit,
    onSelectSubMode: (isPhoneHotspot: Boolean) -> Unit,
    onClickHostRegister: () -> Unit,
    onClickClearHostReg: () -> Unit,
    onClickFtpToggle: () -> Unit,
    onClickClearFtpHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    var guideExpanded by rememberSaveable { mutableStateOf(false) }

    NLinkCard(modifier = modifier) {
        // Architecture switcher: PTP/IP 直连 vs FTP 推送收图
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !state.staIsFtpArch,
                onClick = { onSelectArch(false) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary,
                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                    activeBorderColor = c.borderStrong,
                    inactiveContainerColor = c.surfaceAlt,
                    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    inactiveBorderColor = c.borderHairline,
                ),
                icon = {},
                label = {
                    Text(
                        text = "PTP/IP 直连",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                },
            )
            SegmentedButton(
                selected = state.staIsFtpArch,
                onClick = { onSelectArch(true) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary,
                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                    activeBorderColor = c.borderStrong,
                    inactiveContainerColor = c.surfaceAlt,
                    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    inactiveBorderColor = c.borderHairline,
                ),
                icon = {},
                label = {
                    Text(
                        text = "FTP 推送收图",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                },
            )
        }

        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))

        if (!state.staIsFtpArch) {
            // Sub-mode chips: 同一路由器 vs 手机热点
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
            ) {
                NLinkChip(
                    label = "同一路由器",
                    selected = !state.staIsPhoneHotspot,
                    onClick = { onSelectSubMode(false) },
                )
                NLinkChip(
                    label = "连接手机热点",
                    selected = state.staIsPhoneHotspot,
                    onClick = { onSelectSubMode(true) },
                )
            }

            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))

            if (state.staHostRegNeeded) {
                NLinkTonalButton(
                    onClick = onClickHostRegister,
                    enabled = !state.staHostRegRunning,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.staHostRegRunning) "正在注册主机…" else "STA 主机注册（首次必需）",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                NLinkSecondaryButton(
                    onClick = onClickHostRegister,
                    enabled = !state.staHostRegRunning,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.staHostRegRunning) "正在注册主机…" else "STA 主机注册",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            if (!state.staHostRegStatusText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(c.surfaceAlt)
                        .clickable(enabled = !state.staHostRegRunning, onClick = onClickClearHostReg)
                        .padding(NLinkSpacing.rowGap),
                ) {
                    Text(
                        text = state.staHostRegStatusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            // FTP Push Server section
            val ftp = state.ftp
            Text(
                text = ftp.stateText,
                style = MaterialTheme.typography.titleMedium,
                color = if (ftp.isListening) c.stateSuccess else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
            Text(
                text = ftp.endpointText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(c.surfaceAlt)
                    .padding(NLinkSpacing.rowGap),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "用户名：${ftp.user}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "密码：${ftp.password}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!ftp.hintText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                Text(
                    text = ftp.hintText,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textTertiary,
                )
            }
            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
            NLinkTonalButton(
                onClick = onClickFtpToggle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = ftp.buttonLabel,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            if (!ftp.statsText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = ftp.statsText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NLinkActionButton(
                        onClick = onClickClearFtpHistory,
                        contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp),
                    ) {
                        Text(
                            text = "清空记录",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                ftp.logs.forEach { log ->
                    Text(
                        text = log.text,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (log.savedOk) MaterialTheme.colorScheme.onSurfaceVariant else c.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = NLinkSpacing.tightGap),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)
        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { guideExpanded = !guideExpanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state.staIsFtpArch) "FTP 推送教程" else "WiFi STA 连接教程",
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
                text = if (state.staIsFtpArch) {
                    "1. 相机菜单 →「连接到 FTP 服务器」→ 按上方地址/端口/用户名/密码配置，登录方式选「被动（PASV）」。\n" +
                        "2. 点击「启动 FTP 服务器」并保持本页开启，收到的照片自动保存到设置中的默认路径。"
                } else {
                    "1. 相机菜单进入「Wi-Fi 连接（STA mode）」连上路由器或手机热点，停在「正在等待连接」。\n" +
                        "2. 首次使用先点「STA 主机注册」，相机屏幕按 OK 完成信任登记。\n" +
                        "3. 点击「连接相机」自动搜索并接续；扫不到时点「手动输入相机 IP」。"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
