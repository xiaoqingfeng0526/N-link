package com.nikonlink.app.shared.data

import androidx.room.*
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

@Entity(tableName = "studio_edits")
data class PhotoEdit(
    @PrimaryKey val source: String,
    val recipe: String,
    val revision: Long = 1,
    val exported: Long = 0,
    val stars: Int = 0,
    val favorite: Boolean = false,
) {
    fun value() = FinishJson.fromJson(JSONObject(recipe))
    val pending get() = revision != exported && !Quick169.seed(this)
}

@Entity(tableName = "studio_jobs")
data class StudioJob(
    @PrimaryKey val ticket: String,
    val source: String, val name: String, val revision: Long,
    val recipe: String, val automatic: Boolean, val created: Long,
    val state: String = "queued", val destination: String = "", val failure: String = "",
) {
    fun value() = FinishJson.fromJson(JSONObject(recipe))
}

data class QueueRow47(val ticket:String,val source:String,val name:String,val automatic:Boolean,
    val state:String,val failure:String)

@Dao
abstract class StudioDao {
    @Query("SELECT * FROM studio_edits WHERE source=:source")
    abstract fun get(source: String): PhotoEdit?

    @Query("SELECT * FROM studio_edits WHERE source=:source")
    abstract fun observe(source: String): Flow<PhotoEdit?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun put(edit: PhotoEdit)

    @Transaction
    open fun save(source: String, recipe: FinishRecipe): PhotoEdit {
        val old = get(source)
        if (old?.value() == recipe) return old
        val json = FinishJson.toJson(recipe).toString()
        val next = old?.copy(recipe = json, revision = old.revision + 1) ?: PhotoEdit(source, json)
        return EditorBatch154.preserve(old, next).also(::put)
    }

    @Transaction
    open fun rate(source: String, stars: Int, favorite: Boolean) {
        val old = get(source) ?: PhotoEdit(source, FinishJson.toJson(FinishRecipe.fresh63()).toString(), 0)
        put(old.copy(stars = stars.coerceIn(0, 5), favorite = favorite))
    }

    @Transaction
    open fun sync(sources: List<String>, recipe: FinishRecipe, scope: RecipeScope) {
        val portable = recipe.copy(peopleRevision282=null,color=recipe.color.portableColor44())
        sources.distinct().forEach { source ->
            val existing = get(source)
            val target = existing.editorRecipe63()
            val next = portable.applyTo(target, scope)
            // A rating is not an edit. An empty sync cannot promote a rating to a pending edit.
            if (existing != null && existing.revision == 0L && existing.exported == 0L &&
                target == FinishRecipe.fresh63() && next == target)
                return@forEach
            save(source, next)
        }
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insert(job: StudioJob): Long

    @Query("SELECT * FROM studio_jobs WHERE ticket=:ticket")
    abstract fun job(ticket: String): StudioJob?

    // A source can have multiple versions. Never count a pending or failed sibling as done.
    @Query("SELECT source FROM studio_jobs WHERE source LIKE 'file:///%' GROUP BY source " +
        "HAVING MAX(automatic)=1 AND MIN(CASE WHEN state='done' AND destination<>'' THEN 1 ELSE 0 END)=1")
    abstract fun completedCaptureSources(): List<String>

    @Query("UPDATE studio_jobs SET source=:source,name=:name,revision=:revision,recipe=:recipe WHERE ticket=:ticket AND state='queued' AND destination=''")
    protected abstract fun adoptPendingSource11(ticket:String,source:String,name:String,revision:Long,recipe:String):Int

    @Query("SELECT * FROM studio_jobs WHERE destination=:destination AND state='done' LIMIT 1")
    abstract fun result(destination: String): StudioJob?

    @Query("SELECT * FROM studio_jobs WHERE automatic=1 AND state='done' ORDER BY created DESC, rowid DESC LIMIT 1")
    abstract fun latestAutomatic(): StudioJob?

    @Query("SELECT * FROM studio_jobs WHERE automatic=1 AND state='done' ORDER BY created DESC, rowid DESC LIMIT 1")
    abstract fun observeLatestAutomatic(): Flow<StudioJob?>

    @Query("SELECT * FROM studio_jobs ORDER BY created DESC, rowid DESC LIMIT 100")
    abstract fun queue(): Flow<List<StudioJob>>

    // Bound completed history only. Never load mask JSON to display a status or retry a ticket.
    @Query("""SELECT ticket,source,name,automatic,state,failure FROM studio_jobs
        WHERE state IN ('queued','running','failed','blocked_base')
            OR rowid IN (SELECT rowid FROM studio_jobs ORDER BY created DESC,rowid DESC LIMIT 100)
        ORDER BY created DESC,rowid DESC""")
    abstract fun queueRows47(): Flow<List<QueueRow47>>

    // Anchor to the newest edit first. Only that exact source, capture and recipe
    // may surface its sibling's actionable state. Queue eligibility is unchanged.
    @Query("""SELECT j.ticket,j.source,j.name,j.automatic,j.state,j.failure
        FROM (SELECT ticket,source,automatic FROM studio_jobs
              WHERE source=:source ORDER BY created DESC,rowid DESC LIMIT 1) AS latest
        JOIN studio_jobs AS j ON j.ticket IN (
            latest.ticket,
            CASE WHEN latest.automatic=1 AND latest.ticket LIKE 'auto11:%:q:%'
                 THEN replace(latest.ticket, ':q:', ':f:')
                 WHEN latest.automatic=1 AND latest.ticket LIKE 'auto11:%:f:%'
                 THEN replace(latest.ticket, ':f:', ':q:') END,
            CASE WHEN latest.automatic=1 AND latest.ticket LIKE 'auto11:%:q:%'
                 THEN replace(latest.ticket, ':q:', ':p:')
                 WHEN latest.automatic=1 AND latest.ticket LIKE 'auto11:%:p:%'
                 THEN replace(latest.ticket, ':p:', ':q:') END
        )
        WHERE j.source=latest.source AND j.automatic=latest.automatic
        ORDER BY CASE WHEN j.state IN ('failed','blocked_base') THEN 0
                      WHEN j.state='running' THEN 1 WHEN j.state='queued' THEN 2 ELSE 3 END,
                 j.created DESC,j.rowid DESC LIMIT 1""")
    abstract fun lastRow47(source:String): Flow<QueueRow47?>

    // Project only unfinished work. A paired full version can be waiting for a
    // different source (the camera JPEG) and must not appear ready meanwhile.
    @Query("""SELECT j.ticket,j.source,j.name,j.automatic,
        CASE WHEN j.state <> 'queued' THEN j.state
             WHEN q.state='blocked_base' THEN 'blocked_pair'
             WHEN j.ticket LIKE 'auto11:%:p:%' AND q.ticket IS NULL THEN 'waiting_pair'
             ELSE j.state END AS state, j.failure
        FROM studio_jobs j LEFT JOIN studio_jobs q ON q.ticket=CASE
             WHEN j.ticket LIKE 'auto11:%:p:%' THEN replace(j.ticket, ':p:', ':q:')
             WHEN j.ticket LIKE 'auto11:%:f:%' THEN replace(j.ticket, ':f:', ':q:')
             ELSE NULL END
        WHERE j.source=:source AND j.state IN ('queued','running','blocked_base')
        ORDER BY j.created DESC,j.rowid DESC""")
    abstract fun observeViewJobs92(source:String): Flow<List<QueueRow47>>

    @Query("SELECT ticket,source,name,automatic,state,failure FROM studio_jobs WHERE ticket=:ticket")
    abstract fun viewJob92(ticket:String): QueueRow47?

    // Read-only progress projection. Include parked work on cold start. The
    // actual claim queries below must never claim a blocked job.
    @Query("""SELECT j.ticket,j.source,j.name,j.automatic,
        CASE WHEN j.state='blocked_base' THEN 'blocked_base'
             WHEN q.state='blocked_base' THEN 'blocked_pair'
             WHEN j.ticket LIKE 'auto11:%:p:%' AND q.ticket IS NULL THEN 'waiting_pair'
             ELSE '' END AS hold
        FROM studio_jobs j LEFT JOIN studio_jobs q ON q.ticket=CASE
            WHEN j.ticket LIKE 'auto11:%:p:%' THEN replace(j.ticket, ':p:', ':q:')
            WHEN j.ticket LIKE 'auto11:%:f:%' THEN replace(j.ticket, ':f:', ':q:')
            ELSE NULL END
        WHERE j.state IN ('queued','running','blocked_base') ORDER BY j.created,j.rowid""")
    abstract fun pendingProgress47(): List<FinishPending47>

    @Query("SELECT * FROM studio_jobs WHERE ticket LIKE 'auto11:%' AND state='done' ORDER BY rowid DESC LIMIT 4096")
    abstract fun publishedVersions11():Flow<List<StudioJob>>

    @Query("SELECT j.* FROM studio_jobs j WHERE j.state IN ('queued','running') AND (j.ticket NOT LIKE 'auto11:%:f:%' OR NOT EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':f:', ':q:') AND q.state NOT IN ('done','failed'))) AND (j.ticket NOT LIKE 'auto11:%:p:%' OR EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':p:', ':q:') AND q.state IN ('done','failed'))) ORDER BY j.created, j.rowid LIMIT 1")
    abstract fun next(): StudioJob?

    @Query("SELECT j.* FROM studio_jobs j WHERE j.state IN ('queued','running') AND j.ticket NOT IN (:active) AND (j.ticket NOT LIKE 'auto11:%:f:%' OR NOT EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':f:', ':q:') AND q.state NOT IN ('done','failed'))) AND (j.ticket NOT LIKE 'auto11:%:p:%' OR EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':p:', ':q:') AND q.state IN ('done','failed'))) ORDER BY j.created, j.rowid LIMIT 1")
    abstract fun nextExcluding(active:List<String>):StudioJob?

    // A view anchors to the newest row even when it is terminal; never
    // resurrect an older pending edit of the same source.
    @Query("SELECT ticket,source,name,automatic,state,failure FROM studio_jobs WHERE source=:source ORDER BY created DESC,rowid DESC LIMIT 1")
    abstract fun viewHead92(source:String):QueueRow47?

    // Same QUICK/FULL and paired-source rules as next(), with an exact ticket.
    @Query("SELECT j.* FROM studio_jobs j WHERE j.ticket=:ticket AND j.state IN ('queued','running') AND (j.ticket NOT LIKE 'auto11:%:f:%' OR NOT EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':f:', ':q:') AND q.state NOT IN ('done','failed'))) AND (j.ticket NOT LIKE 'auto11:%:p:%' OR EXISTS (SELECT 1 FROM studio_jobs q WHERE q.ticket=replace(j.ticket, ':p:', ':q:') AND q.state IN ('done','failed'))) ORDER BY j.created, j.rowid LIMIT 1")
    abstract fun readyTicket92(ticket:String):StudioJob?

    @Query("UPDATE studio_jobs SET state='running', destination=:destination WHERE ticket=:ticket")
    abstract fun publishing(ticket: String, destination: String)

    @Query("UPDATE studio_jobs SET state='failed', failure=:message WHERE ticket=:ticket AND state!='done'")
    abstract fun failed(ticket: String, message: String)

    @Query("UPDATE studio_jobs SET state='blocked_base', failure=:message WHERE ticket=:ticket AND state!='done'")
    abstract fun blockedBase(ticket:String,message:String)

    @Query("UPDATE studio_jobs SET state='queued', failure='' WHERE ticket=:ticket AND state IN ('failed','blocked_base')")
    abstract fun retry(ticket: String)

    @Query("UPDATE studio_jobs SET state='queued', failure='' WHERE state='blocked_base' AND failure LIKE :pattern")
    abstract fun resumePortrait48(pattern:String):Int

    @Query("UPDATE studio_jobs SET state='done', destination=:dest, failure='' WHERE ticket=:ticket")
    protected abstract fun done(ticket: String, dest: String)

    @Query("UPDATE studio_edits SET exported=:revision WHERE source=:source AND revision=:revision")
    protected abstract fun mark(source: String, revision: Long)

    @Transaction
    open fun finish(job: StudioJob, dest: String) {
        if (EditorOrigin150.tagged155(job.ticket)) {
            val signed = checkNotNull(EditorOrigin150.read(job))
            val current = checkNotNull(this.job(job.ticket))
            check(EditorOrigin150.read(current) == signed)
            get(job.source)?.takeIf { it.revision == job.revision }?.let {
                EditorBatch154.requireCurrent(it, signed)
            }
        }
        done(job.ticket, dest)
        // Legacy tickets can carry a revision from an existing manual edit, even
        // from a different file before a paired source was adopted. Preserve done.
        if (job.automatic) {
            if (job.revision <= 0L) return
            val current = get(job.source) ?: return
            if (current.revision != job.revision || !canSign172(job, current)) return
        }
        mark(job.source, job.revision)
    }

    private fun canSign172(job: StudioJob, current: PhotoEdit): Boolean {
        // auto11 capture creates only the initial edit (or a replacement
        // for revision zero). Higher revisions were borrowed on admission.
        if (job.revision > 1L && CaptureVersions11.group(job.ticket) != null) return false
        if (current.recipe == job.recipe) return true
        return try {
            if (EditorBatch154.identity(current) != null) return false
            val request = job.value()
            val actual = current.value()
            if (actual == request) return true
            // retainApplied() can materialize masks on JPEG without advancing the revision.
            request.automaticMasks.isNotEmpty() && actual.automaticMasks.isEmpty() && retainedMasks173(request,actual) &&
                (job.name.endsWith(".jpg", true) || job.name.endsWith(".jpeg", true) ||
                    RawMask180.owns(job, current)) &&
                actual == request.copy(automaticMasks = emptyList(),
                    photoLocal = request.photoLocal.copy(masks = actual.photoLocal.masks, repairs = emptyList()),
                    meta = request.meta.copy(fingerprint = ""))
        } catch (_: Exception) {
            false // Unreadable or conflicting evidence must not consume the user's edit.
        }
    }

    // AutoMaskResolver keeps non-brush geometry, then appends successful
    // semantic selections in command order. Empty detections may be skipped.
    internal fun retainedMasks173(request: FinishRecipe, actual: FinishRecipe): Boolean {
        val base = request.photoLocal.masks.filterNot { it.kind.requiresRaster || it.kind == LocalMaskKind.BRUSH }
        val masks = actual.photoLocal.masks
        if (masks.take(base.size) != base) return false
        val commands = request.automaticMasks.map { it.parameters }.filter { it.affectsPixels }
        var next = 0
        for (mask in masks.drop(base.size)) {
            if (mask.raster == null) return false
            while (next < commands.size && commands[next].kind != mask.kind) next++
            val command = commands.getOrNull(next++) ?: return false
            if (command.modelTag != null && command.modelTag != mask.modelTag) return false
            if (mask.copy(raster = null, modelTag = command.modelTag) != command) return false
        }
        return true
    }

    // A rating creates a revision-zero placeholder. It must not suppress the
    // first capture recipe, nor should redelivery overwrite a real user edit.
    // An automatic receipt owns only the initial edit it just created. A matching
    // recipe alone is not permission to mark an existing manual revision exported.
    private fun captureEdit56(source: String, recipe: FinishRecipe): PhotoEdit? {
        val prior = get(source)
        if (prior != null && (prior.revision != 0L || prior.exported != 0L)) return null
        return save(source, recipe)
    }

    @Transaction
    open fun enqueueCaptureVersions(source:String,name:String,receipt:String,frozenJson:String,
        recipe:FinishRecipe,strategy:String,sharedPair:Boolean=false,fallback11:Boolean=false):List<StudioJob> {
        val order=CaptureVersions11.versions(AutoDelivery11.load(strategy))
        require(order.isNotEmpty())
        val digest=CaptureVersions11.hash(frozenJson)
        fun forRole(quick:Boolean)=recipe.copy(export=recipe.export.copy(
            sizeMode=if(quick)SizeMode.SOCIAL else SizeMode.SOURCE,
            format=if(quick) StillFormat129.JPEG else recipe.export.format,
            ultraHdr=recipe.export.ultraHdr&&!quick))
        // A paired camera JPEG is a different editable source from its NEF.
        // Keep the common frozen digest, but never seed a PNG-only edit on a JPEG.
        val quickJpeg=recipe.export.format==StillFormat129.PNG && order.singleOrNull()==true &&
            (name.endsWith(".jpg",true)||name.endsWith(".jpeg",true))
        val waiting=OutputHold154.pending(recipe)
        val seedOnly = !waiting && !sharedPair && !fallback11 && order.singleOrNull()==true &&
            recipe.export.format==StillFormat129.PNG && name.endsWith(".nef",true)
        val edit=if(waiting)null else captureEdit56(source,if(quickJpeg)forRole(true) else recipe)
        if (seedOnly && edit != null && edit.revision == 1L && edit.exported == 0L)
            put(Quick169.attach(edit, CaptureVersions11.id(receipt, digest, true)))
        val now=System.currentTimeMillis()
        return order.map { quick->
            val id=CaptureVersions11.id(receipt,digest,quick,awaitPairedQuick=sharedPair&&!quick)
            val snapshot=forRole(quick)
            val revision=if (edit != null && edit.value() == snapshot) edit.revision else -1L
            val existing=job(id)
            if(existing!=null&&sharedPair&&!fallback11&&existing.source!=source){
                val preferred=if(quick) !name.endsWith(".nef",true) else name.endsWith(".nef",true)
                val oldPreferred=if(quick) !existing.name.endsWith(".nef",true) else existing.name.endsWith(".nef",true)
                val adopted=if(snapshot.peopleRevision282!=null && !waiting)
                    PeopleEdit282.derived(id,source,snapshot,edit,revision) else existing.recipe
                if(preferred&&!oldPreferred&&adoptPendingSource11(id,source,name,revision,adopted)==1) {
                    return@map checkNotNull(job(id)).also { RawMask180.seed(this, it, edit) }
                }
            }
            existing?:run {
                val record=if(waiting) OutputHold154.park(id,source,name,recipe,now)
                    else StudioJob(id,source,name,revision,
                    PeopleEdit282.derived(id,source,snapshot,edit,revision),true,now)
                check(insert(record)!=-1L)
                RawMask180.seed(this, record, edit)
                record
            }
        }
    }

    @Transaction
    open fun enqueue(source: String, name: String, recipe: FinishRecipe, automatic: Boolean): StudioJob =
        enqueueReceipt(source, name, recipe, automatic, null)

    @Transaction
    open fun enqueueReceipt(source: String, name: String, recipe: FinishRecipe, automatic: Boolean,
        receipt: String?): StudioJob {
        if (!automatic) EditorBatch154.requireCurrent(get(source), null)
        return enqueueImpl150(source, name, recipe, automatic, receipt, null)
    }

    @Transaction
    open fun enqueueEditor150(source: String, name: String, recipe: FinishRecipe, sha: String?): StudioJob {
        EditorBatch154.requireCurrent(get(source), sha)
        return enqueueImpl150(source, name, recipe, false, null, EditorOrigin150.select(source, recipe.export.ultraHdr, sha))
    }

    private fun enqueueImpl150(source: String, name: String, recipe: FinishRecipe, automatic: Boolean,
        receipt: String?, editorSha: String?): StudioJob {
        if(OutputHold154.pending(recipe)){
            require(automatic)
            val key="auto:held154:"+(if(receipt==null) source else "bytes:"+receipt)
            return job(key) ?: OutputHold154.park(key,source,name,recipe,System.currentTimeMillis()).also{
                check(insert(it)!=-1L)
            }
        }
        // Redelivery of one camera arrival must never reset edits or create another output.
        // Preserve historical JPEG keys verbatim. A distinct explicit PNG request must
        // not adopt a JPEG destination. Redelivery uses the journal's original snapshot.
        val prefix = if (automatic && recipe.export.format == StillFormat129.PNG) "auto:png129:" else "auto:"
        val stable = if (receipt == null) prefix + source else prefix + "bytes:" + receipt
        if (automatic) job(stable)?.let { return it }
        val edit = if (automatic) captureEdit56(source, recipe) else save(source, recipe)
        val revision = if (edit != null && edit.value() == recipe) edit.revision else -1L
        val originalId = if (automatic) stable else "manual:${recipe.manualEpoch48()}:$source:$revision"
        // A v1 manual JPEG can refer to a published strip-local rendition.
        // Keep its history intact. Only a new explicit export may create the
        // new rendition. Never replay a camera receipt or duplicate an in-flight job.
        val old = job(originalId)
        if (!automatic && recipe.export.ultraHdr && editorSha != null) {
            if (old != null && old.state != "done") return EditorOrigin150.existing(old, editorSha)
            val (ticket, json) = EditorOrigin150.hdr155(originalId, source, revision,
                FinishJson.toJson(recipe).toString(), editorSha)
            job(ticket)?.let { return EditorOrigin150.existing(it, editorSha) }
            return StudioJob(ticket, source, name, revision, json, false, System.currentTimeMillis())
                .also { check(insert(it) != -1L) }
        }
        val replaceV1 = old != null && !automatic && old.state == "done" &&
            recipe.changesJpegGuide83(name) &&
            JSONObject(old.recipe).optInt("version", 1) == 1
        val id = if (replaceV1) "manual:jpeg-global-v2:$source:$revision" else EditorOrigin150.ticket(originalId, old, editorSha)
        if (id != originalId) job(id)?.let { return EditorOrigin150.existing(it, editorSha) } else if (old != null) return EditorOrigin150.existing(old, editorSha)
        return StudioJob(id, source, name, revision, EditorOrigin150.attach(FinishJson.toJson(recipe), editorSha), automatic,
            System.currentTimeMillis()).also {
                if (insert(it) != -1L && automatic) RawMask180.seed(this, it, edit)
            }
    }
}
