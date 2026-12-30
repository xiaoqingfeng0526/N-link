package com.nikonlink.app.ui.processing

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.QueueRow47
import com.nikonlink.app.shared.data.StudioDao
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Decide admission once on entry. An export requested by an already open
 * editor must not tear down its own UI, transient sliders or undo history. */
internal data class PhotoEntry92(
    val state:String, val ticket:String?=null, val failure:String?=null
) {
    val ready get()=state=="ready"
    val retryable get()=ticket!=null && (state=="failed" || state=="blocked_base")
    val eligible get()=state=="running" || state=="queued"
}

internal fun watchEntry92(dao:StudioDao, source:String, initialTicket:String?=null):Flow<PhotoEntry92> = flow {
    var watched=initialTicket
    // A quick/full pair can change which ticket holds the frame. Never
    // unlock from a progress counter, row limit, or an unrelated sibling.
    // Room may coalesce retry + completion. In both snapshots the active
    // rows can be empty, yet the watched ticket now has a different result.
    dao.observeViewJobs92(source).first { rows ->
        val first=rows.firstOrNull()
        val retry=first?.takeIf { it.state=="blocked_pair" && CaptureVersions11.full(it.ticket) }?.let { full ->
            val quick=full.ticket.replace(":f:",":q:").replace(":p:",":q:")
            rows.firstOrNull { it.source==source && it.ticket==quick && it.state=="blocked_base" }
        }
        val active=rows.firstOrNull{it.state=="running"} ?: rows.firstOrNull{it.state=="queued"} ?: retry ?: first
        val entry=when {
            active!=null -> {
                watched=active.ticket
                PhotoEntry92(active.state,active.ticket,active.failure)
            }
            watched==null -> PhotoEntry92("ready")
            else -> {
                val last=dao.viewJob92(checkNotNull(watched))
                when {
                    last==null || last.source!=source -> PhotoEntry92("cancelled")
                    last.state=="done" -> PhotoEntry92("ready")
                    else -> PhotoEntry92(last.state,last.ticket,last.failure)
                }
            }
        }
        emit(entry)
        entry.ready || entry.state=="cancelled"
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO).catch { e ->
    if(e is CancellationException) throw e
    emit(PhotoEntry92("failed",failure="暂时无法核对出片状态，请返回图库重试"))
}

@Composable
internal fun PhotoEntryGate92(
    store:FinishStore, photo:StudioPhoto, visible:Boolean, manual:Boolean,
    modifier:Modifier, onBack:()->Unit, editor:@Composable ()->Unit,
) {
    val source=photo.source
    var entry by remember(store,source) { mutableStateOf(PhotoEntry92("loading")) }
    var delayed by remember(store,source) { mutableStateOf(false) }
    LaunchedEffect(store,source,visible) {
        if(!visible)return@LaunchedEffect
        val ticket=FinishProgress47.state.value.forSource47(source)?.ticket
        if (ticket!=null && entry.ready) entry=PhotoEntry92("loading")
        watchEntry92(store.studio,source,ticket ?: entry.ticket).collect { entry=it }
    }
    // Only the foreground, explicitly selected photo can hold a queue preference.
    // A filmstrip prefetch or an automatic "follow latest" never acquires it.
    if (visible && manual && entry.eligible) {
        DisposableEffect(store,source,entry.ticket) {
            store.prioritizeViewed92(source,entry.ticket)
            onDispose { store.clearViewedPriority92() }
        }
    }
    if (entry.ready) {
        editor()
    } else if (visible) {
        if(entry.state=="loading" && !delayed) {
            LaunchedEffect(source) { delay(80); delayed=true }
            Box(modifier)
        } else {
            val batch by FinishProgress47.state.collectAsStateWithLifecycle()
            val item=batch.items.firstOrNull { it.ticket==entry.ticket && it.source==source }
            val key=entry.ticket
            WaitingPhoto92(photo,entry.state,onBack,modifier,item,entry.failure,
                if (key!=null && entry.retryable) ({ store.retryJob(key) }) else null)
        }
    }
}
