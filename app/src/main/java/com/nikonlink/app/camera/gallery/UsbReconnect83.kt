package com.nikonlink.app.camera.gallery

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Advisory only. Storage ID identifies a slot, not the card. Neither names, timestamps
 * nor two matching roster witnesses grant download or pairing across a USB session.
 * Forward the real roster unchanged, preserving the existing first-inventory barrier.
 */
internal class UsbReconnect83(private val wall: () -> Long = System::currentTimeMillis) {
    private data class Snapshot(
        val start: Long, val body: UsbBody47?, val slots: Map<Int, Set<Int>>,
        val witnesses: Map<Pair<Int,Int>,String>
    )
    private var mode: Long? = null
    private var current: Session? = null
    private var previous: Snapshot? = null
    private var lastWire: IntakeWire? = null
    private var pending = false
    private var from: Long? = null
    private var warning: String? = null
    private var other: String? = null

    private fun text() = listOfNotNull(warning,other).joinToString("\n").ifEmpty { null }
    private fun stamp(at:Long) = SimpleDateFormat("MM-dd HH:mm:ss",Locale.ROOT).format(Date(at))

    @Synchronized fun connection(epoch:Long, enabled:Boolean, connected:Boolean):String? {
        current=null
        other=null
        if(!enabled || epoch!=mode) {
            mode=epoch
            previous=null
            lastWire=null
            pending=false
            from=null
            warning=null
        } else if(!connected) gap()
        return text()
    }

    private fun gap() {
        val last=previous ?: return
        if(pending)return
        pending=true
        if(from==null)from=last.start
        warning="USB 连接中断。从手机时间 "+stamp(requireNotNull(from))+
            " 到恢复监听期间的照片可能漏收。重连后请到图库 → 相机卡，按拍摄时间核对并选择下载。"
    }

    @Synchronized fun open(
        wire:IntakeWire, source:CaptureReadPort, body:()->UsbBody47?, revision:()->Long, active:()->Boolean
    ):Session {
        if(lastWire!=null && lastWire!=wire) gap() // disconnect + reconnect may have been conflated
        lastWire=wire
        return Session(wire,source,body,revision,active).also{ current=it }
    }

    // Snapshot references are immutable decoded sets, never a second PTP request or a file read.
    inner class Session(
        private val expected:IntakeWire, private val source:CaptureReadPort,
        private val body:()->UsbBody47?, private val revision:()->Long, private val active:()->Boolean
    ):CaptureReadPort by source, UsbIntakeRoster83 {
        private val slots=mutableMapOf<Int, Set<Int>>()
        private val witnesses=linkedMapOf<Pair<Int,Int>,String>()
        private var bounded=true
        private var start=0L
        private var atRevision=revision()
        private var identity:UsbBody47?=null

        override suspend fun storages():ByteArray? {
            slots.clear()
            start=wall()
            val before=revision()
            val b=body()?.takeIf{ it.session==expected.connection }
            if(before!=atRevision || b!=identity) witnesses.clear()
            identity=b
            atRevision=before
            bounded=true
            return source.storages()
        }
        override fun card83(storage:Int, handles:Set<Int>) {
            if(storage==0 || storage==-1 || handles.size>16_384 || slots.size>=2)bounded=false
            else slots[storage]=handles
        }
        override suspend fun photo(handle:Int):CameraFile? {
            val f=source.photo(handle) ?: return null
            if(f.handle==handle && f.isPhoto && f.size>0L && (f.captureTimeMillis ?: 0L)>0L &&
                f.fileName.isNotBlank() && f.fileName.length<=255) {
                val key=f.storageId to handle
                witnesses.remove(key)
                witnesses[key]=fileFingerprint(f)
                if(witnesses.size>16)witnesses.remove(witnesses.keys.first())
            }
            return f
        }
        private fun valid() = current===this && wire==expected && active()
        fun notice(message:String):String? = synchronized(this@UsbReconnect83) {
            if(valid()) other=message
            text()
        }
        fun message():String? = synchronized(this@UsbReconnect83) { text() }

        fun finish(status:UsbIntakeStatus):String? = synchronized(this@UsbReconnect83) {
            if(valid() && status==UsbIntakeStatus.LISTENING && atRevision==revision() &&
                (slots.isNotEmpty() || !bounded)) {
                val next=Snapshot(start,identity?.takeIf{it==body()},if(bounded)slots.toMap() else emptyMap(),witnesses.toMap())
                if(pending) {
                    val delta=previous?.let{difference(it,next)}
                    val range=from?.takeIf{ it<=wall() }?.let{stamp(it)+" 至 "+stamp(wall())}
                    val cause=if(range==null)"断连至恢复监听期间" else "手机时间 $range"
                    val count=if(delta!=null)"本次目录多 $delta 个条目，不能据此认定是新照片。" else ""
                    warning="USB 已重连。"+cause+"的照片可能漏收。"+count+
                        "请到图库 → 相机卡，按拍摄时间核对并选择下载。"
                    pending=false
                }
                previous=next
            }
            text()
        }
    }

    private fun difference(old:Snapshot, fresh:Snapshot):Int? {
        if(old.body==null || old.body.digest!=fresh.body?.digest || old.slots.isEmpty() ||
            old.slots.keys!=fresh.slots.keys)return null
        var total=0
        for((slot,prior) in old.slots) {
            val next=fresh.slots.getValue(slot)
            if(!next.containsAll(prior))return null
            val common=old.witnesses.keys.filter{it.first==slot && it.second in prior && it in fresh.witnesses}
            if(common.size<2 || common.any{old.witnesses[it]!=fresh.witnesses[it]})return null
            total+=next.size-prior.size
            if(total>32)return null
        }
        return total.takeIf{it>0}
    }
}
