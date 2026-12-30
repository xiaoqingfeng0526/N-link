package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File
import kotlin.math.roundToInt

/** Inputs are borrowed. Return the input for a no-op, otherwise an owned, mutable result. */
object ColorPipeline {
    fun apply(bmp: Bitmap, color: ColorLayer): Bitmap = scaled(bmp,color,1f)

    internal fun scaled(bmp:Bitmap,color:ColorLayer,detailScale:Float,previewCube:CubeLut?=null,
        previewDevelop:((Bitmap,Boolean)->Bitmap)?=null):Bitmap {
        val runtime=BaseColorRuntime.current(color)
        val trace=ExportPerf.current()
        if(runtime?.exportRoute?.bitmapExport==true && previewDevelop==null&&previewCube==null&&trace!=null)
            return socialExport(bmp,color,runtime,trace,detailScale)
        val adjusted=RapidPreviewLab.measure("p5-style-base-transform"){baseTransform(color,previewCube)(bmp)}
        return complete(adjusted,color,adjusted!==bmp,detailScale,previewDevelop)
    }

    /** Same order and quantization as scaled(), with bounded GPU strips for the
     * point operations. The guide is reduced once in full-image order before tiling. */
    private fun socialExport(src:Bitmap,c:ColorLayer,p:BaseColorRuntime.Prepared,t:ExportPerf.Trace,scale:Float):Bitmap {
        val cube=if(c.source==ColorSource.CUBE)readCube(c) else null
        val fused=cube?.takeIf{it.raw12FusionEligible()}
        val a=c.adjust.basic
        val prefix=c.copy(adjust=c.adjust.copy(basic=BasicAdjust(),
            contrast=if(a.contrast==0f)c.adjust.contrast else 0f,
            saturation=if(a.saturation==0f)c.adjust.saturation else 0f))
        val input=ExportPerf.measure(t,"socialPrefix"){baseTransformAt(prefix,cube,fused)(src,0,0,src.width,src.height)}
        var cur=input
        var done=false
        try{
            val adjusted=ExportPerf.measure(t,"socialTone"){
                if(input!==src&&input.isMutable&&BasicTone.SelectiveScalar12.supports(a))
                    applySocialGuide(input,a,p,t)
                else BasicTone.apply(input,a,input!==src)
            }
            if(cur!==src&&cur!==adjusted&&!cur.isRecycled)cur.recycle()
            cur=adjusted
            val memo=RenderMemory.remainingHeap()>(24L shl 20)
            val out=ExportPerf.measure(t,"socialDevelop"){
                complete(adjusted,c,adjusted!==src,scale,LumenColor.prepare(c.develop,memo))
            }
            done=true
            return out
        }finally{if(!done&&cur!==src&&!cur.isRecycled)cur.recycle()}
    }

    private fun applySocialGuide(input:Bitmap,a:BasicAdjust,p:BaseColorRuntime.Prepared,t:ExportPerf.Trace):Bitmap {
        val w=input.width
        val h=input.height
        val guide=BasicTone.guide(w,h,a){y,row->
            if(y%32==0)p.checkpoint()
            input.getPixels(row,0,w,0,y,w,1)
        }
        val scalar=BasicTone.SelectiveScalar12(a,guide,finishExactGamut25=true)
        val cpu=BasicTone.Operator(a,prepared=guide)
        val rows=ExportBandPlan.rows(w).coerceAtMost(h)
        val src=IntArray(rows*w)
        for(top in 0 until h step rows){
            p.checkpoint()
            val n=minOf(rows,h-top)
            input.getPixels(src,0,w,0,top,w,n)
            val gpu=p.auditionPackedGuide(src,w,n,top,guide,a,t)
            var corrected=0
            for(y in 0 until n){
                if(y%16==0)p.checkpoint()
                for(x in 0 until w){
                    val i=y*w+x
                    if(gpu!=null&&gpu[i]!=0)src[i]=gpu[i] else{
                        val exact=scalar.opaqueOrStock(src[i],x,top+y)
                        src[i]=if(exact==0)cpu.pixel(src[i],x,top+y)else exact
                        corrected++
                    }
                }
            }
            input.setPixels(src,0,w,0,top,w,n)
            t.count("socialBasicGpuPixels",n.toLong()*w-corrected)
            t.count("socialBasicCpuPixels",corrected.toLong())
        }
        return input
    }

    internal fun base(bmp: Bitmap, color: ColorLayer): Bitmap = baseTransform(color)(bmp)

    internal fun baseTransform(color: ColorLayer,previewCube:CubeLut?=null): (Bitmap) -> Bitmap {
        val at=baseTransformAt(color,previewCube)
        return { bmp -> at(bmp,0,0,bmp.width,bmp.height) }
    }

    internal fun baseTransformAt(color: ColorLayer,previewCube:CubeLut?=null,fusedRawCube:CubeLut?=null): (Bitmap,Int,Int,Int,Int) -> Bitmap {
        val adjust = if (color.source == ColorSource.NP3 && color.np3?.hasCurve == true) {
            color.adjust.copy(brightness = 0f, contrast = 0f)
        } else color.adjust
        val base=BaseColorRuntime.current(color)
        val guard=color.skinGuard?.takeIf { it.active }
        // Keep the post-retouch, pre-grade pixels separate from the graded output.
        // A drag hit owns a private copy of both stages.
        val fused=fusedRawCube?.takeIf { guard==null }
        val skin=guard?.let { requireNotNull(base?.skin44) { "肤色保护分析尚未就绪" } }
        val transform: (Bitmap) -> Bitmap = when (color.source) {
            ColorSource.NONE -> { bmp -> bmp }
            ColorSource.BUILTIN -> { bmp -> applyBuiltinFilter(bmp, color.filter, color.filterIntensity) }
            ColorSource.CUBE -> {
                if(fused!=null){ bmp:Bitmap->bmp } else (previewCube?:fusedRawCube?:readCube(color))::apply
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(color.np3) { "请先导入 NP3" }
                val curve = Np3Curve.parseCurve(File(ref.path), ref.sha256)
                require(guard==null || curve!=null) { "肤色保护需要包含主曲线的 NP3" }
                if (curve == null) ({ bmp:Bitmap -> bmp }) else ({ bmp:Bitmap -> Np3Curve.apply(bmp,curve) })
            }
        }
        return { bmp,x,y,w,h ->
            val trace=ExportPerf.current()?.takeIf{it.aesGpuPass=="Guide"||it.aesGpuPass=="Final"}
            val memo=base?.prefix45?.takeIf { skin!=null && x==0 && y==0 && w==bmp.width && h==bmp.height }
            val held=memo?.current()
            val toned=held?.before?:base?.apply(color,bmp,x,y,w,h,fused)?:bmp
            var stage:Bitmap?=null
            var out:Bitmap?=null
            try {
                val source=ExportPerf.wallAndOwnerCpu(trace,"raw12PrefixPhotographyCpu"){
                    held?.thaw()?:RapidPreviewLab.measure("p5-style-cube-np3"){transform(toned)}
                }.also{stage=it}
                if(skin!=null && guard!=null) {
                    if(held==null)memo?.capture(bmp,source)
                    skin.apply(guard,held?.before?:bmp,source,x,y,w,h,requireNotNull(base).checkpoint)
                }
                ExportPerf.wallAndOwnerCpu(trace,"raw12PrefixLegacyCpu"){
                    RapidPreviewLab.measure("p5-style-guide-basic"){applyAdjust(source,adjust,reuse=source!==bmp)}
                }.also{out=it}
            } finally {
                if(held==null&&toned!==bmp&&toned!==out&&!toned.isRecycled)toned.recycle()
                stage?.takeIf{it!==bmp&&it!==toned&&it!==out&&!it.isRecycled}?.recycle()
            }
        }
    }

    /** The same old legacy arithmetic, after the already fused Aes/Cube prefix. */
    internal fun finishDirectPrefix18(src:Bitmap,adjust:Adjust):Bitmap =
        applyAdjust(src,adjust,reuse=true)

    private val verifiedCube = VerifiedCubeReader(RenderMemory::remainingHeap)

    internal fun readCube(color:ColorLayer,verifiedPhotoDecimal:Boolean=false):CubeLut =
        verifiedCube.read(color, verifiedPhotoDecimal)

    internal fun trimVerifiedCubeCache() = verifiedCube.clear()

    /** Only retain the immutable FP32 table. No transform, strength, pixels or GPU state.
     * Both parsers here use standard domain and trilinear interpolation. An author-domain
     * or other parser must never share this entry. A concurrent miss may parse twice.
     */
    internal class VerifiedCubeReader(private val remainingHeap: () -> Long) {
        private class Entry(val sha: String, val fastDecimal: Boolean, val lut: CubeLut)
        @Volatile private var last: Entry? = null

        private fun lowHeap() = remainingHeap() < (32L shl 20)
        fun clear() { last = null }

        fun read(color: ColorLayer, verifiedPhotoDecimal: Boolean): CubeLut {
            if (lowHeap()) clear()
            val file = File(requireNotNull(color.cubePath) { "请先导入 LUT" })
            require(file.length() in 1..5L*1024*1024) { "LUT 不存在或过大" }
            val bytes = file.readBytes()
            val sha = FinishJson.sha256(bytes)
            val pinned = color.cubeSha256.isNotEmpty()
            require(!pinned || sha == color.cubeSha256) { "LUT 已更换，请重新选择" }
            val fast = pinned && verifiedPhotoDecimal
            val entry = last
            if (pinned && entry != null && entry.sha == sha && entry.fastDecimal == fast) {
                if (lowHeap()) clear()
                ExportPerf.current()?.count("verifiedCubeParseHit", 1)
                return entry.lut
            }
            ExportPerf.current()?.count("verifiedCubeParseMiss", 1)
            val text = bytes.decodeToString()
            val lut = requireNotNull(if (fast) CubeLut.parseVerifiedPhotoCube(text) else CubeLut.parse(text)) {
                "LUT 格式无效"
            }
            // 65^3 x 3 x FP32 = 3.14 MiB maximum. Larger valid tables still render.
            if (lowHeap()) clear()
            else if (pinned) last = if (lut.size <= 65) Entry(sha, fast, lut) else null
            return lut
        }
    }
    /** A verified, bounded cache shared only by preview consumers. Publish always rechecks
     * the on-disk bytes. Content identifiers, not strength or dragged controls, key it. */
    private data class PreviewKey(val path:String,val hash:String,val bytes:Long,val stamp:Long)
    private val cubePreview=object:LinkedHashMap<PreviewKey,CubeLut>(4,.75f,true) {
        override fun removeEldestEntry(e:MutableMap.MutableEntry<PreviewKey,CubeLut>?)=size>2
    }
    internal fun previewCube(c:ColorLayer):CubeLut? {
        if(c.source!=ColorSource.CUBE)return null
        val f=File(requireNotNull(c.cubePath){"请先导入 LUT"})
        if(c.cubeSha256.isBlank())return readCube(c)
        val k=PreviewKey(f.absolutePath,c.cubeSha256,f.length(),f.lastModified())
        synchronized(cubePreview){cubePreview[k]?.let{return it}}
        val lut=readCube(c)
        synchronized(cubePreview){cubePreview[k]=lut}
        return lut
    }

    /** Parse once on selection, never read files or parse the LUT in the frame loop. */
    internal fun monitorTransform(color: ColorLayer): (Bitmap) -> Bitmap {
        // A monitor/filter recipe is a photographic look; it never silently drops a photo-bound treatment.
        if(BaseColorRuntime.needs(color))throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,
            "监看滤镜仅接受摄影 LUT/NP3；照片底色不复制到摄像流。")
        return when (color.source) {
            ColorSource.CUBE -> {
                val file = File(requireNotNull(color.cubePath))
                require(file.length() in 1..5L * 1024 * 1024)
                val bytes = file.readBytes()
                require(FinishJson.sha256(bytes) == color.cubeSha256)
                val lut = requireNotNull(CubeLut.parse(bytes.decodeToString()))
                lut::apply
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(color.np3)
                val curve = requireNotNull(Np3Curve.parseCurve(File(ref.path), ref.sha256)) { "纯参数 NP3 没有可预览的曲线" }
                val transform: (Bitmap) -> Bitmap = { Np3Curve.apply(it, curve) }
                transform
            }
            else -> { bitmap -> apply(bitmap, color) }
        }
    }

    private fun applyBuiltinFilter(src: Bitmap, filter: BuiltinFilter, intensity: Float): Bitmap {
        if (filter == BuiltinFilter.NONE || intensity <= 0f) return src
        val amount = intensity.coerceIn(0f, 1f)
        return transform(src) { filterPixel(it, filter, amount) }
    }

    internal fun filterPixel(pixel: Int, filter: BuiltinFilter, amount: Float): Int {
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        val y = luma(r, g, b)
        fun mix(input: Int, full: Float) = clip(input + amount * (full.coerceIn(0f, 255f) - input))
        fun result(red: Float, green: Float, blue: Float) =
            pack(pixel, mix(r, red), mix(g, green), mix(b, blue))
        return when (filter) {
            BuiltinFilter.NONE -> pixel
            BuiltinFilter.WARM_FILM -> result(0.92f*r + 0.06f*y + 14f, 0.91f*g + 0.06f*y + 7f, 0.84f*b + 0.08f*y + 5f)
            BuiltinFilter.COOL_CYAN -> {
                val mid = 1f - kotlin.math.abs(y / 127.5f - 1f)
                result(0.94f*r - 7f*mid, g + 6f*mid, 1.03f*b + 8f*mid)
            }
            BuiltinFilter.LOW_CONTRAST_FADE -> result(0.65f*r + 0.17f*y + 27f, 0.65f*g + 0.17f*y + 26f, 0.65f*b + 0.17f*y + 25f)
            BuiltinFilter.MONO_SILVER -> {
                val gray = (0.4f*r + 0.48f*g + 0.12f*b - 128f) * 1.07f + 128f
                val tint = (gray - 128f) / 48f
                result(gray + tint, gray, gray - tint)
            }
            BuiltinFilter.EDITORIAL_VIVID -> {
                val base = y + (y - 127.5f) * 0.14f * (1f - kotlin.math.abs(y / 127.5f - 1f))
                result(base + 1.17f*(r-y), base + 1.17f*(g-y), base + 1.17f*(b-y))
            }
        }
    }

    fun applyAdjust(bmp: Bitmap, adjust: Adjust): Bitmap = applyAdjust(bmp, adjust, false)
    internal fun applyOwnedDevelop(bmp: Bitmap, color: ColorLayer): Bitmap =
        complete(applyAdjust(bmp,color.adjust,true),color,true,1f)

    internal fun complete(src:Bitmap,color:ColorLayer,owned:Boolean,detailScale:Float=1f,
        previewDevelop:((Bitmap,Boolean)->Bitmap)?=null):Bitmap {
        val local=RapidPreviewLab.measure("p5-style-spatial"){SpatialDevelop.details(src,color.detail,owned,detailScale)}
        if(owned&&local!==src) src.recycle()
        return RapidPreviewLab.measure("p5-style-hsl-curves"){
            previewDevelop?.invoke(local,owned||local!==src)?:LumenColor.apply(local,color.develop,owned||local!==src)
        }
    }

    private fun applyAdjust(bmp: Bitmap, adjust: Adjust, reuse: Boolean): Bitmap {
        val legacy = adjust.copy(
            contrast = adjust.contrast.takeIf { adjust.basic.contrast == 0f } ?: 0f,
            saturation = adjust.saturation.takeIf { adjust.basic.saturation == 0f } ?: 0f)
        val source = if (legacy.isLegacyNeutral) bmp else transform(bmp, reuse) { adjustPixel(it, legacy) }
        return BasicTone.apply(source, adjust.basic, reuse || source !== bmp)
    }

    internal fun adjustPixel(pixel: Int, adjust: Adjust): Int {
        fun channel(v: Int) = contrast(brightness(v and 255, adjust.brightness), adjust.contrast)
        val r = channel(pixel ushr 16)
        val g = channel(pixel ushr 8)
        val b = channel(pixel)
        val y = luma(r, g, b)
        return pack(pixel, saturate(r, y, adjust.saturation), saturate(g, y, adjust.saturation), saturate(b, y, adjust.saturation))
    }

    fun brightness(v: Int, b: Float) = clip(v + b.coerceIn(-1f, 1f) * 63.75f)
    fun contrast(v: Int, c: Float) = clip((v - 127.5f) * (1f + c.coerceIn(-1f, 1f)) + 127.5f)
    fun luma(r: Int, g: Int, b: Int) = 0.299f*r + 0.587f*g + 0.114f*b
    private fun saturate(v: Int, y: Float, s: Float) = clip(y + (v - y) * (1f + s.coerceIn(-1f, 1f)))
    fun saturation(r: Int, g: Int, b: Int, s: Float): Triple<Int, Int, Int> {
        val y = luma(r, g, b)
        return Triple(saturate(r, y, s), saturate(g, y, s), saturate(b, y, s))
    }

    private fun clip(value: Float) = value.roundToInt().coerceIn(0, 255)
    private fun pack(pixel: Int, r: Int, g: Int, b: Int) =
        (pixel and 0xff000000.toInt()) or (r shl 16) or (g shl 8) or b

    internal inline fun transform(src: Bitmap, reuse: Boolean = false, fn: (Int) -> Int): Bitmap {
        val row = IntArray(src.width)
        val result = if (reuse && src.isMutable) src
            else Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until src.height) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                src.getPixels(row, 0, row.size, 0, y, row.size, 1)
                for (x in row.indices) row[x] = fn(row[x])
                result.setPixels(row, 0, row.size, 0, y, row.size, 1)
            }
            return result
        } catch (failure: Throwable) {
            result.recycle()
            throw failure
        } finally {
            if (reuse && result !== src) src.recycle()
        }
    }
}
