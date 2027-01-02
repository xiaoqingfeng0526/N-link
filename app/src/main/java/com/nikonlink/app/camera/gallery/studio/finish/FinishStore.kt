package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.LutStore
import com.nikonlink.app.shared.common.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import com.nikonlink.app.camera.gallery.CameraJpeg49
import com.nikonlink.app.camera.gallery.RawPairStore47
import com.nikonlink.app.camera.gallery.TransferTask
import com.nikonlink.app.camera.gallery.TransferTaskStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

data class FinishStatus(
    val queued: Int = 0, val processing: String = "", val summary: String = "",
    val failure: String = "", val warning: String = "",
)


/**
 * Explicit saves across a renderer change cannot reuse an older, already finished derivative.
 * Previously published files and automatic intake receipts are separate and remain untouched.
 */
internal const val MANUAL_PUBLISH_EPOCH = "render-15"
internal fun FinishRecipe.manualEpoch48() =
    if(color.portrait?.active==true || color.skinGuard?.active==true)"render-17"
    else if(color.reshape!=null)"render-16"
    else MANUAL_PUBLISH_EPOCH

/** Arrival is a hint to rescan Room, never a claim. Completion notifications must not coalesce. */
internal class StagedQueueWake17 {
    private val arrivals=Channel<Unit>(Channel.CONFLATED)
    fun notifyEnqueued() { arrivals.trySend(Unit) }
    suspend fun next(completion:ReceiveChannel<String>,hasRoom:Boolean):String? {
        if(!hasRoom)return completion.receive()
        return select<String?> {
            completion.onReceive { it }
            arrivals.onReceive { null }
        }
    }
}

internal fun FinishRecipe.changesJpegGuide83(name: String) =
    (name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)) && GlobalJpeg56.active(this)

/** A gallery variant uses the persistent publisher without replacing the quick-save defaults. */
internal fun queueGalleryCopy(
    dao: com.nikonlink.app.shared.data.StudioDao, source: String, name: String,
    editSnapshot: FinishRecipe, output: ExportLayer, editorSha: String? = null,
): com.nikonlink.app.shared.data.StudioJob {
    // Caller holds a Room transaction. Do not overwrite an edit that advanced since the button press.
    val current = dao.get(source) ?: dao.save(source, editSnapshot)
    EditorBatch154.requireCurrent(current, editorSha)
    val snapshot = editSnapshot.copy(export = output)
    val document = FinishJson.toJson(snapshot)
    val recipeJson = document.toString()
    val prefix = "gallery-copy:${snapshot.manualEpoch48()}:$source:" + current.revision + ":"
    val expected = EditorOrigin150.select(source, output.ultraHdr, editorSha)
    val originalId = prefix + FinishJson.sha256(recipeJson.encodeToByteArray())
    val revision = current.revision.takeIf { current.value() == editSnapshot } ?: -1L
    val signed = if (output.ultraHdr && expected != null) {
        dao.job(originalId)?.takeIf { it.state != "done" }?.let { return EditorOrigin150.existing(it, expected) }
        EditorOrigin150.hdr155(originalId, source, revision, recipeJson, expected)
    } else null
    val ticket = signed?.first ?: if(expected==null) originalId else EditorOrigin150.ticket(originalId, dao.job(originalId), expected)
    dao.job(ticket)?.let { return EditorOrigin150.existing(it, expected) }
    // Find pre-upgrade copies by the exact original envelope, without rendering
    // or saving an old algorithm. Keep active jobs and unaltered outputs.
    document.put("version", 1)
    document.remove("jpegTone")
    val previous = dao.job(prefix + FinishJson.sha256(document.toString().encodeToByteArray()))
    if (previous != null && (previous.state != "done" || !snapshot.changesJpegGuide83(name)) &&
        (expected==null || previous.state!="done" || EditorOrigin150.read(previous)==expected)) return EditorOrigin150.existing(previous, expected)
    return com.nikonlink.app.shared.data.StudioJob(ticket, source, name, revision,
        signed?.second ?: if(expected==null) recipeJson else EditorOrigin150.attach(JSONObject(recipeJson), expected),
        false, System.currentTimeMillis()).also { dao.insert(it) }
}


/**
 * TransferManager publishes copied snapshots before starting the first download.
 * A short orphan timeout is fine for an unproven companion, but must never claim the
 * FULL ticket from JPEG while the matching NEF is queued, paused or retrying.
 * Only the existing captured-source journal owns this marker. It survives process
 * death and is not a new job or a second store of media.
 */
internal object CompanionWait45 {
    const val GRACE_MS = 2_400L
    const val LIMIT_MS = 120_000L

    private fun state(entry: CaptureSourceJournal11.Entry, tasks: List<TransferTask>): TransferTaskStatus? {
        val key = entry.pairedGroup ?: return null
        val wanted = if (entry.delivery == AutoDelivery11.QUICK) AutoDelivery11.FULL else AutoDelivery11.QUICK
        return tasks.firstOrNull { task ->
            val plan = task.automatic
            plan?.pairedDeliveryGroup == key && plan.studioQueue && plan.delivery == wanted &&
                task.file.fileName.endsWith(".nef", true) == (wanted == AutoDelivery11.FULL)
        }?.status
    }

    private fun active(status: TransferTaskStatus?) =
        status == TransferTaskStatus.PENDING || status == TransferTaskStatus.DOWNLOADING

    /** Called before committing the first source, and again at fallback admission. */
    fun requiresNef(entry: CaptureSourceJournal11.Entry, tasks: List<TransferTask>): Boolean {
        if (entry.pairedGroup == null || entry.delivery != AutoDelivery11.QUICK || entry.raw) return false
        val marker = java.io.File(entry.dir, "requires-nef-v45")
        if (marker.exists()) return true
        if (state(entry, tasks) == null) return false
        check(marker.createNewFile() || marker.isFile) { "无法记录本次拍摄的 NEF 配对信息" }
        return true
    }

    /** Never suspend inside captureReceiptMutex. A real NEF must be free to commit. */
    suspend fun await(entry: CaptureSourceJournal11.Entry, queue: StateFlow<List<TransferTask>>?, grace49:Long=GRACE_MS) {
        delay(grace49)
        val observed = queue?.value ?: return
        if (!active(state(entry, observed))) return
        requiresNef(entry, observed)
        withTimeoutOrNull(LIMIT_MS - GRACE_MS) {
            queue.first { !active(state(entry, it)) }
        }
    }

    /** A missing QUICK can safely use the full raw. The reverse would permanently
     * bind a lower quality source as FULL. Waiting owns no Room ticket. */
    fun holdReason(entry: CaptureSourceJournal11.Entry, tasks: List<TransferTask>): String? {
        if (!requiresNef(entry, tasks)) return null
        return when (state(entry, tasks)) {
            TransferTaskStatus.PENDING, TransferTaskStatus.DOWNLOADING ->
                "配对 NEF 仍在等待或传输，收到原件后再生成高画质版"
            TransferTaskStatus.FAILED -> "配对 NEF 传输失败，请重试下载以生成高画质版"
            TransferTaskStatus.CANCELLED -> "配对 NEF 已取消，已保留快速版"
            else -> "尚未收到可用的配对 NEF，已保留快速版"
        }
    }
}

/** A delayed first Room query must not replace a just-published local edit.
 * The observer is shared. Canceling a USB session cancels only that session's wait. */
internal class PreviousCapture45 {
    private val ready = CompletableDeferred<Unit>()
    @Volatile var value: FinishRecipe? = null
        private set
    @Volatile var revision: Long = 0L
        private set

    @Synchronized fun published(recipe: FinishRecipe) {
        value = recipe
        revision++
        ready.complete(Unit)
    }

    @Synchronized fun observed(startRevision: Long, recipe: FinishRecipe?): Long {
        if (startRevision == revision) value = recipe
        ready.complete(Unit)
        return revision
    }

    suspend fun awaitIfSelected(config: AutoStudio): Boolean =
        !config.enabled || config.source != StudioSource.PREVIOUS ||
            withTimeoutOrNull(1_500L) { ready.await(); true } == true
}

@Singleton
class FinishStore @Inject constructor(
    @ApplicationContext val context: Context,
    val settings: AppSettings,
) : FinishPipeline.Listener {
    @Inject lateinit var database: com.nikonlink.app.shared.data.NLinkDatabase
    internal val studio get() = database.studioDao()
    internal val film = MutableStateFlow(FilmSession())
    internal val publications = MutableStateFlow(0L)
    internal val shotTime240 = ShotTime240(context)
    internal val editDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
    internal val editorScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + editDispatcher)
    private val filmSources = java.util.concurrent.ConcurrentHashMap<String, StudioPhoto>()
    internal val captureRecipes256 by lazy { CaptureRecipe256(context) }
    private val rawLinks47 = RawLinks47(this)
    internal suspend fun captureJpeg47(uri: Uri): Uri? =
        withContext(editDispatcher) { rawLinks47.jpeg(uri) }
    internal suspend fun captureSources47(uri: Uri): Set<String> =
        withContext(editDispatcher) { rawLinks47.sources(uri) }
    internal suspend fun flushJpeg47(source:String,recipe:FinishRecipe) {
        withContext(editDispatcher) {
            if (RawRecipe47.shouldFlush(recipe)) database.runInTransaction {
                val key = sourceUri(source)
                EditorBatch154.requireCurrent(studio.get(key), null)
                studio.save(key, recipe)
            }
        }
    }
    internal suspend fun continueRaw47(pair:com.nikonlink.app.camera.gallery.RawPairReady47,
        preferredSource:String?=null):RawContinuation47 =
        rawLinks47.copy(pair,preferredSource).also { filmSources[it.raw.source]=it.raw }
    internal fun filmPhoto(source: String): StudioPhoto =
        filmSources[source] ?: StudioPhoto(Uri.parse(source), source = source)
    // An asynchronously resolved original must not override a newer tap,
    // a switch to the paired RAW, or an explicit resume of live follow.
    private val selectionLock173 = Any()
    private var selection173 = 0L
    internal fun seedFilm(items: List<StudioPhoto>, selected: StudioPhoto) = synchronized(selectionLock173) {
        selection173++
        items.forEach { filmSources[it.source] = it }
        filmSources[selected.source] = selected
        film.update { it.seed(items.map(StudioPhoto::source) + selected.source).manual(selected.source) }
    }
    internal fun selectFilm(source: String) {
        val intent = synchronized(selectionLock173) {
            pauseFilm()
            ++selection173
        }
        editorScope.launch {
            if (synchronized(selectionLock173) { intent != selection173 }) return@launch
            val original = originalFor(filmPhoto(source))
            synchronized(selectionLock173) {
                if (intent != selection173 || !isActive) return@launch
                filmSources[original.source] = original
                film.update { it.seed(listOf(original.source)).manual(original.source) }
            }
        }
    }
    internal fun pauseFilm() { film.update { it.manual() } }
    internal fun toggleFilm() = synchronized(selectionLock173) {
        selection173++
        film.update { it.toggle() }
    }
    internal fun stopFilm() = synchronized(selectionLock173) {
        selection173++
        film.update { it.copy(follow = false, paused = false, unseen = 0) }
    }
    internal fun arrive(uri: Uri, name: String = "") {
        val photo = StudioPhoto(uri, name)
        filmSources[photo.source] = photo
        film.update { it.arrived(photo.source) }
    }
    private val exportMutex = Mutex()

    internal fun exportPhoto(photo: StudioPhoto, recipe: FinishRecipe, editorSha: String? = null) {
        val at=if(exportTimingFixture!=null)android.os.SystemClock.elapsedRealtimeNanos() else 0L
        filmSources[photo.source] = photo
        editorScope.launch {
            try {
                val job = studio.enqueueEditor150(photo.source, photo.name.ifBlank { files.name(photo.uri) }, recipe, editorSha)
                if(at>0L){stamp(job.ticket,"arrival_ns",at);stamp(job.ticket,"queued_ns")}
                if (job.state in setOf("failed","blocked_base")) studio.retry(job.ticket)
                resumeJobs()
            } catch (e: Exception) { if (e is CancellationException) throw e; onFailed("导出照片", e) }
        }
    }


    internal fun exportGalleryCopy(photo: StudioPhoto, editSnapshot: FinishRecipe, output: ExportLayer, editorSha: String? = null) {
        val at=if(exportTimingFixture!=null)android.os.SystemClock.elapsedRealtimeNanos() else 0L
        filmSources[photo.source] = photo
        editorScope.launch {
            try {
                val name = photo.name.ifBlank { files.name(photo.uri) }
                val job = database.runInTransaction(java.util.concurrent.Callable {
                    queueGalleryCopy(studio, photo.source, name, editSnapshot, output, editorSha)
                })
                if(at>0L){stamp(job.ticket,"arrival_ns",at);stamp(job.ticket,"queued_ns")}
                if (job.state in setOf("failed","blocked_base")) studio.retry(job.ticket)
                resumeJobs()
            } catch (e: Exception) { if (e is CancellationException) throw e; onFailed("导出照片", e) }
        }
    }


    internal val manualBlocks202 = ManualBlocks202(context)

    internal fun exportFilm(sources: List<String>) {
        editorScope.launch {
            try {
                val skipped = EditorBatch154.every(sources, { originalFor(filmPhoto(it)).source }) { source ->
                    val photo = filmPhoto(source)
                    val job = EditorBatch154.enqueue(database, source, photo.name.ifBlank { files.name(photo.uri) }, manualBlocks202)
                    if (job != null && job.state in setOf("failed","blocked_base")) studio.retry(job.ticket)
                }
                resumeJobs()
                if (skipped != null) onFailed("部分照片未加入批量导出", skipped)
            } catch (e: Exception) { if (e is CancellationException) throw e; onFailed("批量导出", e) }
        }
    }

    private fun portraitEpoch53() = PortraitHost.exportModelGeneration12() to MaskModels.personEpoch53.value
    private val portraitWake53 = Wake49(editorScope) {
        if (PortraitHost.root(context).isDirectory) {
            val epoch = portraitEpoch53()
            try {
                PortraitQueue48.resumeReady53(studio, editDispatcher,
                    { epoch == portraitEpoch53() },
                    { PortraitQueue48.verify53(context, it) }, ::resumeJobs)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onFailed("恢复人像出片", e) }
        }
    }
    private val portraitWatch53 by lazy {
        PortraitQueue48.watch53(editorScope, PortraitHost.modelGeneration, MaskModels.personEpoch53,
            portraitWake53::signal)
    }

    internal fun portraitModelsInstalled48() { portraitWatch53.start() }

    private val viewed92=ViewedPriority92()

    /** Call only from deliberate photo selection. No preloading, no following
     * arrivals. A source can be an owned URI or a verified published original. */
    internal fun prioritizeViewed92(source:String,ticket:String?=null) {
        val turn=viewed92.start()
        if(source.isBlank() || ticket?.isBlank()==true)return
        editorScope.launch {
            if(!viewed92.current(turn))return@launch
            try {
                val key=sourceUri(source)
                val direct=studio.viewHead92(key)
                val head=if(direct!=null)direct else {
                    // Do not read public + private files unless a linked job
                    // is actually waiting. Never use filename or media ID alone.
                    val photo=StudioPhoto(Uri.parse(source))
                    val linked=rawLinks47.sources(photo.uri).any { other->
                        other!=key && studio.viewHead92(other)?.state in setOf("queued","running")
                    }
                    if(!linked || !viewed92.current(turn))return@launch
                    val verified=rawLinks47.original(photo).source
                    if(verified==key || !viewed92.current(turn))return@launch
                    studio.viewHead92(verified)
                }
                if(viewed92.pin(turn,head,ticket)){
                    // A tap never starts an idle publisher or retries a paused ticket.
                    stagedWake17?.notifyEnqueued()
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){android.util.Log.w("NLinkQueue","Could not verify priority source; keep FIFO")}
        }
    }

    internal fun nextForView92(skip:List<String>)=viewed92.next(studio,skip)

    internal fun clearViewedPriority92() { viewed92.start() }

    // All other queue writers already use editDispatcher. Recheck under the
    // same Room transaction as publishing in case a capture adopted a new
    // source, a paired prerequisite changed, or a retry completed meanwhile.
    private fun claim92(skip:List<String>,expected:com.nikonlink.app.shared.data.StudioJob?=null)
        :com.nikonlink.app.shared.data.StudioJob? {
        val claimed=database.runInTransaction(java.util.concurrent.Callable {
            val selected=nextForView92(skip)
            if(selected==null || (expected!=null && selected!=expected))null
            else selected.also { studio.publishing(it.ticket,it.destination) }
        })
        if(claimed!=null)viewed92.consumed(claimed)
        return claimed
    }

    internal fun retryJob(ticket: String) {
        val receipt=Unreadable200.receipt(ticket)
        if(receipt!=null){
            editorScope.launch(Dispatchers.IO) {
                try {
                    val job=currentCoroutineContext().job
                    captureReceiptMutex.withLock {
                        if(studio.viewJob92(ticket)==null)return@withLock
                        val e=capturedSources.pending200(receipt)
                        Unreadable200.checkRow(studio,e)
                        if(Unreadable200.decode(e.recipe)==null){
                            onWarning(Unreadable200.MESSAGE)
                            return@withLock
                        }
                        check(capturedSources.verify(e){job.ensureActive()}){"暂存原件不符，未恢复。"}
                        capturedCommit(e,0L,{job.ensureActive()},explicit200=true)
                    }
                }catch(c:CancellationException){throw c}
                catch(e:Exception){onFailed("恢复收片",e)}
            }
            return
        }
        editorScope.launch {
            try { if(retryOutput154(ticket))resumeJobs() }
            catch(c:CancellationException){throw c}
            catch(e:Exception){onFailed("恢复出片",e)}
        }
    }

    internal fun retryOutput154(ticket:String):Boolean {
        val confirmed=synchronized(intakeGate){
            (OutputRead153.from(prefs) as? OutputRead153.Configured)?.output
        }
        val message=OutputHold154.retry(database,studio,ticket,confirmed)
        if(message!=null)onWarning(message)
        return message==null
    }

    // Internal instrumentation can sample named test tickets; production never installs a probe.
    @Volatile internal var exportPerfFixture: ((String) -> ExportPerf.Trace?)? = null
    @Volatile internal var exportTimingFixture: ((String,String,Long) -> Unit)? = null
    internal fun stamp(ticket:String,step:String,ns:Long=android.os.SystemClock.elapsedRealtimeNanos()){
        exportTimingFixture?.invoke(ticket,step,ns)
    }

    /** Internal candidate selection. A released app retains the existing one-ticket drain. */
    @Volatile internal var exportPerfQueueDepth:Int=
        if(com.nikonlink.app.BuildConfig.NLINK_GPU_CANDIDATE&&context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051"))3 else 1

    @Volatile private var stagedWake17:StagedQueueWake17?=null

    // UI hint only. An alias comes from this exact journal commit, after the
    // public original and its binding are durable. Never consult it for editing.
    @Volatile private var activeOrigins214:Map<String,String> = emptyMap()
    internal fun captureAlias214(source:String):String? = activeOrigins214[source]

    // Called on editDispatcher, after the Room transaction. Projection must
    // precede the final download acknowledgement, not wait for another worker.
    private fun project214(resuming:Boolean,owned:String?=null,original:Uri?=null):Boolean {
        try {
            val rows=studio.pendingProgress47()
            if(owned!=null || activeOrigins214.isNotEmpty()){
                val known=activeOrigins214
                val origin=original?.let { sourceUri(it.toString()) } ?: owned
                activeOrigins214=buildMap {
                    for(row in rows) {
                        val value=if(row.source==owned)origin else known[row.source]
                        if(value!=null)put(row.source,value)
                    }
                }
            }
            FinishProgress47.reconcile(rows,resuming)
            return true
        }catch(c:CancellationException){throw c}
        catch(_:Exception){
            // A transient observation failure must not block the actual drain.
            android.util.Log.w("NLinkProgress","Unable to refresh queue projection")
            return false
        }
    }

    private suspend fun refreshProgress47(resuming:Boolean)=withContext(editDispatcher) {
        project214(resuming)
    }

    // A signal requests a fresh DAO read. Tickets and completion notifications
    // remain distinct. At most one owner and one pending wake per action.
    internal class Wake49(private val scope:CoroutineScope, private val action:suspend CoroutineScope.()->Unit) {
        private val owner=java.util.concurrent.atomic.AtomicBoolean()
        private val wanted=java.util.concurrent.atomic.AtomicBoolean()
        fun signal() {
            wanted.set(true)
            start()
        }
        private fun start() {
            if(!scope.isActive || !owner.compareAndSet(false,true))return
            scope.launch(Dispatchers.IO) {
                while(isActive && wanted.getAndSet(false))action()
            }.invokeOnCompletion {
                owner.set(false)
                // A commit after our last empty read might have observed owner=true.
                if(wanted.get())start()
            }
        }
    }
    private val publishWake49=Wake49(editorScope) {
        exportMutex.withLock {
            if(exportPerfQueueDepth>1)drainOverlapped()
            else while(isActive){
                val job=withContext(editDispatcher){claim92(emptyList())}?:break
                renderJob(job,io,null)
            }
            refreshProgress47(resuming=false)
        }
    }
    // Keep progress visible while the single publisher is busy with a slow image.
    private val progressWake49=Wake49(editorScope) {
        refreshProgress47(resuming=true)
        publishWake49.signal()
    }
    internal fun resumeJobs() = wake214(false)

    private fun wake214(projected:Boolean) {
        portraitModelsInstalled48()
        stagedWake17?.notifyEnqueued()
        if(projected)publishWake49.signal() else progressWake49.signal()
    }


    /** Claims stay owned by one drain; out-of-order publication cannot replay a ticket or erase a revision. */
    private suspend fun drainOverlapped()=kotlinx.coroutines.coroutineScope {
        val active=linkedMapOf<String,kotlinx.coroutines.Job>()
        val completion=kotlinx.coroutines.channels.Channel<String>(3)
        val labQueue=com.nikonlink.app.BuildConfig.NLINK_HTP14 && com.nikonlink.app.BuildConfig.DEBUG
        val paired=labQueue && java.io.File(context.cacheDir,"paired-jpeg16").isFile
        // Test the new seed separately from the older two-renderer and staged JPEG routes.
        val priority94=labQueue && java.io.File(context.cacheDir,"priority-stage94").isFile
        val render=PhotoAdmission16(paired && !priority94)
        var previous94:Stage94<PortraitTicketField>?=null
        val wake=if(priority94 || (paired && java.io.File(context.cacheDir,"staged-jpeg16").isFile))StagedQueueWake17() else null
        stagedWake17=wake
        try{
            while(isActive){
                val limit=ExportPressure.publicationSlots(exportPerfQueueDepth)
                while(active.size<limit){
                    val skip=active.keys.toList()
                    // Wait without claiming or marking the tentative row running.
                    // A newer explicit view can still be next at this boundary.
                    val job=withContext(editDispatcher){nextForView92(skip)}?:break
                    val occupancy=active.size+1
                    val before=System.nanoTime()
                    val eligible=if(!paired && !priority94)false else try {
                        val snapshot=job.value()
                        val jpeg=job.name.endsWith(".jpg",true)||job.name.endsWith(".jpeg",true)
                        jpeg && !CaptureVersions11.quick(job.ticket) && job.automatic &&
                            filmPhoto(job.source).uri.scheme=="file" &&
                            snapshot.export.sizeMode==SizeMode.SOURCE && !snapshot.export.ultraHdr &&
                            RenderMemory.plain(snapshot) && snapshot.color.detail.neutral &&
                            !BasicTone.needsGuide(snapshot.color.adjust.basic) && !snapshot.color.finishing.optical
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){false} // malformed records fail in the normal error path, exclusively
                    var admissionLimit=limit
                    fun headroom()=limit>=2 && RenderMemory.remainingHeap()>=(240L shl 20) &&
                        ExportPressure.publicationSlots(2)>=2 && ExportPressure.residentAllowed()
                    suspend fun confirm():Boolean {
                        admissionLimit=minOf(limit,ExportPressure.publicationSlots(exportPerfQueueDepth))
                        return active.size<admissionLimit && withContext(editDispatcher){claim92(skip,job)!=null}
                    }
                    val stage94=if(priority94 && eligible)Stage94<PortraitTicketField>() else null
                    if(priority94)android.util.Log.i("NLinkRaw12Default",
                        "PREP96 candidate="+eligible+" previous="+(previous94!=null)+" slots="+limit)
                    val view=viewed92.peek()
                    val grant=if(stage94==null)render.acquireFor92(eligible,::headroom,::confirm)
                    else render.awaitStage94(previous94,stage94,{
                        val current=viewed92.peek()===view
                        val ok=current && headroom()
                        if(!ok)android.util.Log.i("NLinkRaw12Default",
                            "PREP96 stop current="+current+" heapMiB="+(RenderMemory.remainingHeap() shr 20)+
                            " slots="+ExportPressure.publicationSlots(2)+" resident="+ExportPressure.residentAllowed())
                        ok
                    },{ checkpoint ->
                        try { FinishIo(context).prepare94(job,checkpoint) }
                        catch(e:Exception){
                            val site=e.stackTrace.firstOrNull { it.className.startsWith("com.nikonlink.") }
                            android.util.Log.i("NLinkRaw12Default","PREP96 declined="+e.javaClass.simpleName+
                                " at="+site?.fileName+" line="+site?.lineNumber)
                            throw e
                        }
                    },::confirm)
                    if(grant==null){
                        if(active.size>=admissionLimit)break
                        continue
                    }
                    previous94=stage94
                    val waited=System.nanoTime()-before
                    val worker=launch(Dispatchers.IO){
                        renderJob(job,FinishIo(context).also { it.stage94=stage94 },grant,occupancy,admissionLimit,waited)
                    }
                    active[job.ticket]=worker
                    worker.invokeOnCompletion {
                        // Also covers cancellation before the worker's first instruction.
                        grant.close()
                        try { stage94?.close() } finally { completion.trySend(job.ticket) }
                    }
                }
                if(active.isEmpty())break
                // Use configured depth only to decide whether to listen. A previous
                // temporary pressure limit of one may have lifted by the next arrival.
                // Only the fresh publicationSlots result above can authorize a claim.
                val done=if(wake==null)completion.receive()
                    else wake.next(completion,active.size<exportPerfQueueDepth.coerceIn(1,3))?:continue
                active.remove(done)?.join()
            }
        }finally{stagedWake17=null;completion.close()}
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.renderJob(job:com.nikonlink.app.shared.data.StudioJob,
        writer:FinishIo,permit92:PhotoAdmission16.Grant?,occupancy:Int=1,admitted:Int=1,wait:Long=0L){
        val started240=android.os.SystemClock.elapsedRealtime()
        var width240=0
        var height240=0
        val original=filmPhoto(job.source).copy(name=job.name)
        val quick=CaptureVersions11.quick(job.ticket)
        var quickInput:java.io.File?=null
        var grant=permit92
        fun release(){try { writer.stage94?.close() } finally { grant?.close();grant=null }}
        val watch=exportTimingFixture!=null
        val meter47=FinishProgress47.begin(FinishPending47(job.ticket,job.source,job.name,job.automatic))
        val profile244=if(job.automatic)ShotProfile244().also{meter47.shot244=it} else null
        val portraitEpoch48=portraitEpoch53()
        var outputCommitted=false
        var personEdit282:FinishRecipe?=null
        suspend fun finishOutput(output:Uri){
            withContext(editDispatcher){
                val applied=personEdit282
                if(applied==null) studio.finish(job,sourceUri(output.toString()))
                else database.runInTransaction(Runnable {
                    studio.finish(job,sourceUri(output.toString()))
                    PeopleEdit282.retain(studio,job,applied)
                })
                outputCommitted=true
                if(job.automatic) {
                    previous45.published(job.value())
                    previous249?.value=PortraitDaily249.ids(previous45.value)
                }
            }
            meter47.saved()
            if(watch)stamp(job.ticket,"gallery_ready_ns")
            publications.update{it+1}
            captureResult("已保存副本 · "+job.name)
        }
        try{
            if(watch)stamp(job.ticket,"claimed_ns")
            val expected150=EditorOrigin150.read(job)
            // A parked receipt is never a recipe. Ordinary jobs must retain their specific decode errors.
            val snapshot=when {
                job.automatic && Unreadable200.receipt(job.ticket)!=null ->
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,Unreadable200.MESSAGE)
                job.automatic && job.ticket.startsWith("auto:held154:") -> Unreadable200.decode(job.recipe)
                    ?:throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,Unreadable200.MESSAGE)
                else -> job.value()
            }
            OutputHold154.guard(snapshot)
            val renderName=when {
                CaptureVersions11.group(job.ticket)==null -> job.name
                quick -> original.name.substringBeforeLast('.')+"-快速."+original.name.substringAfterLast('.')
                else -> original.name.substringBeforeLast('.')+"-高画质."+original.name.substringAfterLast('.')
            }
            val reserved=job.destination.takeIf(String::isNotBlank)?.let(Uri::parse)
            if(reserved!=null){
                val visible=writer.recoverVisiblePublishedVersion(renderName,snapshot,job.ticket,reserved){ensureActive()}
                if(visible!=null){
                    if(watch)stamp(job.ticket,"recovered_already_published_ns")
                    finishOutput(visible)
                    return
                }
            }
            check(job.automatic || snapshot.peopleRevision282==null) {
                "这张照片的专属美颜尚未保存，请先完成自动出片，或重新选择手动配方。"
            }
            // A recovered visible copy went through the original publication seal above.
            // A fresh render, including one with a pending reservation, must prove the source.
            val capture170=if(job.automatic && original.uri.scheme=="file") {
                val source=java.io.File(requireNotNull(original.uri.path))
                capturedSources.guard170(source,job.ticket){ensureActive()}?.also {
                    check(Uri.fromFile(source)==original.uri){"自动出片原件地址不匹配，请重新获取原件。"}
                }
            } else null
            writer.admitStill139(snapshot,original.uri,original.name,quick,job.automatic)
            if(watch)stamp(job.ticket,"render_entered_ns")
            // Z126 diagnostics. Do not change the clock124 span vocabulary or admission.
            val head126=watch && com.nikonlink.app.BuildConfig.DEBUG &&
                com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                java.io.File(context.cacheDir,"clock124").isFile
            val enter126=if(head126)System.nanoTime()else 0L
            val boot126=if(head126)android.os.SystemClock.elapsedRealtimeNanos()else 0L
            val trace=exportPerfFixture?.invoke(job.ticket)
            trace?.count("publicationOverlapSlots",admitted.toLong())
            trace?.count("admission16Units",grant?.count?.toLong()?:0L)
            trace?.count("publicationInflightAtClaim",occupancy.toLong())
            trace?.time("renderPermitWait",wait)
            // Only an already verified visible row bypasses current source/model admission.
            // A pending or vanished reservation is a fresh render attempt, not a usable output.
            // A quick embedded raster still requires a complete JPEG and safe geometry.
            meter47.stage("检查原片与配方")
            val before126=if(head126)System.nanoTime()else 0L
            writer.checkBaseAdmission(snapshot,original.uri){ensureActive()}
            val after126=if(head126)System.nanoTime()else 0L
            val receipt127=if(head126 && snapshot.color.aes?.let{it.active&&it.isFormer}==true)LutFormer.openReceipt127()else null
            val photo=if(quick&&snapshot.peopleRevision282==null&&original.name.endsWith(".nef",true)){
                val taken=original.uri.path?.let{java.io.File(it)}?.takeIf{original.uri.scheme=="file"}
                val embedded=taken?.let { f->java.io.FileInputStream(f).use{
                    NefEmbeddedPreview.completePreview(it.channel,f.length())
                }}
                if(embedded!=null){
                    val orientation=runCatching {
                        androidx.exifinterface.media.ExifInterface(taken!!.absolutePath).also{profile244?.read(it)}
                            .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,1)
                    }.getOrDefault(0)
                    val encoded=runCatching {
                        androidx.exifinterface.media.ExifInterface(embedded.inputStream())
                            .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,1)
                    }.getOrDefault(0)
                    if(orientation==1&&encoded==1){
                        ensureActive()
                        val jpeg=java.io.File.createTempFile("capture-quick11-",".jpg",context.cacheDir)
                        quickInput=jpeg
                        jpeg.writeBytes(embedded)
                        original.copy(uri=Uri.fromFile(jpeg),name=original.name.substringBeforeLast('.')+".jpg")
                    }else original
                }else original
            }else original
            if(job.automatic&&snapshot.color.skinGuard?.target==com.nikonlink.portrait.api.Target.SELECTED_THIS_IMAGE)
                error("自动出片不能复用上一张照片的肤色保护选区，请重新选择保护对象。")
            if(job.automatic&&snapshot.color.portrait?.steps?.any{
                it.active&&it.target==com.nikonlink.portrait.api.Target.SELECTED_THIS_IMAGE
            }==true)error("自动出片不能复用上一张照片的人脸编号，请重新选择自动人像配方。")
            var maskLease12:MaskEpochGuard12.Lease?=null
            if(job.automatic&&snapshot.automaticMasks.isNotEmpty())meter47.stage("生成 AI 蒙版")
            val masks282=if(job.automatic&&snapshot.automaticMasks.isNotEmpty())
                AutoMaskResolver.resolve(context,writer,photo,snapshot,::onWarning,
                    requireRaw47 = !quick && job.name.endsWith(".nef", true) &&
                        snapshot.export.sizeMode == SizeMode.SOURCE){maskLease12=it}
            else snapshot
            if(watch&&maskLease12!=null)stamp(job.ticket,"mask_resolved_ns")
            if(maskLease12!=null)withContext(editDispatcher){
                AutoMaskResolver.checkLease12(maskLease12)
                rawLinks47.retainApplied(job,snapshot,masks282)
            }
            val p=if(job.automatic && snapshot.peopleRevision282!=null){
                meter47.stage("匹配人物美颜预设")
                PeopleMatch282.resolve(context,writer,photo,masks282,::onWarning){ensureActive()}
                    .also{ personEdit282=it }
            }else masks282
            val p5Local=job.automatic&&job.destination.isBlank()&&p.export.sizeMode==SizeMode.SOURCE&&
                trace?.variant=="F-local-gpu"&&p.photoLocal.masks.any{it.affectsPixels&&it.spatial}&&
                context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")
            if(p5Local&&P5MonitorExperiment.pressureMs>0)
                P5MonitorExperiment.arm(android.os.SystemClock.uptimeMillis())
            // Retain the head ticket and its render permit while pausing. Do not
            // hold a GPU lease or open a MediaStore row until the regular renderer starts.
            // If a previous attempt already reserved a publication, recover via the old path.
            if(com.nikonlink.app.BuildConfig.NLINK_GPU_CANDIDATE&&com.nikonlink.app.BuildConfig.NLINK_GPU_DEFER_ADMISSION&&
                context.packageName in setOf("com.nikonlink.app.p4lab","com.nikonlink.app.p12raw42051")&&job.automatic&&job.destination.isBlank()&&
                p.export.sizeMode==SizeMode.SOURCE&&(p.color.detail.clarity!=0f||(p5Local&&P5MonitorExperiment.localWait))&&
                (trace==null||trace.variant in setOf("F","F-fft","F-pair","F-coal","F-resume","F-resume-fail","F-mip2","F-mip4","F-local","F-local-gpu","F-local-gpu-fail"))){
                val gate=waitForQueuedMonitor(android.os.SystemClock::uptimeMillis,ExportPressure::queuedMonitorPressure,{delay(it)})
                trace?.count("admissionWaitMs",gate.waitedMs)
                trace?.count("admission"+gate.outcome.name,1)
            }
            if(!job.automatic&&job.destination.isBlank())writer.editorProxy.requirePinnedOriginal(photo.uri){ensureActive()}
            if(expected150!=null)check(sourceUri(photo.uri.toString())==job.source)
            fun publish()=writer.withEditorDigest150(photo.uri,expected150) {
                writer.publishVersion(photo.uri,renderName,p,null,::onWarning,{ensureActive()},
                job.ticket,reserved,
                renderReady={
                    capture170?.invoke()
                    if(job.automatic)snapshot.peopleRevision282?.let{PeopleMatch282.current(context,it)}
                    if (capture170 != null && maskLease12 != null && !quick && job.name.endsWith(".nef", true)) {
                        AutoMaskResolver.checkLease12(maskLease12)
                        RawMask180.retain(database, studio, job, snapshot, masks282)
                    }
                    release()
                },reserve={studio.publishing(job.ticket,it.toString())},
                milestone=if(watch)({step->stamp(job.ticket,step)})else null,
                publishCancelled12={ !isActive },maskLease12=maskLease12,
                measuredSize240={w,h->width240=w;height240=h})
            }
            val publish126=if(head126)System.nanoTime()else 0L
            val output=FinishProgress47.rendering(meter47) {
                if(trace==null)publish() else ExportPerf.record(trace,::publish)
            }
            release()
            finishOutput(output)
            // Only completed renders count. Neither receipt replay nor a failed publication is a sample.
            if(job.automatic && snapshot.peopleRevision282==null && width240>0 && height240>0) {
                val elapsed240=android.os.SystemClock.elapsedRealtime()-started240
                editorScope.launch {
                    try { shotTime240.saved(snapshot,quick,job.name,width240,height240,elapsed240,embedded=quickInput!=null,profile244=profile244) }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* Optional history must not affect a published ticket. */ }
                }
            }
            if(head126){
                val end126=System.nanoTime()
                val endBoot126=android.os.SystemClock.elapsedRealtimeNanos()
                if(receipt127!=null)android.util.Log.i("NLinkRaw12Default","OPEN127 job="+job.ticket+" "+receipt127)
                android.util.Log.i("NLinkRaw12Default","HEAD126 job="+job.ticket+
                    " enter="+enter126+" boot="+boot126+" before="+before126+" after="+after126+
                    " publish="+publish126+" end="+end126+" endBoot="+endBoot126)
            }
        }catch(oom:OutOfMemoryError){
            // An allocation failure in this render must not drain the same running
            // ticket in a loop. Leave destination and publication seal for retry.
            release()
            ensureActive()
            if(!outputCommitted){
                val reason="出片内存不足，请释放内存后重试"
                withContext(editDispatcher){studio.failed(job.ticket,reason)}
                meter47.failed()
                onFailed(job.name,IllegalStateException(reason,oom))
            } else meter47.saved()
        }catch(e:Exception){
            if(e is CancellationException){meter47.cancel();throw e}
            withContext(editDispatcher){
                val hold=PortraitQueue48.reason(e)
                if(hold!=null)studio.blockedBase(job.ticket,hold)
                else studio.failed(job.ticket,e.message?:"导出失败")
                meter47.failed(hold!=null,hold?:"出片失败")
                // The install notification may have drained just before this failed
                // attempt reached Room. Recheck once per generation, never spin.
                if(hold?.startsWith(PortraitQueue48.PREFIX)==true &&
                    portraitEpoch48!=portraitEpoch53())portraitWake53.signal()
            }
            onFailed(job.name,e)
        }finally{
            // Already finished attempts ignore late updates. This also closes the meter
            // if a non-Exception throwable or a cancelled DAO dispatch escapes.
            if(isActive)meter47.failed() else meter47.cancel()
            release();quickInput?.delete()
        }
    }

    val io = FinishIo(context)
    val files = FinishFiles(context, io.assets)
    internal val library by lazy { LookLibrary(context, files) }
    private val prefs = context.getSharedPreferences("studio", Context.MODE_PRIVATE)
    @Volatile private var unreadableCurrent196=false
    private val recipeWarning196="当前配方无法读取，保留原片。请重新保存效果，或明确选择原图。"
    internal fun unreadableRecipe196():String? = recipeWarning196.takeIf { unreadableCurrent196 }
    val recipe = MutableStateFlow(load())
    internal val sampleDraft = MutableStateFlow(prefRecipe("sampleDraft")?.takeUnless {
        !prefs.contains("draft_preview") && it.sameStudioEffect(recipe.value)
    })
    internal val draftPreview = MutableStateFlow(prefs.getBoolean("draft_preview", sampleDraft.value != null))
    // Preserve the receipt in Room. An unreadable latest item cannot seed
    // either the editor or the USB "previous" indicator, even when disabled.
    internal val latestAutomatic get() = studio.observeLatestAutomatic().map { row ->
        try { row?.value() }
        catch(e:CancellationException){throw e}
        catch(_:Exception){null}
    }.flowOn(editDispatcher)
    internal val galleryVersions11 get()=studio.publishedVersions11()
    internal val presets = MutableStateFlow(readPresets())
    private val sourceWarning197="无法读取自动出片的效果来源，保留原片。请重新选择效果来源。"
    private val initialSource197 = if (!prefs.contains("studio_source")) StudioSource.CURRENT else {
        val name = try { prefs.getString("studio_source", null) } catch (_:ClassCastException) { null }
        StudioSource.entries.firstOrNull { it.name == name }
    }
    internal val autoStudio = MutableStateFlow(AutoStudio(
        enabled = prefs.getBoolean("studio_enabled", settings.autoDownload && settings.captureUseRecipe),
        source = initialSource197 ?: StudioSource.CURRENT,
        unresolvedSource197 = initialSource197 == null,
        fixed = prefRecipe("studio_fixed"),
        delivery=AutoDelivery11.load(prefs.getString("studio_delivery11",null)),
        output = when(val saved=OutputRead153.from(prefs)){
            OutputRead153.Absent -> recipe.value.export.copy(format = StillFormat129.JPEG,
                toDownloads = settings.savePath == AppSettings.SAVE_PATH_DOWNLOAD)
            is OutputRead153.Configured -> saved.output
            OutputRead153.NeedsChoice -> ExportLayer(pendingOutput154=true)
        },
    ))
    val looks = MutableStateFlow(readLooks())

    private fun prefRecipe(key: String): FinishRecipe? =
        runCatching { prefs.getString(key, null)?.let { FinishJson.fromJson(JSONObject(it)) } }.getOrNull()

    private fun readPresets(): List<FinishRecipe> = runCatching {
        val saved = org.json.JSONArray(prefs.getString("studio_presets", "[]"))
        (0 until saved.length()).mapNotNull { runCatching { FinishJson.fromJson(saved.getJSONObject(it)) }.getOrNull() }
    }.getOrDefault(emptyList())

    internal fun sampleUri(): Uri? = prefs.getString("studio_sample_uri", null)?.let(Uri::parse)
    internal fun saveSampleUri(uri: Uri?) { prefs.edit().putString("studio_sample_uri", uri?.toString()).apply() }

    internal fun savePreset(name: String, value: FinishRecipe) {
        val preset = value.portablePreset24(name,System.currentTimeMillis())
        val next = (listOf(preset) + presets.value.filterNot { it.meta.displayName == name }).take(100)
        val saved=org.json.JSONArray(next.map { FinishJson.toJson(it) })
        if(!keepUnreadable196("studio_presets",saved) { FinishJson.fromJson(it) })return
        prefs.edit().putString("studio_presets", saved.toString()).apply()
        presets.value = next
    }

    // Entries omitted by readPresets/readLooks remain owned by the user.
    // Do not rewrite a broken list with just its parsable subset.
    private fun keepUnreadable196(key:String,out:org.json.JSONArray,read:(JSONObject)->Unit):Boolean {
        try {
            val previous=org.json.JSONArray(prefs.getString(key,"[]"))
            for(i in 0 until previous.length()) {
                try { read(previous.getJSONObject(i)) }
                catch(_:Exception){out.put(previous.get(i))}
            }
            return true
        }catch(_:Exception){
            onWarning("无法完整读取既有预设，未覆盖。")
            return false
        }
    }

    internal fun showDraft(value: Boolean) {
        val show = value && sampleDraft.value != null
        draftPreview.value = show
        prefs.edit().putBoolean("draft_preview", show).apply()
    }

    internal fun saveDraft(next: FinishRecipe?) {
        prefs.edit().putString("sampleDraft", next?.let { FinishJson.toJson(it).toString() }).apply()
        sampleDraft.value = next
        showDraft(next != null)
    }

    internal fun pickStudioSource(source: StudioSource, preset: FinishRecipe? = null) {
        if (source == StudioSource.FIXED && preset == null) return
        synchronized(intakeGate) {
            configure197(autoStudio.value.choose(source, preset), explicitSource = true)
        }
        showDraft(false)
    }

    /** Change the active recipe source, never the capture opt-in or the user's sample draft. */
    internal fun updateAutoPortrait(source:ColorLayer?):String? = synchronized(intakeGate) {
        if(unreadableCurrent196)return@synchronized recipeWarning196
        source?.portrait?.incompatible199(PortraitHost.algorithms)?.let { (step,reason) ->
            return@synchronized "自动配方未改动。"+step.algorithm+" · "+reason
        }
        val current=recipe.value
        val next=current.copy(color=current.color.copy(
            portrait=source?.portrait?.takeIf { it.active }?.portableAuto282(),
            skinGuard=source?.skinGuard?.takeIf { it.active }?.forAuto(),
            reshape=source?.reshape?.let(ReshapeHistory48::forAuto)))
        val ticket=next.copy(export=autoStudio.value.output)
        if(ticket.color.portrait?.nativeTexture==true && ticket.export.sizeMode!=SizeMode.SOURCE)
            return@synchronized "请先把自动出片尺寸设为原图，再同步原尺度磨皮。"
        if(ticket.color.reshape!=null)try { ShapeRender48.validate(ticket) }
        catch(e:IllegalArgumentException){return@synchronized e.message?:"此塑形无法同步"}
        if(ticket.color.skinGuard!=null)SkinProtection.reason(ticket)?.let {
            return@synchronized "自动配方未改动。$it"
        }
        save(next)
        pickStudioSource(StudioSource.CURRENT)
        null
    }

    internal fun applyDraft(next: FinishRecipe) = synchronized(intakeGate) {
        saveCurrent196(next)
        saveDraft(null)
        if (autoStudio.value.unresolvedSource197 || autoStudio.value.source != StudioSource.CURRENT)
            configure197(autoStudio.value.choose(StudioSource.CURRENT), explicitSource = true)
    }

    private val intakeGate = Any()
    internal val intakeActivation = MutableStateFlow(com.nikonlink.app.camera.gallery.StudioIntakeActivation(
        0L, android.os.SystemClock.elapsedRealtimeNanos(), autoStudio.value.enabled))
    internal fun intakeState() = synchronized(intakeGate) { intakeActivation.value to autoStudio.value }
    private val previous45=PreviousCapture45()
    private val previous249=if(org.nlink.portrait.Htp14.daily249())MutableStateFlow(emptyList<String>()) else null
    init {
        previous249?.let{PortraitDaily249.watch(editorScope,context,recipe,autoStudio,it)}
    }
    private val previousObserverStarted=java.util.concurrent.atomic.AtomicBoolean()
    private fun startPreviousObserver45() {
        if (!previousObserverStarted.compareAndSet(false,true)) return
        var revision=previous45.revision
        editorScope.launch {
            try {
                studio.observeLatestAutomatic().collect {
                    revision=previous45.observed(revision,runCatching{it?.value()}.getOrNull())
                    previous249?.value=PortraitDaily249.ids(previous45.value)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No inferred preset on a failed read. A later session may retry.
                previousObserverStarted.set(false)
            }
        }
    }

    internal suspend fun prepareUsbIntake45() {
        val (activation,config)=intakeState()
        startPreviousObserver45()
        if (!config.enabled || config.source!=StudioSource.PREVIOUS) return
        val ready=previous45.awaitIfSelected(config)
        synchronized(intakeGate) {
            if (intakeActivation.value!=activation || autoStudio.value!=config || previous45.value!=null) return
            onWarning(if (ready) "没有此前成功应用的效果，保留已接收照片。"
                else "尚未读到上一张效果，先保留已接收照片。")
        }
    }

    private fun forCapture196(config:AutoStudio,previous:FinishRecipe?):FinishRecipe? {
        if(config.unresolvedSource197 || autoStudio.value.unresolvedSource197) {
            if(config.enabled && autoStudio.value.unresolvedSource197)onWarning(sourceWarning197)
            return null
        }
        if(config.enabled && config.source==StudioSource.CURRENT && unreadableCurrent196) {
            onWarning(recipeWarning196)
            return null
        }
        val base=config.recipe(recipe.value,previous)?:return null
        if(config.source==StudioSource.ORIGINAL)return base
        val generation=try { People282.revision(context) } catch(_:Exception) {
            onWarning("本机人物档案暂时不可用，仅保留原片。请检查人物管理。")
            return null
        }
        if(generation!=null && base.export.ultraHdr){
            onWarning("按人物美颜与 HDR 不兼容，仅保留原片。请改用 SDR 或关闭按人物美颜。")
            return null
        }
        return PeopleMatch282.freeze(base,config.source,generation)
    }

    internal fun captureSnapshot11():Pair<com.nikonlink.app.camera.gallery.StudioIntakeActivation,Pair<FinishRecipe?,AutoDelivery11>?> {
        startPreviousObserver45()
        return synchronized(intakeGate){
            val config=autoStudio.value
            intakeActivation.value to if(config.enabled)forCapture196(config,previous45.value)
                .let{
                    if(it==null && config.output.pendingOutput154 && !config.unresolvedSource197) onWarning(
                        "缺少预设或上一张效果，未建立出片任务。请确认出片设置和效果来源，需要 NEF 时请从相机卡补收。")
                    it to config.delivery
                } else null
        }
    }

    /** Explicit user action only. Does not resume existing tickets without a separate retry. */
    internal fun confirmAutoOutput154(value:ExportLayer, delivery:AutoDelivery11 = autoStudio.value.delivery) = synchronized(intakeGate) {
        val current=autoStudio.value
        if(!current.output.pendingOutput154 || current.delivery!=delivery ||
            OutputRead153.from(prefs)!==OutputRead153.NeedsChoice) return@synchronized false
        if(value.pendingOutput154 || value.ultraHdr ||
            (value.format==StillFormat129.PNG &&
                (delivery==AutoDelivery11.QUICK || value.sizeMode!=SizeMode.SOURCE))) return@synchronized false
        configure154(autoStudio.value.copy(output=value))
        status.update{if(it.warning==OutputHold154.MESSAGE)it.copy(warning="")else it}
        true
    }

    internal fun pngConflict217(config: AutoStudio, active: FinishRecipe = recipe.value): String? = when {
        config.output.pendingOutput154 -> OutputHold154.MESSAGE
        config.delivery == AutoDelivery11.QUICK -> "快速副本只支持 JPEG。请先选择高画质或快速＋高画质。"
        config.output.ultraHdr -> "PNG 只支持 SDR。请先关闭 HDR。"
        config.preview(active, previous45.value)?.color?.reshape != null ->
            "当前配方含塑形，不能导出 PNG。请先更换配方或关闭塑形。"
        else -> null
    }

    internal fun editOutput217(expected: AutoStudio, value: ExportLayer) = synchronized(intakeGate) {
        val current = autoStudio.value
        if (value.pendingOutput154 || current.output.pendingOutput154 ||
            expected.copy(output = current.output) != current || current.output.format != value.format ||
            expected.output.format != value.format) return@synchronized
        val next = if (current.output == expected.output) value else {
            // A slider can emit multiple changes before Compose displays its next value.
            if (value != expected.output.copy(jpegQuality = value.jpegQuality)) return@synchronized
            current.output.copy(jpegQuality = value.jpegQuality)
        }
        configure197(current.copy(output = next), explicitSource = false)
    }

    /** An explicit choice for future captures only. Never rewrite held, running or historical jobs. */
    internal fun selectFormat217(expected: AutoStudio, target: StillFormat129): Boolean = synchronized(intakeGate) {
        val current = autoStudio.value
        val out = current.output
        if (expected != current || out.pendingOutput154 || out.format == target) return@synchronized false
        if (target == StillFormat129.PNG) {
            pngConflict217(current)?.let { onWarning(it); return@synchronized false }
        }
        val size = if (target == StillFormat129.PNG) SizeMode.SOURCE else {
            val saved = try { prefs.getString("studio_jpeg_size217", null) } catch (_: ClassCastException) { null }
            SizeMode.entries.firstOrNull { it.name == saved } ?: out.sizeMode
        }
        val next = out.copy(format = target, sizeMode = size)
        configure197(current.copy(output = next), explicitSource = false)
        autoStudio.value.output == next
    }

    internal fun configureAuto(next: AutoStudio) = configure197(next, explicitSource = false)
    private fun configure197(next: AutoStudio, explicitSource: Boolean) = synchronized(intakeGate) {
        val old=autoStudio.value
        if(!explicitSource && old.unresolvedSource197 != next.unresolvedSource197)return@synchronized
        // A toggle, source switch, or stale callback must not repair or reintroduce invalid settings.
        val candidate=if(old.output.pendingOutput154 ||
            next.output.pendingOutput154) next.copy(output=old.output) else next
        val conflict=old.outputChangeConflict169(candidate)
        if(conflict!=null) {
            warning170=conflict
            onWarning(conflict)
            return@synchronized
        }
        configure154(candidate)
        if(candidate.outputConflict169()==null) {
            val prior=warning170
            if(prior!=null)status.update { if(it.warning==prior)it.copy(warning="") else it }
            warning170=null
        }
    }

    private fun configure154(next:AutoStudio) {
        val old = intakeActivation.value
        prefs.edit().putBoolean("studio_enabled", next.enabled)
            .apply {
                if(!next.unresolvedSource197) putString("studio_source", next.source.name)
                // Unrelated changes must not normalize or strip fields of a readable older preset.
                if(next.fixed!=autoStudio.value.fixed)
                    putString("studio_fixed", next.fixed?.let { FinishJson.toJson(it).toString() })
                val before = autoStudio.value.output
                if (!before.pendingOutput154 && before.format == StillFormat129.JPEG &&
                    next.output.format == StillFormat129.PNG && !next.output.pendingOutput154)
                    putString("studio_jpeg_size217", before.sizeMode.name)
                if(!next.output.pendingOutput154)
                    putString("studio_output", FinishJson.toJson(next.output).toString())
            }
            .putString("studio_delivery11",next.delivery.name).apply()
        autoStudio.value = next
        if(!next.unresolvedSource197)status.update { if(it.warning==sourceWarning197)it.copy(warning="") else it }
        if (old.enabled != next.enabled) intakeActivation.value =
            com.nikonlink.app.camera.gallery.StudioIntakeActivation(old.generation + 1,
                android.os.SystemClock.elapsedRealtimeNanos(), next.enabled)
    }

    internal suspend fun automaticRecipe(config: AutoStudio = autoStudio.value): FinishRecipe? {
        val previous = if (config.enabled && config.source == StudioSource.PREVIOUS)
            withContext(editDispatcher) {
                val last=studio.latestAutomatic()
                try { last?.value() }
                catch(e:CancellationException){throw e}
                catch(_:Exception){null}
            } else null
        val next = synchronized(intakeGate) {
            val result=forCapture196(config,previous)
            if(config.unresolvedSource197 || autoStudio.value.unresolvedSource197 ||
                (config.source==StudioSource.CURRENT && unreadableCurrent196))return null
            result
        }
        if (config.enabled && next == null && config.recipe(recipe.value,previous)==null) onWarning(if (config.source == StudioSource.FIXED)
            "尚未选择固定预设，保留已接收照片。" else "没有此前成功应用的效果，保留已接收照片。")
        return next
    }

    /** Opportunistic graph preparation on the existing intake IO dispatcher.
     * Only a model ID crosses into the loader, never a photo or capture ticket. */
    internal fun prewarmCapture33(snapshot:FinishRecipe) {
        if(!com.nikonlink.app.BuildConfig.DEBUG||!com.nikonlink.app.BuildConfig.NLINK_HTP14)return
        val layer=snapshot.color.portrait?.takeIf{it.active}?:return
        try{
            val ids=layer.steps.asSequence().map{it.algorithm}.filter{
                it=="textured" || it=="neutral_gray" || it=="face_skin_unify"
            }.distinct().toList()
            if(ids.isEmpty() || !ExportPressure.residentAllowed())return
            org.nlink.portrait.Htp14.configure(context)
            if(!org.nlink.portrait.Htp14.parallel31())return
            android.util.Log.i("NLinkHTP14","capturePrefetch33 requested="+ids.size+" bootNs="+android.os.SystemClock.elapsedRealtimeNanos())
            org.nlink.portrait.Htp14.prewarm(context,PortraitHost.root(context),*ids.toTypedArray())
        }catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:RuntimeException){android.util.Log.w("NLinkHTP14","capturePrefetch33 unavailable")}
        catch(_:LinkageError){android.util.Log.w("NLinkHTP14","capturePrefetch33 unavailable")}
    }

    /** Separate from portrait prefetch. Only the bundled LUT predictor is opened.
     * The foreground always re-enters checkBaseAdmission, even on a successful load. */
    internal fun prewarmAes127(snapshot:FinishRecipe) {
        if(!com.nikonlink.app.BuildConfig.DEBUG || !com.nikonlink.app.BuildConfig.NLINK_HTP14)return
        if(snapshot.color.aes?.let{it.active&&it.isFormer}!=true)return
        if(snapshot.export.ultraHdr || snapshot.color.staticBase?.active==true)return
        try {
            if(!java.io.File(context.cacheDir,"clock124").isFile ||
               !java.io.File(context.cacheDir,"warm127").isFile)return
            LutFormer.request127(context,{
                val p=ExportPressure.packetPressure76()
                RenderMemory.remainingHeap()>=(96L shl 20) && !p.low && p.thermal in 0..1 &&
                    p.held>=0 && p.available>=p.held && p.available-p.held>=(768L shl 20) &&
                    p.slots>=2 && ExportPressure.residentAllowed()
            }) { work -> editorScope.launch(Dispatchers.IO){ensureActive();work()} }
        } catch(cancel:CancellationException){throw cancel}
          catch(_:RuntimeException){android.util.Log.w("NLinkRaw12Default","student warmup unavailable")}
          catch(_:LinkageError){android.util.Log.w("NLinkRaw12Default","student runtime unavailable")}
          catch(_:OutOfMemoryError){return} // optional prefetch only, never mask admission failures
    }

    private val captureReceiptMutex = Mutex()
    private val capturedSources=CaptureSourceJournal11(java.io.File(context.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY),
        completedPaths = {
            studio.completedCaptureSources().mapNotNullTo(HashSet()) { source ->
                val uri=Uri.parse(source)
                uri.path?.takeIf { uri.scheme=="file" && uri.authority.isNullOrEmpty() &&
                    Uri.fromFile(java.io.File(it)).toString()==source }
            }
        })
    internal data class CapturedDestination(val uri:Uri,val privateSource:Boolean)

    internal fun prepareCaptureSource(source:java.io.File,name:String,snapshot:FinishRecipe,
        publicOriginal:Boolean,destination:String?,receivedNs:Long,keyForSha:(String)->String,checkpoint:()->Unit,
        delivery:AutoDelivery11=AutoDelivery11.LEGACY,pairedGroup:String?=null,
        camera49: CameraJpeg49? = null,part186:OwnedPart186?=null):
        CaptureSourceJournal11.Entry = capturedSources.prepare(source,name,FinishJson.toJson(snapshot).toString(),
            publicOriginal,destination,receivedNs,keyForSha,checkpoint,delivery,pairedGroup,camera49,part186).also {
            // Persist the observed partner before waiting for the asynchronous journal commit.
            CompanionWait45.requiresNef(it, transferQueue45?.value.orEmpty())
        }

    internal suspend fun acceptCapturedSource(entry:CaptureSourceJournal11.Entry,checkpoint:()->Unit):CapturedDestination =
        withContext(Dispatchers.IO){
            captureReceiptMutex.withLock {
                capturedCommit(entry,entry.receivedNs,checkpoint)
            }
        }

    @Volatile private var transferQueue45: StateFlow<List<TransferTask>>? = null
    internal fun bindUsbCompanion45(queue: StateFlow<List<TransferTask>>) {
        transferQueue45 = queue
    }

    // One optional companion per photo, on the existing queue (never a second job store).
    // Crash before the grace wake is recovered from the same paired source manifest on startup.
    private val pendingPairChecks11=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val liveGroupArrival11=java.util.concurrent.ConcurrentHashMap<String,Long>()
    private fun finishMissingCompanion11(entry:CaptureSourceJournal11.Entry, grace49:Long=CompanionWait45.GRACE_MS){
        val key=entry.pairedGroup?:return
        if(pendingPairChecks11.size>=64){
            requestCompanionScan49()
            return
        }
        if(!pendingPairChecks11.add(key))return
        // Keep only the small receipt while a partner is in flight. A full recipe
        // may occupy 512 KiB. Reopen it only in the single serialized commit.
        val waiting=entry.copy(recipe="")
        val digest=CaptureVersions11.hash(entry.recipe)
        editorScope.launch(Dispatchers.IO){
            try{
                CompanionWait45.await(waiting, transferQueue45, grace49)
                val job=currentCoroutineContext().job
                captureReceiptMutex.withLock{
                    val eligible=capturedSources.companion49(waiting.receipt)?:return@withLock
                    check(eligible.copy(recipe="")==waiting && CaptureVersions11.hash(eligible.recipe)==digest) {
                        "自动出片记录已变化，未补交"
                    }
                    val promoted=if(eligible.delivery==AutoDelivery11.QUICK)AutoDelivery11.FULL else AutoDelivery11.QUICK
                    val id=CaptureVersions11.id(key,digest,quick=promoted==AutoDelivery11.QUICK,
                        awaitPairedQuick=promoted==AutoDelivery11.FULL)
                    if(studio.job(id)!=null)return@withLock
                    CompanionWait45.holdReason(eligible, transferQueue45?.value.orEmpty())?.let { reason ->
                        onWarning(eligible.name + " · " + reason)
                        return@withLock
                    }
                    check(capturedSources.verify(eligible){job.ensureActive()}){"自动出片原件已变，无法补齐版本"}
                    val photo=StudioPhoto(Uri.fromFile(eligible.source),eligible.name)
                    filmSources[photo.source]=photo
                    val recipe=FinishJson.fromJson(JSONObject(eligible.recipe))
                    // The absent FULL role must never be filled from a JPEG when
                    // PNG was requested. Keep the paired ID free for the real NEF.
                    if(!eligible.raw && promoted==AutoDelivery11.FULL && recipe.export.format==StillFormat129.PNG){
                        onWarning(eligible.name+" · PNG 需要 NEF，未将快速版当作原片。请在图库补选 NEF。")
                        return@withLock
                    }
                    // A companion may have been queued during the full source hash read.
                    CompanionWait45.holdReason(eligible, transferQueue45?.value.orEmpty())?.let { reason ->
                        onWarning(eligible.name + " · " + reason)
                        return@withLock
                    }
                    studio.enqueueCaptureVersions(photo.source,eligible.name,key,eligible.recipe,recipe,promoted.name,
                        sharedPair=true,fallback11=true).forEach { job->
                            if(exportTimingFixture!=null){
                                liveGroupArrival11[key]?.let{stamp(job.ticket,"arrival_ns",it)}
                                stamp(job.ticket,"queued_ns")
                            }
                        }
                    android.util.Log.i("NLinkDelivery11","companionFallback role="+promoted.name+" orphanGraceMs="+CompanionWait45.GRACE_MS)
                }
                resumeJobs()
            }catch(t:CancellationException){throw t}
             catch(t:Exception){onFailed(waiting.name,t)}
            finally{pendingPairChecks11.remove(key);liveGroupArrival11.remove(key)}
        }
    }

    private suspend fun capturedCommit(entry:CaptureSourceJournal11.Entry,timing:Long,checkpoint:()->Unit,deferPair49:Boolean=false,
        explicit200:Boolean=false):CapturedDestination {
        if(timing>0L)entry.pairedGroup?.let{ group->
            if(liveGroupArrival11.size<256||liveGroupArrival11.containsKey(group))
                liveGroupArrival11.merge(group,timing,::minOf)
        }
        check(capturedSources.usable(entry)){"原件暂存不可用，请重新获取相机原件"}
        CompanionWait45.requiresNef(entry, transferQueue45?.value.orEmpty())
        val original=if(entry.publicOriginal)io.publishCapturedOriginal(entry,checkpoint)else null
        val owned=Uri.fromFile(entry.source)
        if(original!=null)rawLinks47.bind(owned,original,entry.sha)
        CameraJpeg49.recover(entry)?.let { source ->
            checkpoint()
            // Same receipt on retry. Persist before Room admission and journal acknowledgement.
            RawPairStore47(context).remember(original ?: owned,source,entry.sha)
        }
        val recipe=Unreadable200.decode(entry.recipe)
        if(recipe==null){
            // Recovery already verified this source. A live delivery may refer to an
            // old immutable receipt, so verify that uncommon case before parking.
            if(!deferPair49)check(capturedSources.verify(entry,checkpoint)){"拍摄原件已变化。"}
            checkpoint()
            withContext(editDispatcher){
                Unreadable200.park(database,studio,entry)
                wake214(!deferPair49 && project214(true,owned.toString(),original))
            }
            onWarning(Unreadable200.MESSAGE)
            return CapturedDestination(original?:owned,original==null)
        }
        val photo=StudioPhoto(owned,entry.name)
        // The immutable receipt precedes admission. A retry must never sample the live preset
        // or the current PhotoEdit, which might already contain later changes.
        withContext(Dispatchers.IO) {
            captureRecipes256.remember(photo.source,entry.sha,recipe)
            original?.let { captureRecipes256.remember(sourceUri(it.toString()),entry.sha,recipe) }
        }
        filmSources[photo.source]=photo
        withContext(editDispatcher){
            Unreadable200.admit(database,studio,entry,explicit200) {
                if(entry.delivery==AutoDelivery11.LEGACY)
                    listOf(studio.enqueueReceipt(photo.source,entry.name,recipe,true,entry.receipt))
                else studio.enqueueCaptureVersions(photo.source,entry.name,entry.pairedGroup?:entry.receipt,
                    entry.recipe,recipe,entry.delivery.name,entry.pairedGroup!=null)
            }.forEach{ job ->
                if(exportTimingFixture!=null){
                    if(timing>0L)stamp(job.ticket,"arrival_ns",timing)
                    stamp(job.ticket,"queued_ns")
                }
            }
            // Keep cold recovery coalesced. Signal inside this dispatch so a
            // cancelled caller cannot strand a committed ticket on return.
            wake214(!deferPair49 && project214(true,photo.source,original))
        }
        // After interruption between Room commit and this flag, adopt the same existing ticket.
        capturedSources.acknowledge(entry)
        if(!deferPair49)finishMissingCompanion11(entry)
        return CapturedDestination(original?:owned,original==null)
    }

    private val recoveryScan49=Mutex()
    private val rescanPending49=java.util.concurrent.atomic.AtomicBoolean()

    /** At most one walk and one wake. Neither holds the receipt lock while waiting.
     * A wake represents any number of committed receipts beyond the live cap. */
    private fun requestCompanionScan49(){
        if(!rescanPending49.compareAndSet(false,true))return
        editorScope.launch(Dispatchers.IO){
            recoveryScan49.withLock {
                rescanPending49.set(false)
                scanCompanions49()
            }
        }
    }

    private suspend fun scanCompanions49(){
        val start=System.nanoTime()
        try {
            capturedSources.recoverPages49(true,{key,error->onFailed(key,error)}) { entry ->
                try {
                    val key=checkNotNull(entry.pairedGroup)
                    val quick=entry.delivery!=AutoDelivery11.QUICK
                    val id=CaptureVersions11.id(key,CaptureVersions11.hash(entry.recipe),
                        quick=quick,awaitPairedQuick=!quick)
                    if(studio.job(id)!=null || pendingPairChecks11.contains(key))return@recoverPages49
                    // Give live captures headroom. Recoveries share one startup grace
                    // instead of charging a full delay for every page in the history.
                    while(pendingPairChecks11.size>=16)delay(30)
                    captureReceiptMutex.withLock {
                        val elapsed=((System.nanoTime()-start)/1_000_000L).coerceAtLeast(0L)
                        finishMissingCompanion11(entry,(CompanionWait45.GRACE_MS-elapsed).coerceAtLeast(0L))
                    }
                }catch(t:CancellationException){throw t}
                catch(t:Exception){onFailed(entry.name,t)}
            }
        }catch(t:CancellationException){throw t}
        catch(t:Exception){onFailed("恢复自动出片版本",t)}
    }

    internal fun recoverCapturedSources() {
        editorScope.launch(Dispatchers.IO) {
            val job=currentCoroutineContext().job
            try {
                capturedSources.recoverPages49(false,{key,error->onFailed(key,error)}) { entry ->
                    try {
                        captureReceiptMutex.withLock {
                            if(!capturedSources.admitted49(entry) &&
                                studio.viewJob92(Unreadable200.key(entry))==null){
                                check(capturedSources.verify(entry){job.ensureActive()}){"原件暂存已缺失或变化，请重新获取原图"}
                                capturedCommit(entry,0L,{job.ensureActive()},deferPair49=true)
                            }
                        }
                    }catch(t:CancellationException){throw t}
                    catch(t:Exception){onFailed(entry.name,t)}
                }
            }catch(t:CancellationException){throw t}
            catch(t:Exception){onFailed("恢复自动出片",t)}
            // Draining admitted jobs never waits for a disconnected partner.
            resumeJobs()
            recoveryScan49.withLock { scanCompanions49() }
        }
    }

    internal suspend fun acceptAutomatic(uri: Uri, name: String, snapshot: FinishRecipe, receipt: String? = null,
                                          localReadableNs:Long=0L) {
        val photo = StudioPhoto(uri, name)
        filmSources[photo.source] = photo
        withContext(editDispatcher) {
            val job=studio.enqueueReceipt(photo.source, name, snapshot, true, receipt)
            if(exportTimingFixture!=null){
                if(localReadableNs>0L)stamp(job.ticket,"arrival_ns",localReadableNs)
                stamp(job.ticket,"queued_ns")
            }
        }
        resumeJobs()
    }

    internal suspend fun originalFor(photo: StudioPhoto): StudioPhoto = withContext(editDispatcher) {
        val job = studio.result(photo.source) ?: return@withContext rawLinks47.original(photo)
        if (publishedOrigin83(photo.uri, job)) filmPhoto(job.source).copy(name = job.name) else photo
    }

    private fun readLooks(): List<StudioLook> = runCatching {
        val records = org.json.JSONArray(prefs.getString("looks", "[]"))
        (0 until records.length()).mapNotNull { i ->
            runCatching {
                val entry = records.getJSONObject(i)
                StudioLook(entry.getString("name"), FinishJson.readColorLayer(entry.getJSONObject("color")))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun updateLook(previous: StudioLook?, replacement: StudioLook?) {
        val list = looks.value.toMutableList()
        if (previous != null) list.remove(previous)
        if (replacement != null) list.add(0, replacement)
        val json = org.json.JSONArray()
        list.forEach { item ->
            json.put(JSONObject().put("name", item.name).put("color", FinishJson.toJson(item.color)))
        }
        if(!keepUnreadable196("looks",json) {
            it.getString("name")
            FinishJson.readColorLayer(it.getJSONObject("color"))
        })return
        prefs.edit().putString("looks", json.toString()).apply()
        looks.value = list
    }
    private var warning170:String?=autoStudio.value.takeUnless { it.output.pendingOutput154 }?.outputConflict169()
    val status = MutableStateFlow(FinishStatus(
        summary = prefs.getString("summary", "").orEmpty(), failure = prefs.getString("failure", "").orEmpty(),
        warning=if(autoStudio.value.unresolvedSource197)sourceWarning197
            else if(autoStudio.value.output.pendingOutput154)OutputHold154.MESSAGE else warning170.orEmpty(),
    ))
    val pipeline = FinishPipeline(context, { recipe.value }, { settings.autoFinishEnabled && !unreadableCurrent196 && !autoStudio.value.unresolvedSource197 }, { settings.includeNef },
        this, publish = io::publish)
    private val reasons = mutableMapOf<String, Int>()

    private fun unreadableCurrent197(message:String):FinishRecipe {
        unreadableCurrent196=true
        settings.autoFinishEnabled=false
        prefs.edit().putString("failure",message).apply()
        return FinishRecipe()
    }

    private fun load(): FinishRecipe {
        if(prefs.contains("recipe")) {
            return runCatching {
                FinishJson.fromJson(JSONObject(checkNotNull(prefs.getString("recipe",null))))
            }.getOrElse { unreadableCurrent197(it.message ?: "配方读取失败") }
        }
        // An enabled pre-studio LUT is a required effect, not an optional embellishment.
        val legacyColor = try {
            if (!settings.autoApplyLut) ColorLayer() else {
                val lut = LutStore.activeFile(context.filesDir)
                check(lut.isFile)
                files.color(Uri.fromFile(lut), false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return unreadableCurrent197("旧版 LUT 缺失或无法读取。请重新导入并应用效果，或明确选择原图。")
        }
        return FinishRecipe.fresh63().copy(
            color = legacyColor,
            layout = if (settings.autoApplyStyle) LayoutLayer(formatId = settings.exportStyle) else LayoutLayer(),
        )
    }

    internal fun setAutomaticMask(mask:LocalMask,remove:Boolean):String? = synchronized(intakeGate) {
        if(unreadableCurrent196){
            onWarning(recipeWarning196)
            return@synchronized recipeWarning196
        }
        val command=AutoMaskCommand.from(mask)
        val active=recipe.value
        val others=active.automaticMasks.filterNot{it.parameters.kind==mask.kind}
        save(active.copy(automaticMasks=if(remove)others else others+command))
        null
    }

    fun save(value: FinishRecipe) = synchronized(intakeGate) {
        // A UI fallback echoed unchanged is not an instruction to replace a missing recipe.
        if(unreadableCurrent196 && value==recipe.value) {
            onWarning(recipeWarning196)
            return@synchronized
        }
        saveCurrent196(value)
    }

    private fun saveCurrent196(value:FinishRecipe) {
        val encoded=FinishJson.toJson(value).toString()
        prefs.edit().putString("recipe", encoded).apply()
        recipe.value = value
        unreadableCurrent196=false
        status.update { if(it.warning==recipeWarning196)it.copy(warning="") else it }
    }

    override fun onQueued(total: Int) {
        status.update { it.copy(queued = total, warning = if (it.queued == 0 && total > 0) "" else it.warning) }
    }
    override fun onStarted(name: String) { status.update { it.copy(processing = name) } }
    override fun onWarning(message: String) { status.update { it.copy(warning = message) } }
    fun captureResult(message: String, failed: Boolean = false) {
        val error = if (failed) message else ""
        prefs.edit().putString("summary", message).putString("failure", error).apply()
        status.update { it.copy(summary = message, failure = error) }
    }
    override fun onFinished(name: String, outputUri: Uri) { status.update { it.copy(processing = "") } }
    override fun onSkipped(name: String, reason: FinishPipeline.SkipReason) {
        reasons[reason.label] = (reasons[reason.label] ?: 0) + 1
        if (reason == FinishPipeline.SkipReason.QUEUE_FULL) onWarning(reason.label)
    }
    override fun onFailed(name: String, error: Throwable) {
        val message = "$name · ${error.message ?: error.javaClass.simpleName}"
        prefs.edit().putString("failure", message).apply()
        status.update { it.copy(failure = message, processing = "") }
    }
    override fun onBatchDone(ok: Int, skipped: Int, failed: Int) {
        val now = System.currentTimeMillis()
        val why = reasons.entries.joinToString("、") { "${it.key} ${it.value}" }
        reasons.clear()
        if (!settings.autoFinishEnabled && ok + failed == 0 && why.startsWith("自动出片未开启")) return
        settings.lastProcessedAt = now
        settings.lastProcessedCount = ok
        val summary = listOf(DateFormat.getDateTimeInstance().format(Date(now)),
            "成功 $ok 张 / 跳过 $skipped 张 / 失败 $failed 张", why).filter { it.isNotBlank() }.joinToString("\n")
        prefs.edit().putString("summary", summary).apply()
        status.update { it.copy(processing = "", summary = summary) }
    }
}


data class StudioLook(val name: String, val color: ColorLayer)
