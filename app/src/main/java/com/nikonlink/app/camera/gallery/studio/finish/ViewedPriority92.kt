package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.QueueRow47
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import java.util.concurrent.atomic.AtomicReference

/**
 * A tap is a transient scheduling preference, never a new job or a new edit.
 * Replace it synchronously before URI alias verification leaves the main thread.
 * A delayed result for A cannot overtake the sequence A -> B -> A.
 */
internal class ViewedPriority92 {
    internal class Turn(val source:String="", val ticket:String="")
    private val current=AtomicReference(Turn())

    fun start()=Turn().also { current.set(it) }
    fun current(turn:Turn)=current.get()===turn
    fun pin(turn:Turn,head:QueueRow47?,expected:String?):Boolean {
        if(head==null || head.state !in openStates || head.ticket.isBlank() || head.source.isBlank())return false
        if(expected!=null && head.ticket!=expected &&
            (!head.automatic || prerequisite(head.ticket)!=expected))return false
        return current.compareAndSet(turn,Turn(head.source,head.ticket))
    }

    fun peek()=current.get().takeIf { it.ticket.isNotEmpty() }
    fun consumed(job:StudioJob) {
        val picked=peek() ?: return
        if(job.ticket==picked.ticket && job.source==picked.source)current.compareAndSet(picked,Turn())
    }

    /** Called by the single drain on editDispatcher. Re-read the newest row
     * before every pick, including after waiting on the photo render gate. */
    fun next(dao:StudioDao,skip:List<String>):StudioJob? {
        val pick=peek()
        if(pick!=null) {
            val now=dao.viewHead92(pick.source)
            if(now==null || now.ticket!=pick.ticket || now.state !in openStates || pick.ticket in skip){
                current.compareAndSet(pick,Turn())
            }else{
                val target=dao.readyTicket92(pick.ticket)?.takeIf { it.source==pick.source }
                // A pending full image can only promote its own exact quick
                // prerequisite (paired JPEG/NEF may intentionally differ in source).
                val quick=if(target==null && now.automatic)prerequisite(now.ticket)
                    ?.takeUnless { it in skip }?.let(dao::readyTicket92)?.takeIf { it.automatic }
                    else null
                val chosen=target?:quick
                if(chosen!=null && current(pick))return chosen
            }
        }
        return if(skip.isEmpty())dao.next() else dao.nextExcluding(skip)
    }
    companion object {
        private val openStates=setOf("queued","running")
        private fun prerequisite(ticket:String)=if(CaptureVersions11.full(ticket))
            ticket.replace(":f:",":q:").replace(":p:",":q:") else null
    }
}
