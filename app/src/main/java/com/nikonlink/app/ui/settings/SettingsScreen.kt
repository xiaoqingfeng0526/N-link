package com.nikonlink.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.ui.component.NLinkListDivider
import com.nikonlink.app.ui.component.NLinkListRow
import com.nikonlink.app.ui.component.NLinkSwitchRow
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    callbacks: SettingsCallbacks,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    val density = LocalDensity.current
    val dockBottomDp = with(density) { state.dockBottomPaddingPx.toDp() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top bar (56dp height + 1dp hairline divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = NLinkSpacing.pageMargin),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.tv_title_text_2),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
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
            verticalArrangement = Arrangement.spacedBy(NLinkSpacing.sectionGap),
        ) {
            // 1. 传输设置
            // 注：下载画质 / 默认保存路径 / 拍完自动下载 三项已迁到「处理」页（出片流水线统一入口），
            // 本页只留「怎么传」的策略，避免同一个设置两处控制。
            item(key = "group_transfer") {
                SettingsGroup(title = stringResource(R.string.txt_传输设置)) {
                    if (state.showRawPair) {
                        NLinkListRow(
                            title = stringResource(R.string.txt_r_a_w_j_p),
                            value = state.rawPairMode,
                            onClick = callbacks.onClickRawPair,
                        )
                        NLinkListDivider()
                    }
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_标记后自动下),
                        subtitle = stringResource(R.string.txt_相册内标记照),
                        checked = state.markAutoDownload,
                        onCheckedChange = callbacks.onToggleMarkAutoDownload,
                    )
                }
            }

            // 2. 取景（USB 提速：取帧节奏从只有 66ms 一档改成用户可选两档）
            item(key = "group_liveview") {
                SettingsGroup(title = stringResource(R.string.txt_取景)) {
                    NLinkSwitchRow(
                        title = "启动时进入拍摄页",
                        subtitle = "从桌面打开应用时直接进入取景",
                        checked = state.startOnShooting,
                        onCheckedChange = callbacks.onToggleStartShooting,
                    )
                    NLinkSwitchRow(
                        title = "USB 连接后打开拍摄页",
                        subtitle = "关闭后只连接相机，保留当前页面",
                        checked = state.usbOpenShooting,
                        onCheckedChange = callbacks.onToggleUsbShooting,
                    )
                    NLinkListRow(
                        title = "USB 下载分块",
                        subtitle = "下一张起生效，实际速度取决于线材和机身",
                        value = "${state.usbChunkMiB} MiB",
                        onClick = callbacks.onClickUsbChunk,
                    )
                    NLinkListRow(
                        title = "取景帧率 · USB 提速",
                        subtitle = stringResource(R.string.txt_取景帧率说明),
                        value = state.liveViewFpsLabel,
                        onClick = callbacks.onClickLiveViewFps,
                    )
                    NLinkListRow(
                        title = "直方图位置",
                        subtitle = "直接拖动图表，横竖屏分别记忆；长按切换亮度 / RGB",
                        value = state.histogramCorner,
                        onClick = callbacks.onClickHistogramCorner,
                    )
                }
            }

            // 3. 位置与隐私
            item(key = "group_location") {
                SettingsGroup(title = stringResource(R.string.txt_位置与隐私)) {
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_向相机发送位置),
                        subtitle = stringResource(R.string.txt_向相机发送位置说明),
                        statusText = state.cameraLocationStatusText,
                        onStatusClick = callbacks.onClickCameraLocationStatus,
                        checked = state.cameraLocationEnabled,
                        onCheckedChange = callbacks.onToggleCameraLocation,
                    )
                    NLinkListDivider()
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_分享保留_g),
                        subtitle = stringResource(R.string.txt_关闭时分享副),
                        checked = state.shareKeepGps,
                        onCheckedChange = callbacks.onToggleShareKeepGps,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_两个位置选项的区别),
                        onClick = callbacks.onClickGpsExplainer,
                    )
                }
            }

            // 4. 相机设置
            item(key = "group_camera") {
                SettingsGroup(title = stringResource(R.string.txt_相机设置)) {
                    NLinkListRow(
                        title = stringResource(R.string.txt_连接偏好),
                        value = state.connectionPreference,
                        onClick = callbacks.onClickConnPref,
                    )
                    NLinkListDivider()
                    // 相机断电后的待机等待上限（默认 10 分钟）
                    NLinkListRow(
                        title = stringResource(R.string.txt_相机待机等待),
                        subtitle = stringResource(R.string.txt_相机待机等待说明),
                        value = state.standbyTimeout,
                        onClick = callbacks.onClickStandbyTimeout,
                    )
                    NLinkListDivider()
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_5_g_hz频),
                        subtitle = stringResource(R.string.txt_双频相机_a),
                        checked = state.preferWifi5GHz,
                        onCheckedChange = callbacks.onToggleWifi5G,
                    )
                    NLinkListDivider()
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_v22连),
                        subtitle = stringResource(R.string.txt_热点地址自动),
                        checked = state.conn22Enabled,
                        onCheckedChange = callbacks.onToggleConn22,
                    )
                    NLinkListDivider()
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_液态玻璃视觉),
                        subtitle = "圆角底栏和半透明卡片，开启降低透明度时使用实色",
                        checked = state.glassEnabled,
                        onCheckedChange = callbacks.onToggleGlass,
                    )
                    NLinkListDivider()
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_降低透明度),
                        subtitle = stringResource(R.string.txt_文字与背景对),
                        checked = state.reduceTransparency,
                        onCheckedChange = callbacks.onToggleReduceTransparency,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_连接诊断),
                        value = stringResource(R.string.tv_conn_diag_value_text),
                        onClick = callbacks.onClickConnDiag,
                    )
                    if (com.nikonlink.app.BuildConfig.BUILD_TYPE == "preview") {
                        NLinkListDivider()
                        NLinkSwitchRow(
                            title = "USB 详细调试 · 3 分钟",
                            subtitle = "额外记录普通 PTP 耗时并开启本机调试日志。关闭时仍可在拍摄页保存最近30秒摘要。",
                            checked = state.detailedUsb,
                            onCheckedChange = callbacks.onToggleDetailedUsb,
                        )
                    }
                    if (state.showLabs) {
                        NLinkListDivider()
                        NLinkListRow(
                            title = stringResource(R.string.txt_开发选项),
                            subtitle = stringResource(R.string.txt_回退闸门),
                            onClick = callbacks.onClickLabs,
                        )
                    }
                }
            }

            // 5. 通用设置
            item(key = "group_general") {
                SettingsGroup(title = stringResource(R.string.txt_通用设置)) {
                    NLinkSwitchRow(
                        title = stringResource(R.string.txt_后台运行),
                        subtitle = stringResource(R.string.txt_后台运行说明),
                        checked = state.backgroundRunAllowed,
                        onCheckedChange = callbacks.onToggleBackgroundRun,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_深浅色模式),
                        value = state.themeLabel,
                        onClick = callbacks.onClickTheme,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_清除缓存),
                        value = state.cacheSizeText,
                        onClick = callbacks.onClickClearCache,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_导出日志),
                        onClick = callbacks.onClickExportLog,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_检查更新),
                        value = state.updateValueText,
                        valueColor = if (state.updateHighlight) c.stateSuccess else c.textTertiary,
                        enabled = !state.updateChecking,
                        onClick = callbacks.onClickCheckUpdate,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_关于应用),
                        onClick = callbacks.onClickAbout,
                    )
                }
            }

            // 6. 帮助与反馈
            item(key = "group_help") {
                SettingsGroup(title = stringResource(R.string.txt_帮助与反馈)) {
                    NLinkListRow(
                        title = stringResource(R.string.txt_使用教程),
                        onClick = callbacks.onClickTutorial,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_常见问题),
                        onClick = callbacks.onClickFaq,
                    )
                    NLinkListDivider()
                    NLinkListRow(
                        title = stringResource(R.string.txt_意见反馈),
                        onClick = callbacks.onClickFeedback,
                    )
                }
            }
        }
    }
}
