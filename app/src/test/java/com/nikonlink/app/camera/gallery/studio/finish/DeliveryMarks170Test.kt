package com.nikonlink.app.camera.gallery.studio.finish
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.nio.ByteBuffer
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeliveryMarks170Test {
    @get:Rule val d=TemporaryFolder()
    private fun np3(has:Boolean):ColorLayer {
        val buf=ByteBuffer.allocate(if(has)978 else 392)
        buf.putInt(0x4E435000).putInt(0x100).putInt(376).put(ByteArray(376))
        if(has) {
            buf.putInt(2).putInt(578).putShort(0x4930).put(ByteArray(62))
            for(i in 0..256)buf.putShort(8192)
        }
        val f=d.newFile("$has.np3")
        f.writeBytes(buf.putInt(0).array())
        return ColorLayer(ColorSource.NP3,np3=Np3Ref(f.path,FinishJson.sha256(f.readBytes()),f.name,has))
    }
    private fun cube(flat:Boolean):ColorLayer {
        val f=d.newFile("$flat.cube")
        f.writeText("LUT_3D_SIZE 2\n"+if(flat)"0.25 0.25 0.25\n".repeat(8) else
            (0..7).joinToString(""){(it and 1).toString()+" "+(it shr 1 and 1)+" "+(it shr 2)+"\n"})
        return ColorLayer(ColorSource.CUBE,cubePath=f.path,cubeSha256=FinishJson.sha256(f.readBytes()))
    }
    private fun blank(w:Int,h:Int)=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{eraseColor(0xff202020.toInt())}
    private fun read(b:Bitmap):String{
        val a=IntArray(b.width*b.height)
        b.getPixels(a,0,b.width,0,0,b.width,b.height)
        val ref=b.getPixel(b.width/2,b.height/2) and 255
        // Top quarter contains the simulation label. User marks are anchored at the bottom.
        val white=a.indices.filter{(a[it] and 255)>ref+80}
        check(ref in 29..68)
        return "$ref/"+white.count{it<b.width*b.height/4}+"/"+white.count{it>b.width*b.height*3/4}
    }
    @Test fun onlyPreviewGetsNoticesAndAllWritersRetainUserMarks(){
        val ctx=RuntimeEnvironment.getApplication()
        val io=FinishIo(ctx)
        val file=d.newFile("source.jpg")
        val baseline=blank(820,480)
        file.outputStream().use{check(baseline.compress(Bitmap.CompressFormat.JPEG,98,it))}
        baseline.recycle()
        val id=cube(false);val flat=cube(true);val curve=np3(true);val min=np3(false)
        val watermark=MarksLayer(watermark=WatermarkMark(text="USER 170",opacity=1f))
        val base=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val tests=linkedMapOf("none" to base,"idCube" to base.copy(color=id),"flatCube" to base.copy(color=flat),
            "curve" to base.copy(color=curve),"parameters" to base.copy(color=min),
            "cross" to base.copy(color=ColorLayer(crossModel=true)),"dual" to base.copy(color=id.copy(crossModel=true)),
            "local" to base.copy(color=id,photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,exposure=.05f)))),
            "user" to base.copy(marks=watermark),"both" to base.copy(color=flat,marks=watermark),
            "signature" to base.copy(color=curve,marks=MarksLayer(signature=SignatureMark("SIGN 170"))))
        for((tag,r) in tests){
            val u=Uri.fromFile(file)
            val input=io.previewSource(u,file.name,r)
            val first=io.PreviewLayers(input).use{ worker->
                val a=worker.render(r,false,true)
                read(a).also{if(a!==input.bitmap)a.recycle()}
            }
            val aux=io.preview(input,r)
            check(read(aux)==first)
            if(aux!==input.bitmap)aux.recycle()
            input.bitmap.recycle()
            val saved=io.renderJpeg(u,file.name,r,null,{warn->error(warn)},{})
            val res=BitmapFactory.decodeFile(saved.path)
            val second=read(res)
            val comment=ExifInterface(saved).getAttribute(ExifInterface.TAG_USER_COMMENT)
            println("canvas mode=$tag notice=["+r.color.notice()+"] preview=$first jpeg=$second exif=[$comment]")
            res.recycle();check(saved.canonicalFile.parentFile==ctx.cacheDir.canonicalFile&&saved.delete())
            val social=r.copy(export=r.export.copy(sizeMode=SizeMode.SOCIAL))
            val share=io.renderGalleryShare153(u,file.name,social,{error(it)},{})
            val c=BitmapFactory.decodeFile(share.path)
            val third=read(c)
            c.recycle()
            check(share.canonicalFile.parentFile==ctx.cacheDir.canonicalFile&&share.delete())
            val shelf=PublisherSafety83Test.Shelf(d.root)
            shelf.attachInfo(ctx,android.content.pm.ProviderInfo().apply{authority="media"})
            org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media",shelf)
            io.publish(u,file.name,social,null,{error(it)},{})
            check(shelf.pending==0&&shelf.published==1)
            val d0=BitmapFactory.decodeFile(shelf.output.path)
            val fourth=read(d0)
            d0.recycle()
            println("social mode=$tag share=$third publish=$fourth")
            check(third==second&&fourth==second)
            val tagged=tag!="none"&&tag!="parameters"&&tag!="user"
            check(r.color.notice().isNotEmpty()==tagged)
            check((first.split("/")[1].toInt()>0)==tagged) { "wrong preview label for "+tag }
            check(second.split("/")[1].toInt()==0) { "system notice burned into "+tag }
            check(comment?.startsWith("N-Link Studio")==true)
            check((second.split("/")[2].toInt()>0)==(r.marks!=MarksLayer()))
            if(r.marks!=MarksLayer())check(JpegStreaming.unsupported(r)!=null)
        }
    }
}
