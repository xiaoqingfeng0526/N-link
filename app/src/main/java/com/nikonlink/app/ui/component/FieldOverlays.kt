package com.nikonlink.app.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import top.yukonga.miuix.kmp.basic.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider as MiPosition
import top.yukonga.miuix.kmp.basic.Surface as MiSurface

/** A drawer remains mounted until the animation completes. All exits use a single
 * deferred action. Back, a swipe or an outside tap run only the cancel path. */
@Composable
internal fun FieldSettingsDrawer(
    onDismissRequest:()->Unit,
    maxWidth:Dp=640.dp,
    canDismiss:Boolean=true,
    scrollContent:Boolean=true,
    heightFraction:Float=.82f,
    window:@Composable (cancel:()->Unit,body:@Composable ()->Unit)->Unit = { cancel,body ->
        Dialog(onDismissRequest=cancel,properties=DialogProperties(
            usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnClickOutside=false
        )) {
            val modalWindow=(LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { modalWindow?.setDimAmount(0f) }
            body()
        }
    },
    content:@Composable (finish:(()->Unit)->Unit)->Unit,
) {
    var retired by remember { mutableStateOf(false) }
    if(retired)return
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val currentCancel by rememberUpdatedState(onDismissRequest)
    val allowCancel by rememberUpdatedState(canDismiss)
    val finish:(()->Unit)->Unit=remember { { action -> if(pending==null)pending=action } }
    val cancel:()->Unit=remember { { if(allowCancel)finish { currentCancel() } } }
    val reveal=remember { Animatable(0f) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val exiting=pending!=null
    LaunchedEffect(exiting) {
        val action=pending
        reveal.animateTo(if(exiting)0f else 1f,tween(if(exiting)205 else 265))
        if(action!=null && pending===action) {
            retired=true
            action()
        }
    }
    val limitWidth=maxWidth
    window(cancel) {
        // Register first so nested settings pages consume back before dismissing this window.
        androidx.activity.compose.BackHandler { cancel() }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density=LocalDensity.current
            val insets=WindowInsets.safeDrawing.asPaddingValues()
            val direction=LocalLayoutDirection.current
            val ime=with(density){WindowInsets.ime.getBottom(this).toDp()}
            val space=(maxHeight-ime-insets.calculateTopPadding()).coerceAtLeast(1.dp)
            val short=space<460.dp
            val fraction=if(maxWidth>maxHeight && maxHeight<600.dp) .82f else .78f
            val ceiling=space*heightFraction.coerceIn(.30f,fraction)
            val horizontal=if(maxWidth>limitWidth+48.dp) 24.dp else 0.dp
            val threshold=with(density){76.dp.toPx()}
            val speed=with(density){850.dp.toPx()}
            val enabled=canDismiss&&!exiting
            var measured by remember { mutableIntStateOf(1) }
            fun pull(dy:Float):Float {
                val old=dragged
                dragged=(dragged+dy).coerceIn(0f,measured.toFloat())
                return dragged-old
            }
            suspend fun settle(velocity:Float) {
                if(dragged<=0f)return
                if(allowCancel && (velocity>speed || dragged>=minOf(threshold,measured*.25f))) cancel()
                else animate(dragged,0f,animationSpec=tween(145)) { v,_->dragged=v }
            }
            val connection=remember(enabled,density) {
                object:NestedScrollConnection {
                    override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset =
                        if(enabled&&dragged>0f&&available.y<0f&&source==NestedScrollSource.UserInput)
                            Offset(0f,pull(available.y)) else Offset.Zero
                    override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset =
                        if(enabled&&available.y>0f&&source==NestedScrollSource.UserInput)
                            Offset(0f,pull(available.y)) else Offset.Zero
                    override suspend fun onPreFling(available:Velocity):Velocity {
                        if(!enabled||dragged<=0f)return Velocity.Zero
                        settle(available.y)
                        return Velocity(0f,available.y)
                    }
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha=reveal.value*(1f-dragged/measured).coerceIn(0f,1f)
            }.background(Color.Black.copy(alpha=.43f)).clickable(
                remember { MutableInteractionSource() },indication=null,enabled=enabled,
                onClickLabel="取消并收起",onClick=cancel))
            FieldDialogSurface(Modifier.align(Alignment.BottomCenter)
                .padding(start=horizontal,end=horizontal,bottom=ime)
                .widthIn(max=limitWidth).fillMaxWidth().heightIn(max=ceiling)
                .onSizeChanged { measured=it.height.coerceAtLeast(1) }
                .graphicsLayer { translationY=size.height*(1f-reveal.value)+dragged*reveal.value }
                .testTag("settings-drawer").semantics { if(enabled)dismiss { cancel();true } }
                .nestedScroll(connection)
                .draggable(rememberDraggableState { pull(it) },Orientation.Vertical,enabled=enabled,
                    onDragStopped={settle(it)}),
                shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)) {
                Column(Modifier.fillMaxWidth().padding(
                    start=insets.calculateStartPadding(direction),end=insets.calculateEndPadding(direction),
                    bottom=(insets.calculateBottomPadding()-ime).coerceAtLeast(0.dp)),
                    horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(if(short) 16.dp else 23.dp),contentAlignment=Alignment.Center) {
                        Box(Modifier.size(34.dp,4.dp).background(
                            MaterialTheme.colorScheme.onSurface.copy(alpha=.24f),RoundedCornerShape(8.dp)))
                    }
                    val frame=Modifier.fillMaxWidth().weight(1f,fill=false)
                    Box(if(scrollContent)frame.verticalScroll(rememberScrollState()) else frame) {
                        content(finish)
                    }
                }
            }
            if(exiting)Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while(true)awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            })
        }
    }
}

/** Confirmation and destructive prompts remain compact and centered. */
@Composable
internal fun FieldAlertDialog(
    onDismissRequest:()->Unit,
    confirmButton:@Composable ()->Unit,
    dismissButton:(@Composable ()->Unit)?=null,
    title:@Composable ()->Unit,
    text:@Composable ()->Unit,
    bodyScrolls:Boolean=false,
) {
    Dialog(onDismissRequest=onDismissRequest,
        properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        FrostedSheet()
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() },
                indication=null,onClickLabel="关闭弹窗",onClick=onDismissRequest))
            FieldDialogSurface(Modifier.safeDrawingPadding().imePadding().padding(12.dp)
                .widthIn(max=480.dp).fillMaxWidth().fieldEnter()
                .semantics { dismiss { onDismissRequest();true } }) {
                FieldFormBody(title,text,confirmButton,dismissButton,bodyScrolls,false)
            }
        }
    }
}

/** Settings and editors may commit only from an explicit action. */
internal class FieldDrawerActions(val finish:(()->Unit)->Unit)

@Composable
internal fun FieldSettingsForm(
    onDismissRequest:()->Unit,
    confirmButton:@Composable FieldDrawerActions.()->Unit,
    dismissButton:(@Composable FieldDrawerActions.()->Unit)?=null,
    title:@Composable ()->Unit,
    text:@Composable FieldDrawerActions.()->Unit,
    bodyScrolls:Boolean=false,
) {
    FieldSettingsDrawer(onDismissRequest,scrollContent=false) { finish ->
        val actions=remember(finish){ FieldDrawerActions(finish) }
        val content: @Composable () -> Unit = { text(actions) }
        val confirm: @Composable () -> Unit = { confirmButton(actions) }
        val dismissContent: (@Composable () -> Unit)? = if (dismissButton == null) null else {
            val cancel: @Composable () -> Unit = { dismissButton(actions) }
            cancel
        }
        FieldFormBody(title,content,confirm,dismissContent,bodyScrolls,true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldFormBody(
    title:@Composable ()->Unit, text:@Composable ()->Unit,
    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?,
    bodyScrolls:Boolean,drawer:Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val small=maxHeight<260.dp || LocalDensity.current.fontScale>1.45f
        val padding=if(small)14.dp else 22.dp
        val scroll=rememberScrollState()
        val limit=(maxHeight-140.dp).coerceAtLeast(144.dp)
        Column(Modifier.fillMaxWidth()
            .then(if(small)Modifier.verticalScroll(scroll) else Modifier)
            .padding(start=padding,end=padding,top=if(drawer)2.dp else padding,bottom=padding),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(if(small) Modifier.fillMaxWidth() else Modifier.fillMaxWidth()
                .weight(1f,fill=false).verticalScroll(scroll),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge,content=title)
                val cap=if(bodyScrolls)Modifier.heightIn(max=limit) else Modifier
                Box(Modifier.fillMaxWidth().then(cap)) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                        ProvideTextStyle(MaterialTheme.typography.bodyLarge,content=text)
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.End),
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                if(dismissButton!=null)Box { dismissButton() }
                Box { confirmButton() }
            }
        }
    }
}

/** Translate Compose anchor coordinates into Miuix's safe-window placement calculations. */
internal class FieldMenuAnchor(
    private val edges:IntRect,private val margin:Int,
): PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds:IntRect,windowSize:IntSize,layoutDirection:LayoutDirection,popupContentSize:IntSize
    ):IntOffset {
        val right=(windowSize.width-edges.right).coerceAtLeast(edges.left)
        val bottom=(windowSize.height-edges.bottom).coerceAtLeast(edges.top)
        val safe=IntRect(edges.left,edges.top,right,bottom)
        val alignEnd=when {
            anchorBounds.center.x>safe.center.x -> true
            anchorBounds.center.x<safe.center.x -> false
            else -> layoutDirection==LayoutDirection.Rtl
        }
        val proposed=ListPopupDefaults.DropdownPositionProvider.calculatePosition(
            anchorBounds,safe,layoutDirection,popupContentSize,IntRect(0,margin,0,margin),
            if(alignEnd) MiPosition.Align.Right else MiPosition.Align.Left)
        return IntOffset(
            proposed.x.coerceIn(safe.left,maxOf(safe.left,safe.right-popupContentSize.width)),
            proposed.y.coerceIn(safe.top,maxOf(safe.top,safe.bottom-popupContentSize.height)))
    }
}

@Composable
internal fun FieldDropdownMenu(
    expanded:Boolean,onDismissRequest:()->Unit,
    modifier:Modifier=Modifier,shape:Shape=RoundedCornerShape(20.dp),
    content:@Composable ColumnScope.()->Unit,
) {
    if(!expanded)return
    val density=LocalDensity.current
    val direction=LocalLayoutDirection.current
    val window=LocalWindowInfo.current.containerSize
    val safe=WindowInsets.safeDrawing
    val gap=with(density){8.dp.roundToPx()}
    val edges=IntRect(safe.getLeft(density,direction)+gap,safe.getTop(density)+gap,
        safe.getRight(density,direction)+gap,safe.getBottom(density)+gap)
    val anchor=remember(edges,gap){FieldMenuAnchor(edges,gap)}
    val width=with(density){(window.width-edges.left-edges.right).coerceAtLeast(1).toDp()}.coerceAtMost(338.dp)
    val height=with(density){(window.height-edges.top-edges.bottom-2*gap).coerceAtLeast(1).toDp()}
    Popup(popupPositionProvider=anchor,onDismissRequest=onDismissRequest,
        properties=PopupProperties(focusable=true,dismissOnBackPress=true,dismissOnClickOutside=true)) {
        MiSurface(modifier=modifier.widthIn(min=minOf(width,188.dp),max=width).heightIn(max=height)
            .width(IntrinsicSize.Max).fieldEnter().semantics { dismiss { onDismissRequest();true } },
            shape=shape,color=MaterialTheme.colorScheme.surfaceContainerLow,shadowElevation=9.dp) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=6.dp),content=content)
            }
        }
    }
}

@Composable
internal fun FieldDropdownMenuItem(
    text:@Composable ()->Unit,onClick:()->Unit,enabled:Boolean=true,
    leadingIcon:(@Composable ()->Unit)?=null,trailingIcon:(@Composable ()->Unit)?=null,
) {
    val tone=MaterialTheme.colorScheme.onSurface
    MiSurface(onClick=onClick,enabled=enabled,color=Color.Transparent,
        modifier=Modifier.fillMaxWidth().padding(horizontal=5.dp),shape=RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(horizontal=13.dp,vertical=10.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            CompositionLocalProvider(LocalContentColor provides if(enabled) tone else tone.copy(alpha=.38f)) {
                leadingIcon?.invoke()
                Box(Modifier.weight(1f)) { ProvideTextStyle(MaterialTheme.typography.bodyLarge,content=text) }
                if(trailingIcon!=null) ProvideTextStyle(MaterialTheme.typography.labelMedium,content=trailingIcon)
            }
        }
    }
}
