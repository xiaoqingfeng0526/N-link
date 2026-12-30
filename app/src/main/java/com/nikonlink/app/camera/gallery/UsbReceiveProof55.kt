package com.nikonlink.app.camera.gallery

import java.io.OutputStream
import java.security.MessageDigest

/** One private USB transfer only. Never a JPEG / NEF association or a deletion credential. */
internal class UsbReceiveProof55(private val body:UsbBody47, private val source:CameraFile) {
    private val digest=MessageDigest.getInstance("SHA-256")
    private var count=0L
    private var attached=false
    private var complete=false
    private var discarded=false

    fun discard(){ discarded=true }

    fun attach(out:OutputStream, offset:Long, partial:Boolean, active:UsbBody47?):OutputStream {
        if(discarded || attached || offset!=0L || partial || active!=body || !usableCardFile47(source)) {
            discard()
            return out
        }
        attached=true
        return object:OutputStream(){
            override fun write(b:Int)=write(byteArrayOf(b.toByte()),0,1)
            override fun write(b:ByteArray,off:Int,len:Int){
                var sent=false
                try { out.write(b,off,len); sent=true } finally { if(!sent)discard() }
                if(discarded)return
                if(complete || len>source.size-count){discard();return}
                digest.update(b,off,len)
                count+=len
            }
            override fun flush()=out.flush()
        }
    }

    /** Only after the FileOutputStream has closed. No resumed or rolled-back streams. */
    fun closed(length:Long) {
        if(discarded || !attached || complete || count!=source.size || length!=count)discard()
        else complete=true
    }

    fun take(active:UsbBody47?, actual:CameraFile, checkpoint:()->Unit):String? {
        if(discarded)return null
        discard()
        checkpoint()
        if(!complete || body!=active || source.format!=actual.format ||
            fileFingerprint(source)!=fileFingerprint(actual))return null
        return rawDigest47(digest.digest())
    }
}

/** A successful local save may have collided with an old transfer_history handle.
 * This short-lived hint is read only after FRESH USB JPEG and NEF verification.
 * It cannot grant offline access, cause a job to run, or nominate a deletion. */
internal class UsbOriginalHints55 {
    data class Generation(val usb:UsbBody47,val camera:Long,val mode:Long,val event:Long)
    private data class Hint(val generation:Generation,val file:String,val sha:String,val uri:String)
    private val recent=linkedMapOf<Int,Hint>()
    @Synchronized fun remember(before:Generation?, after:Generation?, file:CameraFile, sha:String?, uri:String) {
        if(before==null || before!=after || sha==null || sha.length!=64 ||
            file.format!=CameraFileFormat.RAW || !usableCardFile47(file) || !uri.startsWith("content://media/"))return
        recent.remove(file.handle)
        recent[file.handle]=Hint(before,fileFingerprint(file),sha,uri)
        if(recent.size>256)recent.remove(recent.keys.first())
    }
    @Synchronized fun matching(current:Generation?, file:CameraFile, freshSha:String):String? {
        val h=recent[file.handle] ?: return null
        return h.uri.takeIf { current==h.generation && file.format==CameraFileFormat.RAW &&
            h.file==fileFingerprint(file) && h.sha==freshSha }
    }
}
