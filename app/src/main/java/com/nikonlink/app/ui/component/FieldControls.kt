package com.nikonlink.app.ui.component

import top.yukonga.miuix.kmp.utils.pressSink

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.fieldSky(): Modifier = background(MaterialTheme.colorScheme.background)

@Composable
internal fun Modifier.softPanel(shape: Shape = MaterialTheme.shapes.large): Modifier {
    val surface = MaterialTheme.colorScheme.surfaceContainer
    return clip(shape).background(if (glassAppearance()) surface.copy(alpha = .94f) else surface)
}

/** Animate just the incoming surface. The outgoing tree is disposed immediately. */
@Composable
internal fun Modifier.fieldEnter(enabled:Boolean=true):Modifier {
    if(!enabled)return this
    val phase=remember { Animatable(0f) }
    LaunchedEffect(phase) { phase.animateTo(1f,tween(175)) }
    return graphicsLayer {
        translationY=(1f-phase.value)*9.dp.toPx()
        alpha=.68f+.32f*phase.value
    }
}

@Composable
internal fun FieldIcon(res: Int, label: String, click: () -> Unit, modifier: Modifier = Modifier) {
    val input=remember { MutableInteractionSource() }
    val tap=fieldTap()
    IconButton({tap();click()}, modifier.size(46.dp).pressSink(input),interactionSource=input) {
        Box(Modifier.size(38.dp).softPanel(CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(res), label, Modifier.size(21.dp), MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun FieldSegments(labels: List<String>, selected: Int, modifier: Modifier = Modifier, reselect:Boolean=false, choose: (Int) -> Unit) {
    val s = MaterialTheme.colorScheme
    val tap=fieldTap(FieldTouch.CHOICE)
    val cursor=animateFloatAsState(selected.toFloat(),spring(1f,640f),label="分段选择")
    val thumb=s.surfaceContainerLow
    Row(modifier.clip(CircleShape).background(s.surfaceContainerHighest.copy(alpha=.78f))
        .padding(4.dp).drawBehind {
            val width=size.width/labels.size.coerceAtLeast(1)
            val pos=if(layoutDirection==LayoutDirection.Ltr)cursor.value else labels.lastIndex-cursor.value
            if(selected in labels.indices) drawRoundRect(thumb,Offset(width*pos,0f),Size(width,size.height),
                CornerRadius(size.height/2))
        }.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { i, title ->
            val active = i == selected
            val ink by animateColorAsState(if(active) s.primary else s.onSurfaceVariant, tween(145),label="分段字色")
            Box(Modifier.weight(1f).heightIn(min=38.dp).clip(CircleShape)
                .selectable(active, interactionSource=remember { MutableInteractionSource() },
                    indication=null, role=Role.Tab, onClick={ if (!active || reselect) { tap(); choose(i) } }).padding(horizontal=5.dp),
                contentAlignment = Alignment.Center) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines=1, overflow=TextOverflow.Ellipsis,
                    color=ink)
            }
        }
    }
}

/** Dialog-only. The camera and image canvas never request a hardware blur pass. */
@Composable
internal fun FrostedSheet() {
    val view=androidx.compose.ui.platform.LocalView.current
    val window=(view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return
    val glass=glassAppearance()
    DisposableEffect(window,glass) {
        val applied=glass && com.nikonlink.app.shared.ui.glass.NlGlass.applyBlurBehind(window,view.context)
        onDispose {
            if(applied) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
    }
}
