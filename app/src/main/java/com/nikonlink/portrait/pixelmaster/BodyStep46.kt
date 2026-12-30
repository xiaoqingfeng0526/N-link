package com.nikonlink.portrait.pixelmaster

import android.graphics.Bitmap
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import org.nlink.portrait.Body46
import org.nlink.portrait.Faces
import java.io.File
import kotlin.math.roundToInt

/** Separate support from face geometry. A strip below every face can still contain skin. */
internal class BodyStep46(
    override val algorithm:Algorithm, faces:List<Face>, field:Body46.Prepared,
    targets:List<Selection>? = null, internal val minFacePercent208:Int=0
):PreparedPortrait {
    // An exported sparse field may outlive the analysis worker. Freeze mutable caller lists.
    override val faces = faces.toList()
    private val main = this.faces.maxByOrNull { it.bounds.width.toLong() * it.bounds.height }
    private val frozenTargets=targets?.map { it.copy(faceIds=it.faceIds.toList()) }
    fun requireTargets(current:List<Selection>) {
        require(frozenTargets==null || frozenTargets==current) { "身体匀肤的关联选脸已变化，请重新分析" }
    }
    override val frame=field.frame
    private var retained:Body46.Prepared?=field
    internal fun confirmedSmall210()=retained?.state==Body46.State.FACE_TOO_SMALL208
    fun intersects(rect:RectPx)=checkNotNull(retained).intersects(rect)
    fun supportInBand121(rect:RectPx):RectPx? = checkNotNull(retained).supportInBand121(rect)
    val bytes get()=requireNotNull(retained).payloadBytes().toLong()
    val warning=when(field.state){
        Body46.State.READY -> null
        Body46.State.MULTIPLE_FACES -> "多人肤区无法分开确认，身体匀肤已跳过。"
        Body46.State.FACE_TOO_SMALL208 -> "目标人脸小于最小美颜尺寸，身体匀肤已跳过。"
        Body46.State.TOO_SMALL -> "图像短边不足 64 像素，身体匀肤已跳过。"
        Body46.State.NO_FACE -> "未检测到可靠人脸，身体匀肤已跳过。"
        else -> "身体肤区不确定，身体匀肤已跳过。"
    }
    init {require(algorithm.id==Body46.EFFECT)}
    override fun render(request:RenderRequest):Status {
        val prepared=checkNotNull(retained)
        require(request.frame==frame && request.selection.strategy==Target.MAIN_FACE)
        val src=request.input.pixels
        val dst=request.output
        require(request.input.sourceRect==request.outputSourceRect && src.width==dst.width && src.height==dst.height)
        if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
        if(warning!=null || request.strength==0f)return Status(Outcome.BYPASS)
        for(y in 0 until src.height) {
            if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
            val i=src.offset+y*src.rowStride
            src.data.copyInto(dst.data,dst.offset+y*dst.rowStride,i,i+3*src.width)
        }
        return try {
            prepared.apply(frame,MappedRgb8(dst,request.outputSourceRect),(request.strength*100).roundToInt(),
                Faces.Stop{request.cancel.isCanceled()})
            // A coarse arm or neck mask can enter another face's detector crop.
            // Restore the preceding pass there, including independent face edits.
            for (face in faces) {
                if (face === main) continue
                val box = face.bounds.vetoInBand(request.outputSourceRect, src.width, src.height) ?: continue
                for (y in box.top until box.bottom.toInt()) {
                    if (request.cancel.isCanceled()) return Status(Outcome.CANCELED)
                    val from = src.offset + y * src.rowStride + 3 * box.left
                    val to = dst.offset + y * dst.rowStride + 3 * box.left
                    src.data.copyInto(dst.data, to, from, from + 3 * box.width)
                }
            }
            Status(if(request.cancel.isCanceled()) Outcome.CANCELED else Outcome.READY)
        }catch(_:InterruptedException){Status(Outcome.CANCELED)}
    }
    // Body46.Prepared is an immutable read-only payload. Each owner gets its
    // own wrapper and close rights, and all mutable selection lists are frozen.
    internal fun snapshot199()=BodyStep46(algorithm,faces,checkNotNull(retained),frozenTargets,minFacePercent208)
    override fun close(){retained=null}

    companion object {
        internal fun includesMain(main: Face?, targets: List<Selection>) =
            targets.all { it.strategy != Target.SELECTED_THIS_IMAGE || (main != null && main.id in it.faceIds) }

        fun prepare(root:File,frame:FrameKey,algorithm:Algorithm,neutral:Bitmap,catalog:List<Face>,stop:Faces.Stop,
                    targets:List<Selection> = listOf(Selection(Target.MAIN_FACE)), nativeHead:Boolean=false, call108:Body46.Call108?=null,minFacePercent208:Int=0):BodyStep46 {
            Faces.check(stop)
            val main=catalog.maxByOrNull { it.bounds.width.toLong()*it.bounds.height }
            // Pointing a face effect at another person must never silently retouch the main body.
            val field=if(includesMain(main,targets)) Body46.prepare208(root,frame,neutral,stop,main?.bounds,call108,minFacePercent208)
                else Body46.Prepared.rejected(frame,Body46.State.UNSAFE_MASK)
            // OriginalPortrait renders its first smoothing step itself. Its immutable tail
            // is the only portion seen by PortraitPass24, after the whole selection was checked.
            return BodyStep46(algorithm,catalog,field,if(nativeHead) targets.drop(1) else targets,minFacePercent208)
        }
    }
}
