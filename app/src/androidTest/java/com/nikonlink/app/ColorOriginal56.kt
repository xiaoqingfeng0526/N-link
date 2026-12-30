package com.nikonlink.app

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.PhotoOrientation
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/** Explicit isolated opt-in. No gallery, camera, storage permission or network. */
class ColorOriginal56:Instrumentation() {
    private var requested=false
    override fun onCreate(arguments:Bundle?){
        super.onCreate(arguments)
        requested=arguments?.getString("roi56")=="color-v1"
        start()
    }
    override fun onStart(){
        val reply=Bundle()
        try {
            check(requested&&BuildConfig.DEBUG&&targetContext.packageName=="com.nikonlink.app.p12raw42051")
            val base=File(targetContext.cacheDir,"share")
            check(base.isDirectory||base.mkdirs())
            val dir=Files.createTempDirectory(base.toPath(),"roi56-").toFile()
            try { compare(dir,reply) }
            finally {
                // Only names created inside this test's unique private directory.
                for(name in listOf("source.jpg","table.cube")){
                    val f=File(dir,name)
                    check(!f.exists()||f.delete())
                }
                check(dir.delete())
                reply.putBoolean("cleaned",true)
            }
            reply.putString("roi56","PASS")
            finish(Activity.RESULT_OK,reply)
        }catch(t:Throwable){
            reply.putString("roi56","FAIL")
            reply.putString("error",t.stackTraceToString().take(1500))
            finish(Activity.RESULT_CANCELED,reply)
        }
    }

    private fun compare(dir:File,result:Bundle){
        val ctx=targetContext
        val io=FinishIo(ctx)
        val identity=EditorProxyStore(ctx)
        val lut=File(dir,"table.cube")
        lut.bufferedWriter().use{ out->
            out.appendLine("LUT_3D_SIZE 17")
            for(b in 0..16)for(g in 0..16)for(r in 0..16){
                val rr=(r*.90f+g*.06f)/16f
                val gg=(g*.93f+b*.04f)/16f+.02f
                val bb=(b*.77f+r*.08f)/16f+.09f
                out.appendLine(listOf(rr,gg,bb).joinToString(" "))
            }
        }
        val color=ColorLayer(source=ColorSource.CUBE,cubePath=lut.path,cubeSha256=FinishJson.sha256(lut.readBytes()))
        val names=listOf(AesStyle.FLUX,AesStyle.STEP,AesStyle.HUNYUAN,AesStyle.FIRERED)
        val width=1301;val height=979
        val src=File(dir,"source.jpg")
        val uri=FileProvider.getUriForFile(ctx,ctx.packageName+".fileprovider",src)
        val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val line=IntArray(width)
        try{
            repeat(height){y->
                for(x in line.indices){
                    val r=15+x*175/width+(x/43+y/37)%39
                    val g=13+y*178/height+(y/63+3*x/43)%40
                    val b=19+(x*53/width+y*98/height)+(x*7+y*3)%41
                    line[x]=(255 shl 24)or(r shl 16)or(g shl 8)or b
                }
                bitmap.setPixels(line,0,width,0,y,width,1)
            }
            src.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.JPEG,96,it))}
        }finally{bitmap.recycle()}
        val before=AesStudent.analyses.get()
        var previousSha:String?=null
        var total=0;var errors=0;var sampledWrong=0;var rawErrors=0;var changes=0;var windows=0;var exports=0
        for(o in listOf(1,6,7,5,8,2,3,4)){
            result.putInt("startedExif",o)
            ExifInterface(src.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION,o.toString())
                saveAttributes()
            }
            val sha=PortraitHost.digest(ctx,uri){}
            previousSha?.let { old ->
                check(old!=sha)
                check(runCatching{identity.requireCurrent(uri,old){}}.exceptionOrNull() is IllegalArgumentException)
            }
            previousSha=sha
            val style=AesLook(names[(o-1)%4].wireId,.83f,.71f)
            val r=FinishRecipe(color=color.copy(aes=style),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            // Bypass persistent proxy retention. Use the actual source decoder and actual content SHA.
            val d=io.previewSource(uri,src.name,r).copy(editorSourceSha=sha)
            val w=if(o>=5)height else width;val h=if(o>=5)width else height
            try{
                check(d.sourceWidth==w&&d.sourceHeight==h&&d.originalOrientation==o&&ColorOriginal55.supported(d,r))
                identity.requireCurrent(uri,sha){}
                val raw=checkNotNull(BitmapFactory.decodeFile(src.path))
                val original=PhotoOrientation.apply(raw,o)
                if(raw!==original)raw.recycle()
                check(original.width==w&&original.height==h)
                val rawRgb=original.values()
                val count0=AesStudent.analyses.get()
                val request=ColorOriginal55.Request(uri.toString(),sha,w,h,o,r)
                val graded=request.resolve({request}){io.liveAes(d,r){}}
                val count1=AesStudent.analyses.get()
                val params=checkNotNull(io.liveAes(d,r){})
                check(count1==count0+1&&AesStudent.analyses.get()==count1)
                val reference=BaseColorRuntime.use(BaseColorRuntime.Prepared(null,params,{})){
                    ColorPipeline.apply(original,r.color)
                }
                val rgb=reference.values()
                if(reference!==original)reference.recycle()
                original.recycle()
                var localDiff=0;var rawDiff=0;var changed=0;var wrong=0;var samples=0
                val boxes=listOf(EditorRegionGeometry.Box(0,0,161,119),
                    EditorRegionGeometry.Box(177,195,458,498),
                    EditorRegionGeometry.Box(w-231,h-205,w,h),
                    EditorRegionGeometry.Box(w-171,257,w-15,543))
                EditorJpegOriginal.open(ctx.contentResolver,uri,d.originalOrientation).use { reader->
                    request.requireSource(uri.toString(),d.editorSourceSha,reader.width,reader.height,d.originalOrientation)
                    identity.requireCurrent(uri,sha){}
                    for(box in boxes)reader.read(box,8){}.use { tile->
                        check(tile.fullWidth==w&&tile.fullHeight==h&&tile.plan.orientation==o)
                        val rect=tile.plan.uprightHalo
                        val pre=tile.bitmap.values()
                        val fallback=BaseColorRuntime.use(BaseColorRuntime.Prepared(null,params,{})){
                            ColorPipeline.apply(tile.bitmap,r.color)
                        }
                        val wrongRgb=fallback.values()
                        if(fallback!==tile.bitmap)fallback.recycle()
                        graded.render(tile){}.use { output ->
                            val view=output.bitmap.values()
                            for(y in box.t until box.b)for(x in box.l until box.r){
                                val i=(y-rect.t)*rect.width+x-rect.l
                                val pos=y*w+x
                                if(pre[i]!=rawRgb[pos])rawDiff++
                                if(view[i]!=rgb[pos])localDiff++
                                if(view[i]!=wrongRgb[i])wrong++
                                if(view[i]!=pre[i])changed++
                                samples++
                            }
                        }
                        windows++
                    }
                }
                check(AesStudent.analyses.get()==count1)
                changes+=changed;total+=samples;errors+=localDiff;rawErrors+=rawDiff;sampledWrong+=wrong
                result.putString("exif"+o,"count="+samples+" rawDiff="+rawDiff+" diff="+localDiff+" wrong="+wrong+" change="+changed+" style="+style.styleId)
                check(changed>0&&wrong>0)
                // Test the normal original JPEG renderer as well. Q94 is lossy; exactness above
                // compares against the full-image pre-encoding CPU reference, never decoded JPEG.
                val out=io.renderJpeg(uri,src.name,r,null,{msg->result.putString("warning"+o,msg)},{})
                try{
                    check(out.canonicalPath.startsWith(ctx.cacheDir.canonicalPath+File.separator)&&out.canonicalFile!=src.canonicalFile)
                    val encoded=checkNotNull(BitmapFactory.decodeFile(out.path))
                    try {
                        check(encoded.width==w&&encoded.height==h)
                        val pic=encoded.values()
                        var absRgb=0L;var copyRgb=0L
                        for(i in pic.indices)for(shift in 0..16 step 8){
                            val value=pic[i] ushr shift and 255
                            absRgb+=abs(value-(rgb[i] ushr shift and 255))
                            copyRgb+=abs(value-(rawRgb[i] ushr shift and 255))
                        }
                        result.putString("q94mae"+o,"target="+absRgb/(pic.size*3.0)+" raw="+copyRgb/(pic.size*3.0))
                        check(absRgb<copyRgb)
                    }finally{encoded.recycle()}
                    exports++
                }finally{
                    if(out.canonicalPath.startsWith(ctx.cacheDir.canonicalPath+File.separator)&&out.canonicalFile!=src.canonicalFile)check(out.delete())
                }
                check(AesStudent.analyses.get()==count1)
                identity.requireCurrent(uri,sha){}
            }finally{d.bitmap.recycle()}
        }
        result.putInt("windows",windows);result.putInt("pixels",total);result.putInt("changed",changes)
        result.putInt("rawDiff",rawErrors);result.putInt("diff",errors);result.putInt("wrongOrigin",sampledWrong)
        result.putInt("exports",exports);result.putLong("studentCalls",AesStudent.analyses.get()-before)
        check(rawErrors==0&&errors==0&&windows==32&&exports==8&&AesStudent.analyses.get()-before==8L)
    }
    private fun Bitmap.values()=IntArray(width*height).also{getPixels(it,0,width,0,0,width,height)}
}
