package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.studio.FrameCompiler

/** Keep the stored crop and signature unchanged. The writer consumes a view
 * of the upright source, so a pure half-turn toggles both output mirrors. */
internal fun FinishRecipe.pngBands182(actualPng:Boolean):FinishRecipe {
    val c=photoCrop
    if(!actualPng || export.format!=StillFormat129.PNG || export.sizeMode!=SizeMode.SOURCE ||
        export.ultraHdr || c.turns!=2 || c.straighten!=0f || !c.perspective.isIdentity ||
        color.copy(finishing=DevelopFinish())!=ColorLayer() || color.finishing.optical ||
        !photoLocal.neutral || marks!=MarksLayer() || layout!=LayoutLayer() || automaticMasks.isNotEmpty())return this
    return copy(photoCrop=c.copy(turns=0,flipX=!c.flipX,flipY=!c.flipY))
}

/** A JPEG capability check must not even run when the actual consumer is PNG. */
internal fun rawGraphIssue137(recipe:FinishRecipe, pngSink:Boolean, rawReady:Boolean,
                              jpegReady:()->Boolean):String? = when {
    !rawReady&&pngSink -> "缺少原始显影组件"
    !rawReady||(!pngSink&&!jpegReady()) -> "缺少原始显影或分带 JPEG 组件"
    recipe.color.rawDevelop!=RawDevelopMode.LINEAR -> "当前机内 RAW 校准无法按原尺寸完整分带"
    else -> JpegStreaming.unsupported(recipe.pngBands182(pngSink))
}

/**
 * Manual PNG ticket only. Input geometry is the upright LibRaw probe, not the
 * camera preview or an 8256/2560 display proxy. Optional live allocations, the
 * final decoded dimensions, disk and provider checks still belong to the writer.
 */
internal data class PngEstimate137(val width:Int,val height:Int,val issue:String?) {
    companion object {
        fun estimate(w:Int,h:Int,nef:Boolean,recipe:FinishRecipe,remainingHeap:Long,
                     rawReady:()->Boolean={RawNative.available},
                     spatialReady:()->Boolean={SpatialNative.available}):PngEstimate137? {
            if(recipe.export.format!=StillFormat129.PNG)return null
            require(w>0&&h>0)
            fun reject(why:String)=PngEstimate137(w,h,why)
            recipe.stillProblem129(nef,false,false)?.let{return reject(it)}
            rawGraphIssue137(recipe,true,rawReady()){error("PNG cannot require JPEG") }?.let{return reject(it)}
            JpegStreaming.extendedIssue(w,h,recipe,true)?.let{return reject(it)}
            if(maxOf(w,h)<=2560)return reject("该 NEF 尺寸不支持全图分带导出 PNG")
            // Match renderJpegInternal's active step. Later allocation of the detected
            // field and live thermal / system checks remain in OriginalPortrait.prepare.
            val native=recipe.color.portrait?.let { it.active && it.nativeTexture }==true
            if(native && remainingHeap<=OriginalPortrait.REQUIRES_HEAP)
                return reject("原尺度磨皮超出当前内存预算。请选择普通人像导出，原件未修改。")
            if((!recipe.color.detail.neutral||native)&&!spatialReady())
                return reject("缺少原尺寸空间处理组件")
            val r=recipe.copy(color=recipe.color.afterRawExposureAndBalance()).pngBands182(true)
            val b=r.photoCrop.bounds(w,h)
            val frame=if(r.layout.formatId !in setOf("NONE","CLEAN_CANVAS")||r.marks.exifPlate)
                FrameCompiler.compile(r.layout.frameSpec(r.marks.exifPlate),b.width,b.height) else null
            val outW=frame?.width?:b.width
            val outH=frame?.height?:b.height
            if(!ExportRaster.output(outW,outH)||outW.toLong()*outH>100_000_000L)
                return reject("版式画布超出 PNG 编码尺寸")
            // Same ordinary 96-row admission as NikonRaw.streamFullGraph and
            // JpegStreaming.writeSource. Unknown portrait/driver memory is never
            // counted as a reservation or a guarantee that publishing will succeed.
            val guide=BasicTone.needsGuide(r.color.adjust.basic)
            val resize=guide&&JpegStreaming.canResizeGuidedRaw(r)
            val portrait=r.color.portrait?.active==true
            val faceRow=if(portrait)14L*w else 0L
            val fixed=(if(portrait)14L shl 20 else 0L)+(if(resize)0L else 96L*faceRow)+
                (if(guide)GuidedBandTone.WORKING_BYTES else 0L)+
                (if(guide&&!r.color.develop.neutral)LumenColor.EXACT_MIXER_BYTES else 0L)
            val perRow=(outW.toLong()-w).coerceAtLeast(0)*16L+(if(resize)faceRow else 0L)
            val reason=if(remainingHeap<fixed || JpegStreaming.planned(w,h,r,remainingHeap-fixed,
                canResizeGuided=resize,perRowBytes=perRow)==null) "当前内存不允许完整 RAW 分带" else null
            return PngEstimate137(outW,outH,reason)
        }
    }
}
