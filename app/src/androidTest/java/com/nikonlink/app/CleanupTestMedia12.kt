package com.nikonlink.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import com.nikonlink.app.camera.gallery.studio.finish.FinishJson
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Test scope only: app-owned exact completed tickets and artefacts, never gallery enumeration. */
internal object CleanupTestMedia12 {
    private const val scope="12-15U-owned-z8-photo-only"
    private val td=Regex("auto:bytes:([a-f0-9]{64})")
    private val md=Regex("content://media/external(?:_primary)?/(?:file|images/media)/([1-9][0-9]+)")
    private val sf=Regex("[0-9a-f]{64}")
    private const val originalSha="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private const val recipeSha="b548efcf414e8f8daf610d4fb16cb01a75730fcbef404cdae799634ad02feb99"
    private const val originalBytes=51232548L
    private const val expectedFixture="aes-z8-portrait.NEF"
    private val columns=arrayOf("_id","owner_package_name","relative_path","_display_name","_size",
        "mime_type","generation_modified","date_added","is_pending","width","height")
    private data class Found(val id:Long,val owner:String,val path:String,val name:String,val size:Long,
        val mime:String,val gen:Long,val t:Long,val pending:Int,val w:Int,val h:Int)
    private data class Job(val source:String,val state:String,val uri:String,val created:Long,val recipe:String,val auto:Boolean)
    private fun query(c:Context,u:Uri):Found? =
        checkNotNull(c.contentResolver.query(u,columns,null,null,null)).use {
            if(!it.moveToFirst())null else Found(it.getLong(0),it.getString(1).orEmpty(),
                it.getString(2).orEmpty(),it.getString(3).orEmpty(),it.getLong(4),it.getString(5).orEmpty(),
                it.getLong(6),it.getLong(7),it.getInt(8),it.getInt(9),it.getInt(10))
                .also { _ -> check(!it.moveToNext()) }
        }
    private fun db(c:Context)=SQLiteDatabase.openDatabase(c.getDatabasePath("n-link.db").absolutePath,null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
    private fun idle(db:SQLiteDatabase)=db.rawQuery("SELECT count(*) FROM studio_jobs WHERE state IN ('queued','running')",null)
        .use{check(it.moveToFirst());it.getLong(0)==0L}
    private fun job(db:SQLiteDatabase,t:String):Job?=db.rawQuery(
        "SELECT source,state,destination,created,recipe,automatic FROM studio_jobs WHERE ticket=?",arrayOf(t))
        .use { if(!it.moveToFirst())null else Job(it.getString(0),it.getString(1),it.getString(2),
              it.getLong(3),it.getString(4),it.getInt(5)==1).also{_->check(!it.moveToNext())} }
    private fun closedRead(c:Context,u:Uri):Boolean=try{c.contentResolver.openInputStream(u)?.use{false}?:false}
        catch(_:FileNotFoundException){true}
    private fun sha(input:InputStream):Pair<String,Long> = input.use { stream->
        val hash=MessageDigest.getInstance("SHA-256")
        val b=ByteArray(65536)
        var count=0L
        while(true){val n=stream.read(b);if(n<0)break;check(n>0);hash.update(b,0,n);count+=n}
        hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)} to count
    }
    // This cleanup-only companion runs without constructing the application worker.
    // Retain any live/queued ticket or exact URI alias referenced by another unfinished job.
    private fun noUnfinishedReference(db:SQLiteDatabase,ticket:String,id:Long):Boolean {
        val keys=listOf("external","external_primary").flatMap { volume->
            listOf("file","images/media","downloads").map { k->"content://media/"+volume+"/"+k+"/"+id }
        }
        val marks=keys.joinToString(","){"?"}
        val sql="SELECT count(*) FROM studio_jobs WHERE state<>'done' AND "+
            "(ticket=? OR source IN ("+marks+") OR destination IN ("+marks+"))"
        return db.rawQuery(sql,(listOf(ticket)+keys+keys).toTypedArray())
            .use{check(it.moveToFirst());it.getLong(0)==0L}
    }
    fun run(c:Context,args:Bundle,out:Bundle){
        require(c.packageName=="com.nikonlink.app.p12raw42051"&&Build.DEVICE=="xuanyuan")
        val mode=requireNotNull(args.getString("cleanup12")).also{require(it in setOf("survey","apply-public"))}
        val nonce=requireNotNull(args.getString("cleanup12Plan")).also{require(it.matches(Regex("[a-z0-9-]{1,40}")))}
        val pin=requireNotNull(args.getString("cleanup12Sha")).also{require(it.matches(sf))}
        val plan=File(c.filesDir,"cleanup12-plan-$nonce.json")
        val report=File(c.filesDir,"cleanup12-report-$nonce.json")
        require(!report.exists()&&Files.isRegularFile(plan.toPath(),LinkOption.NOFOLLOW_LINKS)
            && plan.length() in 2..262144 && sha(plan.inputStream()).first==pin){"untrusted plan"}
        val src=JSONObject(plan.readText())
        require(src.getString("scope")==scope)
        val todos=src.getJSONArray("rows")
        require(todos.length() in 1..80)
        val hs=HashSet<String>();val uris=HashSet<String>()
        val rows=JSONArray()
        val receipt=JSONObject().put("scope",scope).put("mode",mode).put("manifestSha",pin).put("rows",rows)
        val jr=File(c.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY)
        val journal=CaptureSourceJournal11(jr)
        var total=0;var totalBytes=0L
        db(c).use { database->
            val quiet=idle(database)
            receipt.put("idle",quiet)
            for(i in 0 until todos.length()){
                val x=todos.getJSONObject(i)
                val ticket=x.getString("ticket");val uri=x.getString("uri")
                val group=requireNotNull(td.matchEntire(ticket)).groupValues[1]
                val id=requireNotNull(md.matchEntire(uri)).groupValues[1].toLong()
                val expected=x.getString("sha");val size=x.getLong("bytes")
                require(hs.add(ticket)&&uris.add(uri)&&expected.matches(sf)&&size in 1..25000000)
                val row=JSONObject().put("ticket",ticket).put("uri",uri)
                rows.put(row)
                try {
                    val j=job(database,ticket)
                    if(j==null||j.state!="done"||j.uri!=uri||!j.auto||
                        FinishJson.fingerprintSha256(FinishJson.fromJson(JSONObject(j.recipe)))!=recipeSha){
                        row.put("status","protected-ticket-mismatch");continue
                    }
                    row.put("jobCreatedMillis",j.created).put("jobSource",j.source)
                    val known=x.optString("knownJournalUri","").takeUnless{it.isBlank()||it=="null"}
                    if(known!=null&&known!=j.source){
                        row.put("status","protected-host-source-mismatch");continue
                    }
                    val original=File(jr,"$group/origin.nef")
                    val originUri=Uri.parse(j.source)
                    val hasJournal=originUri.scheme=="file"&&originUri.path==original.path
                    if(hasJournal){
                        val record=journal.rawSnapshotEntry12(original)
                        row.put("journalVerifiedMetadata",record!=null&&record.receipt==group&&record.sha==originalSha&&
                            record.bytes==originalBytes&&record.raw&&record.queued.isFile)
                        if(known!=null&&!(record?.receipt==group&&record.sha==originalSha&&record.bytes==originalBytes&&
                                record.raw&&record.queued.isFile)){
                            row.put("status","protected-source-journal-unverified");continue
                        }
                        if(record!=null&&record.receipt==group&&record.sha==originalSha&&record.bytes==originalBytes){
                            row.put("publicOriginal",record.publicOriginal).put("originalPublication",record.destination)
                            row.put("journalDelivery",record.delivery.toString()).put("journalName",record.name)
                        }
                    }
                    if(known!=null&&!hasJournal){
                        row.put("status","protected-known-source-not-journal");continue
                    }
                    val free=noUnfinishedReference(database,ticket,id)
                    row.put("finishedTicketNoUnfinishedReference",free)
                    val u=Uri.parse(uri)
                    val found=query(c,u)
                    if(found==null){
                        row.put("status",if(closedRead(c,u))"already-absent-verified" else "protected-provider-inconsistent")
                        continue
                    }
                    row.put("owner",found.owner).put("relativePath",found.path).put("name",found.name)
                        .put("providerBytes",found.size).put("generation",found.gen).put("createdEpoch",found.t)
                        .put("pending",found.pending).put("width",found.w).put("height",found.h)
                    val planLo=src.getLong("epochMin");val planHi=src.getLong("epochMax")
                    if(found.id!=id||found.owner!=c.packageName||found.path !in setOf("Pictures/NLinkStudio/","Download/NLinkStudio/")||
                      !found.name.startsWith("G2-")||!found.name.contains("_finish_")||!found.name.endsWith(".jpg",true)||
                      found.name.contains("/")||found.pending!=0||found.w!=8280||found.h!=5520||
                      found.size!=size||found.mime!="image/jpeg"||found.t !in planLo..planHi||
                      abs(found.t*1000-j.created)>300000){
                        row.put("status","protected-media-identity");continue
                    }
                    val hashed=sha(checkNotNull(c.contentResolver.openInputStream(u)))
                    row.put("actualSha",hashed.first).put("actualBytes",hashed.second)
                    if(hashed.first!=expected||hashed.second!=size){
                        row.put("status","protected-media-digest");continue
                    }
                    if(!free){row.put("status","protected-unfinished-reference");continue}
                    if(mode=="survey"){row.put("status","verified-read-only");continue}
                    if(!noUnfinishedReference(database,ticket,id)||x.getString("deviceSource")!=j.source||
                        job(database,ticket)!=j||query(c,u)!=found||
                        !x.optBoolean("hostEvidenceVerified")||x.getLong("generation")!=found.gen||
                        x.getLong("createdEpoch")!=found.t||x.getString("name")!=found.name||
                        x.getString("relativePath")!=found.path){
                        row.put("status","protected-epoch-generation-dependency");continue
                    }
                    val deleted=c.contentResolver.delete(u,
                        "_id=? AND generation_modified=? AND owner_package_name=? AND relative_path=? AND _display_name=? AND is_pending=0",
                        arrayOf(found.id.toString(),found.gen.toString(),found.owner,found.path,found.name))
                    val empty=query(c,u)==null;val unopened=closedRead(c,u)
                    row.put("deleteCount",deleted).put("queryAbsent",empty).put("openAbsent",unopened)
                    if(deleted==1&&empty&&unopened){total++;totalBytes+=size;row.put("status","deleted-verified")}
                    else row.put("status","delete-not-verified")
                }catch(e:SecurityException){row.put("status","authorization-required")}
                 catch(e:Exception){row.put("status","provider-failed").put("exception",e.javaClass.simpleName).put("why",e.message?.take(140))}
            }
        }
        val fixture=File(c.filesDir,"nlink-gpu-fixtures/$expectedFixture")
        receipt.put("stagingCandidate",JSONObject().put("scopedPath","files/nlink-gpu-fixtures/$expectedFixture")
            .put("hostSha",originalSha).put("bytesExpected",originalBytes)
            .put("exists",Files.isRegularFile(fixture.toPath(),LinkOption.NOFOLLOW_LINKS))
            .put("status","not deleted by public lane"))
        receipt.put("verifiedDeletes",total).put("verifiedDeleteBytes",totalBytes)
        report.writeText(receipt.toString(2))
        out.putString("cleanup12Receipt",report.name)
        out.putInt("cleanup12Deletes",total)
    }
}