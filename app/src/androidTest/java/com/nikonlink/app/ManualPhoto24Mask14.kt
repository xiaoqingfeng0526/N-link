package com.nikonlink.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** Invoke the same manual editor export entry point; no Activity or main screen involvement. */
internal object ManualPhoto24Mask14 {
    private const val sourceSha="15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279"
    private const val sourceBytes=10182611L
    private fun sha(f:File):String {
        val d=MessageDigest.getInstance("SHA-256")
        f.inputStream().use { inFile->
            val a=ByteArray(65536)
            while(true){val n=inFile.read(a);if(n<0)break;check(n>0);d.update(a,0,n)}
        }
        return d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun readBack(c:Context,u:Uri,nonce:String,label:String,row:JSONObject){
        require(u.scheme=="content"&&u.authority=="media"&&label in setOf("rotate-only","rotate-both-masks","audit-stock"))
        val cols=arrayOf("_display_name","relative_path","owner_package_name","_size","is_pending","generation_modified")
        val n=checkNotNull(c.contentResolver.query(u,cols,null,null,null)).use { x->
            check(x.moveToFirst())
            val name=x.getString(0);val path=x.getString(1);val owner=x.getString(2);val length=x.getLong(3)
            val pending=x.getInt(4);val gen=x.getLong(5)
            check(!x.moveToNext()&&owner==c.packageName&&pending==0&&length in 1024..30_000_000L)
            row.put("name",name).put("relative",path).put("owner",owner).put("generation",gen)
            length
        }
        val out=File(c.filesDir,"nlink-manual24-readback-$nonce-$label.jpg")
        check(!out.exists())
        c.contentResolver.openInputStream(u).use { inFile->
            out.outputStream().use { f->check(checkNotNull(inFile).copyTo(f)==n) }
        }
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(out.absolutePath,bounds)
        val orientation=ExifInterface(out).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
        row.put("uri",u.toString()).put("readyBootNs",SystemClock.elapsedRealtimeNanos())
            .put("width",bounds.outWidth).put("height",bounds.outHeight).put("orientation",orientation)
            .put("retainedFile",out.name).put("retainedSha",sha(out)).put("bytes",n)
    }
    fun auditFirst(c:Context,store:FinishStore,args:Bundle,result:Bundle){
        check(Build.DEVICE=="xuanyuan"&&c.packageName=="com.nikonlink.app.p24masklab")
        val nonce=requireNotNull(args.getString("mask24AuditNonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val orig=File(c.cacheDir,"nlink-manualmask24-$nonce.jpg")
        check(orig.isFile&&orig.length()==sourceBytes&&sha(orig)==sourceSha)
        val source=Uri.fromFile(orig).toString()
        val edit=checkNotNull(store.studio.get(source))
        val t="manual:$MANUAL_PUBLISH_EPOCH:$source:"+edit.revision
        val item=checkNotNull(store.studio.job(t))
        check(item.state=="done"&&item.source==source&&!item.automatic&&
            item.value().photoCrop.turns==1&&item.value().photoLocal.masks.isEmpty()&&item.value().export.sizeMode==SizeMode.SOURCE)
        val row=JSONObject().put("ticket",t).put("nonce",nonce).put("exactSourceSHA",sourceSha)
        readBack(c,Uri.parse(item.destination),nonce,"audit-stock",row)
        val receipt=File(c.filesDir,"nlink-manual24-audit-$nonce.json")
        check(!receipt.exists());receipt.writeText(row.toString(2))
        result.putString("mask24AuditReceipt",receipt.name)
    }
    fun run(c:Context,store:FinishStore,args:Bundle,result:Bundle) = runBlocking {
        val freshAvd17=((c.packageName=="com.nikonlink.app.p24turnlab"&&
            args.getString("mask24FreshAvdScope")=="12-s17-fresh-loopback")||
            (c.packageName=="com.nikonlink.app.p12raw42051"&&args.getString("joint21Scope")=="offline-fresh-joint-12"))&&
            Build.HARDWARE in setOf("ranchu","goldfish")&&Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"
        require((Build.DEVICE=="xuanyuan"||freshAvd17)&&c.packageName in setOf("com.nikonlink.app.p12raw42051","com.nikonlink.app.p24masklab","com.nikonlink.app.p24turnlab"))
        val nonce=requireNotNull(args.getString("mask24ManualNonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val fixture=File(c.filesDir,"nlink-gpu-fixtures/r09-nasa-real24.jpg")
        check(Files.isRegularFile(fixture.toPath(),LinkOption.NOFOLLOW_LINKS)&&fixture.length()==sourceBytes&&sha(fixture)==sourceSha)
        val original=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(fixture.absolutePath,original)
        check(original.outWidth==6000&&original.outHeight==4000)
        val sourceOrientation=ExifInterface(fixture).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_UNDEFINED)
        check(sourceOrientation==ExifInterface.ORIENTATION_NORMAL||sourceOrientation==ExifInterface.ORIENTATION_UNDEFINED){
            "pinned identity raster has non-identity source orientation "+sourceOrientation
        }
        val target=File(c.cacheDir,"nlink-manualmask24-$nonce.jpg")
        val receipt=File(c.filesDir,"nlink-manualmask24-$nonce.json")
        check(!target.exists()&&!receipt.exists())
        fixture.copyTo(target);check(sha(target)==sourceSha)
        val photo=StudioPhoto(Uri.fromFile(target),"nlink-manualmask24-$nonce.jpg")
        check(store.studio.get(photo.source)==null)
        val turns=(args.getString("mask24Turns")?.toIntOrNull()?:1).also{require(it==0||it==1)}
        val wantedWidth=if(turns==0)6000 else 4000
        val wantedHeight=if(turns==0)4000 else 6000
        val rows=JSONArray()
        val report=JSONObject().put("scope","14-15U-manual-auto-off-private24").put("nonce",nonce)
            .put("sourceSHA",sourceSha).put("sourceWidth",6000).put("sourceHeight",4000).put("inputOrientation",sourceOrientation)
            .put("rows",rows).put("mainDisplayTouched",false).put("rotationTurns",turns).put("quality",94).put("avdFunctionalOnly",freshAvd17)
        val base=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94),photoCrop=PhotoCrop(turns=turns))
        val maskA=LocalMask(LocalMaskKind.RADIAL,start=LocalPoint(.12f,.14f),
            end=LocalPoint(.44f,.46f),exposure=1.0f,feather=23f)
        val maskB=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(
            listOf(LocalPoint(.66f,.64f),LocalPoint(.75f,.70f)),radius=.075f)),exposure=-1.0f,feather=22f)
        val both=listOf("rotate-only" to base,"rotate-both-masks" to base.copy(photoLocal=PhotoLocal(masks=listOf(maskA,maskB))))
        val recipes=if(args.getString("mask24ManualPureTurnOnly")=="1")both.take(1)else both
        var complete=false
        try {
            for((label,recipe) in recipes){
                val fp=FinishJson.fingerprintSha256(recipe)
                val prior=store.studio.get(photo.source)?.revision?:-1L
                val start=SystemClock.elapsedRealtimeNanos()
                android.util.Log.i("NLinkManual24","request nonce="+nonce+" label="+label+
                    " boot="+SystemClock.elapsedRealtimeNanos()+" mono="+System.nanoTime())
                store.exportPhoto(photo,recipe)
                val row=JSONObject().put("label",label).put("recipeSHA",fp).put("requestBootNs",start)
                rows.put(row)
                val limit=SystemClock.elapsedRealtime()+65000L
                var actual=""
                while(SystemClock.elapsedRealtime()<limit){
                    val edit=store.studio.get(photo.source)
                    if(edit!=null&&edit.revision>prior){
                        val t="manual:$MANUAL_PUBLISH_EPOCH:"+photo.source+":"+edit.revision
                        val job=store.studio.job(t)
                        if(job!=null){
                            check(!job.automatic&&job.source==photo.source&&FinishJson.fingerprintSha256(job.value())==fp)
                            row.put("ticket",t).put("state",job.state)
                            check(job.state!="failed"&&job.state!="blocked_base"){job.failure}
                            if(job.state=="done"){actual=job.destination;break}
                        }
                    }
                    delay(30)
                }
                check(actual.startsWith("content://media/"))
                readBack(c,Uri.parse(actual),nonce,label,row)
                android.util.Log.i("NLinkManual24","visible nonce="+nonce+" label="+label+" uri="+actual+
                    " boot="+SystemClock.elapsedRealtimeNanos()+" mono="+System.nanoTime())
                row.put("maskKinds",JSONArray(recipe.photoLocal.masks.map{it.kind.name}))
                check(row.getInt("width")==wantedWidth&&row.getInt("height")==wantedHeight){
                    "SOURCE wanted "+wantedWidth+"x"+wantedHeight+" but MediaStore readback "+
                        row.getInt("width")+"x"+row.getInt("height")
                }
                check(row.getInt("orientation")==1)
            }
            complete=true
        }finally {
            report.put("complete",complete).put("temporarySourcePath",target.name)
            report.put("temporarySourceRemoved",complete&&target.isFile&&sha(target)==sourceSha&&target.delete())
            receipt.writeText(report.toString(2))
            result.putString("mask24ManualReport",receipt.name)
        }
    }
}