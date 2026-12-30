package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One owner per visible local album. Entry checks cannot block a current
 * transfer handoff or run once for every unrelated ticket's progress. */
internal class GalleryAliases235(private val owner:CoroutineScope) {
    private data class Slot(val tickets:List<String>, val alias:Deferred<String?>)
    private val pending=mutableMapOf<String,Slot>()
    private val serial=Semaphore(1)
    private val disputed=hashSetOf<String>()
    private var first=true
    private val seen=linkedSetOf<String>()

    suspend fun project(store:FinishStore,tickets:Map<String,List<String>>,show:(Map<String,String>)->Unit) {
        val direct=tickets.keys.associateBy(::sourceUri)
        val lookup=direct.toMutableMap()
        val iterator=pending.iterator()
        while(iterator.hasNext()) {
            val (source,slot)=iterator.next()
            if(slot.tickets!=tickets[source] || slot.alias.isCancelled) {
                slot.alias.cancel()
                iterator.remove()
            }
        }
        for((source,ids) in tickets) {
            if(!source.startsWith("file:") || source in pending)continue
            val known=store.captureAlias214(source)
            // Only a live arrival with a newly committed journal may use its immediate
            // hint. An existing ticket on returning to the album must re-establish it.
            val fresh=seen.add(source) && !first && known!=null
            if(seen.size>2048)seen.remove(seen.first())
            val alias=owner.async(start=if(fresh)CoroutineStart.UNDISPATCHED else CoroutineStart.LAZY) {
                if(fresh)known
                else serial.withPermit {
                    try {
                        val original=store.captureJpeg47(Uri.parse(source)) ?: return@withPermit null
                        if(original.scheme!="content")return@withPermit null
                        val key=sourceUri(original.toString())
                        val selected=StudioPhoto(Uri.parse(key))
                        key.takeIf { store.originalFor(selected).source==source }
                    } catch(c:CancellationException){throw c}
                    catch(_:Exception){null}
                }
            }
            pending[source]=Slot(ids,alias)
        }
        first=false
        // Always keep the private tile reachable, including while checking a large NEF.
        val snapshot=pending.toList()
        fun put(key:String?,source:String) {
            if(key==null || key in direct || key in disputed)return
            val prior=lookup[key]
            if(prior==null || prior==source)lookup[key]=source
            else {
                disputed.add(key)
                lookup.remove(key)
            }
        }
        for((source,slot) in snapshot)if(slot.alias.isCompleted)put(slot.alias.await(),source)
        currentCoroutineContext().ensureActive()
        show(lookup.toMap())
        for((source,slot) in snapshot){
            val key=slot.alias.await()
            currentCoroutineContext().ensureActive()
            if(key!=null && key !in direct && key !in disputed && lookup[key]!=source) {
                put(key,source)
                show(lookup.toMap())
            }
        }
    }
}
