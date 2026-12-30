package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.RawItem236
import com.nikonlink.app.camera.gallery.studio.finish.RawPhase236
import com.nikonlink.app.camera.gallery.studio.finish.RawRun47

/** Progress only. Neither the URI nor the hint is evidence authorising a card read. */
internal data class RawTile236(
    val run:Long, val source:String?, val card:CameraFile?, val visit:ManualEpoch186?,
    val phase:RawPhase236, val percent:Int?
) {
    val label get()=when(phase){
        RawPhase236.WAITING -> "RAW 排队中"
        RawPhase236.CHECKING -> "正在核对原片"
        RawPhase236.READING -> "正在下载 RAW"
        else -> "正在核验 RAW"
    }

    fun matches(row:RawItem236) = row.source==source && row.card==card && row.visit==visit

    fun onCard(file:CameraFile, current:(Int,ManualEpoch186?)->Boolean):Boolean {
        val raw=card?:return false
        return visit!=null && raw.handle==file.handle && unchangedRaw47(raw,file) &&
            raw.captureProof158==file.captureProof158 && current(raw.storageId,visit)
    }
}

internal fun RawRun47.tiles236():List<RawTile236> {
    if(!active)return emptyList()
    return items236.mapNotNull { row ->
        if(!row.pending)return@mapNotNull null
        val pct=if(row.phase==RawPhase236.READING && row.total>0L && row.bytes in 0L until row.total)
            (100.0*row.bytes/row.total).toInt().coerceIn(0,99) else null
        RawTile236(number,row.source,row.card,row.visit,row.phase,pct)
    }
}

// Resolve only the selected canonical local source. The provenance JPEG may be
// shared by edits and drafts. It must not inherit a ring or a click from those.
internal fun List<RawTile236>.local236(source:String)=singleOrNull { it.source==source }

// A preference can only move an existing, unclaimed entry. Never return an
// object supplied by a stale click in place of the original validated candidate.
internal class RawOrder236<T:Any>(items:List<T>){
    private val left=items.associateByTo(linkedMapOf()) { it }
    fun next(hint:T?):T {
        if(hint!=null)left.remove(hint)?.let { return it }
        return checkNotNull(left.remove(left.keys.first()))
    }
}
