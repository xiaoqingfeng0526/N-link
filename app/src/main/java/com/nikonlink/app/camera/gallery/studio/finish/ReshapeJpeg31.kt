package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import org.nlink.portrait.NativePhoto
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.DataInputStream
import java.io.File
import java.security.MessageDigest

/** Original SDR JPEG staging for the isolated panel and the shared recipe pipeline. The caller owns the returned private JPEG until
 * publication and must delete it in finally. This does not modify the recipe queue. */
internal object ReshapeJpeg31 {
    private const val DECODE=192
    private const val MiB=1L shl 20

    private val digest52=Regex("[0-9a-f]{64}")
    /** Only the ordinary photograph CUBE and AesDistill paths have an exact full-frame
     * colour operator here. Stray builtin slider fields are inert when source is CUBE.
     * File bytes and model availability are checked when preparing the actual operator. */
    internal fun acceptsColor52(c:ColorLayer):Boolean {
        if(c.portrait?.steps?.any{it.nativeTexture}==true)return false
        val aes=c.aes
        if(aes!=null && (aes.style==null || aes.strength !in 0f..1f || aes.localStrength !in 0f..1f))return false
        // Guard compares the corrected, ungraded pixels with an actual grade.
        // An empty colour path or zero-strength Aes cannot provide that second image.
        if(c.skinGuard?.active==true && c.source!=ColorSource.CUBE && aes?.active!=true)return false
        val base=ColorLayer(reshape=c.reshape,portrait=c.portrait,aes=aes,skinGuard=c.skinGuard)
        return when(c.source){
            ColorSource.NONE -> c==base
            ColorSource.CUBE -> !c.cubePath.isNullOrBlank() && digest52.matches(c.cubeSha256) &&
                c.filterIntensity in 0f..1f && c==base.copy(source=c.source,cubePath=c.cubePath,
                    cubeSha256=c.cubeSha256,filter=c.filter,filterIntensity=c.filterIntensity)
            else -> false
        }
    }

    /** The proxy still previews the layer. Only the explicit source path can
     * export a native smoother; older stage entry points never synthesize it. */
    internal fun acceptsColor54(c:ColorLayer,size:SizeMode):Boolean {
        val layer=c.portrait
        if(layer?.nativeTexture!=true)return acceptsColor52(c)
        return size==SizeMode.SOURCE && layer.active &&
            layer.algorithm in setOf("textured","neutral_gray") &&
            layer.additional.none{it.nativeTexture} && acceptsColor52(c.copy(portrait=null))
    }

    internal fun acceptsNative54(r:FinishRecipe):Boolean {
        val layer=r.color.portrait?:return false
        if(!layer.nativeTexture || !acceptsColor54(r.color,r.export.sizeMode))return false
        val state=try{ ReshapeHistory48.decode(r.color.reshape?:return false) }
            catch(_:IllegalArgumentException){return false}
        if(state.blocked || layer.steps.any{it.selectedSource.isNotEmpty() &&
                state.source!="auto" && it.selectedSource!=state.source})return false
        return (r.color.skinGuard?.active!=true || SkinProtection.reason(r)==null) &&
            acceptsStage52(r.copy(color=r.color.copy(portrait=null)),true)
    }

    internal fun standalone52(r:FinishRecipe)=r.color.copy(reshape=null)==ColorLayer() && r.photoLocal.neutral

    internal fun acceptsStage52(r:FinishRecipe,hasOperator:Boolean):Boolean =
        (if(hasOperator)acceptsColor52(r.color) && ReshapeBitmap24.acceptsLocal(r.photoLocal) else standalone52(r)) &&
            (r.color.skinGuard?.active!=true || (r.color.reshape!=null && SkinProtection.reason(r)==null)) &&
            r.photoCrop.isIdentity && r.layout==LayoutLayer() && r.marks==MarksLayer() && r.automaticMasks.isEmpty() &&
            !r.export.ultraHdr && r.export.sizeMode==SizeMode.SOURCE && r.export.jpegQuality in 1..100

    // Reject multi-picture and gain-map containers even if a proxy lost its gain map.
    internal fun checkSdrHeader(input:DataInputStream) {
        require(input.readUnsignedShort()==0xffd8)
        var left=1 shl 20
        while(left>4) {
            require(input.readUnsignedByte()==255)
            var mark=input.readUnsignedByte()
            while(mark==255){require(--left>4);mark=input.readUnsignedByte()}
            if(mark==0xda)return
            require(mark!=0xd9 && mark!=0)
            val n=input.readUnsignedShort()-2
            require(n>=0 && n+4<=left)
            left-=n+4
            val data=ByteArray(n)
            input.readFully(data)
            if(mark==0xe1 || mark==0xe2) {
                val tag=String(data,Charsets.ISO_8859_1)
                require(!tag.startsWith("MPF\u0000") && !tag.contains("hdr-gain-map",true) &&
                    !tag.contains("hdrgm:",true) && !tag.contains("urn:iso:std:iso:ts:21496:",true) &&
                    !(tag.contains("Semantic",true) && tag.contains("GainMap",true))){"暂不支持多图或 HDR JPEG"}
            }
        }
        error("JPEG 头部过大")
    }

    private fun snapshot(context:Context,uri:android.net.Uri,src:File,checkpoint:()->Unit):String {
        val md=MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { raw ->
            src.outputStream().use { file ->
                val buf=ByteArray(128*1024)
                var size=0L
                while(true) {
                    checkpoint()
                    val n=raw.read(buf)
                    if(n<0)break
                    size+=n
                    require(n>0 && size<=128*MiB)
                    md.update(buf,0,n)
                    file.write(buf,0,n)
                }
            }
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }

    // Without an editor cache digest, first bind the visible raster to a verified
    // immutable copy. Save will independently hash the current source again.
    fun bind32(context:Context,d:FinishIo.Decoded,r:FinishRecipe,checkpoint:()->Unit):FinishIo.Decoded{
        if(d.editorSourceSha!=null)return d
        val uri=requireNotNull(d.sourceUri)
        require(!d.editorOffline&&d.rawPreview==null&&!d.rawDeveloped&&d.editorRawInfo==null)
        val tmp=File.createTempFile("shape31-bind-", ".jpg",context.cacheDir)
        try{
            val sha=snapshot(context,uri,tmp,checkpoint)
            checkpoint()
            val reference=FinishIo(context).previewSource(android.net.Uri.fromFile(tmp),d.photo.filename,r)
            try{
                checkpoint()
                require(d.sourceWidth==reference.sourceWidth && d.sourceHeight==reference.sourceHeight &&
                    d.originalOrientation==reference.originalOrientation && d.bitmap.sameAs(reference.bitmap)){
                    "当前预览与原片不一致"
                }
                return d.copy(editorSourceSha=sha)
            }finally{if(reference.bitmap!==d.bitmap)reference.bitmap.recycle()}
        }finally{tmp.delete()}
    }


    // Ordinary calls use adaptive rotation stripes and pressure checks, with no hashing
    // of intermediate pixels. A non-null instrumentation probe can force the legacy size.
    internal class Probe34(val grow:Boolean,val limitAfter:Int=Int.MAX_VALUE) {
        var calls=0
        var drops=0
        var oom=0
        var maxRows=0
        var decodedRows=0
        var copiedRows=0
        var contextRows=0
        var decodeNs=0L
        var copyNs=0L
        var hashNs=0L
        val timeline=mutableListOf<Int>()
        private val md=MessageDigest.getInstance("SHA-256")
        private val buffer=java.nio.ByteBuffer.allocate(65536)
        private val ints=buffer.asIntBuffer()
        fun update(src:IntArray,offset:Int,count:Int) {
            val begin=System.nanoTime()
            var pos=offset
            while(pos<offset+count) {
                val n=minOf(offset+count-pos,ints.capacity())
                ints.clear()
                ints.put(src,pos,n)
                md.update(buffer.array(),0,4*n)
                pos+=n
            }
            hashNs+=System.nanoTime()-begin
        }
        fun finish()=md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }

    // Keep all previous reservations including two 32-row contexts. Budget only the
    // incremental rows for three simultaneously live bitmaps: decoded, upright and crop.
    // WindowPlan15 gives each one at most 16 MiB and keeps 12 MiB plus alignment free.
    // Its unpadded decoder is deliberately NOT used; the context is still mandatory.
    internal fun rows34(w:Int,h:Int,orientation:Int,spare:Long):Int {
        if(orientation !in 5..8 || h<=DECODE || !ExportRaster.source(w,h))return DECODE
        val plan=WindowPlan15.plan(w,h,96,spare/3)?:return DECODE
        return minOf(768,DECODE+plan.rows/DECODE*DECODE)
    }

    fun stage(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,mesh:Reshape24.Mesh,
              lines:Int=96,checkpoint:()->Unit):File =
        stage34(context,input,recipe,mesh,lines,null,checkpoint)

    internal fun stage34(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,mesh:Reshape24.Mesh,
                         lines:Int,probe:Probe34?,checkpoint:()->Unit):File =
        stageInternal(context,input,recipe,mesh,lines,probe,null,checkpoint)

    /** Pre-warp operator. Input is a borrowed contiguous ARGB stripe in upright
     * source coordinates. Use absolute top for the Aes grid and mask sampling. */
    fun stagePortrait48(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,mesh:Reshape24.Mesh,
                        portrait:(pixels:IntArray,top:Int,rows:Int)->Unit,checkpoint:()->Unit):File =
        stageInternal(context,input,recipe,mesh,96,null,portrait,checkpoint)

    private class NativePass54(
        val prepare:(NativePhoto.Source)->OriginalPortrait.Band,
        val stripes:(OriginalPortrait.Band)->((IntArray,Int,Int)->Unit)
    )

    fun stageNative54(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,mesh:Reshape24.Mesh,
                      prepare:(NativePhoto.Source)->OriginalPortrait.Band,
                      stripes:(OriginalPortrait.Band)->((IntArray,Int,Int)->Unit),
                      checkpoint:()->Unit):File =
        stageInternal(context,input,recipe,mesh,96,null,null,checkpoint,NativePass54(prepare,stripes))

    /** Expand in raw JPEG coordinates so chroma upsampling has neighbouring MCUs
     * on every side, then crop before applying the exact EXIF pixel permutation. */
    internal fun paddedTile54(r:Rect,w:Int,h:Int):Rect {
        require(w in 1..65500 && h in 1..65500 && r.left in 0 until w && r.top in 0 until h &&
            r.right in (r.left+1)..w && r.bottom in (r.top+1)..h &&
            r.width()<=832 && r.height()<=832){"原片磨皮区域超出范围"}
        return Rect(maxOf(0,r.left-32),maxOf(0,r.top-32),minOf(w,r.right+32),minOf(h,r.bottom+32))
    }

    internal fun upright54(rawW:Int,rawH:Int,orientation:Int,checkpoint:()->Unit,
                           decode:(Rect)->Bitmap):NativePhoto.Source {
        require(orientation in 1..8 && ExportRaster.source(rawW,rawH))
        return NativePhoto.Upright(object:NativePhoto.Source{
            override fun width()=rawW
            override fun height()=rawH
            override fun read(r:Rect):Bitmap {
                checkpoint()
                val area=paddedTile54(r,rawW,rawH)
                val b=decode(area)
                var output:Bitmap?=null
                try {
                    checkpoint()
                    require(b.width==area.width() && b.height==area.height() &&
                        b.config==Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb==true &&
                        (Build.VERSION.SDK_INT<34 || !b.hasGainmap())){"原片磨皮瓦片尺寸或色彩不符"}
                    return Bitmap.createBitmap(b,r.left-area.left,r.top-area.top,r.width(),r.height())
                        .also{output=it}
                } finally { if(output!==b)b.recycle() }
            }
        },orientation)
    }

    @Suppress("DEPRECATION")
    private fun stageInternal(context:Context,input:FinishIo.Decoded,recipe:FinishRecipe,mesh:Reshape24.Mesh,
                              lines:Int,probe:Probe34?,portrait:((IntArray,Int,Int)->Unit)?,checkpoint:()->Unit,
                              nativePass:NativePass54?=null):File {
        if(probe!=null)check(com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14)
        val uri=requireNotNull(input.sourceUri)
        val sha=requireNotNull(input.editorSourceSha){"重开原片后再试"}
        require(!input.editorOffline && !input.rawDeveloped && input.rawPreview==null &&
            input.editorRawInfo==null && input.originalOrientation in 1..8 &&
            input.bitmap.width==mesh.refWidth && input.bitmap.height==mesh.refHeight &&
            input.bitmap.config==Bitmap.Config.ARGB_8888 && input.bitmap.colorSpace?.isSrgb==true &&
            (Build.VERSION.SDK_INT<34 || !input.bitmap.hasGainmap()))
        require(if(nativePass==null)acceptsStage52(recipe,portrait!=null) else acceptsNative54(recipe)){"塑形仅支持兼容的原尺寸 SDR JPEG 配方"}
        checkpoint()
        val w=input.sourceWidth;val h=input.sourceHeight
        val op=ReshapeRows31(mesh,w,h,lines,checkpoint)
        check(ScanlineJpeg.available)
        val src=File.createTempFile("shape31-in-", ".jpg",context.cacheDir)
        try {
            require(snapshot(context,uri,src,checkpoint)==sha){"原片发生变化，请重新分析"}
            val header=requireNotNull(src.inputStream().use{ExportRaster.jpegHeader(it)})
            require(header.baseline){"当前只支持基线 JPEG"}
            src.inputStream().buffered().use{checkSdrHeader(DataInputStream(it))}
            val exif=ExifInterface(src)
            val orientation=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,1).let{if(it==0)1 else it}
            require(input.originalOrientation==orientation)
            val swapped=orientation in 5..8
            require(header.width==(if(swapped)h else w) && header.height==(if(swapped)w else h))
            // Source, transformed and cropped strip, compressed input, codec and safety margin.
            val reserved=12L*w*(DECODE+64)+src.length()+40*MiB
            val portraitBytes=if(portrait==null && nativePass==null)0L else op.preprocessBytes52(
                recipe.color.source==ColorSource.CUBE,recipe.color.aes?.active==true,recipe.color.skinGuard?.active==true,
                nativePass!=null)
            val initialRoom=RenderMemory.remainingHeap()-reserved-portraitBytes
            require(initialRoom>=op.scratchBytes){"原片塑形内存不足"}
            val dst=File.createTempFile("shape31-out-", ".jpg",context.cacheDir)
            try {
                val decoder=requireNotNull(BitmapRegionDecoder.newInstance(src.absolutePath,false))
                try {
                    check(decoder.width==header.width && decoder.height==header.height)
                    val opts=BitmapFactory.Options().apply{
                        inPreferredConfig=Bitmap.Config.ARGB_8888
                        inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                    val native=nativePass?.let { pass ->
                        checkpoint()
                        val source=upright54(header.width,header.height,orientation,checkpoint){region->
                            requireNotNull(decoder.decodeRegion(region,opts)){"无法读取原片磨皮瓦片"}
                        }
                        require(source.width()==w && source.height()==h){"原片磨皮方向与塑形不符"}
                        pass.prepare(source)
                    }
                    native.use { band ->
                        checkpoint()
                        val operator=if(band==null)portrait else requireNotNull(nativePass).stripes(band)
                        val room=if(band==null)initialRoom else op.admitNative54(initialRoom,
                            RenderMemory.remainingHeap()-reserved-portraitBytes,band.workingBytes)
                        ScanlineJpeg.open(dst,w,h,recipe.export.jpegQuality,true).use { encoder ->
                            var limit=if(probe?.grow!=false)
                                rows34(w,h,orientation,room-op.scratchBytes) else DECODE
                            var stripe:Bitmap?=null
                            var start=-1
                            var end=-1
                            try {
                                val read:(Int,Int,IntArray,Int)->Unit={top,bottom,pixels,offset->
                                    var y=top
                                    while(y<bottom){
                                        checkpoint()
                                        if(y>=end){
                                            stripe?.recycle()
                                            stripe=null
                                            check(end<0 || end==y)
                                            start=y
                                            if(limit>DECODE && h-y>DECODE) {
                                                val heap=RenderMemory.remainingHeap()
                                                val fit=rows34(w,h,orientation,heap-reserved-portraitBytes-op.scratchBytes)
                                                val target=minOf(limit,fit)
                                                val admitted=target>DECODE && (probe==null || probe.calls<probe.limitAfter) &&
                                                    ExportPressure.gate(heap,4L*w*(target+64),0).decodeAhead
                                                if(!admitted && probe!=null)probe.drops++
                                                limit=if(admitted)target else DECODE
                                            }
                                            end=minOf(h,y+limit)
                                            val began=if(probe!=null)System.nanoTime()else 0L
                                            stripe=try {
                                                JpegStreaming.decodeUprightBand(decoder,opts,orientation,y,end,true)
                                            }catch(oom:OutOfMemoryError){
                                                // The decoder frees its intermediates; the reader has not advanced.
                                                // At most one retry, with this and all remaining requests back at 192.
                                                if(end-y<=DECODE)throw oom
                                                if(probe!=null)probe.oom++
                                                limit=DECODE
                                                end=minOf(h,y+DECODE)
                                                checkpoint()
                                                JpegStreaming.decodeUprightBand(decoder,opts,orientation,y,end,true)
                                            }
                                            if(probe!=null){
                                                probe.decodeNs+=System.nanoTime()-began
                                                probe.calls++
                                                probe.timeline.add(end-y)
                                                probe.decodedRows+=end-y
                                                probe.contextRows+=minOf(h,end+32)-maxOf(0,y-32)
                                                probe.maxRows=maxOf(probe.maxRows,end-y)
                                            }
                                        }
                                        val n=minOf(bottom,end)-y
                                        val block=requireNotNull(stripe)
                                        require(block.config==Bitmap.Config.ARGB_8888 && block.colorSpace?.isSrgb==true &&
                                            (Build.VERSION.SDK_INT<34 || !block.hasGainmap()))
                                        val pos=offset+(y-top)*w
                                        val began=if(probe!=null)System.nanoTime()else 0L
                                        block.getPixels(pixels,pos,w,0,y-start,w,n)
                                        if(probe!=null){
                                            probe.copyNs+=System.nanoTime()-began
                                            check(probe.copiedRows==y)
                                            probe.copiedRows+=n
                                            probe.update(pixels,pos,w*n)
                                        }
                                        y+=n
                                    }
                                }
                                op.runPrepared53(room,checkpoint,operator,read){_,pixels->
                                    val delay=ExportPressure.gate(RenderMemory.remainingHeap(),pixels.size*4L,0).paceMs
                                    if(delay>0)Thread.sleep(delay)
                                    checkpoint()
                                    encoder.write(pixels,pixels.size/w)
                                }
                                checkpoint()
                                encoder.finish()
                            }finally{stripe?.recycle()}
                        }
                    }
                }finally{decoder.recycle()}
                checkpoint()
                FinishJpegExif.write(dst,exif,recipe,w,h,false,true)
                checkpoint()
                val out=requireNotNull(dst.inputStream().use{ExportRaster.jpegHeader(it)})
                check(out.width==w && out.height==h)
                checkpoint()
                return dst
            } catch(t:Throwable){dst.delete();throw t}
        } finally {src.delete()}
    }
}


