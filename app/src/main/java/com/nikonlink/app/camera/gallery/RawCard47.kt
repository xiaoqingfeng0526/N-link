package com.nikonlink.app.camera.gallery

import java.security.MessageDigest

internal fun rawDigest47(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun rawHash47(value: String) =
    rawDigest47(MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()))

internal fun sameSerial47(exif: String?, current: String?): Boolean {
    fun normalized(value: String?): String? = value?.trim()?.takeIf {
        it.isNotEmpty() && it.lowercase() !in setOf("unknown", "null")
    }?.let { s ->
        if (s.all { it in '0'..'9' }) s.trimStart('0').ifEmpty { null } else s
    }
    return normalized(exif)?.let { it == normalized(current) } == true
}

internal fun usableCardFile47(f: CameraFile): Boolean {
    if (f.handle == 0 || f.handle == -1 || f.storageId == 0 || f.storageId == -1 ||
        f.size <= 0L || (f.captureTimeMillis ?: 0L) <= 0L || f.fileName.length !in 1..255 ||
        f.fileName != f.fileName.trim() || f.fileName.any { it.isISOControl() || it in "/\\:" } ||
        RawJpegPairing.baseNameOf(f.fileName) == null) return false
    return when (f.format) {
        CameraFileFormat.JPEG -> f.fileName.endsWith(".jpg", true) || f.fileName.endsWith(".jpeg", true)
        CameraFileFormat.RAW -> f.fileName.endsWith(".nef", true)
        else -> false
    }
}

/** Caller supplies the unmerged directory, never a selection or the first page. */
internal fun pairedNefOnCard47(jpeg: CameraFile, files: List<CameraFile>): CameraFile? {
    if (jpeg.format != CameraFileFormat.JPEG || !usableCardFile47(jpeg)) return null
    val observed=files.singleOrNull { it.handle == jpeg.handle } ?: return null
    if (fileFingerprint(observed)!=fileFingerprint(jpeg) || conflictingCapture159(observed,jpeg)) return null
    val card = files.filter { it.storageId == jpeg.storageId }
    val handle = RawJpegPairing.plan(card).rawOfJpeg[jpeg.handle] ?: return null
    return files.singleOrNull { it.handle == handle }?.takeIf {
        it.format == CameraFileFormat.RAW && usableCardFile47(it) && !conflictingCapture159(it,jpeg)
    }
}

internal data class UsbBody47(val session: Int, val digest: String)
internal data class RawSource47(val body: String, val jpeg: CameraFile, val cameraSha: String)
internal data class RawPairOnCard47(val jpeg: CameraFile, val raw: CameraFile, val handles: Set<Int>,
    val cohort162:Map<Int,CameraFile> = emptyMap(), val receipt162:StoredJpeg47?=null)

/** Only an existing USB source receipt can use this route. All metadata is read on this card.
 * A matching handle, an album row, or a legacy receipt lacking the full stamp is insufficient. */
private fun distinctNef162(jpeg:CameraFile, matches:List<CameraFile>):CameraFile? {
    if(jpeg.captureProof158.isNullOrBlank() || matches.size<4 || matches.size%2!=0 ||
        matches.map{it.handle}.toSet().size!=matches.size ||
        matches.any { !usableCardFile47(it) || it.storageId!=jpeg.storageId ||
            it.captureProof158.isNullOrBlank() ||
            RawJpegPairing.baseNameOf(it.fileName)!=RawJpegPairing.baseNameOf(jpeg.fileName) })return null
    var selected:CameraFile?=null
    val used=hashSetOf<String>()
    for(shot in matches.groupBy{it.captureTimeMillis}.values) {
        if(shot.size!=2 || shot[0].captureProof158!=shot[1].captureProof158 ||
            !used.add(requireNotNull(shot[0].captureProof158)) || RawJpegPairing.plan(shot).isEmpty)return null
        if(shot.any { it.handle==jpeg.handle })selected=pairedNefOnCard47(jpeg,shot)?:return null
    }
    return selected
}

internal interface RawCardPort47 {
    fun body(): UsbBody47?
    suspend fun handles(card: Int): Set<Int>?
    suspend fun info(handle: Int): CameraFile?
    suspend fun names(): List<CameraFile>?
}

/** One request batch stays on one USB session. No Wi-Fi fallback or cached album cursor. */
internal class RawCardBatch47(private val port: RawCardPort47) {
    private val pinned = port.body()
    private var names: Map<Int, CameraFile>? = null
    private val listings = mutableMapOf<Int, Set<Int>>()

    fun checkSession(): UsbBody47 {
        val session = checkNotNull(pinned) { "请通过 USB 连接原相机并确认机身序列号可读" }
        check(port.body() == session) { "USB 连接已变化，请重新选择" }
        return session
    }

    private suspend fun metadata(handle: Int, storage: Int): CameraFile {
        checkSession()
        val f = port.info(handle)
        checkSession()
        return checkNotNull(f?.takeIf { it.handle == handle && it.storageId == storage && it.fileName.isNotBlank() }) {
            "相机卡目录不完整，请稍后重试"
        }
    }

    // Handles can be recycled without changing the set. A previous listing is only
    // a speculative hint for locate(). Publication always needs fresh names.
    private suspend fun refreshNames(): MutableMap<Int, CameraFile> {
        checkSession()
        val fresh = port.names().orEmpty().groupBy { it.handle }.mapNotNull { (h, rows) ->
            rows.singleOrNull()?.let { h to it }
        }.toMap(linkedMapOf())
        checkSession()
        names = fresh
        return fresh
    }

    suspend fun locate(source: RawSource47, prior162:StoredJpeg47?=null): RawPairOnCard47 {
        check(source.body == checkSession().digest) { "这张 JPEG 来自另一台相机" }
        val jpeg = source.jpeg
        check(usableCardFile47(jpeg) && jpeg.format == CameraFileFormat.JPEG) { "缺少 JPEG 拍摄信息" }
        val storage = jpeg.storageId
        val handles = checkNotNull(port.handles(storage)) { "未完整读取原卡目录" }
        checkSession()
        check(jpeg.handle in handles) { "原卡上已找不到这张 JPEG" }
        // 0x9805 only narrows a complete roster by name. Read missing and
        // matching handles through 0x1008 before authorizing a download.
        // A new capture changes the roster. Refresh the bulk list instead of
        // turning the entire card into serialized GetObjectInfo requests.
        val previous = listings.put(storage, handles)
        if (names == null || previous != null && previous != handles) refreshNames()
        val base = RawJpegPairing.baseNameOf(jpeg.fileName)
        val matches = mutableListOf<CameraFile>()
        for (h in handles) {
            val hint = names?.get(h)?.takeIf { it.storageId == storage && it.fileName.isNotBlank() }
            if (h != jpeg.handle && hint != null && RawJpegPairing.baseNameOf(hint.fileName) != base) continue
            val actual = metadata(h, storage)
            if (RawJpegPairing.baseNameOf(actual.fileName) == base) matches += actual
        }
        if(matches.size>=4 && prior162?.source==source && prior162.localSize>0 &&
            listOf(prior162.localSha,source.cameraSha,source.body).all{Regex("[0-9a-f]{64}").matches(it)}) {
            val multi=distinctNef162(jpeg,matches)
            if(multi!=null)return RawPairOnCard47(jpeg,multi,handles.toSet(),matches.associateBy{it.handle},prior162)
        }
        val raw = checkNotNull(pairedNefOnCard47(jpeg, matches)) { "原卡缺少对应 NEF，或同名文件无法唯一配对" }
        // Persisted JPEG receipts predate ObjectInfo proofs. Preserve this fresh
        // observation across transfer as well as any prior evidence.
        val observed=matches.single { it.handle == jpeg.handle }
        return RawPairOnCard47(if(observed.captureProof158.isNullOrBlank()) jpeg else observed, raw, handles)
    }

    /** The final check belongs after any slow local copy or existing-file digest. */
    suspend fun confirmSource49(
        pair: RawPairOnCard47, expected: StoredJpeg47,
        receipt: () -> StoredJpeg47?, localSha: () -> String, checkpoint: () -> Unit
    ) {
        checkpoint()
        confirm(pair)
        check(pair.cohort162.isEmpty() || pair.receipt162==expected) { "JPEG 来源已变化，未保存 RAW" }
        val current = receipt()
        val source = expected.source
        check(current != null && current.localSha == expected.localSha &&
            current.localSize == expected.localSize && current.source.body == source.body &&
            current.source.cameraSha == source.cameraSha &&
            fileFingerprint(current.source.jpeg) == fileFingerprint(source.jpeg) &&
            current.source.jpeg.captureProof158==source.jpeg.captureProof158 &&
            localSha() == expected.localSha) { "传输期间 JPEG 或来源已变更" }
        if(pair.cohort162.isNotEmpty()) {
            check(receipt()==expected) { "本地 JPEG 来源已变化，未保存 RAW" }
            checkSession()
        }
        checkpoint()
    }

    suspend fun confirm(pair: RawPairOnCard47) {
        checkSession()
        check(port.handles(pair.jpeg.storageId) == pair.handles) { "相机卡目录已变化，请重试" }
        val fresh = refreshNames()
        val base = RawJpegPairing.baseNameOf(pair.jpeg.fileName)
        if(pair.cohort162.isNotEmpty()) {
            val again=mutableListOf<CameraFile>()
            for(h in pair.handles) {
                val prior=pair.cohort162[h]
                val hint=fresh[h]
                if(prior==null && hint!=null && hint.storageId==pair.jpeg.storageId &&
                    hint.fileName.isNotBlank() && RawJpegPairing.baseNameOf(hint.fileName)!=base)continue
                val actual=metadata(h,pair.jpeg.storageId)
                if(prior==null && RawJpegPairing.baseNameOf(actual.fileName)!=base)continue
                check(prior!=null && fileFingerprint(actual)==fileFingerprint(prior) &&
                    actual.captureProof158==prior.captureProof158 && actual.format==prior.format) {
                    "同名照片或目录已变化，未保存 RAW"
                }
                again+=actual
            }
            check(again.size==pair.cohort162.size && distinctNef162(pair.jpeg,again)?.handle==pair.raw.handle &&
                port.handles(pair.jpeg.storageId)==pair.handles) { "同名配对已变化，未保存 RAW" }
            checkSession()
            return
        }
        for (h in pair.handles) {
            if (h == pair.jpeg.handle || h == pair.raw.handle) continue
            val name = fresh[h]?.takeIf {
                it.storageId == pair.jpeg.storageId && it.fileName.isNotBlank()
            }?.fileName ?: metadata(h, pair.jpeg.storageId).also { fresh[h] = it }.fileName
            check(RawJpegPairing.baseNameOf(name) != base) { "同名文件无法唯一配对，未保存 RAW" }
        }
        var currentJpeg159:CameraFile?=null
        for (expected in listOf(pair.jpeg, pair.raw)) {
            val actual = metadata(expected.handle, expected.storageId)
            check(fileFingerprint(actual) == fileFingerprint(expected) &&
                !conflictingCapture159(actual,expected) &&
                !conflictingCapture159(actual,if(expected.handle==pair.raw.handle)pair.jpeg else pair.raw) &&
                currentJpeg159?.let{conflictingCapture159(it,actual)}!=true) {
                "原卡文件已变化，未保存 RAW"
            }
            if(expected.handle==pair.jpeg.handle)currentJpeg159=actual
            // Remember fallback reads only as hints for the next locate().
            // confirm() always starts a new bulk listing, even without MTP.
            fresh[actual.handle] = actual
        }
        checkSession()
    }
}
