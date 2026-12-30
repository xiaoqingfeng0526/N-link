package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11
import com.nikonlink.app.camera.gallery.studio.finish.StillFormat129
import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

enum class UsbIntakeStatus { OFF, WAITING, INDEXING, LISTENING, RETRYING }

/** Frozen at the object's first notification, or first observation for a silent camera. */
internal data class UsbChoice45(val generation: Long?, val output: CameraIntakeChoice11)

/** Observation only. A valid empty roster is distinct from a failed read. */
internal interface UsbIntakeRoster83 {
    fun card83(storage:Int, handles:Set<Int>)
}

/**
 * One writer scans a single USB session. Events are wakeups, never permission
 * to download a handle. A non-additive change also requires a new ObjectAdded
 * and an unchanged independent photo on that card. No shutter receipt is invented.
 */
internal class UsbIntakeMonitor(
    private val wire: IntakeWire,
    private val port: CaptureReadPort,
    private val now: () -> Long,
    private val snapshot: () -> UsbChoice45,
    private val selected: () -> Boolean,
    private val witnessRead: (suspend (Int) -> CameraFile?)? = null,
    private val notice: (String) -> Unit = {},
    private val deliver: suspend (List<CameraFile>, UsbChoice45, () -> Boolean) -> Unit,
) {
    init { require(wire.channel == IntakeChannel.USB) }

    private data class Accepted(val file:CameraFile,val choice:UsbChoice45,val at:Long,val auto:Boolean,
                                val awaitingPng:Boolean=false)
    // Same USB epoch and card only. Once a submitted single leaves the short
    // history, its existing observed-handle slot retains just enough evidence
    // to re-read that object and apply the original retention policy. Never
    // retain the edit, a bitmap, or an automatic generation in this slot.
    private class Submitted(file:CameraFile, output:CameraIntakeChoice11, val awaitingPng:Boolean) {
        val time=requireNotNull(file.captureTimeMillis)
        val name=file.fileName
        private val size=file.size
        private val format=file.format
        private val code=file.formatCode
        private val proof=file.captureProof158
        private val mode=output.mode
        private val delivery=output.delivery
        private val destination=output.destination
        fun restore(storage:Int, handle:Int)=Accepted(
            CameraFile(handle,name,size,code,storage,format,time,captureProof158=proof),
            UsbChoice45(null,CameraIntakeChoice11(null,delivery,mode,destination)),0L,true,awaitingPng)
    }
    private class Card(var last:Set<Int>, val startOrder:Long) {
        var gap=false
        var proofRetries=0
        // Retain a bounded metadata history, including removed handles. A
        // fresh ObjectAdded may refer to a reused slot or just a replay.
        val known=linkedMapOf<Int,CameraFile>()
        val anchors=linkedMapOf<Int,CameraFile>()
        fun witness(file:CameraFile) {
            if(file.isPhoto && file.size>0 && file.fileName.isNotBlank() &&
                (file.captureTimeMillis ?: 0L)>0 && file.storageId!=0) {
                known.remove(file.handle)
                known[file.handle]=file
                while(known.size>512)known.remove(known.keys.first())
                anchors[file.handle]=file
                while(anchors.size>2)anchors.remove(anchors.keys.first())
            }
        }
        val observed = last.associateWithTo(linkedMapOf<Int,Submitted?>()) { null }
        val singles=linkedMapOf<Int,Accepted>()
        // Bound retained choices, not photos. Sharing requires full equality of
        // generation, recipe, destination, retention mode and delivery. Each
        // handle keeps its own identity and deadline in singles (256 per card).
        private val pngChoices243=linkedMapOf<UsbChoice45,MutableSet<Int>>()
        fun releasePng(handle:Int) {
            pngChoices243.entries.removeAll { (_,ids)->ids.remove(handle);ids.isEmpty() }
        }
        fun waitForPng(handle:Int,choice:UsbChoice45) {
            releasePng(handle)
            val ids=pngChoices243.remove(choice) ?: linkedSetOf()
            ids.add(handle)
            pngChoices243[choice]=ids
            while(pngChoices243.size>8)pngChoices243.remove(pngChoices243.keys.first())
        }
        fun pendingPng(handle:Int)=pngChoices243.entries.firstOrNull{handle in it.value}?.key
        fun expirePng(at:Long) {
            pngChoices243.entries.removeAll { (_,ids)->
                ids.removeAll { id->singles[id]?.let{at-it.at>60_000L}!=false }
                ids.isEmpty()
            }
        }
        var hasSubmitted=false
        fun forget(handle:Int) {
            releasePng(handle)
            singles.remove(handle)
            observed[handle]=null
        }
    }
    private fun UsbChoice45.basicDownload() =
        generation==null || output.recipe==null || (output.delivery==AutoDelivery11.LEGACY &&
            output.recipe?.export?.pendingOutput154!=true)

    private fun UsbChoice45.needsPng() = generation!=null &&
        output.recipe?.export?.format==StillFormat129.PNG && output.delivery!=AutoDelivery11.QUICK

    private fun Candidate.singleCanStart():Boolean {
        val f=file ?: return false
        if(choice.needsPng())return false
        return when {
            f.format==CameraFileFormat.JPEG -> choice.basicDownload() || choice.output.delivery==AutoDelivery11.QUICK
            f.fileName.endsWith(".nef",true) -> choice.basicDownload() && choice.output.mode==AutoOutput.Mode.NEF
            else -> false
        }
    }

    private fun UsbChoice45.ignoreSingleJpeg()=!needsPng() && basicDownload() && output.mode==AutoOutput.Mode.NEF

    private fun remember(key:Key,c:Candidate,at:Long) {
        val f=requireNotNull(c.file)
        if((f.captureTimeMillis?:0L)<=0L || (f.format!=CameraFileFormat.JPEG && !f.fileName.endsWith(".nef",true)))return
        val card=cards.getValue(key.storage)
        val accepted=card.singles
        // A submitted automatic edit is never replayed for its later companion.
        // Only retention policy is needed. Do not pin old recipes or per-face state.
        val auto=c.choice.generation!=null && c.choice.output.recipe!=null &&
            !(f.format==CameraFileFormat.JPEG && c.choice.ignoreSingleJpeg())
        val policy=if(auto)c.choice.copy(output=c.choice.output.copy(recipe=null)) else c.choice
        val awaiting=f.format==CameraFileFormat.JPEG && c.choice.needsPng()
        if(awaiting)card.waitForPng(key.handle,c.choice) else card.releasePng(key.handle)
        accepted[key.handle]=Accepted(f,policy,at,auto,awaiting)
        while(accepted.size>256) {
            val id=accepted.keys.first()
            val evicted=accepted.remove(id)!!
            card.releasePng(id)
            if(evicted.auto) {
                card.observed[id]=Submitted(evicted.file,evicted.choice.output,evicted.awaitingPng)
                card.hasSubmitted=true
            }
        }
    }
    private data class Key(val storage:Int, val handle:Int)
    private class Candidate(val choice:UsbChoice45, val since:Long, val order:Long, val recovered:Boolean) {
        var placeholder:String?=null
        var file:CameraFile?=null
        var retryAfter=0L
        var retries=0
        var lateChecks=0
    }
    private data class Hint(val at:Long, val choice:UsbChoice45, val order:Long,
                            val cardEvent:Boolean=false)
    private var nextOrder = 0L
    private val cards=mutableMapOf<Int,Card>()
    private val pending=linkedMapOf<Key,Candidate>()
    private val signals=Any()
    private val hints=linkedMapOf<Int,Hint>()
    @Volatile private var revision=0L
    private var basedOn=0L
    private var quietUntil=0L

    fun signal(code:Int, args:List<Int>):Boolean {
        if(!selected() || port.wire!=wire)return false
        when(code) {
            CaptureAcquisition.STORE_ADDED,CaptureAcquisition.STORE_REMOVED -> synchronized(signals) {
                // A card replacement invalidates pending metadata, even if it
                // reuses every handle and the storage ID from the previous card.
                revision++
                hints.clear()
            }
            PtpConstants.EVENT_OBJECT_ADDED,PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM -> {
                val handle=args.firstOrNull()
                if(handle!=null && handle!=0 && handle!=PtpConstants.NIKON_EVENT_HANDLE_NONE) {
                    val choice=snapshot()
                    synchronized(signals) {
                        val cardEvent=code==PtpConstants.EVENT_OBJECT_ADDED
                        val prior=hints[handle]
                        if(prior==null || cardEvent && !prior.cardEvent)
                            hints[handle]=Hint(now(),choice,nextOrder++,cardEvent)
                        while(hints.size>512) hints.remove(hints.keys.first())
                    }
                }
            }
            PtpConstants.EVENT_CAPTURE_COMPLETE,PtpConstants.EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM -> Unit
            else -> return false
        }
        return true
    }

    private suspend fun <T> tryRead(ms:Long, read:suspend ()->T?):T? =
        try { withTimeoutOrNull(ms){read()} }
        catch(e:CancellationException){throw e}
        catch(_:Exception){null}

    // Two metadata-only anchors at initial indexing. A surviving handle alone
    // cannot establish continuity, since another card can reuse its number.
    private suspend fun seed(card:Card,storage:Int,valid:()->Boolean) {
        val read=witnessRead ?: return
        if(card.last.isEmpty())return
        val handles=card.last.toList()
        for(handle in listOf(handles.last(),handles.first(),handles[handles.size/2]).distinct()) {
            if(card.anchors.size>=2 || !valid())break
            if(handle==0 || handle==PtpConstants.NIKON_EVENT_HANDLE_NONE)continue
            val file=tryRead(1200L){read(handle)} ?: continue
            if(file.handle==handle && file.storageId==storage)card.witness(file)
        }
    }

    private enum class Continuity { PROVEN, UNAVAILABLE, CHANGED }
    // captureProof158 is supplied only after whole-string validation. Never infer
    // a newer exposure from a different parent, timezone suffix, or added precision.
    private fun laterFraction189(old:CameraFile,file:CameraFile):Boolean {
        if(old.captureTimeMillis!=file.captureTimeMillis || (old.captureTimeMillis?:0L)<=0L)return false
        val first=old.captureProof158 ?: return false
        val last=file.captureProof158 ?: return false
        val dot=first.indexOf('.')
        if(dot<17 || first.length!=last.length || !last.startsWith(first.substring(0,dot+1)))return false
        val start=dot+1
        val end=if(first.endsWith("Z"))first.lastIndex else first.length
        if(end-start !in 1..9 || first.endsWith("Z")!=last.endsWith("Z"))return false
        for(i in start until end)if(first[i] !in '0'..'9' || last[i] !in '0'..'9')return false
        return last>first
    }

    private suspend fun continuity(card:Card,handles:Set<Int>,strict189:Boolean,valid:()->Boolean):Continuity {
        val read=witnessRead ?: return Continuity.CHANGED
        var status=Continuity.CHANGED
        val surviving=card.anchors.filterKeys{it in handles}
        val check=surviving.ifEmpty {
            card.known.entries.filter{it.key in handles && it.key in card.last}.takeLast(2)
                .associate{it.key to it.value}
        }
        for((handle,prior) in check) {
            if(handle !in handles || !valid())continue
            val witness=tryRead(1500L){read(handle)}
            if(witness==null || witness.size<=0 || witness.fileName.isBlank()) {
                if(status!=Continuity.PROVEN)status=Continuity.UNAVAILABLE
                continue
            }
            if(fileFingerprint(prior)!=fileFingerprint(witness) ||
                conflictingCapture159(prior,witness))return Continuity.CHANGED
            if((strict189 || !prior.captureProof158.isNullOrBlank()) &&
                (prior.captureProof158.isNullOrBlank() || witness.captureProof158.isNullOrBlank())){
                if(status!=Continuity.PROVEN)status=Continuity.UNAVAILABLE
                continue
            }
            // A matching first anchor must not overrule a changed second one.
            status=Continuity.PROVEN
        }
        return status
    }

    private fun skipped()=notice("卡内目录有变化，部分照片无法确认是新拍的，已跳过。请在图库手动选择。")

    private fun drop(storage:Int) {
        cards.remove(storage)
        if(pending.keys.removeAll{it.storage==storage})skipped()
    }

    fun delayMillis(status:UsbIntakeStatus):Long = when {
        pending.isNotEmpty() && pending.values.any{it.file!=null || it.retryAfter<=now()+500} -> 320L
        now()<quietUntil -> 450L
        status==UsbIntakeStatus.RETRYING -> 1800L
        else -> 4500L
    }

    // One live card only. Ambiguity at any time keeps the entire collision on the old path.
    private fun extraPairs158(files:List<CameraFile>):Map<Int,Int> {
        if(files.size<4)return emptyMap()
        val mates=mutableMapOf<Int,Int>()
        for((base,group) in files.groupBy{RawJpegPairing.baseNameOf(it.fileName)}) {
            if(base==null || group.size<4 || group.size%2!=0 ||
                group.map{it.handle}.toSet().size!=group.size ||
                group.any{ (it.captureTimeMillis?:0L)<=0L || it.storageId==0 || it.storageId==-1 ||
                    it.captureProof158.isNullOrBlank() ||
                    it.fileName.any{c->c=='/' || c=='\\' || c==':' || c.isISOControl()} })continue
            val shots=group.groupBy{it.captureTimeMillis}.values
            if(shots.any{pair->
                pair.size!=2 || pair[0].captureProof158!=pair[1].captureProof158 ||
                    pair.none{it.format==CameraFileFormat.RAW && it.fileName.endsWith(".nef",true)} ||
                    pair.none{it.format==CameraFileFormat.JPEG &&
                        (it.fileName.endsWith(".jpg",true) || it.fileName.endsWith(".jpeg",true))} ||
                    RawJpegPairing.plan(pair).isEmpty
            })continue
            for(pair in shots) {
                mates[pair[0].handle]=pair[1].handle
                mates[pair[1].handle]=pair[0].handle
            }
        }
        return mates
    }

    // Only rank work which already passed all intake checks in this scan. A slow
    // placeholder must not hold up other frames. The first observed order (or
    // first inventory order on silent bodies) wins over roster and settings order.
    private fun dispatch164(ready:Map<UsbChoice45,List<Key>>,split:Set<Key>):List<Pair<UsbChoice45,List<Key>>> {
        class Batch(val choice:UsbChoice45)
        val units=mutableListOf<Pair<Batch,List<Key>>>()
        for((choice,all) in ready) for(slot in all.groupBy {
            it.storage to if(it in split) pending.getValue(it).file?.captureTimeMillis else null
        }.values) {
            val scope=Batch(choice)
            // Never break up a name group: re-planning only a subset could
            // manufacture a pair from two members of an ambiguous group.
            for(unit in slot.groupBy {
                RawJpegPairing.baseNameOf(requireNotNull(pending.getValue(it).file).fileName) ?: it
            }.values) units += scope to unit.sortedBy { pending.getValue(it).order }
        }
        val result=mutableListOf<Pair<UsbChoice45,List<Key>>>()
        var previous:Batch?=null
        var run=mutableListOf<Key>()
        for((scope,keys) in units.sortedBy { pending.getValue(it.second.first()).order }) {
            // Merge adjacent deliveries only within the exact original scope.
            if(previous!==scope) {
                run=mutableListOf()
                result+=scope.choice to run
                previous=scope
            }
            run.addAll(keys)
        }
        return result
    }

    suspend fun scan(awakened:Boolean=false):UsbIntakeStatus {
        currentCoroutineContext().ensureActive()
        val epoch=revision
        fun valid()=selected() && port.wire==wire && epoch==revision
        if(!valid())return UsbIntakeStatus.WAITING
        if(awakened)quietUntil=now()+1600L
        if(basedOn!=epoch) {
            cards.clear()
            if(pending.isNotEmpty())skipped()
            pending.clear()
            basedOn=epoch
        }
        val ids=decodeIntakeVector(tryRead(10_000){port.storages()})
        if(ids==null) {
            cards.values.forEach{it.gap=true}
            return UsbIntakeStatus.RETRYING
        }
        if(!valid())return UsbIntakeStatus.INDEXING
        (cards.keys-ids).forEach(::drop)
        if(ids.isEmpty())return UsbIntakeStatus.RETRYING
        var incomplete=false
        val checked=mutableSetOf<Int>()
        for(storage in ids) {
            val handles=decodeIntakeVector(tryRead(15_000){port.objects(storage)})
            currentCoroutineContext().ensureActive()
            if(!valid())return UsbIntakeStatus.INDEXING
            if(handles==null) {
                cards[storage]?.gap=true
                incomplete=true
                continue
            }
            (port as? UsbIntakeRoster83)?.card83(storage,java.util.Collections.unmodifiableSet(handles))
            val card=cards[storage]
            if(card==null) {
                // An event before the first complete inventory is never evidence.
                val baseline=Card(handles,synchronized(signals){nextOrder})
                cards[storage]=baseline
                seed(baseline,storage,::valid)
                if(!valid())return UsbIntakeStatus.INDEXING
                checked+=storage
                continue
            }
            val mixed=card.gap || !handles.containsAll(card.last)
            val fresh=handles.filter{it!=0 && it!=PtpConstants.NIKON_EVENT_HANDLE_NONE && it !in card.observed}
            // A handle never proves novelty by itself. A valid replay of a
            // previous notification can only re-open a slot if this camera
            // reports a newer photo AND an independent survivor still matches.
            val reused=linkedMapOf<Int,Pair<CameraFile,Hint>>()
            var strict189=false
            if(witnessRead!=null) {
                val repeats=synchronized(signals) {
                    hints.filter { (id,h) ->
                        h.cardEvent && id in handles && id in card.observed &&
                            h.order>=card.startOrder && now()-h.at in 0L..30_000L
                    }
                }
                for((id,hint) in repeats) {
                    val old=card.known[id]
                    if(old==null) {
                        if(id !in card.last)skipped()
                        synchronized(signals){hints.remove(id,hint)}
                        continue
                    }
                    val file=tryRead(1500L){witnessRead.invoke(id)}
                    if(!valid())return UsbIntakeStatus.INDEXING
                    if(file==null || file.size<=0 || file.fileName.isBlank()) {
                        incomplete=true
                        if(now()-hint.at>=25_000L)skipped()
                        continue
                    }
                    val later=laterFraction189(old,file)
                    if(!later && fileFingerprint(file)==fileFingerprint(old)) {
                        synchronized(signals){hints.remove(id,hint)}
                        continue
                    }
                    if(!file.isPhoto || file.storageId!=storage || file.handle!=id ||
                        (!later && (file.captureTimeMillis?:0L)<=(old.captureTimeMillis?:0L)) ||
                        cards.any{(other,c)->other!=storage && id in c.observed}) {
                        skipped()
                        synchronized(signals){hints.remove(id,hint)}
                        continue
                    }
                    if(later)strict189=true
                    reused[id]=file to hint
                }
            }
            val needsProof=mixed || reused.isNotEmpty() ||
                (fresh.isNotEmpty() && card.anchors.isNotEmpty() && witnessRead!=null)
            val other=if(reused.isEmpty())handles else handles-reused.keys
            val proof=if(needsProof)continuity(card,other,strict189,::valid) else Continuity.PROVEN
            if(!valid())return UsbIntakeStatus.INDEXING
            if(proof==Continuity.UNAVAILABLE && ++card.proofRetries<=3) {
                incomplete=true
                continue
            }
            card.proofRetries=0
            if(proof!=Continuity.PROVEN) {
                val waiting=pending.keys.removeAll{it.storage==storage}
                if(waiting || fresh.isNotEmpty() || reused.isNotEmpty())skipped()
                val reset=Card(handles,synchronized(signals){nextOrder})
                for(handle in card.observed.keys)reset.observed[handle]=null
                cards[storage]=reset
                seed(reset,storage,::valid)
                if(!valid())return UsbIntakeStatus.INDEXING
                checked+=storage
                continue
            }
            if(mixed) {
                val lost=pending.keys.removeAll{it.storage==storage && it.handle !in handles}
                if(lost)skipped()
                card.singles.keys.retainAll(handles)
                if(card.hasSubmitted)for(entry in card.observed.entries) {
                    if(entry.value!=null && entry.key !in handles)entry.setValue(null)
                }
                card.anchors.keys.retainAll(handles)
            }
            card.gap=false
            for((id,entry) in reused) {
                val (file,hint)=entry
                synchronized(signals){hints.remove(id,hint)}
                card.forget(id)
                card.witness(file)
                pending[Key(storage,id)]=Candidate(hint.choice,now(),hint.order,true).also{it.file=file}
            }
            for(handle in fresh) {
                card.observed[handle]=null
                val hint=synchronized(signals) {
                    hints.remove(handle)?.takeIf{it.order>=card.startOrder && now()-it.at in 0L..30_000L}
                        ?: Hint(now(),snapshot(),nextOrder++)
                }
                if(mixed && (!hint.cardEvent ||
                    cards.any{(other,c)->other!=storage && handle in c.observed})) {
                    skipped()
                    continue
                }
                pending[Key(storage,handle)]=Candidate(hint.choice,now(),hint.order,mixed)
            }
            card.last=handles
            checked+=storage
        }
        synchronized(signals) {
            val cutoff=now()-30_000
            hints.entries.removeAll{it.value.at<cutoff}
        }
        // More new handles than this scan can inspect: prefer the earliest
        // accepted signals even when the camera enumerates newest first.
        val budget=48
        if(pending.size>budget) {
            val bySignal=pending.mapTo(ArrayList(pending.size)) { it.toPair() }
            bySignal.sortWith(compareBy({it.second.retries},{it.second.order}))
            // A permanent stream of new handles could starve every retry. Only
            // when the oldest due retry could miss this scan, reserve the last
            // slot. Count waiting candidates here too: their deadline can pass
            // during a slow read. The actual read still checks retryAfter.
            val at=now()
            var count=0
            var last=-1
            var oldest=-1
            for((i,entry) in bySignal.withIndex()) {
                val (key,c)=entry
                if(key.storage !in checked || c.file!=null)continue
                if(++count==budget)last=i
                if(c.retries==0 || c.retryAfter>at)continue
                val prior=bySignal.getOrNull(oldest)?.second
                if(prior==null || c.retryAfter<prior.retryAfter ||
                    c.retryAfter==prior.retryAfter && c.order<prior.order)oldest=i
            }
            if(last>=0 && oldest>last)bySignal.add(last,bySignal.removeAt(oldest))
            pending.clear()
            pending.putAll(bySignal)
        }
        var remaining=budget
        val iterator=pending.iterator()
        while(iterator.hasNext()) {
            val (key,candidate)=iterator.next()
            if(key.storage !in checked || candidate.file!=null || candidate.retryAfter>now())continue
            if(remaining--<=0)break
            if(!valid())return UsbIntakeStatus.INDEXING
            val file=tryRead(8_000){port.photo(key.handle)}
            currentCoroutineContext().ensureActive()
            if(!valid())return UsbIntakeStatus.INDEXING
            when {
                file!=null && (file.handle!=key.handle || file.formatCode==0x3001) -> {
                    if(file.handle!=key.handle)skipped()
                    iterator.remove()
                }
                file==null || file.size<=0L || file.fileName.isBlank() -> {
                    // An ObjectAdded often precedes the final ObjectInfo. Never
                    // promote zero-length placeholders or consume them as done.
                    file?.fileName?.let(RawJpegPairing::baseNameOf)?.let{candidate.placeholder=it}
                    candidate.retries++
                    candidate.retryAfter=now()+when(candidate.retries){in 1..5->260L;in 6..10->1100L;else->4800L}
                    incomplete=true
                }
                file.storageId!=key.storage || !file.isPhoto -> {
                    if(candidate.recovered)skipped()
                    iterator.remove()
                }
                candidate.recovered && ((file.captureTimeMillis?:0L)<=0L ||
                    cards.any{(other,c)->other!=key.storage && key.handle in c.observed}) -> {
                    skipped()
                    iterator.remove()
                }
                else -> {
                    candidate.file=file
                    cards.getValue(key.storage).witness(file)
                }
            }
        }
        // Pair across per-object preference changes only with real capture evidence.
        // Both files then use the first notification, even if roster order is reversed.
        val available=pending.filter{it.key.storage in checked && it.value.file!=null}
        val current=now()
        cards.values.forEach { it.expirePng(current) }
        val ready=linkedMapOf<UsbChoice45,MutableList<Key>>()
        val singles=mutableSetOf<Key>()
        val skip=mutableListOf<Key>()
        var lateReads=4 // avoid stalling a burst on many old ObjectInfo calls
        val completedMates=mutableMapOf<Key,Int>()
        val split158=mutableSetOf<Key>()
        fun forgetMate(key:Key) {
            completedMates[key]?.let { cards.getValue(key.storage).forget(it) }
        }
        for((storage,entries) in available.entries.groupBy{it.key.storage}) {
            val unresolved=pending.filter{it.key.storage==storage && it.value.file==null}.values
            val card=cards.getValue(storage)
            val history=card.singles
            history.entries.removeAll{!it.value.auto && current-it.value.at>60_000L}
            val incoming=entries.map{requireNotNull(it.value.file)}
            fun keyOf(f:CameraFile)=RawJpegPairing.baseNameOf(f.fileName) to f.captureTimeMillis
            val stamps=incoming.mapTo(hashSetOf(),::keyOf)
            // A different shot can legitimately reuse the same basename. Only
            // bring older decisions into the normal pairing check for an exact time.
            val priorByHandle=history.filterValues{keyOf(it.file) in stamps}.toMutableMap()
            if(card.hasSubmitted) {
                val times=incoming.mapNotNullTo(hashSetOf()){it.captureTimeMillis}
                for((id,submitted) in card.observed) {
                    if(submitted==null || submitted.time !in times)continue
                    val base=RawJpegPairing.baseNameOf(submitted.name) ?: continue
                    if((base to submitted.time) in stamps)priorByHandle[id]=submitted.restore(storage,id)
                }
            }
            val members=incoming+priorByHandle.values.map { it.file }
            val pairs=RawJpegPairing.plan(members)
            val extra=if(unresolved.isEmpty()) extraPairs158(members) else emptyMap()
            for(id in extra.keys)split158+=Key(storage,id)
            val waitingPng=priorByHandle.values.filter{it.awaitingPng}.mapTo(hashSetOf()){keyOf(it.file)}
            for((key,c) in entries) {
                val mate=pairs.jpegOfRaw[key.handle] ?: pairs.rawOfJpeg[key.handle] ?: extra[key.handle]
                val f=requireNotNull(c.file)
                val prior=mate?.let(priorByHandle::get)
                if(prior!=null && (f.fileName.endsWith(".nef",true) || f.format==CameraFileFormat.JPEG)) {
                    // A confirmed companion may add a requested card original, but
                    // never run the same QUICK/FULL delivery a second time. An
                    // earlier ignored JPEG in NEF-only mode froze the choice only.
                    if(key in split158 || prior.awaitingPng || prior.file.handle !in history || current-prior.at>60_000L) {
                        // The handle may have been recycled while metadata was incomplete.
                        // Recheck only this matching prior object, never the whole card.
                        if(c.retryAfter>current || lateReads==0){incomplete=true;continue}
                        lateReads--
                        val original=tryRead(1500L){port.photo(prior.file.handle)}
                        currentCoroutineContext().ensureActive()
                        if(!valid())return UsbIntakeStatus.INDEXING
                        if(original==null || original.size<=0L || original.fileName.isBlank()) {
                            if(++c.lateChecks<3) {
                                c.retryAfter=now()+1100L
                                incomplete=true
                                continue
                            }
                            if(prior.awaitingPng)notice("无法核对配对原件，未自动生成 PNG。请在图库选择 NEF。") else skipped()
                            skip+=key
                            continue
                        }
                        if(original.format!=prior.file.format || fileFingerprint(original)!=fileFingerprint(prior.file) ||
                            conflictingCapture159(original,prior.file) || conflictingCapture159(original,f) ||
                            (key in split158 && original.captureProof158!=prior.file.captureProof158)) {
                            if(prior.awaitingPng)notice("配对照片已变化，未自动生成 PNG。请在图库选择 NEF。") else skipped()
                            skip+=key
                            card.forget(prior.file.handle)
                            continue
                        }
                    }
                    completedMates[key]=prior.file.handle
                    val previous=prior.choice.output
                    if(prior.awaitingPng){
                        val frozen=card.pendingPng(prior.file.handle)
                        if(frozen!=null && now()-prior.at in 0L..60_000L &&
                            frozen.generation==c.choice.generation && frozen.generation==snapshot().generation &&
                            f.format==CameraFileFormat.RAW && f.fileName.endsWith(".nef",true)){
                            // The JPEG may already own a QUICK ticket. Never replay it or
                            // adopt its address; this NEF receives a new independent receipt.
                            val role=if(frozen.output.delivery==AutoDelivery11.BOTH)AutoDelivery11.FULL else frozen.output.delivery
                            val full=frozen.copy(output=frozen.output.copy(delivery=role))
                            ready.getOrPut(full){mutableListOf()}.add(key)
                            notice("已匹配迟到的 NEF，请在出片队列查看 PNG 进度。")
                            continue
                        }
                        notice("NEF 到达时原出片设置已不可用，未补交 PNG。请在图库选择 NEF。")
                    }else if(prior.file.format==CameraFileFormat.JPEG && prior.auto &&
                        (previous.delivery==AutoDelivery11.BOTH ||
                            previous.delivery==AutoDelivery11.FULL))
                        notice("NEF 迟于出片请求到达，已排队的高画质版仍使用 JPEG。需要 RAW 显影时请在图库选择 NEF。")
                    val retainMode=if(f.format==CameraFileFormat.JPEG)AutoOutput.Mode.JPEG else AutoOutput.Mode.NEF
                    when {
                        !prior.auto && prior.file.format==CameraFileFormat.JPEG && prior.choice.ignoreSingleJpeg() ->
                            ready.getOrPut(prior.choice){mutableListOf()}.add(key)
                        previous.mode!=AutoOutput.Mode.BOTH && previous.mode!=retainMode -> skip+=key
                        else -> {
                            val retain=UsbChoice45(null,previous.copy(recipe=null,
                                delivery=AutoDelivery11.LEGACY,mode=retainMode))
                            ready.getOrPut(retain){mutableListOf()}.add(key)
                        }
                    }
                    continue
                }
                if(mate==null && f.format==CameraFileFormat.RAW && f.fileName.endsWith(".nef",true) &&
                    keyOf(f) in waitingPng){
                    // An ambiguous match cannot replace an earlier arm or duplicate a quick copy.
                    notice("无法唯一匹配迟到的 NEF，未补交 PNG。请在图库选择 NEF。")
                    if(c.choice.output.mode==AutoOutput.Mode.JPEG)skip+=key
                    else ready.getOrPut(UsbChoice45(null,c.choice.output.copy(recipe=null,
                        delivery=AutoDelivery11.LEGACY,mode=AutoOutput.Mode.NEF))){mutableListOf()}.add(key)
                    continue
                }
                val peer=mate?.let{available[Key(storage,it)]}
                if(peer==null && f.format==CameraFileFormat.JPEG && c.choice.ignoreSingleJpeg()) {
                    remember(key,c,current)
                    skip+=key
                    continue
                }
                if(peer==null && !c.singleCanStart()) {
                    val base=RawJpegPairing.baseNameOf(requireNotNull(c.file).fileName)
                    // A known peer can take several retries to publish its size.
                    // An unrelated bad object must not hold the rest of a burst.
                    if(current-c.since<1600L || unresolved.any {
                        val bound=if(base!=null && it.placeholder==base)30_000L else 3200L
                        (it.placeholder==null || it.placeholder==base) && current-c.since<bound
                    })continue
                }
                if(peer==null){
                    singles+=key
                    if(f.format==CameraFileFormat.JPEG && c.choice.output.recipe?.export?.pendingOutput154==true &&
                        c.choice.output.mode==AutoOutput.Mode.JPEG)
                        notice("出片设置待确认，本次单收 JPEG。稍后到达的 NEF 不会替换此票，请在图库从相机卡补收 NEF。")
                    else if(f.format==CameraFileFormat.JPEG && c.choice.needsPng())
                        notice("PNG 需要同次拍摄的 NEF。若未自动匹配，请在图库选择 NEF 补做。")
                }
                val first=if(peer!=null && peer.order<c.order)peer else c
                ready.getOrPut(first.choice){mutableListOf()}.add(key)
            }
        }
        skip.forEach{pending.remove(it);forgetMate(it)}
        // Pairing is card-local. Merging equal choices across slots would turn two
        // unambiguous same-name pairs into four unrelated automatic deliveries.
        for((choice,keys) in dispatch164(ready,split158)) {
            currentCoroutineContext().ensureActive()
            if(!valid())return UsbIntakeStatus.INDEXING
            deliver(keys.map{requireNotNull(pending[it]?.file)},choice,::valid)
            if(!valid())return UsbIntakeStatus.INDEXING
            for(key in keys) {
                val c=pending.remove(key) ?: continue
                forgetMate(key)
                if(key in singles)remember(key,c,now())
            }
        }
        return if(incomplete || pending.values.any{it.file==null})UsbIntakeStatus.RETRYING
            else UsbIntakeStatus.LISTENING
    }
}

/** Re-read ObjectInfo after transfer: the same USB session may survive
 * an in-place card change or handle reuse. A failed check publishes nothing. */
internal fun acceptsUsbDownload46(
    source:CameraFile, actual:CameraFile?, bytes:Long, quickNef:Boolean,
    expectedSession:Int, activeSession:Int?
):Boolean {
    if(activeSession!=expectedSession || actual==null ||
        fileFingerprint(source)!=fileFingerprint(actual) || conflictingCapture159(source,actual))return false
    if(source.size<=0L || bytes !in 1L..source.size)return false
    return bytes==source.size || (quickNef && source.fileName.endsWith(".nef",true))
}

/** Identical card filenames, lengths, times and handles do not identify a camera. */
internal fun captureQueueKey46(file:CameraFile,plan:AutoOutput?):String {
    val id=plan?.captureFingerprint ?: return "handle:"+file.handle
    if(plan.usbSession45==null)return "capture:"+id
    val scope=plan.captureReceipt?.let{"receipt:"+it}
        ?: "session:"+plan.usbSession45+":"+plan.captureEpoch+":"+plan.captureInstanceScope
    return "usb-capture:"+scope+":"+id
}

internal fun usbTicketFile46(directory:java.io.File,current:java.io.File?):java.io.File =
    current ?: java.io.File(directory,"usb46_"+java.util.UUID.randomUUID()+".part")
