package com.nikonlink.app.camera.gallery

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.AtomicFile
import com.nikonlink.app.camera.gallery.studio.finish.CaptureSourceJournal11
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

internal data class RawFetchProgress47(val jpeg: Uri, val index: Int, val total: Int, val received: Long, val bytes: Long)
internal data class RawPairReady47(
    val jpeg: Uri, val raw: Uri, val jpegSha256: String, val rawSha256: String,
    val jpegName: String, val rawName: String, val reused: Boolean
)
internal data class RawFetchResult47(val jpeg: Uri, val ready: RawPairReady47?, val error: String?)
internal data class RawPairStatus47(val trusted: Boolean, val raw: Uri? = null, val rawName: String? = null)

internal fun shaOfStream47(input: InputStream, checkpoint: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = ByteArray(128 * 1024)
    while (true) {
        checkpoint()
        val n = input.read(bytes)
        if (n < 0) break
        digest.update(bytes, 0, n)
    }
    return rawDigest47(digest.digest())
}

internal data class StoredJpeg47(val source: RawSource47, val localSha: String, val localSize: Long)
internal data class StoredNef47(val uri: Uri, val sha: String, val size: Long, val name: String)

/** Private, bounded records only. No serial number, image bytes or mutable recipe.
 * URI -> JPEG stamp, then this local JPEG + camera identity -> explicitly fetched NEF.
 * Two cards can contain byte-identical JPEGs and different NEFs.
 */
internal class RawPairStore47(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "raw-links-47")
    private val journal = File(context.noBackupFilesDir, CaptureSourceJournal11.DIRECTORY)
    private val hex = Regex("[a-f0-9]{64}")

    /** Private captures have no transfer_history row. Return only candidate URIs,
     * never use an unverified journal entry as proof of camera or local bytes. */
    fun localCandidates47():Sequence<Uri> = journal.listFiles().orEmpty().asSequence()
        .filter { hex.matches(it.name) && it.isDirectory }
        .map { File(it, "origin.jpg") }.filter { it.isFile }.map { Uri.fromFile(it) }

    fun localKey(uri: Uri): String? {
        if (uri.scheme == "file") {
            if(!uri.authority.isNullOrEmpty()||uri.query!=null||uri.fragment!=null)return null
            val f = File(uri.path ?: return null)
            val dir = f.parentFile ?: return null
            if(dir==File(context.cacheDir,"studio-source"))return StudioSource47.key(context.cacheDir,f)
            if (dir.parentFile != journal || !hex.matches(dir.name) || f.name != "origin.jpg" ||
                f.canonicalFile != File(File(journal.canonicalFile, dir.name), f.name)) return null
            return "journal:" + dir.name
        }
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return null
        val p = uri.pathSegments
        if (p.firstOrNull() !in setOf("external", "external_primary")) return null
        if (!(p.size == 4 && p[1] == "images" && p[2] == "media") &&
            !(p.size == 3 && p[1] in setOf("file", "downloads"))) return null
        val id = p.last().toLongOrNull()?.takeIf { it > 0L } ?: return null
        return "media:$id"
    }

    private fun stat(uri: Uri): Pair<Long, String>? {
        if (localKey(uri) == null) return null
        if (uri.scheme == "file") {
            val f = File(uri.path!!)
            return if (f.isFile) f.length() to f.name else null
        }
        val cols = arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.IS_PENDING)
        return context.contentResolver.query(uri, cols, null, null, null)?.use {
            if (it.moveToFirst() && it.getInt(2) == 0) it.getLong(0) to it.getString(1) else null
        }
    }

    fun sha(uri: Uri, checkpoint: () -> Unit = {}): String {
        val key=checkNotNull(localKey(uri)) { "仅支持本机相册及联机原片" }
        if(key.startsWith("studio:")){
            val sha=StudioSource47.digest(File(checkNotNull(uri.path)),checkpoint)
            check(sha==key.substringAfterLast(':')){"相机编辑原件已变化"}
            return sha
        }
        return checkNotNull(context.contentResolver.openInputStream(uri)) { "无法读取本地原片" }
            .use { shaOfStream47(it, checkpoint) }
    }

    @Synchronized private fun read(key: String): JSONObject? {
        val f = AtomicFile(File(root, key))
        if (!f.baseFile.isFile) return null
        return f.openRead().use {
            check(it.channel.size() in 1L..8192L) { "来源记录大小异常" }
            JSONObject(it.readBytes().decodeToString()).also { obj -> check(obj.getString("key") == key) }
        }
    }

    @Synchronized private fun write(key: String, obj: JSONObject) {
        check(root.isDirectory || root.mkdirs())
        val f = AtomicFile(File(root, key))
        val bytes = obj.put("key", key).toString().encodeToByteArray()
        require(bytes.size in 1..8192)
        val out = f.startWrite()
        try {
            out.write(bytes)
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
        check(f.readFully().contentEquals(bytes)) { "相机来源记录未写入" }
    }

    private fun jpgKey(uri: Uri) = "j-" + rawHash47(checkNotNull(localKey(uri)))
    // Pre-56 n- records lacked a local JPEG identity and could attach the wrong
    // RAW to a new import. Never use them to authorize an edit or deletion.
    // Leave old files untouched. An explicit USB recheck establishes the link.
    private fun rawKey(jpeg: Uri, stamp: StoredJpeg47): String {
        val src = stamp.source
        return "n56-" + rawHash47(jpgKey(jpeg) + ":" + stamp.localSha + ":" +
            src.body + ":" + fileFingerprint(src.jpeg) + ":" + src.cameraSha +
            (src.jpeg.captureProof158?.let { ":proof162:$it" } ?: ""))
    }

    private fun sameContent162(a:StoredJpeg47,b:StoredJpeg47):Boolean =
        a.localSha==b.localSha && a.localSize==b.localSize &&
        a.source.cameraSha==b.source.cameraSha && a.source.body==b.source.body &&
        fileFingerprint(a.source.jpeg)==fileFingerprint(b.source.jpeg)

    @Synchronized fun remember(uri: Uri, source: RawSource47, localSha: String = sha(uri)): StoredJpeg47 {
        val f = source.jpeg
        check(usableCardFile47(f) && f.format == CameraFileFormat.JPEG)
        val bytes = checkNotNull(stat(uri)) { "无法读取本地 JPEG" }.first
        require(bytes > 0 && hex.matches(localSha) && hex.matches(source.cameraSha) && hex.matches(source.body))
        val stamp=StoredJpeg47(source, localSha, bytes)
        // A replay is not authority to change an old link's identity. Preserve the exact
        // legacy key (and its NEF/edit association), never fill in missing evidence later.
        if(read(jpgKey(uri))?.optLong("localSize")==bytes) {
            val prior=this.source(uri)
            if(prior!=null && sameContent162(prior,stamp) &&
                !conflictingCapture159(prior.source.jpeg,f))return prior
        }
        val record=JSONObject().put("device", source.body).put("handle", f.handle)
            .put("name", f.fileName).put("code", f.formatCode).put("card", f.storageId)
            .put("time", f.captureTimeMillis).put("size", f.size).put("sha", source.cameraSha)
            .put("localSha", localSha).put("localSize", bytes)
        f.captureProof158?.let { proof ->
            record.put("proof162",proof).put("proofSeal162",rawHash47(rawKey(uri,stamp)+":"+bytes))
        }
        write(jpgKey(uri),record)
        return stamp
    }

    fun source(uri: Uri): StoredJpeg47? {
        val j = read(jpgKey(uri)) ?: return null
        val f = CameraFile(j.getInt("handle"), j.getString("name"), j.getLong("size"), j.getInt("code"),
            j.getInt("card"), CameraFileFormat.JPEG, captureTimeMillis = j.getLong("time"),
            captureProof158=if(j.has("proof162")) j.getString("proof162") else null)
        val src = RawSource47(j.getString("device"), f, j.getString("sha"))
        val size = j.getLong("localSize")
        val sha = j.getString("localSha")
        check(hex.matches(src.body) && hex.matches(src.cameraSha) && hex.matches(sha) && usableCardFile47(f))
        check(stat(uri)?.first == size) { "本地 JPEG 已变更或移除" }
        val stamp=StoredJpeg47(src,sha,size)
        if(j.has("proof162") || j.has("proofSeal162")) {
            check(!f.captureProof158.isNullOrBlank() &&
                j.getString("proofSeal162")==rawHash47(rawKey(uri,stamp)+":"+size)) { "原件拍摄凭据有误" }
        }
        return stamp
    }

    fun existingNef47(uri: Uri, expected: Long): Boolean = runCatching {
        val row = stat(uri)
        row != null && row.first == expected && row.second.endsWith(".nef", true)
    }.getOrDefault(false)

    fun rememberNef(jpeg: Uri, stamp: StoredJpeg47, nef: StoredNef47, camera: CameraFile? = null) {
        check(nef.uri.scheme == "content" && localKey(nef.uri) != null && hex.matches(nef.sha))
        val record = JSONObject().put("uri", nef.uri.toString()).put("size", nef.size)
            .put("name", nef.name).put("sha", nef.sha)
        if (camera != null && usableCardFile47(camera) && camera.format == CameraFileFormat.RAW &&
            camera.storageId == stamp.source.jpeg.storageId && camera.fileName == nef.name && camera.size == nef.size) {
            record.put("object83",rawHash47(fileFingerprint(camera)))
        }
        write(rawKey(jpeg, stamp), record)
    }

    /** Never infer the missing card object from a local path or migrate pre-83 receipts by name. */
    fun editIdentity83(pair: RawPairReady47, stamp: StoredJpeg47): String? {
        val key = rawKey(pair.jpeg, stamp)
        val current = read(key) ?: return null
        val object83 = current.optString("object83")
        if (!hex.matches(object83) || current.getString("uri") != pair.raw.toString() ||
            current.getString("sha") != pair.rawSha256 || current.getString("name") != pair.rawName ||
            stamp.localSha != pair.jpegSha256 || pair.jpegName != stamp.source.jpeg.fileName) return null
        return rawHash47(listOf(key,stamp.localSize,object83,current.getLong("size"),pair.rawSha256).joinToString("|"))
    }

    private fun nef(jpeg: Uri, stamp: StoredJpeg47): StoredNef47? {
        val j = read(rawKey(jpeg, stamp)) ?: return null
        val uri = Uri.parse(j.getString("uri"))
        val expected = j.getLong("size")
        val sha = j.getString("sha")
        check(uri.scheme == "content" && hex.matches(sha))
        val (size, name) = stat(uri) ?: return null
        if (size != expected || !name.endsWith(".nef", true)) return null
        return StoredNef47(uri, sha, size, name)
    }

    // Remember a failed explicit open in this process, not a replacement
    // permission. The next tap still needs both card files and the original
    // RAW digest. Normal verification, including deletion, never opts in.
    private class Changed56(val raw: StoredNef47): IllegalStateException(
        "本地 RAW 内容已变化，已保留该文件。请连接原相机，再点下载 RAW 原片。")
    private val changed56=linkedMapOf<String,StoredNef47>()

    fun forDownload56(uri: Uri, jpeg: StoredJpeg47, checkpoint: () -> Unit): RawPairReady47? {
        return try { verify(uri,jpeg,checkpoint) }
        catch (e: Changed56) {
            val key=rawKey(uri,jpeg)
            synchronized(changed56) {
                val previous=changed56.put(key,e.raw)
                if(changed56.size>128)changed56.remove(changed56.keys.first())
                if(previous!=e.raw)throw e
            }
            null
        }
    }

    fun expectedRawSha56(uri: Uri, jpeg: StoredJpeg47): String? =
        read(rawKey(uri,jpeg))?.getString("sha")?.also { check(hex.matches(it)) }

    // Lightweight UI hint only. Never edit, delete or reuse a file based on this hint.
    fun status(uri: Uri): RawPairStatus47 {
        val jpeg = source(uri) ?: return RawPairStatus47(false)
        val raw = nef(uri, jpeg)?.takeUnless {
            synchronized(changed56) { changed56[rawKey(uri,jpeg)]==it }
        }
        return RawPairStatus47(true, raw?.uri, raw?.name)
    }

    fun verify(uri: Uri, jpeg: StoredJpeg47, checkpoint: () -> Unit): RawPairReady47? {
        check(jpeg.localSha == sha(uri, checkpoint)) { "本地 JPEG 内容已更换" }
        val raw = nef(uri, jpeg) ?: return null
        check(localKey(uri) != localKey(raw.uri)) { "原片关联已变化，请核对来源" }
        if(raw.sha!=sha(raw.uri,checkpoint))throw Changed56(raw)
        check(source(uri)?.let { sameContent162(it,jpeg) &&
            it.source.jpeg.captureProof158==jpeg.source.jpeg.captureProof158 }==true) { "本地 JPEG 来源已变化，请重新核对" }
        synchronized(changed56) { changed56.remove(rawKey(uri,jpeg)) }
        return RawPairReady47(uri, raw.uri, jpeg.localSha, raw.sha, jpeg.source.jpeg.fileName, raw.name, true)
    }
}
