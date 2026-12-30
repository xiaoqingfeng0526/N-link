package com.nikonlink.app.ui.processing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.FilmSession
import com.nikonlink.app.camera.gallery.studio.finish.FinishStore

internal enum class GalleryPage { MAIN, GROUPS, LIGHT, COLOR, PRESETS, LAYOUT, CROP, CURVE, MIXER, GRADE, EFFECTS, DETAIL, RAW_PROFILE, OPTICS, MASKS, REPAIR, PORTRAIT }

internal data class GalleryGeometry(val side: Boolean, val main: Dp, val groups: Dp, val detail: Dp)

/** A long, narrow configuration (including a split) must still leave room for the photo. */
internal fun galleryGeometry(width: Dp, height: Dp, page: GalleryPage): GalleryGeometry {
    val side = width > height && width >= 440.dp
    return if (side) {
        val main = if (width < 560.dp) 46.dp else 54.dp
        val groups = if (width < 560.dp) 52.dp else 64.dp
        val target = when (page) {
            GalleryPage.LIGHT, GalleryPage.CURVE, GalleryPage.MIXER, GalleryPage.GRADE, GalleryPage.EFFECTS, GalleryPage.DETAIL, GalleryPage.RAW_PROFILE, GalleryPage.OPTICS, GalleryPage.MASKS, GalleryPage.REPAIR, GalleryPage.PORTRAIT -> 318.dp
            GalleryPage.COLOR -> 225.dp
            GalleryPage.PRESETS, GalleryPage.LAYOUT, GalleryPage.CROP -> 296.dp
            else -> 0.dp
        }
        GalleryGeometry(true, main, groups, minOf(target, (width * .42f).coerceAtLeast(0.dp)))
    } else {
        val detail = when (page) {
            GalleryPage.LIGHT, GalleryPage.COLOR -> 184.dp
            GalleryPage.PRESETS, GalleryPage.CURVE, GalleryPage.MIXER, GalleryPage.GRADE, GalleryPage.EFFECTS, GalleryPage.DETAIL, GalleryPage.RAW_PROFILE, GalleryPage.OPTICS, GalleryPage.MASKS, GalleryPage.REPAIR, GalleryPage.PORTRAIT -> 306.dp
            GalleryPage.LAYOUT, GalleryPage.CROP -> 252.dp
            else -> 0.dp
        }
        GalleryGeometry(false, if (page == GalleryPage.MAIN) 70.dp else 49.dp, 68.dp, minOf(detail, (height * .38f).coerceAtLeast(0.dp)))
    }
}

internal fun galleryToolDestination(current: GalleryPage, target: GalleryPage): GalleryPage = when {
    target == GalleryPage.GROUPS && current.isEditing() -> GalleryPage.MAIN
    target == current -> if (current.isEditing()) GalleryPage.GROUPS else GalleryPage.MAIN
    else -> target
}

private data class GalleryTool(val title: String, val icon: Int, val page: GalleryPage? = null, val unavailable: Boolean = false)

private val mainTools = listOf(
    GalleryTool("动作", R.drawable.ic_lv_reset, unavailable = true),
    GalleryTool("预设", R.drawable.ic_studio_filter, GalleryPage.PRESETS),
    GalleryTool("裁剪", R.drawable.ic_studio_frame, GalleryPage.CROP),
    GalleryTool("编辑", R.drawable.ic_studio_adjust, GalleryPage.GROUPS),
    GalleryTool("蒙版", R.drawable.ic_studio_layers, GalleryPage.MASKS),
    GalleryTool("移除", R.drawable.ic_studio_pen, GalleryPage.REPAIR),
)
private val autoToneTool = GalleryTool("自动", R.drawable.ic_lv_reset)
private val groupTools = listOf(
    autoToneTool,
    GalleryTool("亮度", R.drawable.ic_gallery_light_r2, GalleryPage.LIGHT),
    GalleryTool("颜色", R.drawable.ic_gallery_temperature_r2, GalleryPage.COLOR),
    GalleryTool("人像", R.drawable.ic_portrait24, GalleryPage.PORTRAIT),
    GalleryTool("效果", R.drawable.ic_studio_pen, GalleryPage.EFFECTS),
    GalleryTool("细节", R.drawable.ic_lens, GalleryPage.DETAIL),
    GalleryTool("光学", R.drawable.ic_lens, GalleryPage.OPTICS),
    GalleryTool("RAW 起点", R.drawable.ic_studio_layers, GalleryPage.RAW_PROFILE),
)

private val canvasColor = Color.Black
private val railColor = Color(0xFF232323)
private val choiceColor = Color(0xFF3A3A3A)
private val accent = Color(0xFF2680E8)

internal fun GalleryPage.developParent() = when(this) {
    GalleryPage.PORTRAIT -> GalleryPage.GROUPS
    GalleryPage.CURVE -> GalleryPage.LIGHT
    GalleryPage.MIXER, GalleryPage.GRADE -> GalleryPage.COLOR
    GalleryPage.EFFECTS, GalleryPage.DETAIL, GalleryPage.RAW_PROFILE, GalleryPage.OPTICS -> GalleryPage.GROUPS
    GalleryPage.MASKS, GalleryPage.REPAIR -> GalleryPage.MAIN
    else -> null
}
private fun GalleryPage.isEditing() = this in setOf(GalleryPage.GROUPS, GalleryPage.LIGHT, GalleryPage.COLOR) ||
    developParent() != null && this !in setOf(GalleryPage.MASKS,GalleryPage.REPAIR)

@Composable
internal fun GalleryEditorLayout(
    modifier: Modifier, ui: EditorUi, film: FilmSession, store: FinishStore, history: RecipeHistory,
    ready: Boolean, sampling: Boolean, onBack: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit,
    onExport: () -> Unit, onMore: () -> Unit, onSync: () -> Unit,
    presetPending: Boolean, applyPreset: () -> Unit, cancelPreset: () -> Unit, cropPending: Boolean,
    canAutoTone: Boolean, onAutoTone: () -> Unit, onToolPage: (GalleryPage) -> Unit,
    onCancelCrop: () -> Unit, onConfirmCrop: () -> Unit,
    exportReady153: Boolean,
    photo: @Composable (Modifier) -> Unit,
    tools: @Composable (GalleryPage) -> Unit,
) {
    var help by rememberSaveable { mutableStateOf(false) }
    val page = ui.page
    val editing = page.isEditing()
    val visible = !ui.immersive && !sampling
    val chrome = visible && !ui.comparing
    val toolbarBackground = if (chrome) railColor else canvasColor
    val presetButtons: @Composable (Boolean) -> Unit = { vertical ->
        val cancel: @Composable () -> Unit = {
            IconButton(cancelPreset, Modifier.size(44.dp)) {
                Icon(painterResource(R.drawable.ic_close), "取消预设", tint = Color.White)
            }
        }
        val confirm: @Composable () -> Unit = {
            IconButton(applyPreset, Modifier.size(44.dp)) {
                Icon(painterResource(R.drawable.ic_check), "应用预设", tint = Color.White)
            }
        }
        if (vertical) Column(Modifier.semantics { contentDescription = "预设预览" }, horizontalAlignment = Alignment.CenterHorizontally) {
            cancel()
            confirm()
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            cancel()
            Text("预设预览", Modifier.weight(1f), textAlign = TextAlign.Center, color = Color.White)
            confirm()
        }
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text("编辑器帮助") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("普通预览中，按住照片看修改前，双击或双指缩放。照片适应画布时，左右滑动切图。\n在「编辑」的亮度和颜色面板中，轻点滑杆数值可精调。「自动」调整影调。要用智能底色，请在「颜色」中选风格并点「分析此风格」。")
                Text("点「更多操作」可显示胶片栏、评分、收藏、跟随最新或打开「版式与标注」。胶片栏有多张照片时，可同步效果或批量导出待处理照片。\n「查看原像素（不套用配方）」只看原片细节，不显示当前调色。")
                Text("在「编辑」→「人像」导入所需模型。质感磨皮和中性灰磨皮可选其一，再叠加面部匀肤、祛皱和祛瑕。新版身体匀肤可选所有人、主脸或指定人物，按本人脸部肤色分别处理。归属不清的区域保留原样。旧版仅支持主脸。\n「蒙版」可在本机识别主体、背景、人物、天空或点选的物体。「移除」提供手动修复画笔和仿制图章。「动作」暂未开放。")
            }
        }, confirmButton = { TextButton({ help = false }) { Text("关闭") } },
    )
    val readyAtTap by rememberUpdatedState(ready)
    val pageAction by rememberUpdatedState(onToolPage)
    val autoAtTap by rememberUpdatedState(onAutoTone)
    fun select(tool: GalleryTool) {
        if (tool === autoToneTool) { autoAtTap(); return }
        val target = tool.page ?: return
        // A retained rail click must use the page at the time of the press, not the
        // page captured while a previous tab was composed.
        val current = ui.page
        if (target == GalleryPage.PRESETS && current != GalleryPage.PRESETS) ui.presetPath = GalleryPresetPath()
        val destination = galleryToolDestination(current, target)
        if (destination == GalleryPage.CROP && !readyAtTap) return
        pageAction(destination)
        ui.page = destination
    }

    val picture: @Composable (Modifier) -> Unit = { slot ->
        Column(slot.background(canvasColor)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                photo(Modifier.fillMaxSize())
                if (chrome && cropPending) Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xCC232323))
                        .padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onCancelCrop) { Text("取消裁剪",color=Color.White) }
                    TextButton(onConfirmCrop,enabled=ready) { Text("应用裁剪",color=Color.White) }
                } else if (chrome) GalleryPhotoHeader(history, ready && exportReady153 && !presetPending, onBack, onUndo, onRedo, onExport, onMore,
                    onHelp = { help = true }, modifier = Modifier.align(Alignment.TopCenter), source47 = film.current)
                if (ui.comparing) Text("修改前", Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
                    .background(Color(0xC9232323), CircleShape).padding(horizontal = 14.dp, vertical = 5.dp),
                    color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
            if (visible && !ui.filmHidden) {
                if (chrome) EditorFilmStrip(store, film, onSync)
                else Spacer(Modifier.fillMaxWidth().height(64.dp))
            }
        }
    }
    val detail: @Composable (Modifier) -> Unit = { slot ->
        Box(slot.background(toolbarBackground)) {
            // Keep the scroll state and any precision entry active across placement changes.
            if (visible) Column(
                Modifier.fillMaxSize().verticalScroll(ui.scroll(page))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (chrome) tools(page)
            }
        }
    }

    BoxWithConstraints(modifier.background(canvasColor)) {
        val g = galleryGeometry(maxWidth, maxHeight, page)
        if (g.side) Row(Modifier.fillMaxSize()) {
            picture(Modifier.weight(1f).fillMaxHeight())
            if (visible && g.detail > 0.dp) detail(Modifier.width(g.detail).fillMaxHeight())
            if (visible && editing) Box(Modifier.width(g.groups).fillMaxHeight().background(toolbarBackground)) {
                if (chrome) GalleryRail(true, true, groupTools, Modifier.align(Alignment.Center),
                    active = { it.page == page }, select = ::select, available = { it !== autoToneTool || canAutoTone })
            }
            if (visible) {
                Box(Modifier.width(g.main).fillMaxHeight().then(
                    if (page != GalleryPage.MAIN) Modifier.background(toolbarBackground) else Modifier
                )) {
                    if (chrome && presetPending) Box(Modifier.align(Alignment.Center)) { presetButtons(true) }
                    else if (chrome) GalleryRail(true, page == GalleryPage.MAIN, mainTools,
                        Modifier.align(Alignment.Center).clip(RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp)),
                        active = { it.page == page || it.page == GalleryPage.GROUPS && editing }, select = ::select)
                }
            }
        } else Column(Modifier.fillMaxSize()) {
            picture(Modifier.weight(1f).fillMaxWidth())
            if (visible && g.detail > 0.dp) detail(Modifier.height(g.detail).fillMaxWidth())
            if (visible && editing) Box(Modifier.height(g.groups).fillMaxWidth().background(toolbarBackground),
                contentAlignment = Alignment.Center) {
                if (chrome) GalleryRail(false, true, groupTools, Modifier,
                    active = { it.page == page }, select = ::select, available = { it !== autoToneTool || canAutoTone })
            }
            if (visible) Box(Modifier.height(g.main).fillMaxWidth().then(
                if (page == GalleryPage.MAIN) Modifier else Modifier.background(toolbarBackground)
            ), contentAlignment = Alignment.Center) {
                val mainDesign = if (page == GalleryPage.MAIN) Modifier.clip(RoundedCornerShape(5.dp)) else Modifier
                if (chrome && presetPending) presetButtons(false)
                else if (chrome) GalleryRail(false, page == GalleryPage.MAIN, mainTools, mainDesign,
                    active = { it.page == page || it.page == GalleryPage.GROUPS && editing }, select = ::select)
            }
        }
    }
}

@Composable
private fun GalleryRail(
    vertical: Boolean, captions: Boolean, tools: List<GalleryTool>,
    modifier: Modifier, active: (GalleryTool) -> Boolean, select: (GalleryTool) -> Unit,
    available: (GalleryTool) -> Boolean = { true },
) {
    val main = tools === mainTools
    val scroll = rememberScrollState()
    val item: @Composable (GalleryTool) -> Unit = { tool ->
        val tint = when {
            tool.unavailable -> Color(0xFF8D8D8D)
            active(tool) -> Color.White
            else -> Color(0xFFD4D4D4)
        }
        val size = if (vertical) Modifier.fillMaxWidth().height(if (captions) 70.dp else 54.dp)
            else Modifier.width(if (main) 54.dp else 48.dp).fillMaxHeight()
        val label = if (tool.unavailable) tool.title + "（未接入）" else tool.title
        Box(
            size.semantics { contentDescription = label; if (active(tool)) stateDescription = "已展开" }
                .clickable(enabled = !tool.unavailable && available(tool), role = Role.Button) { select(tool) },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(3.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (!active(tool)) Color.Transparent else if (main) accent else choiceColor)
                    .size(width = if (captions) 43.dp else 35.dp, height = if (captions) 43.dp else 35.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(painterResource(tool.icon), null, Modifier.size(21.dp), tint)
                if (captions) Text(tool.title, color = tint, fontSize = 10.sp,
                    maxLines = 1, textAlign = TextAlign.Center, lineHeight = 12.sp)
            }
        }
    }
    if (vertical) Column(modifier.fillMaxWidth().background(railColor).verticalScroll(scroll)) {
        tools.forEach { item(it) }
    } else Row(modifier.fillMaxHeight().background(railColor).horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically) { tools.forEach { item(it) } }
}

@Composable
private fun GalleryPhotoHeader(
    history: RecipeHistory, ready: Boolean, onBack: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit,
    onExport: () -> Unit, onMore: () -> Unit, onHelp: () -> Unit, modifier: Modifier, source47:String?,
) {
    Row(modifier.fillMaxWidth().height(54.dp).background(
        Brush.verticalGradient(listOf(Color.Black.copy(alpha = .35f), Color.Transparent))
    ), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, Modifier.width(44.dp)) { Icon(painterResource(R.drawable.ic_back), "返回图库", tint = Color.White) }
        Spacer(Modifier.weight(1f))
        if (history.canUndo) IconButton(onUndo, Modifier.width(48.dp)) {
            Icon(painterResource(R.drawable.ic_studio_undo), "撤销", tint = Color.White)
        }
        if (history.canRedo) IconButton(onRedo, Modifier.width(48.dp)) {
            Icon(painterResource(R.drawable.ic_studio_redo), "重做", tint = Color.White)
        }
        IconButton(onHelp, Modifier.width(48.dp).semantics { contentDescription = "编辑器帮助" }) {
            Text("?", Modifier.size(19.dp).border(1.2.dp, Color.White, CircleShape),
                color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 19.sp)
        }
        IconButton(onExport, Modifier.width(48.dp), enabled = ready) {
            ExportButtonStatus47(source47,ready)
        }
        IconButton(onMore, Modifier.width(48.dp)) { Icon(painterResource(R.drawable.ic_more), "更多操作", tint = Color.White) }
    }
}

