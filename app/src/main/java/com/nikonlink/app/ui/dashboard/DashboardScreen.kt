package com.nikonlink.app.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.component.NLinkPrimaryButton
import com.nikonlink.app.ui.component.NLinkSecondaryButton
import com.nikonlink.app.ui.dashboard.panels.RecentDeviceItem
import com.nikonlink.app.ui.dashboard.panels.UsbPanel
import com.nikonlink.app.ui.dashboard.panels.WifiApPanel
import com.nikonlink.app.ui.dashboard.panels.WifiCandidateItem
import com.nikonlink.app.ui.dashboard.panels.WifiStaPanel
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun DashboardScreen(
    state: DashboardUiState,
    callbacks: DashboardCallbacks,
    modifier: Modifier = Modifier,
    intakeOnly: Boolean = false,
    onIntake: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit = {},
) {
    val c = NLinkTheme.colors
    val density = LocalDensity.current
    val dockBottomDp = with(density) { state.dockBottomPaddingPx.toDp() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top bar (56dp + 1dp hairline divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = NLinkSpacing.pageMargin),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "连接设备",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("关闭") }
            IconButton(
                onClick = callbacks.onOpenSettings,
                modifier = Modifier.size(NLinkSpacing.space48),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_nav_settings),
                    contentDescription = "设置",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(NLinkSpacing.space24),
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = NLinkSpacing.pageMargin,
                end = NLinkSpacing.pageMargin,
                top = NLinkSpacing.blockGap,
                bottom = dockBottomDp + NLinkSpacing.sectionGap,
            ),
            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.blockGap),
        ) {
            // 1. Hero Device Card
            item(key = "device_card") {
                DeviceCard(
                    state = state,
                    onClickCard = callbacks.onClickDeviceCard,
                    onClickDisconnect = callbacks.onClickDisconnect,
                    onClickCameraDetail = callbacks.onClickCameraDetail,
                )
            }

            // 2. Mode Segmented Tabs (WiFi AP / WiFi STA / USB)
            item(key = "mode_tabs") {
                ConnectModeTabs(
                    selectedMode = state.mode,
                    onSelectMode = callbacks.onSelectMode,
                )
            }

            if (onIntake != null && (state.mode == DashboardMode.USB || intakeOnly)) {
                item(key = "usb_intake_mode") {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("USB 仅联机收片",style=MaterialTheme.typography.titleMedium)
                            Text(if(intakeOnly) "已关闭手机监看。出片效果在「自动出片」设置。"
                                else "用相机取景和拍摄，手机只收新片",
                                style=MaterialTheme.typography.bodySmall)
                        }
                        androidx.compose.material3.Switch(intakeOnly, onIntake)
                    }
                }
            }

            // 3. Action Buttons Row (mode-specific secondary + primary Connect CTA)
            if (state.showActionRow) {
                item(key = "action_row") {
                    NLinkCard(contentPadding = PaddingValues(NLinkSpacing.space8)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (state.showApWifiButton) {
                                NLinkSecondaryButton(
                                    onClick = callbacks.onClickApWifiConnect,
                                    contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.btn_ap_wifi_connect_text),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (state.showStaManualIpButton) {
                                NLinkSecondaryButton(
                                    onClick = callbacks.onClickStaManualIp,
                                    contentPadding = PaddingValues(horizontal = NLinkSpacing.space8, vertical = 0.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.btn_sta_manual_ip_text),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            NLinkPrimaryButton(
                                onClick = callbacks.onClickConnect,
                                contentPadding = PaddingValues(horizontal = NLinkSpacing.space12, vertical = 0.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_mode_connect_text),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // 4. Cancel Connect Button
            if (state.showCancelConnectButton) {
                item(key = "cancel_connect") {
                    NLinkSecondaryButton(
                        onClick = callbacks.onClickCancelConnect,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.btn_cancel_connect_text),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            // 5. STA Recent Devices & Discovered WiFi Cameras (STA + PTP/IP only)
            if (state.showStaLists) {
                if (state.recentDevices.isNotEmpty()) {
                    item(key = "sta_recent") {
                        NLinkCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = callbacks.onToggleRecentExpanded),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "最近连接设备",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (state.recentExpanded) "收起" else "展开",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = c.textTertiary,
                                )
                            }
                            if (state.recentExpanded) {
                                Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                                Column(verticalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                                    state.recentDevices.forEach { dev ->
                                        RecentDeviceItem(
                                            item = dev,
                                            onClick = { callbacks.onClickRecentDevice(dev.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "sta_discovered") {
                    NLinkCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "已发现相机",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (state.isWifiScanning) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(NLinkSpacing.space16),
                                        strokeWidth = NLinkSpacing.space2,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(modifier = Modifier.width(NLinkSpacing.inlineGap))
                                    Text(
                                        text = "搜索中…",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = c.textTertiary,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                        if (state.wifiCandidates.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                                state.wifiCandidates.forEach { cand ->
                                    WifiCandidateItem(
                                        item = cand,
                                        onClick = { callbacks.onClickWifiCandidate(cand.key) },
                                    )
                                }
                            }
                        } else if (!state.wifiEmptyHint.isNullOrBlank()) {
                            Text(
                                text = state.wifiEmptyHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.textTertiary,
                            )
                        }
                    }
                }
            }

            // 6. Active Mode Panel
            item(key = "mode_panel") {
                when (state.mode) {
                    DashboardMode.WIFI_AP -> WifiApPanel(apWifiStateText = state.apWifiStateText)
                    DashboardMode.WIFI_STA -> WifiStaPanel(
                        state = state,
                        onSelectArch = callbacks.onSelectStaArch,
                        onSelectSubMode = callbacks.onSelectStaSubMode,
                        onClickHostRegister = callbacks.onClickStaHostRegister,
                        onClickClearHostReg = callbacks.onClickClearHostReg,
                        onClickFtpToggle = callbacks.onClickFtpToggle,
                        onClickClearFtpHistory = callbacks.onClickClearFtpHistory,
                    )
                    DashboardMode.USB -> UsbPanel(
                        usbStatusText = state.usbStatusText,
                        usbErrorText = state.usbErrorText,
                    )
                }
            }

            // 7. Camera Parameter Tiles (2x2 Grid)
            if(!intakeOnly) item(key = "param_tiles") {
                ParamTilesGrid(
                    params = state.params,
                    onClickShutter = callbacks.onClickShutterTile,
                )
            }
        }
    }
}
