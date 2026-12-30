package com.nikonlink.app.camera.gallery

import android.net.Uri
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Existing pre-v47 camera-<sha> files do not prove which body a JPEG came from.
 * Keep them unchanged. Only a verified USB frame gets a linkable v47 filename. */
internal object StudioSource47 {
    private val fileName=Regex("camera-v47-([0-9a-f]{64})-([0-9a-f]{64})[.]jpg")
    fun root(cache:File):File {
        val dir=File(cache,"studio-source")
        if(!dir.exists())dir.mkdir()
        require(directory(cache,dir))
        return dir
    }
    private fun directory(cache:File,dir:File):Boolean =
        dir==File(cache,"studio-source") && Files.isDirectory(dir.toPath(),NOFOLLOW_LINKS) &&
            dir.canonicalFile==File(cache.canonicalFile,"studio-source")

    fun plain(dir:File,file:File)=file.parentFile==dir && Files.isRegularFile(file.toPath(),NOFOLLOW_LINKS) &&
        file.canonicalFile==File(dir.canonicalFile,file.name)

    fun key(cache:File,file:File):String? {
        val match=fileName.matchEntire(file.name)?:return null
        val dir=file.parentFile?:return null
        if(!directory(cache,dir)||!plain(dir,file))return null
        return "studio:"+match.groupValues[1]+":"+match.groupValues[2]
    }
    fun name(src:RawSource47):String {
        // Keep legacy v47 files readable. Distinct exposures can have the same JPEG content.
        val suffix=src.jpeg.captureProof158?.let { ":proof162:$it" }.orEmpty()
        val identity=rawHash47(src.body+":"+fileFingerprint(src.jpeg)+suffix)
        return "camera-v47-"+identity+"-"+src.cameraSha+".jpg"
    }
    fun confirmed(file:CameraFile,observed:CameraFile?):Boolean =
        file.format==CameraFileFormat.JPEG && usableCardFile47(file) &&
            observed?.format==CameraFileFormat.JPEG && fileFingerprint(file)==fileFingerprint(observed) &&
            !conflictingCapture159(file,observed) &&
            (file.captureProof158==null || observed.captureProof158!=null)
    fun reusable(src:RawSource47,saved:StoredJpeg47,local:String)=
        src.body==saved.source.body&&src.cameraSha==saved.source.cameraSha&&src.cameraSha==local&&
            saved.localSha==local&&saved.localSize==src.jpeg.size&&
            src.jpeg.captureProof158==saved.source.jpeg.captureProof158&&confirmed(src.jpeg,saved.source.jpeg)

    fun digest(file:File,guard:()->Unit)=Files.newInputStream(file.toPath(),NOFOLLOW_LINKS).use{shaOfStream47(it,guard)}
    fun verifyExisting(dir:File,file:File,hash:String,guard:()->Unit):Boolean =
        plain(dir,file) && digest(file,guard)==hash
}

private suspend fun TransferManager.matchingJpeg47(src:RawSource47,guard:()->Unit):Uri? {
    val history=completedTransferRecords().asSequence()
        .filter{it.status=="completed"&&it.fileHandle==src.jpeg.handle}.map{Uri.parse(it.localPath)}
    guard()
    val seen=hashSetOf<String>()
    var match:Uri?=null
    for(uri in history+rawPairs47.localCandidates47()) {
        guard()
        try {
            val key=rawPairs47.localKey(uri)?:continue
            if(!seen.add(key))continue
            val stamp=rawPairs47.source(uri)?:continue
            if(stamp.source.body!=src.body||stamp.source.cameraSha!=src.cameraSha)continue
            if(!StudioSource47.reusable(src,stamp,rawPairs47.sha(uri,guard)))continue
            if(match!=null)return null
            match=uri
        } catch(e:CancellationException){throw e}
          catch(_:Exception){guard()}
    }
    return match
}

internal suspend fun TransferManager.studioSource47(file:CameraFile,cache:File):Uri? = rawExclusive47 {
    val wire=deletionWire47() ?: return@rawExclusive47 null
    val body=usbBody47()
    val owner=currentCoroutineContext()
    fun guard(){
        owner.ensureActive()
        check(wire==deletionWire47()&&body==usbBody47()){"相机连接已变化，请重新选择"}
    }
    guard()
    val candidate=body!=null&&wire.channel==IntakeChannel.USB&&file.format==CameraFileFormat.JPEG&&usableCardFile47(file)
    val initial=if(candidate)studioInfo162(file.handle) else null
    if(candidate&&!StudioSource47.confirmed(file,initial))return@rawExclusive47 null
    guard()
    val dir=StudioSource47.root(cache)
    val temp=File.createTempFile("read47-",".part",dir)
    try {
        // The camera roster has no file digest. Prove the current full bytes once,
        // even when history already points at a local copy with identical metadata.
        if(!withContext(NonCancellable){downloadPhotoToCache(file,temp)})return@rawExclusive47 null
        guard()
        if(!StudioSource47.plain(dir,temp)||temp.length()<=0L||file.size>0&&temp.length()!=file.size)
            return@rawExclusive47 null
        val sha=StudioSource47.digest(temp,::guard)
        val source=if(candidate) {
            val actual=studioInfo162(file.handle)
            guard()
            // A weak roster must not hide a discrepancy between the two direct camera reads.
            if(!StudioSource47.confirmed(file,actual)||!StudioSource47.confirmed(checkNotNull(initial),actual))
                return@rawExclusive47 null

            val jpeg=Files.newInputStream(temp.toPath(),NOFOLLOW_LINKS).use{it.read()==255&&it.read()==216&&it.read()==255}
            if(!jpeg)return@rawExclusive47 null
            RawSource47(checkNotNull(body).digest,checkNotNull(actual),sha)
        } else null
        if(source!=null)matchingJpeg47(source,::guard)?.let{guard();return@rawExclusive47 it}
        val suffix=if(file.fileName.endsWith(".nef",true))".nef" else ".jpg"
        val name=if(source!=null)StudioSource47.name(source) else "unpaired47-"+sha+suffix
        val target=File(StudioSource47.root(cache),name)
        guard()
        if(Files.exists(target.toPath(),NOFOLLOW_LINKS)) {
            if(!StudioSource47.verifyExisting(dir,target,sha,::guard))return@rawExclusive47 null
        } else Files.move(temp.toPath(),target.toPath())
        guard()
        val uri=Uri.fromFile(target)
        if(source!=null) {
            check(rawPairs47.localKey(uri)!=null)
            rawPairs47.remember(uri,source,sha)
            guard()
        }
        uri
    } finally {
        if(StudioSource47.plain(dir,temp))temp.delete()
    }
}
