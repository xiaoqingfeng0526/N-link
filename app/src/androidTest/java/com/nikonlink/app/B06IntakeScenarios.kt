package com.nikonlink.app

import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.PtpConstants
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Records raw camera outcomes at the same port as USB/PTP/AP. No inferred candidates in the fixture. */
internal class FakeIntakePort(id: Int, initial: Map<Int, List<CameraFile>?>) : CaptureReadPort {
    @Volatile override var wire: IntakeWire? = IntakeWire(IntakeChannel.USB, id)
    private val cards = initial.toMutableMap()
    private val info = initial.values.filterNotNull().flatten().associateBy { it.handle }.toMutableMap()
    private val gateStorage = mutableMapOf<Int, Pair<CompletableDeferred<Unit>, CompletableDeferred<Unit>>>()
    @Volatile var rosterFails = false
    @Volatile var truncatedStorage: Int? = null
    private fun raw(ids: List<Int>) = ByteBuffer.allocate((ids.size + 1) * 4)
        .order(ByteOrder.LITTLE_ENDIAN).apply { putInt(ids.size); ids.forEach(::putInt) }.array()
    @Synchronized fun card(id: Int, files: List<CameraFile>?) {
        cards[id] = files
        files?.forEach { info[it.handle] = it }
    }
    @Synchronized fun gate(id: Int): Pair<CompletableDeferred<Unit>, CompletableDeferred<Unit>> =
        (CompletableDeferred<Unit>() to CompletableDeferred<Unit>()).also { gateStorage[id] = it }
    override suspend fun storages(): ByteArray? = synchronized(this) {
        if (rosterFails) null else raw(cards.keys.toList())
    }
    override suspend fun objects(storage: Int): ByteArray? {
        val wait = synchronized(this) { gateStorage.remove(storage) }
        if (wait != null) { wait.first.complete(Unit); wait.second.await() }
        return synchronized(this) {
            if (truncatedStorage == storage) ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4).array()
            else cards[storage]?.map { it.handle }?.let(::raw)
        }
    }
    override suspend fun photo(handle: Int): CameraFile? = synchronized(this) { info[handle] }
}

internal object B06IntakeScenarios {
    suspend fun run(transfer: TransferManager, store: FinishStore, restarted: Boolean,
        publish: suspend (TransferManager, TransferTask, String) -> String): String = coroutineScope {
        val config = store.autoStudio.value
        val legacy = store.settings.autoDownload
        val initialEffect = store.recipe.value
        val recipe = FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(temperature=35f))))
        val trace = mutableListOf<String>()
        val old = file(25,1); val next = file(26,1); val last = file(27,1); val otherOld = file(24,2)
        val preferences=store.context.getSharedPreferences("nlink50_instrumentation",0)
        val scopeTag = if(restarted) checkNotNull(preferences.getString("b06-edge-camera",null))
            else "b06-order-"+System.currentTimeMillis()
        var wire = 880
        fun port(vararg card: Pair<Int,List<CameraFile>?>) = FakeIntakePort(++wire,card.toMap())
        fun binding(p:FakeIntakePort) = requireNotNull(transfer.bindIntake(p))
        fun studio(enabled:Boolean) = store.configureAuto(AutoStudio(enabled=enabled))
        fun objectAdded(b:CaptureBinding,file:CameraFile,tx:Int?=null) =
            transfer.receiveCaptureSignal(b,PtpConstants.EVENT_OBJECT_ADDED,listOf(file.handle),tx)
        fun completion(b:CaptureBinding) = transfer.receiveCaptureSignal(b,PtpConstants.EVENT_CAPTURE_COMPLETE)
        fun success(b:CaptureBinding,tx:Int,start:Long) = transfer.confirmCaptureShutter(b,CompletedShutter(b.wire,start,tx))
        suspend fun drain(b:CaptureBinding,p:FakeIntakePort,suffix:String="") = transfer.processCaptureIntake(b,p,scopeTag+suffix)
        suspend fun fresh(download:Boolean=false) {
            transfer.cancelAll();delay(125);transfer.pause();delay(125)
            check(transfer.queue.value.isEmpty())
            store.settings.autoDownload=download;studio(false);studio(true)
        }
        fun checkQueue(label:String, expected:List<Int>, basis:String, expectedDownload:List<Int> = expected) {
            val queued=transfer.queue.value
            val active=queued.filter { it.automatic?.studioQueue==true }.map { it.file.handle }
            val downloads=queued.map { it.file.handle }
            check(active==expected && downloads==expectedDownload) {
                "$label expected download=$expectedDownload studio=$expected; observed download=$downloads studio=$active"
            }
            check(queued.none { it.file.handle in listOf(24,25) && it.automatic?.studioQueue==true })
            trace += "$label | expected=$expectedDownload/$expected | observed=$downloads/$active | $basis"
        }
        try {
            store.save(recipe)
            if (restarted) {
                for (suffix in listOf("-early","-empty")) {
                    fresh(); val replay=port(1 to listOf(old,next)); val bound=binding(replay)
                    val started=android.os.SystemClock.elapsedRealtimeNanos()
                    objectAdded(bound,next,413); success(bound,413,started)
                    drain(bound,replay,suffix)
                    checkQueue("edge $suffix replay after process restart",emptyList(),"eligible transaction still finds durable successful original receipt; no duplicate queue")
                }
                return@coroutineScope trace.joinToString("\n")
            }
            fresh(); val early=port(1 to listOf(old)); val e=binding(early)
            objectAdded(e,old);drain(e,early)
            checkQueue("A1 early old generic ObjectAdded",emptyList(),"no preceding roster, no matching command receipt")
            early.card(1,listOf(old,next));objectAdded(e,next);drain(e,early)
            checkQueue("A2 first verified roster before true new event",listOf(26),"same-storage handle absent from earlier verified roster")
            objectAdded(e,next);drain(e,early)
            checkQueue("A3 same event repeated",listOf(26),"same object already in actual queue")

            fresh()
            val overlap=port(1 to listOf(old),2 to listOf(otherOld));val o=binding(overlap)
            val (issued,unblock)=overlap.gate(2)
            val scanning=async { transfer.refreshCaptureIntake(o,overlap) }
            withTimeout(4_000){issued.await()}
            overlap.card(1,listOf(old,next));objectAdded(o,next);unblock.complete(Unit);scanning.await()
            drain(o,overlap)
            checkQueue("B new object during initial per-card scan",listOf(26),"card A observation completed before the event while card B was still pending")

            fresh()
            val first=port(1 to listOf(old,next));val f=binding(first)
            val started=android.os.SystemClock.elapsedRealtimeNanos()
            objectAdded(f,old,99);objectAdded(f,next,501)
            drain(f,first)
            checkQueue("C1 event before first roster and before receipt",emptyList(),"first roster already contains candidate; generic handle is ambiguous")
            check(success(f,501,started));drain(f,first,"-early")
            checkQueue("C2 late verified shutter receipt with first roster already including 26",listOf(26),"successful command in same wire session and matching transaction, began in current activation")
            trace += publish(transfer,transfer.queue.value.single(),scopeTag+"-early")
            objectAdded(f,next,501);drain(f,first,"-early")
            checkQueue("C3 receipt/event replay",listOf(26),"same object, deduplicated without blaming the initial roster")

            fresh()
            val empty=port(1 to emptyList());val z=binding(empty)
            transfer.refreshCaptureIntake(z,empty);empty.card(1,listOf(next));completion(z);drain(z,empty,"-empty")
            checkQueue("D1 confirmed empty then first capture without handle",listOf(26),"successful count=0 followed by unambiguous same-card exposure")
            trace += publish(transfer,transfer.queue.value.single(),scopeTag+"-empty")
            empty.card(1,listOf(next,last));completion(z);drain(z,empty,"-empty")
            checkQueue("D2 next capture",listOf(26,27),"trusted emptied-card history now includes first file")
            fresh()
            val failed=port(1 to emptyList()); val bad=binding(failed)
            failed.truncatedStorage=1;transfer.refreshCaptureIntake(bad,failed)
            failed.truncatedStorage=null;failed.card(1,listOf(next));completion(bad);drain(bad,failed)
            checkQueue("D3 malformed or failed roster is not empty",emptyList(),"declared vector length is invalid; subsequent photos only form a baseline")
            failed.card(1,listOf(next,last));completion(bad);drain(bad,failed)
            checkQueue("D4 after recovery",listOf(27),"new delta only after a trustworthy baseline")
            fresh()
            val allFailed=port(1 to emptyList()); val af=binding(allFailed)
            allFailed.rosterFails=true;transfer.refreshCaptureIntake(af,allFailed)
            allFailed.rosterFails=false;allFailed.card(1,listOf(next));completion(af);drain(af,allFailed)
            checkQueue("D5 storage enumeration failure distinguished from empty",emptyList(),"no confirmed card to compare")

            fresh(download=true)
            val dual=port(1 to listOf(old), 2 to null);val d=binding(dual)
            transfer.refreshCaptureIntake(d,dual)
            transfer.enqueueCameraIntake(CameraIntakeOrigin.BACKFILL,listOf(old),scopeTag)
            dual.card(1,listOf(old,next));dual.card(2,listOf(otherOld));completion(d);drain(d,dual)
            transfer.enqueueCameraIntake(CameraIntakeOrigin.BACKFILL,listOf(otherOld),scopeTag)
            checkQueue("E card B times out and returns alongside fresh capture on A",listOf(26),
                "only A is comparable; independent history preserves old files without styling",listOf(25,26,24))

            fresh()
            val disabled=port(1 to listOf(old));val dis=binding(disabled)
            transfer.refreshCaptureIntake(dis,disabled)
            studio(false);disabled.card(1,listOf(old,next));objectAdded(dis,next)
            studio(true);disabled.card(1,listOf(old,next,last));completion(dis);drain(dis,disabled)
            checkQueue("F1 re-enable with running USB preview path/no refreshed baseline",emptyList(),
                "new activation cannot compare the disabled interval; raw lightweight roster forms a new baseline")
            val more=file(28,1)
            disabled.card(1,listOf(old,next,last,more));completion(dis);drain(dis,disabled)
            checkQueue("F2 same re-enabled session after a trusted new baseline",listOf(28),
                "fresh baseline after enable fences off the old disabled-period 26 and ambiguous 27")

            fresh(download=true)
            val crossed=port(1 to listOf(old));val cr=binding(crossed);transfer.refreshCaptureIntake(cr,crossed)
            crossed.card(1,listOf(old,next));objectAdded(cr,next)
            studio(false);studio(true);drain(cr,crossed)
            checkQueue("G pending event crosses off-on",emptyList(),
                "frozen old generation may download independently, never gains newly enabled studio recipe",listOf(26))

            fresh()
            val oldWire=port(1 to listOf(old));val oldBinding=binding(oldWire);transfer.refreshCaptureIntake(oldBinding,oldWire)
            oldWire.card(1,listOf(old,next));objectAdded(oldBinding,next,71)
            val newWire=port(1 to listOf(old,next));val newBinding=binding(newWire)
            objectAdded(oldBinding,next,71);drain(oldBinding,newWire)
            check(!transfer.confirmCaptureShutter(newBinding,CompletedShutter(oldBinding.wire,
                android.os.SystemClock.elapsedRealtimeNanos(),71)))
            objectAdded(newBinding,next,71);drain(newBinding,newWire)
            checkQueue("H1 reconnect with reused transaction and old object replay",emptyList(),
                "outstanding old-session proof invalidated; receipt cannot be attributed to old transport")
            newWire.card(1,listOf(old,next,last));objectAdded(newBinding,last);drain(newBinding,newWire)
            checkQueue("H2 fresh object after reconnect",listOf(27),"post-reconnect trusted roster and a proven new object")

            fresh()
            val reinsert=port(1 to listOf(old));val se=binding(reinsert);transfer.refreshCaptureIntake(se,reinsert)
            reinsert.card(1,listOf(old,next));objectAdded(se,next)
            transfer.receiveCaptureSignal(se,CaptureAcquisition.STORE_REMOVED,listOf(1))
            transfer.receiveCaptureSignal(se,CaptureAcquisition.STORE_ADDED,listOf(1))
            drain(se,reinsert)
            checkQueue("I same slot after card-removal notification",emptyList(),"cross-card frozen evidence is invalidated")
            reinsert.card(1,listOf(old,next,last,file(28,1)));completion(se);drain(se,reinsert)
            checkQueue("J handle-less multi-exposure delta",emptyList(),"no one exposure is identifiable; do not admit the whole list")

            check(preferences.edit().putString("b06-edge-camera",scopeTag).commit())
            check(store.context.getSharedPreferences("capture_intake_receipts",0).edit()
                .putBoolean("b06_edge_flush",true).commit())
            trace.joinToString("\n")
        } finally {
            transfer.cancelAll();store.configureAuto(config);store.settings.autoDownload=legacy;store.save(initialEffect)
        }
    }

    private fun file(handle:Int, storage:Int) =
        CameraFile(handle,"B06-$handle.JPG",8192L+handle,0x3801,storage,CameraFileFormat.JPEG,(100-handle).toLong())
}
