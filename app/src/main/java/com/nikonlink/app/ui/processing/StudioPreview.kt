package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import com.nikonlink.app.R
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel

internal class GalleryZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var originalDetail by mutableStateOf(false)
        private set
    var detailPortrait by mutableStateOf(false)
        private set
    private var originalLimit=6f
    fun switchOriginalDetail(portrait:Boolean=false){
        originalDetail=!originalDetail||portrait!=detailPortrait
        detailPortrait=portrait&&originalDetail
        if(!originalDetail){originalLimit=6f;scale=1f;tx=0f;ty=0f}
    }
    fun exitStalePortrait57(){
        if(originalDetail&&detailPortrait){
            originalDetail=false
            detailPortrait=false
        }
    }
    fun configureOriginalRange(oneToOne:Float,eligible:Boolean){
        originalLimit=if(eligible&&oneToOne.isFinite())maxOf(6f,oneToOne*1.15f).coerceAtMost(48f) else 6f
    }
    fun showActualPixels(srcWidth:Int,srcHeight:Int,viewWidth:Int,viewHeight:Int){
        if(!originalDetail||viewWidth<=0||viewHeight<=0)return
        val oneToOne=maxOf(srcWidth.toFloat()/viewWidth,srcHeight.toFloat()/viewHeight,1f)
        originalLimit=maxOf(6f,oneToOne*2f).coerceAtMost(48f)
        transform(oneToOne/scale,Offset.Zero,Offset(viewWidth*.5f,viewHeight*.5f),viewWidth.toFloat(),viewHeight.toFloat())
    }
    private var tx by mutableFloatStateOf(0f)
    private var ty by mutableFloatStateOf(0f)
    fun translation(width: Float, height: Float) = Offset(tx * width, ty * height)

    fun transform(factor: Float, pan: Offset, anchor: Offset, width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        val next = (scale * factor).coerceIn(1f, originalLimit)
        if (next == 1f) {
            scale = 1f
            tx = 0f
            ty = 0f
            return
        }
        val q = next / scale
        val extent = (next - 1f) * .5f
        tx = (tx * q + (anchor.x / width - .5f) * (1f - q) + pan.x / width).coerceIn(-extent, extent)
        ty = (ty * q + (anchor.y / height - .5f) * (1f - q) + pan.y / height).coerceIn(-extent, extent)
        scale = next
    }

    fun doubleTap(at: Offset, width: Float, height: Float) {
        transform(if (scale > 1f) 1f / scale else 2.5f, Offset.Zero, at, width, height)
    }
}

internal data class GalleryPhotoInput(
    val zoom: GalleryZoom,
    val original: Boolean,
    val onCompare: (Boolean) -> Unit,
    val onTap: () -> Unit,
    val onSwipe: (Int) -> Unit,
    val marker: Offset? = null,
)

// Per-editor mailbox. A draft never enters a settled preview or an export cache.
// Draw observes one immutable tuple, so a frame and its timestamp cannot diverge.
internal class PortraitFrame40(val bitmap:Bitmap,val recipe:FinishRecipe,val stamp:RapidPreviewLab.Frame?) {
    val painter=BitmapPainter(bitmap.asImageBitmap())
}
private class PortraitPainter40(private val bitmap:Bitmap,private val owner:StudioImage,
                                private val paintedNs:MutableLongState):Painter() {
    private val base=BitmapPainter(bitmap.asImageBitmap())
    override val intrinsicSize=base.intrinsicSize
    override fun DrawScope.onDraw(){
        // Release promotes the held frame in SideEffect. For one traversal the
        // installed painter may still own the pre-gesture bitmap. Read the same
        // snapshot for pixels and stamp until composition binds the new bitmap.
        val draft=owner.draft40
        val output=owner.output
        val target=when {
            draft!=null -> draft.painter
            output===bitmap -> base
            output!=null && output.width==bitmap.width && output.height==bitmap.height ->
                BitmapPainter(output.asImageBitmap())
            else -> null
        }
        val bounds=size
        with(target?:base){draw(bounds)}
        // The inner painter can be invalidated without replaying the outer
        // modifier. Record the actual draw here, after painting the bitmap.
        val frame=when {
            draft!=null -> draft.stamp
            target!=null -> owner.frameStamp
            else -> null
        }
        if(frame!=null){
            val at=System.nanoTime()
            val changed=paintedNs.longValue!=frame.nowNs
            RapidPreviewLab.stageObserver15?.invoke(if(changed)"paint42" else "redraw42",frame.eventNs,at)
            if(changed){
                paintedNs.longValue=frame.nowNs
                if(draft!=null)RapidPreviewLab.stageObserver15?.invoke("paint40",frame.eventNs,at)
                RapidPreviewLab.probe?.invoke(frame.copy(nowNs=at))
            }
        }
    }
}

/** Per open photograph, never the automatic queue or a global model option. */
internal class ManualPortrait202(private val store:FinishStore, private val source:String?) {
    private var opened=false
    private var persisted:PortraitLayer?=null
    fun observe(recipe:FinishRecipe){
        val restore=!opened && source!=null && recipe.color.portrait?.active==true &&
            store.manualBlocks202.pending(source,recipe)
        opened=true
        gate.observe(recipe,restore=restore)
    }
    // Only committed edits can block a later batch. Never persist an in-progress
    // slider value, a temporary preset preview, a frame, or a model session.
    fun record(recipe:FinishRecipe, waiting:Boolean, ready:Boolean){
        val id=source ?:return
        val key=recipe.color.portrait?.takeIf{it.active}?.analysisKey() ?:return
        if(waiting && gate.pending.value && persisted!=key){
            store.manualBlocks202.record(id,recipe,true)
            persisted=key
        }else if(ready && gate.ready(recipe) && (persisted==key || store.manualBlocks202.pending(id,recipe))){
            store.manualBlocks202.record(id,recipe,false)
            persisted=null
        }
    }
    val gate = PortraitGate202()
    var requestId by mutableLongStateOf(0L)
        private set

    fun retry(recipe: FinishRecipe) {
        val next = gate.request(recipe)
        if (next > 0L) requestId = next
    }

    fun saveMessage(recipe: FinishRecipe): String? = when {
        recipe.color.portrait?.active != true || gate.ready(recipe) -> null
        gate.pending.value -> "人像待更新，请先点击「重新计算人像」"
        else -> "正在计算人像，请完成后再导出"
    }
}

internal class StudioImage(val pointer40:Boolean=false,val originalIo55:FinishIo?=null,trial89:Boolean=false,handlerTrial91:Boolean=false) {
    internal val trialLane89=if(com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
        trial89 && !pointer40 && !RapidPreviewLab.directDispatch15) Exposure89<LiveTarget>() else null
    internal var rawEv250:Exposure89<LiveTarget>?=null
    internal val exposure89 get()=trialLane89 ?: rawEv250
    internal val handler91=handlerTrial91 && trialLane89!=null
    internal fun touchExposure89(next:FinishRecipe,clock:Long) {
        val lane=exposure89?:return
        val target=liveTarget?:return
        val prior=previewRequest?:return
        if(!live||!liveVisible||!dragging||prior.recipe!=recipe||!target.surface.isValid||input==null)return
        if(lane===rawEv250 && (input?.rawPreview==null || !pureExposure250(next)))return
        lane.offer(prior,next,clock,previewEpoch,target){ q ->
            recipe=q.recipe
            previewRequest=q
            RapidPreviewLab.stageObserver15?.let {
                val tick=System.nanoTime()
                it("early89",clock,tick)
                it("applied",clock,tick)
            }
        }
    }
    internal fun stopExposure89(dispose:Boolean=false) {
        if(exposure89?.cancel(dispose)==true) {
            previewEpoch++
            waiting.clear()
        }
    }
    internal var lane117:StrengthLane117<LiveTarget>?=null
    internal var touch40:((FinishRecipe)->Unit)?=null
    internal var draft40 by mutableStateOf<PortraitFrame40?>(null)
    var input by mutableStateOf<FinishIo.Decoded?>(null)
    var display18 by mutableStateOf<Bitmap?>(null)
    var gridHit18=false
    var fitSampling18 by mutableStateOf<Pair<Float,Float>?>(null)
    var output by mutableStateOf<Bitmap?>(null)
    internal var settledColorRequest by mutableStateOf<EditorPreviewRequest?>(null)
    internal var cpuOutputRecipe by mutableStateOf<FinishRecipe?>(null)
    var error by mutableStateOf("")
    var rendering by mutableStateOf(false)
    var portraitInfo by mutableStateOf<Pair<String,List<com.nikonlink.portrait.api.Face>>?>(null)
    var portraitStatus by mutableStateOf<String?>(null)
    internal var frameStamp by mutableStateOf<RapidPreviewLab.Frame?>(null)
    internal var live by mutableStateOf(false)
    internal var liveCrop by mutableStateOf<PhotoCrop?>(null)
    internal var liveVisible by mutableStateOf(false)
    internal var livePrimed by mutableStateOf(false)
    internal var dragging=false
    internal var liveTarget by mutableStateOf<LiveTarget?>(null)
    internal var recipe:FinishRecipe?=null
    internal var previewRequest by mutableStateOf<EditorPreviewRequest?>(null)
    // Per-photo latest pair, written only on the UI thread after a committed
    // SideEffect or a real TextureView lifecycle transition. Replays the latest
    // pair if the decoding worker starts after the first composition.
    internal val dispatch15=if(com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
        RapidPreviewLab.directDispatch15)
        kotlinx.coroutines.flow.MutableStateFlow<Pair<EditorPreviewRequest?,LiveTarget?>>(null to null)
    else null
    internal fun publish15(){
        dispatch15?.value=previewRequest to liveTarget
        exposure89?.publish(previewRequest,liveTarget)
        lane117?.publish(previewRequest,liveTarget)
    }
    // UI thread only. Never read a worker or a Compose state from the render lane.
    internal var offer30:((EditorPreviewRequest)->Unit)?=null
    internal var seenRequest202=0L
    internal var previewEpoch=0L
    internal var lastLatch=0L
    internal var debugSends=0
    internal var debugUpdates=0
    internal val waiting=LinkedHashMap<Long,LiveFrame>()

}

internal data class EditorPreviewRequest(val recipe:FinishRecipe,val dragging:Boolean,val fit:Boolean,val clock:Long,val epoch:Long) {
    // A displayed drag frame can have the very same recipe as the release.
    fun settledColorOutput(exact:Boolean,fast:Boolean,draft:Boolean):EditorPreviewRequest? =
        takeIf { exact && !fast && !dragging && !draft }

    fun canOpenColorDetail(settled:EditorPreviewRequest?,draggingNow:Boolean):Boolean =
        !draggingNow && !dragging && this==settled
}
// The NEF lane returns before the JPEG release code. Publish its settlement on the
// same UI turn as its pixels, after the full request and input identity checks.
internal fun StudioImage.commitRawFrame162(owner:FinishIo.Decoded,completed:EditorPreviewRequest,
                                          result:Bitmap,draft:Boolean):Boolean {
    if(input!==owner || previewEpoch!=completed.epoch || recipe!=completed.recipe ||
        previewRequest!=completed)return false
    output=result
    cpuOutputRecipe=completed.recipe
    settledColorRequest=completed.settledColorOutput(exact=true,fast=completed.dragging,draft=draft)
    return true
}

internal class LiveTarget(val surface:android.view.Surface,val display:android.view.TextureView) {
    // Main only. No TextureView callbacks are registered on an old surface after destruction.
    var commit117:((Long)->Unit)?=null
}
internal data class LiveFrame(val frame:RapidPreviewLab.Frame,val recipe:FinishRecipe,val epoch:Long,val settled:Boolean,val field109:PortraitLive109?=null)
// Only an observed producer timestamp may publish a frame. A posted draw can
// ask HWUI to advance but cannot stamp an unseen request as presented.
internal fun pureExposure250(r:FinishRecipe):Boolean {
    val ev=r.color.adjust.basic.exposure
    return ev.isFinite() && ev in -5f..5f && !r.export.ultraHdr &&
        r.automaticMasks.isEmpty() && r.layout==LayoutLayer() && r.marks==MarksLayer() &&
        r.photoLocal==PhotoLocal() && r.photoCrop==PhotoCrop() &&
        r.color==ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=ev)))
}
internal fun LiveFrame.observe250(raw:Boolean,now:FinishRecipe?):Boolean =
    field109!=null || raw && !settled && frame.route=="gpu-live" && now!=null &&
        pureExposure250(recipe) && pureExposure250(now)

@Composable
private fun rememberLiveColor(store:FinishStore):Boolean{
    if(!remember(store){LiveColorPreview.available(store.context)})return false
    val prefs=remember(store){LiveColorPreview.prefs(store.context)}
    var flag by remember(prefs){mutableStateOf(LiveColorPreview.enabled(store.context))}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->
            if(k==LiveColorPreview.KEY||k==null)flag=LiveColorPreview.enabled(store.context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return flag
}
@Composable
internal fun LiveColorSwitch(store:FinishStore){
    if(!remember(store){LiveColorPreview.available(store.context)})return
    val on=rememberLiveColor(store)
    TextButton(onClick={LiveColorPreview.prefs(store.context).edit().putBoolean(LiveColorPreview.KEY,!on).apply()}){
        if(RapidPreviewLab.available(store.context))Text(if(on)"GPU 实时调色 · 开" else "GPU 实时调色 · 关")
        else Text(if(on)"拖动时优先 GPU" else "拖动加速 · 关")
    }
}
@Composable
internal fun LiveColorView(image:StudioImage,modifier:Modifier){
    androidx.compose.ui.viewinterop.AndroidView(modifier=modifier,factory={ctx->
        android.view.TextureView(ctx).apply{
            isOpaque=false;isClickable=false
            surfaceTextureListener=object:android.view.TextureView.SurfaceTextureListener{
                private var current:LiveTarget?=null
                override fun onSurfaceTextureAvailable(t:android.graphics.SurfaceTexture,width:Int,height:Int){
                    val next=LiveTarget(android.view.Surface(t),this@apply)
                    current=next;image.liveTarget=next
                    next.commit117={pts->arm117(t,next,pts)}
                    image.publish15()
                }
                override fun onSurfaceTextureSizeChanged(t:android.graphics.SurfaceTexture,w:Int,h:Int){}
                override fun onSurfaceTextureDestroyed(t:android.graphics.SurfaceTexture):Boolean{
                    val ref=current;current=null
                    ref?.commit117=null
                    if(android.os.Build.VERSION.SDK_INT>=29)queued117?.let { callback->
                        val tree=this@apply.viewTreeObserver
                        if(tree.isAlive)try{tree.unregisterFrameCommitCallback(callback)}catch(_:IllegalStateException){}
                    }
                    queued117=null
                    if(image.liveTarget===ref){
                        image.liveTarget=null;image.waiting.clear();image.liveVisible=false;image.livePrimed=false
                        image.publish15()
                    }
                    ref?.surface?.release()
                    return true
                }
                private var queued117:Runnable?=null
                private fun observable250(f:LiveFrame):Boolean =
                    f.observe250(image.input?.rawPreview!=null && image.lane117?.commit==true,image.recipe)
                // A commit only asks the consumer for its *actual* current timestamp.
                // Never count an invalidation, an EGL submission, or a repeated PTS as a new frame.
                private fun arm117(t:android.graphics.SurfaceTexture,surface:LiveTarget,pts:Long) {
                    if(current!==surface||image.liveTarget!==surface||!image.dragging||
                        image.lane117?.commit!=true||t.isReleased||pts<=image.lastLatch)return
                    val expected=image.waiting[pts]?:return
                    if(!observable250(expected)||expected.epoch!=image.previewEpoch)return
                    val epoch117=expected.epoch
                    val v=surface.display
                    val tree=v.viewTreeObserver
                    if(queued117==null && android.os.Build.VERSION.SDK_INT>=29 && v.isHardwareAccelerated &&
                        v.isAttachedToWindow&&tree.isAlive) {
                        val cb=object:Runnable {
                            override fun run() {
                                if(queued117!==this)return
                                queued117=null
                                if(current!==surface||image.liveTarget!==surface||!image.dragging||
                                    image.previewEpoch!=epoch117||t.isReleased)return
                                val actual=t.timestamp
                                val f=image.waiting[actual]?:return
                                if(!observable250(f)||f.epoch!=epoch117||actual<=image.lastLatch)return
                                RapidPreviewLab.stageObserver15?.invoke("commit117",f.frame.eventNs,System.nanoTime())
                                publishObserved116(actual)
                            }
                        }
                        queued117=cb
                        try{tree.registerFrameCommitCallback(cb)}
                        catch(_:IllegalStateException){queued117=null}
                    }
                    v.postInvalidateOnAnimation()
                }
                private var check116=0L
                override fun onSurfaceTextureUpdated(t:android.graphics.SurfaceTexture){
                    val surface=current?:return
                    if(image.liveTarget!==surface)return
                    val id=++check116
                    val observed=t.timestamp
                    publishObserved116(observed)
                    // The UI callback can see the previous stamp before HWUI latches.
                    // Only observe an actual new SurfaceTexture timestamp, never assign
                    // the newest submitted PTS to a callback with another stamp.
                    val expect=image.waiting.values.lastOrNull()?.takeIf{
                        observable250(it) && it.epoch==image.previewEpoch && image.dragging
                    }?:return
                    val epoch=expect.epoch
                    fun checkLatch(attempt:Int){
                        if(id!=check116||current!==surface||image.liveTarget!==surface||
                           image.previewEpoch!=epoch||!image.dragging||t.isReleased)return
                        val later=t.timestamp
                        if(later>observed){
                            if(image.waiting[later]?.let { observable250(it) }==true)publishObserved116(later)
                        } else if(attempt<2){
                            surface.display.postOnAnimation{checkLatch(attempt+1)}
                        }
                    }
                    surface.display.post{checkLatch(0)}
                }
                private fun publishObserved116(stamp:Long){
                    if(stamp<=image.lastLatch)return
                    val f=image.waiting.remove(stamp)
                    if(RapidPreviewLab.probe!=null&&(image.debugUpdates++<7||!image.dragging))android.util.Log.d("NLinkLiveVerify",
                        "latch stamp=$stamp known=${f!=null} e=${f?.epoch}/${image.previewEpoch} newest=${image.waiting.keys.lastOrNull()} settled=${f?.settled} dragging=${image.dragging} exact=${f?.recipe==image.recipe}")
                    image.waiting.keys.removeAll{it<stamp}
                    if(f!=null&&f.epoch==image.previewEpoch&&stamp>image.lastLatch&&
                        (if(f.settled) !image.dragging&&image.recipe==f.recipe&&
                            (f.frame.route!="gpu-release"||image.cpuOutputRecipe!=f.recipe) else image.dragging &&
                            (f.frame.route!="gpu-portrait109"||image.recipe?.let { currentRecipe->
                                image.input?.let { currentSource->f.field109?.accepts(currentSource.bitmap,currentRecipe) }
                            }==true))){
                        val at=System.nanoTime()
                        RapidPreviewLab.stageObserver15?.invoke("latch91:$stamp",f.frame.eventNs,at)
                        image.lastLatch=stamp
                        current?.let { image.exposure89?.presented(it) }
                        image.liveCrop=f.recipe.photoCrop
                        image.liveVisible=true
                        if(f.settled&&f.frame.route!="gpu-release"){
                            image.rendering=false
                            android.util.Log.i("NLinkLiveGpu","settled same resident preview; input-to-latch ns="+(at-f.frame.eventNs))
                        }
                        if(RapidPreviewLab.profiling)RapidPreviewLab.record("producer-stamp-to-latch",at-stamp)
                        RapidPreviewLab.probe?.invoke(f.frame.copy(nowNs=at,observedRecipe=f.recipe))
                    }
                }
            }
        }
    })
}
@Composable
internal fun rememberRapidPreviewEnabled(store:FinishStore):Boolean {
    val context=store.context
    if(!RapidPreviewLab.available(context))return false
    val prefs=remember(context){RapidPreviewLab.prefs(context)}
    var enabled by remember(prefs){mutableStateOf(RapidPreviewLab.enabled(context))}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->
            if(k==RapidPreviewLab.KEY||k==null)enabled=RapidPreviewLab.enabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return enabled
}

@Composable
internal fun RapidPreviewSwitch(store:FinishStore) {
    if(!RapidPreviewLab.available(store.context))return
    val enabled=rememberRapidPreviewEnabled(store)
    TextButton(onClick={
        RapidPreviewLab.prefs(store.context).edit().putBoolean(RapidPreviewLab.KEY,!enabled).apply()
    }) { Text(if(enabled)"快速预览实验 · 开" else "快速预览实验 · 关") }
}

@Composable
internal fun RapidClaritySwitch(store:FinishStore){
    if(!RapidPreviewLab.available(store.context))return
    val prefs=remember(store){RapidPreviewLab.prefs(store.context)}
    var scale by remember(prefs){mutableIntStateOf(prefs.getInt("rapid_clarity_scale",1))}
    var menu by remember{mutableStateOf(false)}
    Box {
        TextButton(onClick={menu=true}){Text("清晰度实验 · "+if(scale==1)"原路径" else "低频 "+scale+"×")}
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
            listOf(1,2,4).forEach { value ->
                DropdownMenuItem(text={Text(if(value==1)"原质量路径（默认）" else "试用低频 "+value+"×（保留原尺寸）")},
                    onClick={scale=value;menu=false;prefs.edit().putInt("rapid_clarity_scale",value).apply()})
            }
        }
    }
}

@Composable
internal fun LocalGpuExportSwitch(store:FinishStore){
    if(!RapidPreviewLab.available(store.context))return
    val prefs=remember(store){RapidPreviewLab.prefs(store.context)}
    var on by remember(prefs){mutableStateOf(LocalBandGpu.enabled(store.context))}
    TextButton(onClick={on=!on;prefs.edit().putBoolean(LocalBandGpu.OPT_IN,on).apply()}){
        Text(if(on)"GPU 局部出片实验 · 开" else "GPU 局部出片实验 · 关")
    }
}

@Composable
internal fun rememberReviewMixedBackend(context:android.content.Context,sourceSha:String?):Boolean? {
    val prefs=remember(context){RapidPreviewLab.prefs(context)}
    var sameCpu by remember(prefs,sourceSha){mutableStateOf(MixedOriginalRegion.wantsSameCpu(context,sourceSha))}
    DisposableEffect(prefs,sourceSha){
        val watcher=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==MixedOriginalRegion.REVIEW_SAME_CPU||key==null)sameCpu=MixedOriginalRegion.wantsSameCpu(context,sourceSha)
        }
        prefs.registerOnSharedPreferenceChangeListener(watcher)
        sameCpu=MixedOriginalRegion.wantsSameCpu(context,sourceSha)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(watcher)}
    }
    return OriginalPixelsLab.reviewMixedGpu?:if(sameCpu)false else null
}

@Composable
internal fun ReviewMixedCpuOptIn(store:FinishStore,current:Boolean?,sourceSha:String?){
    if(!MixedOriginalRegion.canOptIn(store.context)||OriginalPixelsLab.reviewMixedGpu!=null||sourceSha==null)return
    val prefs=remember(store){RapidPreviewLab.prefs(store.context)}
    val on=current==false
    TextButton(onClick={
        prefs.edit().apply{
            if(on)remove(MixedOriginalRegion.REVIEW_SAME_CPU)
            else putString(MixedOriginalRegion.REVIEW_SAME_CPU,sourceSha)
        }.apply()
    }){
        Text("此类原像素查看与导出均用 CPU · "+if(on)"实验开启" else "关闭")
    }
}

@Composable
internal fun ReviewExact45CpuSwitch(store:FinishStore){
    if(!RapidPreviewLab.available(store.context))return
    val prefs=remember(store){RapidPreviewLab.prefs(store.context)}
    var on by remember(prefs){mutableStateOf(LocalBandGpu.reviewExact45Jpeg(store.context))}
    TextButton(onClick={on=!on;prefs.edit().putBoolean(LocalBandGpu.REVIEW_EXACT_45_JPEG,on).apply()}){
        Text("45MP 四蒙版 JPEG CPU 回退加速 · "+if(on)"实验开启" else "关闭")
    }
}

@Composable
internal fun RapidBoundedLocalSwitch(store:FinishStore){
    if(!RapidPreviewLab.available(store.context))return
    val prefs=remember(store){RapidPreviewLab.prefs(store.context)}
    var on by remember(prefs){mutableStateOf(prefs.getBoolean("rapid_bounded_local",false))}
    TextButton(onClick={on=!on;prefs.edit().putBoolean("rapid_bounded_local",on).apply()}){
        Text(if(on)"局部原尺寸实验 · 开" else "局部原尺寸实验 · 关")
    }
}

// The ordinary strength path borrows a single settled image's immutable deltas.
// The user's GPU opt-in, a live source and the manual analysis gate are mandatory.
// No marker, reanalysis, texture extraction, LUT or altered mask can qualify.
internal fun portraitSource249(d:FinishIo.Decoded, uri:Uri, enabled:Boolean,
                               gallery:Boolean, manual:Boolean):Boolean {
    if(!enabled || !gallery || !manual || d.sourceUri!=uri || d.editorOffline || d.rawDeveloped ||
        d.bitmap.isRecycled || d.bitmap.width.toLong()*d.bitmap.height>2097152L)return false
    val name=d.photo.filename
    val linear=d.rawPreview
    if(linear!=null)return name.endsWith(".nef",true) && linear.camera==null &&
        linear.width==d.bitmap.width && linear.height==d.bitmap.height
    return d.rawPreview==null && (name.endsWith(".jpg",true)||name.endsWith(".jpeg",true))
}
internal fun portraitRecipe249(r:FinishRecipe):Boolean {
    val p=r.color.portrait?.takeIf { it.active }?:return false
    return !r.export.ultraHdr && r.automaticMasks.isEmpty() &&
        r.color==ColorLayer(portrait=p) && r.photoLocal.neutral &&
        r.photoCrop.isIdentity && r.layout==LayoutLayer() && r.marks==MarksLayer() &&
        p.steps.size<=4 && p.steps.none { it.nativeTexture || org.nlink.portrait.Body46.isBody(it.algorithm) }
}

/** A TextureView change republishes the pair (request, target). An ordinary exact
 * CPU request is independent of target, including a cold manual analysis. Keep the
 * existing approval in flight. This book-keeping belongs to a single opened source. */
internal class ExactDispatch250 {
    private var sent:EditorPreviewRequest?=null
    fun same(request:EditorPreviewRequest):Boolean {
        if(sent!=request || request.dragging)sent=null
        return sent!=null
    }
    fun accepted(request:EditorPreviewRequest){sent=request.takeUnless { it.dragging }}
}

private val studioCpuLane=Dispatchers.Default.limitedParallelism(1)
private data class CpuPreviewRequest(val recipe:FinishRecipe,val fast:Boolean,val fit:Boolean,val t0:Long,val epoch:Long)
@Composable
internal fun rememberPreview(store: FinishStore, photo: Uri?, recipe: FinishRecipe, dragging: Boolean,
    fit:Boolean=true,kind:String="sample",allowGrid18:Boolean=false,trial89:Boolean=false,handlerTrial91:Boolean=false,
    previous116:Boolean=false,commit117:Boolean=true,inline120:Boolean=true,first122:Boolean=false,manual202:ManualPortrait202?=null): StudioImage {
    val uri = photo ?: Uri.parse("android.resource://${store.context.packageName}/${R.raw.studio_sample}")
    val requested18=remember(uri,kind){
        kind=="gallery" && uri.scheme=="content" && EditorGrid18.enabled(store.context)
    }
    val fitRequested18=remember(uri,kind){
        kind=="gallery" && uri.scheme=="content" && EditorFit18.enabled(store.context)
    }
    val displayFit18=fitRequested18 && allowGrid18 && recipe.automaticMasks.isEmpty() && EditorGrid18.eligible(recipe)
    val aligned18=!fitRequested18 && requested18 && allowGrid18 && EditorGrid18.eligible(recipe)
    // A change across the experiment boundary owns a new mailbox and a new GL target.
    val image = remember(uri,aligned18,displayFit18,trial89,handlerTrial91,previous116,commit117,inline120,first122) {
        StudioImage(kind=="gallery" && AesPreview25.enabled(store.context) &&
            java.io.File(store.context.cacheDir,"aes40-pointer").isFile,originalIo55=store.io,trial89=trial89,handlerTrial91=handlerTrial91)
    }
    if(image.trialLane89!=null) DisposableEffect(image){onDispose{image.stopExposure89(true)}}
    val rapid=rememberRapidPreviewEnabled(store)
    val live=rememberLiveColor(store)
    val state=Triple(recipe,dragging,fit)
    val portraitGeneration=if(recipe.color.reshape!=null || recipe.color.portrait?.active==true || recipe.color.skinGuard?.active==true)PortraitHost.modelGeneration.collectAsState().value else -1L
    val seenGeneration=remember(uri){longArrayOf(-1L)}
    val request202=manual202?.requestId?:0L
    val eventTime=remember(state,portraitGeneration,request202){
        // If an input was already accepted on the UI thread, this composition
        // acknowledges that request. Do not give the same slider value a second clock.
        val offered=if(image.pointer40 && dragging && fit)image.previewRequest?.takeIf {
            it.dragging && it.fit && it.epoch==image.previewEpoch && it.recipe==recipe
        } else null
        offered?.clock ?: if(RapidPreviewLab.probe!=null&&RapidPreviewLab.eventNs!=0L)RapidPreviewLab.eventNs else System.nanoTime()
    }
    val previewComposeStart=if(RapidPreviewLab.profiling)System.nanoTime() else 0L
    val previewCpuStart=if(previewComposeStart!=0L)android.os.Debug.threadCpuTimeNanos()else 0L
    SideEffect {
        if(previewComposeStart!=0L){
            RapidPreviewLab.record("compose-preview-to-apply-thread-cpu",android.os.Debug.threadCpuTimeNanos()-previewCpuStart)
            val now=System.nanoTime()
            RapidPreviewLab.record("compose-preview-to-apply",now-previewComposeStart)
            RapidPreviewLab.record("input-to-compose-apply",now-eventTime)
        }
        manual202?.observe(recipe)
        val requested202=image.seenRequest202!=request202
        image.seenRequest202=request202
        val active=dragging&&fit
        val old=image.recipe
        val modelChanged=seenGeneration[0]>=0L&&portraitGeneration>=0L&&seenGeneration[0]!=portraitGeneration
        seenGeneration[0]=portraitGeneration
        if(modelChanged){
            image.draft40=null
            image.output=null;image.cpuOutputRecipe=null;image.settledColorRequest=null
            image.frameStamp=null;image.portraitInfo=null;image.portraitStatus=null
        }
        if(requested202||modelChanged||image.dragging!=active||(!active&&old!=recipe)||old?.photoCrop!=recipe.photoCrop||image.live!=live){
            if(image.pointer40)image.draft40?.let { frame ->
                // Preserve the last displayed draft until the normal exact release
                // replaces it. It keeps its original recipe, timestamp and draft route.
                image.output=frame.bitmap
                image.frameStamp=frame.stamp
                image.cpuOutputRecipe=frame.recipe
                image.settledColorRequest=null
                image.draft40=null
            }
            image.previewEpoch++
            image.waiting.clear()
        }
        image.live=live
        image.dragging=active
        image.recipe=recipe
        // Publish request and its epoch together. A collector may wake on a compose
        // snapshot before SideEffect ran; it must never receive half a generation.
        val early89=if(active && live)image.exposure89?.acknowledge(recipe,image.previewEpoch,image.liveTarget) else null
        val early117=if(active && live && !modelChanged)
            image.lane117?.acknowledge(recipe,image.previewEpoch,image.liveTarget) else null
        image.previewRequest=early117 ?: early89 ?: EditorPreviewRequest(recipe,dragging,fit,eventTime,image.previewEpoch)
        if(early117!=null)RapidPreviewLab.stageObserver15?.let{ log->
            val at=System.nanoTime()
            log("composition117",early117.clock,at)
            log("applied",early117.clock,at)
        }
        else if(early89==null)RapidPreviewLab.stageObserver15?.invoke("applied",eventTime,System.nanoTime())
        else RapidPreviewLab.stageObserver15?.invoke("composition89",early89.clock,System.nanoTime())
        image.publish15()
        image.offer30?.invoke(requireNotNull(image.previewRequest))
    }
    // Keep the existing per-photo conflating worker. No export can reuse this cache.
    LaunchedEffect(uri, aligned18, displayFit18, trial89, handlerTrial91, first122, recipe.layout.formatId, recipe.layout.ratio, recipe.marks.exifPlate, recipe.export.sizeMode, recipe.color.rawDevelop,rapid,live) {
        image.rendering = true
        val trim=java.util.concurrent.atomic.AtomicBoolean()
        val callbacks=object:android.content.ComponentCallbacks2{
            override fun onTrimMemory(level:Int){if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)trim.set(true)}
            override fun onLowMemory(){trim.set(true)}
            override fun onConfigurationChanged(newConfig:android.content.res.Configuration) {}
        }
        val ctx=store.context.applicationContext
        ctx.registerComponentCallbacks(callbacks)
        var gpu:LiveColorPreview.Session?=null
        var opened:LiveTarget?=null
        var blocked:LiveTarget?=null
        var pendingPresentation:Job?=null
        val fallback=Channel<CpuPreviewRequest?>(Channel.CONFLATED)
        try {
            val grid18=if(aligned18)EditorGrid18() else null
            val original18 = withContext(Dispatchers.IO) {
                val scope=kotlinx.coroutines.currentCoroutineContext()
                val decoded=if(photo==null)store.io.previewSource(uri,"Studio.png",recipe)
                    else store.io.editorPreviewSource(uri,store.files.name(uri),recipe,grid18) {
                        scope.ensureActive()
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    }
                if (photo != null) decoded else decoded.copy(photo = FinishPhoto(
                    com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary(
                        "Nikon Z 6II", "NIKKOR Z 24–70mm f/4 S", "35 mm", "f/8", "1/250 s", "100"),
                    "2026-12-12", "Studio.png", "07:15"))
            }
            ensureActive()
            val input=grid18?.display?.let{original18.copy(bitmap=it)}?:original18
            image.input=original18
            image.fitSampling18=if(displayFit18)EditorFit18.mapping(original18) else null
            image.display18=grid18?.display
            image.gridHit18=grid18?.fromCache==true
            if(aligned18)android.util.Log.i("NLinkGrid18","display="+(input!==original18)+
                " offline="+original18.editorOffline+" orientation="+original18.originalOrientation)
            coroutineScope {
                val ordinary249=!RapidPreviewLab.available(ctx) &&
                    portraitSource249(input,uri,live,kind=="gallery",manual202!=null)
                val try109=ordinary249 || live && kind=="gallery" && com.nikonlink.app.BuildConfig.DEBUG &&
                    RapidPreviewLab.available(ctx) && java.io.File(ctx.cacheDir,"portrait109").isFile
                var anchor109:PortraitLive109?=null // UI owner, committed on accepted CPU completion only
                var attached109=false
                val lane117=if(try109&&!previous116&&image.dispatch15==null&&image.trialLane89==null&&
                    !image.pointer40&&(ordinary249 || input.rawPreview==null&&!input.photo.filename.endsWith(".nef",true))&&
                    (ordinary249 || !java.io.File(ctx.cacheDir,"aes30-direct").exists()))StrengthLane117<LiveTarget>(commit117,inline120) else null
                // Preserve the single ordinary main/GL flow. A confirmed, fitted
                // RAW EV gesture may update it before the next composition.
                val ev250=if(lane117!=null && ordinary249 && input.rawPreview!=null)
                    Exposure89(lane117.mailbox) else null
                if(lane117!=null){
                    image.rawEv250=ev250
                    image.lane117=lane117
                    lane117.publish(image.previewRequest,image.liveTarget)
                }
                var sent30:EditorPreviewRequest?=null
                val exact250=if(kind=="gallery" && manual202!=null && !RapidPreviewLab.available(ctx))
                    ExactDispatch250() else null
                // CPU exact/fallback work has its own bounded latest-item lane. A native
                // CPU tile may finish before acknowledging cancellation; it never stalls
                // the GL lane, and stale results cannot publish.
                val cpu=launch {
                    val worker=store.io.PreviewLayers(input,rapid,grain23=kind=="gallery" && GrainGrid23.enabled(ctx))
                    worker.manual202=manual202?.gate
                    // Pending is a normal edit state. Do not report an error or leave a spinner.
                    fun hold202(r:CpuPreviewRequest){
                        if(image.previewEpoch!=r.epoch||image.recipe!=r.recipe||image.input!==original18)return
                        image.rendering=false
                        image.error=""
                        image.liveVisible=false
                        image.livePrimed=false
                        image.settledColorRequest=null
                        image.draft40=null
                        image.portraitStatus=null
                        val prior=image.cpuOutputRecipe
                        // The old frame must not be mistaken for a different target or geometry.
                        if(prior==null || prior.color.portrait!=r.recipe.color.portrait ||
                            prior.photoCrop!=r.recipe.photoCrop || prior.color.reshape!=r.recipe.color.reshape){
                            image.output=null
                            image.cpuOutputRecipe=null
                            image.frameStamp=null
                        }
                    }
                    worker.trial25=kind=="gallery" && AesPreview25.enabled(ctx)
                    // One worker owns the settled image, the coefficient snapshot and the
                    // short-lived sparse overlay. A mixed recipe falls back to the full pass.
                    worker.sparseTrial25=worker.trial25 && !java.io.File(ctx.cacheDir,"aes29-dense").isFile
                    val rapid117:((FinishRecipe)->Unit)?=if(lane117==null) null else quick@{ next->
                        val prior=image.previewRequest?:return@quick
                        val target=image.liveTarget?:return@quick
                        if(!isActive || !image.live || !image.dragging || image.lane117!==lane117 ||
                            target===blocked || !target.surface.isValid || image.error.isNotEmpty() ||
                            image.cpuOutputRecipe==null || prior.recipe!=image.recipe || trim.get() ||
                            seenGeneration[0]!=PortraitHost.modelGeneration.value ||
                            ordinary249 && manual202?.gate?.ready(next)!=true ||
                            anchor109?.accepts(input.bitmap,next)!=true)return@quick
                        val at=if(RapidPreviewLab.probe!=null&&RapidPreviewLab.eventNs!=0L)
                            RapidPreviewLab.eventNs else System.nanoTime()
                        val trace121=RapidPreviewLab.stageObserver15
                        trace121?.invoke("enter121",at,System.nanoTime())
                        lane117.offer(prior,next,at,image.previewEpoch,target){proposed->
                            image.recipe=next
                            image.previewRequest=proposed
                            RapidPreviewLab.stageObserver15?.let { log->
                                val time=System.nanoTime()
                                log("early117",at,time)

                            }
                        }
                        trace121?.invoke("leave121",at,System.nanoTime())
                    }
                    if(input.rawPreview!=null||input.photo.filename.endsWith(".nef",ignoreCase=true)){
                        worker.handoff205=kind=="gallery" && worker.manual202!=null && input.rawPreview!=null
                        val raw249=kind=="gallery" && input.rawPreview!=null && !input.editorOffline &&
                            !RapidPreviewLab.available(ctx)
                        fun merge249(a:EditorPreviewRequest,b:EditorPreviewRequest):Boolean {
                            if(!raw249 || !a.mergeRaw249(b))return false
                            val posed=a.recipe.color.portrait?.active==true
                            // Never race a live target or a transition into/out of manual analysis.
                            return if(posed)manual202?.gate?.ready(b.recipe)==true &&
                                (anchor109==null || image.liveTarget==null || image.liveTarget===blocked) else !live
                        }
                        fun CpuPreviewRequest.frame249()=EditorPreviewRequest(recipe,fast,fit,t0,epoch)
                        if(rapid117!=null)image.touch40=rapid117
                        RapidPreviewLab.record(if(raw249)"raw-drag249" else "r2-raw-original-collectLatest",0L)
                        try{
                            fallback.receiveAsFlow().collectDrag249({ a,b -> merge249(a.frame249(),b.frame249()) }) { r ->
                                val owned=java.util.concurrent.atomic.AtomicReference<Bitmap?>()
                                try{
                                    val prior109=anchor109
                                    var prepared109:PortraitLive109?=null
                                    val result=runInterruptible(studioCpuLane){
                                        if(trim.getAndSet(false))worker.clearDraft()
                                        RapidPreviewLab.stageObserver15?.invoke("start28",r.t0,System.nanoTime())
                                        worker.render(r.recipe,r.fast,r.fit).also{
                                            owned.set(it)
                                            RapidPreviewLab.stageObserver15?.invoke("done28:"+worker.lastRoute,r.t0,System.nanoTime())
                                            if(try109&&!r.fast&&r.fit &&
                                                (!ordinary249 || portraitRecipe249(r.recipe) && worker.manual202?.ready(r.recipe)==true))
                                                prepared109=worker.livePortrait109(r.recipe,prior109)
                                        }
                                    }
                                    currentCoroutineContext().ensureActive()
                                    val completed=EditorPreviewRequest(r.recipe,r.fast,r.fit,r.t0,r.epoch)
                                    val exact=image.commitRawFrame162(original18,completed,result,worker.measurement25?.draft==true)
                                    if(exact || (image.previewRequest?.let { merge249(completed,it) }==true &&
                                            image.interimRaw249(original18,completed,result))){
                                        RapidPreviewLab.stageObserver15?.invoke("publish28",r.t0,System.nanoTime())
                                        if(exact && worker.handoff205 && image.settledColorRequest==completed)
                                            worker.accept205(result)
                                        if(try109&&!r.fast)anchor109=prepared109
                                        image.portraitInfo=worker.portraitInfo
                                        image.portraitStatus=worker.portraitStatus
                                        image.liveVisible=false;image.livePrimed=false
                                        if(RapidPreviewLab.probe!=null)image.frameStamp=RapidPreviewLab.Frame(
                                            kind,uri.toString(),worker.lastRoute,result.width,result.height,r.t0,System.nanoTime(),r.recipe)
                                        image.rendering=!exact;image.error=""
                                        owned.set(null)
                                    }
                                }catch(_:PortraitGate202.Pending){hold202(r)}
                                catch(_:PortraitGate202.Stale){ensureActive()}
                                catch(e:CancellationException){throw e}
                                catch(e:InterruptedException){ensureActive()}
                                catch(e:Exception){
                                    if(image.previewEpoch==r.epoch&&image.recipe==r.recipe){
                                        image.portraitStatus=null
                                        image.portraitInfo=null
                                        image.error=e.message?:"预览失败，请重新选择照片"
                                        image.rendering=false
                                    }
                                }finally{worker.drop205();owned.getAndSet(null)?.takeUnless{it===input.bitmap}?.recycle()}
                            }
                        }finally{
                            if(image.touch40===rapid117)image.touch40=null
                            worker.close()
                        }
                        return@launch
                    }
                    // Only the isolated Y700 gallery can opt in. The baseline
                    // snapshotFlow and all native/RAW preview paths stay intact.
                    val pointer40=worker.trial25 && image.dispatch15==null && image.pointer40
                    val early30=pointer40 || (worker.trial25 && image.dispatch15==null && image.exposure89==null &&
                        java.io.File(ctx.cacheDir,"aes30-direct").isFile)
                    var settled30:FinishRecipe?=null
                    fun samePortrait(a:FinishRecipe,b:FinishRecipe):Boolean {
                        val ap=a.color.portrait?.takeIf{it.active}?:return false
                        val bp=b.color.portrait?.takeIf{it.active}?:return false
                        return a.copy(color=a.color.copy(portrait=ap.atFullStrength()))==
                            b.copy(color=b.color.copy(portrait=bp.atFullStrength()))
                    }
                    fun canCoalesce(a:CpuPreviewRequest,b:CpuPreviewRequest) =
                        a.fast&&b.fast&&a.fit==b.fit&&a.epoch==b.epoch&&samePortrait(a.recipe,b.recipe)
                    suspend fun paint(r:CpuPreviewRequest){
                        val owned=java.util.concurrent.atomic.AtomicReference<Bitmap?>()
                        try{
                            val prior109=anchor109
                            var prepared109:PortraitLive109?=null
                            val result=runInterruptible(studioCpuLane){
                                if(trim.getAndSet(false))worker.clearDraft()
                                RapidPreviewLab.stageObserver15?.invoke("start28",r.t0,System.nanoTime())
                                worker.render(r.recipe,r.fast,r.fit).also{
                                    owned.set(it)
                                    if(try109&&!r.fast&&r.fit &&
                                        (!ordinary249 || portraitRecipe249(r.recipe) && worker.manual202?.ready(r.recipe)==true))
                                        prepared109=worker.livePortrait109(r.recipe,prior109)
                                    RapidPreviewLab.stageObserver15?.let { report ->
                                        val done=System.nanoTime()
                                        report("done28:"+(worker.measurement25?.report()?:worker.lastRoute),r.t0,done)
                                    }
                                }
                            }
                            currentCoroutineContext().ensureActive()
                            val wanted=image.previewRequest
                            val exact=image.recipe==r.recipe&&wanted==EditorPreviewRequest(r.recipe,r.fast,r.fit,r.t0,r.epoch)
                            val sameGesture=wanted!=null&&image.dragging&&
                                r.fast&&wanted.dragging&&r.fit==wanted.fit&&wanted.clock>=r.t0&&samePortrait(r.recipe,wanted.recipe)
                            // A completed in-gesture frame is monotonic and may be shown while the newest
                            // value stays queued. Release/tool/photo changes never accept it.
                            if(image.previewEpoch==r.epoch&&(exact||sameGesture)){
                                if(try109&&!r.fast)anchor109=prepared109
                                RapidPreviewLab.stageObserver15?.invoke("publish28",r.t0,System.nanoTime())
                                if(early30&&worker.measurement25?.draft!=true){
                                    settled30=r.recipe.takeIf{!r.fast&&r.fit&&worker.measurement25!=null}
                                }
                                image.portraitInfo=worker.portraitInfo
                                image.portraitStatus=worker.portraitStatus
                                val stamp=if(RapidPreviewLab.probe!=null)RapidPreviewLab.Frame(
                                    kind,uri.toString(),worker.lastRoute,result.width,result.height,r.t0,System.nanoTime(),r.recipe) else null
                                if(pointer40 && r.fast && worker.measurement25?.draft==true &&
                                    image.output?.let{it.width==result.width&&it.height==result.height}==true){
                                    image.draft40=PortraitFrame40(result,r.recipe,stamp)
                                }else{
                                    image.draft40=null
                                    image.output=result
                                    image.cpuOutputRecipe=r.recipe
                                    image.settledColorRequest=wanted?.settledColorOutput(exact,r.fast,worker.measurement25?.draft==true)
                                    image.frameStamp=stamp
                                }
                                image.liveVisible=false;image.livePrimed=false
                                image.rendering=false;image.error=""
                                owned.set(null)
                            }
                        }catch(_:PortraitGate202.Pending){hold202(r)}
                        catch(_:PortraitGate202.Stale){currentCoroutineContext().ensureActive()}
                        catch(e:CancellationException){throw e}
                        catch(e:InterruptedException){currentCoroutineContext().ensureActive()}
                        catch(e:Exception){
                            if(image.previewEpoch==r.epoch&&image.recipe==r.recipe){
                                image.portraitStatus=null;image.portraitInfo=null
                                image.error=e.message?:"预览失败，请重新选择照片"
                                image.rendering=false
                            }
                        }finally{owned.getAndSet(null)?.takeUnless{it===input.bitmap}?.recycle()}
                    }
                    var outstanding:Job?=null
                    var running:CpuPreviewRequest?=null
                    var pending:CpuPreviewRequest?=null
                    var ticket=0L
                    fun launchNext(request:CpuPreviewRequest){
                        val serial=++ticket
                        running=request
                        // runInterruptible(studioCpuLane) is the first suspension.
                        // Enqueue it now rather than waiting for another UI dispatch.
                        val direct=early30 && request.fast && sent30?.clock==request.t0 &&
                            sent30?.epoch==request.epoch && sent30?.recipe==request.recipe
                        val child=launch(start=if(direct)CoroutineStart.UNDISPATCHED else CoroutineStart.LAZY) {
                            try{paint(request)}
                            finally{
                                if(ticket==serial&&isActive){
                                    outstanding=null;running=null
                                    val following=pending;pending=null
                                    if(following!=null)launchNext(following)
                                }
                            }
                        }
                        if(ticket==serial&&!child.isCompleted)outstanding=child
                        if(!direct)child.start()
                    }
                    // Skip the round trip through snapshotFlow only when the
                    // source is settled and the only change is portrait strength.
                    // One live job and one replaceable slot, as in the baseline.
                    var seen30=image.previewRequest
                    val offer:((EditorPreviewRequest)->Unit)?=if(!early30)null else offer@{ q ->
                        if(!isActive||seen30==q)return@offer
                        seen30=q
                        val prev=sent30
                        sent30=null
                        val base=settled30
                        val r=CpuPreviewRequest(q.recipe,q.dragging,q.fit,q.clock,q.epoch)
                        val now=running
                        if(try109 && q.dragging && q.fit && image.liveTarget!=null &&
                            anchor109?.accepts(input.bitmap,q.recipe)==true){
                            if(prev!=null)pending=null
                            return@offer
                        }
                        if(!q.dragging||!q.fit||base==null||image.liveVisible||image.livePrimed||
                            image.error.isNotEmpty()||image.cpuOutputRecipe==null||
                            !samePortrait(base,q.recipe)||(now!=null&&!canCoalesce(now,r))){
                            // No queued strength sample may delay a release or a
                            // different tool. Existing collector cancels the in-flight
                            // job and retains full release / undo semantics.
                            if(prev!=null)pending=null
                            settled30=null
                            return@offer
                        }
                        // During cancelAndJoin the previous slot is no longer
                        // serviced. Let the regular collector consume this request.
                        if(now!=null&&outstanding?.isActive!=true)return@offer
                        if(now==null&&image.rendering)return@offer
                        pendingPresentation?.cancel();pendingPresentation=null
                        image.waiting.clear()
                        image.rendering=true
                        sent30=q
                        RapidPreviewLab.stageObserver15?.let{log->
                            val at=System.nanoTime()
                            log("collected",q.clock,at)
                            log(if(now==null)"idle30" else "pending30",q.clock,at)
                        }
                        if(now==null)launchNext(r) else pending=r
                    }
                    if(offer!=null)image.offer30=offer
                    // First event, release, geometry, model changes and tool switches
                    // still go through composition. Only an in-gesture strength edit may
                    // overlap the UI traversal with a render in the existing bounded lane.
                    val touch:((FinishRecipe)->Unit)?=if(!pointer40||offer==null)null else touch@{ next ->
                        val prior=image.previewRequest?:return@touch
                        if(!image.dragging || !prior.dragging || !prior.fit || prior.epoch!=image.previewEpoch ||
                            prior.recipe==next || settled30==null || image.liveVisible || image.livePrimed ||
                            seenGeneration[0]!=PortraitHost.modelGeneration.value ||
                            !samePortrait(prior.recipe,next))return@touch
                        val at=if(RapidPreviewLab.probe!=null&&RapidPreviewLab.eventNs!=0L)
                            RapidPreviewLab.eventNs else System.nanoTime()
                        val proposed=prior.copy(recipe=next,clock=at)
                        offer(proposed)
                        if(sent30==proposed){
                            image.recipe=next
                            image.previewRequest=proposed
                            RapidPreviewLab.stageObserver15?.invoke("pointer40",at,System.nanoTime())
                        }
                    }
                    if(rapid117!=null || touch!=null)image.touch40=rapid117?:touch
                    try{
                        fallback.receiveAsFlow().collect { request ->
                            // A late duplicate from an earlier Surface transition
                            // cannot cancel or replace a newer direct delivery. The
                            // same UI SideEffect clears sent30 before every release,
                            // nonmatching request and new epoch.
                            if(sent30!=null&&sent30==image.previewRequest)return@collect
                            val now=running
                            if(now!=null&&request!=null&&canCoalesce(now,request)){
                                pending=request
                            }else{
                                ++ticket
                                pending=null
                                outstanding?.cancelAndJoin()
                                outstanding=null;running=null
                                if(request!=null)launchNext(request)
                            }
                        }
                    }finally{
                        if(image.touch40===touch || image.touch40===rapid117)image.touch40=null
                        if(image.offer30===offer)image.offer30=null
                        ++ticket
                        pending=null
                        withContext(NonCancellable){outstanding?.cancelAndJoin()}
                        worker.close()
                    }
                }
                try{
                    val mailbox=lane117?.mailbox ?: image.dispatch15 ?: image.exposure89?.mailbox
                    val stream:kotlinx.coroutines.flow.Flow<Pair<EditorPreviewRequest?,LiveTarget?>> =
                        mailbox ?: snapshotFlow { image.previewRequest to image.liveTarget }.conflate()
                    stream.collectPreview91(image.handler91 || lane117!=null,lane117?.dispatcher120()) collect@{ pair ->
                        val (request,target)=pair
                        if(request==null)return@collect
                        val (next,fast,viewFit,t0,epoch)=request
                        val sameExact=exact250?.same(request)==true
                        val alreadySent=sent30==request || sameExact
                        if(sameExact)RapidPreviewLab.stageObserver15?.invoke("surface250",t0,System.nanoTime())
                        if(!alreadySent)RapidPreviewLab.stageObserver15?.let { log->
                            val at=System.nanoTime()
                            log("collected",t0,at)
                            if(lane117!=null&&fast)log("lane121:"+lane117.mode121+":"+
                                (if(lane117.deliveredInline121(request))1 else 0),t0,at)
                        }
                        if(image.previewRequest!=request)return@collect
                        pendingPresentation?.cancel();pendingPresentation=null
                        if(!alreadySent)image.rendering=true
                        // Experimental FP32 guide is a drag-only optimization. Exact released output
                        // runs on the existing CPU lane, with cancellation/epoch protection.
                        val lab=RapidPreviewLab.available(store.context)
                        val releaseExact=lab&&!fast&&LiveColorPreview.usesResidentGuide(input,next)
                        // Always settle on the normal rendered image outside the lab, even if
                        // the drag surface never delivered its last callback.
                        if(try109 && (trim.get()||anchor109?.accepts(input.bitmap,next)==false))anchor109=null
                        val portrait109=anchor109?.takeIf{fast && viewFit && target!=null && target!==blocked &&
                            image.error.isEmpty() && image.cpuOutputRecipe!=null && !alreadySent}
                        val permitted202=manual202==null || next.color.portrait?.active!=true || manual202.gate.ready(next)
                        val candidate=permitted202&&live&&(fast||lab)&&viewFit&&target!=null&&next.color.skinGuard?.active!=true&&
                            (portrait109!=null || LiveColorPreview.supported(input,next))
                        val sample18=image.fitSampling18?.takeIf{
                            candidate && target!=null && target.display.width in 1 until input.bitmap.width &&
                                target.display.height in 1 until input.bitmap.height
                        }
                        val requiresAes=next.color.aes?.active==true
                        val aes=if(candidate&&requiresAes)try {
                            withContext(store.editDispatcher){store.io.liveAes(input,next){ensureActive()}}
                        }catch(e:CancellationException){throw e}catch(_:BaseColorUnavailable){null}
                        else null
                        if(image.previewRequest!=request)return@collect
                        val eligible=candidate&&(!requiresAes||aes!=null)
                        if(releaseExact&&image.previewEpoch==epoch)fallback.trySend(CpuPreviewRequest(next,false,viewFit,t0,epoch))
                        val route=if(portrait109!=null)"gpu-portrait109" else if(fast)"gpu-live" else if(releaseExact)"gpu-release" else "full"
                        if(gpu!=null&&(opened!==target||trim.getAndSet(false))){
                            withContext(NonCancellable+LiveColorPreview.owner){gpu?.close();gpu=null}
                            opened=null
                        }
                        if(attached109 && portrait109==null){
                            image.waiting.keys.removeAll { image.waiting[it]?.field109!=null }
                            if(anchor109==null){ image.liveVisible=false;image.livePrimed=false }
                            withContext(NonCancellable+LiveColorPreview.owner){
                                if(gpu?.dropPortrait109()==false){gpu?.close();gpu=null;opened=null}
                            }
                            attached109=false
                        }
                        if(eligible&&target!==blocked){
                            image.livePrimed=true
                            if(!releaseExact)fallback.trySend(null)
                            val pts=System.nanoTime()
                            if(RapidPreviewLab.profiling)RapidPreviewLab.record("input-to-gl-schedule",pts-t0)
                            while(image.waiting.size>6)image.waiting.remove(image.waiting.keys.first())
                            image.waiting[pts]=LiveFrame(RapidPreviewLab.Frame(kind,uri.toString(),
                                route,input.bitmap.width,input.bitmap.height,t0,pts),
                                next,epoch,!fast,portrait109)
                            val observer91=RapidPreviewLab.stageObserver15
                            val timing91=if(observer91!=null)LongArray(if(portrait109!=null)9 else 4) else null
                            val confirm250=ordinary249 && fast && input.rawPreview!=null && pureExposure250(next)
                            val drew=withContext<Boolean?>(LiveColorPreview.owner){
                                RapidPreviewLab.stageObserver15?.invoke("owner",t0,System.nanoTime())
                                // Only a superseded, not-yet-started live job is skipped.
                                // Never touch Compose state from GL, never preempt nativeDraw,
                                // never discard a settled frame or classify a skip as failure.
                                if(fast && mailbox!=null && mailbox.value!==pair)
                                    return@withContext null
                                try {
                                    if(gpu==null){
                                        gpu=LiveColorPreview.open(requireNotNull(target).surface,input,portrait109!=null,first122 && portrait109!=null)
                                        opened=target
                                    }
                                    // Same full-resolution source and exact GPU kernels in both
                                    // phases: an unchanged release re-presents a resident result.
                                    if(timing91!=null)timing91[0]=System.nanoTime()
                                    val drawn=gpu?.draw(next,pts,fast||releaseExact,aes,sample18,timing91,portrait109)==true
                                    // Begin the consumer check without waiting for main coroutine resumption.
                                    // This is the only cross-thread operation: View.post, not view state or a latch.
                                    if(drawn && (portrait109!=null || confirm250) && lane117?.commit==true)
                                        target.display.post { target.commit117?.invoke(pts) }
                                    drawn
                                }catch(e:CancellationException){throw e}
                                catch(e:Exception){
                                    android.util.Log.w("NLinkLiveGpu","GPU preview rejected; using CPU fallback",e);false
                                }finally{
                                    if(timing91!=null)timing91[3]=System.nanoTime()
                                }
                            }
                            if(drew==null){
                                image.waiting.remove(pts)
                                RapidPreviewLab.stageObserver15?.invoke("obsolete",t0,System.nanoTime())
                                return@collect
                            }
                            // Timestamp return before writing any new log rows. These are CPU-side
                            // markers; successful nativeDraw includes queueing, not panel scanout.
                            if(observer91!=null && timing91!=null) {
                                val resumed91=System.nanoTime()
                                observer91("pts91:$pts",t0,pts)
                                if(timing91[0]!=0L)observer91("drawStart86",t0,timing91[0])
                                if(timing91[1]!=0L)observer91("jniStart91",t0,timing91[1])
                                if(timing91[2]!=0L)observer91("jniEnd91",t0,timing91[2])
                                observer91(if(drew)"drawDone86" else "drawFailed86",t0,timing91[3])
                                observer91("returned",t0,resumed91)
                                if(drew && portrait109!=null)
                                    observer91("field123:"+timing91.drop(4).joinToString(":"),t0,timing91[3])
                            }
                            if(RapidPreviewLab.probe!=null&&(image.debugSends++<8||!fast))android.util.Log.d("NLinkLiveVerify",
                                "submitted stamp=$pts e=$epoch/${image.previewEpoch} fast=$fast ok=$drew raw=${input.rawPreview!=null}")
                            if(drew){
                                if(portrait109!=null){
                                    attached109=true
                                    if(lane117?.commit!=true)target?.display?.postInvalidateOnAnimation()
                                }
                                if(image.previewEpoch==epoch)image.error=""
                                if(!fast&&target!=null){
                                    target.display.postInvalidateOnAnimation()
                                    pendingPresentation=launch {
                                        delay(24)
                                        fun stillPending()=image.previewRequest==request&&image.liveTarget===target&&
                                            image.lastLatch<pts
                                        if(stillPending()){
                                            // A single queued buffer can be delayed by the display
                                            // backend at idle. Re-present the same resident image, never
                                            // schedule a second compute pipeline.
                                            val retry=System.nanoTime()
                                            image.waiting[retry]=LiveFrame(RapidPreviewLab.Frame(kind,uri.toString(),
                                                route,input.bitmap.width,input.bitmap.height,t0,retry),next,epoch,true)
                                            withContext(LiveColorPreview.owner){
                                                if(opened===target)gpu?.draw(next,retry,releaseExact,aes,sample18)
                                            }
                                            target.display.postInvalidateOnAnimation()
                                            delay(150)
                                            if(stillPending()){
                                                android.util.Log.w("NLinkLiveGpu","settled presentation stalled; exact CPU fallback")
                                                image.waiting.remove(retry);image.waiting.remove(pts)
                                                fallback.trySend(CpuPreviewRequest(next,fast,viewFit,t0,epoch))
                                            }
                                        }
                                    }
                                }
                                return@collect
                            }
                            image.waiting.remove(pts);blocked=target
                            if(image.previewEpoch==epoch&&image.cpuOutputRecipe!=next){image.liveVisible=false;image.livePrimed=false}
                            withContext(NonCancellable+LiveColorPreview.owner){gpu?.close();gpu=null}
                            opened=null
                        }
                        if(image.previewEpoch==epoch){
                            image.waiting.clear()
                            if(!releaseExact&&!alreadySent &&
                                fallback.trySend(CpuPreviewRequest(next,fast,viewFit,t0,epoch)).isSuccess)
                                exact250?.accepted(request)
                        }
                    }
                }finally{
                    ev250?.cancel(dispose=true)
                    if(image.rawEv250===ev250)image.rawEv250=null
                    lane117?.close()
                    if(image.lane117===lane117)image.lane117=null
                    pendingPresentation?.cancel();fallback.close();cpu.cancel()
                }
            }
        } catch (e: CancellationException) {throw e}
        catch (_: OutOfMemoryError) {image.error = "内存不足，请更换照片"}
        catch (e: Exception) {image.error = e.message ?: "预览失败，请重新选择照片"}
        finally {
            withContext(NonCancellable+LiveColorPreview.owner){gpu?.close();gpu=null}
            image.waiting.clear();image.liveVisible=false;image.livePrimed=false
            ctx.unregisterComponentCallbacks(callbacks);image.rendering=false
        }
    }
    return image
}

@Composable
private fun MinFaceReference208(image:StudioImage,percent:androidx.compose.runtime.State<Int?>,modifier:Modifier) {
    val value=percent.value ?: return
    val decoded=image.input ?: return
    MinFaceFrame208(decoded.bitmap,decoded.sourceWidth,decoded.sourceHeight,value,modifier)
}

@Composable
internal fun StudioPreview(
    image: StudioImage, modifier: Modifier, recipe: FinishRecipe, sample: Boolean,
    history: RecipeHistory, pick: () -> Unit, change: (RecipeHistory) -> Unit,
    edit: (FinishRecipe, String?) -> Unit,
    editingLayout: Boolean = false, gesture: (Boolean) -> Unit = {},
    editor: Boolean = false, onManual: () -> Unit = {},
    sampleName: String = "", sampleAction: (() -> Unit)? = null,
    samplingImage: Bitmap? = null, sampleBalance: ((Float, Float) -> Unit)? = null,
    galleryInput: GalleryPhotoInput? = null,
    manual202: ManualPortrait202? = null,
    minFacePreview208: androidx.compose.runtime.State<Int?>? = null,
) {
    val c = NLinkTheme.colors
    var original by remember(image) { mutableStateOf(false) }
    val update by rememberUpdatedState(edit)
    val current by rememberUpdatedState(recipe)
    val onGesture by rememberUpdatedState(gesture)
    val manual by rememberUpdatedState(onManual)
    val onSample by rememberUpdatedState(sampleBalance)
    val gallery by rememberUpdatedState(galleryInput)
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var translation by remember(image) { mutableStateOf(Offset.Zero) }
    var dragStamp by rememberSaveable { mutableStateOf(false) }
    val moveMarks = galleryInput == null || editingLayout
    val wm = moveMarks && recipe.marks.watermark?.anchor == Anchor.FREE
    val stamp = moveMarks && recipe.marks.stamp?.anchor == Anchor.FREE
    val movingStamp = stamp && (!wm || dragStamp)
    val movingField = recipe.layout.activeField?.takeIf { editingLayout && recipe.layout.option("mode") == "free" }
    var outerSize by remember(image){mutableStateOf(IntSize.Zero)}
    var detailBaseSize by remember(image){mutableStateOf(IntSize.Zero)}
    val decodedForDetail=image.input
    val sourceWidth=decodedForDetail?.sourceWidth?:0
    val sourceHeight=decodedForDetail?.sourceHeight?:0
    val compareOriginal=galleryInput?.original ?: original
    val detailZoom=galleryInput?.zoom
    val raw162=decodedForDetail?.rawPreview!=null
    val canInspect=decodedForDetail?.let{
        !it.editorOffline && if(raw162) it.sourceUri?.scheme in setOf("content","file") else
            it.sourceUri?.scheme=="content"&&(it.photo.filename.endsWith(".jpg",true)||it.photo.filename.endsWith(".jpeg",true))&&
                it.bitmap.colorSpace?.isSrgb==true&&(android.os.Build.VERSION.SDK_INT<34||!it.bitmap.hasGainmap())
    }==true
    val neutralForDetail=recipe.color==ColorLayer()&&recipe.photoLocal.neutral&&recipe.photoCrop.isIdentity&&
        recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
    val gate202=manual202?.gate
    val needsPortrait202=gate202!=null && recipe.color.portrait?.active==true
    val pending202=needsPortrait202 && gate202!!.pending.collectAsState().value
    val portraitReady202=!needsPortrait202 || (gate202!!.ready.collectAsState().value && gate202.ready(recipe))
    val portraitForDetail=portraitReady202&&canShowPortraitRegion(recipe)
    val mixedBackend=rememberReviewMixedBackend(androidx.compose.ui.platform.LocalContext.current,recipe.color.portrait?.selectedSource)
    val mixedForDetail57=canShowReviewMixedOriginal(decodedForDetail,recipe,mixedBackend)
    // A shape/portrait command disappears from the menu once the recipe no longer
    // qualifies. Release only that explicit mode, preserving the user's pan and scale.
    val stalePortrait57=detailZoom?.detailPortrait==true&&decodedForDetail!=null&&
        !(canShowShapeDetail54(decodedForDetail,recipe)||canInspect&&(portraitForDetail||mixedForDetail57))
    val manualDetail=detailZoom?.originalDetail==true&&!stalePortrait57
    LaunchedEffect(detailZoom,stalePortrait57){
        if(stalePortrait57)detailZoom?.exitStalePortrait57()
    }
    // Pinch to 1:1 selects the full-resolution color view. The explicit "ungraded" command
    // and press-to-compare still select the original. Do not color during a preview handoff.
    val colorForDetail=image.originalIo55!=null&&ColorOriginal55.supported(decodedForDetail,recipe)
    val rawGrade162=if(raw162)remember(image,decodedForDetail?.bitmap,recipe,decodedForDetail?.sourceUri,
        decodedForDetail?.editorSourceSha,decodedForDetail?.editorOffline){rawColor162(decodedForDetail,recipe)} else null
    val allowAuto=editor&&canInspect&&(raw162||compareOriginal||neutralForDetail||portraitForDetail||colorForDetail)&&samplingImage==null&&!editingLayout
    val nativeScale=if(detailBaseSize.width>0&&detailBaseSize.height>0)
        maxOf(sourceWidth.toFloat()/detailBaseSize.width,sourceHeight.toFloat()/detailBaseSize.height,1f) else 1f
    // Change the legal zoom range, not the current user transform, before crossing 1:1.
    LaunchedEffect(detailZoom,allowAuto,manualDetail,nativeScale){
        if(!manualDetail)detailZoom?.configureOriginalRange(nativeScale,allowAuto)
    }
    LaunchedEffect(manualDetail,detailBaseSize,sourceWidth,sourceHeight){
        if(manualDetail)detailZoom?.showActualPixels(sourceWidth,sourceHeight,detailBaseSize.width,detailBaseSize.height)
    }
    val autoDetail=allowAuto&&nativeScale>1.08f&&detailZoom!=null&&detailZoom.scale>=nativeScale*.995f
    val rawView162=rememberRawView162(decodedForDetail,image.originalIo55,manualDetail||autoDetail)
    // Pinch on an unsupported NEF must leave the edited proxy visible. Only explicit
    // comparison/original, neutral, or the existing portrait route can use a neutral tile.
    val gradedRaw162=raw162&&autoDetail&&!manualDetail&&!compareOriginal&&!neutralForDetail&&!portraitForDetail
    val colorWanted=autoDetail&&!manualDetail&&!compareOriginal&&(colorForDetail||gradedRaw162)
    val detailColor=colorWanted&&image.cpuOutputRecipe==recipe&&image.output!=null&&
        image.previewRequest?.canOpenColorDetail(image.settledColorRequest,image.dragging)==true&&
        !image.liveVisible&&!image.livePrimed&&!image.rendering&&image.error.isEmpty()
    val detailActive=(portraitReady202||compareOriginal||(manualDetail&&detailZoom?.detailPortrait!=true))&&
        (manualDetail||autoDetail)&&samplingImage==null&&(!colorWanted||detailColor)&&
        (!raw162||rawView162!=null)&&(!gradedRaw162||rawGrade162!=null)
    var detailStatus by remember(image,detailActive,detailColor,compareOriginal,recipe){mutableStateOf("")}
    val detailPortrait=detailActive&&!compareOriginal&&
        (if(manualDetail)detailZoom?.detailPortrait==true else portraitForDetail)
    val detailMixed=detailPortrait&&mixedForDetail57
    val detailLabel162=when{
        detailActive -> detailStatus
        gradedRaw162 && rawGrade162==null -> "当前 RAW 配方不支持精确原像素查看，保留调色代理"
        else -> ""
    }
    val showOriginal = compareOriginal||detailActive&&!detailPortrait&&!detailColor
    val previewBase=image.display18?:image.input?.bitmap
    val bitmap = samplingImage ?: if (showOriginal) previewBase
        else image.output ?: previewBase?.takeIf { galleryInput != null||image.live||pending202 }
    val uv18=image.fitSampling18
    val canvas18=if(uv18==null || bitmap==null || samplingImage!=null || detailActive ||
        (detailZoom?.scale?:scale)>1.05f || bitmap.width!=previewBase?.width || bitmap.height!=previewBase?.height)
        Modifier else Modifier.drawWithContent{
            if(size.width>=bitmap.width || size.height>=bitmap.height)drawContent()
            else {
                val canvas=drawContext.canvas
                canvas.save()
                try {
                    canvas.clipRect(0f,0f,size.width,size.height)
                    canvas.scale(1f/uv18.first,1f/uv18.second)
                    drawContent()
                }finally{canvas.restore()}
            }
        }
    val drawnClock=remember(image){mutableLongStateOf(0L)}
    val painter40=if(image.pointer40 && bitmap!=null && bitmap===image.output &&
        !showOriginal && samplingImage==null && !detailActive && image.input?.rawPreview==null)
        remember(image,bitmap){PortraitPainter40(bitmap,image,drawnClock)} else null
    val labFrame = image.frameStamp
    val labDraw = if(painter40!=null||labFrame==null||bitmap!==image.output) Modifier else Modifier.drawWithContent {
        drawContent()
        if(drawnClock.longValue!=labFrame.nowNs){
            drawnClock.longValue=labFrame.nowNs
            RapidPreviewLab.probe?.invoke(labFrame.copy(nowNs=System.nanoTime()))
        }
    }
    val blankTap = if (galleryInput == null || galleryInput.marker != null) Modifier else Modifier.pointerInput(image) {
        detectTapGestures(onLongPress = {}, onTap = { gallery?.onTap?.invoke() })
    }
    Box(modifier.background(if (galleryInput == null) c.surfaceSunken else Color.Black)
        .clipToBounds().onSizeChanged{outerSize=it}.then(blankTap), contentAlignment = Alignment.Center) {
        if (image.error.isNotBlank() && !showOriginal) {
            Text(image.error, Modifier.padding(NLinkSpacing.pageMargin), color = MaterialTheme.colorScheme.error)
        } else if (bitmap != null) {
            val cropSize = image.liveCrop?.takeIf{image.liveVisible&&!showOriginal&&samplingImage==null}?.let{crop->
                image.input?.bitmap?.let{crop.size(it.width,it.height)}
            }
            val ratio = if(cropSize==null)bitmap.width.toFloat()/bitmap.height else cropSize.first.toFloat()/cropSize.second
            val drag = if (samplingImage != null || movingField == null && !wm && !stamp) Modifier else Modifier.pointerInput(movingStamp, movingField) {
                detectDragGestures(onDragStart = { onGesture(true) },
                    onDragEnd = { onGesture(false) }, onDragCancel = { onGesture(false) }) { change, _ ->
                    change.consume()
                    val x = (change.position.x / size.width).coerceIn(0f, 1f)
                    val y = (change.position.y / size.height).coerceIn(0f, 1f)
                    if (movingField != null) {
                        update(current.copy(layout = current.layout.move(movingField, x, y)), "plate.$movingField")
                        return@detectDragGestures
                    }
                    val m = current.marks
                    update(current.copy(marks = if (movingStamp)
                        m.copy(stamp = m.stamp?.copy(freeX = x, freeY = y))
                    else m.copy(watermark = m.watermark?.copy(freeX = x, freeY = y))), "position")
                }
            }
            val galleryZoom = galleryInput?.zoom
            val zoomAllowed = samplingImage == null && galleryInput?.marker == null && editor &&
                movingField == null && !wm && !stamp
            val albumGestures = if (!zoomAllowed || galleryZoom == null) Modifier else Modifier
                .pointerInput(image, galleryZoom) {
                    // One gesture arena for panning/pinching and switching a photo at fit.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var total = Offset.Zero
                        var transformed = false
                        var multi = false
                        do {
                            val ev = awaitPointerEvent()
                            if (ev.changes.any { it.isConsumed && it.position != it.previousPosition }) break
                            val pan = ev.calculatePan()
                            val factor = ev.calculateZoom()
                            val fingers = ev.changes.count { it.pressed }
                            multi = multi || fingers > 1
                            total += pan
                            if (!transformed && (total.getDistance() > viewConfiguration.touchSlop ||
                                    multi && abs(factor - 1f) > .015f)) transformed = true
                            if (transformed && (multi || galleryZoom.scale > 1f)) {
                                val anchor = ev.calculateCentroid(useCurrent = false)
                                if (anchor.x.isFinite() && anchor.y.isFinite()) {
                                    manual()
                                    galleryZoom.transform(factor, pan, anchor, size.width.toFloat(), size.height.toFloat())
                                }
                            }
                            if (transformed) ev.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                        } while (ev.changes.any { it.pressed })
                        if (!multi && galleryZoom.scale == 1f && transformed && abs(total.x) > size.width * .17f &&
                            abs(total.x) > abs(total.y) * 1.5f) {
                            gallery?.onSwipe?.invoke(if (total.x < 0f) 1 else -1)
                        }
                    }
                }.pointerInput(image, galleryZoom) {
                    detectTapGestures(
                        onTap = { gallery?.onTap?.invoke() },
                        onDoubleTap = { at ->
                            manual()
                            galleryZoom.doubleTap(at, size.width.toFloat(), size.height.toFloat())
                        },
                        // Recognize the hold in the same recognizer as tap/double tap.
                        // A held original must not dispatch the immersive single tap on release.
                        onLongPress = { gallery?.onCompare?.invoke(true) },
                        onPress = {
                            try { tryAwaitRelease() } finally {
                                gallery?.onCompare?.invoke(false)
                            }
                        },
                    )
                }.graphicsLayer {
                    scaleX = galleryZoom.scale
                    scaleY = galleryZoom.scale
                    val shift = galleryZoom.translation(size.width, size.height)
                    translationX = shift.x
                    translationY = shift.y
                }
            val zoom = if (!zoomAllowed || galleryZoom != null) Modifier else Modifier
                .pointerInput(image) {
                    detectTransformGestures { _, pan, factor, _ ->
                        if (factor != 1f || scale > 1f && pan != Offset.Zero) {
                            manual()
                            scale = (scale * factor).coerceIn(1f, 6f)
                            translation = if (scale == 1f) Offset.Zero else (translation + pan).let {
                                val dx = size.width * (scale - 1) / 2
                                val dy = size.height * (scale - 1) / 2
                                Offset(it.x.coerceIn(-dx, dx), it.y.coerceIn(-dy, dy))
                            }
                        }
                    }
                }.graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = translation.x
                    translationY = translation.y
                }
            val sampleTap = if (samplingImage == null) Modifier else Modifier.pointerInput(samplingImage) {
                detectTapGestures { touch ->
                    if (size.width > 0 && size.height > 0) onSample?.invoke(
                        (touch.x / size.width).coerceIn(0f, 1f), (touch.y / size.height).coerceIn(0f, 1f))
                }
            }
            val marker = galleryInput?.marker
            if (marker != null && samplingImage != null) {
                fun sample(point: Offset, width: Int, height: Int) {
                    if (width > 0 && height > 0) onSample?.invoke(
                        (point.x / width).coerceIn(0f, 1f), (point.y / height).coerceIn(0f, 1f))
                }
                BoxWithConstraints(Modifier.aspectRatio(ratio).then(sampleTap).pointerInput(samplingImage) {
                    detectDragGestures { event, _ ->
                        event.consume()
                        sample(event.position, size.width, size.height)
                    }
                }) {
                    Image(bitmap.asImageBitmap(), "白平衡取样", Modifier.fillMaxSize())
                    val target = 58.dp
                    Box(Modifier.offset(
                        x = (maxWidth * marker.x - target / 2).coerceIn(0.dp, (maxWidth - target).coerceAtLeast(0.dp)),
                        y = (maxHeight * marker.y - target / 2).coerceIn(0.dp, (maxHeight - target).coerceAtLeast(0.dp)),
                    ).size(target).border(2.dp, Color.White, CircleShape).padding(4.dp)
                        .border(1.dp, Color.Black.copy(alpha = .75f), CircleShape))
                }
            } else {
                val gestures=Modifier.aspectRatio(ratio).then(drag).then(zoom).then(albumGestures).then(sampleTap).onSizeChanged{detailBaseSize=it}
                if(detailActive){
                    Box(gestures){
                        Image(bitmap.asImageBitmap(),if(detailPortrait)"人像代理" else if(detailColor)"调色代理" else "原图代理",Modifier.fillMaxSize())
                        OriginalPixelsOverlay(true,image.input,outerSize,detailBaseSize,galleryZoom,
                            recipe.takeIf{detailPortrait&&!detailMixed},Modifier.matchParentSize(),
                            mixedRecipe=recipe.takeIf{detailMixed},mixedBackendChoice=mixedBackend,
                            colorRecipe55=recipe.takeIf{detailColor&&!raw162},io55=image.originalIo55,
                            rawView162=rawView162,rawGrade162=rawGrade162?.takeIf{detailColor}){detailStatus=it}
                    }
                }else if(image.live&&image.input!=null){
                    val visible=image.liveVisible&&!showOriginal&&samplingImage==null
                    Box(gestures){
                        if(painter40!=null)Image(painter40,"配方预览",Modifier.fillMaxSize().then(canvas18).then(labDraw))
                        else Image(bitmap.asImageBitmap(), if(showOriginal)"原片" else "配方预览",
                            Modifier.fillMaxSize().then(canvas18).then(labDraw))
                        val surfaceAlpha=if(visible)1f else if(showOriginal||samplingImage!=null||(!image.livePrimed&&image.lastLatch>0L))0f else .004f
                        key(image){LiveColorView(image,Modifier.matchParentSize().graphicsLayer{alpha=surfaceAlpha})}
                    }
                }else if(painter40!=null)Image(painter40,"配方预览",gestures.then(canvas18).then(labDraw))
                else Image(bitmap.asImageBitmap(), if (samplingImage != null) "白平衡取样" else if (showOriginal) "原片" else "配方预览",
                    gestures.then(canvas18).then(labDraw))
            }
        }
        if(detailLabel162.isNotBlank())Text(detailLabel162,
            Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color.Black.copy(alpha=.75f)).padding(6.dp),
            color=Color.White)
        if (bitmap == null && image.rendering) CircularProgressIndicator(Modifier.size(NLinkSpacing.space24))
        if (movingField != null) Text("拖动 · ${movingField.title}",
            Modifier.align(Alignment.TopEnd).padding(NLinkSpacing.inlineGap)
                .background(c.cardInverse, MaterialTheme.shapes.small).padding(NLinkSpacing.inlineGap),
            color = c.onInverse, style = MaterialTheme.typography.labelMedium)
        else if (wm || stamp) Text(if (movingStamp) "拖动印章" else "拖动水印",
            Modifier.align(Alignment.TopEnd).padding(NLinkSpacing.inlineGap)
                .background(c.cardInverse, MaterialTheme.shapes.small)
                .clickable(enabled = wm && stamp) { dragStamp = !dragStamp }
                .padding(NLinkSpacing.inlineGap), color = c.onInverse, style = MaterialTheme.typography.labelMedium)
        if(needsPortrait202 && !portraitReady202 && !compareOriginal && samplingImage==null && image.input!=null){
            Surface(Modifier.align(Alignment.BottomCenter).padding(8.dp),
                shape=MaterialTheme.shapes.medium,color=c.cardInverse,contentColor=c.onInverse){
                Row(Modifier.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
                    if(pending202){
                        Text(if(image.output!=null)"预览待更新" else "人像待更新",style=MaterialTheme.typography.labelMedium)
                        TextButton(onClick={manual202?.retry(recipe)},enabled=image.previewRequest?.dragging==false){
                            Text("重新计算人像",color=c.onInverse)
                        }
                    }else if(image.rendering){
                        CircularProgressIndicator(Modifier.size(16.dp),color=c.onInverse,strokeWidth=2.dp)
                        Text("正在计算人像",Modifier.padding(8.dp),style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        } else image.input?.warning?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.align(Alignment.BottomCenter).background(c.cardInverse).padding(NLinkSpacing.tightGap),
                color = c.onInverse, style = MaterialTheme.typography.labelSmall)
        }
        if (minFacePreview208!=null) {
            val area208=Modifier.matchParentSize()
            MinFaceReference208(image,minFacePreview208,area208)
        }
    }
    if (galleryInput != null) return // Comparison lives on the gallery photo itself, not a permanent footer.
    Row(Modifier.fillMaxWidth().padding(horizontal = NLinkSpacing.blockGap),
        verticalAlignment = Alignment.CenterVertically) {
        if (!editor) Row(Modifier.weight(1f).clickable(onClick = pick).height(NLinkSpacing.space48),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NLinkSpacing.tightGap)) {
            Icon(painterResource(R.drawable.ic_nav_album), null, Modifier.size(NLinkSpacing.space20))
            Text(if (sampleAction == null) { if (sample) "AI 样片" else "换照片" }
                else if (sample) "选择照片" else sampleName.ifBlank { "选择照片" },
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(NLinkSpacing.space16))
        }
        if (!editor) IconButton({ change(history.undo()) }, enabled = history.canUndo) {
            Icon(painterResource(R.drawable.ic_studio_undo), "撤销", Modifier.size(NLinkSpacing.space20))
        }
        if (!editor) IconButton({ change(history.redo()) }, enabled = history.canRedo) {
            Icon(painterResource(R.drawable.ic_studio_redo), "重做", Modifier.size(NLinkSpacing.space20))
        }
        Row(Modifier.weight(1f).height(NLinkSpacing.space48).pointerInput(image) {
            detectTapGestures(onPress = {
                original = true
                try { tryAwaitRelease() } finally { original = false }
            })
        }, horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_studio_compare), null, Modifier.size(NLinkSpacing.space20))
            Spacer(Modifier.width(NLinkSpacing.tightGap))
            Text(if (original) "查看原片" else "按住对比", style = MaterialTheme.typography.labelLarge)
        }
    }
}
