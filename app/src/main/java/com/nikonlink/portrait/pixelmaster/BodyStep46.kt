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
    targets:List<Selection>? = null, internal val minFacePercent208:Int=0,
    private val requestedCount257:Int=0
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
        Body46.State.READY -> if(field.people257()<requestedCount257)
            "已匀肤 ${field.people257()} 人，其余目标过小或身体归属不清，保持原样。" else null
        Body46.State.MULTIPLE_FACES -> "多人肤区无法分开确认，身体匀肤已跳过。"
        Body46.State.FACE_TOO_SMALL208 -> "目标人脸小于最小美颜尺寸，身体匀肤已跳过。"
        Body46.State.TOO_SMALL -> "图像短边不足 64 像素，身体匀肤已跳过。"
        Body46.State.NO_FACE -> "未检测到可靠人脸，身体匀肤已跳过。"
        else -> "身体肤区不确定，身体匀肤已跳过。"
    }
    init {require(Body46.isBody(algorithm.id))}
    override fun render(request:RenderRequest):Status {
        val prepared=checkNotNull(retained)
        require(request.frame==frame)
        if(algorithm.id==Body46.EFFECT)require(request.selection.strategy==Target.MAIN_FACE)
        else require(request.selection==frozenTargets?.lastOrNull()){"身体匀肤选人已变化，请重新分析"}
        val src=request.input.pixels
        val dst=request.output
        require(request.input.sourceRect==request.outputSourceRect && src.width==dst.width && src.height==dst.height)
        if(request.cancel.isCanceled())return Status(Outcome.CANCELED)
        if(prepared.state!=Body46.State.READY || request.strength==0f)return Status(Outcome.BYPASS)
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
            if(algorithm.id==Body46.EFFECT)for (face in faces) {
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
    internal fun snapshot199()=BodyStep46(algorithm,faces,checkNotNull(retained),frozenTargets,minFacePercent208,requestedCount257)
    override fun close(){retained=null}

    companion object {
        // Resolve identities against the complete catalogue, then apply the size gate.
        internal fun bodyTargets257(faces:List<Face>,selection:Selection,allowed:Set<Int>?):List<Face> {
            val requested=when(selection.strategy){
                Target.MAIN_FACE -> listOfNotNull(faces.maxByOrNull{it.bounds.width.toLong()*it.bounds.height})
                Target.ALL_RELIABLE -> faces
                Target.SELECTED_THIS_IMAGE -> faces.filter{it.id in selection.faceIds}.also{
                    require(it.isNotEmpty() && it.size==selection.faceIds.size){"可用人脸已变化，请重新选择"}
                }
            }
            return requested.filter{allowed==null || it.id in allowed}
        }
        internal fun includesMain(main: Face?, targets: List<Selection>) =
            targets.all { it.strategy != Target.SELECTED_THIS_IMAGE || (main != null && main.id in it.faceIds) }

        fun prepare(root:File,frame:FrameKey,algorithm:Algorithm,neutral:Bitmap,catalog:List<Face>,stop:Faces.Stop,
                    targets:List<Selection> = listOf(Selection(Target.MAIN_FACE)), nativeHead:Boolean=false, call108:Body46.Call108?=null,minFacePercent208:Int=0,
                    allowed257:Set<Int>?=null):BodyStep46 {
            Faces.check(stop)
            val main=catalog.maxByOrNull { it.bounds.width.toLong()*it.bounds.height }
            // Pointing a face effect at another person must never silently retouch the main body.
            var requested=0
            val field=if(algorithm.id==org.nlink.portrait.Body257.ID) {
                val all=bodyTargets257(catalog,targets.last(),null)
                requested=all.size
                val selected=all.filter{allowed257==null || it.id in allowed257}
                when {
                    catalog.isEmpty() -> Body46.Prepared.rejected(frame,Body46.State.NO_FACE)
                    selected.isEmpty() -> Body46.Prepared.rejected(frame,Body46.State.FACE_TOO_SMALL208)
                    else -> Body46.prepare208(root,frame,neutral,stop,null,call108,minFacePercent208,
                        algorithm.id,selected.map{it.bounds}.toTypedArray())
                }
            }else if(includesMain(main,targets)) Body46.prepare208(root,frame,neutral,stop,main?.bounds,call108,minFacePercent208,algorithm.id)
                else Body46.Prepared.rejected(frame,Body46.State.UNSAFE_MASK)
            // OriginalPortrait renders its first smoothing step itself. Its immutable tail
            // is the only portion seen by PortraitPass24, after the whole selection was checked.
            return BodyStep46(algorithm,catalog,field,if(nativeHead) targets.drop(1) else targets,minFacePercent208,requested)
        }
    }
}
