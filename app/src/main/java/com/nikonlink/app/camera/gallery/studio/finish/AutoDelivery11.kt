package com.nikonlink.app.camera.gallery.studio.finish

import java.security.MessageDigest

/** Legacy is an explicit compatibility choice; not silently migrated to a new strategy. */
enum class AutoDelivery11(val label:String) {
    LEGACY("沿用原设置"), QUICK("快速"), FULL("高画质"), BOTH("快速＋高画质");
    companion object {
        fun load(text:String?)=entries.firstOrNull{it.name==text}?:LEGACY
    }
}

internal object CaptureVersions11 {
    private val digest=Regex("[a-f0-9]{64}")
    private val ticket=Regex("auto11:([a-f0-9]{64}):([qfp]):([a-f0-9]{64})")
    fun hash(text:String)=MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    fun id(capture:String,snapshotSha:String,quick:Boolean,awaitPairedQuick:Boolean=false):String {
        require(digest.matches(capture)&&digest.matches(snapshotSha))
        return "auto11:$capture:"+ (if(quick)"q:" else if(awaitPairedQuick)"p:" else "f:")+snapshotSha
    }
    fun group(id:String):String? = ticket.matchEntire(id)?.groupValues?.get(1)
    fun quick(id:String):Boolean = ticket.matchEntire(id)?.groupValues?.get(2)=="q"
    fun full(id:String):Boolean = ticket.matchEntire(id)?.groupValues?.get(2) in setOf("f","p")
    fun versions(mode:AutoDelivery11):List<Boolean> = when(mode) {
        AutoDelivery11.LEGACY->emptyList()
        AutoDelivery11.QUICK->listOf(true)
        AutoDelivery11.FULL->listOf(false)
        AutoDelivery11.BOTH->listOf(true,false)
    }
}
