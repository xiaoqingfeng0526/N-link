package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class ShapeColorPipeline52Test {
    private val sha="a".repeat(64)
    private val shape="R48;$sha;1;-;0,0.5,0.23,0.16;0,80,85,0,0,0,0,0"
    private val look=AesLook.former(.8f)
    private val text="LUT_3D_SIZE 2\n0 0 0\n0 0 1\n0 1 0\n0 1 1\n1 0 0\n1 0 1\n1 1 0\n1 1 1\n"
    private val digest=FinishJson.sha256(text.toByteArray())
    private val aes=com.nikonlink.app.camera.gallery.export.CubeLut.fromPlanarRgb(17,FloatArray(3*4913){ i->
            val index=i%4913
            when(i/4913){0->index%17*.55f;1->index/17%17*1f;else->index/289*.6f}/16f
        })
    private val w=288
    private val h=269
    private val frame=FrameKey(sha,w,h,6,"optics-off",PortraitHost.ANALYSIS)
    private val algorithm=PixelMasterEngine().use{it.capabilities().single{a->a.id=="face_skin_unify"}}
    private val layer=PortraitLayer(algorithm.id,algorithm.revision,algorithm.modelPackSha256,.65f,Target.MAIN_FACE)
    private fun session():PortraitHost.Session {
        val f=PortraitCore.Field(w,h)
        val region=Faces.Region(Rect(91,32,192,161),ByteArray(101*129){-1},.97f,0)
        f.patches.add(PortraitCore.Patch(region,ShortArray(101*129*3){PortraitCore.quant(13f)}))
        val catalog=PixelMasterEngine.catalog24(frame,w,h,listOf(region))
        return PortraitHost.Session(null,PixelMasterEngine.preparedField(frame,algorithm,f,catalog),frame,Outcome.READY)
    }
    private fun pixels(b:Bitmap)=IntArray(w*h).also {b.getPixels(it,0,w,0,0,w,h)}
    private fun recipe(file:File,cube:Boolean,ai:Boolean):FinishRecipe {
        val c=ColorLayer(reshape=shape,aes=look.takeIf{ai},portrait=layer)
        return FinishRecipe(color=if(cube)c.copy(source=ColorSource.CUBE,cubePath=file.absolutePath,cubeSha256=digest)else c,
            photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LUMINANCE,low=30f,high=65f,exposure=.45f))),
            export=ExportLayer(sizeMode=SizeMode.SOURCE))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun absoluteGridAndLuminanceMaskAreAppliedOnceBeforeWarp(){
        val file=File.createTempFile("shape52-",".cube")
        val raw=IntArray(w*h){i->0xff000000.toInt() or ((i%139+60) shl 16) or ((i/w%133+40) shl 8) or (i%71+22)}
        val src=Bitmap.createBitmap(raw,w,h,Bitmap.Config.ARGB_8888)
        val face=Reshape24.Face(.3f,.08f,.7f,.59f,Reshape24.Point(.42f,.23f),Reshape24.Point(.58f,.23f),
            Reshape24.Point(.5f,.31f),Reshape24.Point(.43f,.40f),Reshape24.Point(.57f,.40f),.96f)
        val mesh=Reshape24.combine(w,h,listOf(face),listOf(Reshape24.Edit(slim=80,eyes=85)),null)
        try {
            file.writeText(text)
            val results=mutableListOf<IntArray>()
            session().use { session ->
                for((cube,ai) in listOf(false to false,true to false,false to true,true to true)){
                    val r=recipe(file,cube,ai)
                    val round=FinishJson.fromJson(FinishJson.toJson(r))
                    assertEquals(r,round)
                    val runtime=if(ai)BaseColorRuntime.Prepared(null,null,{}).also{it.former=aes}else null
                    BaseColorRuntime.use(runtime){
                        val posed=session.render(src,frame.bounds,layer){}
                        assertNotEquals(src.getPixel(130,98),posed.getPixel(130,98))
                        val graded=ColorPipeline.apply(posed,r.color.copy(reshape=null,portrait=null))
                        val masked=LocalDevelop.mask(graded,posed,r.photoLocal.masks)
                        val expected=ReshapeBitmap24.apply(masked,mesh)
                        val preview=ShapeRender48.apply(src,mesh,session,r){}
                        assertArrayEquals(pixels(expected),pixels(preview))
                        val full=IntArray(w*h)
                        val row=ReshapeRows31(mesh,w,h,96)
                        val read=row.portraitReader({},ShapeRender48.stripes(session,r,w,h){}){top,end,buf,offset->
                            raw.copyInto(buf,offset,top*w,end*w)
                        }
                        row.run(row.scratchBytes,{},read){top,data->data.copyInto(full,top*w)}
                        assertArrayEquals(pixels(expected),full)
                        assertTrue(results.none{it.contentEquals(full)})
                        results.add(full)
                        // Exercise the social JPEG encoder separately from the pixel-exact
                        // pre-encode assertion. The source JNI writer runs on ARM only.
                        val stream=java.io.ByteArrayOutputStream()
                        assertTrue(preview.compress(Bitmap.CompressFormat.JPEG,r.export.jpegQuality,stream))
                        val bytes=stream.toByteArray()
                        ReshapeJpeg31.checkSdrHeader(java.io.DataInputStream(bytes.inputStream()))
                        val jpeg=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
                        try {
                            assertEquals(w,jpeg.width)
                            assertEquals(h,jpeg.height)
                            val actual=pixels(jpeg)
                            val mae=actual.indices.sumOf { i ->
                                val a=actual[i]
                                val b=full[i]
                                kotlin.math.abs((a and 255)-(b and 255))+
                                    kotlin.math.abs(((a shr 8) and 255)-((b shr 8) and 255))+
                                    kotlin.math.abs(((a shr 16) and 255)-((b shr 16) and 255))
                            }/(3.0*w*h)
                            assertTrue("JPEG MAE $mae",mae < 8.0)
                        } finally { jpeg.recycle() }
                        assertArrayEquals(raw,pixels(src))
                        listOf(preview,expected,masked,graded,posed).distinct().filter{it!==src}.forEach{it.recycle()}
                    }
                }
            }
        }finally{src.recycle();file.delete()}
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun protectedGradeUsesPreWarpRetouchAndCompleteOriginalRows(){
        val file=File.createTempFile("combo53-",".cube")
        val effect=SkinProtection(1f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,sha,listOf(0))
        val regions=listOf(
            Faces.Region(Rect(91,32,192,161),ByteArray(101*129){-1},.97f,0),
            Faces.Region(Rect(208,16,268,128),ByteArray(60*112){-1},.91f,1))
        fun skin(rows:Boolean)=SkinGrade44.fromRegions53(android.net.Uri.EMPTY,frame,
            PortraitHost.exportModelGeneration12(),w,h,regions,java.util.BitSet(),effect,
            com.nikonlink.portrait.api.CancelSignal{false},rows)
        val face=Reshape24.Face(.3f,.08f,.7f,.59f,Reshape24.Point(.42f,.23f),Reshape24.Point(.58f,.23f),
            Reshape24.Point(.5f,.31f),Reshape24.Point(.43f,.40f),Reshape24.Point(.57f,.40f),.96f)
        val mesh=Reshape24.combine(w,h,listOf(face),listOf(Reshape24.Edit(slim=80,eyes=85)),null)
        val raw=IntArray(w*h){i->0xffab7042.toInt()+((i%41) shl 8)}
        val src=Bitmap.createBitmap(raw,w,h,Bitmap.Config.ARGB_8888)
        try {
            file.writeText(text)
            session().use { session ->
                for((cube,ai) in listOf(true to false,false to true,true to true)){
                    val base=recipe(file,cube,ai)
                    val r=base.copy(color=base.color.copy(skinGuard=effect))
                    assertEquals(r,FinishJson.fromJson(FinishJson.toJson(r)))
                    val preview=skin(false)
                    val source=skin(true)
                    fun prepared(s:SkinGrade44)=BaseColorRuntime.Prepared(null,null,{}).also{it.former=aes.takeIf{ai}}.also{it.skin44=s}
                    val expected=BaseColorRuntime.use(prepared(preview)){
                        val posed=session.render(src,frame.bounds,layer){}
                        val graded=ColorPipeline.apply(posed,r.color.copy(reshape=null,portrait=null))
                        assertEquals(posed.getPixel(130,98),graded.getPixel(130,98))
                        assertNotEquals(src.getPixel(130,98),graded.getPixel(130,98))
                        val control=ColorPipeline.apply(posed,base.color.copy(reshape=null,portrait=null))
                        assertEquals(control.getPixel(236,98),graded.getPixel(236,98))
                        assertNotEquals(posed.getPixel(236,98),graded.getPixel(236,98))
                        val masked=LocalDevelop.mask(graded,posed,r.photoLocal.masks)
                        val warped=ReshapeBitmap24.apply(masked,mesh)
                        val shown=ShapeRender48.apply(src,mesh,session,r){}
                        val pixels=pixels(warped)
                        assertArrayEquals(pixels,pixels(shown))
                        listOf(shown,warped,masked,control,graded,posed).distinct().filter{it!==src}.forEach{it.recycle()}
                        pixels
                    }
                    BaseColorRuntime.use(prepared(source)){
                        val full=IntArray(w*h)
                        val row=ReshapeRows31(mesh,w,h,96)
                        val op=ShapeRender48.stripes(session,r,w,h){}
                        assertThrows(IllegalStateException::class.java){source.checkCoverage53()}
                        row.runPrepared53(row.scratchBytes,{},op,{top,end,buf,offset->
                            raw.copyInto(buf,offset,top*w,end*w)
                        }){top,data->data.copyInto(full,top*w)}
                        source.checkCoverage53()
                        assertArrayEquals(expected,full)
                        assertArrayEquals(raw,pixels(src))
                    }
                }
            }
        }finally{src.recycle();file.delete()}
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nativeBeforeGradeAndShapeAtOriginalResolution(){
        val file=File.createTempFile("native54-",".cube")
        val native=PortraitLayer("textured","1",sha,1f,Target.MAIN_FACE,nativeTexture=true)
        val guard=SkinProtection(1f,SkinProtectionMode.RESTORE,Target.MAIN_FACE)
        val regions=listOf(Faces.Region(Rect(91,32,192,161),ByteArray(101*129){-1},.97f,0))
        val delta=NativePhoto.Field().apply{
            pieces.add(NativePhoto.Slice(Rect(91,32,192,161),ShortArray(101*129*3){512},0))
        }
        val face=Reshape24.Face(.3f,.08f,.7f,.59f,Reshape24.Point(.42f,.23f),Reshape24.Point(.58f,.23f),
            Reshape24.Point(.5f,.31f),Reshape24.Point(.43f,.40f),Reshape24.Point(.57f,.40f),.96f)
        val mesh=Reshape24.combine(w,h,listOf(face),listOf(Reshape24.Edit(slim=80,eyes=85)),null)
        val raw=IntArray(w*h){i->0xffab7042.toInt()+((i%41) shl 8)}
        val expected=raw.copyOf()
        for(y in 32..160)for(x in 91..191)expected[y*w+x]+=0x040404
        val src=Bitmap.createBitmap(expected,w,h,Bitmap.Config.ARGB_8888)
        try{
            file.writeText(text)
            for(protected in listOf(false,true)){
                val base=recipe(file,protected,protected)
                val r=base.copy(color=base.color.copy(portrait=native,skinGuard=guard.takeIf{protected}))
                assertTrue(ReshapeJpeg31.acceptsNative54(r))
                assertEquals(shape,ShapeRender48.validate(r))
                fun prep(rows:Boolean)=if(!protected)null else BaseColorRuntime.Prepared(null,null,{}).also{it.former=aes}.also {
                    it.skin44=SkinGrade44.fromRegions53(android.net.Uri.EMPTY,frame,
                        PortraitHost.exportModelGeneration12(),w,h,regions,java.util.BitSet(),guard,
                        com.nikonlink.portrait.api.CancelSignal{false},rows)
                }
                val reference=BaseColorRuntime.use(prep(false)){
                    val graded=ColorPipeline.apply(src,r.color.copy(reshape=null,portrait=null))
                    val masked=LocalDevelop.mask(graded,src,r.photoLocal.masks)
                    val warped=ReshapeBitmap24.apply(masked,mesh)
                    val result=pixels(warped)
                    listOf(warped,masked,graded).distinct().filter{it!==src}.forEach{it.recycle()}
                    result
                }
                for(lines in listOf(37,96)){
                    val runtime=prep(true)
                    BaseColorRuntime.use(runtime){
                        OriginalPortrait.Band(delta,false,protectedFrame=frame.takeIf{protected}).use { band ->
                            val out=IntArray(w*h)
                            val ticket=if(lines==37)r else requireNotNull(
                                AutoStudio(true,StudioSource.CURRENT,r,r.export).recipe(r,null))
                            if(lines==96)assertEquals("auto",ReshapeHistory48.decode(ShapeRender48.validate(ticket)).source)
                            // Both runs consume the same re-detected single face and the
                            // same source parameters. Never reuse another frame's mesh.
                            val op=ShapeRender48.stripes(null,ticket,w,h,band){}
                            val row=ReshapeRows31(mesh,w,h,lines)
                            row.runPrepared53(row.scratchBytes,{},op,{top,end,buf,offset->
                                raw.copyInto(buf,offset,top*w,end*w)
                            }){top,data->data.copyInto(out,top*w)}
                            runtime?.skin44?.checkCoverage53()
                            assertArrayEquals(reference,out)
                        }
                    }
                }
            }
        }finally{file.delete();src.recycle()}
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(shadows=[DetailDecoder54::class])
    fun sourceDetailReadsAnUprightPrivateJpegWithoutPublishing(){
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val file=File.createTempFile("detail54-",".jpg",context.cacheDir)
        val raw=IntArray(w*h){i->if(i/w<100)0xffb64228.toInt() else 0xff2165d1.toInt()}
        val b=Bitmap.createBitmap(raw,w,h,Bitmap.Config.ARGB_8888)
        try{
            file.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.JPEG,95,it)) }
            DetailDecoder54.encoded=file.readBytes()
            val photo=FinishPhoto(com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary(null,null,null,null,null,null),"","pair.jpeg")
            val d=FinishIo.Decoded(b,photo,null,1f,"",1280,sourceUri=android.net.Uri.parse("content://photo/1"),originalOrientation=6)
            val r=recipe(file,false,false)
            assertTrue(com.nikonlink.app.ui.processing.canShowShapeDetail54(d,r))
            assertFalse(com.nikonlink.app.ui.processing.canShowShapeDetail54(d.copy(editorOffline=true),r))
            assertFalse(com.nikonlink.app.ui.processing.canShowShapeDetail54(d,r.copy(export=ExportLayer())))
            assertThrows(IllegalArgumentException::class.java){
                EditorJpegOriginal.openStaged54(context.contentResolver,file,h,w){}
            }
            EditorJpegOriginal.openStaged54(context.contentResolver,file,w,h){}.use { reader->
                // Android may unlink an open inode. Windows tests release the handle first.
                reader.read(EditorRegionGeometry.Box(40,60,200,181),8){}.use { tile->
                    assertEquals(1,tile.plan.orientation)
                    assertTrue(android.graphics.Color.red(tile.bitmap.getPixel(30,22))>150)
                    assertTrue(android.graphics.Color.blue(tile.bitmap.getPixel(30,117))>170)
                }
            }
        }finally{DetailDecoder54.encoded=byteArrayOf();file.delete();b.recycle()}
    }

    @Test fun protectedAutoDropsPhotoIdentityAndKeepsGrade(){
        val effect=SkinProtection(.8f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,sha,listOf(1))
        val c=recipe(File("fixture.cube"),true,true).color.copy(skinGuard=effect)
        val r=FinishRecipe(color=c)
        assertEquals(shape,ShapeRender48.validate(r))
        assertThrows(IllegalArgumentException::class.java){
            ShapeRender48.validate(r.copy(color=c.copy(skinGuard=effect.copy(selectedSource="b".repeat(64)))))
        }
        for(source in listOf(StudioSource.CURRENT,StudioSource.PREVIOUS,StudioSource.FIXED)){
            val auto=AutoStudio(true,source,r,r.export).recipe(r,r)!!
            assertEquals("auto",ReshapeHistory48.decode(ShapeRender48.validate(auto)).source)
            assertEquals(c.copy(reshape=auto.color.reshape,skinGuard=effect.forAuto()),auto.color)
            assertEquals(Target.MAIN_FACE,auto.color.skinGuard!!.target)
        }
    }

    @Test fun badTableAndUnavailablePredictionFailBeforeFirstStripe(){
        val file=File.createTempFile("shape52-",".cube")
        try {
            file.writeText(text)
            val original=recipe(file,true,false)
            assertThrows(IllegalArgumentException::class.java){ShapeRender48.stripes(null,original,w,h){}}
            val r=original.copy(color=original.color.copy(portrait=null))
            ShapeRender48.stripes(null,r,w,h){}
            file.writeText(text.replace("0 0 1","1 0 1"))
            assertThrows(IllegalArgumentException::class.java){ShapeRender48.stripes(null,r,w,h){}}
            assertThrows(BaseColorUnavailable::class.java){ShapeRender48.stripes(null,r.copy(color=ColorLayer(reshape=shape,aes=look)),w,h){}}
        }finally{file.delete()}
    }

    @Test fun automaticAndManualKeepColorButNotThePhotoBinding(){
        val r=recipe(File("fixture.cube"),true,true).copy(photoLocal=PhotoLocal())
        for(source in listOf(StudioSource.FIXED,StudioSource.CURRENT,StudioSource.PREVIOUS)){
            val a=AutoStudio(true,source,r,r.export).recipe(r,r)!!
            assertEquals(r.color.copy(reshape=null),a.color.copy(reshape=null))
            assertEquals("auto",ReshapeHistory48.decode(ShapeRender48.validate(a)).source)
            assertEquals(a,FinishJson.fromJson(FinishJson.toJson(a)))
            assertEquals(r.export,a.export)
        }
        val native=PortraitLayer("textured","1",sha,.7f,Target.MAIN_FACE,nativeTexture=true)
        val guarded=r.copy(color=r.color.copy(reshape=null,portrait=native,skinGuard=SkinProtection(.6f)))
        assertNull(SkinProtection.reason(guarded))
        for(source in listOf(StudioSource.CURRENT,StudioSource.PREVIOUS,StudioSource.FIXED)){
            val job=AutoStudio(true,source,guarded,guarded.export)
            val target=job.recipe(guarded,guarded)!!
            assertEquals(guarded.color,target.color)
            assertNull(SkinProtection.reason(target))
            assertNotNull(SkinProtection.reason(job.copy(output=ExportLayer()).recipe(guarded,guarded)!!))
        }
        assertTrue(JpegStreaming.needsStrips52(1600,2400,guarded))
        assertFalse(JpegStreaming.needsStrips52(1600,2400,guarded.copy(export=ExportLayer())))
        assertNotNull(SkinProtection.reason(guarded.copy(export=ExportLayer())))
        assertNotNull(SkinProtection.reason(guarded.copy(export=guarded.export.copy(ultraHdr=true))))
        val shaped=r.copy(color=r.color.copy(portrait=native))
        assertEquals(shape,ShapeRender48.validate(shaped))
        assertThrows(IllegalArgumentException::class.java){ShapeRender48.validate(shaped.copy(export=ExportLayer()))}
        assertThrows(IllegalArgumentException::class.java){ShapeRender48.stripes(null,shaped,w,h){}}
    }
}

// Robolectric 4.16.1 returns an empty bitmap in its default region shadow.
// Decode this test JPEG and crop only the requested rectangle. Descriptor,
// dimension checks, orientation and tile coordinates stay in the production path.
@org.robolectric.annotation.Implements(android.graphics.BitmapRegionDecoder::class)
class DetailDecoder54:org.robolectric.shadows.ShadowBitmapRegionDecoder(){
    companion object { var encoded=byteArrayOf() }
    @org.robolectric.annotation.Implementation
    public override fun decodeRegion(rect:Rect,options:android.graphics.BitmapFactory.Options):Bitmap{
        val src=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(encoded,0,encoded.size,options))
        return Bitmap.createBitmap(src,rect.left,rect.top,rect.width(),rect.height()).also{
            if(it!==src)src.recycle()
        }
    }
}
