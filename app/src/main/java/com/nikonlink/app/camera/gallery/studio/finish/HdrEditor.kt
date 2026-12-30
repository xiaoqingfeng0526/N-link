package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.annotation.RequiresApi
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.camera.gallery.studio.FrameLayer
import kotlin.math.*

/** Coordinates align with the production SDR crop and FrameCompiler. Only operations with a real
 * counterpart in the extended linear frame are accepted. The normal SDR path does not enter here. */
@RequiresApi(34)
internal object HdrEditor {
    @Volatile internal var p4ExperimentalPortrait=false
    // This initial path is a bounded proof for paired HDR/SDR, not the original-size band renderer.
    private const val PIXELS=3_200_000L
    fun supportsPixels(w:Int,h:Int,heap:Long)=w in 1..2560&&h in 1..2560&&
        w.toLong()*h<=PIXELS&&w.toLong()*h*51+(16L shl 20)<heap
    fun isStyled(recipe:FinishRecipe):Boolean {
        val c=recipe.color
        return c.source!=ColorSource.NONE||!c.develop.neutral||BasicTone.needsGuide(c.adjust.basic)||c.reshape!=null||c.portrait?.active==true||
            recipe.photoLocal.masks.any { it.affectsPixels }
    }
    fun reason(recipe:FinishRecipe):String? {
        val c=recipe.color;val l=recipe.layout;val a=c.adjust.basic
        return when {
            c.reshape!=null -> "塑形仅支持普通 SDR JPEG，请先移除塑形或改用 SDR"
            c.skinGuard?.active==true -> "肤色保护暂只支持 SDR，导出 HDR 前请关闭肤色保护"
            BaseColorRuntime.needs(c) -> "照片底色仅支持 SDR sRGB，不能保留该效果并输出 HDR。可手动选择 SDR 或明确关闭底色。"
            c.portrait?.active==true&&!p4ExperimentalPortrait -> "HDR 暂不支持人像精修。如需保留人像效果，请导出 SDR。"
            !recipe.photoLocal.optics.neutral -> "HDR 暂不支持镜头光学校正；可导出 SDR"
            recipe.photoLocal.repairs.any{it.opacity>0f}-> "HDR 暂不支持修复或克隆；可导出 SDR"
            recipe.photoLocal.masks.any{it.affectsPixels&&it.spatial}->"HDR 暂不支持蒙版中的空间细节；可导出 SDR"
            !c.detail.neutral->"HDR 暂不支持全局清晰度、纹理、锐化、去朦胧或降噪；可导出 SDR"
            c.finishing!=DevelopFinish()->"HDR 暂不支持暗角、颗粒或光效；可导出 SDR"
            c.source !in setOf(ColorSource.NONE,ColorSource.CUBE)->"HDR 暂不支持内置风格或 NP3；可导出 SDR"
            !c.adjust.isLegacyNeutral -> "HDR 暂不支持旧版亮度、对比度或饱和度；可导出 SDR"
            a!=BasicAdjust(exposure=a.exposure,temperature=a.temperature,tint=a.tint,sample=a.sample,highlights=a.highlights,shadows=a.shadows) ->
                unsupportedBasic(a)
            l.ratio!=OutputRatio.ORIGINAL || l.rounded || l.privateParams.isNotEmpty() ||
                l.formatId !in setOf("NONE","CLEAN_CANVAS","WHITE_BORDER","CLASSIC_PRINT","PARAM_BAR") ||
                recipe.marks!=MarksLayer()->"HDR 暂不支持此版式或标注；可导出 SDR"
            else->null
        }
    }
    private fun unsupportedBasic(a: BasicAdjust): String {
        val changes = buildList {
            if (a.contrast != 0f) add("对比度")
            if (a.whites != 0f) add("白色色阶")
            if (a.blacks != 0f) add("黑色色阶")
            if (a.saturation != 0f) add("饱和度")
            if (a.vibrance != 0f) add("自然饱和度")
        }.joinToString("、").ifEmpty { "当前基础调整" }
        return "HDR 暂不支持${changes}。请重置这些调整，或选择 SDR 保留效果。"
    }

    fun sourceReason(r:FinishRecipe):String?=reason(r)?:when {
        !r.photoCrop.isIdentity||r.layout!=LayoutLayer()->"HDR 原尺寸暂只支持未裁剪、未旋转且无边框；可用较小 HDR 档或导出 SDR"
        else->null
    }

    /** Apply only measured scene highlight expansion to the precisely styled SDR proxy.
     * A photographic CUBE is defined in bounded SDR code space. Extrapolating it past 1
     * is not a defensible HDR color transform: retain its colors and use scalar scene
     * luminance expansion, gated by optical highlight luminance and the styled result. */
    fun withStyledHighlights(scene:UltraHdrCodec.Master, styled:Bitmap,checkpoint:()->Unit):UltraHdrCodec.Master {
        require(styled.width==scene.width&&styled.height==scene.height)
        val lut=FloatArray(256){i->val v=i/255f;if(v<=.04045f)v/12.92f else ((v+.055f)/1.055f).pow(2.4f)}
        val w=scene.width;val row=IntArray(w)
        for(y in 0 until scene.height){
            checkpoint();styled.getPixels(row,0,w,0,y,w,1)
            for(x in 0 until w){
                val i=(y*w+x)*3
                val l=.2126f*scene.linear[i]+.7152f*scene.linear[i+1]+.0722f*scene.linear[i+2]
                val boost=max(1f,l).coerceAtMost(16f)
                val p=row[x]
                scene.linear[i]=(lut[p ushr 16 and 255]*boost).coerceAtMost(16f)
                scene.linear[i+1]=(lut[p ushr 8 and 255]*boost).coerceAtMost(16f)
                scene.linear[i+2]=(lut[p and 255]*boost).coerceAtMost(16f)
            }
        }
        return scene
    }

    /** Exposure/WB use the same linear multipliers as NikonRaw and BasicTone. The HDR-only
     * highlight slider uses the separately measured positive shoulder and a direct highlight pull. */
    fun edit(source:UltraHdrCodec.Master, sdr:Bitmap, recipe:FinishRecipe,photo:FinishPhoto,
             pxScale:Float,checkpoint:()->Unit,rawIndex:RawHdrIndex?=null):UltraHdrCodec.Master {
        require(reason(recipe)==null)
        val w=source.width;val h=source.height
        val crop=recipe.photoCrop
        val (cw,ch)=crop.size(w,h)
        val frame=FrameCompiler.compile(recipe.layout.frameSpec(recipe.marks.exifPlate),cw,ch,
            photo.text(recipe.layout.infoLevel),pxScale)
        val slots=frame.layers.filterIsInstance<FrameLayer.Photo>()
        val slot=slots.singleOrNull()?:error("此版式的增益图对齐暂不可用")
        check(slot.cornerRadius==0f)
        val inv=Matrix()
        check(crop.matrix(w,h).invert(inv)){"无效 HDR 几何"}
        val total=sdr.width.toLong()*sdr.height
        check(total in 1..PIXELS){"HDR 输出超过内存预算"}
        val out=FloatArray((total*3).toInt());val src=source.linear
        val shifts=intArrayOf(16,8,0)
        val code=FloatArray(256){i->val a=i/255f;if(a<=.04045f)a/12.92f else ((a+.055f)/1.055f).pow(2.4f)}
        val adj=recipe.color.adjust.basic
        val balance=BasicTone.gains(adj)
        val ev=2.0.pow(adj.exposure.toDouble())
        val gains=floatArrayOf((balance.r*ev).toFloat(),(balance.g*ev).toFloat(),(balance.b*ev).toFloat())
        val gr=gains[0].toDouble();val gg=gains[1].toDouble();val gb=gains[2].toDouble()
        val inputPeak=rawIndex?.maximum(gr,gg,gb)?:HdrLinearEvidence.of(src,gr,gg,gb).maximum
        val measured=maxOf(1.0,inputPeak).let { log2(it).toFloat() }
        val excess=recipe.export.hdrHighlights/100f
        val shoulder=HdrHighlight(measured)
        val reuse=floatArrayOf(0f,0f,0f)
        val coords=FloatArray(sdr.width*2);val row=IntArray(sdr.width)
        val frameToX=frame.width.toFloat()/sdr.width;val frameToY=frame.height.toFloat()/sdr.height
        fun sample(xx:Float,yy:Float,chan:Int):Float {
            val x=xx.coerceIn(0f,w-1f);val y=yy.coerceIn(0f,h-1f)
            val a=x.toInt();val b=y.toInt();val p=min(w-1,a+1);val q=min(h-1,b+1)
            fun at(cx:Int,cy:Int)=src[(cy*w+cx)*3+chan]
            val top=at(a,b)+(at(p,b)-at(a,b))*(x-a)
            val bot=at(a,q)+(at(p,q)-at(a,q))*(x-a)
            return top+(bot-top)*(y-b)
        }
        for(y in 0 until sdr.height){
            checkpoint()
            sdr.getPixels(row,0,row.size,0,y,row.size,1)
            val yy=(y+.5f)*frameToY
            for(x in row.indices){
                val xx=(x+.5f)*frameToX
                coords[2*x]=slot.src.left+(xx-slot.dst.left)*slot.src.width/slot.dst.width
                coords[2*x+1]=slot.src.top+(yy-slot.dst.top)*slot.src.height/slot.dst.height
            }
            inv.mapPoints(coords)
            for(x in row.indices){
                val i=(y*row.size+x)*3
                val xx=(x+.5f)*frameToX
                val dx=coords[2*x];val dy=coords[2*x+1]
                // Framing/text/letterbox has the identical, unboosted SDR base.
                if(xx<slot.dst.left||xx>=slot.dst.right||yy<slot.dst.top||yy>=slot.dst.bottom||
                    dx<0||dy<0||dx>w||dy>h){
                    for(k in 0..2)out[i+k]=code[row[x] ushr shifts[k] and 255]
                    continue
                }
                for(k in 0..2)reuse[k]=(sample(dx-.5f,dy-.5f,k)*gains[k]).coerceAtLeast(0f)
                val l=.2126f*reuse[0]+.7152f*reuse[1]+.0722f*reuse[2]
                val level=log2(max(1f/65536,l))
                val q=l.coerceIn(0f,1f).pow(.45f)
                val unit=q*q*q
                val lift=if(excess>=0)shoulder.lift(level,excess,unit) else excess*unit
                val factor=if(excess==0f)1f else 2f.pow(lift)
                for(k in 0..2)out[i+k]=(reuse[k]*factor).coerceIn(0f,16f)
            }
        }
        return UltraHdrCodec.Master(sdr.width,sdr.height,out)
    }
}
