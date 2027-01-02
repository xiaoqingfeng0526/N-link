package com.nikonlink.app.ui.processing

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.exifinterface.media.ExifInterface

import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.component.NLinkActionButton
import com.nikonlink.app.ui.component.NLinkListRow
import com.nikonlink.app.ui.component.NLinkPrimaryButton
import com.nikonlink.app.ui.theme.NLinkSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal enum class GalleryExportPage { MENU, SETTINGS }

internal data class GalleryExportInput(val rasterWidth: Int, val rasterHeight: Int, val orientation: Int,
                                       val jpeg: Boolean = false, val raw: Boolean = false) {
    val orientedWidth get() = if (orientation in 5..8) rasterHeight else rasterWidth
    val orientedHeight get() = if (orientation in 5..8) rasterWidth else rasterHeight
}

internal data class GalleryPixelEstimate(val width: Int, val height: Int, val constrained: Boolean, val blockedBy:String?=null,val strict:Boolean=false)

/** The editor estimates the existing renderer's canvas; actual decode and fallback remain in FinishIo. */
internal fun estimateGalleryPixels(
    input: GalleryExportInput, recipe: FinishRecipe, output: ExportLayer, remainingHeap: Long,
): GalleryPixelEstimate {
    val width = input.orientedWidth
    val height = input.orientedHeight
    require(width > 0 && height > 0)
    val longest = maxOf(width, height)
    val source = output.sizeMode == SizeMode.SOURCE
    val snapshot = recipe.copy(export = output)
    PngEstimate137.estimate(width,height,input.raw,snapshot,remainingHeap)?.let {
        return GalleryPixelEstimate(it.width,it.height,it.issue!=null,it.issue,strict=true)
    }
    if(input.raw&&source&&(BasicTone.needsGuide(snapshot.color.adjust.basic)||
        snapshot.color.portrait?.active==true||BaseColorRuntime.needs(snapshot.color))){
        val issue=NikonRaw.fullGraphIssue(snapshot)?:if(width.toLong()*height>65_000_000||longest>12000||
            longest<2561||JpegStreaming.planned(width,height,snapshot,remainingHeap-GuidedBandTone.WORKING_BYTES)==null)
            "当前内存或尺寸不允许使用完整 RAW 分带" else null
        if(issue!=null)return GalleryPixelEstimate(width,height,true,issue,strict=true)
        val bounds=recipe.photoCrop.bounds(width,height)
        val exact=FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),bounds.width,bounds.height)
        return GalleryPixelEstimate(exact.width,exact.height,false,strict=true)
    }
    val required = if (input.raw) RenderMemory.raw(width,height,snapshot)
        else RenderMemory.legacy(width,height)
    // Gallery preflight has no export trace. Include the actual local kernel and
    // its halo in the budget, even when a large heap could hold a legacy bitmap.
    val localVariant = if (input.jpeg && com.nikonlink.app.BuildConfig.NLINK_GPU_LOCAL_QUALIFIED &&
        JpegStreaming.ordinaryLocalRecipe(snapshot)) "F-local-gpu" else null
    val stream = (required > remainingHeap || (source && input.jpeg && ExportRaster.beyondJpeg(width,height))) &&
        (input.jpeg&&JpegStreaming.eligible(width,height,snapshot,remainingHeap,input.orientation,localVariant)||
            input.raw&&NikonRaw.rawStreamingSupported(snapshot,remainingHeap))
    val strips = input.jpeg && !JpegStreaming.wholeJpegGuide(width,height,snapshot,input.orientation) &&
        RenderMemory.needsStrips(input.rasterWidth,input.rasterHeight,snapshot,remainingHeap)
    val constrained = source && longest > 2560 && required > remainingHeap && !strips && !stream
    if(source&&input.jpeg&&ExportRaster.beyondJpeg(width,height)){
        val issue=JpegStreaming.extendedIssue(width,height,snapshot,false,localVariant)
            ?:JpegStreaming.restriction(width,height,snapshot,localVariant)
            ?:if(!stream)"当前预算不允许超大 JPEG 原尺寸分带" else null
        if(issue!=null)return GalleryPixelEstimate(width,height,true,issue,strict=true)
        val fitted=recipe.photoCrop.size(width,height)
        val frame=FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),fitted.first,fitted.second)
        return GalleryPixelEstimate(frame.width,frame.height,false,strict=true)
    }
    val limit = minOf(longest, if (source && !constrained) 8256 else 2560)
    val base = limit.toDouble() / longest
    val fitted = if (recipe.photoCrop.isIdentity || constrained || (!input.raw && required > remainingHeap && !stream))
        recipe.photoCrop.size((width * base).roundToInt().coerceAtLeast(1),(height * base).roundToInt().coerceAtLeast(1))
    else recipe.photoCrop.size(width,height)
    val plan = FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),fitted.first,fitted.second)
    val fit = if(stream) 1.0 else minOf(1.0, limit.toDouble() / maxOf(plan.width, plan.height))
    return GalleryPixelEstimate((plan.width * fit).roundToInt().coerceAtLeast(1),
        (plan.height * fit).roundToInt().coerceAtLeast(1), constrained,
        if(constrained&&input.raw)NikonRaw.rawStreamingIssue(snapshot,remainingHeap)
        else if (constrained && input.jpeg) JpegStreaming.restriction(width,height,snapshot,localVariant) else null)
}

internal fun nefGallerySource(name: String?, providerName: String?, providerType: String?): Boolean =
    name.orEmpty().endsWith(".nef", true) || providerName.orEmpty().endsWith(".nef", true) ||
        providerType?.substringBefore(';')?.trim()?.equals("image/x-nikon-nef", true) == true

private data class GalleryExportSource(val nef: Boolean, val input: GalleryExportInput?)

private fun readInput(context: Context, photo: StudioPhoto): GalleryExportSource {
    val resolver = context.contentResolver
    val source = photo.uri
    // Direct content/deep links may have no StudioPhoto name. BitmapFactory exposes the
    // embedded JPEG of such a NEF; never let those bounds silently select the JPEG branch.
    // Provider metadata is requested only while this export sheet is opened and on IO.
    val nef = if (nefGallerySource(photo.name, null, null)) true else {
        val mime = runCatching { resolver.getType(source) }.getOrNull()
        if (nefGallerySource(null, null, mime)) true else {
            val name = runCatching {
                resolver.query(source,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            nefGallerySource(photo.name, name, mime)
        }
    }
    if (nef) return GalleryExportSource(true, runCatching { NikonRaw.probe(context,source) }.getOrNull()
        ?.let { GalleryExportInput(it.width,it.height,1,raw = true) })
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return GalleryExportSource(false,null)
    val orientation = runCatching {
        resolver.openInputStream(source)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }
    }.getOrNull()?.takeIf { it in 1..8 } ?: 1
    return GalleryExportSource(false, GalleryExportInput(opts.outWidth, opts.outHeight, orientation,
        jpeg = opts.outMimeType == "image/jpeg"))
}

private fun heapRemaining(): Long = Runtime.getRuntime().let { it.maxMemory() - it.totalMemory() + it.freeMemory() }
private fun ExportLayer.selectedSize(): String = if (sizeMode == SizeMode.SOURCE) "原图尺寸" else "社交尺寸"
private fun ExportLayer.directoryLabel(): String = if (toDownloads) "下载/NLinkStudio" else "图片/NLinkStudio"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryExportSheet(
    page: GalleryExportPage, photo: StudioPhoto, recipe: FinishRecipe, default: ExportLayer, draft: ExportLayer,
    onDraft: (ExportLayer) -> Unit, onSettings: () -> Unit, onMain: () -> Unit, onClose: () -> Unit,
    save: (ExportLayer) -> Unit, share: (ExportLayer) -> Unit, storeDefault: (ExportLayer) -> Unit,
    hdrCandidate:Boolean=false,
) {
    val context = LocalContext.current
    val sourceInfo by produceState<GalleryExportSource?>(null, photo.uri, photo.name) {
        value = withContext(Dispatchers.IO) { runCatching { readInput(context, photo) }.getOrNull() }
    }
    val input = sourceInfo?.input
    val displayed = if (page == GalleryExportPage.MENU) default else draft
    val budget = remember(page, displayed.sizeMode, input) { heapRemaining() }
    val png=displayed.format==StillFormat129.PNG
    val canOfferHdr=!png&&hdrCandidate&&android.os.Build.VERSION.SDK_INT>=34
    val rawHdr=displayed.ultraHdr&&input?.raw==true
    val hdrOriginal=displayed.ultraHdr&&displayed.sizeMode==SizeMode.SOURCE
    val dimensions = input?.let {
        if(hdrOriginal)GalleryPixelEstimate(it.orientedWidth,it.orientedHeight,false)
        else if(!rawHdr)estimateGalleryPixels(it,recipe,displayed,budget)
        else {
            val ratio=minOf(1.0,1280.0/maxOf(it.orientedWidth,it.orientedHeight))
            val (w,h)=recipe.photoCrop.size((it.orientedWidth*ratio).roundToInt().coerceAtLeast(1),
                (it.orientedHeight*ratio).roundToInt().coerceAtLeast(1))
            val f=FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),w,h)
            val s=minOf(1.0,1280.0/maxOf(f.width,f.height))
            GalleryPixelEstimate((f.width*s).roundToInt(),(f.height*s).roundToInt(),false)
        }
    }
    val hdrRestriction=if(canOfferHdr&&displayed.ultraHdr) {
        if(hdrOriginal)HdrEditor.sourceReason(recipe) else HdrEditor.reason(recipe)
    } else null
    val summary = if(png) "原图尺寸 · PNG · ${displayed.directoryLabel()}"
        else "${displayed.selectedSize()} · JPEG ${displayed.jpegQuality}% · ${displayed.directoryLabel()}"
    val rawUnavailable = (sourceInfo?.nef ?: nefGallerySource(photo.name, null, null)) && !com.nikonlink.app.camera.gallery.studio.finish.RawNative.available
    // The NEF probe sees sensor-visible geometry before complete LibRaw development.
    // Do not promise its dimensions; actual MediaStore output is read independently.
    val pixelText = dimensions?.let {
        val dims=it.width.toString()+" × "+it.height+" 像素"
        if(input?.raw==true)"探测估算 "+dims+"；以完整显影后的成片为准" else "预计输出 "+dims
    } ?:
        if(rawUnavailable) "此设备架构未包含 RAW 解码器；仅可预览内嵌 JPEG，不能显影原始 NEF" else "预计像素待识别"
    ModalBottomSheet(onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        val inset = Modifier.padding(horizontal = NLinkSpacing.pageMargin)
        Text(if (page == GalleryExportPage.MENU) "分享与导出" else "导出设置", inset,
            style = MaterialTheme.typography.titleLarge)
        key(page) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(bottom = NLinkSpacing.sectionGap)) {
                if (page == GalleryExportPage.MENU) {
                    Box(inset) { Hint(summary) }
                    Box(inset) { Hint(pixelText) }
                    NLinkListRow("快速保存副本", onClick = { save(default) })
                    NLinkListRow("系统分享", onClick = { share(default) })
                    NLinkListRow("导出为…", onClick = onSettings)
                } else Column(inset, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(pixelText, style = MaterialTheme.typography.titleMedium)
                    if (png || input?.raw == true) {
                        var jpegSize217 by remember(photo.uri) { mutableStateOf(draft.sizeMode) }
                        val reason217 = when {
                            png -> null
                            draft.ultraHdr -> "PNG 只支持 SDR。请先关闭 HDR。"
                            recipe.color.reshape != null -> "PNG 不支持塑形。请先关闭塑形。"
                            else -> null
                        }
                        NLinkActionButton({
                            if (png) onDraft(draft.copy(format = StillFormat129.JPEG, sizeMode = jpegSize217))
                            else {
                                jpegSize217 = draft.sizeMode
                                onDraft(draft.copy(format = StillFormat129.PNG, sizeMode = SizeMode.SOURCE))
                            }
                        }, enabled = reason217 == null) { Text(if (png) "改用 JPEG" else "改用 NEF 原尺寸 PNG") }
                        if (!png) Hint(reason217 ?: "仅用于 NEF 原尺寸 SDR，不支持塑形。选择后只影响本次导出。")
                    }
                    if(png) {
                        Hint(dimensions?.blockedBy ?: if(input?.raw==true) "原尺寸 PNG · SDR" else "PNG 需要可读取的 NEF 原片。")
                    } else {
                    if (dimensions?.constrained == true) Hint((if(dimensions.strict)"无法保持原尺寸；请手动选择社交尺寸。" else "当前内存预算不足，原图预计降至社交尺寸。") +
                        (dimensions.blockedBy?.let { " " + it } ?: ""))
                    Text("尺寸", style = MaterialTheme.typography.labelLarge)
                    Choices(SizeMode.entries, draft.sizeMode,
                        { if (it == SizeMode.SOURCE) "原图尺寸" else if(rawHdr)"原始 NEF HDR · 长边 1280" else "社交尺寸" }) {
                        onDraft(draft.copy(sizeMode = it))
                    }
                    Hint(if(rawHdr)"原图档保留原片像素，主图全尺寸；HDR 增益图为独立低分辨率图。较小 NEF HDR 档长边 1280。"
                        else if(hdrOriginal)"主图保留原尺寸；HDR 增益图为独立低分辨率图。无法保留原尺寸时不会降档。"
                        else if(dimensions?.strict==true&&!dimensions.constrained)
                            if(input?.raw==true)"社交档长边 2560 像素；此 RAW 配方走完整传感器尺寸，不会自动降档。"
                            else "社交档长边 2560 像素；此原图将按实际尺寸分带，不会自动降档。"
                        else "社交档长边 2560 像素。原图档按实际源尺寸和能保留全部效果的分带能力决定，能力不足会说明。")
                    if(canOfferHdr) {
                        FilterChip(draft.ultraHdr,{
                            val enabled=!draft.ultraHdr
                            onDraft(draft.copy(ultraHdr=enabled))
                        },{Text("本次导出 Ultra HDR JPEG · 试验")})
                        if(draft.ultraHdr) {
                            Hint("保留 SDR 基图和 HDR 增益图；只处理已识别的真实宽亮度数据。")
                            if(HdrEditor.isStyled(recipe))Hint("曲线、混色、LUT 和色调蒙版保留在 SDR 基图中；HDR 根据原片实际高光扩展，不外推 LUT。")
                            Text("HDR 高光 · " + draft.hdrHighlights.roundToInt(),style=MaterialTheme.typography.labelLarge)
                            Slider(draft.hdrHighlights,{onDraft(draft.copy(hdrHighlights=it))},valueRange=-100f..100f)
                            hdrRestriction?.let{Hint(it)}
                        }
                    }
                    Text("JPEG 质量 · ${draft.jpegQuality}%", style = MaterialTheme.typography.labelLarge)
                    Slider(draft.jpegQuality.toFloat(), { onDraft(draft.copy(jpegQuality = it.roundToInt())) },
                        valueRange = 1f..100f,modifier=Modifier.semantics{contentDescription="JPEG 质量滑块"})
                    }
                    Text("样片细节", style = MaterialTheme.typography.labelLarge)
                    Choices(DetailMode.entries, draft.detailMode, { if (it == DetailMode.FINE) "细致" else "标准" }) {
                        onDraft(draft.copy(detailMode = it))
                    }
                    Text("保存目录", style = MaterialTheme.typography.labelLarge)
                    Choices(listOf(false, true), draft.toDownloads, { if (it) "下载/NLinkStudio" else "图片/NLinkStudio" }) {
                        onDraft(draft.copy(toDownloads = it))
                    }
                    NLinkListRow(
                        if (draft.stripCaptureMetadata) "移除拍摄元数据" else "保留拍摄元数据",
                        onClick = { onDraft(draft.copy(stripCaptureMetadata = !draft.stripCaptureMetadata)) },
                    )
                    Hint("不写入位置、序列号或厂家私有信息；不移除已经绘在照片上的文字。")
                    val blockStrictRaw=(png && input?.raw!=true) || dimensions?.let{it.strict&&it.constrained}==true
                    NLinkPrimaryButton({ save(draft) }, Modifier.fillMaxWidth(),enabled=hdrRestriction==null&&!blockStrictRaw) {
                        Text(if(png)"导出 PNG" else if(draft.ultraHdr)"导出 Ultra HDR JPEG" else "导出 JPEG")
                    }
                    NLinkActionButton({ share(draft) },enabled=hdrRestriction==null&&!blockStrictRaw) { Text("按此规格系统分享") }
                    NLinkActionButton({ storeDefault(draft) }, enabled = draft != default&&!draft.ultraHdr&&(!png||!blockStrictRaw)) { Text("设为快速保存默认") }
                    TextButton(onMain) { Text("返回分享菜单") }
                }
            }
        }
    }
}

internal suspend fun makeGalleryShare(
    store: FinishStore, photo: StudioPhoto, recipe: FinishRecipe, editorSha: String? = null, note: (String) -> Unit,
): Intent = withContext(Dispatchers.IO) {
    val job = currentCoroutineContext()
    val context = store.context
    com.nikonlink.app.camera.gallery.studio.finish.EditorBatch154.requireCurrent(store.studio.get(photo.source), editorSha)
    val name150 = photo.name.ifBlank { store.files.name(photo.uri) }
    val expected150 = com.nikonlink.app.camera.gallery.studio.finish.EditorOrigin150.select(photo.source, recipe.export.ultraHdr, editorSha)
    val writer150 = store.io
    val rendered = writer150.withEditorDigest150(photo.uri, expected150) {
        writer150.renderGalleryShare153(photo.uri, name150, recipe, note, { job.ensureActive() })
    }
    GalleryShare153.chooser(context, recipe.export.format, rendered) { job.ensureActive() }
}
