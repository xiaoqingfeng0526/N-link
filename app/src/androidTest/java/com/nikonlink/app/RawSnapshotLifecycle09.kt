package com.nikonlink.app

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Target
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** Independent companion only. Faults are injected at real publish checkpoints. */
internal object RawSnapshotLifecycle09 {
    private const val SOURCE_SHA="f015e8de71f351a623f8bbf9afed428590a74bb2f1878dcc6a5ec9b9e54d1097"
    private const val CUBE_SHA="d846f24a0ce3affbeaa5f3969b0dde5b54018a9aedf7e46614bf963fffbf4738"
    private val snapshot=Regex("nlink-job-immutable-[0-9]+[.]nef")
    private val spool=Regex("nlink-ephemeral-look-v3-[0-9]+[.]argb")
    private fun sha(stream:java.io.InputStream):String=stream.use{
        val d=MessageDigest.getInstance("SHA-256")
        val b=ByteArray(131072)
        while(true){val n=it.read(b);if(n<0)break;check(n>0);d.update(b,0,n)}
        d.digest().joinToString(""){v->"%02x".format(v.toInt() and 255)}
    }
    private fun owned(context:Context,name:Regex)=context.cacheDir.listFiles().orEmpty()
        .filter{ it.isFile&&name.matches(it.name) }
    private fun clean(context:Context)=owned(context,snapshot).isEmpty()&&owned(context,spool).isEmpty()
    internal fun run(context:Context):String {
        require(context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))
        check(clean(context)){"refuse to disturb an existing active or stale scratch file"}
        val root=File(context.filesDir,"nlink-gpu-fixtures")
        val original=File(root,"aes-z8-portrait.NEF")
        val cube=File(root,"slay-04-film.cube")
        check(sha(original.inputStream())==SOURCE_SHA&&sha(cube.inputStream())==CUBE_SHA)
        val r=context.contentResolver
        val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val name="NLink09-snapshot-lifecycle-"+SystemClock.elapsedRealtime()+".NEF"
        val incoming=requireNotNull(r.insert(collection,ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,"image/x-nikon-nef")
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/NLink09-LocalAudit/")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }))
        try {
            original.inputStream().use { input ->
                requireNotNull(r.openOutputStream(incoming,"rwt")).use { check(input.copyTo(it)==original.length()) }
            }
            check(r.update(incoming,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)==1)
            check(sha(requireNotNull(r.openInputStream(incoming)))==SOURCE_SHA)
            val spec=PortraitHost.algorithms.single{it.id=="textured"}
            val recipe=FinishRecipe(color=ColorLayer(source=ColorSource.CUBE,cubePath=cube.absolutePath,cubeSha256=CUBE_SHA,
                portrait=PortraitLayer(spec.id,spec.revision,spec.modelPackSha256,.65f,Target.MAIN_FACE),
                aes=AesLook("firered_edit_v1p1",.7f,.85f),
                adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
                develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f))),
                export=ExportLayer(sizeMode=SizeMode.SOURCE,jpegQuality=94))
            val ticket="qa-source-lease-v3-"+SystemClock.elapsedRealtime()
            val key=MessageDigest.getInstance("SHA-256").digest(ticket.toByteArray()).take(10)
                .joinToString(""){v->"%02x".format(v.toInt() and 255)}
            val outputName=name.substringBeforeLast('.')+"_finish_"+key+".jpg"
            @Suppress("DEPRECATION")
            fun outputs():Pair<Int,Int> = r.query(MediaStore.setIncludePending(collection),
                arrayOf(MediaStore.Images.Media.IS_PENDING),"${MediaStore.Images.Media.DISPLAY_NAME}=? AND ${MediaStore.Images.Media.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?",
                arrayOf(outputName,"Pictures/NLinkStudio/",context.packageName),null)!!.use{c->
                var pending=0;var complete=0
                while(c.moveToNext())if(c.getInt(0)==0)complete++ else pending++
                pending to complete
            }
            fun route()=ExportPerf.Trace("F",bandRows=12).also{
                it.aesBandGpu=true;it.aesReadyOverride=true;it.aesReusePortraitField=true;it.aesRawSpool=true
                it.aesRawGuideAudit=true;it.aesRawGuideUse=true;it.aesRawGuardLinearLsb=1
            }
            val io=FinishIo(context)
            // Look in the actual active Prepared object, but do not alter its lifecycle.
            // A trace byte count measured just before handoff is not proof of ownership.
            fun activeSparse():PortraitHost.Session? {
                val state=runCatching{BaseColorRuntime.current(recipe.color)}.getOrNull() ?: return null
                val field=state.javaClass.getDeclaredField("portraitField").apply{isAccessible=true}
                return (field.get(state) as? PortraitTicketField)?.session?.takeIf{it.faces.isNotEmpty()}
            }
            var liveSource=0L;var liveField=0L
            var cancelledLease:PortraitHost.Session?=null
            var failedLease:PortraitHost.Session?=null
            var successfulLease:PortraitHost.Session?=null
            val cancel=route()
            var cancelled=false
            try {
                ExportPerf.record(cancel){io.publishVersion(incoming,name,recipe,null,{},{
                    val field=cancel.value("portraitTicketSparseRetainedBytes")
                    val lease=if(field>0)activeSparse() else null
                    if(lease!=null){
                        cancelledLease=lease
                        liveSource=owned(context,snapshot).single().length()
                        liveField=field
                        throw CancellationException("09 lifecycle cancel once private field is live")
                    }
                },ticket=ticket)}
                error("cancel injector never reached actual retained field")
            }catch(ex:CancellationException){cancelled=ex.message=="09 lifecycle cancel once private field is live"}
            check(cancelled&&liveSource==original.length()&&liveField>0&&cancelledLease?.faces?.isEmpty()==true&&clean(context)&&outputs()==(0 to 0))
            var reserved:Uri?=null;var fullyCopied=false
            val rejected=route()
            var wroteThenFailed=false
            var observedFailure=""
            var milestones=ArrayList<String>()
            try {
                ExportPerf.record(rejected){io.publishVersion(incoming,name,recipe,null,{},{
                    if(failedLease==null)failedLease=activeSparse()
                    if(fullyCopied)throw IOException("09 lifecycle fail before MediaStore publish")
                },ticket=ticket,reserve={reserved=it},milestone={
                    milestones.add(it)
                    if(it=="output_stream_closed_ns")fullyCopied=true
                })}
                error("failed publish injector was not reached")
            }catch(ex:IOException){
                observedFailure=ex.javaClass.simpleName+":"+ex.message
                wroteThenFailed=ex.message=="09 lifecycle fail before MediaStore publish"
            }
            val afterFailedRows=outputs()
            val failedLeaseClosed=failedLease?.faces?.isEmpty()
            check(wroteThenFailed&&fullyCopied&&reserved!=null&&failedLeaseClosed==true&&clean(context)&&afterFailedRows==(0 to 0)){
                "publish-failure-control injected="+wroteThenFailed+" copyClosed="+fullyCopied+" reserved="+(reserved!=null)+
                    " retainedBytes="+rejected.value("portraitTicketSparseRetainedBytes")+" leaseClosed="+failedLeaseClosed+
                    " privateFileCount="+owned(context,snapshot).size+"/"+owned(context,spool).size+
                    " matchingRows Pending/Complete="+afterFailedRows+" milestones="+milestones+" exception="+observedFailure
            }
            val good=route()
            val dest=ExportPerf.record(good){io.publishVersion(incoming,name,recipe,null,{},
                {if(successfulLease==null)successfulLease=activeSparse()},ticket=ticket)}
            check(successfulLease?.faces?.isEmpty()==true&&clean(context)&&outputs()==(0 to 1))
            val decoded=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            requireNotNull(r.openInputStream(dest)).use{BitmapFactory.decodeStream(it,null,decoded)}
            check(decoded.outWidth==8280&&decoded.outHeight==5520)
            val once=sha(requireNotNull(r.openInputStream(dest)))
            val replay=route()
            val again=ExportPerf.record(replay){io.publishVersion(incoming,name,recipe,null,{}, {},ticket=ticket)}
            check(dest==again&&replay.value("rawJobSnapshotCopies")==0L&&outputs()==(0 to 1)&&clean(context))
            check(sha(requireNotNull(r.openInputStream(incoming)))==SOURCE_SHA)
            return "09 SNAPSHOT LIFECYCLE PASS "+JSONObject().apply {
                put("scope","FinishIo real render and MediaStore; controlled checkpoint cancel/fault and same publish ticket retry; no claim of UI cancellation")
                put("liveSourceBytes",liveSource);put("liveSparseFieldBytes",liveField)
                put("cancelledWithActualField",cancelled);put("failedAfterCopied",wroteThenFailed);put("failedReservedUri",reserved.toString())
                put("outputUri",dest.toString());put("outputSha",once);put("shape","8280x5520")
                put("sameTicketRecoveredUri",again.toString());put("pendingAfterRetry",0);put("finishedAfterRetry",1)
                put("remainingPrivateFiles",0);put("sparseHandlesProvenClosed",3);put("sourceSha",SOURCE_SHA)
                put("successfulLookSpoolBytes",good.value("aesLookSpoolWrittenBytes"))
            }.toString()
        }finally{r.delete(incoming,null,null)}
    }
}