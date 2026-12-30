package com.nikonlink.app.ui.preview

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.PreviewZoomImageView
import com.nikonlink.app.ui.theme.NLinkSpacing
import kotlinx.coroutines.flow.distinctUntilChanged

@Immutable
data class PreviewPageUi(
    val handle: Int,
    val fileName: String,
    val bitmap: Bitmap? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
)

@Immutable
data class PreviewUiState(
    val pages: List<PreviewPageUi> = emptyList(),
    val currentIndex: Int = 0,
    val fileName: String = "",
    val pageCounterText: String = "",
    val isMarked: Boolean = false,
    val downloadLabel: String = "下载",
    val downloadCompleted: Boolean = false,
    val downloadInProgress: Boolean = false,
    val downloadProgress: Float? = null,
)

private val PreviewScrim = Color(0x99000000)

@Composable
fun PreviewScreen(
    state: PreviewUiState,
    onPageChanged: (Int) -> Unit,
    onRequestLoadPage: (Int) -> Unit,
    onZoomViewBound: (Int, PreviewZoomImageView?) -> Unit,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onToggleMark: () -> Unit,
    onDownload: () -> Unit,
    onShowExif: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageCount = state.pages.size
    if (pageCount == 0) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
        )
        return
    }

    val safeInitial = state.currentIndex.coerceIn(0, pageCount - 1)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { pageCount })
    var isCurrentZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page ->
                isCurrentZoomed = false
                onPageChanged(page)
            }
    }

    LaunchedEffect(state.currentIndex, pageCount) {
        val target = state.currentIndex.coerceIn(0, pageCount - 1)
        if (pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = !isCurrentZoomed,
            key = { index -> state.pages.getOrNull(index)?.handle ?: index },
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            val page = state.pages.getOrNull(pageIndex)
            LaunchedEffect(page?.handle) {
                onRequestLoadPage(pageIndex)
            }

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                // Spec §6.3: PreviewZoomImageView (303 lines, pinch/pan/double-tap nested scroll state machine)
                // is intentionally wrapped via AndroidView rather than rewritten in P2.
                AndroidView(
                    factory = { ctx ->
                        PreviewZoomImageView(ctx).apply {
                            contentDescription = "影像预览（双指捏合缩放）"
                            onZoomChanged = { zoomed ->
                                if (pagerState.currentPage == pageIndex) {
                                    isCurrentZoomed = zoomed
                                }
                            }
                        }
                    },
                    update = { view ->
                        onZoomViewBound(pageIndex, view)
                        view.onZoomChanged = { zoomed ->
                            if (pagerState.currentPage == pageIndex) {
                                isCurrentZoomed = zoomed
                            }
                        }
                        if (page?.bitmap != null) {
                            view.setImageBitmap(page.bitmap)
                        } else {
                            view.setImageBitmap(null)
                        }
                    },
                    onRelease = {
                        onZoomViewBound(pageIndex, null)
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                if (page?.loading == true) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = NLinkSpacing.space2,
                        modifier = Modifier.size(NLinkSpacing.space32),
                    )
                } else if (page?.failed == true) {
                    Text(
                        text = "预览加载失败",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                }
            }
        }

        // Top Bar (translucent scrim over pure black photo canvas)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(PreviewScrim)
                .statusBarsPadding()
                .height(56.dp)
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
                    tint = Color.White,
                    modifier = Modifier.size(NLinkSpacing.space24),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.pageCounterText,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.75f),
                )
            }
            IconButton(
                onClick = onMore,
                modifier = Modifier.size(NLinkSpacing.space48),
            ) {
                Text(
                    text = "⋮",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
            }
        }

        // Bottom Action Bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(PreviewScrim)
                .navigationBarsPadding(),
        ) {
            if (state.downloadInProgress) {
                val p = state.downloadProgress
                if (p != null) {
                    LinearProgressIndicator(
                        progress = { p.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(NLinkSpacing.space2),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.25f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(NLinkSpacing.space2),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.25f),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(NLinkSpacing.space64)
                    .padding(horizontal = NLinkSpacing.space8),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PreviewActionItem(
                    iconRes = R.drawable.ic_star,
                    label = if (state.isMarked) "已标记" else "标记",
                    alpha = if (state.isMarked) 1f else 0.65f,
                    onClick = onToggleMark,
                    modifier = Modifier.weight(1f),
                )
                PreviewActionItem(
                    iconRes = if (state.downloadCompleted) R.drawable.ic_check else R.drawable.ic_download,
                    label = state.downloadLabel,
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                )
                PreviewActionItem(
                    iconRes = R.drawable.ic_info,
                    label = "信息",
                    onClick = onShowExif,
                    modifier = Modifier.weight(1f),
                )
                PreviewActionItem(
                    iconRes = R.drawable.ic_share,
                    label = "分享",
                    onClick = onShare,
                    modifier = Modifier.weight(1f),
                )
                PreviewActionItem(
                    iconRes = R.drawable.ic_delete,
                    label = "删除",
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PreviewActionItem(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = NLinkSpacing.space8)
            .alpha(alpha),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(NLinkSpacing.space24),
        )
        Spacer(modifier = Modifier.height(NLinkSpacing.tightGap))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
