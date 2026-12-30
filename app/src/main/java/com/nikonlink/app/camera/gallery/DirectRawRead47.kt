package com.nikonlink.app.camera.gallery

/** Direct card selections have no JPEG receipt to infer identity from.
 * Pin the observed USB body, object identity and card through publication. */
internal class DirectRawRead47(private val port: RawCardPort47, epoch: Int) {
    private val pinned = checkNotNull(port.body()?.takeIf { it.session == epoch }) {
        "请重新连接原 USB 相机并刷新相册"
    }

    // This request lives for one card batch. Pin the first complete ObjectInfo
    // even if the initial MTP listing only supplied the whole second.
    private val observed159=mutableMapOf<Int,String>()

    fun targets(files: List<CameraFile>): List<CameraFile> {
        val unique = linkedMapOf<Int, CameraFile>()
        for (file in files) {
            check(usableCardFile47(file) && file.format == CameraFileFormat.RAW && file.size < 0xffff_ffffL) {
                "缺少完整 NEF 原片信息，请刷新相机卡"
            }
            val prior = unique.put(file.handle, file)
            check(prior == null || (fileFingerprint(prior) == fileFingerprint(file) && !conflictingCapture159(prior,file))) { "RAW 句柄冲突，请刷新相机卡" }
        }
        return unique.values.toList()
    }

    fun guard() = check(port.body() == pinned) { "USB 相机已切换，未继续下载" }

    suspend fun verify(target: CameraFile) {
        guard()
        val actual = port.info(target.handle)
        guard()
        check(actual != null && actual.format == CameraFileFormat.RAW &&
            fileFingerprint(actual) == fileFingerprint(target) && !conflictingCapture159(actual,target)) {
            "相机卡上的 NEF 已变化，请重新选择"
        }
        actual.captureProof158?.takeIf { it.isNotBlank() }?.let { proof ->
            check(observed159.getOrPut(target.handle){proof}==proof) { "相机卡上的 NEF 已变化，请重新选择" }
        }
    }
}
