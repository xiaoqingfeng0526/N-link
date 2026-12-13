package com.nikonlink.app.ui.support

import com.nikonlink.app.ui.component.NLinkActionButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.ui.component.NLinkSecondaryButton
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun SupportScreen(
    onBack: () -> Unit,
    onZoomQr: () -> Unit,
    onSaveQr: () -> Unit,
    onShareQr: () -> Unit,
    onOpenGithub: () -> Unit,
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
        ) {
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
                text = stringResource(R.string.txt_支持开发),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderHairline)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = NLinkSpacing.space24,
                    vertical = NLinkSpacing.space24,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.txt_n_link),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(NLinkSpacing.rowGap))
            Text(
                text = stringResource(R.string.txt_连接传输),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(NLinkSpacing.sectionGap))

            // QR Card: always pure white surface so scanning contrast holds in dark mode
            Surface(
                shape = MaterialTheme.shapes.large,
                color = Color.White,
                shadowElevation = NLinkSpacing.space2,
                modifier = Modifier.width(260.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(NLinkSpacing.blockGap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_donate_wechat_qr),
                        contentDescription = "微信收款二维码",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(228.dp),
                    )
                    Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))
                    Text(
                        text = stringResource(R.string.txt_微信扫码),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF555B65),
                    )
                }
            }

            Spacer(modifier = Modifier.height(NLinkSpacing.blockGap))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.inlineGap, Alignment.CenterHorizontally),
            ) {
                NLinkSecondaryButton(
                    onClick = onZoomQr,
                    contentPadding = PaddingValues(horizontal = NLinkSpacing.space16, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_zoom_qr_text),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                NLinkSecondaryButton(
                    onClick = onSaveQr,
                    contentPadding = PaddingValues(horizontal = NLinkSpacing.space16, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_save_qr_text),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                NLinkSecondaryButton(
                    onClick = onShareQr,
                    contentPadding = PaddingValues(horizontal = NLinkSpacing.space16, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_share_qr_text),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Spacer(modifier = Modifier.height(NLinkSpacing.space20))

            Text(
                text = stringResource(R.string.txt_打赏完全自愿),
                style = MaterialTheme.typography.labelMedium,
                color = c.textTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(NLinkSpacing.inlineGap))

            NLinkActionButton(onClick = onOpenGithub) {
                Text(
                    text = stringResource(R.string.btn_github_text),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
