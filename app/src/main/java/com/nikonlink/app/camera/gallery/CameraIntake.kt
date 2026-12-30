package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.camera.gallery.studio.finish.StillFormat129
import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11

/** Card contents are not an event. Callers say which route obtained these files. */
internal enum class CameraIntakeOrigin { BACKFILL, CAPTURE }

internal data class CapturedFile(val file: CameraFile, val fingerprint: String, val durableKey: String?, val legacy188:String?=null)

internal fun fileFingerprint(file: CameraFile): String =
    listOf(file.storageId, file.handle, file.fileName, file.size, file.formatCode, file.captureTimeMillis).joinToString("\u0000")

private fun digest(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

/** Add the captured object identity so two byte-identical but separately captured files each finish. */
internal fun capturePublicationKey(objectId: String?, contentSha256: String): String =
    if (objectId == null) contentSha256 else digest("$objectId:$contentSha256")

/** Stable across reconnect with identified camera; absent rather than guessing when metadata is weak. */
internal fun captureFile(file: CameraFile, camera: String?): CapturedFile {
    val id = digest(fileFingerprint(file))
    val durable = if (camera.isNullOrBlank() || (file.captureTimeMillis ?: 0L) <= 0L ||
        file.size <= 0 || file.fileName.isBlank()) null else digest(camera + ":" + id)
    val proof=if(durable!=null && camera?.startsWith("usb:")==true)proof188(file) else null
    return if(proof==null)CapturedFile(file,id,durable)
        else CapturedFile(file,id,digest("receipt188:$durable:$proof"),durable)
}

// ObjectInfo / PropList already validated the complete camera timestamp and parent.
// Normalize a trailing Z and fractional padding. Do not change legacy fingerprints.
private fun proof188(file:CameraFile):String? {
    val p=file.captureProof158?.takeIf { it.isNotBlank() }?.removeSuffix("Z") ?: return null
    return if('.' in p)p.trimEnd('0').removeSuffix(".") else p
}

// Retain legacy v1 receipts for weak metadata, downgrade, and interrupted old imports.
// Only let a different strong receipt through when the old success also had evidence.
internal fun seen188(seen:Set<String>,key:String?,legacy:String?,file:CameraFile?=null):Boolean {
    if(key==null)return false
    if(key in seen)return true
    if(legacy==null || legacy !in seen)return false
    if("188:$legacy" !in seen)return true
    // PTP 0x9805 and 0x1008 can differ in timestamp granularity. Treat a
    // whole-second observation as unresolved in this exact parent, never
    // as evidence that a new exposure has arrived or belongs to a peer.
    if(parentAlias189(file,legacy,true)?.let { it in seen }==true)return true
    // A v188 row has only a one-way key. A new whole-second observation
    // cannot rule it out. A precise observation can still exclude the old
    // whole-second key for this exact parent, without guessing a directory.
    if("old189:$legacy" !in seen)return false
    val stamp=file?.captureProof158?.removeSuffix("Z") ?: return true
    if('.' !in stamp)return true
    val whole=digest("receipt188:$legacy:"+stamp.substringBefore('.'))
    return "old189:$whole" in seen
}

internal fun parentAlias189(file:CameraFile?,legacy:String,opposite:Boolean=false):String? {
    val stamp=file?.captureProof158?.takeIf{it.isNotBlank()}?.removeSuffix("Z") ?: return null
    val fractional=('.' in stamp)!=opposite
    return digest("parent189:$legacy:"+stamp.substringBefore('.')+":$fractional")
}

internal data class CameraIntakeBatch(val files: List<CameraFile>, val outputs: Map<Int, AutoOutput>)

internal fun planCameraIntake(
    origin: CameraIntakeOrigin, files: List<CameraFile>, autoDownload: Boolean, studioEnabled: Boolean,
    mode: AutoOutput.Mode, liveRecipe: FinishRecipe?, destination: String, camera: String?,
    alreadySeen: Set<String> = emptySet(), transferredBackfill: Set<Int> = emptySet(), cap: Int = 20,
    delivery:AutoDelivery11=AutoDelivery11.LEGACY, observedBinding:String?=null,
    trustedCaptureEvents:Map<Int,String> = emptyMap(),
    observedSlots234:Map<Int,String> = emptyMap(),
): CameraIntakeBatch {
    val capturing = origin == CameraIntakeOrigin.CAPTURE
    if (!autoDownload && (!capturing || !studioEnabled)) return CameraIntakeBatch(emptyList(), emptyMap())
    val legacyPeer188=hashSetOf<Int>()
    val byHandle = files.filter { it.isPhoto }.distinctBy { it.handle }
        .map { file->
            val slot234=observedSlots234[file.storageId] ?: camera
            val plain=captureFile(file,slot234)
            val proof=trustedCaptureEvents[file.handle]?.takeIf(String::isNotBlank)
            val binding=observedSlots234[file.storageId]?:observedBinding?:camera
            if(capturing&&proof!=null&&binding!=null){
                val unique=digest("capture11\u0000$binding\u0000$proof\u0000"+plain.fingerprint)
                plain.copy(fingerprint=unique,durableKey=unique,legacy188=null)
            }else plain
        }.filter {
            if (!capturing) it.file.handle !in transferredBackfill else {
                val skip=seen188(alreadySeen,it.durableKey,it.legacy188,it.file)
                if(skip && (it.legacy188==null || it.durableKey !in alreadySeen))legacyPeer188+=it.file.handle
                !skip
            }
        }
    val ordered = if (capturing) byHandle else byHandle.sortedByDescending { it.file.handle }
    val chosen = if (capturing) ordered else ordered.take(cap)
    val effects = if (capturing && studioEnabled) liveRecipe else null
    val base=AutoOutput.plan(chosen.map{it.file},mode,effects).toMutableMap()
    val png=effects?.export?.format==StillFormat129.PNG
    val waiting=effects?.export?.pendingOutput154==true
    if(effects!=null&&(png||waiting||delivery!=AutoDelivery11.LEGACY)) {
        val proven=RawJpegPairing.plan(files,trustedCaptureEvents)
        val sourceByHandle=files.associateBy{it.handle}
        for(candidate in chosen){
            val f=candidate.file
            val raw=f.fileName.endsWith(".nef",true)
            val jpeg=f.format==CameraFileFormat.JPEG
            if(!raw&&!jpeg)continue
            // A NEF filename on an explicitly classified JPEG is contradictory.
            if((png||waiting)&&raw&&jpeg){base.remove(f.handle);continue}
            val peer=if(raw)proven.jpegOfRaw[f.handle] else proven.rawOfJpeg[f.handle]
            val paired=sourceByHandle[peer]?.takeIf{p->
                if(raw)p.format==CameraFileFormat.JPEG else p.fileName.endsWith(".nef",true)
            }
            val event=trustedCaptureEvents[f.handle]?.takeIf(String::isNotBlank)
            val stableScope=if(event!=null)observedSlots234[f.storageId]?:observedBinding?:camera else null
            val eventGroup=if(stableScope!=null&&delivery==AutoDelivery11.BOTH){
                RawJpegPairing.baseNameOf(f.fileName)?.let{digest("eventgroup11\u0000$stableScope\u0000$event\u0000$it")}
            }else null
            val internalDelivery=when {
                // JPEG retention is independent of the source for the finished copy.
                // Even an unpaired JPEG cannot own a future full PNG job.
                png&&jpeg&&delivery==AutoDelivery11.BOTH -> AutoDelivery11.QUICK
                png&&jpeg&&delivery!=AutoDelivery11.QUICK -> null
                eventGroup!=null -> if(raw)AutoDelivery11.FULL else AutoDelivery11.QUICK
                paired==null -> delivery
                delivery==AutoDelivery11.BOTH -> if(raw)AutoDelivery11.FULL else AutoDelivery11.QUICK
                waiting&&delivery==AutoDelivery11.LEGACY&&jpeg -> null
                delivery==AutoDelivery11.FULL&&jpeg -> null
                delivery==AutoDelivery11.QUICK&&raw -> null
                else -> delivery
            }
            val retained=base[f.handle]?.copy(recipe=null)
            if(internalDelivery==null){
                if(retained==null)base.remove(f.handle) else base[f.handle]=retained
                continue
            }
            var unresolved189=false
            val group=eventGroup?:paired?.takeIf{delivery==AutoDelivery11.BOTH}?.let{p->
                val (rr,jj)=if(raw)f to p else p to f
                val scoped234=observedSlots234[f.storageId] ?: camera
                val scope=scoped234?.let{"camera:$it"}?:observedBinding?.let{"binding:$it"}
                    ?:return@let null
                val event=trustedCaptureEvents[rr.handle].orEmpty()
                val proof=if(scoped234?.startsWith("usb:")==true && event.isEmpty()){
                    if(p.handle !in legacyPeer188)proof188(rr) ?: proof188(jj)
                    else {
                        val prior=captureFile(p,scoped234)
                        val coarse=prior.legacy188 ?: prior.durableKey
                        if(coarse==null || "188:$coarse" !in alreadySeen)null
                        else {
                            // A peer has lost metadata. Only restore its original grouping
                            // when the exact receipt identity using this stamp was accepted.
                            // Never attach a conflicting NEF to an old bare (pre-188) group.
                            val candidate=captureFile(p.copy(captureProof158=f.captureProof158),scoped234)
                            if(candidate.legacy188!=coarse || candidate.durableKey !in alreadySeen){
                                unresolved189=true
                                return@let null
                            }
                            proof188(f)
                        }
                    }
                }else null
                digest("paired11\u0000$scope\u0000"+fileFingerprint(rr)+"\u0000"+fileFingerprint(jj)+"\u0000"+event+
                    (proof?.let { "\u0000stamp188:$it" } ?: ""))
            }
            // Without a stable group, keep independent records rather than make a full ticket
            // wait on a companion that cannot be attached reliably.
            if(!png&&!unresolved189&&paired!=null&&delivery==AutoDelivery11.BOTH&&group==null){
                base[f.handle]=AutoOutput(mode!=AutoOutput.Mode.NEF,raw&&mode!=AutoOutput.Mode.JPEG,effects,
                    delivery=delivery)
            }else{
                base[f.handle]=AutoOutput(mode!=AutoOutput.Mode.NEF,raw&&mode!=AutoOutput.Mode.JPEG,effects,
                    delivery=internalDelivery,pairedDeliveryGroup=group)
            }
        }
    }
    val outputs = base.mapValues { (handle, plan) ->
        val key = chosen.first { it.file.handle == handle }
        plan.copy(studioQueue = plan.recipe != null, originalDestination = destination,
            preserveOriginal = capturing && studioEnabled && effects == null,
            captureFingerprint = key.fingerprint.takeIf { capturing },
            captureReceipt = key.durableKey.takeIf { capturing },
            legacyReceipt188 = key.legacy188.takeIf { capturing })
    }
    val accepted=chosen.map { it.file }.filter { it.handle in outputs }
    return CameraIntakeBatch(if(delivery==AutoDelivery11.BOTH)accepted.sortedBy{
        val out=outputs[it.handle]
        if(out?.pairedDeliveryGroup!=null&&out.delivery==AutoDelivery11.QUICK)0 else 1
    }else accepted, outputs)
}
