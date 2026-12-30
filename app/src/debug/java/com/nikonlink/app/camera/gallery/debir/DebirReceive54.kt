package com.nikonlink.app.camera.gallery.debir

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import com.nikonlink.app.camera.gallery.debir.DebirWindowInbox98 as Inbox

/** One instance per channel. begin happens at local acceptance, before asynchronous callbacks.
 * The permanent group claim is conservative: even failed attempts cannot be reopened.
 * Give synthetic replays a fresh private test directory, never clear the capture ledger. */
internal class DebirReceive54(private val claims: File, private val memoryLimit: Long = 4L shl 20, private val now: () -> Long = System::nanoTime) {
    class Lease internal constructor(internal val accepted: DebirV1.Accepted, internal val start: Long,
                                     internal val budget: Long) {
        internal var started = false
        internal var elapsed = 0L
    }
    class Input(val batch: DebirV1.Batch, val burst: DebirBurst, val reader: DebirRowReader,
                val window: Inbox.Window, val guard: () -> Unit) {
        fun pack(x: Int, y: Int, w: Int, h: Int): FloatArray {
            guard()
            require(w in 8..4096 && h in 8..4096 && w*h <= 1024*1024)
            val a = FloatArray(w*h*4)
            burst.pack(x,y,w,h,a,reader,guard)
            guard()
            return a
        }
        // Write only into an unpublished reference copy. Position stays in sensor coordinates.
        fun paste(reference: FloatArray, x: Int, y: Int, w: Int, h: Int, result: FloatArray) {
            require(reference.size.toLong() == burst.width.toLong()*burst.height)
            burst.unpack(x,y,w,h,result,guard) { left,top,row ->
                row.copyInto(reference,top*burst.width+left)
            }
            guard()
        }
    }
    private var active: Lease? = null
    @Synchronized fun begin(local: DebirV1.Accepted, budgetNs: Long): Lease {
        require(budgetNs > 0 && local.origin != DebirV1.Origin.UNKNOWN)
        val key = local.binding.groupId.toByteArray().digest54()
        require(claims.isDirectory || claims.mkdirs())
        require(File(claims,key).createNewFile()) { "group already claimed" }
        return Lease(local.copy(events=local.events.toList()),now(),budgetNs).also { active = it }
    }
    @Synchronized fun cancel(lease: Lease) { if (active === lease) active = null }
    @Synchronized private fun checkLive(l: Lease) {
        val elapsed = now()-l.start
        if (active !== l || elapsed < l.elapsed || elapsed >= l.budget) {
            cancel(l)
            throw CancellationException("stale or expired")
        }
        l.elapsed = elapsed
    }
    @Synchronized private fun start(l: Lease) {
        checkLive(l)
        check(!l.started) { "duplicate callback" }
        l.started = true
    }

    /** IO worker only, app-private immutable input. Stage under a fresh private name.
     * The commit callback must do just one local atomic handoff. Never touch the single-shot queue.
     * A null result means retain the ordinary path. */
    fun <T: Any> run(l: Lease, root: File, x: Int, y: Int, order: List<Int>? = null,
                     stage: (Input) -> T, commit: (T) -> Unit, failed: (Exception) -> Unit): T? {
        return try {
            start(l)
            val a = l.accepted
            val batch = DebirV1.match(File(root,"manifest.json").bounded54(262144),
                File(root,"provenance.json").bounded54(262144),a)
            checkLive(l)
            val inbox = Inbox(now)
            val plan = Inbox.Plan(a.binding,batch.mode,Inbox.Purpose.valueOf(a.origin.name),0,x,y,
                256L shl 20,l.budget)
            val token = inbox.begin(plan)
            val output = DebirCache54(claims,memoryLimit).use { cache ->
                val indices = order?.toList() ?: batch.order
                require(indices.sorted() == listOf(0,1,2,3))
                for (i in indices) {
                    checkLive(l)
                    val item = batch.ordered[i]
                    val rec = item.record
                    val state = inbox.offer(token,rec) {
                        val file = File(root,item.file)
                        require(file.canonicalFile.parentFile == root.canonicalFile)
                        cache.open(file,rec) { checkLive(l) }
                    }
                    check(state == Inbox.State.RECEIVING || state == Inbox.State.AWAITING_CONFIRMATION) { state.name }
                }
                check(inbox.state(token) == Inbox.State.AWAITING_CONFIRMATION)
                val group = MessageDigest.getInstance("SHA-256")
                for (i in 0..3) {
                    cache.audit(batch.ordered[i],group) { checkLive(l) }
                }
                require(group.digest().hex54() == batch.groupSha)
                checkLive(l)
                val window = inbox.take(token,Inbox.Confirmation(plan,batch.ordered.map { it.record },
                    a.readyFor(a.binding))) ?: error("no independent restore")
                val input = Input(batch,window.burst,cache,window) {
                    checkLive(l)
                    window.checkActive()
                }
                input.guard()
                stage(input)
            }
            synchronized(this) {
                check(a.readyFor(a.binding))
                checkLive(l)
                active = null
                commit(output)
            }
            output
        } catch (e: Exception) {
            cancel(l)
            failed(e)
            null
        } finally {
            cancel(l)
        }
    }
}
