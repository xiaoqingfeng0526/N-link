package com.nikonlink.app.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.component.NLinkCard
import com.nikonlink.app.ui.component.NLinkStatusDot
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun DeviceCard(
    state: DashboardUiState,
    onClickCard: () -> Unit,
    onClickDisconnect: () -> Unit,
    onClickCameraDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    Surface(
        onClick = onClickCard,
        shape = MaterialTheme.shapes.medium,
        color = c.cardInverse,
        contentColor = c.onInverse,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(NLinkSpacing.space20),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NLinkStatusDot(
                        connected = state.isConnected,
                        label = state.connectionBadgeText,
                        textColor = if (state.isConnected) c.accent else c.onInverseVariant,
                    )
                    if (state.isLoading) {
                        Spacer(modifier = Modifier.width(NLinkSpacing.inlineGap))
                        CircularProgressIndicator(
                            modifier = Modifier.size(NLinkSpacing.space16),
                            strokeWidth = NLinkSpacing.space2,
                            color = c.onInverseVariant,
                        )
                    }
                }
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onInverseVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))

            Text(
                text = state.cameraName,
                style = MaterialTheme.typography.headlineSmall,
                color = c.onInverse,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (state.isConnected || state.showCameraDetailButton) {
                Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap),
                ) {
                    if (state.showCameraDetailButton) {
                        OutlinedButton(
                            onClick = onClickCameraDetail,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, c.onInverseVariant),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onInverse),
                            contentPadding = PaddingValues(horizontal = NLinkSpacing.space12, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(NLinkSpacing.space40),
                        ) {
                            Text(
                                text = "更多相机信息",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                    if (state.isConnected) {
                        OutlinedButton(
                            onClick = onClickDisconnect,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, c.onInverseVariant),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onInverse),
                            contentPadding = PaddingValues(horizontal = NLinkSpacing.space12, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(NLinkSpacing.space40),
                        ) {
                            Text(
                                text = "断开连接",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ParamTilesGrid(
    params: ParamTilesState,
    onClickShutter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap),
        ) {
            ParamTile(
                label = "快门次数",
                value = params.shutterValue,
                subtitle = params.shutterSub,
                onClick = if (params.shutterClickable) onClickShutter else null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ParamTile(
                label = "镜头",
                value = params.lensValue,
                subtitle = params.lensSub,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap),
        ) {
            ParamTile(
                label = "电池电量",
                value = params.batteryValue,
                subtitle = null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ParamTile(
                label = "存储卡",
                value = params.storageValue,
                subtitle = params.storageSub,
                progress = params.storageProgress,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun ParamTile(
    label: String,
    value: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = NLinkTheme.colors
    NLinkCard(
        modifier = modifier.then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        ),
        contentPadding = PaddingValues(NLinkSpacing.rowGap),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (progress != null) {
            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(NLinkSpacing.space4),
                color = MaterialTheme.colorScheme.primary,
                trackColor = c.surfaceSunken,
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = c.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
