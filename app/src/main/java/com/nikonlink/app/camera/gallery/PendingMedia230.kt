package com.nikonlink.app.camera.gallery

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.MediaColumns as M
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import org.json.JSONObject

/**
 * A receipt is committed after MediaStore, so retain a small write-ahead identity
 * until that commit. No gallery scan, transfer resumption or permission to delete.
 * Invoked only for an explicitly re-observed, fully downloaded USB capture.
 */
internal class PendingMedia230 private constructor(
    private val context:Context, private val receipt:String, private val coarse:String,
    private val route:String, private val source:File, private val length:Long,
    private val cameraSha:String?, private val rejectOld234:String?, private val trustedBody:()->Boolean
){
    private val root=File(context.noBackupFilesDir,"intake-publish230")
    private val pinned=mutableMapOf<File,ByteArray>()
    private fun hash(b:ByteArray)=rawDigest47(MessageDigest.getInstance("SHA-256").digest(b))
    private fun slot(mime:String,key:String=coarse)=File(root,key+if(mime=="image/jpeg")".jpg.idx" else ".nef.idx")
    private fun validRoot()=Files.isDirectory(root.toPath(),NOFOLLOW_LINKS)
    private fun read(f:File):ByteArray? {
        if(Files.notExists(root.toPath(),NOFOLLOW_LINKS))return null
        check(validRoot())
        if(Files.notExists(f.toPath(),NOFOLLOW_LINKS))return null
        check(Files.isRegularFile(f.toPath(),NOFOLLOW_LINKS) && f.length() in 65..16384)
        return f.readBytes().also{check(it.size in 65..16384)}
    }
    private fun created(uri:Uri):Long {
        if(Build.VERSION.SDK_INT<30)return 0L
        return context.contentResolver.query(uri,arrayOf(M.GENERATION_ADDED),null,null,null)?.use{
            if(it.getColumnIndex(M.GENERATION_ADDED)==0 && it.count==1 && it.moveToFirst() && !it.isNull(0))it.getLong(0)else 0L
        }?:0L
    }
    private fun sourceDigest(file:File,sha:String,checkActive:()->Unit):String = when{
        source.length()!=length -> "" // A partial extraction can never prove the whole RAW.
        source==file -> sha.also { check(cameraSha==null || it==cameraSha) }
        cameraSha!=null -> cameraSha
        else -> source.inputStream().use{shaOfStream47(it,checkActive)}
    }
    private fun same(bytes:ByteArray, file:File) = synchronized(lock){read(file)?.contentEquals(bytes)==true}

    /** Reuse is exceptional. No second read of a normal, uncontested source. */
    fun recover(collection:Uri,file:File,name:String,mime:String,folder:String,checkActive:()->Unit):Uri? {
        val path=slot(mime)
        val b=synchronized(lock){
            rejectOld234?.let { check(read(slot(mime,it))==null) }
            read(path)
        }?:return null
        checkActive()
        check(receipt!=coarse && trustedBody()) // Weak body or camera parent/time proof cannot authorize cold adoption.
        val payload=b.copyOfRange(64,b.size)
        check(hash(payload)==b.copyOfRange(0,64).decodeToString())
        val r=JSONObject(payload.decodeToString())
        check(r.getString("key")==receipt && r.getString("route")==route &&
            r.getString("name")==name && r.getString("mime")==mime && r.getString("folder")==folder &&
            r.getLong("bytes")==file.length() && r.getLong("sourceSize")==length)
        val uri=Uri.parse(r.getString("uri"))
        val id=uri.lastPathSegment?.toLongOrNull()
        check(id!=null && id>0 && uri.scheme=="content" && uri.authority=="media" &&
            uri.pathSegments.firstOrNull() in setOf("external","external_primary") &&
            uri.pathSegments.drop(1)==collection.pathSegments.drop(1)+id.toString() &&
            uri.query==null && uri.fragment==null)
        val born=r.getLong("created")
        check(born>0 && created(uri)==born)
        val sha=file.inputStream().use{shaOfStream47(it,checkActive)}
        check(r.getString("sha")==sha && r.getString("sourceSha").let{it.isNotEmpty() && it==sourceDigest(file,sha,checkActive)})
        check(PendingMedia228.resolve(context,collection,uri,file,name,mime,folder,true,sha,
            mayRemove230=false,checkpoint230=checkActive)==PendingMedia228.Result.VISIBLE)
        check(created(uri)==born && same(b,path))
        checkActive()
        pinned[path]=b
        return uri
    }

    fun reserve(uri:Uri,file:File,name:String,mime:String,folder:String,sha:String,checkActive:()->Unit) {
        val born=try{created(uri)}catch(c:java.util.concurrent.CancellationException){throw c}
            catch(_:Exception){0L}
        val r=JSONObject().put("key",receipt).put("route",route).put("uri",uri.toString())
            .put("name",name).put("mime",mime).put("folder",folder).put("bytes",file.length())
            .put("sourceSize",length).put("sourceSha",sourceDigest(file,sha,checkActive)).put("sha",sha)
            .put("created",born).toString().encodeToByteArray()
        val b=hash(r).encodeToByteArray()+r
        check(b.size<=16384)
        val dest=slot(mime)
        synchronized(lock){
            check((root.mkdir()||validRoot()) && read(dest)==null)
            rejectOld234?.let { check(read(slot(mime,it))==null) }
            val temp=File.createTempFile("writing-",".part",root)
            try {
                temp.outputStream().use{it.write(b);it.fd.sync()}
                Files.move(temp.toPath(),dest.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                pinned[dest]=b
                check(same(b,dest))
            } finally {temp.delete()}
        }
    }
    /** Called only after confirmed pending-row removal or durable receipt commit. */
    fun release(mime:String?=null) = synchronized(lock){
        for((f,b) in pinned) if(mime==null || slot(mime)==f)
            try{if(same(b,f))f.delete()}catch(_:Exception){ /* Preserve ambiguous evidence. */ }
    }
    companion object {
        private val lock=Any()
        private val hex=Regex("[a-f0-9]{64}")
        fun open(context:Context,plan:AutoOutput,file:CameraFile,source:File,sha:String?,rejectOld234:String?=null,trustedBody:()->Boolean):PendingMedia230? {
            val id=plan.captureReceipt?:return null
            if(plan.usbSession45==null || plan.manualCopy || plan.studioQueue && !plan.preserveOriginal)return null
            // Observed-only imports may block an unresolved cold retry, never adopt it.
            val coarse=if(plan.volatile234())rawHash47("uncertain234:"+plan.captureFingerprint)
                else plan.legacyReceipt188?:id
            check(hex.matches(id) && hex.matches(coarse) && plan.captureFingerprint==captureFile(file,null).fingerprint)
            check(rejectOld234==null || (plan.volatile234() && hex.matches(rejectOld234)))
            return PendingMedia230(context,id,coarse,"1:"+plan.jpeg+":"+plan.nef+":"+plan.preserveOriginal,
                source,file.size,sha,rejectOld234,if(plan.volatile234())({false})else trustedBody)
        }
    }
}
