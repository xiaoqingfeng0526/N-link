package com.nikonlink.app.ui.processing

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.component.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.*

internal enum class Pick { PHOTO, CUBE, NP3, STAMP, SIGNATURE_FONT, WATERMARK_FONT, PLATE_FONT, PRESET }
private enum class Panel(val title: String, val icon: Int) {
    COLOR("滤镜", R.drawable.ic_studio_filter), ADJUST("调整", R.drawable.ic_studio_adjust),
    LAYOUT("版式", R.drawable.ic_studio_frame), MARKS("标注", R.drawable.ic_studio_pen),
    PRESET("预设", R.drawable.ic_studio_layers),
}

private val hdrPreviewLane=Dispatchers.Default.limitedParallelism(1)

@Composable
internal fun FinishEditor(
    store: FinishStore, state: ProcessingUiState, callbacks: ProcessingCallbacks, modifier: Modifier,
    selection: StudioPhoto? = null, film: FilmSession? = null, editorUi: EditorUi? = null,
) {
    val source = selection?.source
    val saved by store.sampleDraft.collectAsStateWithLifecycle()
    val applied by store.recipe.collectAsStateWithLifecycle()
    val config by store.autoStudio.collectAsStateWithLifecycle()
    val people282=if(source==null)rememberPeople282(store) else RegistryRead282()
    val perPerson282=people282.state?.enabled==true && config.source!=StudioSource.ORIGINAL
    val hdrPeople282=source==null && config.output.ultraHdr && people282.state?.enabled!=false
    val presets by store.presets.collectAsStateWithLifecycle()
    val lastJob = remember(store) { store.latestAutomatic }
    val previous by lastJob.collectAsStateWithLifecycle(initialValue = null)
    val showingDraft by store.draftPreview.collectAsStateWithLifecycle()
    val effective = remember(config, applied, previous) { config.preview(applied, previous) }
    val autoPreview = (saved.takeIf { showingDraft } ?: config.editorSeed63(effective)).copy(export = config.output)
    val canFold = androidx.compose.ui.platform.LocalConfiguration.current.orientation !=
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var folded by rememberSaveable { mutableStateOf(false) }
    var savePreset by rememberSaveable { mutableStateOf(false) }
    var photoReady by remember(source) { mutableStateOf(source == null) }
    var photoFailure by remember(source) { mutableStateOf("") }
    var dragging by remember(source) { mutableStateOf(false) }
    var draft by remember(source) { mutableStateOf<FinishRecipe?>(null) }
    val status by store.status.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(store.settings.autoFinishEnabled) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var history by remember(source) { mutableStateOf(RecipeHistory(if (source == null) autoPreview else FinishRecipe.fresh63())) }
    val recipe = draft ?: history.current
    var samplePhoto by rememberSaveable { mutableStateOf(store.sampleUri()) }
    val photo = selection?.uri ?: samplePhoto
    val manual202 = remember(store, source, photo) { ManualPortrait202(store,source) }
    val minFacePreview208 = remember(manual202) { mutableStateOf<Int?>(null) }
    val save153 = remember(source, photo) { EditorSave153(photo) }
    var bound154 by remember(source) { mutableStateOf<String?>(null) }
    fun applyHistory(next: RecipeHistory) {
        val changed = next.current != history.current
        val opened = save153.current()?.takeIf { photo != null && sourceUri(photo.toString()) == source }
        if (changed && source != null && source.startsWith("content://")) {
            if (!photoReady || opened == null || (bound154 != null && bound154 != opened.sha)) {
                store.onFailed("保存照片编辑", IllegalStateException("原片未就绪或已变化，请确认原片后再调整。"))
                return
            }
            bound154 = opened.sha
        }
        // A follow/switch may dispose this page before the first frame of the new edit.
        // Seal its manual hold before the Room save can make it visible to a film export.
        if (changed && source != null && manual202.gate.needsHold203(history.current, next.current))
            store.manualBlocks202.record(source, next.current, true)
        history = next
        if (!changed) return
        if (source == null) {
            if (next.current != store.sampleDraft.value || !store.draftPreview.value) store.saveDraft(next.current)
        } else {
            editorUi?.revise(source, next)
            store.pauseFilm()
            store.editorScope.launch {
                try { EditorBatch154.save(store.database, source, next.current, opened != null, opened?.sha) }
                catch (e: Exception) {
                    if (e is CancellationException) throw e
                    withContext(Dispatchers.Main.immediate) {
                        if (history === next) {
                            draft = null
                            photoReady = false
                            photoFailure = "未保存此次调整，请重新打开原片。"
                        }
                    }
                    store.onFailed("保存照片编辑", e)
                }
            }
        }
    }
    fun edit(next: FinishRecipe, group: String? = null) {
        if(RapidPreviewLab.probe!=null)RapidPreviewLab.eventNs=System.nanoTime()
        if (dragging) draft = next
        else applyHistory(history.edit(next, SystemClock.uptimeMillis(), group))
    }
    fun gesture(active: Boolean) {
        if(RapidPreviewLab.probe!=null)RapidPreviewLab.eventNs=System.nanoTime()
        dragging = active
        if (active && source != null) store.pauseFilm()
        if (!active) {
            draft?.let { applyHistory(history.edit(it, SystemClock.uptimeMillis())) }
            draft = null
        }
    }
    if(RapidPreviewLab.probe!=null&&state.visible){
        val editProbe=remember(source,recipe,dragging){
            RapidPreviewLab.Edits(if(source==null)"sample" else "gallery", source,{recipe},::edit,::gesture)
        }
        SideEffect{RapidPreviewLab.edits=editProbe}
        DisposableEffect(editProbe){
            onDispose{if(RapidPreviewLab.edits===editProbe)RapidPreviewLab.edits=null}
        }
    }
    LaunchedEffect(autoPreview) {
        if (source == null && history.current != autoPreview) {
            draft = null
            dragging = false
            history = RecipeHistory(autoPreview)
        }
    }
    LaunchedEffect(source) {
        if (source != null) try {
            val (value, binding) = withContext(store.editDispatcher) {
                val edit = store.studio.get(source)
                edit.editorRecipe63() to EditorBatch154.identity(edit)
            }
            bound154 = binding
            history = editorUi?.journal(source, value) ?: RecipeHistory(value)
            photoReady = true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            photoFailure = e.message ?: "无法读取此照片的编辑记录"
        }
    }
    var panel by rememberSaveable { mutableStateOf<Panel?>(if (source == null) Panel.COLOR else null) }
    var sampling by remember { mutableStateOf(false) }
    LaunchedEffect(panel) { if (panel != Panel.ADJUST) sampling = false }
    var kind by rememberSaveable { mutableStateOf(Pick.PHOTO) }
    var scope by rememberSaveable { mutableStateOf(RecipeScope.ALL) }
    fun setSample(uri: Uri?) {
        uri?.let {
            if (it.scheme == "content") runCatching {
                store.context.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        store.saveSampleUri(uri)
        samplePhoto = uri
    }
    LaunchedEffect(state.cameraPhoto) {
        if (source == null) state.cameraPhoto?.let { uri ->
            setSample(uri)
            callbacks.onCameraPhotoConsumed()
        }
    }
    var pendingLook by remember { mutableStateOf<StudioLook?>(null) }
    var editingLook by remember { mutableStateOf<StudioLook?>(null) }
    val looks by store.looks.collectAsStateWithLifecycle()
    pendingLook?.let { item ->
        var title by remember(item) { mutableStateOf(item.name.take(24)) }
        val valid = title.isNotBlank() && looks.none { it != editingLook && it.name == title.trim() }
        AlertDialog(onDismissRequest = { pendingLook = null },
            title = { Text(if (editingLook == null) "添加到我的滤镜" else "管理滤镜") },
            text = {
                OutlinedTextField(title, { title = it.take(24) }, singleLine = true, isError = !valid,
                    label = { Text("显示名称") }, supportingText = { if (!valid) Text("请输入不重复的名称") })
            },
            confirmButton = {
                NLinkActionButton(onClick = {
                    store.updateLook(editingLook, item.copy(name = title.trim()))
                    pendingLook = null
                }, enabled = valid) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (editingLook != null) NLinkActionButton(onClick = {
                        store.updateLook(editingLook, null)
                        pendingLook = null
                    }) { Text("移出列表", color = MaterialTheme.colorScheme.error) }
                    NLinkActionButton(onClick = { pendingLook = null }) { Text("取消") }
                }
            })
    }
    var message by remember { mutableStateOf("") }
    var fonts by remember { mutableStateOf(store.files.fonts()) }
    val ui = rememberCoroutineScope()
    val files = store.files
    var busy by remember { mutableStateOf(false) }
    var imported by remember { mutableIntStateOf(-1) }
    var importJob by remember { mutableStateOf<Job?>(null) }

    fun operation(action: suspend () -> String) {
        if (busy) return
        ui.launch {
            busy = true
            message = ""
            try {
                message = action()
                fonts = files.fonts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "文件读取失败"
            } catch (_: OutOfMemoryError) {
                message = "内存不足，请选择社交尺寸后重试"
            } finally { busy = false }
        }
    }

    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !busy) {
            importJob = ui.launch {
                busy = true
                imported = 0
                message = ""
                try {
                    message = withContext(Dispatchers.IO) {
                        store.library.importTree(uri) { imported = it }
                    }
                } catch (e: CancellationException) {
                    message = "已取消导入"
                    throw e
                } catch (e: Exception) {
                    message = e.message ?: "文件夹读取失败"
                } finally {
                    imported = -1
                    busy = false
                }
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) operation {
            val before = recipe
            val selection = kind
            val mode = scope
            if (selection == Pick.PHOTO) {
                setSample(uri)
                ""
            } else {
                val m = before.marks
                val updated = withContext(Dispatchers.IO) {
                    when (selection) {
                        Pick.CUBE, Pick.NP3 -> before.copy(
                            color = before.color.withLook47(files.color(uri, selection == Pick.NP3)))
                        Pick.STAMP -> before.copy(marks = m.copy(
                            stamp = (m.stamp ?: StampMark()).copy(imageUri = files.stamp(uri))))
                        Pick.SIGNATURE_FONT -> before.copy(marks = m.copy(
                            signature = (m.signature ?: SignatureMark()).copy(fontId = files.font(uri))))
                        Pick.WATERMARK_FONT -> before.copy(marks = m.copy(
                            watermark = (m.watermark ?: WatermarkMark()).copy(fontId = files.font(uri))))
                        Pick.PLATE_FONT -> before.copy(layout = before.layout.setOption("font", files.font(uri)))
                        Pick.PRESET -> files.import(uri, before, mode)
                        Pick.PHOTO -> before
                    }
                }
                edit(updated)
                if (selection == Pick.CUBE || selection == Pick.NP3) {
                    val title = updated.color.np3?.displayName ?: withContext(Dispatchers.IO) {
                        files.name(uri).substringBeforeLast('.')
                    }
                    editingLook = null
                    pendingLook = StudioLook(title, updated.color.onlyLook47())
                }
                if (selection == Pick.PRESET) "已套用 · ${mode.label}" else "已导入"
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) operation {
            val snapshot = recipe
            withContext(Dispatchers.IO) { files.export(uri, snapshot) }
            "配方已保存"
        }
    }
    val parameters = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val ref = recipe.color.np3
        if (uri != null && ref != null) operation {
            val size = withContext(Dispatchers.IO) { files.exportParameters(uri, ref) }
            "已另存纯参数版 · $size 字节。相机兼容性需实测。"
        }
    }
    fun pick(value: Pick) {
        kind = value
        message = ""
        runCatching { open.launch(arrayOf(if (value == Pick.STAMP) "image/*" else "*/*")) }
            .onFailure { message = "无法打开文件选择器" }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) setSample(it)
    }
    LaunchedEffect(message) {
        if (message.isNotBlank()) NlFeedback.show(store.context, message, long = true)
    }
    fun readyToPublish202(): Boolean {
        val reason=manual202.saveMessage(recipe) ?: return true
        sheet=null
        NlFeedback.show(store.context,reason,long=true)
        return false
    }
    fun publish() {
        if(!readyToPublish202())return
        val uri = photo ?: return
        val origin = save153.current() ?: run {
            message = "原片尚未就绪，请等待照片打开后再保存。"
            return
        }
        val snapshot = if (source == null) recipe.copy(export = config.output) else recipe
        sheet = null
        if (source != null && selection != null) {
            store.exportPhoto(selection, snapshot, origin.sha)
            return
        }
        val expected150 = origin.sha
        operation {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                var warning = ""
                store.io.withEditorDigest150(uri, expected150) {
                    store.io.publish(uri, files.name(uri), snapshot, null, { warning = it }, { job.ensureActive() })
                }
                if (warning.isBlank()) "副本已保存到相册 · NLinkStudio" else "副本已保存 · $warning"
            }
        }
    }

    if (savePreset) SaveStudioPreset(recipe.meta.displayName,
        rebindFaces = recipe.color.portrait?.let { !it.personBound282 && it.steps.any { s -> s.selectedSource.isNotEmpty() } }==true,
        peopleSnapshot = recipe.color.portrait?.personBound282==true, onClose = { savePreset = false }) { name ->
        store.savePreset(name, recipe)
    }
    sheet?.let { page ->
        StudioSheet(page, store, state, callbacks, auto, {
            store.settings.autoFinishEnabled = it
            auto = it
            if (!it) store.pipeline.cancel()
        }, if (source == null) config.output else recipe.export,
            { if (source != null) edit(recipe.copy(export = it), "output")
              else if (it.ultraHdr && !config.output.ultraHdr && people282.state?.enabled!=false)
                  store.onWarning("请先确认按人物模式已关闭，再开启自动出片 HDR。")
              else store.configureAuto(config.copy(output = it)) },
            { sheet = it }, ::publish,
            gallery = {
                sheet = null
                runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { pick(Pick.PHOTO) }
            },
            file = { sheet = null; pick(Pick.PHOTO) },
            sample = if (samplePhoto == null) null else { { sheet = null; setSample(null) } },
            hdrPeople282=hdrPeople282)
    }
    if (!state.visible) return
    val c = NLinkTheme.colors
    val host = androidx.compose.ui.platform.LocalContext.current.mainActivity()
    var syncOpen by rememberSaveable { mutableStateOf(false) }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    val recordFlow = remember(source) { source?.let { store.studio.observe(it) } }
    val record = recordFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    if (film != null && source != null && editorUi != null) {
        // This is the single-photo library route. Auto Studio retains its existing controls and source workflow below.
        val e = editorUi
        var gallerySampling by rememberSaveable { mutableStateOf(false) }
        var targetAxis by remember(source,e.page) { mutableStateOf<TargetMixerAxis?>(null) }
        var targetDraft by remember(source,e.page){mutableStateOf<FinishRecipe?>(null)}
        var targetBase by remember(source,e.page){mutableStateOf<FinishRecipe?>(null)}
        fun endTarget(commit:Boolean){
            val candidate=targetDraft
            val origin=targetBase
            targetDraft=null;targetBase=null
            if(commit&&candidate!=null&&origin==history.current&&candidate!=origin)
                applyHistory(history.edit(candidate,SystemClock.uptimeMillis()))
        }
        var sampleX by rememberSaveable { mutableFloatStateOf(.5f) }
        var sampleY by rememberSaveable { mutableFloatStateOf(.5f) }
        val presetPreview = e.presetPreview(source)
        val pendingCrop = e.cropPreview(source)
        var uprightTools by remember(source,e.page){mutableStateOf(false)}
        var uprightGuided by remember(source,e.page){mutableStateOf(false)}
        var uprightLines by remember(source,e.page){mutableStateOf(emptyList<PerspectiveGuide>())}
        var uprightSelected by remember(source,e.page){mutableIntStateOf(-1)}
        val localPage=e.page==GalleryPage.MASKS||e.page==GalleryPage.REPAIR
        var maskIndex by rememberSaveable(source.toString()) { mutableIntStateOf(0) }
        var maskRadius by rememberSaveable { mutableFloatStateOf(.045f) }
        var eraseMask by rememberSaveable { mutableStateOf(false) }
        var showMaskRange by rememberSaveable {mutableStateOf(true)}
        var rasterBrush by rememberSaveable {mutableStateOf(false)}
        var repairKind by rememberSaveable { mutableStateOf(LocalRepairKind.HEAL) }
        var repairIndex by rememberSaveable(source.toString()) { mutableIntStateOf(0) }
        var repairRadius by rememberSaveable { mutableFloatStateOf(.027f) }
        var cloneOrigin by remember(source) { mutableStateOf<LocalPoint?>(null) }
        class CachedSubject(val image:android.graphics.Bitmap,val optics:OpticsChoice,
            val repairs:List<LocalRepair>,val raster:LocalRaster?)
        var subjectCache by remember(source) { mutableStateOf<CachedSubject?>(null) }
        var subjectJob by remember(source){mutableStateOf<Job?>(null)}
        var subjectRunning by remember(source){mutableStateOf(false)}
        var aiStage47 by remember(source){mutableStateOf("")}
        var objectMode by remember(source,e.page) { mutableStateOf(false) }
        var objectPositive by remember(source,e.page) { mutableStateOf(true) }
        var objectPoints by remember(source,e.page) { mutableStateOf(emptyList<LocalObjectSelection.Prompt>()) }
        var objectDraft by remember(source,e.page) { mutableStateOf<LocalRaster?>(null) }
        DisposableEffect(source,e.page) {
            onDispose {subjectJob?.cancel();LocalObjectSelection.invalidate()}
        }
        fun openObject() {
            val missing=listOf(LocalSemanticSelection.Mode.OBJECT_ENCODER,LocalSemanticSelection.Mode.OBJECT_DECODER)
                .firstOrNull{!LocalSemanticSelection.installed(store.context,it)}
            if(missing!=null){
                com.nikonlink.app.ui.settings.MaskModelsActivity.open(host ?: store.context,MaskModelGroup.OBJECT)
            } else {
                objectMode=true;objectPoints=emptyList();objectDraft=null;objectPositive=true
                store.pauseFilm()
            }
        }
        data class ObjectFrame(val visible:String,val identity:Int,val width:Int,val height:Int,val optics:OpticsChoice,
            val repairs:List<LocalRepair>)
        fun evaluateObject(points:List<LocalObjectSelection.Prompt>, decoded:FinishIo.Decoded?) {
            if(decoded==null||subjectRunning||busy)return
            objectPoints=points;objectDraft=null
            if(points.none{it.add})return
            val state=history.current
            val key=ObjectFrame(source.toString(),System.identityHashCode(decoded.bitmap),decoded.bitmap.width,decoded.bitmap.height,
                state.photoLocal.optics,state.photoLocal.repairs)
            subjectRunning=true
            aiStage47="正在准备物体选区"
            subjectJob=ui.launch {
                var owned:android.graphics.Bitmap?=null
                try {
                    withContext(NonCancellable+Dispatchers.Default){
                        val original=decoded.bitmap
                        val optical=store.io.corrected(original,decoded,state)
                        var alt:android.graphics.Bitmap?=null
                        try {
                            owned=LocalDevelop.repair(optical,state.photoLocal.repairs).also{alt=it}
                                .copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                        }finally{
                            alt?.takeIf{it!==original&&it!==optical}?.recycle()
                            if(optical!==original)optical.recycle()
                        }
                    }
                    val input=requireNotNull(owned);owned=null
                    aiStage47="正在识别点选物体"
                    val selected=LocalObjectSelection.detectOwned(store.context,key,input,points)
                    ensureActive()
                    if(objectMode&&e.page==GalleryPage.MASKS&&history.current==state&&objectPoints==points){
                        objectDraft=selected.raster
                        if(selected.raster==null)message="未找到该物体，请调整点选"
                    }
                }catch(c:CancellationException){throw c}
                catch(t:Exception){message=t.message?:"物体点选失败"}
                finally{owned?.recycle();subjectRunning=false}
            }
        }
        fun cancelObject(){
            subjectJob?.cancel();LocalObjectSelection.invalidate();objectMode=false;objectDraft=null;objectPoints=emptyList()
        }
        fun commitObject(){
            val mask=objectDraft?:return
            val current=history.current
            if(!objectMode||subjectRunning||current.photoLocal.masks.size>=12)return
            val tag="sam-l0."+LocalSemanticSelection.Mode.OBJECT_ENCODER.hash
            val added=current.photoLocal.masks+LocalMask(LocalMaskKind.OBJECT,raster=mask,modelTag=tag)
            applyHistory(history.edit(current.copy(photoLocal=current.photoLocal.copy(masks=added)),SystemClock.uptimeMillis()))
            maskIndex=added.lastIndex;LocalObjectSelection.invalidate();objectMode=false;objectDraft=null;objectPoints=emptyList()
        }
        fun startSubjectMask(decoded:FinishIo.Decoded?,kind:LocalMaskKind=LocalMaskKind.SUBJECT) {
            val semantic=when(kind){
                LocalMaskKind.PERSON -> LocalSemanticSelection.Mode.PERSON
                LocalMaskKind.SKY -> LocalSemanticSelection.Mode.SKY
                else -> null
            }
            val background=kind==LocalMaskKind.BACKGROUND
            if(!MaskModels.suggestedReady(store.context,semantic?.model ?: MaskModel.SUBJECT)){
                val group=when(semantic){
                    LocalSemanticSelection.Mode.PERSON->MaskModelGroup.PERSON
                    LocalSemanticSelection.Mode.SKY->MaskModelGroup.SKY
                    else->MaskModelGroup.SUBJECT
                }
                subjectCache=null
                com.nikonlink.app.ui.settings.MaskModelsActivity.open(host ?: store.context,group)
                return
            }
            if(decoded==null||subjectRunning||busy||recipe.photoLocal.masks.size>=12)return
            val snapshot=history.current
            subjectRunning=true
            aiStage47="正在准备蒙版图像"
            store.pauseFilm()
            subjectJob=ui.launch {
                var owned:android.graphics.Bitmap?=null
                try {
                    val cached=subjectCache?.takeIf { semantic==null&&it.image===decoded.bitmap &&
                        it.optics==snapshot.photoLocal.optics&&it.repairs==snapshot.photoLocal.repairs }
                    if(cached==null) withContext(NonCancellable+Dispatchers.Default) {
                        val original=decoded.bitmap
                        val optical=store.io.corrected(original,decoded,snapshot)
                        var repaired:android.graphics.Bitmap?=null
                        try {
                            owned=LocalDevelop.repair(optical,snapshot.photoLocal.repairs).also{repaired=it}
                                .copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                        }finally {
                            repaired?.takeIf { it!==optical&&it!==original }?.recycle()
                            if(optical!==original)optical.recycle()
                        }
                    }
                    val subject=if(cached!=null)cached.raster else {
                        aiStage47="正在识别"+(semantic?.label?:"主体")
                        val input=requireNotNull(owned);owned=null
                        if(semantic==null)SubjectSelection.detectOwned(store.context,input)
                        else LocalSemanticSelection.detectOwned(store.context,semantic,input).raster
                    }
                    ensureActive()
                    aiStage47=if(background)"正在提取背景" else "正在应用蒙版"
                    val mask=if(background) withContext(Dispatchers.Default) { LocalRaster.background(subject) } else subject
                    ensureActive()
                    if(history.current!=snapshot||e.page!=GalleryPage.MASKS) {
                        message="图像已切换或调整，未应用 AI 蒙版"
                    } else {
                        if(cached==null&&semantic==null)subjectCache=CachedSubject(decoded.bitmap,snapshot.photoLocal.optics,snapshot.photoLocal.repairs,subject)
                        if(mask==null) message=when{
                            background -> "背景不明确，照片没有修改"
                            semantic!=null -> "没有识别到"+semantic.label+"，照片没有修改"
                            else -> "未识别到清晰主体，照片没有修改"
                        }
                        else {
                            val tag=(semantic?.id ?: "u2netp")+"."+(semantic?.hash ?: SubjectSelection.modelSha)
                            val added=snapshot.photoLocal.masks+LocalMask(kind,raster=mask,modelTag=tag)
                            applyHistory(history.edit(snapshot.copy(photoLocal=snapshot.photoLocal.copy(masks=added)),
                                SystemClock.uptimeMillis()))
                            maskIndex=added.lastIndex
                        }
                    }
                }catch(cancelled:CancellationException){throw cancelled}
                catch(t:Throwable){message=t.message ?: "本地主体识别失败"}
                finally{owned?.recycle();subjectRunning=false}
            }
        }
        fun commitLocal(value:PhotoLocal,tag:String?) { edit(recipe.copy(photoLocal=value),tag) }
        val displayRecipe = if(localPage) recipe.copy(color=recipe.color.copy(reshape=null),photoCrop=PhotoCrop(),layout=LayoutLayer(),marks=MarksLayer())
            else targetDraft ?: presetPreview ?: recipe.copy(photoCrop = pendingCrop ?: recipe.photoCrop)
        fun applyLocalGesture(path:List<LocalPoint>,original:FinishIo.Decoded?) {
            if(path.isEmpty())return
            val local=recipe.photoLocal
            if(e.page==GalleryPage.MASKS) {
                if(objectMode){
                    if(path.size<=4&&objectPoints.size<16) {
                        evaluateObject(objectPoints+LocalObjectSelection.Prompt(path.first(),objectPositive),original)
                    }
                    return
                }
                val m=local.masks.getOrNull(maskIndex)?:return
                val next=if(rasterBrush&&m.raster!=null) {
                    if(m.strokes.size>=64)return
                    m.copy(strokes=m.strokes+LocalStroke(path,maskRadius,eraseMask))
                } else when(m.kind) {
                    LocalMaskKind.BRUSH -> if(m.strokes.size<64)
                        m.copy(strokes=m.strokes+LocalStroke(path,maskRadius,eraseMask)) else return
                    LocalMaskKind.LINEAR,LocalMaskKind.RADIAL -> if(path.size>=2&&path.first()!=path.last())
                        m.copy(start=path.first(),end=path.last()) else return
                    LocalMaskKind.LUMINANCE,LocalMaskKind.SUBJECT,LocalMaskKind.BACKGROUND,LocalMaskKind.PERSON,LocalMaskKind.SKY,LocalMaskKind.OBJECT -> return
                    LocalMaskKind.COLOR -> {
                        val decoded=original?:return
                        val snapshot=history.current
                        val chosenIndex=maskIndex
                        val seed=path.first()
                        operation {
                            val result=withContext(Dispatchers.Default) {
                                val base=store.io.corrected(decoded.bitmap,decoded,snapshot)
                                var repaired:android.graphics.Bitmap?=null
                                try {
                                    LocalDevelop.colorRegion(LocalDevelop.repair(base,snapshot.photoLocal.repairs).also{repaired=it},
                                        seed,m.tolerance)
                                }finally {
                                    repaired?.takeIf{it!==base&&it!==decoded.bitmap}?.recycle()
                                    if(base!==decoded.bitmap)base.recycle()
                                }
                            }
                            // Selection is committed to the photo/version that created the request.
                            if(history.current!=snapshot) "照片调整已变更，请重新取样"
                            else {
                                commitLocal(local.copy(masks=local.masks.mapIndexed{i,k->
                                    if(i==chosenIndex)m.copy(raster=result,start=seed)else k}),null)
                                ""
                            }
                        }
                        return
                    }
                }
                commitLocal(local.copy(masks=local.masks.mapIndexed{i,x->if(i==maskIndex)next else x}),null)
            } else if(e.page==GalleryPage.REPAIR) {
                if(repairKind==LocalRepairKind.CLONE&&cloneOrigin==null){cloneOrigin=path.first();return}
                if(local.repairs.size>=32)return
                val origin=cloneOrigin.takeIf{repairKind==LocalRepairKind.CLONE}
                val repairs=local.repairs+LocalRepair(repairKind,LocalStroke(path,repairRadius),origin)
                commitLocal(local.copy(repairs=repairs),null)
                repairIndex=repairs.lastIndex
                cloneOrigin=null
            }
        }
        fun cancelCrop() {
            if(uprightGuided){uprightGuided=false;uprightSelected=-1;return}
            e.clearCrop(source); e.page = GalleryPage.MAIN
        }
        fun applyCrop() {
            val value = e.cropPreview(source) ?: return
            if(uprightGuided)return
            cancelCrop()
            applyHistory(history.edit(history.current.copy(photoCrop = value), SystemClock.uptimeMillis()))
        }
        fun stagePreset(next: FinishRecipe) {
            store.pauseFilm()
            e.stagePreset(source, next)
        }
        fun applyPreset() {
            val candidate = e.presetPreview(source) ?: return
            e.clearPreset(source)
            edit(candidate, "gallery.preset")
        }
        val galleryZoom=e.zoom(source)
        val precisePreview=gallerySampling||e.precision!=null||(e.page==GalleryPage.CROP&&!e.cropResult)||e.page==GalleryPage.REPAIR||
            (e.page==GalleryPage.MIXER&&targetAxis!=null)
        val trial89=remember(store,source) {
            com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                java.io.File(store.context.cacheDir,"editor89-exposure").isFile &&
                !java.io.File(store.context.cacheDir,"aes40-pointer").isFile &&
                !java.io.File(store.context.cacheDir,"aes30-direct").isFile
        }
        val preview = if (photoReady) rememberPreview(store, photo, displayRecipe, dragging,
            fit=(localPage||galleryZoom.scale<=1.05f)&&!precisePreview,kind="gallery",
            allowGrid18=!precisePreview && !localPage && !e.histogram,trial89=trial89,manual202=manual202) else remember { StudioImage() }
        val waiting202 by manual202.gate.pending.collectAsState()
        val ready202 by manual202.gate.ready.collectAsState()
        val layer202=recipe.color.portrait
        LaunchedEffect(manual202,photoReady,dragging,layer202,displayRecipe.color.portrait,waiting202,ready202){
            if(photoReady && !dragging && layer202?.active==true && displayRecipe.color.portrait==layer202)
                manual202.record(recipe,waiting202,ready202)
        }
        val profileEditor=RapidPreviewLab.profiling
        val composeSection=if(profileEditor)android.os.Debug.threadCpuTimeNanos() else 0L
        val current154 = preview.input.takeIf { photoReady }
        val conflict154 = bound154 != null && current154 != null && bound154 != save153.ready(current154)?.sha
        if (conflict154) SideEffect {
            photoFailure = "原片与编辑记录不一致，请重新确认原片。"
            photoReady = false
        }
        val decoded = current154.takeUnless { conflict154 }
        DisposableEffect(save153, preview) {
            save153.attach { preview.input }
            onDispose { save153.release() }
        }
        // Compose key(...) calls hashCode() every composition. Decoded's data-class hash
        // recursively hashes the entire RAW FloatArray. The generation token tracks the
        // same decode lifetime without touching any pixels on the UI thread.
        val decodedToken=remember(decoded){Any()}
        val sensor=decoded?.rawPreview
        val legacyHdr=RapidPreviewLab.profiling&&RapidPreviewLab.legacyHdrProfile
        val rawHdrIndex by produceState<Pair<NikonRaw.Preview,RawHdrIndex>?>(null,sensor,legacyHdr) {
            if(sensor!=null&&!legacyHdr&&android.os.Build.VERSION.SDK_INT>=34){
                value=withContext(Dispatchers.Default) {
                    val job=currentCoroutineContext()
                    sensor to sensor.prepareHdrIndex { job.ensureActive() }
                }
            }else value=null
        }
        val hdrSettings=displayRecipe.color.adjust.basic
        val hdrControls=BasicAdjust(exposure=hdrSettings.exposure,temperature=hdrSettings.temperature,
            tint=hdrSettings.tint,sample=hdrSettings.sample)
        val legacyHdrCap by produceState(false,sensor,if(legacyHdr)hdrSettings else null,legacyHdr) {
            value=false
            if(sensor!=null&&legacyHdr&&android.os.Build.VERSION.SDK_INT>=34) {
                value=withContext(Dispatchers.Default) {
                    val start=System.nanoTime()
                    val old=sensor.hdrEvidence(hdrSettings)
                    RapidPreviewLab.record("hdr-legacy-full",System.nanoTime()-start)
                    old.overWhite>=8&&old.maximum>=1.01
                }
            }
        }
        val realIndex=rawHdrIndex?.takeIf{it.first===sensor}?.second
        val isGainMapSource=remember(decoded){android.os.Build.VERSION.SDK_INT>=34&&decoded?.bitmap?.hasGainmap()==true}
        val indexCap=remember(realIndex,hdrControls){
            realIndex?.let { index->
                val start=if(RapidPreviewLab.profiling)System.nanoTime() else 0L
                val gain=BasicTone.gains(hdrControls).scale(Math.pow(2.0,hdrControls.exposure.toDouble().coerceIn(-5.0,5.0)))
                index.eligible(gain.r,gain.g,gain.b).also {
                    if(start!=0L)RapidPreviewLab.record("hdr-index-query",System.nanoTime()-start)
                }
            }==true
        }
        val hdrCapability=android.os.Build.VERSION.SDK_INT>=34&&(isGainMapSource||if(legacyHdr)legacyHdrCap else indexCap)
        var hdrShow by remember(source,e.page){mutableStateOf(false)}
        // One latest request per decoded source. Keep its previous valid frame while its replacement
        // computes; a change of source or mode discards the entire frame owner, never flashes an old photo.
        val hdrGate59 = HdrPreview59(
            hdrCapability && (hdrShow || e.page == GalleryPage.LIGHT), hdrShow,
            decoded != null, recipe, displayRecipe,
        )
        val hdrOutput = remember(source,e.page,decodedToken,hdrGate59.active) {
            mutableStateOf<android.graphics.Bitmap?>(null)
        }
        val hdrWanted = remember(displayRecipe){displayRecipe.copy(export=displayRecipe.export.copy(ultraHdr=true))}
        val latestHdr by rememberUpdatedState(hdrWanted)
        LaunchedEffect(source,e.page,hdrShow,decodedToken,hdrWanted,hdrGate59.active) {
            if(!hdrShow)return@LaunchedEffect
            if(!hdrGate59.active || decoded==null || android.os.Build.VERSION.SDK_INT<34){
                hdrShow=false
                return@LaunchedEffect
            }
            val owned=java.util.concurrent.atomic.AtomicReference<android.graphics.Bitmap?>()
            try{
                val scope=currentCoroutineContext()
                val output=runInterruptible(hdrPreviewLane) {
                    store.io.previewHdr(decoded,hdrWanted){scope.ensureActive()}.also{owned.set(it)}
                }
                ensureActive()
                if(latestHdr==hdrWanted){hdrOutput.value=output;owned.set(null)}
            }catch(c:CancellationException){throw c}
            catch(e:Exception){ensureActive();message=e.message ?: "无法生成真实 HDR 预览";hdrShow=false}
            finally{owned.getAndSet(null)?.recycle()}
        }
        val hdrView=hdrOutput.value.takeIf { hdrGate59.visible(galleryZoom.originalDetail,e.comparing) }
        DisposableEffect(host,hdrShow,hdrView!=null) {
            val window=host?.window
            val previous=if(android.os.Build.VERSION.SDK_INT>=26)window?.colorMode else null
            val apply=hdrShow&&hdrView!=null&&android.os.Build.VERSION.SDK_INT>=34&&
                host?.display?.isHdr==true&&window!=null&&previous!=null
            if(apply)window.colorMode=android.content.pm.ActivityInfo.COLOR_MODE_HDR
            onDispose{if(apply&&previous!=null)window?.colorMode=previous}
        }
        val guideSnapshot=targetBase ?: history.current
        val targetGuideRecipe=guideSnapshot.copy(
            color=guideSnapshot.color.copy(develop=guideSnapshot.color.develop.copy(
                mixer=List(8){DevelopHsl()},monochrome=false,grading=DevelopGrading()),
                finishing=DevelopFinish()),
            photoLocal=guideSnapshot.photoLocal.copy(masks=emptyList()),marks=MarksLayer())
        val targetPortrait202=guideSnapshot.color.portrait?.active==true
        val guideEnabled=targetAxis!=null&&e.page==GalleryPage.MIXER&&
            (!targetPortrait202 || (ready202 && manual202.gate.ready(guideSnapshot)))
        val targetGuide by produceState<android.graphics.Bitmap?>(null,decoded,guideEnabled,targetGuideRecipe){
            value=null
            // The separate neutral mixer guide has no portrait worker. Sample the
            // displayed, already-rendered frame instead of preparing another face.
            if(decoded==null||!guideEnabled||targetPortrait202)return@produceState
            var own:android.graphics.Bitmap?=null
            try {
                withContext(NonCancellable+Dispatchers.Default) {
                    val made=store.io.preview(decoded,targetGuideRecipe)
                    own=if(made!==decoded.bitmap)made else made.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                }
                ensureActive();value=own
                awaitCancellation()
            }finally{own?.recycle()}
        }
        val opticsChoice=recipe.photoLocal.optics
        val keyTick=if(profileEditor)System.nanoTime() else 0L
        val cropKey=if(profileEditor&&RapidPreviewLab.legacyDecodedKeyProfile)decoded else decodedToken
        val cropFrame by key(cropKey,opticsChoice,pendingCrop!=null) {
        produceState<android.graphics.Bitmap?>(null) {
            if(decoded==null||pendingCrop==null||opticsChoice.neutral) {
                value=null
                return@produceState
            }
            var owned:android.graphics.Bitmap?=null
            try {
                val original=decoded.bitmap
                val adjusted=withContext(Dispatchers.Default+NonCancellable) {
                    store.io.corrected(original,decoded,recipe).also {if(it!==original)owned=it}
                }
                value=adjusted
                kotlinx.coroutines.awaitCancellation()
            } finally {owned?.recycle()}
        } }
        if(profileEditor)RapidPreviewLab.record("compose-crop-key",System.nanoTime()-keyTick)
        val uprightSource=if(opticsChoice.neutral)decoded?.bitmap else cropFrame
        val pendingUpright=pendingCrop?.perspective
        fun solveUpright(guided:Boolean) {
            val input=uprightSource?:return
            val target=pendingCrop?:return
            if(guided&&uprightLines.size<2)return
            val lines=uprightLines.toList()
            operation {
                val result=withContext(Dispatchers.Default) {
                    if(guided)LightCraftUpright.guided(lines,input.width,input.height,target.perspective.constrain)
                    else LightCraftUpright.analyze(input,target.perspective.constrain)
                }
                val solved=result.perspective
                if(e.cropPreview(source)!=target) "裁剪已变更，请重新求解透视"
                else if(solved==null) "没有可靠的透视变化，请检查结构线或选择其他引导线"
                else {
                    e.stageCrop(source,target.copy(perspective=solved));e.cropResult=true
                    uprightGuided=false;uprightSelected=-1
                    ""
                }
            }
        }
        val uprightCropFrame by produceState<android.graphics.Bitmap?>(null,uprightSource,pendingUpright,uprightGuided){
            value=null
            if(uprightSource==null||pendingUpright==null||pendingUpright.isIdentity||uprightGuided) return@produceState
            var owned:android.graphics.Bitmap?=null
            try{
                withContext(Dispatchers.Default+NonCancellable){
                    owned=PhotoCrop(perspective=pendingUpright).render(uprightSource)
                        .takeIf{it!==uprightSource}
                }
                ensureActive();value=owned;awaitCancellation()
            }finally{owned?.recycle()}
        }
        if(profileEditor)RapidPreviewLab.record("compose-editor-hdr-geometry-cpu",android.os.Debug.threadCpuTimeNanos()-composeSection)
        val shownMask=if(objectMode) objectDraft?.let { LocalMask(LocalMaskKind.OBJECT,raster=it,feather=0f) }
            else recipe.photoLocal.masks.getOrNull(maskIndex).takeIf{showMaskRange&&e.page==GalleryPage.MASKS}
            ?.copy(exposure=0f,shadows=0f,highlights=0f,temperature=0f,saturation=0f,clarity=0f,sharpness=0f,
                contrast=0f,whites=0f,blacks=0f,tint=0f,hue=0f,texture=0f,dehaze=0f,denoise=0f)
        val overlayOptics=recipe.photoLocal.optics
        val overlayRepairs=recipe.photoLocal.repairs
        val maskCoverage by key(decodedToken,shownMask,overlayOptics,overlayRepairs) {
        produceState<android.graphics.Bitmap?>(null) {
            value=null
            if(decoded!=null&&shownMask!=null) value=withContext(Dispatchers.Default) {
                val rectified=store.io.corrected(decoded.bitmap,decoded,recipe)
                var repaired:android.graphics.Bitmap?=null
                try{LocalDevelop.overlay(shownMask,LocalDevelop.repair(rectified,recipe.photoLocal.repairs).also{repaired=it})}
                finally{
                    repaired?.takeIf{it!==rectified&&it!==decoded.bitmap}?.recycle()
                    if(rectified!==decoded.bitmap)rectified.recycle()
                }
            }
        }
        }
        val lookOnly = recipe.color.copy(adjust = Adjust())
        val balance by produceState<android.graphics.Bitmap?>(null, decoded, lookOnly, gallerySampling) {
            value = if (gallerySampling && decoded != null) withContext(Dispatchers.Default) {
                runCatching { ColorPipeline.apply(decoded.bitmap, lookOnly) }.getOrNull()
            } else null
        }
        fun confirmSample() {
            val image = balance ?: return
            runCatching { BasicTone.sample(image, sampleX, sampleY) }.onSuccess { picked ->
                val adj = recipe.color.adjust
                edit(recipe.copy(color = recipe.color.copy(adjust = adj.copy(basic =
                    adj.basic.copy(sample = picked, temperature = 0f, tint = 0f)))), "wb.sample")
                gallerySampling = false
            }.onFailure { message = it.message ?: "这个区域无法取样" }
        }
        fun cancelMomentary(): Boolean {
            when {
                objectMode -> cancelObject()
                targetAxis!=null -> {endTarget(false);targetAxis=null}
                e.cropPreview(source) != null -> cancelCrop()
                gallerySampling -> gallerySampling = false
                e.comparing -> e.comparing = false
                e.presetPreview(source) != null -> e.clearPreset(source)
                e.immersive -> e.immersive = false
                else -> return false
            }
            return true
        }
        fun returnToGallery() {
            if (dragging) gesture(false)
            e.page = GalleryPage.MAIN
            e.presetPath = GalleryPresetPath()
            e.exportPage = null
            e.exportDraft = null
            e.filmHidden = true
            host?.switchToTab(com.nikonlink.app.MainActivity.TAB_ALBUM)
        }
        fun toolbarBack() {
            if (cancelMomentary()) return
            val parent = e.page.developParent()
            if (parent == null) returnToGallery() else e.page=parent
        }
        fun editorBack() {
            if (cancelMomentary()) return
            e.page.developParent()?.let { e.page=it; return }
            if (e.page == GalleryPage.PRESETS && e.presetPath.kind != GalleryPresetKind.ROOT) {
                e.presetPath = e.presetPath.parent()
            } else if (e.page == GalleryPage.LAYOUT) {
                e.page = GalleryPage.MAIN
            } else returnToGallery()
        }
        fun browse(delta: Int) {
            if (e.presetPreview(source) != null || e.cropPreview(source) != null) return
            val current = film.film.indexOf(film.current)
            if (current >= 0) film.film.getOrNull(current + delta)?.let { next ->
                e.comparing = false
                e.precision = null
                e.exportPage = null
                e.exportDraft = null
                store.selectFilm(next)
            }
        }
        LaunchedEffect(e.precision) { if (e.precision != null) store.pauseFilm() }
        GalleryPrecisionDialog(e)
        if (syncOpen) SyncFilmDialog(store, film, source, recipe, onClose = { syncOpen = false })
        if (moreOpen) EditorMoreDialog(store, selection, film, record,
            onClose = { moreOpen = false }, onExport = { if(readyToPublish202())store.exportFilm(film.film) },
            histogram = e.histogram, toggleHistogram = { e.histogram = !e.histogram },
            photoActions = {
                photo?.let { EditorProxyPinRow(store,it) }
                key(source, decoded, history) {
                    var loading by remember { mutableStateOf(false) }
                    var failure by remember { mutableStateOf<String?>(null) }
                    val hasShot by produceState(false, source) {
                        value = withContext(Dispatchers.IO) {
                            try { store.captureRecipes256.has(source) }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (problem: Exception) {
                                store.onWarning("拍摄配方目录无法读取，请检查本机存储。")
                                false
                            }
                        }
                    }
                    val available = photoReady && !dragging && decoded?.editorOffline == false &&
                        save153.current() != null
                    if (hasShot) TextButton({ loading = true }, enabled = available && !loading) {
                        Text(if (loading) "正在恢复拍摄时配方…" else "恢复拍摄时配方")
                    }
                    TextButton({
                        moreOpen = false
                        edit(CaptureMapping256.restore(recipe, FinishRecipe.fresh63()))
                    }, enabled = available && !loading) { Text("还原原始状态") }
                    failure?.let { Text(it) }
                    if (loading) LaunchedEffect(Unit) {
                        // Closing the sheet, changing photo or making a newer edit cancels this job.
                        val start = history
                        val origin = save153.current()
                        try {
                            checkNotNull(origin)
                            val restored = CaptureMapping256.load(store, selection, origin.sha, decoded?.rawPreview != null)
                            ensureActive()
                            check(history === start && photoReady && !dragging && save153.current()?.let {
                                it.sha == origin.sha
                            } == true) { "照片或编辑已变化，请重新打开。" }
                            edit(CaptureMapping256.restore(start.current, restored))
                            moreOpen = false
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (problem: Exception) {
                            failure = problem.message ?: "无法恢复拍摄时配方，已保留当前调整。"
                            loading = false
                        }
                    }
                }
                TextButton({
                    galleryZoom.switchOriginalDetail()
                    moreOpen=false
                },enabled=photoReady){Text(if(galleryZoom.originalDetail&&!galleryZoom.detailPortrait)"退出原像素查看" else "查看原像素（不套用配方）")}
                val portraitForDetail=displayRecipe.color.portrait?.takeIf{it.active&&!it.nativeTexture}
                val exactPortraitSource=decoded?.let { original ->
                    !original.editorOffline&&(original.rawPreview!=null||
                        ((original.photo.filename.endsWith(".jpg",true)||original.photo.filename.endsWith(".jpeg",true))&&
                           (android.os.Build.VERSION.SDK_INT<34||!original.bitmap.hasGainmap())))
                }==true
                val mixSource=displayRecipe.color.portrait?.selectedSource
                val mixedBackend=rememberReviewMixedBackend(store.context,mixSource)
                val mixedForDetail=canShowReviewMixedOriginal(decoded,displayRecipe,mixedBackend)
                if(canShowReviewMixedOriginal(decoded,displayRecipe,false))ReviewMixedCpuOptIn(store,mixedBackend,mixSource)
                val shapeDetail54=canShowShapeDetail54(decoded,displayRecipe)
                if(shapeDetail54 || (exactPortraitSource&&portraitForDetail!=null&&
                    (canShowPortraitRegion(displayRecipe)||mixedForDetail)))TextButton({
                    galleryZoom.switchOriginalDetail(portrait=true)
                    moreOpen=false
                },enabled=photoReady){
                    Text(if(galleryZoom.detailPortrait)"退出原像素人像查看"
                        else if(shapeDetail54)"查看原尺寸塑形成片（不保存）"
                        else if(mixedForDetail)"查看原像素人像＋局部" else "查看原像素人像效果")
                } else if(displayRecipe.color.portrait?.active==true&&displayRecipe.photoLocal.masks.any{it.affectsPixels}) {
                    Text("人像与局部组合继续使用编辑代理")
                }
                RapidPreviewSwitch(store)
                LiveColorSwitch(store)
                RapidBoundedLocalSwitch(store)
                LocalGpuExportSwitch(store)
                ReviewExact45CpuSwitch(store)
                TextButton({
                    moreOpen = false
                    e.filmHidden = !e.filmHidden
                }) { Text(if (e.filmHidden) "显示胶片栏" else "隐藏胶片栏") }
                if (film.film.size > 1) TextButton({
                    moreOpen = false
                    syncOpen = true
                }, enabled = photoReady) { Text("同步效果") }
                TextButton({
                    if (film.follow && !film.paused) store.pauseFilm() else store.toggleFilm()
                    moreOpen = false
                }) {
                    Text(when {
                        film.paused && film.unseen > 0 -> "恢复跟随 +" + film.unseen
                        film.paused -> "恢复跟随"
                        film.follow -> "暂停跟随"
                        else -> "跟随最新"
                    })
                }
                TextButton({
                    moreOpen = false
                    e.page = GalleryPage.LAYOUT
                }, enabled = photoReady) { Text("版式与标注") }
                TextButton({
                    moreOpen = false
                    edit(recipe.copy(color = recipe.color.copy(adjust = Adjust())))
                }, enabled = photoReady && recipe.color.adjust != Adjust()) { Text("重置亮度和颜色调整") }
            })
        e.exportPage?.let { page ->
            val current = e.exportDraft ?: recipe.export
            val ticket = save153.menu
            fun closeExport() {
                save153.dismiss()
                e.exportPage = null
                e.exportDraft = null
            }
            if (ticket == null || !ticket.owns(decoded)) {
                SideEffect { closeExport() }
            } else GalleryExportSheet(page, selection, recipe, recipe.export, current,hdrCandidate=hdrCapability,
                onDraft = { e.exportDraft = it }, onSettings = {
                    e.exportDraft = recipe.export
                    e.exportPage = GalleryExportPage.SETTINGS
                }, onMain = {
                    e.exportDraft = null
                    e.exportPage = GalleryExportPage.MENU
                }, onClose = {
                    if (e.exportPage == GalleryExportPage.SETTINGS) {
                        e.exportDraft = null
                        e.exportPage = GalleryExportPage.MENU
                    } else closeExport()
                }, save = savePhoto@{ chosen ->
                    if(!readyToPublish202()){closeExport();return@savePhoto}
                    val origin = save153.take(ticket) ?: return@savePhoto
                    closeExport()
                    if (chosen == recipe.export) store.exportPhoto(selection, recipe, origin.sha)
                    else store.exportGalleryCopy(selection, recipe, chosen, origin.sha)
                }, share = sharePhoto@{ chosen ->
                    if(!readyToPublish202()){closeExport();return@sharePhoto}
                    val origin = save153.take(ticket) ?: return@sharePhoto
                    closeExport()
                    val snapshot = recipe.copy(export = chosen)
                    val shareSha150 = origin.sha
                    operation {
                        var warning = ""
                        val chooser = makeGalleryShare(store, selection, snapshot, shareSha150) { warning = it }
                        if (host != null) host.startActivity(chooser)
                        else store.context.startActivity(chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        warning
                    }
                }, storeDefault = { output -> edit(recipe.copy(export = output), "output") })
        }
        val galleryHandlesBack = sheet == null && e.exportPage == null && !syncOpen &&
            !moreOpen && !savePreset && e.precision == null && pendingLook == null
        val currentGalleryBack by rememberUpdatedState<() -> Boolean> {
            if (!galleryHandlesBack) false else {
                editorBack()
                true
            }
        }
        DisposableEffect(host, e) {
            // The activity's generic fallback can re-register after the Compose view
            // when DocumentsUI closes; route to this editor explicitly in that case.
            val unregister = host?.registerGalleryEditorBack { currentGalleryBack() }
            onDispose { unregister?.invoke() }
        }
        if (host == null) androidx.activity.compose.BackHandler(galleryHandlesBack) { currentGalleryBack() }
        GalleryEditorLayout(modifier, e, film, store, history, photoReady, gallerySampling, ::toolbarBack,
            onUndo = { if (e.presetPreview(source) != null) e.clearPreset(source) else applyHistory(history.undo()) },
            onRedo = { if (e.presetPreview(source) != null) e.clearPreset(source) else applyHistory(history.redo()) },
            exportReady153 = save153.ready(decoded) != null,
            onExport = {
                if (readyToPublish202() && save153.open(decoded)) {
                    e.exportDraft = null
                    e.exportPage = GalleryExportPage.MENU
                }
            },
            onMore = { if (pendingCrop == null) { e.clearPreset(source); moreOpen = true } },
            onSync = { e.clearPreset(source); syncOpen = true },
            presetPending = presetPreview != null, applyPreset = ::applyPreset,
            cropPending = pendingCrop != null, onCancelCrop = ::cancelCrop, onConfirmCrop = ::applyCrop,
            onToolPage = { next ->
                if (next in setOf(GalleryPage.MASKS,GalleryPage.REPAIR,GalleryPage.OPTICS)) {
                    e.clearPreset(source);e.comparing=false;e.immersive=false;store.pauseFilm()
                }
                if (next == GalleryPage.CROP) {
                    e.clearPreset(source)
                    e.comparing = false
                    e.immersive = false
                    e.cropResult = false
                    store.pauseFilm()
                    e.stageCrop(source, history.current.photoCrop)
                } else e.clearCrop(source)
            },
            cancelPreset = { e.clearPreset(source) },
            canAutoTone = decoded != null && !busy && !dragging && presetPreview == null,
            onAutoTone = {
                val image = decoded?.bitmap
                if (image != null && !busy && !dragging && e.presetPreview(source) == null) {
                    val before = history
                    store.pauseFilm()
                    operation {
                        val adjustment = withContext(Dispatchers.Default) {
                            decoded?.rawPreview?.tone(before.current.color.adjust.basic)
                                ?: LumenAutoTone.forBitmap(image, before.current.color.adjust.basic)
                        }
                        if (history !== before || dragging) {
                            "调整已变更，请重新运行自动影调"
                        } else {
                            val current = before.current
                            applyHistory(before.edit(current.copy(color = current.color.copy(
                                adjust = adjustment.applyTo(current.color.adjust),
                            )), SystemClock.uptimeMillis()))
                            e.page = GalleryPage.LIGHT
                            ""
                        }
                    }
                }
            },
            photo = { area ->
                // Keep the press owner mounted while HDR is hidden to show the original.
                val hdrHold = hdrGate59.active && hdrOutput.value != null && !galleryZoom.originalDetail &&
                    pendingCrop == null && photoReady
                Box(area.hdrHold60(decodedToken, hdrHold) { e.comparing = it }) {
                    if (!photoReady) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (photoFailure.isEmpty()) CircularProgressIndicator()
                        else Text(photoFailure, color = MaterialTheme.colorScheme.error)
                    } else if (pendingCrop != null && uprightGuided && uprightSource!=null) {
                        GalleryUprightPicture(uprightSource,uprightLines,uprightSelected,{lines,selection->
                            uprightLines=lines;uprightSelected=selection
                        },Modifier.fillMaxSize())
                    } else if (pendingCrop != null && !e.cropResult && decoded != null) {
                        val frame=if(pendingCrop.perspective.isIdentity)uprightSource else uprightCropFrame
                        if(frame!=null)
                            GalleryCropPicture(frame,pendingCrop,{e.stageCrop(source,it)},Modifier.fillMaxSize())
                        else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                    } else if (hdrHold && e.comparing && decoded != null) {
                        // Compare in the same Fit viewport, leaving saved SDR pan/zoom untouched.
                        Image(remember(decodedToken) { decoded.bitmap.asImageBitmap() }, "原片",
                            Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    } else if(hdrShow && hdrView!=null) {
                        val high=requireNotNull(hdrView)
                        Image(remember(high){high.asImageBitmap()},"HDR 预览",Modifier.fillMaxSize(),
                            contentScale=androidx.compose.ui.layout.ContentScale.Fit)
                    } else if(guideEnabled && preview.output!=null) {
                        val ref=if(targetPortrait202)preview.output else targetGuide
                        val axis=targetAxis
                        if(ref==null||axis==null) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
                        else GalleryTargetMixerPicture(requireNotNull(preview.output),ref,axis,
                            apply={ w,dp ->
                                val original=targetBase ?: history.current.also {targetBase=it;store.pauseFilm()}
                                targetDraft=original.copy(color=original.color.copy(develop=TargetMixer.edit(original.color.develop,axis,w,dp)))
                            },finish=::endTarget,empty={message="这里没有可取样的颜色"})
                    } else if(localPage && decoded!=null) {
                        val matchingCpu=preview.cpuOutputRecipe?.let {
                            it.photoCrop==displayRecipe.photoCrop&&it.layout==displayRecipe.layout&&
                                it.photoLocal.optics==displayRecipe.photoLocal.optics
                        }==true
                        val localBitmap=preview.output.takeIf{matchingCpu}?:decoded.bitmap
                        val positioned=preview.liveVisible||matchingCpu
                        GalleryLocalPicture(localBitmap,positioned&&!busy&&!subjectRunning,
                            cloneOrigin.takeIf { e.page==GalleryPage.REPAIR && repairKind==LocalRepairKind.CLONE },
                            "校正后完整照片",{applyLocalGesture(it,decoded)},Modifier.fillMaxSize(),maskCoverage,
                            markers=if(objectMode)objectPoints else emptyList(),
                            liveImage=preview.takeIf{e.page==GalleryPage.MASKS})
                    } else StudioPreview(
                        preview, Modifier.fillMaxSize(), displayRecipe, false, history, {}, ::applyHistory, ::edit,
                        editingLayout = e.page == GalleryPage.LAYOUT, gesture = ::gesture,
                        editor = true, onManual = store::pauseFilm, manual202 = manual202, minFacePreview208 = minFacePreview208, samplingImage = balance,
                        sampleBalance = { x, y -> sampleX = x; sampleY = y },
                        galleryInput = GalleryPhotoInput(galleryZoom, e.comparing, { e.comparing = it },
                            { if (e.immersive || e.page == GalleryPage.MAIN) e.immersive = !e.immersive },
                            ::browse, if (gallerySampling) Offset(sampleX, sampleY) else null),
                    )
                    EditorRaw47(selection,store,recipe,
                        photoReady && state.visible && !e.immersive && !e.comparing &&
                            !gallerySampling && pendingCrop==null && e.page==GalleryPage.MAIN,
                        Modifier.align(Alignment.TopCenter).padding(6.dp).widthIn(max=480.dp)
                    ){gesture(false);store.pauseFilm()}
                    if (decoded != null && decoded.sourceDescription.isNotEmpty() &&
                        !e.immersive && !e.comparing && pendingCrop == null && !gallerySampling)
                        Text(decoded.sourceDescription, Modifier.align(Alignment.BottomStart).padding(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall)
                    if (e.histogram && !e.immersive && !e.comparing && !gallerySampling) {
                        PhotoHistogram(preview.output ?: decoded?.bitmap,
                            Modifier.align(Alignment.TopEnd).padding(top = 50.dp, end = 8.dp).size(112.dp, 56.dp))
                    }
                    if (gallerySampling) Row(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ gallerySampling = false }) {
                            Icon(painterResource(R.drawable.ic_close), "取消取样")
                        }
                        Text("选择中性灰或白色", style = MaterialTheme.typography.labelLarge)
                        IconButton(::confirmSample, enabled = balance != null) {
                            Icon(painterResource(R.drawable.ic_check), "确认取样")
                        }
                    }
                }
            },
            tools = { page ->
                val gesture89:(Boolean)->Unit=if(preview.exposure89==null)::gesture else { active ->
                    gesture(active)
                    if(!active)preview.stopExposure89()
                }
                CompositionLocalProvider(LocalStudioGesture provides gesture89) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(subjectRunning) EditorStage47(aiStage47)
                    else if(!dragging && !busy && page==GalleryPage.PORTRAIT && photoReady &&
                        (displayRecipe.color.portrait?.active==true || displayRecipe.color.skinGuard?.active==true))
                        PortraitStage47(preview)
                    if (imported >= 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("正在导入文件夹 · " + imported + " 款", Modifier.weight(1f))
                        TextButton(onClick = { importJob?.cancel() }) { Text("取消") }
                    }
                    val saveColor: (ColorLayer, String?) -> Unit = { color, group ->
                        val next=recipe.copy(color=color)
                        edit(next,group)
                        if(preview.exposure89!=null && page==GalleryPage.LIGHT && group=="exposure" &&
                            dragging && draft==next && displayRecipe==recipe && !e.comparing &&
                            !precisePreview && !e.histogram) {
                            preview.touchExposure89(next,if(RapidPreviewLab.probe!=null)
                                RapidPreviewLab.eventNs else System.nanoTime())
                        }
                    }
                    fun saveDevelop(value: DevelopColor, group: String?) {
                        saveColor(recipe.color.copy(develop=value),group)
                    }
                    if (photoReady && (page==GalleryPage.MAIN || page==GalleryPage.PRESETS ||
                        page==GalleryPage.COLOR || page==GalleryPage.LIGHT)) StackNotice47((presetPreview?:recipe).color)
                    if (photoReady) when (page) {
                        GalleryPage.CROP -> if (pendingCrop != null) {
                            if(!uprightGuided) GalleryCropTools(pendingCrop,
                                { e.stageCrop(source, it) }, e.cropResult, { e.cropResult = !e.cropResult })
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                if(!uprightGuided) TextButton({uprightTools=!uprightTools}) {Text("透视矫正")}
                                if(uprightTools&&!uprightGuided) {
                                    TextButton({solveUpright(false)},enabled=uprightSource!=null&&!busy){Text("自动透视")}
                                    TextButton({
                                        uprightGuided=true;uprightLines=pendingCrop.perspective.guides
                                        uprightSelected=-1;e.cropResult=false
                                    },enabled=uprightSource!=null&&!busy){Text("引导式透视")}
                                    TextButton({e.stageCrop(source,pendingCrop.copy(perspective=PhotoPerspective()))},
                                        enabled=!pendingCrop.perspective.isIdentity&&!busy){Text("重置透视")}
                                }
                                if(uprightGuided) {
                                    TextButton({uprightGuided=false;uprightSelected=-1}){Text("取消引导")}
                                    TextButton({solveUpright(true)},enabled=uprightLines.size in 2..4&&!busy){Text("应用引导")}
                                    TextButton({uprightLines=uprightLines.filterIndexed {i,_->i!=uprightSelected};uprightSelected=-1},
                                        enabled=uprightSelected in uprightLines.indices){Text("删除引导线")}
                                    TextButton({uprightLines=emptyList();uprightSelected=-1},enabled=uprightLines.isNotEmpty()){Text("复位引导线")}
                                }
                                if(uprightTools) FilterChip(pendingCrop.perspective.constrain,{
                                    val next=!pendingCrop.perspective.constrain
                                    val p=pendingCrop.perspective.copy(constrain=next)
                                    if(!p.isIdentity&&uprightSource?.let{p.warp(it.width,it.height)}==null)
                                        message="当前透视无法约束裁剪，请调整引导线"
                                    else e.stageCrop(source,pendingCrop.copy(perspective=p))
                                },{Text("约束裁剪")},enabled=!busy)
                            }
                            if(uprightGuided)Text("拖动添加 2–4 条线，双指缩放，双击复位视图 · " + uprightLines.size + "/4")
                        }
                        GalleryPage.LIGHT -> {
                            GalleryLight(e, recipe.color, saveColor)
                            TextButton({ e.page=GalleryPage.CURVE }) { Text("曲线") }
                            if(hdrCapability&&android.os.Build.VERSION.SDK_INT>=34) {
                                val no=hdrGate59.reason
                                TextButton({hdrShow=!hdrShow},enabled=no==null){Text(if(hdrShow)"切回 SDR 预览" else "HDR 预览 · 试验")}
                                if(hdrShow&&host?.display?.isHdr!=true)Text("此屏幕没有已确认的 HDR 能力，当前显示 SDR 基图。")
                                no?.let{Text(it)}
                            }
                        }
                        GalleryPage.CURVE -> GalleryToneCurve(recipe.color.develop, ::saveDevelop)
                        GalleryPage.MIXER -> {
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                FilterChip(targetAxis!=null,{if(targetAxis!=null){endTarget(false);targetAxis=null}
                                    else targetAxis=TargetMixerAxis.HUE},{Text("在照片上调整")},enabled=!recipe.color.develop.monochrome)
                                if(targetAxis!=null && targetPortrait202)
                                    Text(if(guideEnabled)"按当前人像预览取色" else "请先更新人像预览",style=MaterialTheme.typography.labelSmall)
                                if(targetAxis!=null)TargetMixerAxis.entries.forEach { axis ->
                                    FilterChip(targetAxis==axis,{endTarget(false);targetAxis=axis},{Text(axis.label)})
                                }
                            }
                            GalleryColorMixer(e, (targetDraft ?: recipe).color.develop, ::saveDevelop)
                        }
                        GalleryPage.GRADE -> GalleryColorGrade(e, recipe.color.develop, ::saveDevelop)
                        GalleryPage.EFFECTS -> GalleryDevelopEffects(e,recipe.color,saveColor)
                        GalleryPage.DETAIL -> {
                            TextButton(onClick={e.page=GalleryPage.PORTRAIT}){Text("人像")}
                            GalleryDevelopDetail(e,recipe.color,saveColor)
                        }
                        GalleryPage.PORTRAIT -> key(source) {
                            // The source/recipe and verified local models decide availability, not the HTP lab.
                            key(decodedToken) {
                                ReshapeEntry24(store.context,decoded,recipe,
                                    photoReady && !busy && !subjectRunning && presetPreview==null && pendingCrop==null) { value ->
                                    edit(recipe.copy(color=recipe.color.copy(reshape=value)))
                                }
                            }
                            if(recipe.color.reshape!=null)TextButton({
                                edit(recipe.copy(color=recipe.color.copy(reshape=null)))
                            },enabled=photoReady && !busy && !subjectRunning && presetPreview==null && pendingCrop==null){
                                Text("移除本图塑形")
                            }
                            SkinProtectionControls44(recipe,decoded,preview.portraitInfo,::gesture,
                                photoReady && !busy && !subjectRunning && presetPreview==null && pendingCrop==null) { guard->
                                edit(recipe.copy(color=recipe.color.copy(skinGuard=guard)))
                            }
                            PortraitControls(
                            source,store,recipe,preview.portraitInfo,preview.portraitStatus,{layer->
                                edit(recipe.copy(color=recipe.color.copy(portrait=layer)))
                            },::gesture,preview=preview,minFacePreview208={minFacePreview208.value=it}
                        ) }
                        GalleryPage.OPTICS -> GalleryOptics(decoded?.optics,recipe.photoLocal,::commitLocal)
                        GalleryPage.MASKS -> {
                            if(recipe.color.reshape!=null)Text("在塑形前的原图坐标编辑蒙版，离开本页后随人物一起变形。")
                            if(objectMode) ObjectMaskTools(objectPoints.size,objectPositive,
                            {objectPositive=it},subjectRunning,objectDraft!=null,
                            {evaluateObject(objectPoints.dropLast(1),decoded)},::commitObject,::cancelObject)
                        else GalleryLocalMaskTools(recipe.photoLocal,maskIndex,{maskIndex=it;rasterBrush=false},
                            maskRadius,{maskRadius=it},eraseMask,{eraseMask=it},::commitLocal,
                            subjectRunning,decoded!=null&&!busy,{startSubjectMask(decoded)},{startSubjectMask(decoded,LocalMaskKind.BACKGROUND)},
                            {startSubjectMask(decoded,LocalMaskKind.PERSON)},{startSubjectMask(decoded,LocalMaskKind.SKY)},::openObject,
                            { subjectJob?.cancel();message="已取消，照片没有修改" },
                            showMaskRange,{showMaskRange=it},rasterBrush,{rasterBrush=it})
                            if(!objectMode)recipe.photoLocal.masks.getOrNull(maskIndex)
                                ?.takeIf{AutoMaskCommand.supports(it.kind)}?.let { mask->
                                    val shown=applied.automaticMasks.firstOrNull{it.parameters.kind==mask.kind}
                                    val same=shown==AutoMaskCommand.from(mask)
                                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                                        TextButton({
                                            message=store.setAutomaticMask(mask,false)
                                                ?: store.autoStudio.value.syncNotice83("已保存逐张识别的蒙版指令")
                                        },enabled=mask.affectsPixels&&!same&&!subjectRunning){
                                            Text(if(shown==null)"加入自动出片" else "更新自动出片蒙版")
                                        }
                                        if(shown!=null) TextButton({
                                            message=store.setAutomaticMask(mask,true)
                                                ?: store.autoStudio.value.syncNotice83("已从当前效果移除此蒙版")
                                        }){
                                            Text("移除自动出片蒙版")
                                        }
                                    }
                                }
                        }
                        GalleryPage.REPAIR -> GalleryRepairTools(recipe.photoLocal,repairKind,{repairKind=it;cloneOrigin=null},
                            repairRadius,{repairRadius=it},cloneOrigin,{cloneOrigin=null},repairIndex,
                            {repairIndex=it},::commitLocal)
                        GalleryPage.RAW_PROFILE -> {
                            Text("RAW 显影起点")
                            if (decoded?.rawPreview == null) Text("适用于已解码的 Nikon 原始 NEF。")
                            else {
                                FilterChip(selected = recipe.color.rawDevelop == RawDevelopMode.LINEAR,
                                    onClick = { saveColor(recipe.color.copy(rawDevelop=RawDevelopMode.LINEAR),"raw.profile") },
                                    label = { Text("线性显影") })
                                FilterChip(selected = recipe.color.rawDevelop == RawDevelopMode.CAMERA_REFERENCE,
                                    onClick = { saveColor(recipe.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE),"raw.profile") },
                                    label = { Text("Lumen 相机参考") })
                                Text("参考相机预览亮度与色彩；参与显影的像素仍来自 NEF 传感器。")
                            }
                        }
                        GalleryPage.COLOR -> {
                            selection?.let{photo->key(photo.source){
                                AesLookControls(photo,store,recipe,{c->edit(recipe.copy(color=c),"aes-base")},::gesture)
                            }}
                            GalleryColor(e, recipe.color, decoded != null, {
                                store.pauseFilm()
                                sampleX = .5f
                                sampleY = .5f
                                gallerySampling = true
                            }, saveColor)
                            GalleryColorLinks(recipe.color.develop, ::saveDevelop, { e.page = it })
                        }
                        GalleryPage.PRESETS -> if (!busy) {
                            GalleryPresets(e.presetPath, open = { next ->
                                e.clearPreset(source)
                                e.presetPath = next
                            }, decoded, store, displayRecipe, recipe, looks, presets, scope, { scope = it }, { kind ->
                                e.clearPreset(source)
                                pick(kind)
                            }, openFolder = {
                                e.clearPreset(source)
                                runCatching { tree.launch(null) }.onFailure { message = "无法打开系统文件夹选择器" }
                            }, manage = { item, existing ->
                                editingLook = item.takeIf { existing }
                                pendingLook = item
                            }, exportParameters = {
                                runCatching { parameters.launch("PICCON01.NP3") }
                                    .onFailure { message = "无法创建 NP3 文件" }
                            }, stage = ::stagePreset, savePreset = { savePreset = true }, exportRecipe = {
                                runCatching { export.launch("NLink-" + FinishJson.fingerprint(recipe) + ".json") }
                                    .onFailure { message = "无法创建文件" }
                            })
                            displayRecipe.color.notice().takeIf { it.isNotBlank() }?.let { Hint(it) }
                        }
                        GalleryPage.LAYOUT -> {
                            Layout(decoded, store, recipe, fonts, { pick(Pick.PLATE_FONT) }) {
                                edit(recipe.copy(layout = it))
                            }
                            Text("水印和标注", style = MaterialTheme.typography.titleMedium)
                            Marks(recipe.marks, fonts, ::pick, onFont = { id, label ->
                                operation {
                                    if (label == null) files.deleteFont(id) else files.rename(id, label)
                                    if (label == null) "字体已删除，自动回退系统字体" else "字体已重命名"
                                }
                            }) { edit(recipe.copy(marks = it), "marks") }
                        }
                        else -> Unit
                    }
                }
            })
        return
    }
    Column(modifier) {
        run {
            AutoStudioHeader(config, folded && canFold, canFold, state.autoDownload, status, onSettings = {
                host?.switchToTab(com.nikonlink.app.MainActivity.TAB_SETTINGS)
            }, onFold = { folded = !folded }, onPower = {
                if(!config.enabled && hdrPeople282 && config.source!=StudioSource.ORIGINAL)
                    sheet=Sheet.OUTPUT
                else store.configureAuto(config.copy(enabled = !config.enabled))
            }, onSource = { sheet = Sheet.SOURCE }, onOutput = { sheet = Sheet.OUTPUT }, onQueue = { sheet = Sheet.QUEUE },
                onDelivery={ store.configureAuto(config.copy(delivery=it)) },
                intakeLabel=state.intakeLabel, onIntake=callbacks.onIntake,
                peopleControl={ People282Entry(store, recipe.color.portrait, autoPage=true,read=people282) })
            if(perPerson282 && config.output.ultraHdr)
                Text("按人物美颜与 HDR 冲突，请在出片设置关闭 HDR 或关闭按人物模式。",
                    Modifier.padding(horizontal=12.dp),color=MaterialTheme.colorScheme.error)
            if(!(folded && canFold) && people282.state?.enabled==false && effective!=null && !effective.export.pendingOutput154 &&
                (config.source!=StudioSource.CURRENT || store.unreadableRecipe196()==null)) {
                val revision240 by store.shotTime240.changes.collectAsStateWithLifecycle()
                key(effective,config.delivery) {
                    val estimate by produceState<String?>(null,revision240) {
                        value=withContext(Dispatchers.IO) {
                            try { store.shotTime240.forecast(effective,config.delivery) }
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){ "暂无记录" }
                        }
                    }
                    Text("预计单张处理时间  "+(estimate?:"读取中…"),
                        Modifier.padding(horizontal=12.dp),style=MaterialTheme.typography.labelMedium)
                    if(estimate?.contains("秒")==true) Text("按本机同配置最近一组估算，不含传输和排队",
                        Modifier.padding(horizontal=12.dp),style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            effective?.let{ StackNotice47(it.color,"出片") }
            if(showingDraft && saved!=null && effective?.color?.stacked47()!=true) StackNotice47(recipe.color,"草稿")
            val sourceLabel = if (config.source == StudioSource.FIXED) config.fixed?.meta?.displayName
                ?: config.source.label else config.source.label
            val label = when {
                showingDraft && saved != null -> if(perPerson282) "草稿 · 未应用，未模拟专属美颜" else "草稿预览 · 未应用"
                config.unresolvedSource197 -> "预览原图 · 请重新选择效果来源"
                effective == null -> "预览原图 · 尚无$sourceLabel"
                perPerson282 -> "样片预览 · 未模拟专属美颜"
                else -> "生效来源预览 · $sourceLabel"
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.labelMedium)
                RapidPreviewSwitch(store)
                LiveColorSwitch(store)
                if (saved != null) TextButton(onClick = { store.showDraft(!showingDraft) }) {
                    Text(if (showingDraft) "查看生效效果" else "查看草稿", maxLines = 1)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val preview = rememberPreview(store, photo, recipe, dragging,fit=!sampling,kind="sample",manual202=manual202)
            val windowWidth = maxWidth
            val windowHeight = maxHeight
            val wide = windowWidth >= 700.dp && (source != null || windowWidth > windowHeight)
            val canvasHeight = minOf(maxHeight * (if (source == null) .46f else .57f), maxWidth * 2 / 3)
            val decoded = preview.input
            DisposableEffect(save153, preview) {
                save153.attach { preview.input }
                onDispose { save153.release() }
            }
            val lookOnly = recipe.color.copy(adjust = Adjust())
            val balance by produceState<android.graphics.Bitmap?>(null, decoded, lookOnly, sampling) {
                value = if (!sampling || decoded == null) null else withContext(Dispatchers.Default) {
                    runCatching { ColorPipeline.apply(decoded.bitmap, lookOnly) }.getOrNull()
                }
            }
            val takeSample: ((Float, Float) -> Unit)? = balance?.let { image ->
                { x, y ->
                    runCatching { BasicTone.sample(image, x, y) }.onSuccess { picked ->
                        val b = recipe.color.adjust
                        edit(recipe.copy(color = recipe.color.copy(adjust = b.copy(basic =
                            b.basic.copy(sample = picked, temperature = 0f, tint = 0f)))), "wb.sample")
                        sampling = false
                    }.onFailure { message = it.message ?: "这个区域无法取样" }
                }
            }
            val canvas: @Composable (Modifier, Modifier) -> Unit = { area, imageSize ->
                Column(area) {
                    Box {
                        Column {
                            StudioPreview(preview, imageSize, recipe, photo == null, history,
                        { sheet = Sheet.PICK }, ::applyHistory, ::edit, editingLayout = panel == Panel.LAYOUT,
                        gesture = ::gesture, editor = source != null, onManual = store::pauseFilm,
                        sampleName = if (source == null) photo?.let { preview.input?.photo?.filename }.orEmpty() else "",
                        sampleAction = if (source == null) ({ sheet = Sheet.PICK }) else null,
                                samplingImage = balance, sampleBalance = takeSample, manual202 = manual202, minFacePreview208 = minFacePreview208)
                        }
                        if (editorUi?.histogram == true) PhotoHistogram(preview.output ?: decoded?.bitmap,
                            Modifier.align(Alignment.TopEnd).padding(8.dp).size(112.dp, 56.dp))
                    }
                    if (film != null && editorUi?.filmHidden == false) EditorFilmStrip(store, film, { syncOpen = true })
                }
            }
            val toolOrder = listOf(Panel.PRESET, Panel.COLOR, Panel.ADJUST, Panel.LAYOUT)
            val toolButton: @Composable (Panel, Modifier) -> Unit = { tab, slot ->
                val active = panel == tab
                val tint = if (!active) MaterialTheme.colorScheme.onSurfaceVariant
                    else if (c.isDark) c.accent else MaterialTheme.colorScheme.onSurface
                Column(slot.selectable(active, role = Role.Tab, onClick = {
                    panel = if (source != null && active) null else tab
                }).padding(top = NLinkSpacing.rowGap), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(tab.icon), null, Modifier.size(NLinkSpacing.space24), tint = tint)
                    Text(tab.title, Modifier.padding(top = NLinkSpacing.tightGap, bottom = NLinkSpacing.inlineGap),
                        color = tint, style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    Box(Modifier.size(NLinkSpacing.space24, NLinkSpacing.space2)
                        .background(if (active) c.accent else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
            val tools: @Composable (Modifier) -> Unit = { area ->
                Column(area) {
                HorizontalDivider(thickness = Dp.Hairline, color = c.borderHairline)
                if (source == null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.inlineGap)) {
                        toolOrder.forEach { tab -> toolButton(tab, Modifier.weight(1f)) }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if(!dragging && (recipe.color.portrait?.active==true || recipe.color.skinGuard?.active==true ||
                    recipe.color.aes?.active==true))PortraitStage47(preview,recipe.color.portrait?.active==true ||
                    recipe.color.skinGuard?.active==true)
                if (imported >= 0) Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.blockGap),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("正在导入文件夹 · $imported 款", Modifier.weight(1f))
                    NLinkActionButton(onClick = { importJob?.cancel() }) { Text("取消") }
                }
                key(panel) {
                    CompositionLocalProvider(LocalStudioGesture provides ::gesture) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(NLinkSpacing.blockGap), verticalArrangement = Arrangement.spacedBy(NLinkSpacing.rowGap)) {
                            if (!busy) when (panel) {
                                null -> Unit
                                Panel.COLOR -> {
                                    photo?.let { uri->key(uri){
                                        AesLookControls(StudioPhoto(uri),store,recipe,
                                            {c->edit(recipe.copy(color=c),"aes-base")},::gesture,autoDraft=true)
                                    }} ?: Hint("选择一张样片后可设置智能调色模型。")
                                    Colors(preview.input, recipe.color, files, ::pick, store.library, {
                                        runCatching { tree.launch(null) }.onFailure { message = "无法打开系统文件夹选择器" }
                                    }, looks, { item, existing ->
                                        editingLook = item.takeIf { existing }
                                        pendingLook = item
                                    }, {
                                        runCatching { parameters.launch("PICCON01.NP3") }
                                            .onFailure { message = "无法创建 NP3 文件" }
                                    }) { color, group -> edit(recipe.copy(color = color), group) }
                                    recipe.color.notice().takeIf { it.isNotBlank() }?.let { Hint(it) }
                                }
                                Panel.ADJUST -> {
                                    Adjustments(recipe.color, sampling, decoded != null, { sampling = !sampling }) { color, group ->
                                        edit(recipe.copy(color = color), group)
                                    }
                                    if (!sampling) key(photo) {
                                        PortraitControls(source,store,recipe,preview.portraitInfo,preview.portraitStatus,
                                            {layer -> edit(recipe.copy(color=recipe.color.copy(portrait=layer)))},
                                            ::gesture,preview=preview,minFacePreview208={minFacePreview208.value=it})
                                    }
                                }
                                Panel.LAYOUT, Panel.MARKS -> {
                                    Layout(preview.input, store, recipe, fonts, { pick(Pick.PLATE_FONT) }) {
                                        edit(recipe.copy(layout = it))
                                    }
                                    Text("水印和标注", style = MaterialTheme.typography.titleMedium)
                                    Marks(recipe.marks, fonts, ::pick,
                                    onFont = { id, label ->
                                        operation {
                                            if (label == null) files.deleteFont(id) else files.rename(id, label)
                                            if (label == null) "字体已删除，自动回退系统字体" else "字体已重命名"
                                        }
                                    },
                                    ) { edit(recipe.copy(marks = it), "marks") }
                                }
                                Panel.PRESET -> {
                                    if (presets.isNotEmpty()) {
                                        Text("我的预设", style = MaterialTheme.typography.titleMedium)
                                        presets.forEach { preset ->
                                            NLinkListRow(preset.meta.displayName, onClick = { edit(preset.applyTo(recipe, scope)) })
                                        }
                                    }
                                    Hint("选择本次导入要替换的部分，其他设置保持原样。")
                                    Choices(RecipeScope.entries, scope, { it.label }) { scope = it }
                                    Row {
                                        NLinkActionButton(onClick = { pick(Pick.PRESET) }) { Text("导入 JSON") }
                                        NLinkActionButton(onClick = {
                                            runCatching { export.launch("NLink-${FinishJson.fingerprint(recipe)}.json") }
                                                .onFailure { message = "无法创建文件" }
                                        }) { Text("导出完整配方") }
                                    }
                                    Hint("JSON 只保存配置。换手机时请先导入同一份 NP3、LUT、字体或印章文件。")
                                }
                            }
                        }
                    }
                }
                }
            }
            val filmHeight = if (editorUi?.filmHidden == false) 70.dp else 0.dp
            val canvasChrome = 48.dp + filmHeight
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    canvas(Modifier.weight(1f).fillMaxHeight(), Modifier.fillMaxWidth().height(
                        (windowHeight - canvasChrome - if (source == null) 12.dp else 0.dp).coerceAtLeast(40.dp)))
                    if (source == null || panel != null) {
                        VerticalDivider(thickness = Dp.Hairline, color = c.borderHairline)
                        tools(Modifier.widthIn(min = 236.dp, max = 360.dp).width(windowWidth * .32f).fillMaxHeight())
                    }
                    if (source != null) {
                        VerticalDivider(thickness = Dp.Hairline, color = c.borderHairline)
                        Column(Modifier.width(64.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            toolOrder.forEach { tab -> toolButton(tab, Modifier.fillMaxWidth()) }
                        }
                    }
                }
            } else if (source != null) {
                Column(Modifier.fillMaxSize()) {
                    val toolHeight = 64.dp
                    val detailHeight = if (panel == null) 0.dp else (windowHeight * .38f).coerceAtMost(285.dp)
                    val maxPhoto = (windowHeight - canvasChrome - toolHeight - detailHeight).coerceAtLeast(40.dp)
                    canvas(Modifier.weight(1f).fillMaxWidth(), Modifier.fillMaxWidth().height(maxPhoto))
                    if (panel != null) tools(Modifier.height(detailHeight).fillMaxWidth())
                    HorizontalDivider(thickness = Dp.Hairline, color = c.borderHairline)
                    Row(Modifier.fillMaxWidth().height(toolHeight).padding(horizontal = NLinkSpacing.inlineGap)) {
                        toolOrder.forEach { tab -> toolButton(tab, Modifier.weight(1f)) }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    canvas(Modifier.fillMaxWidth(), Modifier.fillMaxWidth().height(canvasHeight))
                    tools(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
        if (source == null) {
            val changed = showingDraft && !recipe.sameStudioEffect(config.editorSeed63(effective))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (changed) IconButton(onClick = { store.showDraft(false) }) {
                    Icon(painterResource(R.drawable.ic_studio_undo), "还原生效中的预设")
                }
                TextButton(onClick = { savePreset = true }) { Text("存为预设") }
                if (photo != null) TextButton(onClick = { sheet = Sheet.SAVE }) { Text("导出样片") }
                if (changed) NLinkPrimaryButton(onClick = { store.applyDraft(recipe) }) { Text("应用到后续照片") }
            }
        }
    }
}
