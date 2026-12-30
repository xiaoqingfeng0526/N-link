package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class IntakeChannel { USB, WIFI, AP }
internal data class IntakeWire(val channel: IntakeChannel, val connection: Any)
internal data class StudioIntakeActivation(val generation: Long, val since: Long, val enabled: Boolean)
internal data class CompletedShutter(val wire: IntakeWire, val started: Long, val transaction: Int?)
internal data class CaptureBinding(val wire: IntakeWire, val epoch: Long)
internal data class CameraIntakeChoice11(
    val recipe:com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe?,
    val delivery:com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11,
    val mode:AutoOutput.Mode,val destination:String,
)
internal data class CaptureAdmission(val file: CameraFile, val studioGeneration: Long?, val download: Boolean,
    val trustedExposure:String?=null,val choice:CameraIntakeChoice11?=null,val destination62:String?=null)

/** Adapters preserve the response's presence independently of its object count. */
internal interface CaptureReadPort {
    val wire: IntakeWire?
    suspend fun storages(): ByteArray?
    suspend fun objects(storage: Int): ByteArray?
    suspend fun photo(handle: Int): CameraFile?
}

internal fun decodeIntakeVector(data: ByteArray?): Set<Int>? {
    if (data == null || data.size < 4) return null
    val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val size = input.int
    if (size < 0 || size.toLong() * 4 != input.remaining().toLong()) return null
    return buildSet { repeat(size) { add(input.int) } }.takeIf { it.size == size }
}

/** Local observation order, never the camera's wall clock. A read spanning an event cannot
 * make a before-image for it; a later read must not replace its frozen before-image. */
internal class CaptureAcquisition(
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtimeNanos() },
    private val audit: (String) -> Unit = {},
) {
    private data class Card(val generation: Long, val start: Long, val end: Long, val handles: Set<Int>)
    private data class Event(
        val bound: CaptureBinding, val at: Long, val transaction: Int?, val handle: Int?,
        val before: Map<Int, Card>, val cardGenerations: Map<Int, Long>, val activation: StudioIntakeActivation,
        val download: Boolean,val choice:CameraIntakeChoice11?,val destination62:String?,
    )
    private val scans = Mutex()
    private var binding: CaptureBinding? = null
    private var available: Set<Int>? = null
    private val cards = mutableMapOf<Int, Card>()
    private val history = mutableMapOf<Int, ArrayDeque<Card>>()
    private val generations = mutableMapOf<Int, Long>()
    private val topology = mutableMapOf<Int, Long>()
    private var storageChanged = 0L
    private val pending = ArrayDeque<Event>()
    private val waitingForReceipt = linkedMapOf<Pair<Int, Int>, Event>()
    private val receipts = linkedMapOf<Int, CompletedShutter>()
    // A download-only exposure intentionally has no automatic recipe. Its original
    // location still follows its first receipt, including a companion in a later drain.
    private val exposureDestinations62=linkedMapOf<String,String>()
    private val exposureChoices=linkedMapOf<String,CameraIntakeChoice11>()
    private val seen = linkedSetOf<String>()
    private val strongestProofSeen=mutableMapOf<String,String>()

    @Synchronized fun bind(bound: CaptureBinding) {
        if (bound == binding) return
        binding = bound
        available = null
        cards.clear()
        history.clear()
        generations.clear()
        topology.clear()
        storageChanged = 0L
        if (pending.isNotEmpty()) audit("stale_session_pending=${pending.size}")
        pending.clear()
        waitingForReceipt.clear()
        receipts.clear()
        exposureChoices.clear()
        exposureDestinations62.clear()
        seen.clear()
        strongestProofSeen.clear()
    }

    @Synchronized fun receive(
        bound: CaptureBinding, code: Int, args: List<Int>, transaction: Int?,
        activation: StudioIntakeActivation, download: Boolean, arrivedAt: Long = now(), choice:CameraIntakeChoice11?=null, destination62:String?=choice?.destination,
    ): Boolean {
        if (bound != binding) { audit("stale_session_event"); return false }
        val arrival = arrivedAt
        if (code == STORE_ADDED || code == STORE_REMOVED) {
            val storage = args.firstOrNull() ?: return false
            invalidateStorage(storage, replaced = true)
            available = null
            storageChanged = arrival
            audit("storage_topology_changed")
            return false
        }
        if (!activation.enabled && !download) { audit("received_while_off"); return false }
        val handle = when (code) {
            PtpConstants.EVENT_OBJECT_ADDED, PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM ->
                args.firstOrNull()?.takeIf { it != 0 && it != PtpConstants.NIKON_EVENT_HANDLE_NONE } ?: return false
            PtpConstants.EVENT_CAPTURE_COMPLETE, PtpConstants.EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM, APP_COMPLETE -> null
            else -> return false
        }
        queue(Event(bound, arrival, transaction?.takeIf(::validTransaction), handle,
            priorCards(arrival), topology.toMap(), activation, download,choice,destination62))
        return true
    }

    @Synchronized fun confirm(bound: CaptureBinding, shot: CompletedShutter): Boolean {
        if (binding != bound || shot.wire != bound.wire) { audit("stale_shutter_receipt"); return false }
        val id = shot.transaction?.takeIf(::validTransaction) ?: return false
        if (receipts.containsKey(id)) return false
        receipts[id] = shot
        val matched = waitingForReceipt.keys.filter { it.first == id }
        for (key in matched) waitingForReceipt.remove(key)?.let { event ->
            if (event.at >= shot.started) queue(event) else audit("object_preceded_matching_shutter")
        }
        while (receipts.size > 64) receipts.remove(receipts.keys.first())
        return true
    }

    private fun queue(event: Event) {
        if (pending.size >= 256) { pending.removeFirst(); audit("event_buffer_limit") }
        pending.addLast(event)
    }

    private fun invalidateStorage(storage: Int, replaced: Boolean = false) {
        generations[storage] = generation(storage) + 1
        if (replaced) topology[storage] = topology(storage) + 1
        cards.remove(storage)
        history.remove(storage)
    }
    private fun generation(storage: Int) = generations[storage] ?: 0
    private fun topology(storage: Int) = topology[storage] ?: 0
    private fun priorCards(at: Long): Map<Int, Card> = history.mapNotNull { (storage, observations) ->
        observations.lastOrNull { it.end <= at }?.let { storage to it }
    }.toMap()
    private fun beforeCard(event: Event, storage: Int): Card? {
        val frozen = event.before[storage]
        val observed = history[storage]?.lastOrNull { it.end <= event.at }
        return if (observed != null && (frozen == null || observed.end > frozen.end)) observed else frozen
    }
    @Synchronized private fun isBound(bound: CaptureBinding) = binding == bound

    private suspend fun <T> read(budget: Long, request: suspend () -> T?): T? = try {
        withTimeoutOrNull(budget) { request() }
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { null }

    /** Only the small raw roster reads are needed here. Legacy backfill still uses its
     * existing photo-list path, including a usable subset from partial searches. */
    suspend fun refresh(bound: CaptureBinding, port: CaptureReadPort) = scans.withLock {
        if (!isBound(bound) || port.wire != bound.wire) return@withLock
        val requested = now()
        val ids = decodeIntakeVector(read(10_000) { port.storages() })
        synchronized(this) {
            if (binding != bound || port.wire != bound.wire || storageChanged > requested) return@withLock
            if (ids == null) {
                // A failed inventory is not an empty camera and cannot bridge a later delta.
                cards.keys.toList().forEach { invalidateStorage(it) }
                available = null
                audit("storage_roster_failed")
                return@withLock
            }
            (available.orEmpty() + cards.keys).filterNot { it in ids }.forEach { invalidateStorage(it, replaced = true) }
            available = ids
            if (ids.isEmpty()) audit("no_reported_storages")
        }
        for (storage in ids.orEmpty()) {
            val beforeRead = synchronized(this) {
                if (binding != bound || storageChanged > requested || port.wire != bound.wire) return@withLock
                generation(storage) to now()
            }
            val handles = decodeIntakeVector(read(15_000) { port.objects(storage) })
            val observedAt = now()
            synchronized(this) {
                if (binding != bound || storageChanged > requested || port.wire != bound.wire) return@withLock
                if (generation(storage) != beforeRead.first) return@synchronized
                if (handles == null) {
                    invalidateStorage(storage)
                    audit("card_${storage}_roster_failed")
                } else {
                    val previous = cards[storage]
                    if (previous != null && !handles.containsAll(previous.handles)) {
                        // Could be removal, a replaced card, or a partial response: never prove
                        // arrivals across the break. This read starts a new baseline instead.
                        invalidateStorage(storage, replaced = true)
                        audit("card_${storage}_continuity_lost")
                    }
                    val sample = Card(generation(storage), beforeRead.second, observedAt, handles)
                    cards[storage] = sample
                    history.getOrPut(storage) { ArrayDeque() }.apply {
                        if (size >= 3) removeFirst()
                        addLast(sample)
                    }
                    audit("card_${storage}_" + if (handles.isEmpty()) "trusted_empty" else "trusted_nonempty")
                }
            }
        }
    }

    suspend fun drain(
        bound: CaptureBinding, port: CaptureReadPort, activeStudio: StudioIntakeActivation,
        activeDownload: Boolean,
    ): List<CaptureAdmission> {
        val events = synchronized(this) {
            if (binding != bound || port.wire != bound.wire) return emptyList()
            pending.toList().also { pending.clear() }
        }
        if (events.isEmpty()) return emptyList()
        val complete = events.filter { it.handle == null }
        if (events.any { it.handle != null } || complete.isNotEmpty()) refresh(bound, port)
        val admissions = linkedMapOf<String, CaptureAdmission>()
        val conclusivelyHandled = mutableSetOf<Int>()
        for (event in events.filter { it.handle != null }) {
            if (!isBound(bound) || port.wire != bound.wire) return emptyList()
            val shot = synchronized(this) { event.transaction?.let(receipts::get) }
                ?.takeIf { it.started <= event.at && it.wire == bound.wire }
            val file = read(8_000) { port.photo(requireNotNull(event.handle)) }
            if (file == null || !file.isPhoto || file.size <= 0L) {
                audit("object_info_unavailable")
                if (event.transaction != null) defer(event, awaitingObject = true)
                continue
            }
            val evidence = synchronized(this) { evidenceFor(event, file, null) }
            val changedCard = synchronized(this) {
                topology(file.storageId) != (event.cardGenerations[file.storageId] ?: 0L)
            }
            val linkProof = shot != null && !changedCard
            val studio = studioCanRun(event, activeStudio) && (shot == null || shot.started >= activeStudio.since) &&
                (evidence?.start?.let { it >= activeStudio.since } == true ||
                    (linkProof && requireNotNull(shot).started >= activeStudio.since))
            val download = event.download && activeDownload && (evidence != null || linkProof)
            if (studio || download) {
                conclusivelyHandled.add(file.handle)
                offer(admissions, file, activeStudio.generation.takeIf { studio }, download,
                    shot?.takeIf{linkProof}?.let(::exposure),event.choice.takeIf{studio},event.destination62)
                audit(if (linkProof) "accepted_capture_transaction" else "accepted_prior_card_absence")
            } else {
                // Without enough evidence, only a future matching command receipt can
                // reopen this event. Do not reread a pile of ambiguous old objects every burst.
                val canPark = !changedCard && event.transaction != null && shot == null &&
                    (studioCanRun(event, activeStudio) || event.download && activeDownload)
                audit(if (changedCard) "stale_card_event" else if (event.activation.generation != activeStudio.generation)
                    "stale_enable_generation" else if (canPark) "defer_unproven_object_added"
                    else "skip_unproven_object_added")
                if (canPark) defer(event)
            }
        }
        for (event in complete) {
            val shot = synchronized(this) { event.transaction?.let(receipts::get) }
                ?.takeIf { it.wire == bound.wire && it.started <= event.at }
            val candidates = synchronized(this) {
                if (binding != bound) return emptyList()
                cards.flatMap { (storage, after) ->
                    val before = beforeCard(event, storage) ?: return@flatMap emptyList()
                    if (!comparable(before, after) || after.start <= event.at || before.end > event.at)
                        return@flatMap emptyList()
                    (after.handles - before.handles - conclusivelyHandled).map { storage to it }
                }
            }
            if (candidates.isEmpty()) { audit("completion_no_comparable_delta"); continue }
            if (candidates.size > 4) { audit("completion_ambiguous_delta"); continue }
            val objects = candidates.mapNotNull { (storage, handle) ->
                val file = read(8_000) { port.photo(handle) }
                file?.takeIf { it.storageId == storage }?.let { file }
            }
            // A handle-less notification cannot disambiguate multiple exposures or a
            // truncated reread. JPEG+NEF of one named exposure can still be paired.
            val photos = objects.filter { it.isPhoto && it.size > 0L }
            if (objects.size != candidates.size || photos.isEmpty() || photos.groupBy {
                    it.storageId to it.fileName.substringBeforeLast('.').lowercase()
                }.size != 1) { audit("completion_ambiguous_delta"); continue }
            for (file in photos) {
                val before = synchronized(this) { evidenceFor(event, file, true) } ?: continue
                val studio = studioCanRun(event, activeStudio) && before.start >= activeStudio.since &&
                    (shot == null || shot.started >= activeStudio.since)
                val download = event.download && activeDownload
                if (studio || download) {
                    offer(admissions, file, activeStudio.generation.takeIf { studio }, download,
                        shot?.let(::exposure),event.choice.takeIf{studio},event.destination62)
                    audit("accepted_unambiguous_card_completion")
                } else audit("stale_enable_generation")
            }
        }
        return synchronized(this) {
            if (binding != bound || port.wire != bound.wire) emptyList()
            else admissions.values.filter { admission ->
                val base=fileFingerprint(admission.file)
                val linked=admission.trustedExposure
                val first=seen.add(base)
                if(linked==null)first else {
                    val prior=strongestProofSeen[base]
                    val fresh=seen.add("$base\u0000$linked")
                    strongestProofSeen[base]=linked
                    // A replay without a proof cannot declare a separate exposure. If an older
                    // verified command already owns this object record, a different verified
                    // command can legitimately create another capture with byte-identical data.
                    first||prior!=null&&prior!=linked&&fresh
                }
            }
        }
    }

    private fun studioCanRun(event: Event, active: StudioIntakeActivation) =
        event.activation.enabled && active.enabled && event.activation.generation == active.generation &&
            event.at >= active.since

    // A decimal wire transaction by itself is not a capture identity. It is accepted only
    // after an App shutter receipt was checked against this same binding and timeline.
    private fun exposure(shot:CompletedShutter)=shot.transaction?.let{"app11-"+shot.started+"-"+Integer.toUnsignedString(it)}
    private fun offer(items: MutableMap<String, CaptureAdmission>, file: CameraFile, studio: Long?, download: Boolean,
        trusted:String?,choice:CameraIntakeChoice11?,destination62:String?) {
        val identity = fileFingerprint(file)
        val first = items[identity]
        val proof=when{
            first?.trustedExposure==null -> trusted
            trusted==null||trusted==first.trustedExposure -> first.trustedExposure
            else -> null
        }
        val location62 = first?.destination62 ?: synchronized(this) {
            if (proof == null) destination62 else {
                val location = exposureDestinations62[proof] ?: destination62?.also { exposureDestinations62[proof] = it }
                while (exposureDestinations62.size > 64) exposureDestinations62.remove(exposureDestinations62.keys.first())
                location
            }
        }
        items[identity] = CaptureAdmission(file, first?.studioGeneration ?: studio, download || first?.download == true,
            proof,first?.choice?:synchronized(this){
                if(proof==null)choice else{
                    val frozen=exposureChoices[proof]?:choice?.also{exposureChoices[proof]=it}
                    while(exposureChoices.size>64)exposureChoices.remove(exposureChoices.keys.first())
                    frozen
                }
            }, location62)
    }

    private fun comparable(before: Card, after: Card) =
        before.generation == after.generation && after.handles.containsAll(before.handles)

    private fun evidenceFor(event: Event, file: CameraFile, completion: Boolean?): Card? {
        if (event.bound != binding) return null
        val before = beforeCard(event, file.storageId) ?: return null
        val after = cards[file.storageId] ?: return null
        return before.takeIf { before.end <= event.at && file.handle !in before.handles &&
            file.handle in after.handles && comparable(before, after) &&
            (completion != true || after.start > event.at) }
    }

    @Synchronized private fun defer(event: Event, awaitingObject: Boolean = false) {
        if (binding != event.bound) return
        val transaction = event.transaction ?: return
        val handle = event.handle ?: return
        // A receipt may have arrived during the device read. If not, park this event
        // by identity; only a later matching receipt wakes it, never an unrelated shot.
        val received = receipts[transaction]
        if (received != null) {
            if (!awaitingObject && received.started <= event.at) queue(event)
            return // a fresh explicit notification can retry unavailable object info
        }
        waitingForReceipt.putIfAbsent(transaction to handle, event)
        if (waitingForReceipt.size > 128) {
            waitingForReceipt.remove(waitingForReceipt.keys.first())
            audit("pending_receipt_limit")
        }
    }

    companion object {
        // Standard store notifications already decoded and forwarded by the existing PTP transports.
        const val STORE_ADDED = 0x4004
        const val STORE_REMOVED = 0x4005
        const val APP_COMPLETE = -1
        private fun validTransaction(value: Int) = value != 0 && value != -1
    }
}

// A preference change must never split the intake batch before JPEG/NEF format selection.
// Merge locations only for an evidenced pair. Ambiguous entries retain their own snapshots.
internal fun List<CaptureAdmission>.downloadLocations62(): Map<Int,String> {
    val paths = linkedMapOf<Int,String>()
    for (item in this) item.destination62?.let { paths.putIfAbsent(item.file.handle, it) }
    if (paths.values.distinct().size < 2) return paths
    val proof = mapNotNull { item -> item.trustedExposure?.let { item.file.handle to it } }.toMap()
    val pairs = RawJpegPairing.plan(map { it.file }, proof)
    for ((id, path) in paths) {
        val companion = pairs.jpegOfRaw[id] ?: pairs.rawOfJpeg[id] ?: continue
        if (companion in paths) paths[companion] = path
    }
    return paths
}
