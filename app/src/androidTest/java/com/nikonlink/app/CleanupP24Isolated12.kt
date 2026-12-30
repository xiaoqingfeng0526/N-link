package com.nikonlink.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** Only the freshly installed isolated lab ID, never the user's regular app or old p11lab Room. */
internal object CleanupP24Isolated12 {
    private val labs=setOf("com.nikonlink.app.p24masklab","com.nikonlink.app.p24turnlab")
    private fun joint21(c:Context,args:Bundle)=c.packageName=="com.nikonlink.app.p12raw42051"&&
        args.getString("joint21Scope")=="offline-fresh-joint-12"&&Build.HARDWARE=="ranchu"&&Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"

    private val h=Regex("[a-f0-9]{64}")
    private val id=Regex("content://media/external(?:_primary)?/(?:file|images/media)/([1-9][0-9]*)")
    private val allowedPrivate=Regex("(?:files/nlink-manual24-readback-[a-f0-9]{20}-(?:rotate-only|rotate-both-masks|audit-stock)\\.jpg|cache/nlink-manualmask24-[a-f0-9]{20}\\.jpg|files/nlink-gpu-fixtures/(?:r09-nasa-real24\\.jpg|aes-z8-portrait\\.NEF)|cache/nlink-sensor-graph-[0-9]+\\.ppm)")
    private val columns=arrayOf("_id","_display_name","_size","owner_package_name","generation_modified","relative_path","is_pending","mime_type")
    private data class Row(val id:Long,val name:String,val bytes:Long,val owner:String,val generation:Long,val path:String,val pending:Int,val mime:String)
    private fun row(c:Context,u:Uri):Row?=checkNotNull(c.contentResolver.query(u,columns,null,null,null)).use {
        if(!it.moveToFirst())null else Row(it.getLong(0),it.getString(1),it.getLong(2),it.getString(3),
            it.getLong(4),it.getString(5),it.getInt(6),it.getString(7)).also{_->check(!it.moveToNext())}
    }
    private fun sha(inFile:InputStream):String=inFile.use{r->
        val hash=MessageDigest.getInstance("SHA-256");val b=ByteArray(65536)
        while(true){val n=r.read(b);if(n<0)break;check(n>0);hash.update(b,0,n)}
        hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun idle(db:SQLiteDatabase):Boolean=db.rawQuery("SELECT count(*) FROM studio_jobs WHERE state IN ('queued','running')",null)
        .use{check(it.moveToFirst());it.getLong(0)==0L}
    private fun absent(c:Context,u:Uri)=try{c.contentResolver.openInputStream(u)?.use{false}?:false}
        catch(_:FileNotFoundException){true}
    fun survey(c:Context,args:Bundle,out:Bundle){
        require((c.packageName in labs||joint21(c,args))&&Build.DEVICE=="xuanyuan")
        val nonce=requireNotNull(args.getString("surveyP24Nonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val src=File(c.cacheDir,"nlink-manualmask24-"+nonce+".jpg")
        val source=Uri.fromFile(src).toString()
        val receipt=File(c.filesDir,"survey-p24-"+nonce+".json")
        check(!receipt.exists())
        val items=JSONArray()
        var noInflight=false
        SQLiteDatabase.openDatabase(c.getDatabasePath("n-link.db").absolutePath,null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db->
            noInflight=idle(db)
            db.rawQuery("SELECT ticket,state,destination,automatic FROM studio_jobs WHERE source=? ORDER BY ticket",arrayOf(source)).use { cursor->
                while(cursor.moveToNext()){
                    val ticket=cursor.getString(0);val state=cursor.getString(1)
                    val uri=cursor.getString(2);val auto=cursor.getInt(3)
                    check(ticket.startsWith("manual:render-15:"+source+":")&&auto==0)
                    val e=JSONObject().put("ticket",ticket).put("state",state).put("uri",uri)
                    items.put(e)
                    if(id.matches(uri)){
                        val u=Uri.parse(uri)
                        val r=row(c,u)
                        if(r!=null){
                            check(r.owner==c.packageName&&r.mime=="image/jpeg"&&
                                r.name.startsWith("nlink-manualmask24-"+nonce+"_finish_"))
                            e.put("owner",r.owner).put("name",r.name).put("relative",r.path)
                                .put("generation",r.generation).put("bytes",r.bytes).put("pending",r.pending)
                            if(r.pending==0){
                                val input=checkNotNull(c.contentResolver.openInputStream(u))
                                e.put("sha",sha(input))
                            }
                        }else e.put("mediaRowAbsent",true)
                    }
                }
            }
        }
        receipt.writeText(JSONObject().put("scope","p24-exact-self-owned-source-nonce").put("nonce",nonce)
            .put("source",source).put("queueIdle",noInflight).put("items",items).toString(2))
        out.putString("surveyP24Receipt",receipt.name)
    }
    fun run(c:Context,args:Bundle,out:Bundle){
        val ID=c.packageName
        val cleanAvd=ID=="com.nikonlink.app.p24turnlab"&&args.getString("mask24FreshAvdScope")=="12-s17-fresh-loopback"&&
            Build.HARDWARE=="ranchu"&&Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"
        require(ID in labs&&(Build.DEVICE=="xuanyuan"||cleanAvd)||joint21(c,args))
        val nonce=requireNotNull(args.getString("cleanupP24Nonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val pin=requireNotNull(args.getString("cleanupP24Sha")).also{require(it.matches(h))}
        val plan=File(c.filesDir,"cleanup-p24-$nonce.json")
        val receipt=File(c.filesDir,"cleanup-p24-result-$nonce.json")
        check(!receipt.exists()&&Files.isRegularFile(plan.toPath(),LinkOption.NOFOLLOW_LINKS)&&plan.length() in 2..65536&&sha(plan.inputStream())==pin)
        val config=JSONObject(plan.readText())
        check(config.getString("scope")=="p24masklab-owned-test-photos-only")
        val requested=config.getJSONArray("rows")
        check(requested.length() in 1..15)
        val seen=HashSet<String>();val all=JSONArray()
        var removed=0;var count=0L
        SQLiteDatabase.openDatabase(c.getDatabasePath("n-link.db").absolutePath,null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db->
            check(idle(db)){"p24 test export queue not idle"}
            for(i in 0 until requested.length()){
                val x=requested.getJSONObject(i)
                val key=x.getString("key");val expected=x.getString("sha");val length=x.getLong("bytes")
                require(seen.add(key)&&x.getBoolean("hostEvidenceVerified")&&expected.matches(h)&&length>=0&&(length>0||key.matches(Regex("cache/nlink-sensor-graph-[0-9]+\\.ppm"))))
                val e=JSONObject().put("key",key).put("expectedSha",expected).put("bytes",length);all.put(e)
                try{
                    check(idle(db))
                    if(id.matches(key)){
                        val u=Uri.parse(key);val r=checkNotNull(row(c,u))
                        val who=x.getString("ticket");val name=x.getString("name")
                        require(who.startsWith("manual:render-15:file:///data/user/0/$ID/cache/nlink-manualmask24-"))
                        val matched=db.rawQuery("SELECT state,automatic,destination FROM studio_jobs WHERE ticket=?",arrayOf(who)).use {
                            it.moveToFirst()&&it.getString(0)=="done"&&it.getInt(1)==0&&it.getString(2)==key&&!it.moveToNext()
                        }
                        check(matched&&r.id==id.matchEntire(key)!!.groupValues[1].toLong()&&r.name==name&&r.owner==ID&&r.pending==0&&r.mime=="image/jpeg"&&
                            r.path==x.getString("relative")&&r.generation==x.getLong("generation")&&r.bytes==length)
                        val actual=sha(checkNotNull(c.contentResolver.openInputStream(u)))
                        check(actual==expected&&row(c,u)==r&&idle(db))
                        e.put("actualSha",actual).put("owner",r.owner).put("name",r.name).put("generation",r.generation)
                        val n=c.contentResolver.delete(u,
                            "_id=? AND owner_package_name=? AND generation_modified=? AND _display_name=? AND _size=? AND is_pending=0",
                            arrayOf(r.id.toString(),r.owner,r.generation.toString(),r.name,r.bytes.toString()))
                        val noRow=row(c,u)==null;val noOpen=absent(c,u)
                        e.put("deleteCount",n).put("queryAbsent",noRow).put("openAbsent",noOpen)
                        if(n==1&&noRow&&noOpen){removed++;count+=length;e.put("status","deleted-verified")}
                        else e.put("status","not-verified")
                    }else{
                        require(key.matches(allowedPrivate))
                        val folder=if(key.startsWith("cache/"))c.cacheDir.canonicalFile else c.filesDir.canonicalFile
                        val f=File(folder,key.substringAfter('/'))
                        check(f.canonicalFile==f&&Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)&&f.length()==length)
                        val before=f.lastModified()
                        val actual=sha(f.inputStream())
                        check(actual==expected&&idle(db)&&f.length()==length&&f.lastModified()==before&&f.canonicalFile==f)
                        e.put("actualSha",actual).put("owner",ID)
                        val gone=f.delete()&&!Files.exists(f.toPath(),LinkOption.NOFOLLOW_LINKS)
                        val closed=try{f.inputStream().use{false}}catch(_:FileNotFoundException){true}
                        e.put("queryAbsent",gone).put("openAbsent",closed)
                        if(gone&&closed){removed++;count+=length;e.put("status","deleted-verified")}
                        else e.put("status","not-verified")
                    }
                }catch(x:SecurityException){e.put("status","permission-required")}
                catch(x:Exception){e.put("status","protected-failed").put("reason",x.message?.take(120))}
            }
        }
        receipt.writeText(JSONObject().put("planSHA",pin).put("owner",ID).put("rows",all)
            .put("removed",removed).put("removedBytes",count).toString(2))
        out.putString("cleanupP24Receipt",receipt.name)
    }
}
