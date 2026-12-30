package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import androidx.room.RoomDatabase
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import java.util.concurrent.Callable
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** A non-renderable pointer to the signed intake, never a substitute output recipe.
 * Acknowledgement belongs to the real ticket(s), not to this pointer. */
internal object Unreadable200 {
    const val MESSAGE="原件已保留，拍摄时的配方暂时无法读取。请更新兼容版本后重试。"
    private const val PREFIX="auto:unreadable200:"
    private val hex=Regex("[a-f0-9]{64}")
    fun key(e:CaptureSourceJournal11.Entry)=PREFIX+e.receipt
    fun receipt(id:String)=id.removePrefix(PREFIX).takeIf { id.startsWith(PREFIX) && hex.matches(it) }

    fun decode(text:String):FinishRecipe? = try { FinishJson.fromJson(JSONObject(text)) }
        catch(c:CancellationException){ throw c }
        catch(_:Exception){ null }

    private fun source(e:CaptureSourceJournal11.Entry)=sourceUri(Uri.fromFile(e.source).toString())
    private fun binding(e:CaptureSourceJournal11.Entry)=CaptureVersions11.hash(listOf(e.receipt,e.sha,
        e.bytes,e.delivery.name,e.pairedGroup,e.publicOriginal,e.destination.orEmpty(),e.receivedNs,e.name,
        CaptureVersions11.hash(e.recipe)).joinToString("\u0000"))
    private fun real(e:CaptureSourceJournal11.Entry):List<String> {
        if(e.delivery==AutoDelivery11.LEGACY)
            return listOf("auto:","auto:png129:","auto:held154:").map{it+"bytes:"+e.receipt}
        val hash=CaptureVersions11.hash(e.recipe)
        return CaptureVersions11.versions(e.delivery).map { quick ->
            CaptureVersions11.id(e.pairedGroup?:e.receipt,hash,quick,e.pairedGroup!=null && !quick)
        }
    }
    // Keep the original frozen bytes only in the journal. Copying and re-escaping
    // a large mask recipe into Room can exceed the Android cursor window.
    private fun envelope(e:CaptureSourceJournal11.Entry)=JSONObject().put("version",-200)
        .put("receiptBinding",binding(e)).toString()

    fun checkRow(dao:StudioDao,e:CaptureSourceJournal11.Entry):StudioJob {
        val row=checkNotNull(dao.job(key(e))){"收片记录已处理或不存在"}
        check(row.automatic && row.source==source(e) && row.name==e.name && row.state=="blocked_base" &&
            row.destination.isEmpty() && row.revision==-1L && JSONObject(row.recipe).let {
                it.opt("version")==-200 && it.opt("receiptBinding")==binding(e)
            }){"原件或配方凭据已变化，未恢复。"}
        return row
    }
    fun park(db:RoomDatabase,dao:StudioDao,e:CaptureSourceJournal11.Entry)=db.runInTransaction(Callable {
        if(dao.viewJob92(key(e))!=null) checkRow(dao,e)
        else if(real(e).none { dao.viewJob92(it)!=null }) {
            check(dao.insert(StudioJob(key(e),source(e),e.name,-1L,envelope(e),true,System.currentTimeMillis(),
                state="blocked_base",failure=MESSAGE))!=-1L)
        }
        Unit
    })

    // Room wraps nested enqueueReceipt / enqueueCaptureVersions on the same connection.
    // A role conflict or any failure rolls back both the edit and the removal.
    fun admit(db:RoomDatabase,dao:StudioDao,e:CaptureSourceJournal11.Entry,explicit:Boolean,
        enqueue:()->List<StudioJob>):List<StudioJob> = db.runInTransaction(Callable {
        val marker=if(dao.viewJob92(key(e))==null)null else checkRow(dao,e)
        check(explicit==(marker!=null)){"收片状态已变化，请核对后重试。"}
        val jobs=enqueue()
        if(marker!=null){
            val ids=real(e)
            check(jobs.size==(if(e.delivery==AutoDelivery11.BOTH)2 else 1) &&
                jobs.map{it.ticket}.distinct().size==jobs.size &&
                jobs.all { it.automatic && it.ticket in ids && it.source==marker.source &&
                    dao.viewJob92(it.ticket)?.source==marker.source }){"已有其它来源的版本，保留原件。"}
            db.compileStatement("""DELETE FROM studio_jobs WHERE ticket=? AND automatic=1
                AND source=? AND revision=-1 AND state='blocked_base' AND destination=''""").use {
                it.bindString(1,marker.ticket)
                it.bindString(2,marker.source)
                check(it.executeUpdateDelete()==1)
            }
        }
        jobs
    })
}
