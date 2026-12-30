package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.portrait.api.Target

internal enum class RawContinuationStatus47 { COPIED, EXISTING, NO_RECIPE, DEFERRED }
internal data class RawContinuation47(val raw: StudioPhoto, val status: RawContinuationStatus47, val message: String)

/** A paired capture is the same scene but not the same developing space.
 * Keep controlled parameters. Never treat a raster, a face id, or baked colour as portable. */
internal object RawRecipe47 {
    data class Frame(val width:Int, val height:Int, val orientation:Int)
    fun compatible(jpeg:Frame, raw:Frame):Boolean {
        if (minOf(jpeg.width,jpeg.height,raw.width,raw.height)<=0 ||
            jpeg.orientation !in setOf(1,3,6,8) || jpeg.orientation!=raw.orientation) return false
        val a=jpeg.width.toLong()*raw.height
        val b=jpeg.height.toLong()*raw.width
        return minOf(a,b).toDouble()/maxOf(a,b)>=0.99
    }
    fun source(primary:PhotoEdit?, alternate:PhotoEdit?, preferred:String?):PhotoEdit? {
        val edits=listOfNotNull(primary,alternate).filter{it.revision>0L}
        return edits.firstOrNull{it.source==preferred} ?: edits.firstOrNull()
    }
    fun aliasAllowed(public:PhotoEdit?,owned:PhotoEdit?,expected:String,publicSha:String,ownedSha:String):Boolean =
        (public==null || public.revision==0L) && owned!=null && owned.revision>0L &&
            expected.length==64 && publicSha==expected && ownedSha==expected

    // A blank editor state can be emitted before the Room record arrives. A real
    // user reset already goes through FinishEditor's history and normal save path.
    fun shouldFlush(edit:FinishRecipe):Boolean = edit.copy(meta=RecipeMeta())!=FinishRecipe()
    fun first(raw:String, old:PhotoEdit?, json:String):PhotoEdit? {
        if (old!=null && (old.revision!=0L||old.exported!=0L)) return null
        return PhotoEdit(raw,json,stars=old?.stars?:0,favorite=old?.favorite?:false)
    }
    data class Plan(val draft:FinishRecipe, val ordered:List<LocalMask>) {
        fun rebuild(resolved:List<LocalMask>):FinishRecipe {
            val expected=draft.automaticMasks.map{it.parameters.kind}
            require(resolved.map{it.kind}==expected && resolved.all{it.raster!=null}){
                "RAW 未获得全部可信 AI 区域，未写入配方"
            }
            val fresh=resolved.associateBy{it.kind}
            return draft.copy(automaticMasks=emptyList(),
                photoLocal=draft.photoLocal.copy(masks=ordered.map{fresh[it.kind]?:it}))
        }
    }
    fun plan(p:FinishRecipe, geometryOk:Boolean):Plan {
        val c=p.color
        require(c.staticBase?.scope!=StaticBaseScope.SOURCE && c.staticBase?.retainedRecord==null){
            "JPEG 专属底色不能移植，请在 RAW 重新选择"
        }
        require(c.reshape==null){"塑形仅支持普通 JPEG，请在 RAW 上重新调整"}
        require(c.portrait?.steps?.none{it.target==Target.SELECTED_THIS_IMAGE}!=false &&
            c.skinGuard?.target!=Target.SELECTED_THIS_IMAGE){"请在 RAW 重新点选人物"}
        val local=p.photoLocal
        require(local.repairs.isEmpty() && local.masks.none{it.kind==LocalMaskKind.BRUSH||it.strokes.isNotEmpty()})
            {"画笔或修复笔迹需要在 RAW 重新确认"}
        require(geometryOk || (p.photoCrop.isIdentity&&local.optics.neutral&&
            local.masks.none{it.kind in setOf(LocalMaskKind.LINEAR,LocalMaskKind.RADIAL)}))
            {"方向或画幅不同，请在 RAW 重新确认裁剪与局部位置"}
        val order=local.masks+p.automaticMasks.map{it.parameters}
        require(order.size<=12){"RAW 局部蒙版超出上限"}
        val semantic=order.filter{it.kind.requiresRaster}
        require(semantic.all{AutoMaskCommand.supports(it.kind)&&it.affectsPixels} &&
            semantic.distinctBy{it.kind}.size==semantic.size &&
            order.none{!it.kind.requiresRaster&&it.raster!=null}){
            "颜色、物体或重复及未启用的 AI 选区需要在 RAW 重新确认"
        }
        val draft=p.copy(color=c.copy(rawDevelop=RawDevelopMode.LINEAR),
            meta=p.meta.copy(fingerprint=""), photoLocal=local.copy(masks=emptyList()),
            automaticMasks=semantic.map{AutoMaskCommand.from(it)})
        return Plan(draft,order)
    }

    // The ticket keeps the portable request. Persist its concrete raster only on an untouched auto edit.
    fun applied(current:FinishRecipe, request:FinishRecipe, actual:FinishRecipe):FinishRecipe? {
        if (request.automaticMasks.isEmpty() || current.copy(export=request.export)!=request) return null
        return actual.copy(automaticMasks=emptyList(), export=current.export, meta=current.meta.copy(fingerprint=""))
    }
}
