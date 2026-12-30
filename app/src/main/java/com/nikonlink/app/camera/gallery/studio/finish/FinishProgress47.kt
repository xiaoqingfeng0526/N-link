package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Room projection. Never load the recipe / mask blobs to count photos. */
data class FinishPending47(val ticket:String,val source:String,val name:String,val automatic:Boolean,val hold:String="")

internal data class FinishItem47(
    val ticket:String, val source:String, val name:String, val automatic:Boolean,
    val state:String="queued", val label:String="排队中",
    val completed:Int=0, val total:Int=0,
) {
    /** Fraction of submitted image rows in this phase only. Encoding/publication follows separately. */
    val fraction:Float? get()=if(total>0)completed.toFloat()/total else null
    val progressLabel:String get()=if(total<=0)label else "$label "+(completed*100L/total)+"%"
}

internal data class FinishBatch47(val items:List<FinishItem47> = emptyList()) {
    val total=items.size
    val queued=items.count{it.state=="queued"}
    val running=items.count{it.state=="running"}
    val done=items.count{it.state=="done"}
    val failed=items.count{it.state=="failed"}
    val paused=items.count{it.state=="blocked_base"||it.state=="blocked_pair"||it.state=="waiting_pair"}
    val cancelled=items.count{it.state=="cancelled"}
    val active=queued+running>0
    val current=items.firstOrNull{it.state=="running"}?:items.firstOrNull{it.state=="queued"}
    val summary=buildString {
        if(total>0) {
            append("已出片 $done/$total")
            if(running>0)append(" · 处理中 $running")
            if(queued>0)append(" · 排队 $queued")
            if(failed>0)append(" · 失败 $failed")
            if(paused>0)append(" · 暂停 $paused")
            if(cancelled>0)append(" · 已取消 $cancelled")
        }
    }
}

/**
 * Only the active drain and the most recently finished batch are shown. A retry
 * reopens one ticket. A reference to its old execution cannot update a new one.
 * Room owns durability. The observation layer never claims, retries or publishes.
 */
internal class FinishLedger47 {
    private val entries=linkedMapOf<String,FinishItem47>()
    private val active=mutableMapOf<String,Task>()
    private val flow=MutableStateFlow(FinishBatch47())
    val state=flow.asStateFlow()
    private fun emit(){flow.value=FinishBatch47(entries.values.toList())}
    private fun FinishPending47.item()=when(hold){
        "blocked_base"->FinishItem47(ticket,source,name,automatic,hold,"出片暂停，等待资源")
        "blocked_pair"->FinishItem47(ticket,source,name,automatic,hold,"等待快速版恢复")
        "waiting_pair"->FinishItem47(ticket,source,name,automatic,hold,"等待配对照片")
        else->FinishItem47(ticket,source,name,automatic)
    }
    // A Room observation is authoritative only for queued work. Never revive
    // a completed task, drop an in-flight publication or touch a legacy ticket.
    @Synchronized fun reconcile(rows:List<FinishPending47>,resuming:Boolean,complete214:Boolean=false) {
        val byId=rows.associateBy{it.ticket}
        val old=entries.entries.iterator()
        var changed=false
        while(old.hasNext()){
            val (id,item)=old.next()
            if(id.startsWith("legacy:")||id in active)continue
            // Only a full Room snapshot includes every parked ticket. A partial
            // refresh of a waiting FULL must not retire its blocked QUICK.
            if(id !in byId && (item.state in setOf("queued","blocked_pair","waiting_pair") ||
                complete214 && item.state=="blocked_base")){
                old.remove()
                changed=true
            }
        }
        if(resuming&&rows.any{it.hold.isEmpty()}&&
            entries.values.none{it.state=="queued"||it.state=="running"}) {
            entries.clear()
            changed=true
        }
        for(row in rows)if(row.ticket !in active){
            val oldItem=entries[row.ticket]
            // Preserve the more specific failure label of a live task.
            if(row.hold == "blocked_base" && oldItem?.state == "blocked_base") continue
            if(!resuming&&(oldItem==null||oldItem.state in setOf("cancelled","done","failed","blocked_base")))continue
            val fresh=row.item()
            if(entries.put(row.ticket,fresh)!=fresh)changed=true
        }
        if(changed)emit()
    }
    @Synchronized fun enqueue(rows:List<FinishPending47>){
        if(rows.isEmpty())return
        if(!flow.value.active)entries.clear()
        var changed=false
        for(row in rows)if(row.ticket !in active){
            val fresh=row.item()
            if(entries.put(row.ticket,fresh)!=fresh)changed=true
        }
        if(changed)emit()
    }
    @Synchronized fun begin(row:FinishPending47):Task {
        if(!flow.value.active)entries.clear()
        val task=Task(row.ticket)
        active[row.ticket]=task
        entries[row.ticket]=row.item().copy(state="running",label="准备原片")
        emit()
        return task
    }
    @Synchronized private fun update(task:Task,state:String,label:String,completed:Int=0,total:Int=0) {
        val ticket=task.ticket
        if(active[ticket]!==task)return
        val prev=entries[ticket]?:return
        if(state!="running")active.remove(ticket)
        if(label==prev.label&&state==prev.state&&total==prev.total&&
            (total==0||completed*100L/total==prev.completed*100L/total))return
        entries[ticket]=prev.copy(state=state,label=label,completed=completed,total=total)
        emit()
    }
    inner class Task internal constructor(val ticket:String) {
        internal var shot244:ShotProfile244?=null
        internal var proof143:RawProof143?=null
        internal fun begin143()=proof143?:RawProof143().also{proof143=it}
        fun stage(label:String)=update(this,"running",label)
        fun rows(completed:Int,total:Int){
            if(total>0&&completed in 0..total)update(this,"running","渲染图像",completed,total)
        }
        fun saved()=update(this,"done","已保存")
        fun failed(blocked:Boolean=false,label:String="底色待处理")=if(blocked)update(this,"blocked_base",label)
            else update(this,"failed","出片失败")
        fun cancel()=update(this,"cancelled","已取消")
    }
}

internal object FinishProgress47 {
    private val ledger=FinishLedger47()
    val state:StateFlow<FinishBatch47> = ledger.state
    fun enqueue(rows:List<FinishPending47>)=ledger.enqueue(rows)
    // Production caller uses the full pendingProgress47() query on editDispatcher.
    fun reconcile(rows:List<FinishPending47>,resuming:Boolean)=ledger.reconcile(rows,resuming,complete214=true)
    fun begin(row:FinishPending47)=ledger.begin(row)
    // Synchronous render scope only. Parallel publications may use different threads.
    private val local=ThreadLocal<FinishLedger47.Task>()
    fun current():FinishLedger47.Task?=local.get()
    fun <T> rendering(task:FinishLedger47.Task,block:()->T):T {
        val previous=local.get()
        local.set(task)
        var returned=false
        return try { block().also{returned=true} } finally {
            if(previous==null)local.remove() else local.set(previous)
            val proof=task.proof143
            task.proof143=null
            if(com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview" && proof!=null){
                try{android.util.Log.i("NLinkNikonRaw",proof.summary(returned))}
                catch(_:RuntimeException){ /* Logging cannot undo a successful publication. */ }
            }
        }
    }
}
