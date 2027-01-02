package com.nikonlink.app.camera.liveview.video

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Serialized on the existing Surface worker. Only the independent sideband
 * may advance a generation. No new video bytes are required before READY. */
internal class LxLive87 private constructor(
    private val port:LxPort87, private val route:LxMap87, val mode:LxMode,
    val binding:LxBinding, val recordBytes:Int, private val stopped:()->Boolean,
    private val clock:()->Long
): Closeable {
    private val closed=AtomicBoolean()
    private var used=false
    private var pending:LxOffer91?=null
    private var deadline=0L
    var bytesReceived=0L; private set
    private var previous=0L
    val generation get()=pending?.generation ?: previous
    val valid get()=!closed.get() && !stopped() && port.valid && port.side.valid
    fun remaining():Long {
        check(valid) { "监看会话已失效" }
        return (deadline-clock()).also { check(it>0L) { "NB91 确认超时" } }
    }
    private fun take(bytes:ByteArray) {
        val offer=LxOffer91.parse(binding,bytes,previous,mode.maxAu)
        require(previous!=0L || offer.generation==binding.initialGeneration) { "首代不匹配" }
        pending=offer
        deadline=clock()+1000L
        require(offer.mode==mode) { "监看档位已变更，请重新绑定对应尺寸和帧率" }
    }
    private fun decline() {
        val p=pending ?: return
        pending=null
        // Never reply to a different connection or to an expired transaction.
        fun current() = !stopped() && port.valid && port.side.valid && clock()<deadline
        if(current() && LxDiscovery87.inspect(port)==route && current())
            port.side.reply(p.response(false))
    }
    private fun activate(wire:Lx65Wire, onReady:(Long)->Unit) {
        val p=checkNotNull(pending)
        remaining()
        check(port.side.isolated(p.generation)) { "旧监看数据未完成隔离" }
        remaining()
        // reset must drain the old codec, bind the Surface and reserve its actual first slot.
        wire.prepareOffered93(p.generation)
        remaining()
        pending=null // an ambiguous recheck must not send a stale response
        check(route==LxDiscovery87.inspect(port)) { "专用接口映射已更改" }
        remaining()
        check(port.side.reply(p.response(true))) { "监看 READY 未获确认" }
        remaining()
        previous=p.generation
        onReady(previous)
    }
    fun receive(wire:Lx65Wire, onReady:(Long)->Unit = {}, tick:()->Unit) {
        check(!used && !closed.get())
        used=true
        require(wire.matches87(binding,mode.maxAu) && wire.maxRecordBytes==recordBytes)
        // The endpoint can coalesce records. This is a transfer buffer, not
        // an AU buffer. A 1024-byte record limit never truncates a larger AU.
        val data=ByteArray(recordBytes)
        try {
            activate(wire, onReady)
            while(!stopped() && !closed.get()) {
                check(valid) { "监看连接已更换" }
                val offer=port.side.poll()
                if(offer!=null) {
                    check(valid)
                    take(offer)
                    activate(wire, onReady)
                }
                if(stopped() || closed.get()) break
                check(valid)
                val n=port.read(route.monitor,data)
                if(stopped() || closed.get()) break
                check(valid) { "读回时监看连接已更换" }
                if(n==0) {
                    val next=port.side.poll() ?: throw IOException("专用监看无数据，需重新协商")
                    take(next)
                    activate(wire, onReady)
                    continue
                }
                if(n !in 1..data.size) throw IOException("专用监看读取失败")
                bytesReceived+=n
                wire.feed(data,0,n)
                tick()
            }
        } catch(e:Throwable) {
            try { decline() } catch(t:Exception) { e.addSuppressed(t) }
            throw e
        }
    }
    override fun close() {
        if(closed.compareAndSet(false,true))try { decline() } finally { port.close() }
    }
    companion object {
        fun open(port:LxPort87,mode:LxMode,firstGeneration:Long,recordBytes:Int,
                 stopped:()->Boolean,clock:()->Long):LxLive87 {
            var live:LxLive87?=null
            try {
                require(recordBytes==1024 || recordBytes==4096)
                check(!stopped() && port.valid && port.side.valid)
                val map=LxDiscovery87.inspect(port)
                // INFO/MAP describe the extra endpoint, not its media framing. Keep LX65 v1 single-IN.
                require(map.file==null) { "双 IN 仅完成映射核验，当前监看只支持单 IN" }
                require(map.limit>=recordBytes) { "监看单笔容量不足" }
                port.side.bind(map)
                val b=LxBinding(LxBinding.PROFILE,map.session,map.epoch,firstGeneration)
                live=LxLive87(port,map,mode,b,recordBytes,stopped,clock)
                val until=clock()+1000L
                while(live.valid && clock()<until) {
                    val bytes=port.side.poll()
                    if(bytes!=null) {
                        check(live.valid && clock()<until)
                        live.take(bytes)
                        return live
                    }
                    Thread.sleep(4)
                }
                throw IOException("未收到有效监看 OFFER")
            } catch(e:Throwable) {
                try { if(live!=null) live.close() else port.close() } catch(t:Exception) {e.addSuppressed(t)}
                throw e
            }
        }
    }
}
