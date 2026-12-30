package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.device.usb.UsbPtpManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class RawRun47(
    val number:Long=0, val origin:String?=null, val active:Boolean=false,
    val label:String="", val fraction:Float?=null, val next:StudioPhoto?=null,
    val saved:FinishRecipe?=null, val items236:List<RawItem236> = emptyList()
)
internal enum class RawPhase236 { WAITING, CHECKING, READING, VERIFYING, READY, DEFERRED, FAILED, CANCELLED, NOT_STARTED }
internal data class RawItem236(
    val source:String?=null, val card:CameraFile?=null, val visit:ManualEpoch186?=null,
    val jpeg:String?=null, val phase:RawPhase236=RawPhase236.WAITING, val bytes:Long=0, val total:Long=0,
    val issue:String?=null
) {
    val pending get()=when(phase) {
        RawPhase236.WAITING,RawPhase236.CHECKING,RawPhase236.READING,RawPhase236.VERIFYING -> true
        else -> false
    }
    fun progress(p:RawFetchProgress47)=copy(bytes=p.received,total=p.bytes,phase=when {
        p.bytes<=0L -> RawPhase236.CHECKING
        p.received>=p.bytes -> RawPhase236.VERIFYING
        else -> RawPhase236.READING
    })
}

internal data class RawSourceUi47(val jpeg:Uri,val status:RawPairStatus47)

/** One owner across rotations, gallery and editor. No references to the Fragment or an Activity. */
@Singleton
class RawActions47 @Inject constructor(
    private val transfers:TransferManager,private val store:FinishStore,usb:UsbPtpManager
){
    internal val connection=usb.usbState
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val now=MutableStateFlow(RawRun47())
    internal val state=now.asStateFlow()
    private var owner:Job?=null
    private var seq=0L
    private var hint236:RawTile236?=null

    @Synchronized internal fun prefer236(tile:RawTile236):Boolean {
        val run=now.value
        if(!run.active || run.number!=tile.run || owner?.isActive!=true ||
            tile.phase!=RawPhase236.WAITING) return false
        val row=run.items236.singleOrNull { tile.matches(it) }?:return false
        if(row.phase!=RawPhase236.WAITING)return false
        if(row.card!=null && !transfers.rawSlotCurrent236(row.card.storageId,row.visit))return false
        hint236=tile
        return true
    }

    // Paired and direct USB phases remain exclusive and in the same order.
    @Synchronized private fun next236(id:Long,direct:Boolean):RawItem236? {
        val tile=hint236?:return null
        if(tile.run!=id || (tile.source==null)!=direct)return null
        hint236=null
        return now.value.items236.singleOrNull { tile.matches(it) && it.phase==RawPhase236.WAITING }
    }
    internal suspend fun origin(photo:StudioPhoto):RawSourceUi47?=withContext(Dispatchers.IO){
        val jpeg=store.captureJpeg47(photo.uri)?:photo.uri
        val status=transfers.pairedRawStatus47(jpeg)
        if(status.trusted)RawSourceUi47(jpeg,status)else null
    }
    @Synchronized internal fun closeNote(number:Long) {
        if(!now.value.active && now.value.number==number)now.value=RawRun47(number)
    }
    @Synchronized internal fun cancel(){owner?.cancel()}
    @Synchronized internal fun start(photos:List<StudioPhoto>,current:FinishRecipe?=null,
        direct:List<CameraFile> = emptyList(),epoch:Int?=null,
        visit236:ManualEpoch186?=transfers.rawVisit236(),
        paired236:Map<String,CardPair236> = emptyMap()):Boolean{
        if(owner?.isCompleted==false||(photos.isEmpty()&&direct.isEmpty()))return false
        val destination62 = transfers.downloadDestination62()
        val items=photos.toList()
        val selected=paired236.toMap()
        val id=++seq
        hint236=null
        val focus=if(current!=null)items.single().source else null
        val cards=direct.toList()
        val unique=cards.distinctBy{it.handle}
        val initial=RawRun47(id,focus,true,"正在核对 RAW 原片",items236=
            items.distinctBy { it.source }.map {
                val raw=selected[it.source]?.raw
                RawItem236(source=it.source,card=raw,visit=if(raw!=null)visit236 else null)
            } +
                unique.map { RawItem236(card=it,visit=visit236) })
        now.value=initial
        fun update(label:String?=null,fraction:Float?=null,change:(RawItem236)->RawItem236) {
            now.update { run ->
                if(run.number!=id || !run.active)run
                else run.copy(label=label?:run.label,fraction=fraction,items236=run.items236.map(change))
            }
        }
        fun finish(label:String,cancelled:Boolean,next:StudioPhoto?=null,saved:FinishRecipe?=null) {
            now.update { run ->
                if(run.number!=id || !run.active)run
                else run.copy(active=false,label=label,fraction=null,next=next,saved=saved,
                    items236=run.items236.map { row ->
                        if(!row.pending)row else row.copy(phase=when {
                            cancelled -> RawPhase236.CANCELLED
                            row.phase==RawPhase236.WAITING -> RawPhase236.NOT_STARTED
                            else -> RawPhase236.FAILED
                        },issue=label)
                    })
            }
        }
        val job=scope.launch(start=CoroutineStart.LAZY){
            try {
                if(focus!=null && current!=null)store.flushJpeg47(focus,current)
                val origins=linkedMapOf<String,Pair<Uri,String>>()
                val pinned=mutableMapOf<Uri,CardPair236>()
                if(selected.isNotEmpty())check(selected.keys==items.map{it.source}.toSet()) { "选择已变化，请重新选择" }
                for(photo in items){
                    ensureActive()
                    update { if(it.source==photo.source)it.copy(phase=RawPhase236.CHECKING) else it }
                    val jpeg=store.captureJpeg47(photo.uri)?:photo.uri
                    val key=sourceUri(jpeg.toString())
                    selected[photo.source]?.let { target ->
                        check(key !in origins && pinned.put(jpeg,target)==null) { "多份原片指向同一 JPEG，请重新选择" }
                    }
                    origins.putIfAbsent(key,jpeg to photo.source)
                    update { if(it.source==photo.source)it.copy(jpeg=key,phase=RawPhase236.WAITING) else it }
                }
                var next:StudioPhoto?=null
                var note=""
                var skipped=0
                var acquired=0
                val results=if(origins.isEmpty())emptyList() else transfers.fetchPairedRaw47(origins.values.map{it.first},destination62=destination62,onUpdate={ u->
                    val frac=if(u.bytes>0)(u.received.toDouble()/u.bytes).coerceIn(0.0,1.0).toFloat() else null
                    val key=sourceUri(u.jpeg.toString())
                    update("下载 RAW 原片 "+u.index+"/"+(u.total+unique.size),frac) {
                        if(it.jpeg==key)it.progress(u) else it
                    }
                },visit236=visit236,selected236=pinned,prefer236={
                    next236(id,false)?.jpeg?.let { origins[it]?.first }
                },failed236={ jpeg,message ->
                    val key=sourceUri(jpeg.toString())
                    update { if(it.jpeg==key)it.copy(phase=RawPhase236.FAILED,issue=message) else it }
                },onReady={ pair->
                    ensureActive()
                    val key=sourceUri(pair.jpeg.toString())
                    update("正在核对原片和显影参数") {
                        if(it.jpeg==key)it.copy(phase=RawPhase236.VERIFYING) else it
                    }
                    val continuation=store.continueRaw47(pair,preferredSource=focus)
                    val deferred=continuation.status==RawContinuationStatus47.DEFERRED
                    update { if(it.jpeg==key)it.copy(phase=if(deferred)RawPhase236.DEFERRED else RawPhase236.READY,
                        issue=continuation.message.takeIf { deferred }) else it }
                    acquired++
                    if(continuation.status==RawContinuationStatus47.DEFERRED)skipped++
                    note=continuation.message
                    if(focus!=null && continuation.status!=RawContinuationStatus47.DEFERRED)next=continuation.raw
                })
                val errors=results.mapNotNull{it.error}
                val message=if(origins.isEmpty())"" else if(origins.size==1)errors.firstOrNull()?:note.ifBlank{"未找到可用 RAW 原片"}
                    else buildString{
                        append("RAW 已就绪 "+acquired+"/"+origins.size)
                        if(skipped>0)append(" · "+skipped+" 张调整待确认")
                        if(errors.isNotEmpty())append(" · "+errors.first())
                    }
                ensureActive()
                val extra=when{
                    cards.isEmpty()->""
                    epoch==null||transfers.albumUsbGeneration()!=epoch->" · 相机已变化，其余 RAW 请重新选择"
                    else->{
                        var current236:CameraFile?=null
                        val saved=transfers.fetchDirectRaws47(cards,epoch,destination62,visit236,
                            prefer236={next236(id,true)?.card},current236={current236=it},
                            saved236={ file -> update { if(it.source==null && it.card==file)it.copy(phase=RawPhase236.READY) else it } }) { u->
                            val file=checkNotNull(current236)
                            val frac=if(u.bytes>0)(u.received.toDouble()/u.bytes).coerceIn(0.0,1.0).toFloat() else null
                            update("下载 RAW 原片 "+(u.index+origins.size)+"/"+(unique.size+origins.size),frac) {
                                if(it.source==null && it.card==file)it.progress(u) else it
                            }
                        }
                        (if(message.isBlank())"" else " · ")+"已保存 RAW "+saved+"/"+unique.size+
                            (if(saved<unique.size)"，未完成的请重新选择" else "")
                    }
                }
                ensureActive()
                finish(message+extra,false,next,current)
            } catch(c:CancellationException){
                finish("已停止下载，已保存的原片不受影响",true)
                throw c
            } catch(e:Exception){
                finish(e.message?:"无法接续 RAW，请检查 USB 连接后重试",false)
            }
        }
        owner=job
        job.invokeOnCompletion{if(it!=null)finish("已停止下载",true)}
        job.start()
        return true
    }
}
