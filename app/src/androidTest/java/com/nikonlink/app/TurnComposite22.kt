package com.nikonlink.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.StudioJob
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** Exports only one full photo through the ordinary editor API; independent bounded reference is not an export. */
internal object TurnComposite22 {
    private const val lab="com.nikonlink.app.p12raw42051"
    private const val photoPin="15850a8d008f16801237b321bd56902f401878963abebd61dccf99bae4e71279"
    private const val cubePin="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738"
    private const val iw=6000
    private const val ih=4000
    private val radial=LocalMask(LocalMaskKind.RADIAL,start=LocalPoint(.12f,.14f),end=LocalPoint(.44f,.46f),
        exposure=1f,feather=23f)
    private val brush=LocalMask(LocalMaskKind.BRUSH,strokes=listOf(LocalStroke(listOf(LocalPoint(.66f,.64f),
        LocalPoint(.75f,.70f)),radius=.075f)),exposure=-1f,feather=22f)
    private val adjust=Adjust(brightness=.13f,contrast=-.15f,saturation=.18f,
        basic=BasicAdjust(temperature=18f,tint=-11f,exposure=.22f))
    private fun md()=MessageDigest.getInstance("SHA-256")
    private fun hex(x:ByteArray)=x.joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun sha(f:File):String= f.inputStream().use { inFile->
        val h=md();val b=ByteArray(65536)
        while(true){val n=inFile.read(b);if(n<0)break;check(n>0);h.update(b,0,n)}
        hex(h.digest())
    }
    private fun srcPin(f:File)=f.isFile&&f.length()==10182611L&&sha(f)==photoPin
    private fun ch(p:Int,s:Int)=p ushr s and 255
    private val shifts=intArrayOf(16,8,0)
    private fun code(p:BasicTone.Rgb)=0xff000000.toInt() or
        ((p.r.coerceIn(0.0,1.0)*255).roundToInt() shl 16) or
        ((p.g.coerceIn(0.0,1.0)*255).roundToInt() shl 8) or (p.b.coerceIn(0.0,1.0)*255).roundToInt()
    private fun boundNum(n:Double):Double = if(n<=.04045) n/12.92 else ((n+.055)/1.055).pow(2.4)
    private fun enc(n:Double):Double = if(n<=.0031308)n*12.92 else 1.055*n.pow(1/2.4)-.055
    private val lin=DoubleArray(256){boundNum(it/255.0).toFloat().toDouble()}
    private fun referenceEv(p:Int,a:Float,exposure:Float):Int {
        if(a==0f)return p
        val q=2.0.pow(exposure.toDouble())
        val l=BasicTone.Rgb(lin[ch(p,16)]*q,lin[ch(p,8)]*q,lin[ch(p,0)]*q)
        val y=l.luma().coerceAtLeast(1e-7)
        val g=BasicTone.gamut(l.scale(y.coerceAtMost(1.0)/y))
        fun blend(s:Int,v:Double):Double{val f=ch(p,s)/255.0;return f+a*(enc(v)-f)}
        return code(BasicTone.Rgb(blend(16,g.r),blend(8,g.g),blend(0,g.b)))
    }
    private fun decode(r:BitmapRegionDecoder,f:Rect):Bitmap{
        val x=checkNotNull(r.decodeRegion(f,BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
        }))
        check(x.width==f.width()&&x.height==f.height()&&x.colorSpace?.isSrgb==true);return x
    }
    @Suppress("DEPRECATION")
    private fun validateRegions(source:File,output:File,color:ColorLayer):JSONArray{
        val before=checkNotNull(BitmapRegionDecoder.newInstance(source.path,false))
        val after=checkNotNull(BitmapRegionDecoder.newInstance(output.path,false))
        val stock=ColorPipeline.baseTransform(color)
        val s=48
        // Includes two original coordinates around the output band boundary y=96*k.
        val places=listOf(Triple("radial",1680,1200),Triple("brush",4230,2679),Triple("outer",240,249),
            Triple("outer",560,2949),Triple("outer",4515,890),Triple("outer",5540,2950),
            Triple("transport-seam",2879,1240),Triple("transport-seam",2880,1240))
        return JSONArray().also{rows->
            try{
                for((kind,x,y) in places){
                    val l=x-s;val t=y-s;val r=x+s;val b=y+s;val side=s*2
                    val original=decode(before,Rect(l,t,r,b))
                    val expectedBase=stock(original)
                    val actual=decode(after,Rect(ih-b,l,ih-t,r))
                    try{
                        val a=IntArray(side*side);val b0=IntArray(a.size);val b1=IntArray(a.size)
                        original.getPixels(a,0,side,0,0,side,side)
                        expectedBase.getPixels(b0,0,side,0,0,side,side)
                        actual.getPixels(b1,0,side,0,0,side,side)
                        // The full-width predecessor stamp writer is independent of the candidate's cropped stamp.
                        val stamps=LocalCoverage.stamps(brush,iw,ih,t,side)
                        var mad=0L;var nullMask=0L;var nullColor=0L;var delta=0L;var count=0L;var expectedChanged=0
                        for(yy in 4 until side-4)for(xx in 4 until side-4){
                            val idx=yy*side+xx
                            val ra=LocalCoverage.shape(radial,(l+xx).toFloat()/(iw-1),(t+yy).toFloat()/(ih-1),0f)
                            val br=stamps[yy*iw+l+xx]
                            val e=referenceEv(referenceEv(b0[idx],ra,1f),br,-1f)
                            if(e!=b0[idx])expectedChanged++
                            val z=b1[xx*side+side-1-yy]
                            for(c in shifts){
                                mad+=abs(ch(z,c)-ch(e,c))
                                nullMask+=abs(ch(z,c)-ch(b0[idx],c))
                                nullColor+=abs(ch(z,c)-ch(a[idx],c))
                                delta+=ch(z,c)-ch(b0[idx],c)
                                count++
                            }
                        }
                        val mae=mad.toDouble()/count
                        val deltaColor=delta.toDouble()/count
                        val unmasked=nullMask.toDouble()/count
                        val uncolored=nullColor.toDouble()/count
                        rows.put(JSONObject().put("kind",kind).put("sourceX",x).put("sourceY",y)
                            .put("channels",count).put("stockRelativeJpegMae",mae)
                            .put("unmaskedStockMae",unmasked).put("uncoloredOriginalMae",uncolored)
                            .put("signedMaskDeltaVsColoredStock",deltaColor).put("expectedMaskPixels",expectedChanged))
                        // JPEG is lossy, so use a bounded error AND the intentionally wrong control.
                        check(mae<14.0){"JPEG/stock mismatch "+rows}
                        when(kind){
                            "radial"->check(deltaColor>12&&unmasked>mae+8&&expectedChanged>1000){"radial mismatch "+rows}
                            "brush"->check(deltaColor< -12&&unmasked>mae+8&&expectedChanged>1000){"brush mismatch "+rows}
                            "outer"->check(expectedChanged==0)
                        }
                    }finally{
                        if(expectedBase!==original)expectedBase.recycle()
                        original.recycle();actual.recycle()
                    }
                }
                check((0 until rows.length()).count{index->
                    val x=rows.getJSONObject(index)
                    x.getString("kind")=="outer"&&x.getDouble("uncoloredOriginalMae")>x.getDouble("stockRelativeJpegMae")+7
                }>=3){"photo color did not beat no-look reference in at least three independent exterior patches: "+rows}
            }finally{before.recycle();after.recycle()}
        }
    }

    suspend fun run(c:Context,store:FinishStore,args:Bundle,result:Bundle) {
        val scope=args.getString("turn22Scope")
        val offline=scope=="fresh-local-s22"&&Build.HARDWARE=="ranchu"&&Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"
        val authorizedLab=scope=="physical-owned-42051-s23"&&Build.DEVICE=="xuanyuan"&&
            Build.MODEL=="25019PNF3C"&&Build.SOC_MODEL=="SM8750"&&Build.SUPPORTED_ABIS.firstOrNull()=="arm64-v8a"
        check(c.packageName==lab&&lab=="com.nikonlink.app.p12raw42051"&&BuildConfig.DEBUG&&(offline||authorizedLab))
        val arm=args.getString("turn24Memo")
        check(arm==null||(authorizedLab&&(arm=="0"||arm=="1")))
        val nonce=checkNotNull(args.getString("turn22Nonce")).also{require(it.matches(Regex("[0-9a-f]{20}")))}
        val phase=checkNotNull(args.getString("turn22Phase"))
        check(phase in setOf("export","negative","cleanup"))
        val source=File(c.filesDir,"turn22-$nonce-original.jpg")
        val cube=File(c.filesDir,"turn22-$nonce-slay.cube")
        val out=File(c.filesDir,"turn22-$nonce-returned.jpg")
        fun record(k:String)=File(c.filesDir,"turn22-$nonce-$k.json")
        fun row(u:Uri)=checkNotNull(c.contentResolver.query(u,arrayOf("_id","volume_name","owner_package_name",
            "relative_path","_display_name","is_pending","_size","generation_modified"),null,null,null)).use{
            if(!it.moveToFirst())null else JSONObject().put("id",it.getLong(0)).put("volume",it.getString(1))
                .put("owner",it.getString(2)).put("folder",it.getString(3)).put("name",it.getString(4))
                .put("pending",it.getInt(5)).put("bytes",it.getLong(6)).put("generation",it.getLong(7)).also{_->check(!it.moveToNext())}
        }
        val full=ColorLayer(source=ColorSource.CUBE,cubePath=cube.path,cubeSha256=cubePin,adjust=adjust)
        val recipe=FinishRecipe(color=full,photoLocal=PhotoLocal(masks=listOf(radial,brush)),
            photoCrop=PhotoCrop(turns=1),export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        suspend fun request(r:FinishRecipe):StudioJob {
            val p=StudioPhoto(Uri.fromFile(source),source.name)
            val old=withContext(store.editDispatcher){store.studio.get(p.source)?.revision?:0L}
            store.exportPhoto(p,r)
            return withTimeout(95000){
                while(true){
                    val j=withContext(store.editDispatcher){
                        val e=store.studio.get(p.source)
                        if(e==null||e.revision<=old)null else store.studio.job("manual:$MANUAL_PUBLISH_EPOCH:"+p.source+":"+e.revision)
                    }
                    if(j!=null&&j.state in setOf("done","failed","blocked_base")){
                        check(j.value()==r&&j.source==p.source&&!j.automatic)
                        return@withTimeout j
                    }
                    delay(60)
                }
                error("unreachable")
            }
        }
        fun st(j:StudioJob)=JSONObject().put("ticket",j.ticket).put("state",j.state).put("uri",j.destination)
            .put("failure",j.failure).put("recipeSHA",FinishJson.fingerprintSha256(j.value()))
        @Suppress("DEPRECATION")
        fun count(j:StudioJob):Int{
            val id=hex(md().digest(j.ticket.encodeToByteArray())).take(20)
            val name=j.name.substringBeforeLast('.')+"_finish_"+id+".jpg"
            return checkNotNull(c.contentResolver.query(MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                arrayOf("_id"),"_display_name=? AND relative_path=? AND owner_package_name=?",
                arrayOf(name,"Pictures/NLinkStudio/",lab),null)).use{it.count}
        }
        check(srcPin(source)&&cube.isFile&&sha(cube)==cubePin)
        if(phase=="export"){
            check(!record(phase).exists()&&!out.exists())
            run {
                val start=android.os.SystemClock.elapsedRealtimeNanos()
                val j=if(arm=="0")OwnedPointMemo24.disableOnceForTest(source,recipe).use{request(recipe)}else request(recipe)
                val done=android.os.SystemClock.elapsedRealtimeNanos()
                val d=st(j).put("sourceSHA",sha(source)).put("lutSHA",sha(cube))
                    .put("requestStartBootNs",start).put("receiptReadyBootNs",done)
                    .put("memoDiagnosticArm",arm?:"default-auto")
                record(phase).writeText(d.toString()) // preserve real ticket even when an output check later fails
                check(j.state=="done"&&count(j)==1){"normal original-size composite did not publish "+d}
                val u=Uri.parse(j.destination)
                val q=checkNotNull(row(u))
                check(q.getString("owner")==lab&&q.getInt("pending")==0&&q.getString("folder")=="Pictures/NLinkStudio/")
                checkNotNull(c.contentResolver.openInputStream(u)).use{from->out.outputStream().use{
                    check(from.copyTo(it,131072)==q.getLong("bytes"))
                }}
                val dim=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeFile(out.path,dim)
                val ex=ExifInterface(out).getAttributeInt(ExifInterface.TAG_ORIENTATION,0)
                check(dim.outWidth==4000&&dim.outHeight==6000&&ex==1)
                d.put("width",dim.outWidth).put("height",dim.outHeight).put("orientation",ex).put("provider",q)
                    .put("sha",sha(out)).put("private",out.name)
                record(phase).writeText(d.toString())
                d.put("realOutputPixels",dim.outWidth.toLong()*dim.outHeight)
                    .put("referenceRois",validateRegions(source,out,full)).put("quality",94)
                record(phase).writeText(d.toString())
            }
        }else if(phase=="negative"){
            val ones=listOf(
                "whole-image-hs" to recipe.copy(color=full.copy(adjust=adjust.copy(basic=adjust.basic.copy(highlights=-18f,shadows=22f)))),
                "np3" to recipe.copy(color=ColorLayer(source=ColorSource.NP3,adjust=adjust)),
                "hdr" to recipe.copy(export=recipe.export.copy(ultraHdr=true)),
                "wrong-lut-sha" to recipe.copy(color=full.copy(cubeSha256="1".repeat(64))))
            val got=JSONArray()
            for((label,r) in ones){
                val j=request(r);got.put(st(j).put("case",label).put("sameSource",srcPin(source)).put("providerExactCount",count(j)))
                record(phase).writeText(JSONObject().put("cases",got).toString())
                check(j.state in setOf("failed","blocked_base")&&j.failure.isNotBlank()&&j.destination.isEmpty()&&count(j)==0){
                    "unsupported photo route unexpectedly appeared "+got
                }
            }
        }else{
            val d=JSONObject(record("export").readText())
            if(arm!=null)check(d.getString("memoDiagnosticArm")==arm)
            else {
                val report=JSONObject(record("negative").readText())
                check(report.getJSONArray("cases").length()==4)
            }
            val j=withContext(store.editDispatcher){checkNotNull(store.studio.job(d.getString("ticket")))}
            val u=Uri.parse(j.destination)
            val h=checkNotNull(args.getString("turn22HostSha"))
            check(j.state=="done"&&h==d.getString("sha")&&j.destination==d.getString("uri")&&sha(out)==h)
            val provider=checkNotNull(row(u))
            check(provider.getString("owner")==lab&&provider.getString("name")==d.getJSONObject("provider").getString("name")&&
                provider.getLong("id")==d.getJSONObject("provider").getLong("id")&&
                provider.getLong("generation")==d.getJSONObject("provider").getLong("generation"))
            val h0=md()
            checkNotNull(c.contentResolver.openInputStream(u)).use{from->
                val b0=ByteArray(65536)
                while(true){val n=from.read(b0);if(n<0)break;check(n>0);h0.update(b0,0,n)}
            }
            check(hex(h0.digest())==h)
            val n=c.contentResolver.delete(u,MediaStore.MediaColumns.OWNER_PACKAGE_NAME+"=? AND "+
                MediaStore.MediaColumns.IS_PENDING+"=? AND generation_modified=?",
                arrayOf(lab,"0",provider.getLong("generation").toString()))
            val open=try{c.contentResolver.openInputStream(u)?.use{};false}catch(_:FileNotFoundException){true}
            check(n==1&&row(u)==null&&open&&count(j)==0)
            for(f in listOf(source,out,cube))check(f.delete()&&!f.exists())
            record(phase).writeText(JSONObject().put("uri",u.toString()).put("deleteCount",n).put("queryAbsent",true)
                .put("openAbsent",open).put("archivedSha",h).put("privatePhotoSourceAbsent",true).put("privatePhotoReadbackAbsent",true)
                .put("privateLutFixtureAbsent",true).toString())
        }
        result.putString("turn22Receipt",record(phase).name)
    }
}


