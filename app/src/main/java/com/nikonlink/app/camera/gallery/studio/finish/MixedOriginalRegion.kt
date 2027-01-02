package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Target

/** Bounded SDR portrait-then-tone composition; no generic guard bypass. */
internal object MixedOriginalRegion {
    const val REVIEW_SAME_CPU="review04_same_cpu_mixed_original"
    fun canOptIn(context:android.content.Context)=com.nikonlink.app.BuildConfig.DEBUG&&RapidPreviewLab.available(context)
    fun wantsSameCpu(context:android.content.Context,sourceSha:String?):Boolean{
        // Explicit choice applies only to this selected, verified source, not every raw,
        // HDR or differently decoded photo that happens to be opened next.
        if(!canOptIn(context)||sourceSha==null||!sourceSha.matches(Regex("[0-9a-f]{64}")))return false
        return RapidPreviewLab.prefs(context).getString(REVIEW_SAME_CPU,null)==sourceSha
    }

    fun supports(recipe: FinishRecipe): Boolean {
        val p=recipe.color.portrait?.takeIf{it.active&&!it.combined&&!it.personBound282&&!it.nativeTexture&&it.algorithm=="textured"}?:return false
        val local=recipe.photoLocal
        val m=local.masks.singleOrNull()?:return false
        return p.target==Target.SELECTED_THIS_IMAGE&&p.selected.size==1&&
            p.selectedSource.matches(Regex("[0-9a-f]{64}"))&&
            recipe.color.copy(portrait=null)==ColorLayer()&&local.copy(masks=emptyList())==PhotoLocal()&&
            supportedTone(m)&&
            recipe.photoCrop.isIdentity&&recipe.layout==LayoutLayer()&&recipe.marks==MarksLayer()&&!recipe.export.ultraHdr
    }

    private fun supportedTone(m:LocalMask)=m.affectsPixels&&m==LocalMask(LocalMaskKind.RADIAL,
        start=m.start,end=m.end,exposure=m.exposure,feather=m.feather,opacity=m.opacity)

    /** Existing export shader with an absolute x/y origin. This is deliberately explicit:
     * a fallback to CPU is not represented as bit-identical to the shader. */
    internal fun gpuTone(pix:IntArray,w:Int,h:Int,box:EditorRegionGeometry.Box,
                         recipe:FinishRecipe,checkpoint:()->Unit) {
        val mask=recipe.photoLocal.masks.single()
        require(supportedTone(mask)&&box.r<=w&&box.b<=h&&pix.size==box.width*box.height)
        require(ExportPressure.queuedMonitorPressure()==QueuedMonitorPressure.PASSIVE&&
            ExportPressure.residentAllowed()){"局部 GPU 暂不可用，保留编辑代理"}
        val bare=FinishRecipe(photoLocal=PhotoLocal(masks=listOf(mask)))
        val table=ExportColorGpu.prepare(bare,w,h)
        val cells=pix.size.toLong()
        val lease=requireNotNull(ExportPressure.reserveGraph(ExportPressure.RenderBudget(
            16L*1024*1024+cells*20, cells*8+4L*(table.post?.size?:0)))) {"局部 GPU 预算不足，保留编辑代理"}
        var handle=0L
        try{
            checkpoint()
            handle=SpatialNative.openExportGpu(false)
            check(handle!=0L)
            requireNotNull(ExportColorGpu.open(handle,table)).use { gpu ->
                val stage=Bitmap.createBitmap(pix,box.width,box.height,Bitmap.Config.ARGB_8888)
                try {
                    checkpoint()
                    check(gpu.postRegion(stage,box.l,box.t,pix)){"局部 GPU 未生成可验证像素"}
                    checkpoint()
                }finally{stage.recycle()}
            }
        }finally{try{if(handle!=0L)SpatialNative.closeExportGpu(handle)}finally{lease.close()}}
    }

    /** Render the same zero-halo prepared portrait to the decoder halo, then apply the tone mask
     * to the owned core in full upright coordinates. No source-dependent local operators enter. */
    fun read(box:EditorRegionGeometry.Box, orientation:Int, recipe:FinishRecipe, session:PortraitHost.Session,
             source:(EditorRegionGeometry.Box,Int,()->Unit)->EditorJpegOriginal.Tile,
             useGpu:Boolean=false,experimentalCpuExif6:Boolean=false,experimentalTwoRadial:Boolean=false,
             checkpoint:()->Unit):EditorJpegOriginal.Tile {
        val qualifiedExif6=experimentalCpuExif6&&orientation==6&&!useGpu&&
            box.width<=384&&box.height<=384
        val masks=recipe.photoLocal.masks
        val doubleControl=experimentalTwoRadial&&!useGpu&&orientation==1&&masks.size==2&&
            masks.all(::supportedTone)&&
            supports(recipe.copy(photoLocal=recipe.photoLocal.copy(masks=masks.take(1))))
        require((orientation==1||qualifiedExif6)&&(supports(recipe)||doubleControl))
        val p=requireNotNull(recipe.color.portrait)
        val frame=session.frame
        require(frame.originalExifOrientation==orientation&&frame.sourceSha256==p.selectedSource&&
            session.faces.count{it.id==p.selected.single()}==1)
        val cells=box.width.toLong()*box.height
        require(cells<=2_200_000&&RenderMemory.remainingHeap()>45L*1024*1024+cells*28){
            "没有足够内存绘制人像局部原像素，保留编辑代理"
        }
        require(ExportPressure.queuedMonitorPressure()==QueuedMonitorPressure.PASSIVE){
            "监看正在使用渲染资源，保留编辑代理"
        }
        return source(box,16,checkpoint).use{ tile ->
            val w=requireNotNull(tile.fullWidth);val h=requireNotNull(tile.fullHeight)
            require(frame.width==w&&frame.height==h&&tile.plan.uprightCore==box)
            val halo=tile.plan.uprightHalo
            val posed=session.render(tile.bitmap,RectPx(halo.l,halo.t,halo.width,halo.height),p,checkpoint)
            try {
                val pix=IntArray(box.width*box.height)
                posed.getPixels(pix,0,box.width,box.l-halo.l,box.t-halo.t,box.width,box.height)
                checkpoint()
                if(useGpu)gpuTone(pix,w,h,box,recipe,checkpoint)
                else LocalDevelop.maskGeometricRegion(pix,box,w,h,recipe.photoLocal.masks,checkpoint)
                checkpoint()
                EditorJpegOriginal.Tile(Bitmap.createBitmap(pix,box.width,box.height,Bitmap.Config.ARGB_8888),
                    tile.plan.copy(uprightHalo=box),w,h)
            }finally{if(posed!==tile.bitmap)posed.recycle()}
        }
    }
}
