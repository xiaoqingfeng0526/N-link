package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.ptp.PtpConstants

internal object CardDeletion {
    fun check(target: CameraFile, current: CameraFile?): String? = when {
        target.handle == 0 || target.handle == -1 || current == null ||
            current.handle != target.handle || current.fileName.isBlank() ||
            target.fileName != current.fileName || current.formatCode == 0x3001 ||
            (target.storageId != 0 && target.storageId != current.storageId) ||
            (target.size > 0 && current.size > 0 && target.size != current.size) ||
            (target.captureTimeMillis != null && current.captureTimeMillis != null &&
                target.captureTimeMillis != current.captureTimeMillis) -> "无法核对原文件，请刷新相册"
        current.protectionStatus != 0 -> "文件受保护或保护状态未知，请在机身确认"
        else -> null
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
