package com.nikonlink.app.camera.gallery

import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.StudioPhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Read-only join of the complete card manifest to trusted local transfers. A card
 * hint never authorises a download. fetchPairedRaw47 checks actual camera bytes again. */
internal object CardOrigins47 {
    /** Map JPEG handle to (JPEG, selected NEF). Do not silently choose the first of duplicate entries. */
    fun selected(rawTargets:List<CameraFile>,full:List<CameraFile>):Map<Int,Pair<CameraFile,CameraFile>> {
        if(rawTargets.isEmpty())return emptyMap()
        val byHandle=full.groupBy { it.handle }
        val pairs=full.groupBy{it.storageId}.mapValues { RawJpegPairing.plan(it.value).jpegOfRaw }
        val result=mutableMapOf<Int,Pair<CameraFile,CameraFile>>()
        for(group in rawTargets.groupBy{it.handle}.values) {
            val raw=group.singleOrNull()?:continue
            if(!usableCardFile47(raw)||raw.format!=CameraFileFormat.RAW)continue
            val fullRaw=byHandle[raw.handle]?.singleOrNull()?:continue
            if(fullRaw.format!=CameraFileFormat.RAW||fileFingerprint(raw)!=fileFingerprint(fullRaw)||
                conflictingCapture159(raw,fullRaw))continue
            val j=pairs[raw.storageId]?.get(raw.handle)?:continue
            val jpeg=byHandle[j]?.singleOrNull()?:continue
            if(!usableCardFile47(jpeg)||jpeg.format!=CameraFileFormat.JPEG||
                conflictingCapture159(raw,jpeg))continue
            result[j]=jpeg to raw
        }
        return result
    }

    fun matches(body:UsbBody47, stamp:StoredJpeg47, expected:CameraFile)=
        stamp.source.body==body.digest && stamp.source.jpeg.format==CameraFileFormat.JPEG &&
            stamp.source.jpeg.captureProof158==expected.captureProof158 &&
            fileFingerprint(stamp.source.jpeg)==fileFingerprint(expected)
}

internal data class CardPair236(val jpeg:CameraFile,val raw:CameraFile)

internal suspend fun TransferManager.localOrigins47(
    rawTargets:List<CameraFile>, full:List<CameraFile>,
    found236: (StudioPhoto,CardPair236)->Unit={_,_->}
):Map<Int,StudioPhoto> = withContext(Dispatchers.IO) {
    val body=usbBody47()?:return@withContext emptyMap()
    val selected=CardOrigins47.selected(rawTargets,full)
    if(selected.isEmpty())return@withContext emptyMap()
    val seen=hashSetOf<String>()
    val matches=mutableMapOf<Int,MutableList<StudioPhoto>>()
    val published=completedTransferRecords().asSequence().filter{
        it.status=="completed"&&it.fileHandle in selected
    }.map { Uri.parse(it.localPath) }
    for(uri in published+rawPairs47.localCandidates47().asSequence()) {
        ensureActive()
        if(usbBody47()!=body)return@withContext emptyMap()
        try {
            val key=rawPairs47.localKey(uri)?:continue
            if(!seen.add(key))continue
            val stamp=rawPairs47.source(uri)?:continue
            val (jpeg,raw)=selected[stamp.source.jpeg.handle]?:continue
            if(!CardOrigins47.matches(body,stamp,jpeg))continue
            if(rawPairs47.sha(uri){ ensureActive() }!=stamp.localSha)continue
            matches.getOrPut(raw.handle){mutableListOf()}.add(StudioPhoto(uri,jpeg.fileName))
        }catch(e:CancellationException){throw e}
        catch(_:Exception){continue} // Missing/stale local files confer no edit provenance.
    }
    ensureActive()
    if(usbBody47()!=body)return@withContext emptyMap()
    val cards=selected.values.associateBy{it.second.handle}
    matches.mapNotNull{(h,photos)->photos.singleOrNull()?.let {
        val (jpeg,raw)=cards.getValue(h)
        found236(it,CardPair236(jpeg,raw))
        h to it
    }}.toMap()
}
