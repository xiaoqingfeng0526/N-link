package com.nikonlink.app

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.finish.*
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.Inflater
import org.json.JSONObject

/** Private, pinned Z8 render. No queue, Gallery, MediaStore or UI. */
internal object NefPng98 {
    private const val W=8280
    private const val H=5520
    private const val NEF_SHA="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private const val CUBE_SHA="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738"
    // y700-f6d2c5e52e15/raw62-recipe.json > recipe, without transport/queue fields.
    private const val RECIPE="""{"version":1,"color":{"source":"CUBE","filter":"NONE","filterIntensity":1,"cubePath":"/data/user/0/com.nikonlink.app.p12raw42051/files/nlink-gpu-fixtures/slay-04-film.cube","cubeSha256":"d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738","crossModel":false,"adjust":{"brightness":0,"contrast":0,"saturation":0,"basic":{"temperature":14,"tint":-9,"ev":0.18,"contrast":0,"highlights":-38,"shadows":28,"whites":0,"blacks":0,"saturation":0,"vibrance":0,"redGain":1,"greenGain":1,"blueGain":1}},"develop":{"schema":1,"smooth":true,"mixer":[[0,0,0],[0,0,0],[0,0,0],[0,0,0],[0,0,0],[16,27,-8],[0,0,0],[0,0,0]]},"aes":{"schema":1,"style":"firered_edit_v1p1","strength":0.7,"localStrength":0.85},"portrait":{"schema":1,"algorithm":"textured","revision":"pm-hf-d5d755b-yunet2023-b0-r3","models":"7c733510531cabed1a449d02618cb62b8de10a15426a17c23bdb226703a05ff8","strength":0.65,"target":"MAIN_FACE"}},"layout":{"formatId":"NONE","ratio":"ORIGINAL","tone":"LIGHT","rounded":false,"infoLevel":"STANDARD","privateParams":{}},"marks":{"exifPlate":false},"export":{"sizeMode":"SOURCE","detailMode":"STANDARD","jpegQuality":94,"stripGps":true,"stripSerial":true},"meta":{"displayName":"默认配方","fingerprint":"","createdAt":0}}"""
    private fun digest()=MessageDigest.getInstance("SHA-256")
    private fun ByteArray.hex()=joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun sha(file:File):String {
        val d=digest()
        file.inputStream().use { src ->
            val b=ByteArray(128*1024)
            while(true){val n=src.read(b);if(n<0)break;check(n>0);d.update(b,0,n)}
        }
        return d.digest().hex()
    }
    private fun fixture(f:File,expected:String) {
        check(f.parentFile.canonicalFile==f.canonicalFile.parentFile && Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))
        check(sha(f)==expected){"Fixture SHA mismatch "+f.name}
    }

    internal fun fixture129(c:Context):Pair<File,FinishRecipe>{
        val root=File(c.filesDir,"nlink-gpu-fixtures")
        val nef=File(root,"aes-z8-portrait.NEF")
        check(nef.length()==51232548L)
        fixture(nef,NEF_SHA)
        val cube=File(root,"slay-04-film.cube")
        fixture(cube,CUBE_SHA)
        val r=FinishJson.fromJson(JSONObject(RECIPE))
        check(r.color.cubePath==cube.absolutePath && r.color.cubeSha256==CUBE_SHA)
        check(r.color.aes?.active==true && r.color.portrait?.active==true)
        check(r.export.sizeMode==SizeMode.SOURCE&&!r.export.ultraHdr&&!r.export.toDownloads&&!r.export.stripCaptureMetadata)
        return nef to r.copy(export=r.export.copy(format=StillFormat129.PNG))
    }
    internal fun inspect129(cr:ContentResolver,uri:Uri,out:Bundle){
        inspect(checkNotNull(cr.openInputStream(uri)),out){
            checkNotNull(cr.openInputStream(uri)).use{ExifInterface(it)}
        }
    }

    fun run(c:Context,args:Bundle,out:Bundle) {
        check(c.packageName=="com.nikonlink.app.p12raw42051" && Build.VERSION.SDK_INT>=31)
        check(Build.MANUFACTURER.equals("LENOVO",true) && Build.DEVICE=="TB324ZC" &&
            Build.MODEL=="TB324ZC" && Build.SOC_MODEL.equals("SM8850",true))
        check(args.getString("private11")=="nef-png98")
        val variant=requireNotNull(args.getString("png98Recipe"))
        check(variant=="neutral" || variant=="complex")
        out.putString("png98Recipe",variant)
        out.putBoolean("png98Ok",false)
        val root=File(c.filesDir,"nlink-gpu-fixtures")
        val nef=File(root,"aes-z8-portrait.NEF")
        check(nef.length()==51232548L)
        fixture(nef,NEF_SHA)
        out.putString("png98SourceSha",NEF_SHA)
        val recipe=if(variant=="complex"){
            val cube=File(root,"slay-04-film.cube")
            fixture(cube,CUBE_SHA)
            FinishJson.fromJson(JSONObject(RECIPE)).also { r ->
                check(r.color.cubePath==cube.absolutePath && r.color.cubeSha256==CUBE_SHA)
                check(r.color.aes?.active==true && r.color.portrait?.active==true)
                val actual=FinishJson.toJson(r).getJSONObject("color")
                val saved=JSONObject(RECIPE).getJSONObject("color")
                fun verifyFields(a:JSONObject,b:JSONObject) {
                    val keys=b.keys()
                    while(keys.hasNext()){
                        val k=keys.next()
                        val v=a.get(k)
                        when(val expected=b.get(k)){
                            is JSONObject -> verifyFields(v as JSONObject,expected)
                            is Number -> check(kotlin.math.abs((v as Number).toDouble()-expected.toDouble())<1e-5){k}
                            is org.json.JSONArray -> {
                                val m=v as org.json.JSONArray
                                check(m.length()==expected.length())
                                for(i in 0 until m.length()){
                                    val u=m.getJSONArray(i);val z=expected.getJSONArray(i)
                                    check(u.length()==z.length())
                                    for(j in 0 until z.length())check(kotlin.math.abs(u.getDouble(j)-z.getDouble(j))<1e-5)
                                }
                            }
                            else -> check(v==expected){k}
                        }
                    }
                }
                verifyFields(actual,saved)
                out.putString("png98CubeSha",CUBE_SHA)
            }
        }else FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE))
        check(recipe.export.sizeMode==SizeMode.SOURCE && !recipe.export.ultraHdr && !recipe.export.stripCaptureMetadata)
        out.putString("png98Fingerprint",FinishJson.fingerprintSha256(recipe))
        if(args.containsKey("png99Public") || args.containsKey("png99Token")){
            require(args.getString("png99Public")=="1" && variant=="complex")
            public99(c,nef,recipe,args,out)
            return
        }
        val warnings=mutableListOf<String>()
        val cache=c.cacheDir.canonicalFile
        val occupied=checkNotNull(cache.list()).toSet()
        val writer=FinishIo(c)
        val start=SystemClock.elapsedRealtimeNanos()
        val png=writer.renderNefPng(Uri.fromFile(nef),nef.name,recipe,{warnings.add(it)}) {
            if(Thread.currentThread().isInterrupted)throw CancellationException("PNG probe interrupted")
        }
        val elapsed=SystemClock.elapsedRealtimeNanos()-start
        out.putLong("png98RenderNs",elapsed)
        out.putLong("png98ElapsedMs",elapsed/1_000_000)
        check(png.name.matches(Regex("finish-raw-graph--?[0-9]+[.]png")) && png.name !in occupied &&
            png.canonicalFile.parentFile==cache && png.parentFile.canonicalFile==cache && Files.isRegularFile(png.toPath(),LinkOption.NOFOLLOW_LINKS))
        val identity=android.system.Os.lstat(png.path)
        out.putBoolean("png98Removed",false)
        try {
            out.putLong("png98Bytes",identity.st_size)
            val read=SystemClock.elapsedRealtimeNanos()
            inspect(png,out)
            out.putLong("png98InspectNs",SystemClock.elapsedRealtimeNanos()-read)
            fixture(nef,NEF_SHA)
            out.putString("png98Warnings",warnings.joinToString("|").take(512))
            check(warnings.isEmpty()){"Unexpected PNG warning "+warnings.first().take(256)}
        }finally{
            val now=android.system.Os.lstat(png.path)
            check(now.st_dev==identity.st_dev && now.st_ino==identity.st_ino && now.st_size==identity.st_size &&
                now.st_mtime==identity.st_mtime && png.canonicalFile.parentFile==cache && png.parentFile.canonicalFile==cache &&
                Files.isRegularFile(png.toPath(),LinkOption.NOFOLLOW_LINKS))
            check(png.delete() && Files.notExists(png.toPath(),LinkOption.NOFOLLOW_LINKS))
            out.putBoolean("png98Removed",true)
        }
        out.putBoolean("png98Ok",true)
    }

    private data class Published99(val uri:Uri, val sha:String, val bytes:Long)
    private data class Visible99(val id:Long, val bytes:Long, val changed:Long, val added:Long, val volume:String)
    private const val folder99="Pictures/NLinkStudio/"

    private fun public99(c:Context,nef:File,recipe:FinishRecipe,args:Bundle,out:Bundle) {
        val token=requireNotNull(args.getString("png99Token"))
        require(token.matches(Regex("[a-f0-9]{20}")))
        val stem="G99-"+token
        val leaf=stem+"_finish_"+FinishJson.fingerprint(recipe)+".png"
        require(!recipe.export.toDownloads && recipe.export.sizeMode==SizeMode.SOURCE &&
            !recipe.export.ultraHdr && !recipe.export.stripCaptureMetadata)
        out.putString("png99Token",token)
        out.putString("png99Name",leaf)
        out.putBoolean("png98Removed",false)
        out.putBoolean("png99Removed",false)
        out.putBoolean("png99Ok",false)
        check(leaf.matches(Regex("G99-[a-f0-9]{20}_finish_[a-f0-9]{8}[.]png")))
        val cr=c.contentResolver
        val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val primary=MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun absent() {
            val query=Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,"_display_name LIKE ?")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,arrayOf(stem+"%"))
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_INCLUDE)
            }
            checkNotNull(cr.query(collection,arrayOf("_id"),query,null)).use { cursor ->
                check(!cursor.moveToFirst()){"Non-unique public probe token"}
            }
        }
        absent()
        // No media row is eligible for deletion without a same-call pending receipt.
        var verified:Published99?=null
        val writer=FinishIo(c)
        val warnings=mutableListOf<String>()
        val start=SystemClock.elapsedRealtimeNanos()
        val uri=writer.publishNefPng(Uri.fromFile(nef),stem+".NEF",recipe,{warnings.add(it)},{
            if(Thread.currentThread().isInterrupted)throw CancellationException("PNG publish interrupted")
        }) { pending,sha,bytes ->
            check(verified==null && sha.matches(Regex("[0-9a-f]{64}")) && bytes>0L)
            verified=Published99(pending,sha,bytes)
        }
        val published=SystemClock.elapsedRealtimeNanos()
        out.putString("png99Uri",uri.toString())
        val pin=checkNotNull(verified)
        check(uri==pin.uri && uri.scheme=="content" && uri.authority==MediaStore.AUTHORITY)
        val id=ContentUris.parseId(uri)
        val images=ContentUris.withAppendedId(collection,id)
        val aliases=listOf(collection,primary,MediaStore.Files.getContentUri("external"),
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))
        check(id>0L && aliases.any { uri==ContentUris.withAppendedId(it,id) })
        out.putLong("png99PublishNs",published-start)
        out.putLong("png98Bytes",pin.bytes)
        out.putString("png99PendingSha",pin.sha)
        val projection=arrayOf("_id","_display_name","relative_path","mime_type","owner_package_name",
            "is_pending","is_trashed","_size","generation_modified","generation_added","volume_name")
        fun visible(at:Uri=uri):Visible99 {
            return checkNotNull(cr.query(at,projection,null,null,null)).use { r ->
                check(r.moveToFirst() && projection.indices.none { r.isNull(it) })
                check(r.getLong(0)==id && r.getString(1)==leaf && r.getString(2)==folder99 &&
                    r.getString(3)=="image/png" && r.getString(4)==c.packageName &&
                    r.getInt(5)==0 && r.getInt(6)==0 && r.getLong(7)==pin.bytes)
                val row=Visible99(id,r.getLong(7),r.getLong(8),r.getLong(9),r.getString(10))
                check(row.volume==MediaStore.VOLUME_EXTERNAL_PRIMARY && row.added>0 &&
                    row.changed>=row.added && !r.moveToNext())
                row
            }
        }
        val original=visible()
        check(original==visible(images))
        out.putLong("png99Added",original.added)
        out.putLong("png99Changed",original.changed)
        fun input()=checkNotNull(cr.openInputStream(images))
        var primaryFailure:Throwable?=null
        try {
            // First public read ends the published-and-readable measurement, before the full audit.
            DataInputStream(input()).use { src ->
                check(src.readLong()==0x89504e470d0a1a0auL.toLong() && src.readInt()==13 &&
                    src.readInt()==0x49484452 && src.readInt()==W && src.readInt()==H)
            }
            val read=SystemClock.elapsedRealtimeNanos()
            out.putLong("png99ReadableNs",read-start)
            out.putLong("png99ReadableMs",(read-start)/1_000_000L)
            inspect(input(),out) { input().use { ExifInterface(it) } }
            out.putLong("png98InspectNs",SystemClock.elapsedRealtimeNanos()-read)
            val sameFile=pin.bytes==76_874_821L &&
                pin.sha=="743d34425e905416f8cca4b504d06f102ec17a550b98918e296cab3a57b9570e"
            val huffman=args.getString("png101Huff")=="1"
            check(File(c.cacheDir,"png-huff101").isFile==huffman)
            val same=out.getString("png98Sha")==pin.sha && (sameFile||huffman) &&
                out.getString("png98RgbSha")=="3d5e780592bd862ab7a44b0d9a26004db34baad6b8fde57998c3359fc7867a52" &&
                out.getString("png98ExifSha")=="706caf42e8d41e0d141ec69df906e5f7f56fca41ab29738378e34ce106fb2721" &&
                out.getString("png98Samples")=="23321f,455423,1d2a19,28340e,081913,c8b545,172812,5c5f49,0d1821"
            out.putBoolean("png99MatchesZ98",same && sameFile)
            out.putBoolean("png101SamePixelsAndExif",same)
            out.putString("png98Warnings",warnings.joinToString("|").take(512))
            fixture(nef,NEF_SHA)
            check(same && warnings.isEmpty()){"Z98 complex output differs or warning raised"}
        }catch(t:Throwable){
            primaryFailure=t
            throw t
        }finally{
            try {
                // Different bytes, changed generation, renamed/moved item, uncertain ownership:
                // fail closed. Never clean up by folder, stem, timestamp or a collection URI.
                check(original==visible())
                val d=digest()
                var bytes=0L
                input().use { src ->
                    val block=ByteArray(128*1024)
                    while(true){
                        val n=src.read(block)
                        if(n<0)break
                        check(n>0)
                        bytes+=n
                        check(bytes<=pin.bytes)
                        d.update(block,0,n)
                    }
                }
                val fresh=d.digest().hex()
                out.putString("png99PredeleteSha",fresh)
                check(bytes==pin.bytes && fresh==pin.sha && original==visible())
                val guard="_id=? AND _display_name=? AND relative_path=? AND mime_type=? AND owner_package_name=? "+
                    "AND is_pending=0 AND is_trashed=0 AND _size=? AND generation_modified=? AND generation_added=? AND volume_name=?"
                val terms=arrayOf(id.toString(),leaf,folder99,"image/png",c.packageName,bytes.toString(),
                    original.changed.toString(),original.added.toString(),original.volume)
                check(cr.delete(uri,guard,terms)==1){"No deletion confirmed. Do not retry without reverification."}
                checkNotNull(cr.query(uri,arrayOf("_id"),null,null,null)).use { r -> check(!r.moveToFirst()) }
                absent()
                try{
                    cr.openInputStream(uri)?.use { error("Deleted output remains readable") }
                    error("Media provider unavailable")
                }catch(_:java.io.FileNotFoundException){ /* confirmed absent */ }
                out.putBoolean("png99Removed",true)
            }catch(cleanup:Throwable) {
                val originalError=primaryFailure
                if(originalError==null)throw cleanup
                originalError.addSuppressed(cleanup)
            }
        }
        out.putBoolean("png98Removed",true)
        out.putBoolean("png98Ok",true)
        out.putBoolean("png99Ok",true)
    }

    private fun inspect(file:File,out:Bundle) =
        inspect(file.inputStream(),out){ ExifInterface(file.absolutePath) }

    private fun inspect(input:java.io.InputStream,out:Bundle,openExif:()->ExifInterface) {
        val fileSha=digest();val rgb=digest()
        val z=Inflater()
        val row=ByteArray(1+3*W)
        val samples=mutableListOf<String>()
        var rows=0;var fill=0;var ids=0
        var phase=0
        val crc=CRC32()
        try {
            DataInputStream(DigestInputStream(input.buffered(131072),fileSha)).use { src ->
                check(src.readLong()==0x89504e470d0a1a0auL.toLong())
                val bytes=ByteArray(1024*1024)
                val name=ByteArray(4)
                while(phase!=4) {
                    val n=src.readInt();check(n in 0..bytes.size)
                    src.readFully(name);src.readFully(bytes,0,n)
                    crc.reset();crc.update(name);crc.update(bytes,0,n)
                    check(src.readInt()==crc.value.toInt()){"PNG CRC"}
                    when(String(name,Charsets.US_ASCII)){
                        "IHDR" -> {
                            check(phase==0 && n==13)
                            val h=ByteBuffer.wrap(bytes)
                            check(h.int==W && h.int==H && h.int==0x08020000 && h.get().toInt()==0)
                            phase=1
                        }
                        "sRGB" -> { check(phase==1 && n==1 && bytes[0].toInt()==0);phase=2 }
                        "eXIf" -> {
                            check(phase==2 && n>=14)
                            val ex=digest();ex.update(bytes,0,n)
                            out.putString("png98ExifSha",ex.digest().hex())
                            phase=3
                        }
                        "IDAT" -> {
                            check(phase==3 && n>0 && z.needsInput() && !z.finished())
                            ids++
                            z.setInput(bytes,0,n)
                            while(!z.needsInput() && !z.finished()) {
                                val delta=z.inflate(row,fill,row.size-fill)
                                check(delta!=0 || z.finished() || z.needsInput())
                                fill+=delta
                                if(fill==row.size){
                                    check(rows<H && row[0].toInt()==1){"Invalid row/filter"}
                                    for(i in 4 until row.size)row[i]=(row[i]+row[i-3]).toByte()
                                    rgb.update(row,1,row.size-1)
                                    if(rows==0 || rows==H/2 || rows==H-1) {
                                        for(x in intArrayOf(0,W/2,W-1)) {
                                            val a=1+3*x
                                            samples+=row.copyOfRange(a,a+3).hex()
                                        }
                                    }
                                    rows++
                                    fill=0
                                }
                            }
                            check(z.remaining==0 && !z.needsDictionary())
                        }
                        "IEND" -> {
                            check(phase==3 && n==0 && ids>0 && rows==H && fill==0 && z.finished() && src.read()==-1)
                            phase=4
                        }
                        else -> error("Unexpected PNG chunk")
                    }
                }
            }
        } finally { z.end() }
        check(samples.size==9 && samples.distinct().size>=2)
        out.putString("png98Size","8280x5520")
        out.putString("png98Samples",samples.joinToString(","))
        out.putString("png98Sha",fileSha.digest().hex())
        out.putString("png98RgbSha",rgb.digest().hex())
        out.putInt("png98Rows",rows);out.putInt("png98Idats",ids)
        val e=openExif()
        check(e.getAttributeInt(ExifInterface.TAG_ORIENTATION,-1)==1)
        check(e.getAttributeInt(ExifInterface.TAG_COLOR_SPACE,-1)==1)
        check(e.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION,-1)==W &&
            e.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION,-1)==H)
        check(e.getAttribute(ExifInterface.TAG_MODEL)?.trim()=="NIKON Z 8")
        check(e.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()=="NIKKOR Z 24-120mm f/4 S")
        check(e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,-1)==200)
        check(e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)=="2023:05:12 16:36:26")
        check(e.getAttribute(ExifInterface.TAG_MAKER_NOTE)==null && e.getAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER)==null &&
            e.getAttribute(ExifInterface.TAG_LENS_SERIAL_NUMBER)==null && e.getAttribute(ExifInterface.TAG_GPS_LATITUDE)==null &&
            e.getAttribute(ExifInterface.TAG_GPS_LONGITUDE)==null && !e.hasThumbnail())
        out.putString("png98Metadata","Z8 50mm lens 24-120 ISO200 orientation1 sRGB")
    }
}
