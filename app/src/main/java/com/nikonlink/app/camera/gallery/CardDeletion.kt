package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.PtpConstants

internal object CardDeletion {
    fun check(target: CameraFile, current: CameraFile?): String? = when {
        target.handle == 0 || target.handle == -1 || current == null ||
            current.handle != target.handle || current.fileName.isBlank() ||
            target.fileName != current.fileName || current.formatCode == 0x3001 ||
            (target.formatCode != 0 && target.formatCode != current.formatCode) ||
            (target.captureProof158 != null && target.captureProof158 != current.captureProof158) ||
            (target.storageId != 0 && target.storageId != current.storageId) ||
            (target.size > 0 && target.size != current.size) ||
            (target.captureTimeMillis != null && target.captureTimeMillis != current.captureTimeMillis) -> "无法核对原文件，请刷新相册"
        current.protectionStatus != 0 -> "文件受保护或保护状态未知，请在机身确认"
        else -> null
    }

    /** Expanding a pair is allowed only for the RAW tile actually showing the JPEG badge.
     * A filtered/marked JPEG, by itself, never implies permission to delete its RAW. */
    fun targets164(selected:List<CameraFile>,full:List<CameraFile>,merged:List<CameraFile>?):List<CameraFile> {
        if(selected.isEmpty())return emptyList()
        val card=full.associateBy { it.handle }
        if(card.size!=full.size)return emptyList()
        val visible=merged?.associateBy { it.handle }
        if(visible!=null && visible.size!=merged.size)return emptyList()
        val pairs=if(visible!=null)RawJpegPairing.plan(full).jpegOfRaw else emptyMap()
        val targets=linkedMapOf<Int,CameraFile>()
        for(item in selected) {
            val actual=card[item.handle]?:return emptyList()
            if(item!=actual)return emptyList()
            targets[item.handle]=actual
            if(visible==null)continue
            val tile=visible[item.handle]?:return emptyList()
            if(tile.copy(pairedJpegHandle=actual.pairedJpegHandle)!=actual)return emptyList()
            val j=tile.pairedJpegHandle?:continue
            if(tile.format!=CameraFileFormat.RAW||pairs[tile.handle]!=j||j in visible)return emptyList()
            targets[j]=card[j]?:return emptyList()
        }
        return targets.values.toList()
    }

    /** If a silent refresh reuses a selected handle, invalidate the selection before
     * replacing the display list. Include any hidden partner in this continuity check. */
    fun stable164(handles:Set<Int>,before:List<CameraFile>,after:List<CameraFile>,paired:Boolean):Boolean {
        if(handles.isEmpty())return true
        val old=before.associateBy { it.handle }
        val now=after.associateBy { it.handle }
        if(old.size!=before.size || now.size!=after.size)return false
        val a=if(paired)RawJpegPairing.plan(before).jpegOfRaw else emptyMap()
        val b=if(paired)RawJpegPairing.plan(after).jpegOfRaw else emptyMap()
        return handles.all { h ->
            val j=a[h]
            old[h]!=null && old[h]==now[h] && j==b[h] && (j==null || old[j]==now[j])
        }
    }

    fun rejection(code: Int?): String? = when (code) {
        PtpConstants.RESPONSE_OK -> null
        null -> "未收到删除确认，请刷新相册核对"
        else -> (when (code) {
            0x2019, 0x200F, 0xA004 -> "机身忙或拒绝删除，请停止监看、退出回放后重试"
            0x2009 -> "文件已变更，请刷新相册"
            0x2005 -> "当前连接模式不支持删卡"
            else -> PtpConstants.describeResponseCode(code)
        }) + " (0x" + code.toString(16).uppercase() + ")"
    }
}
internal data class CardDeleteResult(val deleted: List<Int>, val failure: String?)
