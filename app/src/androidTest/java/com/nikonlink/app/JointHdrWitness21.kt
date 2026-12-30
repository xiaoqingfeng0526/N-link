package com.nikonlink.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** Joint candidate: real historical gain-mapped public source -> ordinary editor/Room export. */
internal object JointHdrWitness21 {
    private const val lab="com.nikonlink.app.p12raw42051"
    private const val approved="b3b1a2996e8123d35cb8daed1c74b4ec499d39e040b94301a916383b5168dcc5"
    private fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b)
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun countIcc(bytes:ByteArray):Int{
        check(bytes.size>4&&bytes[0]==0xff.toByte()&&bytes[1]==0xd8.toByte())
        val sig="ICC_PROFILE\u0000".encodeToByteArray()
        var at=2;var n=0
        while(at+4<bytes.size){
            check(bytes[at++]==0xff.toByte())
            val m=bytes[at++].toInt() and 255
            if(m==0xda)return n
            val length=(bytes[at].toInt() and 255)*256+(bytes[at+1].toInt() and 255)
            check(length>=2&&at+length<=bytes.size)
            if(m==0xe2&&length>=2+sig.size&&sig.indices.all{sig[it]==bytes[at+2+it]})n++
            at+=length
        }
        error("No complete primary JPEG scan")
    }
    @androidx.annotation.RequiresApi(34)
    private fun inspect(f:File):JSONObject {
        val bitmap=checkNotNull(BitmapFactory.decodeFile(f.path))
        try{
            val spec=checkNotNull(UltraHdrCodec.inspect(bitmap)){"Android could not recover a native Gainmap"}
            val source=checkNotNull(UltraHdrCodec.read(bitmap)){"HDR path could not reconstruct sRGB linear samples"}
            val scope=HdrLinearEvidence.of(source.linear)
            check(spec.width==400&&spec.height==300&&spec.mapW>0&&spec.mapH>0&&scope.overWhite>0&&scope.maximum>1.01)
            return JSONObject().put("width",spec.width).put("height",spec.height).put("mapWidth",spec.mapW)
                .put("mapHeight",spec.mapH).put("ratio",spec.ratio.toDouble()).put("extendedLinearSamples",scope.overWhite)
                .put("reconstructedLinearMax",scope.maximum).put("iccTags",countIcc(f.readBytes()))
        }finally{bitmap.recycle()}
    }
    @androidx.annotation.RequiresApi(34)
    suspend fun run(c:Context,store:FinishStore,args:Bundle,b:Bundle){
        check(c.packageName==lab&&Build.VERSION.SDK_INT>=34&&Build.HARDWARE=="ranchu"&&
            Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"&&args.getString("joint21Scope")=="offline-fresh-joint-12")
        val n=requireNotNull(args.getString("joint21HdrNonce")).also{require(it.matches(Regex("[0-9a-f]{20}")))}
        val start=File(c.filesDir,"joint21-private-hdr-source.jpg")
        val photo=File(c.cacheDir,"joint21-hdr-$n.jpg")
        val leaf=File(c.filesDir,"joint21-hdr-readback-$n.jpg")
        val report=File(c.filesDir,"joint21-hdr-$n.json")
        val pub=c.contentResolver
        if(args.getString("joint21HdrCleanup")=="1"){
            check(report.isFile&&leaf.isFile&&photo.isFile&&start.isFile)
            val m=JSONObject(report.readText())
            val u=Uri.parse(m.getString("uri"))
            val s=requireNotNull(args.getString("joint21HostHdrSha"))
            val job=withContext(store.editDispatcher){checkNotNull(store.studio.job(m.getString("ticket")))}
            check(job.state=="done"&&job.destination==u.toString()&&job.source==Uri.fromFile(photo).toString())
            check(m.getString("sha")==s&&m.getString("owner")==lab&&sha(leaf.readBytes())==s&&
                sha(checkNotNull(pub.openInputStream(u)).use{it.readBytes()})==s)
            val d=pub.delete(u,MediaStore.MediaColumns.IS_PENDING+"=? AND "+
                MediaStore.MediaColumns.OWNER_PACKAGE_NAME+"=?",arrayOf("0",lab))
            check(d==1)
            val query=checkNotNull(pub.query(u,arrayOf("_id"),null,null,null)).use{!it.moveToFirst()}
            val missing=try{pub.openInputStream(u)?.use{};false}catch(_:FileNotFoundException){true}
            check(query&&missing&&sha(start.readBytes())==approved&&sha(photo.readBytes())==approved)
            for(f in listOf(leaf,photo,start))check(f.delete()&&!f.exists())
            val out=File(c.filesDir,"joint21-hdr-cleanup-$n.json")
            out.writeText(JSONObject().put("uri",u.toString()).put("deleteCount",d).put("queryAbsent",query)
                .put("openAbsent",missing).put("privateJpegsAbsent",3).put("archivedSHA",s).toString())
            b.putString("joint21HdrReceipt",out.name)
        }else{
            check(start.isFile&&sha(start.readBytes())==approved&&!report.exists()&&!leaf.exists()&&!photo.exists())
            val src=inspect(start);check(src.getInt("iccTags")==2)
            start.copyTo(photo);check(sha(photo.readBytes())==approved)
            val original=StudioPhoto(Uri.fromFile(photo),photo.name)
            val recipe=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94,ultraHdr=true))
            store.exportPhoto(original,recipe)
            val j=withTimeout(45000L){
                while(true){
                    val found=withContext(store.editDispatcher){
                        val edit=store.studio.get(original.source)
                        edit?.let{store.studio.job("manual:$MANUAL_PUBLISH_EPOCH:"+original.source+":"+it.revision)}
                    }
                    if(found!=null&&found.state in setOf("done","failed","blocked_base"))return@withTimeout found
                    delay(55)
                }
                error("unreachable")
            }
            check(j.state=="done"&&j.destination.isNotEmpty()){ "real HDR Room "+j.state+" "+j.destination+" "+j.failure }
            val u=Uri.parse(j.destination)
            val owner=checkNotNull(pub.query(u,arrayOf("owner_package_name","is_pending","_size","relative_path"),null,null,null)).use{
                check(it.moveToFirst()); val s=it.getString(0);check(s==lab&&it.getInt(1)==0&&it.getLong(2)>1000&&
                    it.getString(3)=="Pictures/NLinkStudio/"&&!it.moveToNext());s
            }
            val pixels=checkNotNull(pub.openInputStream(u)).use{it.readBytes()}
            leaf.writeBytes(pixels)
            val digest=sha(pixels)
            val spec=inspect(leaf)
            check(spec.getInt("iccTags")==1){"New HDR output still duplicates ICC"}
            val pair=UltraHdrMpf.normalizeEncodedPair(leaf)
            check(sha(leaf.readBytes())==digest&&pair.firstBytes==pair.secondStart&&
                pair.firstBytes+pair.secondBytes==pixels.size.toLong())
            val angle=ExifInterface(leaf).getAttributeInt(ExifInterface.TAG_ORIENTATION,1);check(angle==1)
            report.writeText(JSONObject().put("uri",u.toString()).put("ticket",j.ticket).put("owner",owner)
                .put("room",j.state).put("stagedSourceSHA",approved).put("source",src).put("result",spec)
                .put("primaryBytes",pair.firstBytes).put("gainMapBytes",pair.secondBytes).put("bytes",pixels.size)
                .put("orientation",angle).put("sha",digest).put("privateCopy",leaf.name).toString())
            b.putString("joint21HdrReceipt",report.name)
        }
    }
}

