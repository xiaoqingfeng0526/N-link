package com.nikonlink.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.MediaStore
import com.nikonlink.app.camera.gallery.studio.finish.ExportLayer
import com.nikonlink.app.camera.gallery.studio.finish.FinishIo
import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.camera.gallery.studio.finish.SizeMode
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Test-only hard exit after MediaStore visibility on the independent fresh emulator. */
internal object PublicationColdWitness16 {
    private fun sha(context:Context,uri:Uri):String {
        val md=MessageDigest.getInstance("SHA-256")
        checkNotNull(context.contentResolver.openInputStream(uri)).use{input->
            val b=ByteArray(65536)
            while(true){val n=input.read(b);if(n<0)break;check(n>0);md.update(b,0,n)}
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun durable(file:File,obj:JSONObject){
        FileOutputStream(file).use { o->o.write(obj.toString().encodeToByteArray());o.fd.sync() }
    }
    fun run(c:Context,args:Bundle,result:Bundle){
        check(c.packageName=="com.nikonlink.app.p24turnlab"&&Build.HARDWARE in setOf("ranchu","goldfish")&&
            Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"&&args.getString("mask24FreshAvdScope")=="12-s17-fresh-loopback")
        val id=requireNotNull(args.getString("coldVisible16Nonce")).also{require(it.matches(Regex("[0-9a-f]{20}")))}
        val phase=requireNotNull(args.getString("coldVisible16Phase")).also{require(it in setOf("write-stop","read-recover","cleanup"))}
        val ticket="avd-publication-seal16:"+id
        val name="nlink-seal16-"+id+".jpg"
        val photo=File(c.filesDir,name)
        val state=File(c.filesDir,"nlink-seal16-"+id+".json")
        val report=File(c.filesDir,"nlink-seal16-"+id+"-"+phase+".json")
        val retained=File(c.filesDir,"nlink-seal16-"+id+"-archived.jpg")
        val recipe=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        val io=FinishIo(c)
        if(phase=="write-stop"){
            check(!photo.exists()&&!state.exists())
            val image=Bitmap.createBitmap(384,256,Bitmap.Config.ARGB_8888)
            try{
                val pix=IntArray(384*256){i->
                    val x=i%384;val y=i/384;0xff000000.toInt() or ((x*3 and 255) shl 16) or ((y*5 and 255) shl 8) or (x+y and 255)
                }
                image.setPixels(pix,0,384,0,0,384,256)
                photo.outputStream().use{check(image.compress(Bitmap.CompressFormat.JPEG,97,it))}
            }finally{image.recycle()}
            var reserved:Uri?=null
            io.publishVersion(Uri.fromFile(photo),name,recipe,null,{}, {},ticket,
              reserve={ reserved=it;durable(state,JSONObject().put("ticket",ticket).put("uri",it.toString())
                  .put("phase","pending").put("pid",Process.myPid())) },
              milestone={m->
                 if(m=="published_ns"){
                     val uri=checkNotNull(reserved)
                     durable(state,JSONObject().put("ticket",ticket).put("uri",uri.toString()).put("phase","visible")
                         .put("pid",Process.myPid()).put("sha",sha(c,uri)))
                     // Owned emulator process, after queryable output, before reply or Room acknowledgement.
                     Process.killProcess(Process.myPid())
                     error("owned injected process exit did not happen")
                 }
              })
            error("injection not reached")
        }else{
            check(state.isFile&&!report.exists())
            val receipt=JSONObject(state.readText())
            check(receipt.getString("ticket")==ticket&&receipt.getString("phase")=="visible"&&
                receipt.getInt("pid")!=Process.myPid())
            val first=Uri.parse(receipt.getString("uri"))
            val key=first.lastPathSegment!!.toLong()
            val alias=android.content.ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"),key)
            val v=io.recoverVisiblePublishedVersion(name,recipe,ticket,alias){}
            check(v!=null&&v.lastPathSegment==key.toString()&&sha(c,v)==receipt.getString("sha"))
            val wrong=runCatching{io.recoverVisiblePublishedVersion("wrong-"+name,recipe,ticket,alias){}}
            check(wrong.isFailure)
            if(phase=="read-recover"){
                check(photo.isFile&&photo.delete()&&!photo.exists())
                val replay=io.publishVersion(Uri.fromFile(photo),name,recipe,null,{}, {},ticket,reserved=alias,
                    reserve={error("recovery wrote new output")})
                check(replay==v&&sha(c,replay)==receipt.getString("sha")&&!retained.exists())
                FileOutputStream(retained).use{out->
                    checkNotNull(c.contentResolver.openInputStream(replay)).use{it.copyTo(out)}
                    out.fd.sync()
                }
                durable(report,JSONObject().put("before",first.toString()).put("alias",alias.toString())
                    .put("after",replay.toString()).put("pid",Process.myPid()).put("priorPid",receipt.getInt("pid"))
                    .put("sha",receipt.getString("sha")).put("sourceRemoved",true).put("wrongNameRejected",true)
                    .put("oneUriNoReRender",true).put("appOnlyTest",true).put("retainedFile",retained.name)
                    .put("retainedBytes",retained.length()))
            }else{
                val approved=args.getString("coldVisible16ArchivedSha")
                check(approved==receipt.getString("sha")&&retained.isFile&&
                    MessageDigest.getInstance("SHA-256").digest(retained.readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)}==approved)
                val gone=c.contentResolver.delete(v,MediaStore.MediaColumns.OWNER_PACKAGE_NAME+"=? AND "+
                    MediaStore.MediaColumns.IS_PENDING+"=?",arrayOf(c.packageName,"0"))
                val noRow=checkNotNull(c.contentResolver.query(v,arrayOf("_id"),null,null,null)).use{!it.moveToFirst()}
                val noRead=try{c.contentResolver.openInputStream(v)?.use{false}?:false}catch(_:FileNotFoundException){true}
                check(gone==1&&noRow&&noRead)
                check(retained.delete()&&!retained.exists())
                durable(report,JSONObject().put("uri",v.toString()).put("owner",c.packageName)
                    .put("deleteCount",gone).put("queryAbsent",noRow).put("openAbsent",noRead)
                    .put("privateReadbackRemoved",true).put("hostApprovedSha",approved))
            }
            result.putString("coldVisible16Receipt",report.name)
        }
    }
}
