package com.nikonlink.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/** Single diagnostic Room per invocation. No host DB, ordinary preferences or media deletion. */
internal object QueuePng129 {
    private const val LOST="Z129 injected lost reply"
    private fun ByteArray.hex()=joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun String.sha()=MessageDigest.getInstance("SHA-256").digest(toByteArray()).hex()
    private fun InputStream.sha()=use{
        val md=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(128*1024)
        while(true){
            val n=it.read(buffer)
            if(n<0)break
            check(n>0)
            md.update(buffer,0,n)
        }
        md.digest().hex()
    }
    private class Isolated(base:Context,val token:String):ContextWrapper(base){
        override fun getApplicationContext():Context=this
        override fun getSharedPreferences(name:String?,mode:Int):SharedPreferences =
            super.getSharedPreferences("q129-$token-"+name.orEmpty().sha().take(24),Context.MODE_PRIVATE)
    }
    private data class Row(val uri:Uri,val length:Long,val added:Long,val changed:Long)
    private fun row(c:Context,destination:String,leaf:String):Row{
        val cr=c.contentResolver
        val uri=Uri.parse(destination)
        val id=ContentUris.parseId(uri)
        val table=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val volume=MediaStore.VOLUME_EXTERNAL_PRIMARY
        val aliases=listOf(table,MediaStore.Images.Media.getContentUri(volume),
            MediaStore.Files.getContentUri("external"),MediaStore.Files.getContentUri(volume))
        check(id>0&&aliases.any{ContentUris.withAppendedId(it,id)==uri})
        val image=ContentUris.withAppendedId(table,id)
        val columns=arrayOf("_id","_display_name","relative_path","mime_type","owner_package_name",
            "is_pending","is_trashed","_size","generation_modified","generation_added","volume_name")
        fun one(at:Uri)=checkNotNull(cr.query(at,columns,null,null,null)).use{r->
            check(r.moveToFirst()&&columns.indices.none{r.isNull(it)})
            check(r.getLong(0)==id&&r.getString(1)==leaf&&r.getString(2)=="Pictures/NLinkStudio/"&&
                r.getString(3)=="image/png"&&r.getString(4)==c.packageName&&r.getInt(5)==0&&r.getInt(6)==0&&
                r.getLong(7)>0&&r.getLong(8)>=r.getLong(9)&&r.getLong(9)>0&&r.getString(10)==volume)
            Row(image,r.getLong(7),r.getLong(9),r.getLong(8)).also{check(!r.moveToNext())}
        }
        return one(uri).also{check(it==one(image))}
    }
    private fun count(c:Context,stem:String,expected:Uri?){
        val args=Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,"_display_name LIKE ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,arrayOf(stem+"%"))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED,MediaStore.MATCH_INCLUDE)
        }
        checkNotNull(c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,arrayOf("_id"),args,null)).use{
            if(expected==null)check(!it.moveToFirst()) else
                check(it.moveToFirst()&&it.getLong(0)==ContentUris.parseId(expected)&&!it.moveToNext())
        }
    }
    fun run(base:Context,args:Bundle,out:Bundle) {
        check(BuildConfig.DEBUG&&base.packageName=="com.nikonlink.app.p12raw42051"&&Build.VERSION.SDK_INT>=31)
        check(Build.MANUFACTURER.equals("LENOVO",true)&&Build.DEVICE=="TB324ZC"&&Build.MODEL=="TB324ZC"&&Build.SOC_MODEL.equals("SM8850",true))
        check(args.getString("private11")=="png-queue129")
        val strategy=args.getString("strategy134")
        if(strategy!=null){
            require(strategy in setOf("default","huffman","adaptive"))
            check(BuildConfig.NLINK_GPU_CANDIDATE && BuildConfig.NLINK_HTP14)
            check(listOf("png-serial102","png-huff101").none { File(base.cacheDir,it).exists() })
            out.putString("queue134Requested",strategy)
        }
        val token=requireNotNull(args.getString("token129")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val mode=requireNotNull(args.getString("mode129")).also{require(it=="normal"||it=="lost")}
        val lane=requireNotNull(args.getString("lane129")).also{require(it=="auto"||it=="manual")}
        val automatic=lane=="auto"
        val c=Isolated(base,token)
        val stem="G129-$token"
        val dbName="$stem.sqlite"
        val path=c.getDatabasePath(dbName)
        val work=File(c.cacheDir,stem)
        out.putBoolean("queue129Ok",false)
        out.putString("queue129Run","$token $lane $mode")
        out.putString("queue129Database",dbName)
        check(FinishProgress47.state.value.items.isEmpty())
        check(!path.exists()&&!File(path.path+"-wal").exists()&&!File(path.path+"-shm").exists()&&!File(path.path+"-journal").exists())
        check(!work.exists()&&work.canonicalFile.parentFile==c.cacheDir.canonicalFile)
        val (original,recipe)=NefPng98.fixture129(c)
        val inputHash=original.inputStream().sha()
        val fingerprint=FinishJson.fingerprintSha256(recipe)
        val cr=c.contentResolver
        count(c,stem,null)
        check(work.mkdir()&&Files.isDirectory(work.toPath(),LinkOption.NOFOLLOW_LINKS))
        val source=File(work,"$stem.NEF")
        check(source.createNewFile())
        original.inputStream().use{input->source.outputStream().use{sink->check(input.copyTo(sink)==original.length())}}
        check(source.inputStream().sha()==inputHash)
        val ref=Uri.fromFile(source).toString()
        out.putString("queue129Source",ref)
        out.putString("queue129InputSha",inputHash)
        out.putString("queue129Recipe",fingerprint)
        // Prevent fallback to a look in the ordinary app when opening the isolated store.
        val studioPrefs=c.getSharedPreferences("studio",Context.MODE_PRIVATE)
        check(studioPrefs.all.isEmpty())
        check(studioPrefs.edit().putString("recipe",FinishJson.toJson(recipe).toString()).commit())
        var previous:StudioJob?=null
        var prior:Row?=null
        var priorSha:String?=null
        for(attempt in 0..(if(mode=="lost")1 else 0)){
            val lose=attempt==0&&mode=="lost"
            if(attempt!=0)check(path.isFile)
            val db=Room.databaseBuilder(c,NLinkDatabase::class.java,dbName).build()
            val store=FinishStore(c,AppSettings(c)).also{it.database=db}
            val stamps=ConcurrentHashMap<String,Long>()
            val job=try{
                val dao=db.studioDao()
                val prev=previous
                val queued=if(prev==null) {
                    check(dao.next()==null)
                    dao.enqueueReceipt(ref,source.name,recipe,automatic,if(automatic)"$token:$inputHash".sha() else null)
                }else{
                    check(dao.job(prev.ticket)==prev&&prev.state=="failed"&&prev.failure==LOST)
                    dao.retry(prev.ticket)
                    checkNotNull(dao.job(prev.ticket)).also{check(it.destination==prev.destination)}
                }
                check(queued.state=="queued"&&queued.automatic==automatic&&queued.source==ref)
                check(queued.value().export.format==StillFormat129.PNG&&FinishJson.fingerprintSha256(queued.value())==fingerprint)
                out.putString("queue129Ticket",queued.ticket)
                val pin=queued.ticket.sha()
                out.putString("queue129TicketSha",pin)
                if(attempt==0)check(!Files.exists(File(c.noBackupFilesDir,
                    "nlink-visible-seals12/$pin.receipt").toPath(),LinkOption.NOFOLLOW_LINKS))
                // Observe the existing route, changing only the requested encoder for this ticket.
                val trace=if(strategy!=null && attempt==0)FinishIo(c).standaloneExportTrace(recipe).also { probe ->
                    when(strategy){
                        "adaptive" -> probe.maximum("pngAdaptive134",1)
                        "huffman" -> probe.maximum("pngHuff101",1)
                        else -> Unit
                    }
                    store.exportPerfFixture={ticket -> check(ticket==queued.ticket);probe}
                }else null
                store.exportTimingFixture={ticket,stage,time->
                    check(queued.ticket==ticket)
                    check(stamps.putIfAbsent(stage,time)==null)
                    if(lose&&stage=="published_ns")error(LOST)
                }
                val start=SystemClock.elapsedRealtimeNanos()
                store.resumeJobs()
                val done=runBlocking {
                    withTimeout(180000){
                        var latest=checkNotNull(dao.job(queued.ticket))
                        while(latest.state in listOf("queued","running")||
                              (latest.state=="done"&&!stamps.containsKey("gallery_ready_ns"))){
                            delay(25)
                            latest=checkNotNull(dao.job(queued.ticket))
                        }
                        latest
                    }
                }
                out.putString("queue129State$attempt",done.state)
                out.putString("queue129Destination$attempt",done.destination)
                out.putString("queue129Stamps$attempt",stamps.entries.sortedBy{it.value}.joinToString(","){it.key+"="+it.value})
                out.putLong("queue129Resume$attempt",start)
                if(trace!=null){
                    val counters=listOf("png98","pngSerial102","pngQueued101","pngHuff101","pngAdaptive134",
                        "pngAdaptive134Active","pngAdaptive134Declined","pngAdaptive134Budget","pngAdaptive134High",
                        "pngAdaptive134Low","pngAdaptive134Switch","pngAdaptive134Skipped","pngAdaptive134Sampled",
                        "pngAdaptive134ProbeNs","encodeQueueHigh")
                    counters.forEach { out.putLong("queue134_$it",trace.value(it)) }
                    for(key in listOf("encodeRows","encodeQueueWait","mediaCopy","mediaPendingVerify134",
                        "mediaPublish","mediaVisibleVerify129")){
                        trace.measuredNanos(key)?.let { out.putLong("queue134Ns_$key",it) }
                    }
                    check(trace.value("png98")==1L && trace.value("pngSerial102")==0L)
                    check(trace.value("pngHuff101")==if(strategy=="huffman")1L else 0L)
                    val adaptive=trace.value("pngAdaptive134Active")
                    val declined=trace.value("pngAdaptive134Declined")
                    check(adaptive+declined==if(strategy=="adaptive")1L else 0L)
                    out.putString("queue134Effective",when{
                        strategy=="huffman" -> "huffman"
                        declined>0 -> "declined-default"
                        adaptive==0L -> "default"
                        trace.value("pngAdaptive134High")==0L -> "adaptive-default-only"
                        else -> "adaptive-huffman-used"
                    })
                }
                check(done.ticket==queued.ticket&&done.source==ref&&done.recipe==queued.recipe&&dao.next()==null)
                check(if(lose)done.state=="failed"&&done.failure==LOST else done.state=="done"){done.state+" "+done.failure}
                val events=if(attempt==0)listOf("claimed_ns","render_entered_ns","encoded_with_metadata_ns",
                    "output_stream_closed_ns","sealed_pending_ns","before_visibility_gate_ns","published_ns")+
                    (if(lose)emptyList() else listOf("gallery_ready_ns"))
                else listOf("claimed_ns","recovered_already_published_ns","gallery_ready_ns")
                check(stamps.keys.toSet()==events.toSet()&&events.map(stamps::getValue).zipWithNext().all{it.first<=it.second})
                done
            }finally{
                runBlocking{store.editorScope.coroutineContext.job.cancelAndJoin()}
                db.close()
            }
            val leaf=stem+"_finish_"+job.ticket.sha().take(20)+".png"
            val visible=row(c,job.destination,leaf)
            count(c,stem,visible.uri)
            val sha=checkNotNull(cr.openInputStream(visible.uri)).sha()
            check(row(c,job.destination,leaf)==visible)
            if(attempt==1)check(visible==prior&&priorSha==sha)
            previous=job;prior=visible;priorSha=sha
            out.putString("queue129Owner",c.packageName)
            out.putString("queue129Volume",MediaStore.VOLUME_EXTERNAL_PRIMARY)
            out.putString("queue129Path","Pictures/NLinkStudio/")
            out.putString("queue129Mime","image/png")
            out.putString("queue129Name",leaf)
            out.putLong("queue129Size",visible.length)
            out.putLong("queue129Added",visible.added)
            out.putLong("queue129Changed",visible.changed)
            out.putString("queue129Sha$attempt",sha)
            out.putString("queue129Uri",visible.uri.toString())
            val recovered=FinishIo(c).recoverVisiblePublishedVersion(source.name,recipe,job.ticket,Uri.parse(job.destination)){}
            checkNotNull(recovered);check(sourceUri(recovered.toString())==sourceUri(job.destination))
        }
        val final=checkNotNull(prior)
        NefPng98.inspect129(cr,final.uri,out)
        check(out.getString("png98Sha")==priorSha)
        check(row(c,checkNotNull(previous).destination,checkNotNull(out.getString("queue129Name")))==final)
        count(c,stem,final.uri)
        check(source.inputStream().sha()==inputHash&&original.inputStream().sha()==inputHash)
        out.putBoolean("queue129Retained",true)
        out.putBoolean("queue129Ok",true)
    }
}
