package com.nikonlink.app.camera.liveview.video

import android.media.MediaCodec
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import java.io.IOException

/** The monitor worker owns the codec and live port. Local replay uses a separate read pump.
 * No implicit Annex B, USB, endpoint or codec fallback. The file lane is never fed to the codec. */
internal object LxReplay {
    fun play(src:Lx65Source,surface:Surface,m:VideoMetrics,closed:()->Boolean,
             bind:(CodecBytePump?)->Unit,report:(VideoFrameStats,String?)->Unit){
        runBound(src, surface, null, m, closed, bind, report)
    }

    /** One independently owned target per generation. Detach the old consumer on retire. */
    class OfflineTarget88(val surface: Surface, private val retire: () -> Unit) : AutoCloseable {
        override fun close() = retire()
    }

    /** Explicit local files only. No USB entry, protocol discovery, automatic mode or software fallback.
     * Run on a worker. The caller owns layout, drops stale consumer callbacks by generation, and
     * supplies a fresh Surface for each declared generation, including equal dimensions. */
    fun playLocalFile88(
        file: java.io.File, plan: LxPlan88, files: LxFile,
        target: (Long, LxMode) -> OfflineTarget88,
        m: VideoMetrics, closed: () -> Boolean, bind: (CodecBytePump?) -> Unit,
        capability: (Long, LxAvailability) -> Unit, event: (String) -> Unit,
        report: (Long, VideoFrameStats, String?) -> Unit
    ) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "离线监看必须在工作线程执行" }
        require(file.isFile && file.length() > 0) { "缺少离线监看文件" }
        MonitorOwnership.one {
            if (closed()) return@one
            plan.preflight { g, mode ->
                val cap = LxHardware.probe(mode)
                capability(g, cap)
                requireHardware(cap)
            }
            val src = Lx65Source(plan.binding, plan.first, ByteInput { file.inputStream() },
                files, event = event)
            runBound(src, null, Offline(plan, target, capability, report), m, closed, bind) { _, _ -> }
        }
    }

    /** NB91 sidecar in an offline, locally bound file only. The caller validates the route first.
     * READY means prepared to wait for an independent IDR, not that a frame has been decoded. */
    fun playLocalOffers91(
        file: java.io.File, offers: LxOffers91, files: LxFile,
        target: (Long, LxMode) -> OfflineTarget88,
        m: VideoMetrics, closed: () -> Boolean, bind: (CodecBytePump?) -> Unit,
        capability: (Long, LxAvailability) -> Unit, event: (String) -> Unit,
        report: (Long, VideoFrameStats, String?) -> Unit
    ) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "离线监看必须在工作线程执行" }
        require(file.isFile && file.length() > 0)
        MonitorOwnership.one {
            if (closed()) return@one
            offers.claim()
            val plan = offers.plan
            val src = Lx65Source(plan.binding, plan.first, ByteInput { file.inputStream() },
                files, event = event)
            val route = Offline(plan, target, capability, report, offers)
            runBound(src, null, route, m, closed, bind) { _, _ -> }
        }
    }

    /** OFFER-first local replay. No source is opened and no pump is started before the
     * generation is prepared and its READY accepted by the offline peer. */
    fun playLocalFenced93(
        gate: LxGate93, files: LxFile, target: (Long, LxMode) -> OfflineTarget88,
        m: VideoMetrics, closed: () -> Boolean, bind: (CodecBytePump?) -> Unit,
        capability: (Long, LxAvailability) -> Unit, event: (String) -> Unit,
        report: (Long, VideoFrameStats, String?) -> Unit
    ) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "离线监看必须在工作线程执行" }
        val initial = ShootingVideoInput.route.value
        if (closed()) return
        check(initial.source == null) { "已有监看来源，请先退出监看" }
        fun stopped() = closed() || ShootingVideoInput.route.value !== initial
        MonitorOwnership.one {
            if (stopped()) return@one
            gate.claim()
            try {
                val src = Lx65Source(gate.binding, gate.mode, ByteInput {
                    if (stopped()) throw LocalStop()
                    gate.openFile()
                },
                    files, event = event)
                runBound(src, null, Offline(null, target, capability, report, gate = gate),
                    m, ::stopped, bind) { _, _ -> }
            } catch (e: Exception) {
                if (!stopped()) try { gate.declinePending() } catch (other: Exception) {
                    if (e !== other) e.addSuppressed(other)
                }
                throw e
            }
        }
    }

    private class Offline(
        val plan: LxPlan88?,
        val acquire: (Long, LxMode) -> OfflineTarget88,
        val capability: (Long, LxAvailability) -> Unit,
        val report: (Long, VideoFrameStats, String?) -> Unit,
        val offers: LxOffers91? = null,
        val gate: LxGate93? = null
    )

    private class LocalStop : Exception()

    private fun requireHardware(cap: LxAvailability) {
        if (cap.decoders.isEmpty() || cap.reason != null)
            throw IOException((cap.reason ?: "无可用 AVC 硬解") + "，可选档位 " + cap.lower)
    }

    private fun runBound(
        src: Lx65Source, fixed: Surface?, offline: Offline?, m: VideoMetrics,
        closed: () -> Boolean, bind: (CodecBytePump?) -> Unit,
        report: (VideoFrameStats, String?) -> Unit
    ) {
        // Local identity distinguishes rebinds even when the camera repeats all three wire IDs.
        val bindingId = LxGenerationMeter.nextBinding()
        m.lxGeneration = null
        var activeMeter: LxGenerationMeter? = null
        fun startGeneration(g: Long, mode: LxMode) {
            val next = LxGenerationMeter(src.binding, g, bindingId, mode, src.live != null)
            activeMeter = next
            m.lxGeneration = next
        }
        val plan = offline?.plan
        val cursor = plan?.cursor()
        val gate = offline?.gate
        val live = src.live
        require(live == null || offline == null)
        val seen = if (offline == null) null else java.util.IdentityHashMap<Surface, Boolean>()
        var target: OfflineTarget88? = null
        var cap = LxHardware.probe(src.mode)
        if (offline == null) {
            src.report(cap)
            if (cap.decoders.isEmpty()) throw IOException(cap.reason + "，可选档位 " + cap.lower)
        }
        var reportForGeneration = report
        var capabilityForGeneration = src.report
        fun checkStop() {
            if ((offline != null || live != null) && closed()) throw LocalStop()
            if (live != null) check(live.valid) { "监看会话已结束" }
        }
        var decoder: Decoder? = null
        var current = cap
        var ip: LxIp? = null
        var lastSeq = 0L
        fun reset() {
            val old = decoder
            decoder = null
            current = cap
            old?.close()
        }
        fun retire() {
            val last = target
            target = null
            ip = null
            try { reset() } finally { last?.close() }
        }
        fun drainReady() {
            try { decoder?.drain() } catch (e: MediaCodec.CodecException) {
                src.event("drain-reset " + e.diagnosticInfo)
                m.errors.incrementAndGet()
                checkNotNull(ip).lostReference()
                reset()
                capabilityForGeneration(current.copy(reason = e.diagnosticInfo))
            }
        }
        fun submit(au: LxPacket, pts: Long): Boolean {
            if (closed()) return false
            checkStop()
            try {
                if (decoder?.needsRestart == true) {
                    if (!au.key) return false
                    reset()
                    capabilityForGeneration(current)
                    src.event("restart-at-idr pts=$pts")
                }
                val notify = capabilityForGeneration
                val meter = checkNotNull(activeMeter)
                val d = decoder ?: Decoder(src, cap, checkNotNull(fixed ?: target?.surface),
                    m, meter, { closed() || (live != null && (!live.valid || live.generation != meter.generation)) },
                    reportForGeneration) { current = it; notify(it) }.also { decoder = it }
                return d.submit(au, pts)
            } catch (e: MediaCodec.CodecException) {
                src.event("decoder-reset " + e.diagnosticInfo)
                m.errors.incrementAndGet()
                reset()
                capabilityForGeneration(current.copy(reason = e.diagnosticInfo))
                return false
            }
        }
        val files = if (offline == null && live == null) src.files else LxFile { pos, data, offset, count ->
            checkStop()
            src.files.consume(pos, data, offset, count)
        }
        lateinit var wire: Lx65Wire
        var liveGeneration = 0L
        var start = LongArray(0)
        fun counters() = longArrayOf(checkNotNull(live).bytesReceived, wire.completed,
            wire.truncatedAus, m.offered.get(), m.decoded.get(), m.rendered.get())
        fun finishGeneration() {
            val done = activeMeter?.finish() ?: return
            activeMeter = null
            src.event(done.event())
            if (liveGeneration == 0L) return
            val end = counters()
            val delta = end.indices.map { end[it] - start[it] }
            src.event("usb g=$liveGeneration bytes=${delta[0]} au=${delta[1]} truncated=${delta[2]}"+
                " queued=${delta[3]} decoded=${delta[4]} rendered=${delta[5]}")
            liveGeneration = 0L
        }
        wire = Lx65Wire(src.binding, plan?.maxAu ?: src.mode.maxAu, files, object : LxSink {
            override fun reset(generation: Long) {
                if (gate != null) {
                    prepare(generation)
                    checkStop()
                    gate.ready(closed)
                    checkStop()
                    return
                }
                val offers = offline?.offers
                if (offers == null) { prepare(generation); return }
                // Offline feed may already hold a block. Neither lane consumes the new record
                // until the matching sideband transaction finishes successfully.
                offers.begin(generation)
                try {
                    prepare(generation)
                    checkStop()
                    offers.ready()
                } catch (e: Exception) {
                    if (!closed()) try { offers.declinePending() } catch (other: Exception) {
                        if (other !== e) e.addSuppressed(other)
                    }
                    throw e
                }
            }
            private fun prepare(generation: Long) {
                // Includes generation changes first encountered on the file lane. Never reset fileOffset.
                try { retire() } finally { finishGeneration() }
                offline?.offers?.verifyBoundary()
                lastSeq = 0L
                if (offline != null) {
                    // Invalidate even if an unbound generation follows the previous one.
                    capabilityForGeneration = {}
                    checkStop()
                    val mode = gate?.verifyBoundary(generation) ?: checkNotNull(cursor).advance(generation)
                    startGeneration(generation, mode)
                    cap = LxHardware.probe(mode)
                    current = cap
                    // Each Decoder gets a callback closed over this reset parameter. No mutable
                    // generation number is ever read by a deferred UI/capacity callback.
                    capabilityForGeneration = { c -> offline.capability(generation, c) }
                    reportForGeneration = { f, e -> offline.report(generation, f, e) }
                    capabilityForGeneration(current)
                    requireHardware(current)
                    checkStop()
                    target = offline.acquire(generation, mode)
                    val surface = checkNotNull(target).surface
                    require(surface.isValid && checkNotNull(seen).put(surface, true) == null) {
                        "监看输出不可用或复用了上一代 Surface"
                    }
                    if (gate != null || offline.offers != null) {
                        // No LX65 data is required to verify a real input slot. Keep that slot
                        // on this exact codec for the first IDR (or EOS on an empty segment).
                        val notify = capabilityForGeneration
                        val d = Decoder(src, cap, surface, m, checkNotNull(activeMeter), closed, reportForGeneration) {
                            current = it
                            notify(it)
                        }
                        decoder = d
                        val end = SystemClock.elapsedRealtime() + 1000L
                        d.reserveFirst({ gate?.remaining() ?: (end - SystemClock.elapsedRealtime()) }, ::checkStop)
                    }
                } else if (live != null) {
                    checkStop()
                    check(live.generation == generation)
                    startGeneration(generation, cap.mode)
                    liveGeneration = generation
                    start = counters()
                    val surface = checkNotNull(fixed)
                    check(surface.isValid)
                    requireHardware(cap)
                    fun active() = !closed() && live.valid && live.generation == generation
                    capabilityForGeneration = { if (active()) src.report(it) }
                    reportForGeneration = { stats, error -> if (active()) report(stats, error) }
                    val notify = capabilityForGeneration
                    val d = Decoder(src, cap, surface, m, checkNotNull(activeMeter), { !active() }, reportForGeneration) {
                        current = it
                        notify(it)
                    }
                    decoder = d
                    d.reserveFirst(live::remaining, ::checkStop)
                    check(active() && surface.isValid)
                } else {
                    startGeneration(generation, cap.mode)
                    src.report(current)
                }
                src.event("generation=" + generation)
                ip = LxIp(cap.mode, {}, { g, s, why ->
                    m.rejected.incrementAndGet()
                    src.event("drop g=$g seq=$s reason=$why")
                }, ::submit).also { it.reset(generation) }
            }
            override fun checkAuSize(size: Int) {
                checkStop()
                require(size <= cap.mode.maxAu) { "AU 超出本代约定容量" }
            }
            override fun begin(seq: Long, rawPts: Long) {
                if (lastSeq > 0L && seq > lastSeq + 1) m.missing.addAndGet(seq - lastSeq - 1)
                lastSeq = seq
                checkNotNull(ip).begin(seq, rawPts)
            }
            override fun packet(au: LxPacket) {
                require(au.length <= cap.mode.maxAu) { "AU 超出本代约定容量" }
                // Include an intact AU even if IP validation, slot capacity or the codec then rejects it.
                checkNotNull(activeMeter).complete(au)
                checkNotNull(ip).packet(au)
                // A single pump read can contain the tail AU and the next generation.
                // Release already-available output before the parser advances. Never wait for stale frames.
                drainReady()
            }
        }, live?.recordBytes ?: 4096)
        var charged = 0L
        fun accountTruncation() {
            m.rejected.addAndGet(wire.truncatedAus - charged)
            charged = wire.truncatedAus
        }
        var activeReader: CodecBytePump? = null
        fun releaseReader() {
            val reader = activeReader ?: return
            activeReader = null
            try { reader.close() } finally { bind(null) }
        }
        try {
            if (live != null) {
                var accounted = 0L
                fun accountLive() {
                    m.bytes.addAndGet(live.bytesReceived - accounted)
                    accounted = live.bytesReceived
                    accountTruncation()
                }
                try {
                    live.receive(wire, { g -> checkNotNull(activeMeter).acknowledged(g) }) {
                        checkStop()
                        accountLive()
                        drainReady()
                    }
                } finally {
                    accountLive()
                    src.event("USB complete="+wire.completed+" partial="+wire.truncatedAus+
                        " videoBlocks="+wire.videoRecords+" fileBlocks="+wire.fileRecords+
                        " fileBytes="+wire.fileOffset)
                }
                return
            }
            segments@ while (true) {
                if (gate != null) {
                    checkStop()
                    try { wire.prepareOffered93(gate.generation) } finally { accountTruncation() }
                    checkStop()
                }
                val reader = CodecBytePump(checkNotNull(src.input)::open)
                activeReader = reader
                bind(reader)
                while (!closed()) {
                    drainReady()
                    m.phase = "source-wait"
                    if (reader.pull(4) { b, n ->
                            m.bytes.addAndGet(n.toLong())
                            wire.feed(b, 0, n)
                        } == CodecBytePump.Pull.END) {
                        if (closed()) break
                        if (gate != null) {
                            releaseReader()
                            checkStop()
                            val bound = capabilityForGeneration
                            capabilityForGeneration = {}
                            if (gate.advance()) continue@segments
                            capabilityForGeneration = bound
                        }
                        wire.end()
                        cursor?.end()
                        decoder?.finish()
                        accountTruncation()
                        src.event("complete="+wire.completed+" partial="+wire.truncatedAus+
                            " videoBlocks="+wire.videoRecords+" fileBlocks="+wire.fileRecords+
                            " fileBytes="+wire.fileOffset)
                        break
                    }
                }
                break
            }
        } catch (_: LocalStop) {
            // A cancelled local replay cannot publish more records from a coalesced pump slot.
        }catch(e:Exception){
            if(!closed())capabilityForGeneration(current.copy(reason=e.message?:e.javaClass.simpleName))
            throw e
        }finally{
            try { releaseReader() } finally {
                try { retire() } finally { finishGeneration() }
            }
        }
    }

    private class Decoder(
        val src:Lx65Source,val cap:LxAvailability,surface:Surface,
        val m:VideoMetrics,val meter:LxGenerationMeter,val closed:()->Boolean,val report:(VideoFrameStats,String?)->Unit, val capacity:(LxAvailability)->Unit
    ):AutoCloseable{
        private val d=LxHardware.open(cap,surface)
        private val info=MediaCodec.BufferInfo()
        private var outputKnown=false
        private var first=-1L
        private var origin=0L
        private var smallest=Int.MAX_VALUE
        private var updated=0L
        private val frames=LxFrameWindow62(m,meter,closed)
        val needsRestart get()=frames.needsRestart
        init {
            try{
                m.hardware=true;m.backend=d.canonicalName;m.output="AVC IP · Surface"
                d.setOnFrameRenderedListener({codec,pts,_->
                    if(codec !== d)return@setOnFrameRenderedListener
                    frames.rendered(pts)
                },Handler(Looper.getMainLooper()))
                meter.opened()
            }catch(e:Exception){runCatching{d.release()};throw e}
        }
        private val firstSlot = LxFirstSlot()
        fun reserveFirst(remaining: () -> Long, checkStop: () -> Unit) {
            firstSlot.reserve(cap.mode.maxAu, remaining, checkStop, d::dequeueInputBuffer) { index ->
                val buffer = checkNotNull(d.getInputBuffer(index))
                buffer.clear()
                smallest = buffer.remaining()
                meter.slot(smallest)
                val observed = cap.observed(smallest)
                capacity(observed)
                if (observed.reason != null) throw IOException(observed.reason + " " + smallest)
                smallest
            }
        }
        fun drain(waitUs:Long=0L):Boolean{
            var timeout=waitUs
            while(!closed()) {
                val slot=d.dequeueOutputBuffer(info,timeout)
                timeout=0
                when(slot) {
                    MediaCodec.INFO_TRY_AGAIN_LATER->return false
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED->{
                        LxHardware.verifyOutput(cap.mode,d.outputFormat)
                        outputKnown=true
                        src.event("format="+d.outputFormat)
                    }
                    else->if(slot>=0) {
                        val picture=info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0
                        if(picture) {
                            if(!outputKnown){LxHardware.verifyOutput(cap.mode,d.getOutputFormat(slot));outputKnown=true}
                            meter.decoded()
                            m.decoded.incrementAndGet()
                        }
                        val pts=info.presentationTimeUs
                        val render=picture && frames.release(pts)
                        d.releaseOutputBuffer(slot,render)
                        if(picture && !render)src.event("skip-output pts=$pts")
                        if((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return true
                    }
                }
            }
            return false
        }
        fun submit(au:LxPacket,pts:Long):Boolean{
            // Replay is paced. USB is driven only by arrivals and never sleeps on stream PTS.
            if(src.live==null){
                if(first<0){first=pts;origin=System.nanoTime()}
                val target=origin+(pts-first)*1000
                while(!closed()){
                    val left=target-System.nanoTime()
                    if(left<=0)break
                    drain((left/1000).coerceIn(1,4000))
                }
            }
            if(closed())return false
            drain()
            // drain() may have detected an inconsistency during pacing.
            if(needsRestart)return false
            if(frames.full){
                frames.discardPending()
                src.event("pending-limit pts=$pts")
                return false
            }
            m.phase="codec-input"
            val slot=firstSlot.takeOr { d.dequeueInputBuffer(0) }
            if(slot<0){
                // LxIp now waits for a fresh IDR. Do not replay queued previews from
                // the broken chain. Already released pictures can still report back.
                frames.discardPending()
                return false
            }
            val b=checkNotNull(d.getInputBuffer(slot))
            b.clear()
            if(b.remaining()<smallest) {
                smallest=b.remaining()
                meter.slot(smallest)
                val observed=cap.observed(smallest)
                capacity(observed)
                if(observed.reason!=null)throw IOException(observed.reason+" "+smallest+" < "+cap.mode.maxAu)
            }
            b.put(au.data,0,au.length)
            val now=System.nanoTime()
            d.queueInputBuffer(slot,0,au.length,pts,if(au.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            meter.queued(au)
            frames.queued(pts,now)
            m.offered.incrementAndGet()
            src.event("queued g="+au.generation+" seq="+au.seq+" pts="+pts+" n="+au.length)
            if(now-updated>=300_000_000L){updated=now;report(m.read(),null)}
            return true
        }
        fun finish(){
            val deadline=SystemClock.elapsedRealtime()+1200L
            var queued=false
            var eos=false
            while(!closed() && SystemClock.elapsedRealtime()<deadline){
                if(!queued){
                    val slot=firstSlot.takeOr { d.dequeueInputBuffer(1000) }
                    if(slot>=0){d.queueInputBuffer(slot,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM);queued=true}
                }
                if(drain(4000)){eos=true;break}
            }
            if(!closed() && !eos)throw IOException("AVC EOS timeout")
            while(!closed() && SystemClock.elapsedRealtime()<deadline && frames.awaitingFeedback())Thread.sleep(2)
        }
        override fun close(){
            frames.retire()
            runCatching{d.setOnFrameRenderedListener(null,null)}
            runCatching{d.stop()}
            d.release()
        }
    }
}

/** One instance per decoder. Only the codec worker mutates pending; a listener
 * may deliver feedback concurrently or after its codec has been retired. */
internal class LxFrameWindow62(private val m:VideoMetrics,private val meter:LxGenerationMeter?=null,private val closed:()->Boolean) {
    // Worker owns output order. Publish both maps under the callback lock.
    // Retired tags can still identify stale output but no longer count as live work.
    private val pending=LinkedHashMap<Long,Long>()
    private var discarding=false
    private var ambiguous=false
    val needsRestart get()=discarding || ambiguous

    // v1 has no B frames. A later queued PTS cannot identify the oldest picture.
    // Quarantine an inconsistent decoder until a new IDR, even if a later tag matches.
    private fun acceptOutput(pts:Long):Long? {
        if(ambiguous)return null
        if(pending.keys.firstOrNull()!=pts){
            ambiguous=true
            pending.clear()
            return null
        }
        val accepted=pending.remove(pts)
        if(!discarding)return accepted
        discarding=pending.isNotEmpty()
        return null
    }
    private val stamps=LinkedHashMap<Long,Long>()
    private var retired=false
    private var latestRenderedPts=-1L
    private fun publishDepth(){
        // v1 releases in increasing PTS order. A later verified callback proves
        // forward progress, not that every earlier picture was displayed.
        // Keep earlier stamps for genuine late feedback, outside live pressure.
        var depth=0
        var oldest=0L
        for((pts,accepted) in stamps){
            if(pts<=latestRenderedPts)continue
            if(depth==0)oldest=accepted
            depth++
        }
        if(!needsRestart && pending.isNotEmpty()){
            if(depth==0)oldest=pending.values.first()
            depth+=pending.size
        }
        m.publishLxLoad(depth,oldest)
    }
    fun discardPending()=synchronized(stamps){
        discarding=pending.isNotEmpty()
        publishDepth()
    }

    val full get()=pending.size>=128

    fun queued(pts:Long,now:Long)=synchronized(stamps) {
        pending[pts]=now
        publishDepth()
    }
    fun release(pts:Long):Boolean=synchronized(stamps) {
        val accepted=acceptOutput(pts)
        if(accepted!=null) {
            if(stamps.size>=128)stamps.remove(stamps.keys.first())
            stamps[pts]=accepted
        }
        publishDepth()
        accepted!=null
    }
    fun rendered(pts:Long)=synchronized(stamps) {
        val timestamp=stamps.remove(pts)
        if(timestamp!=null && !retired) {
            val advanced=pts>latestRenderedPts
            if(advanced)latestRenderedPts=pts
            publishDepth()
            if(!closed()){
                meter?.rendered()
                m.presented(timestamp,System.nanoTime(),advanced)
            }
        }
    }
    // Do not spend the EOS grace period waiting for holes behind a proved frame.
    fun awaitingFeedback()=synchronized(stamps) { stamps.keys.any { it>latestRenderedPts } }
    fun retire()=synchronized(stamps) {
        if(!retired) {
            retired=true
            pending.clear()
            stamps.clear()
            publishDepth()
        }
    }
}
