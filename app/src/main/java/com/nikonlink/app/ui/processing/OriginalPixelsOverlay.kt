package com.nikonlink.app.ui.processing

import android.content.ContentResolver
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Null outside isolated UI evidence; reports actual on-screen ROI, not a requested crop. */
internal object OriginalPixelsLab {
    @Volatile var shown:((android.net.Uri,EditorRegionGeometry.Box,Boolean)->Unit)?=null
    // Null in ordinary use until a same-backend agreement is qualified.
    @Volatile internal var reviewMixedGpu:Boolean?=null
}

/** The underlying original or edited proxy stays visible until a matching tile arrives. */
@Composable internal fun OriginalPixelsOverlay(
    active:Boolean,input:FinishIo.Decoded?,outer:IntSize,base:IntSize,zoom:GalleryZoom?,
    portraitRecipe:FinishRecipe?,modifier:Modifier,mixedRecipe:FinishRecipe?=null,mixedBackendChoice:Boolean?=null,
    colorRecipe55:FinishRecipe?=null,io55:FinishIo?=null,
    rawView162:RawView162?=null,rawGrade162:FinishRecipe?=null,
    onStatus:(String)->Unit,
){
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    // Bitmap identity is a cheap Compose key; never use Decoded's structural RAW FloatArray hash.
    val anchor=input?.bitmap
    val currentStatus57 by rememberUpdatedState(onStatus)
    val box by rememberUpdatedState(outer)
    val display by rememberUpdatedState(base)
    val mixedBackend=if(mixedRecipe==null)null else mixedBackendChoice
    val request55=remember(anchor,colorRecipe55,input?.editorSourceSha,input?.sourceUri,
        input?.sourceWidth,input?.sourceHeight,input?.originalOrientation){
        if(colorRecipe55==null||input==null||!ColorOriginal55.supported(input,colorRecipe55))null else
            ColorOriginal55.Request(input.sourceUri.toString(),requireNotNull(input.editorSourceSha),
                input.sourceWidth,input.sourceHeight,input.originalOrientation,colorRecipe55)
    }
    val latest55 by rememberUpdatedState(request55)
    val modelEpoch by PortraitHost.modelGeneration.collectAsState()
    val staged54=portraitRecipe?.let{canShowShapeDetail54(input,it)}==true
    val mixedEpoch=if(mixedBackend==null && !staged54)0L else modelEpoch
    val owner57=remember(anchor,active,zoom,portraitRecipe,mixedRecipe,mixedBackend,mixedEpoch,request55,rawView162,rawGrade162,
        input?.sourceUri,input?.editorSourceSha,input?.originalOrientation,input?.sourceWidth,input?.sourceHeight,
        input?.editorOffline){OriginalSession57()}
    val currentOwner57 by rememberUpdatedState(owner57)
    var shown by remember(owner57){mutableStateOf<EditorJpegOriginal.Tile?>(null)}
    LaunchedEffect(owner57){
        suspend fun status(message:String){
            // An IO failure can outrun cancellation when an old provider call finally returns.
            owner57.publish(currentOwner57){currentStatus57(message)}
        }
        val d=input?:return@LaunchedEffect
        val owner=d.sourceUri?:return@LaunchedEffect
        if(!active||zoom==null)return@LaunchedEffect
        if(d.editorOffline){
            status("离线代理 · 原像素不可读")
            return@LaunchedEffect
        }
        if(owner.scheme!="content" && !(owner.scheme=="file" && d.rawPreview!=null && rawView162!=null)){
            status("当前来源不支持原像素查看")
            return@LaunchedEffect
        }
        var rawPane162:RawView162.Pane?=null
        var reader:DetailReader?=null
        val holder=java.util.concurrent.atomic.AtomicReference<DetailReader?>()
        try{
            if(d.rawPreview!=null && !staged54){
                // Wait before opening the first full-size P6. These source dimensions
                // are a preflight only: attach still verifies the real raster and
                // the read loop below always re-evaluates the latest viewport.
                val w=d.sourceWidth;val h=d.sourceHeight
                require(w in 1..65535 && h in 1..65535)
                snapshotFlow {
                    val view=display;val area=box
                    if(view.width<=0||view.height<=0||area.width<=0||area.height<=0)null
                    else {
                        val shift=zoom.translation(1f,1f)
                        val region=originalViewport(w,h,view,area,zoom.scale,shift.x,shift.y)
                        rawViewport162(w,h,region)!=null
                    }
                }.first { fits ->
                    if(fits==false)status("放大以读取原图细节")
                    fits==true
                }
                currentCoroutineContext().ensureActive()
                if(owner57!==currentOwner57)return@LaunchedEffect
            }
            status(if(staged54)"正在按原图尺寸渲染，仅供查看…" else "正在读取原像素…")
            if(staged54)delay(300)
            reader=withContext(Dispatchers.IO) {
                val task=currentCoroutineContext()
                val check:()->Unit={task.ensureActive();if(Thread.currentThread().isInterrupted)throw InterruptedException()}
                if(d.rawPreview==null)d.editorSourceSha?.let{EditorProxyStore(context).requireCurrent(owner,it,check)}
                if(staged54){
                    require(colorRecipe55==null&&mixedRecipe==null)
                    val result=JpegDetail(FinishIo(context).openShapeDetail54(d,requireNotNull(portraitRecipe),check))
                    holder.set(result)
                    return@withContext result
                }
                val raw=d.rawPreview
                val baseReader=if(raw!=null){
                    val pane=checkNotNull(rawView162).attach(d,rawGrade162?:FinishRecipe(),rawGrade162==null,check)
                    rawPane162=pane
                    RawDetail(pane)
                }
                    else if((d.photo.filename.endsWith(".jpg",true)||d.photo.filename.endsWith(".jpeg",true))&&
                        (android.os.Build.VERSION.SDK_INT<34||!d.bitmap.hasGainmap()))
                        JpegDetail(EditorJpegOriginal.open(context.contentResolver,owner,d.originalOrientation))
                    else throw IllegalStateException("此原图类型暂无安全分区读取")
                val styled=portraitRecipe?:mixedRecipe
                val result=if(colorRecipe55!=null){
                    try {
                        require(styled==null&&baseReader is JpegDetail&&ColorOriginal55.supported(d,colorRecipe55))
                        val request=requireNotNull(request55)
                        request.requireSource(owner.toString(),d.editorSourceSha,baseReader.width,baseReader.height,d.originalOrientation)
                        val grade=request.resolve({latest55}) {
                            requireNotNull(io55).liveLut(d,colorRecipe55,check)
                        }
                        // Reject a source replaced during initial region open or whole-photo analysis.
                        EditorProxyStore(context).requireCurrent(owner,requireNotNull(d.editorSourceSha),check)
                        ColorDetail55(baseReader,grade)
                    }catch(t:Throwable){baseReader.close();throw t}
                }else if(styled==null)baseReader else {
                    try{
                        val allowed=if(mixedRecipe==null)canShowPortraitRegion(styled)
                        else mixedBackend!=null&&baseReader is JpegDetail&&canShowReviewMixedOriginal(d,styled,mixedBackend)
                        require(allowed&&d.bitmap.colorSpace?.isSrgb==true)
                        val layer=checkNotNull(styled.color.portrait)
                        val session=PortraitHost.prepare(context,owner,baseReader.width,baseReader.height,
                            d.originalOrientation,layer,
                            {checkNotNull(d.bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888,false))},
                            {},check)
                        PortraitDetail(baseReader,session,layer)
                    }catch(t:Throwable){baseReader.close();throw t}
                }
                holder.set(result)
                result
            }
            val opened=checkNotNull(reader)
            val checkedSha57=d.editorSourceSha?.takeIf{request55!=null||staged54}
            val verifier57=checkedSha57?.let{EditorProxyStore(context)}
            snapshotFlow {
                val view=display;val area=box
                val scale=zoom.scale
                val shift=zoom.translation(1f,1f)
                if(view.width<=0||view.height<=0||area.width<=0||area.height<=0)null
                else originalViewport(opened.width,opened.height,view,area,scale,shift.x,shift.y)
            }.collectLatest { region ->
                if(region==null)return@collectLatest
                val current=shown
                if(current!=null&&covers(current.plan.uprightCore,region)){
                    // Recheck a reused region after the gesture settles, not on every touch.
                    if(rawPane162!=null){
                        delay(150)
                        withContext(Dispatchers.IO){
                            val task=currentCoroutineContext()
                            rawPane162?.verify{task.ensureActive()}
                        }
                    }else if(checkedSha57!=null){
                        delay(150)
                        withContext(Dispatchers.IO){
                            val task=currentCoroutineContext()
                            requireNotNull(verifier57).requireCurrent(owner,checkedSha57){task.ensureActive()}
                        }
                    }
                    return@collectLatest
                }
                if(rawPane162!=null)shown=null
                val wanted=if(rawPane162!=null) rawViewport162(opened.width,opened.height,region)
                    else rounded(opened.width,opened.height,region)
                // Never allocate a massive tile just to simulate a resolved 100% view.
                if(wanted==null || wanted.width.toLong()*wanted.height>(if(mixedRecipe!=null)2_200_000L else 3_900_000L)){
                    shown=null;status("放大以读取原图细节")
                    return@collectLatest
                }
                val pending=java.util.concurrent.atomic.AtomicReference<EditorJpegOriginal.Tile?>()
                try{
                    val tile=withContext(Dispatchers.IO){
                        val task=currentCoroutineContext()
                        val check:()->Unit={
                            task.ensureActive()
                            if(Thread.currentThread().isInterrupted)throw InterruptedException()
                            if((staged54||mixedBackend!=null)&&PortraitHost.modelGeneration.value!=mixedEpoch)
                                throw CancellationException("model generation changed")
                        }
                        val next=if(mixedRecipe!=null){
                            requireNotNull(mixedBackend)
                            (opened as PortraitDetail).readMixed(wanted,d.originalOrientation,mixedRecipe,mixedBackend,check)
                        }else opened.read(wanted,check)
                        pending.set(next)
                        // MediaStore uses its verified revision cache. Other providers must
                        // establish the digest before this changed region becomes visible.
                        if(checkedSha57!=null)requireNotNull(verifier57).requireCurrent(owner,checkedSha57,check)
                        next
                    }
                    currentCoroutineContext().ensureActive()
                    if((staged54||mixedBackend!=null)&&PortraitHost.modelGeneration.value!=mixedEpoch)return@collectLatest
                    if(rawPane162?.current()==false)return@collectLatest
                    request55?.requireCurrent(latest55)
                    owner57.publish(currentOwner57){
                        shown=tile
                        pending.set(null)
                    }
                    status(if(staged54)"原像素 · 按出片配方渲染的 JPEG"
                    else if(rawGrade162!=null)"原像素 · RAW 已调色"
                    else if(opened is ColorDetail55)"原像素 · 已调色"
                    else if(mixedBackend!=null)"原像素 · 选中人像与局部（同后端对照）"
                    else if(opened is PortraitDetail){
                        if(opened.hasSelection)"原像素 · 人像配方" else "原像素 · 未检出可靠人脸"
                    }else "原像素 · 未套用配方")
                }finally{pending.getAndSet(null)?.close()}
            }
        }catch(c:CancellationException){throw c}
        catch(e:Exception){shown=null;status(if(mixedRecipe!=null)"原像素同后端不可用，保留编辑代理"
            else if(rawView162!=null)when {
                e is EditorRawStage.SourceChanged -> e.message ?: "原片已变化，请重新打开"
                rawGrade162!=null -> "RAW 原像素调色暂不可用，保留调色代理"
                else -> "RAW 原像素暂不可用，保留预览代理"
            } else e.message?:"原像素暂不可读")}
        catch(e:OutOfMemoryError){
            if(colorRecipe55==null&&rawView162==null)throw e
            shown=null;status("原像素内存不足，保留预览代理")
        }
        catch(e:UnsatisfiedLinkError){shown=null;status("本机缺少原像素后端，保留编辑代理")}
        finally{
            val owned=holder.getAndSet(null)?:reader
            if(owned!=null)withContext(NonCancellable+Dispatchers.IO){owned.close()}
        }
    }
    if(active&&anchor!=null){
        val tile=shown
        val source=input
        val firstDraw=remember(tile){java.util.concurrent.atomic.AtomicBoolean()}
        if(tile!=null&&source!=null)Canvas(modifier){
            val patch=tile.plan.uprightCore
            val from=tile.plan.coreInUprightTile
            // Native returned dimensions are authoritative. In case of RAW physical/sensor
            // border differences, use reader dimensions (recorded on the tile when requested).
            val width=tile.fullWidth?:source.sourceWidth
            val height=tile.fullHeight?:source.sourceHeight
            val left=(patch.l*size.width/width).roundToInt()
            val top=(patch.t*size.height/height).roundToInt()
            val right=(patch.r*size.width/width).roundToInt()
            val bottom=(patch.b*size.height/height).roundToInt()
            if(right>left&&bottom>top){
                drawImage(tile.bitmap.asImageBitmap(),srcOffset=IntOffset(from.l,from.t),
                    srcSize=IntSize(from.width,from.height),dstOffset=IntOffset(left,top),
                    dstSize=IntSize(right-left,bottom-top))
                if(com.nikonlink.app.BuildConfig.DEBUG&&context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&
                    firstDraw.compareAndSet(false,true)){
                    val styled=portraitRecipe!=null||mixedRecipe!=null
                    val colored=colorRecipe55!=null||rawGrade162!=null
                    source.sourceUri?.let{OriginalPixelsLab.shown?.invoke(it,patch,styled||colored)}
                    android.util.Log.i("NLinkEditorOriginal","draw "+width+"x"+height+
                        " roi="+patch.l+","+patch.t+","+patch.r+","+patch.b+" portrait="+styled+
                            " mixed="+(mixedRecipe!=null)+" color="+colored+" backend="+(mixedBackend?.let{if(it)"GPU" else "CPU"}?:"n/a"))
                }
            }
        }
    }
}

private interface DetailReader: AutoCloseable {
    val width:Int;val height:Int
    fun read(box:EditorRegionGeometry.Box,check:()->Unit):EditorJpegOriginal.Tile
}
private class JpegDetail(private val source:EditorJpegOriginal):DetailReader{
    override val width get()=source.width
    override val height get()=source.height
    override fun read(box:EditorRegionGeometry.Box,check:()->Unit)=source.read(box,8,check)
    fun readWithHalo(box:EditorRegionGeometry.Box,halo:Int,check:()->Unit)=source.read(box,halo,check)
    override fun close()=source.close()
}
private class ColorDetail55(private val original:JpegDetail,private val grade:ColorOriginal55):DetailReader{
    override val width get()=original.width
    override val height get()=original.height
    override fun read(box:EditorRegionGeometry.Box,check:()->Unit):EditorJpegOriginal.Tile =
        original.read(box,check).use{grade.render(it,check)}
    override fun close()=original.close()
}

internal fun canShowReviewMixedOriginal(d:FinishIo.Decoded?,r:FinishRecipe,backend:Boolean?):Boolean {
    if(!com.nikonlink.app.BuildConfig.DEBUG||backend==null||d==null||!MixedOriginalRegion.supports(r))return false
    return d.originalOrientation==1&&!d.editorOffline&&d.rawPreview==null&&d.sourceUri?.scheme=="content"&&
        d.bitmap.colorSpace?.isSrgb==true&&
        (d.photo.filename.endsWith(".jpg",true)||d.photo.filename.endsWith(".jpeg",true))&&
        (android.os.Build.VERSION.SDK_INT<34||!d.bitmap.hasGainmap())
}
internal fun canShowShapeDetail54(d:FinishIo.Decoded?,r:FinishRecipe):Boolean {
    if(d==null || d.editorOffline || d.sourceUri?.scheme!="content" || d.rawPreview!=null ||
        d.rawDeveloped || d.editorRawInfo!=null || d.bitmap.colorSpace?.isSrgb!=true ||
        d.photo.filename.substringAfterLast('.', "").lowercase() !in setOf("jpg","jpeg") ||
        (android.os.Build.VERSION.SDK_INT>=34 && d.bitmap.hasGainmap()) ||
        r.export.sizeMode!=SizeMode.SOURCE || r.color.reshape==null)return false
    return try { ShapeRender48.validate(r);true } catch(_:IllegalArgumentException){false}
}
internal fun canShowPortraitRegion(recipe:FinishRecipe):Boolean {
    val p=recipe.color.portrait?.takeIf{it.active&&!it.nativeTexture}?:return false
    return recipe.color.copy(portrait=null)==ColorLayer()&&recipe.photoLocal.neutral&&recipe.photoCrop.isIdentity&&
        recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&!recipe.export.ultraHdr&&p.strength>0f
}

private class PortraitDetail(private val original:DetailReader,private val session:PortraitHost.Session,
                             private val layer:PortraitLayer):DetailReader{
    override val width get()=original.width
    override val height get()=original.height
    val hasSelection get()=session.faces.isNotEmpty()
    override fun read(box:EditorRegionGeometry.Box,check:()->Unit):EditorJpegOriginal.Tile{
        val neutral=original.read(box,check)
        try{
            val p=neutral.plan.uprightHalo
            val changed=session.render(neutral.bitmap,com.nikonlink.portrait.api.RectPx(p.l,p.t,p.width,p.height),layer,check)
            return if(changed===neutral.bitmap)neutral else {
                val tile=neutral.copy(bitmap=changed)
                neutral.close();tile
            }
        }catch(t:Throwable){neutral.close();throw t}
    }
    fun readMixed(box:EditorRegionGeometry.Box,orientation:Int,recipe:FinishRecipe,useGpu:Boolean,check:()->Unit)=
        MixedOriginalRegion.read(box,orientation,recipe,session,(original as JpegDetail)::readWithHalo,useGpu,checkpoint=check)
    override fun close(){try{session.close()}finally{original.close()}}
}

private class RawDetail(private val source:RawView162.Pane):DetailReader{
    override val width get()=source.width
    override val height get()=source.height
    override fun read(box:EditorRegionGeometry.Box,check:()->Unit)=source.read(box,check)
    override fun close()=source.close()
}
// Only for upright NEF windows. Alignment is a pan cache, not permission to
// exceed the core or halo limits. If padding alone does not fit, use the exact view.
internal fun rawViewport162(w:Int,h:Int,view:EditorRegionGeometry.Box):EditorRegionGeometry.Box? {
    if(w !in 1..65535 || h !in 1..65535 || view.r>w || view.b>h)return null
    fun fits(b:EditorRegionGeometry.Box):Boolean {
        if(b.width.toLong()*b.height>3_900_000L)return false
        val left=maxOf(0,b.l-8);val top=maxOf(0,b.t-8)
        val right=minOf(w,b.r+8);val bottom=minOf(h,b.b+8)
        return (right-left).toLong()*(bottom-top)<=4L*1024*1024
    }
    val padded=rounded(w,h,view)
    return if(fits(padded))padded else view.takeIf(::fits)
}

internal fun originalViewport(w:Int,h:Int,display:IntSize,outer:IntSize,scale:Float,tx:Float,ty:Float):EditorRegionGeometry.Box{
    fun start(src:Int,view:Int,clip:Int,shift:Float)=floor((.5f-(.5f*clip/view+shift)/scale)*src).toInt().coerceIn(0,src-1)
    fun end(src:Int,view:Int,clip:Int,shift:Float,l:Int)=ceil((.5f+(.5f*clip/view-shift)/scale)*src).toInt().coerceIn(l+1,src)
    val l=start(w,display.width,outer.width,tx);val t=start(h,display.height,outer.height,ty)
    return EditorRegionGeometry.Box(l,t,end(w,display.width,outer.width,tx,l),end(h,display.height,outer.height,ty,t))
}
private fun covers(outer:EditorRegionGeometry.Box,inner:EditorRegionGeometry.Box)=
    outer.l<=inner.l&&outer.r>=inner.r&&outer.t<=inner.t&&outer.b>=inner.b
private fun rounded(w:Int,h:Int,b:EditorRegionGeometry.Box):EditorRegionGeometry.Box{
    fun floorStep(x:Int)=(x/128)*128
    fun ceilStep(x:Int)=((x+127)/128)*128
    return EditorRegionGeometry.Box(floorStep(b.l),floorStep(b.t),ceilStep(b.r).coerceAtMost(w),ceilStep(b.b).coerceAtMost(h))
}
