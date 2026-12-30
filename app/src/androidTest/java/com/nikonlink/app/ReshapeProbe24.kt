package com.nikonlink.app

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.security.MessageDigest

/** No activity, gallery, screen or device-state access. Inputs and outputs stay in the isolated app. */
internal object ReshapeProbe24 {
    private fun hash(f:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use{src->
            val a=ByteArray(65536)
            while(true){
                val n=src.read(a)
                if(n<0)break
                md.update(a,0,n)
            }
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun run(host:Instrumentation,args:Bundle,result:Bundle){
        if(args.containsKey("shapeBody24")){
            require(args.getString("reshape24")=="body")
            BodyProbe24.run(host,args,result)
            return
        }
        val ctx=host.targetContext
        check(BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 && ctx.packageName=="com.nikonlink.app.p12raw42051")
        check(Build.MODEL=="TB324ZC" && Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true))
        val tag=checkNotNull(args.getString("reshape24"))
        require(Regex("reshape24-[0-9a-f]{12}").matches(tag))
        val src=File(ctx.filesDir,"nlink-gpu-fixtures/z24-koch.jpg")
        val pin="11c4a2ade56d69df4891d02879979572b32a1c2ba62e80bd26fad3cae244aac1"
        check(src.canonicalFile==File(ctx.filesDir.canonicalFile,"nlink-gpu-fixtures/z24-koch.jpg") && hash(src)==pin)
        val out=File(ctx.cacheDir,tag)
        check(out.canonicalFile==File(ctx.cacheDir.canonicalFile,tag) && out.mkdir())
        val log=File(out,"metrics.tsv")
        val w=1280;val h=1067
        val src4=checkNotNull(BitmapFactory.decodeFile(src.path,BitmapFactory.Options().apply{
            inSampleSize=4;inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
        }))
        check(src4.width==1800 && src4.height==1500)
        val input=try{Bitmap.createScaledBitmap(src4,w,h,true)}finally{src4.recycle()}
        fun pixels(bitmap:Bitmap)=IntArray(w*h).also{bitmap.getPixels(it,0,w,0,0,w,h)}
        fun write(name:String,bitmap:Bitmap){
            val file=File(out,name+".png")
            check(!file.exists())
            file.outputStream().buffered().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            val reread=checkNotNull(BitmapFactory.decodeFile(file.path))
            try{check(reread.width==w && reread.height==h && pixels(bitmap).contentEquals(pixels(reread)))}
            finally{reread.recycle()}
            log.appendText("png\t"+name+"\t"+hash(file)+"\n")
        }
        try{
            log.writeText("input\t$pin\t$w\t$h\n")
            write("input",input)
            val t=SystemClock.elapsedRealtimeNanos()
            val faces=ReshapeBitmap24.detect(ctx,input)
            log.appendText("detect\t"+faces.size+"\t"+(SystemClock.elapsedRealtimeNanos()-t)+"\n")
            for((i,f)in faces.withIndex()){
                log.appendText(listOf("face",i,f.left,f.top,f.right,f.bottom,f.confidence,f.eyeL.x,f.eyeL.y,
                    f.eyeR.x,f.eyeR.y,f.nose.x,f.nose.y,f.lipL.x,f.lipL.y,f.lipR.x,f.lipR.y).joinToString("\t")+"\n")
            }
            check(faces.size==6){"Expected six reliable Koch detections, got "+faces.size}
            val original=pixels(input)
            val cases=linkedMapOf("none" to Reshape24.Edit(),"slim" to Reshape24.Edit(slim=75),
                "eyes" to Reshape24.Edit(eyes=70),"chin" to Reshape24.Edit(chin=65),
                "joint" to Reshape24.Edit(slim=65,eyes=45,chin=30))
            for((name,e)in cases) {
                val start=SystemClock.elapsedRealtimeNanos()
                val mesh=Reshape24.build(w,h,faces,e)
                val image=ReshapeBitmap24.apply(input,mesh)
                try{
                    val elapsed=SystemClock.elapsedRealtimeNanos()-start
                    val changed=pixels(image)
                    var n=0;var leak=0;var other=0
                    val uv=FloatArray(2)
                    for(i in original.indices){
                        if(original[i]==changed[i])continue
                        n++
                        val u=(i%w+.5f)/w;val v=(i/w+.5f)/h
                        mesh.displacement(u,v,uv)
                        if(uv[0]==0f && uv[1]==0f)leak++
                        for(k in 1 until faces.size) {
                            val f=faces[k]
                            if(u in f.left..f.right && v in f.top..f.bottom)other++
                        }
                    }
                    log.appendText(listOf("result",name,n,leak,other,mesh.scale,mesh.peakPx,elapsed).joinToString("\t")+"\n")
                    check((if(name=="none")n==0 else n>0) && leak==0 && other==0)
                    check(original.contentEquals(pixels(input)))
                    write(name,image)
                }finally{image.recycle()}
            }
            check(hash(src)==pin)
            result.putString("reshape24",tag)
            result.putInt("reshape24Faces",faces.size)
            result.putString("reshape24Report",hash(log))
        }finally{input.recycle()}
    }
}
