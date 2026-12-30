package com.nikonlink.app.camera.gallery

/** Always work from the ungrouped card listing. Never expand a raw target back to JPEG. */
internal fun rawSelection47(selected:List<CameraFile>,full:List<CameraFile>):List<CameraFile> {
    val out=linkedMapOf<Int,CameraFile>()
    val index=full.groupBy { it.handle }
    // Build each card plan only once, even when the whole directory is selected.
    val plans=full.groupBy { it.storageId }.mapValues { RawJpegPairing.plan(it.value).rawOfJpeg }
    for(item in selected){
        val source=index[item.handle]?.singleOrNull()?:continue
        if(fileFingerprint(source)!=fileFingerprint(item) || conflictingCapture159(source,item))continue
        val raw=when(source.format){
            CameraFileFormat.RAW -> source
            CameraFileFormat.JPEG -> {
                if(!usableCardFile47(source))continue
                val handle=plans[source.storageId]?.get(source.handle)?:continue
                index[handle]?.singleOrNull()?.takeIf{it.storageId==source.storageId && usableCardFile47(it) &&
                    !conflictingCapture159(it,item)}?:continue
            }
            else -> continue
        }
        if(raw.format==CameraFileFormat.RAW && usableCardFile47(raw) && raw.size<0xffff_ffffL)
            out[raw.handle]=raw
    }
    return out.values.toList()
}

internal fun unchangedRaw47(frozen:CameraFile,current:CameraFile?):Boolean =
    current!=null && current.format==CameraFileFormat.RAW && frozen.format==CameraFileFormat.RAW &&
        usableCardFile47(current) && current.size<0xffff_ffffL && fileFingerprint(current)==fileFingerprint(frozen) &&
        !conflictingCapture159(frozen,current)

internal fun TransferManager.PhotoListFetch.completeForSelection47() =
    files.isNotEmpty() && transportOnline && !storeUnavailable && !breakerTripped &&
        !staAccessLocked && failedInfoCount==0

/** A short lived preview capability, scoped to one process and the current card session. */
internal object CardScope47 {
    private var last:Pair<String,IntakeWire>?=null
    private var card238:ManualEpoch186?=null
    private var roster164:List<CameraFile> = emptyList()
    private val spent164=mutableSetOf<Int>()
    @Synchronized fun open(wire:IntakeWire?,files:List<CameraFile> = emptyList(),visit:ManualEpoch186?=null):String? {
        if(wire==null)return null
        val token=java.util.UUID.randomUUID().toString()
        spent164.clear()
        roster164=files.toList()
        card238=visit?.takeIf { it.wire==wire }
        last=token to wire
        return token
    }
    // The Intent carries a process-local capability, not another full copy of all PTP timestamps.
    @Synchronized fun roster164(token:String?):List<CameraFile>? =
        roster164.takeIf { resolve(token)!=null && it.isNotEmpty() }
    /** Keep the original order until the Intent's indexed companion arrays have been read. */
    @Synchronized fun remaining164(token:String?,rows:List<CameraFile>):List<CameraFile> =
        if(resolve(token)!=null && spent164.isNotEmpty()) rows.filterNot{it.handle in spent164} else rows
    @Synchronized fun deleteWire164(token:String?,file:CameraFile):IntakeWire? =
        resolve(token)?.takeIf { file.handle !in spent164 && roster164.singleOrNull { row -> row.handle==file.handle }==file }
    @Synchronized fun visit238(token:String?,file:CameraFile):ManualEpoch186? =
        card238?.takeIf { deleteWire164(token,file)==it.wire }
    @Synchronized fun removed164(token:String?,file:CameraFile) {
        if(deleteWire164(token,file)!=null)spent164+=file.handle
    }
    @Synchronized fun resolve(token:String?)=last?.takeIf{it.first==token}?.second
}
