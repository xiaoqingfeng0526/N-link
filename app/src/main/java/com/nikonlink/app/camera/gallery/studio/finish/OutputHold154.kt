package com.nikonlink.app.camera.gallery.studio.finish

import androidx.room.RoomDatabase
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import java.util.concurrent.Callable

/** Never resolve the user's choice from a display fallback or a mutable source preset. */
internal object OutputHold154 {
    const val MESSAGE = "自动出片格式无法读取，请重新确认出片设置，再重试此照片。"
    fun pending(recipe:FinishRecipe) = recipe.export.pendingOutput154
    fun guard(recipe:FinishRecipe){
        if(pending(recipe))
            throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,MESSAGE)
    }
    fun park(ticket:String,source:String,name:String,snapshot:FinishRecipe,created:Long):StudioJob {
        require(pending(snapshot))
        return StudioJob(ticket,source,name,-1L,FinishJson.toJson(snapshot).toString(),true,created,
            state="blocked_base",failure=MESSAGE)
    }
    /** Caller is the editor dispatcher. Changing preferences alone never starts publication.
     * The same ticket remains the idempotency key on replay of the immutable camera receipt. */
    fun retry(db:RoomDatabase,dao:StudioDao,id:String,confirmed:ExportLayer?):String? =
        db.runInTransaction(Callable<String?> {
            val old=dao.job(id) ?: return@Callable null
            if(!old.automatic || old.state !in setOf("blocked_base","failed")){
                dao.retry(id)
                return@Callable null
            }
            if(Unreadable200.receipt(id)!=null)return@Callable Unreadable200.MESSAGE
            val frozen=Unreadable200.decode(old.recipe)?:return@Callable Unreadable200.MESSAGE
            if(!pending(frozen)){
                dao.retry(id)
                return@Callable null
            }
            check(old.destination.isEmpty() && old.revision == -1L)
            if(confirmed==null || confirmed.pendingOutput154)
                return@Callable MESSAGE
            val quick=CaptureVersions11.quick(id)
            val paired=if(quick) dao.viewJob92(id.replace(":q:",":p:")) else null
            val full=if(quick) dao.viewJob92(id.replace(":q:",":f:")) else null
            if(quick && confirmed.format==StillFormat129.PNG && paired==null && full==null) {
                val issue="快速副本只支持 JPEG，请确认 JPEG 规格后重试。"
                dao.blockedBase(id,issue)
                return@Callable issue
            }
            val output=when {
                CaptureVersions11.quick(id)->confirmed.copy(format=StillFormat129.JPEG,
                    sizeMode=SizeMode.SOCIAL, ultraHdr=false)
                CaptureVersions11.full(id)->confirmed.copy(sizeMode=SizeMode.SOURCE)
                id.startsWith("auto:held154:")->confirmed
                else->return@Callable MESSAGE
            }
            val resolved=frozen.copy(export=output)
            if(output.format==StillFormat129.PNG){
                val problem=resolved.stillProblem129(old.name.endsWith(".nef",true),false,true)
                if(problem!=null){
                    dao.blockedBase(id,problem)
                    return@Callable problem
                }
            }
            // The quick JPEG of the same NEF must not seed an editable JPEG, unlock batch
            // export or mark a matching manual edit as exported. FULL owns that revision.
            val sameRaw=quick && old.name.endsWith(".nef",true) &&
                (paired?.source==old.source || full?.source==old.source)
            val revision=if(sameRaw) -1L else {
                val prior=dao.get(old.source)
                val edit=if(prior==null || (prior.revision==0L && prior.exported==0L))
                    dao.save(old.source,resolved) else null
                if(edit!=null && edit.value()==resolved) edit.revision else -1L
            }
            // Room routes invalidation for this table through the enclosing transaction.
            db.compileStatement("""UPDATE studio_jobs SET recipe=?, revision=?, state='queued', failure=''
                   WHERE ticket=? AND automatic=1 AND state IN ('blocked_base','failed')
                   AND revision=-1 AND destination=''""").use { stmt ->
                stmt.bindString(1,FinishJson.toJson(resolved).toString())
                stmt.bindLong(2,revision)
                stmt.bindString(3,id)
                check(stmt.executeUpdateDelete()==1)
            }
            if (revision == 1L && resolved.automaticMasks.isNotEmpty()) {
                RawMask180.seed(dao, checkNotNull(dao.job(id)), dao.get(old.source))
            }
            null
        })
}
