package com.nikonlink.app.ui.detail

import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.component.NLinkSecondaryButton
import com.nikonlink.app.ui.component.NLinkStatusDot
import com.nikonlink.app.ui.component.NLinkTonalButton
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Immutable
data class CapabilityItemUi(
    val label: String,
    val supported: Boolean?,
)

@Immutable
data class CameraDetailUiState(
    val displayName: String = "Nikon",
    val statusText: String = "未连接",
    val isConnected: Boolean = false,
    val refreshing: Boolean = false,
    val model: String = "—",
    val firmware: String = "—",
    val serial: String = "—",
    val lens: String = "—",
    val shutter: String = "—",
    val battery: String = "—",
    val storage: String = "—",
    val transport: String = "—",
    val frequency: String = "—",
    val ble: String = "—",
    val duration: String = "—",
    val reconnectCount: String = "0 次",
    val firmwareNote: String = "",
    val locationStatusText: String = "",
    val showSyncLocationButton: Boolean = false,
    val syncingLocation: Boolean = false,
    val capabilities: List<CapabilityItemUi> = emptyList(),
    val capabilityNote: String = "",
)

@Composable
fun CameraDetailScreen(
    state: CameraDetailUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCheckFirmware: () -> Unit,
    onOpenOfficialFirmware: () -> Unit,
    onSyncLocation: () -> Unit,
    onCopyInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = NLinkSpacing.space8),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(NLinkSpacing.space48),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(NLinkSpacing.space24),
                    )
                }
                Text(
                    text = "相机详情",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            NLinkActionButton(
                onClick = onRefresh,
                enabled = !state.refreshing,
            ) {
                Text(
                    text = if (state.refreshing) "刷新中…" else "刷新",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = NLinkSpacing.pageMargin,
                vertical = NLinkSpacing.blockGap,
            ),
            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.blockGap),
        ) {
            // Hero Header Card
            item(key = "header") {
                NLinkCard {
                    Text(
                        text = state.displayName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                    NLinkStatusDot(
                        connected = state.isConnected,
                        label = state.statusText,
                        textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 机身与拍摄信息
            item(key = "camera_info") {
                NLinkCard {
                    SectionHeading("机身与拍摄信息")
                    Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                    DetailInfoRow("型号", state.model)
                    DetailInfoRow("固件版本", state.firmware)
                    DetailInfoRow("序列号", state.serial)
                    DetailInfoRow("镜头", state.lens)
                    DetailInfoRow("快门次数", state.shutter)
                    DetailInfoRow("电池电量", state.battery)
                    DetailInfoRow("存储空间", state.storage, isLast = true)
                }
            }

            // 连接通道
            item(key = "connection_info") {
                NLinkCard {
                    SectionHeading("连接通道")
                    Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                    DetailInfoRow("传输方式", state.transport)
                    DetailInfoRow("Wi-Fi 频段", state.frequency)
                    DetailInfoRow("蓝牙信号", state.ble)
                    DetailInfoRow("本次时长", state.duration)
                    DetailInfoRow("重连次数", state.reconnectCount, isLast = true)
                }
            }

            // 固件核对
            item(key = "firmware") {
                NLinkCard {
                    SectionHeading("固件清单核对")
                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                    Text(
                        text = state.firmwareNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                    ) {
                        NLinkTonalButton(
                            onClick = onCheckFirmware,
                            enabled = state.isConnected,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "检查固件",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                        NLinkSecondaryButton(
                            onClick = onOpenOfficialFirmware,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "官方下载中心",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // 位置同步
            item(key = "location") {
                NLinkCard {
                    SectionHeading("位置写入")
                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                    Text(
                        text = state.locationStatusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.showSyncLocationButton) {
                        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                        NLinkSecondaryButton(
                            onClick = onSyncLocation,
                            enabled = state.isConnected && !state.syncingLocation,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (state.syncingLocation) "正在写入位置…" else "立即写入当前位置",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            // 相机能力表（2 列网格）
            item(key = "capabilities") {
                NLinkCard {
                    SectionHeading("相机能力")
                    Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                    val rows = state.capabilities.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                            ) {
                                rowItems.forEach { item ->
                                    val prefix = when (item.supported) {
                                        true -> "✓ "
                                        false -> "— "
                                        null -> "? "
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .background(c.surfaceAlt),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "$prefix${item.label}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (item.supported == true) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                c.textTertiary
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (rowItems.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (state.capabilityNote.isNotBlank()) {
                        Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
                        Text(
                            text = state.capabilityNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = c.textTertiary,
                        )
                    }
                }
            }

            // 复制诊断信息
            item(key = "copy_action") {
                NLinkSecondaryButton(
                    onClick = onCopyInfo,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "复制相机信息（不含 IP / MAC）",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun DetailInfoRow(
    label: String,
    value: String,
    isLast: Boolean = false,
) {
    val c = NLinkTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = NLinkSpacing.space8),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = NLinkSpacing.blockGap),
        )
    }
    if (!isLast) {
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)
    }
}
