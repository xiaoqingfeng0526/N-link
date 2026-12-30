package com.nikonlink.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.StudioJob
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** Only the explicitly owned fresh x86 lab. Uses the ordinary journal, Room drain, ORT
 * automatic Subject model, owned MediaStore and model-center APIs. No pretend PTP event. */
internal object EpochSealedRoom20 {
    private fun lab(c:Context)=c.packageName
    private const val sourceSha="8693391f3e81abb4d34bde63a47cba3e8eb9871380ed6e7ecbf17299ee9719e0"
    private val model=MaskModel.SUBJECT
    private const val dir="Pictures/NLinkStudio/"
    private fun hex(d:ByteArray)=d.joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun digest(v:String)=hex(MessageDigest.getInstance("SHA-256").digest(v.encodeToByteArray()))
    private fun sha(v:InputStream)=v.use{input->
        val md=MessageDigest.getInstance("SHA-256");val b=ByteArray(65536)
        while(true){val n=input.read(b);if(n<0)break;check(n>0);md.update(b,0,n)}
        hex(md.digest())
    }
    private fun write(f:File,j:JSONObject){
        FileOutputStream(f).use{out->out.write(j.toString().encodeToByteArray());out.fd.sync()}
    }
    private fun jread(f:File)=JSONObject(f.readText())
    private fun input(c:Context,u:Uri)=checkNotNull(c.contentResolver.openInputStream(u))
    private fun openAbsent(c:Context,u:Uri):Boolean=try{
        c.contentResolver.openInputStream(u)?.use{};false
    }catch(_:FileNotFoundException){true}
    @Suppress("DEPRECATION")
    private fun row(c:Context,u:Uri):JSONObject?{
        val cols=arrayOf("_id","volume_name","owner_package_name","relative_path","_display_name","mime_type","is_pending","_size")
        return checkNotNull(c.contentResolver.query(MediaStore.setIncludePending(u),cols,null,null,null)).use{cur->
            if(!cur.moveToFirst())null else JSONObject().put("id",cur.getLong(0)).put("volume",cur.getString(1))
                .put("owner",cur.getString(2)).put("folder",cur.getString(3)).put("name",cur.getString(4))
                .put("mime",cur.getString(5)).put("pending",cur.getInt(6)).put("bytes",cur.getLong(7))
                .also{check(!cur.moveToNext())}
        }
    }
    @Suppress("DEPRECATION")
    private fun exactCount(c:Context,name:String):Int=
        checkNotNull(c.contentResolver.query(MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
            arrayOf("_id"),"_display_name=? AND relative_path=? AND owner_package_name=?",
            arrayOf(name,dir,lab(c)),null)).use{it.count}

    suspend fun run(c:Context,store:FinishStore,args:Bundle,result:Bundle){
        check((c.packageName=="com.nikonlink.app.p20epochlab"||
            (c.packageName=="com.nikonlink.app.p12raw42051"&&args.getString("joint21Scope")=="offline-fresh-joint-12"))&&com.nikonlink.app.BuildConfig.DEBUG&&Build.HARDWARE=="ranchu"&&
            Build.SUPPORTED_ABIS.firstOrNull()=="x86_64"&&args.getString("epoch20Scope")=="owned-fresh-local-12")
        val nonce=requireNotNull(args.getString("epoch20Nonce")).also{require(it.matches(Regex("[a-f0-9]{20}")))}
        val phase=requireNotNull(args.getString("epoch20Phase"))
        check(phase in setOf("delete-first","visible-crash","visible-recover","pending-crash","pending-missing","pending-restored","cleanup"))
        val root=File(c.filesDir,"epoch20-$nonce").also{check(it.isDirectory||it.mkdir())}
        val fixture=File(c.filesDir,"epoch20-public-glover.jpg")
        val st=phase.substringBefore('-').let{if(it=="cleanup")"cleanup" else it}
        fun jobTicket(which:String)="auto:bytes:"+digest("epoch20:$nonce:$which:$sourceSha")
        fun srcName(which:String)="nlink-epoch20-$nonce-$which.jpg"
        fun dstName(which:String)=srcName(which).substringBeforeLast('.')+"_finish_"+digest(jobTicket(which)).take(20)+".jpg"
        fun note(which:String)=File(root,which+".json")
        suspend fun actual(which:String)=withContext(store.editDispatcher){store.studio.job(jobTicket(which))}
        suspend fun await(which:String,vararg status:String):StudioJob=withTimeout(90000){
            while(true){actual(which)?.let{ if(it.state in status)return@withTimeout it };delay(60)}
            error("unreachable")
        }
        fun expectedRow(which:String,u:Uri,pending:Int):JSONObject{
            val found=checkNotNull(row(c,u)){"missing exact expected row "+u}
            check(found.getString("owner")==lab(c)&&found.getString("volume")=="external_primary"&&
                found.getString("folder")==dir&&found.getString("name")==dstName(which)&&
                found.getString("mime")=="image/jpeg"&&found.getInt("pending")==pending&&
                found.getLong("id")==u.lastPathSegment!!.toLong()&&exactCount(c,dstName(which))==1){
                "exact row mismatch found="+found+" expectedName="+dstName(which)+" expectedPending="+pending
            }
            return found
        }
        fun modelState()=MaskModels.state(c,model,true)
        suspend fun installModel():File{
            val file=File(root,"approved-subject-local-import.onnx")
            check(!file.exists())
            try {
                c.assets.open("lumen/subject/u2netp.onnx").use{from->file.outputStream().use{from.copyTo(it)}}
                check(sha(file.inputStream())==model.hash)
                MaskModels.import(c,model,Uri.fromFile(file))
            }finally{check(file.delete()&&!file.exists())}
            check(modelState()==ModelState.INSTALLED)
            return checkNotNull(MaskModels.verifiedSelectedFile(c,model)).also{
                check(it.isFile&&sha(it.inputStream())==model.hash)
            }
        }
        val snapshot=FinishRecipe(automaticMasks=listOf(AutoMaskCommand.from(
            LocalMask(LocalMaskKind.SUBJECT,exposure=1.25f,tint=12f))),
            export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
        fun source(job:StudioJob):File {
            check(job.automatic&&job.value().automaticMasks==snapshot.automaticMasks&&job.value().photoLocal.masks.isEmpty())
            val uri=Uri.parse(job.source)
            check(uri.scheme=="file")
            val path=File(requireNotNull(uri.path))
            check(path.name=="origin.jpg"&&path.parentFile!!.name==job.ticket.substringAfterLast(':')&&
                path.parentFile!!.parentFile!!.parentFile==c.noBackupFilesDir&&
                path.isFile&&sha(path.inputStream())==sourceSha)
            return path
        }
        fun record(job:StudioJob,u:Uri,which:String,pending:Int):JSONObject{
            val d=expectedRow(which,u,pending)
            // Android can report stale _size on a pending MediaStore row. Read the
            // same owned descriptor fully; report both observables rather than guessing.
            val bytes=input(c,u).use{it.readBytes()}
            val bounds=BitmapFactory.Options().also{it.inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            check(bounds.outWidth==769&&bounds.outHeight==481&&bytes.size>100&&
                bytes[0]==0xff.toByte()&&bytes[1]==0xd8.toByte()&&
                bytes[bytes.size-2]==0xff.toByte()&&bytes.last()==0xd9.toByte()){
                "owned pending JPEG bytes="+bytes.size+" bounds="+bounds.outWidth+"x"+bounds.outHeight+" phase="+phase
            }
            val md=hex(MessageDigest.getInstance("SHA-256").digest(bytes))
            return d.put("uri",u.toString()).put("sha",md).put("width",bounds.outWidth).put("height",bounds.outHeight)
                .put("providerObservationBytes",d.getLong("bytes")).put("bytes",bytes.size)
                .put("ticket",job.ticket).put("room",job.state).put("source",source(job).path)
                .put("sourceSha",sourceSha).put("pid",Process.myPid())
        }
        if(phase in setOf("delete-first","visible-crash","pending-crash")){
            check(fixture.isFile&&sha(fixture.inputStream())==sourceSha&&actual(st)==null&&exactCount(c,dstName(st))==0)
            val realModel=installModel()
            var seenMask=false
            val dropped=when(phase){
                "delete-first"->"before_visibility_gate_ns"
                "visible-crash"->"published_ns"
                else->"sealed_pending_ns"
            }
            store.exportTimingFixture={ticket,mark,_->
                if(ticket==jobTicket(st)){
                    if(mark=="mask_resolved_ns")seenMask=true
                    if(mark==dropped)runBlocking {
                        check(seenMask){"phase was never supplied a real resolved mask lease"}
                        val job=checkNotNull(actual(st))
                        check(job.state=="running"&&job.destination.isNotBlank()){"room not at reservation: "+job.state}
                        val u=Uri.parse(job.destination)
                        val info=record(job,u,st,if(st=="visible")0 else 1)
                        MaskModels.delete(c,model)
                        check(modelState()==ModelState.DISABLED&&!realModel.exists())
                        write(note(phase+"-point"),info.put("milestone",mark).put("maskLeaseResolved",seenMask)
                            .put("modelAfter",modelState().name).put("deletedActualVerifiedModel",true).put("modelSha",model.hash))
                        if(st!="delete"){
                            Process.killProcess(Process.myPid())
                            error("owned failure injection did not stop")
                        }
                    }
                }
            }
            try{
                val entry=store.prepareCaptureSource(fixture,srcName(st),snapshot,false,null,SystemClock.elapsedRealtimeNanos(),
                    {read->check(read==sourceSha);jobTicket(st).substringAfterLast(':')},{})
                val output=store.acceptCapturedSource(entry){}
                check(output.privateSource&&output.uri==Uri.fromFile(entry.source))
                val job=await(st,"failed","blocked_base","done")
                check(st=="delete"&&job.state=="failed"&&job.failure.contains("changed during this attempt")){
                    "real terminal Room "+job.state+" "+job.destination+" failure="+job.failure
                }
                val at=jread(note(phase+"-point"))
                val u=Uri.parse(at.getString("uri"))
                check(row(c,u)==null&&openAbsent(c,u)&&exactCount(c,dstName(st))==0)
                write(note(phase),at.put("terminalRoom",job.state).put("failure",job.failure)
                    .put("deleteQueryAbsent",true).put("deleteOpenAbsent",true).put("sourceKept",source(job).isFile))
            }finally{store.exportTimingFixture=null}
        }else if(phase=="visible-recover"){
            check(modelState()==ModelState.DISABLED)
            val old=jread(note("visible-crash-point"))
            check(old.getInt("pid")!=Process.myPid()&&old.getInt("pending")==0)
            var entered=false
            store.exportTimingFixture={ticket,mark,_->if(ticket==jobTicket(st)&&mark=="render_entered_ns")entered=true}
            try{
                store.resumeJobs()
                val job=await(st,"failed","blocked_base","done");check(job.state=="done"&&job.failure.isEmpty())
                val u=Uri.parse(job.destination)
                val body=record(job,u,st,0)
                check(body.getLong("id")==old.getLong("id")&&body.getString("volume")==old.getString("volume")&&
                    body.getString("sha")==old.getString("sha")&&!entered&&modelState()==ModelState.DISABLED)
                val leaf=File(root,"visible.jpg");input(c,u).use{from->leaf.outputStream().use{from.copyTo(it)}}
                check(sha(leaf.inputStream())==body.getString("sha"))
                write(note(phase),body.put("priorPid",old.getInt("pid")).put("beforeUri",old.getString("uri"))
                    .put("maskModelStillDisabled",true).put("newRenderEntered",false))
            }finally{store.exportTimingFixture=null}
        }else if(phase=="pending-missing"){
            check(modelState()==ModelState.DISABLED)
            val old=jread(note("pending-crash-point"))
            check(old.getInt("pid")!=Process.myPid()&&old.getInt("pending")==1)
            store.resumeJobs()
            val job=await(st,"failed","blocked_base","done");check(job.state=="failed"&&job.failure.isNotBlank())
            val u=Uri.parse(job.destination)
            val body=record(job,u,st,1)
            check(body.getLong("id")==old.getLong("id")&&body.getString("sha")==old.getString("sha"))
            write(note(phase),body.put("priorPid",old.getInt("pid")).put("failure",job.failure).put("maskModelDisabled",true))
        }else if(phase=="pending-restored"){
            val old=jread(note("pending-missing"))
            check(old.getInt("pid")!=Process.myPid())
            installModel()
            var resolved=false
            store.exportTimingFixture={ticket,mark,_->if(ticket==jobTicket(st)&&mark=="mask_resolved_ns")resolved=true}
            try{
                store.retryJob(jobTicket(st))
                val job=await(st,"failed","blocked_base","done");check(job.state=="done"&&resolved)
                val u=Uri.parse(job.destination)
                val body=record(job,u,st,0)
                check(body.getLong("id")==old.getLong("id")&&body.getString("volume")==old.getString("volume"))
                val held=File(root,"pending.jpg")
                input(c,u).use{from->held.outputStream().use{from.copyTo(it)}}
                check(sha(held.inputStream())==body.getString("sha"))
                // Prove the real restored photo used the mask, not merely a successfully opened model or a neutral copy.
                val plain=store.io.renderJpeg(Uri.fromFile(source(job)),job.name,snapshot.copy(automaticMasks=emptyList()),null,{},{})
                try{
                    val a=checkNotNull(BitmapFactory.decodeFile(plain.path))
                    val b=checkNotNull(BitmapFactory.decodeFile(held.path))
                    try{
                        check(a.width==b.width&&a.height==b.height)
                        var changed=0L
                        val p=IntArray(a.width);val q=IntArray(a.width)
                        for(y in 0 until a.height){
                            a.getPixels(p,0,a.width,0,y,a.width,1);b.getPixels(q,0,b.width,0,y,b.width,1)
                            changed+=p.indices.count{p[it]!=q[it]}
                        }
                        check(changed>100)
                        write(note(phase),body.put("oldPendingSha",old.getString("sha")).put("newMaskResolved",true)
                            .put("maskChangedDecodedPixels",changed).put("rowsOfExactName",exactCount(c,dstName(st))))
                    }finally{a.recycle();b.recycle()}
                }finally{plain.delete()}
            }finally{store.exportTimingFixture=null}
        }else{
            val removed=org.json.JSONArray()
            for((which,report) in listOf("visible" to "visible-recover","pending" to "pending-restored")){
                val memo=jread(note(report))
                val job=checkNotNull(actual(which));check(job.state=="done");val pic=source(job)
                val u=Uri.parse(job.destination)
                val d=expectedRow(which,u,0)
                val wanted=requireNotNull(args.getString("epoch20Archived"+which.replaceFirstChar{it.uppercaseChar()}))
                check(wanted==memo.getString("sha")&&sha(input(c,u))==wanted)
                val leaf=File(root,which+".jpg");check(leaf.isFile&&sha(leaf.inputStream())==wanted)
                val n=c.contentResolver.delete(u,MediaStore.MediaColumns.OWNER_PACKAGE_NAME+"=? AND "+
                    MediaStore.MediaColumns.IS_PENDING+"=?",arrayOf(lab(c),"0"))
                check(n==1&&row(c,u)==null&&openAbsent(c,u)&&exactCount(c,dstName(which))==0)
                check(leaf.delete()&&!leaf.exists())
                removed.put(JSONObject().put("uri",u.toString()).put("deleteCount",n).put("bytes",d.getLong("bytes"))
                    .put("queryAbsent",true).put("openAbsent",true).put("retainedSha",wanted).put("privateReadbackAbsent",true))
            }
            val originals=org.json.JSONArray()
            for(which in listOf("visible","pending","delete")){
                val job=checkNotNull(actual(which));check(job.state in setOf("done","failed"))
                val f=source(job);val bytes=f.length()
                check(f.delete()&&!f.exists())
                originals.put(JSONObject().put("ticket",job.ticket).put("privateSourceAbsent",true)
                    .put("bytes",bytes).put("sha",sourceSha))
            }
            val rejected=org.json.JSONArray()
            args.getString("epoch20FailedPriorNonce")?.let { key->
                check(key.matches(Regex("[0-9a-f]{20}"))&&key!=nonce)
                val prior="auto:bytes:"+digest("epoch20:$key:delete:$sourceSha")
                val j=withContext(store.editDispatcher){checkNotNull(store.studio.job(prior))}
                check(j.state=="failed"&&j.name=="nlink-epoch20-$key-delete.jpg")
                val u=Uri.parse(j.destination)
                check(row(c,u)==null&&openAbsent(c,u)){"prior failed trial may have a remaining media row; do not guess"}
                val original=source(j);val bytes=original.length()
                check(original.delete()&&!original.exists())
                rejected.put(JSONObject().put("ticket",prior).put("existingUri",j.destination).put("queryAbsent",true)
                    .put("openAbsent",true).put("privateSourceAbsent",true).put("bytes",bytes).put("sha",sourceSha))
            }
            check(fixture.isFile&&sha(fixture.inputStream())==sourceSha)
            val n=fixture.length();check(fixture.delete()&&!fixture.exists())
            write(note(phase),JSONObject().put("owner",lab(c)).put("public",removed).put("originals",originals)
                .put("failedPriorTrial",rejected)
                .put("fixtureBytes",n).put("fixtureAbsent",true))
        }
        result.putString("epoch20Report","epoch20-$nonce/$phase.json")
    }
}

