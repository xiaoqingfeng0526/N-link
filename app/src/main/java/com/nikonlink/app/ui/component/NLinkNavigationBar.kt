package com.nikonlink.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nikonlink.app.R
import com.nikonlink.app.StudioRoute
import com.nikonlink.app.shared.ui.glass.UiFlags

private val dock = listOf(
    Triple(StudioRoute.GALLERY, "图库", R.drawable.ic_nav_album),
    Triple(StudioRoute.CAMERA, "拍摄", R.drawable.ic_nav_camera_filled),
    Triple(StudioRoute.AUTO, "自动出片", R.drawable.ic_nav_processing),
)

@Composable
fun NLinkNavigationBar(selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val rail = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val scheme = MaterialTheme.colorScheme
    val base = modifier.background(scheme.surfaceContainerLow)
    @Composable fun entry(index: Int, slot: Modifier) {
        val (route, label, icon) = dock[index]
        val active = route.id == selectedIndex
        val camera = route == StudioRoute.CAMERA
        Column(slot.selectable(active, role = Role.Tab, onClick = { onSelect(route.id) }),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val background = when {
                camera -> scheme.primary
                active -> scheme.primaryContainer
                else -> androidx.compose.ui.graphics.Color.Transparent
            }
            Box(Modifier.size(if (camera) 36.dp else 56.dp, if (camera) 36.dp else 30.dp)
                .clip(if (camera) CircleShape else RoundedCornerShape(16.dp)).background(background),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(24.dp),
                    if (camera) scheme.onPrimary else scheme.onSurface)
            }
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                color = if (active) scheme.onSurface else scheme.onSurfaceVariant)
        }
    }
    if (rail) Column(base.width(76.dp).fillMaxHeight()) {
        dock.indices.forEach { entry(it, Modifier.fillMaxWidth().weight(1f)) }
    } else Row(base.fillMaxWidth().height(64.dp)) {
        dock.indices.forEach { entry(it, Modifier.fillMaxHeight().weight(1f)) }
    }
}

@Composable
internal fun glassAppearance(): Boolean = com.nikonlink.app.ui.theme.LocalPanelGlass.current

@Composable
internal fun observePanelAppearance(): Boolean {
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
