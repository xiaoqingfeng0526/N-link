package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import java.io.FilterInputStream
import java.io.InputStream

/** Test-companion only, disabled at rest. Counts data consumed by this editor source request, not physical storage/cache bytes. */
internal object EditorOpenTelemetry {
    data class Open(
        val uri: Uri, val beginNs: Long, val endNs: Long,
        val proxy: String, val identityReads: Long, val javaDecodeReads: Long,
        val javaSkipped: Long, val rawStagingReads: Long, val rawProbeCalls: Int,
        val rawDevelopCalls: Int, val nativeLogicalSourceBytes: Long?,
        val rawMode: String, val result: String
    )
    @Volatile var traceNative=false
    @Volatile var observer: ((Open)->Unit)? = null
    private class State(val uri:Uri,val begin:Long) {
        var proxy="bypass"
        var identities=0L
        var javaReads=0L
        var skips=0L
        var staging=0L
        var probes=0
        var develops=0
        var nativeBytes=0L
        var nativeUncounted=0
        var rawMode="none"
        var staged=false
    }
    private val current=ThreadLocal<State>()
    enum class Phase { IDENTITY, JAVA_DECODE, RAW_STAGING }
    fun <T> track(uri:Uri, block:()->T):T {
        val sink=observer?:return block()
        val prior=current.get()
        val s=State(uri,System.nanoTime())
        current.set(s)
        var result="ready"
        try{return block()}
        catch(t:Throwable){result=t.javaClass.simpleName;throw t}
        finally{
            if(prior==null)current.remove()else current.set(prior)
            val row=Open(uri,s.begin,System.nanoTime(),s.proxy,s.identities,s.javaReads,s.skips,s.staging,
                s.probes,s.develops,if(s.nativeUncounted==0)s.nativeBytes else null,s.rawMode,result)
            // An observer must not be able to turn a production render into a failure.
            runCatching { sink(row) }
        }
    }
    fun route(kind:String,d:FinishIo.Decoded?=null){
        current.get()?.let{it.proxy=kind;it.rawMode=if(d?.rawPreview!=null)"libraw-linear" else "none"}
    }
    fun stream(source:InputStream,phase:Phase):InputStream {
        val state=current.get()?:return source
        return object:FilterInputStream(source) {
            fun read(n:Int) {
                if(n<=0)return
                when(phase){
                    Phase.IDENTITY->state.identities+=n
                    Phase.JAVA_DECODE->state.javaReads+=n
                    Phase.RAW_STAGING->state.staging+=n
                }
            }
            override fun read():Int=`in`.read().also{if(it>=0)read(1)}
            override fun read(b:ByteArray):Int=read(b,0,b.size)
            override fun read(b:ByteArray,off:Int,len:Int):Int=`in`.read(b,off,len).also(::read)
            override fun skip(n:Long):Long=`in`.skip(n).also{state.skips+=it}
        }
    }
    fun embeddedRead(n:Int){if(n>0)current.get()?.let{it.javaReads+=n}}
    fun rawAttempt(develop:Boolean){
        current.get()?.let{ s -> if(develop)s.develops++ else s.probes++;s.nativeUncounted++ }
    }
    // Optional opt-in bridge returns a separate exact logical read count; unmodified b1 ABI lacks it.
    fun nativeEnabledForRequest()=traceNative&&current.get()!=null
    fun <T> withStaged(block:()->T):T{
        val s=current.get()?:return block()
        val old=s.staged;s.staged=true
        return try{block()}finally{s.staged=old}
    }
    fun rawKnown(nativeBytes:Long){
        if(nativeBytes>=0)current.get()?.let{s -> s.nativeUncounted--;if(!s.staged)s.nativeBytes+=nativeBytes}
    }
}
