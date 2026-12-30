package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Immutable first capture, independent of the mutable Room edit and queue.
 * Call on an I/O dispatcher. Pass the canonical StudioPhoto.source and the verified
 * whole-file SHA-256, never an alias guessed from a filename or an output digest.
 * RAW continuation receives an already projected recipe for the verified pair.
 */
internal class CaptureRecipe256(private val storage: File, private val files: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "capture-recipe256"), context.filesDir)

    private companion object {
        val writers = Any()
        val hex = Regex("[a-f0-9]{64}")
        val record = Regex("[a-f0-9]{64}[.](auto|raw)")
        const val LIMIT = 1536 * 1024
        const val INVALID = "拍摄配方记录已损坏或来源不一致，未恢复调整。"
        const val MISSING = "拍摄时使用的素材缺失或已变化，请重新导入原文件。"
    }

    private fun key(source: String): String {
        require(source.isNotBlank()) { INVALID }
        return FinishJson.sha256(source.encodeToByteArray(throwOnInvalidSequence = true))
    }

    private fun folder(source: String) = File(storage, key(source)).also {
        require(!Files.isSymbolicLink(storage.toPath()) && !Files.isSymbolicLink(it.toPath())) { INVALID }
    }

    /** Menu hint only. A different image may now occupy the same URI. */
    fun has(source: String): Boolean {
        if (source.isBlank()) return false
        val dir = folder(source).toPath()
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false
        return Files.newDirectoryStream(dir).use { entries ->
            entries.any { record.matches(it.fileName.toString()) && Files.isRegularFile(it, NOFOLLOW_LINKS) }
        }
    }

    private fun pair(source: String, sha: String, jpegSource: String, jpegSha: String): String {
        require(source != jpegSource && sha != jpegSha && hex.matches(jpegSha)) { INVALID }
        return key(jpegSource) + "." + jpegSha
    }

    fun remember(source: String, sha: String, recipe: FinishRecipe): FinishRecipe =
        put(source, sha, recipe, null)

    fun rememberRaw(source: String, sha: String, recipe: FinishRecipe, jpegSource: String, jpegSha: String): FinishRecipe =
        put(source, sha, recipe, pair(source, sha, jpegSource, jpegSha))

    fun read(source: String, sha: String): FinishRecipe? {
        val dir = folder(source)
        return (load(dir, sha, false) ?: load(dir, sha, true))?.let { resolve(it.value) }
    }

    fun readRaw(source: String, sha: String, jpegSource: String, jpegSha: String): FinishRecipe? {
        val donor = pair(source, sha, jpegSource, jpegSha)
        return load(folder(source), sha, true)?.takeIf { it.donor == donor }?.let { resolve(it.value) }
    }

    private class Stored(val donor: String?, val value: FinishRecipe)

    private fun path(dir: File, sha: String, fromJpeg: Boolean): File {
        require(hex.matches(sha)) { INVALID }
        return File(dir, sha + if (fromJpeg) ".raw" else ".auto")
    }

    // Bind both identities and the slot to the serialized bytes, including recipe metadata.
    // A torn or misplaced entry is never a cache miss and therefore cannot be overwritten.
    private fun load(dir: File, sha: String, fromJpeg: Boolean): Stored? {
        val file = path(dir, sha, fromJpeg).toPath()
        if (Files.notExists(file, NOFOLLOW_LINKS)) return null
        check(Files.isRegularFile(file, NOFOLLOW_LINKS)) { INVALID }
        val size = Files.size(file)
        check(size in 1L..(LIMIT + 512).toLong()) { INVALID }
        val bytes = ByteArray(size.toInt())
        Files.newInputStream(file, NOFOLLOW_LINKS).use {
            java.io.DataInputStream(it).readFully(bytes)
            check(it.read() == -1) { INVALID }
        }
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        check(text.length > 65 && text[64] == '\n') { INVALID }
        val body = text.substring(65)
        check(FinishJson.sha256(body.encodeToByteArray()) == text.substring(0, 64)) { INVALID }
        val fields = body.split('\n', limit = 5)
        check(fields.size == 5 && fields[0] == "NLC1" && fields[1] == dir.name && fields[2] == sha) { INVALID }
        val donor = fields[3].takeUnless { it == "-" }
        check((donor != null) == fromJpeg) { INVALID }
        if (donor != null) {
            val ids = donor.split('.')
            check(ids.size == 2 && ids.all(hex::matches) && ids[0] != dir.name && ids[1] != sha) { INVALID }
        }
        return Stored(donor, FinishJson.fromJson(JSONObject(fields[4])).also { validateBinding(it, sha) })
    }

    // File lock covers separate app processes. Serialize local callers first to avoid
    // OverlappingFileLockException. Readers see only the complete immutable file.
    private fun put(source: String, sha: String, recipe: FinishRecipe, donor: String?): FinishRecipe {
        val dir = folder(source)
        val dest = path(dir, sha, donor != null)
        return synchronized(writers) {
            check(storage.mkdirs() || Files.isDirectory(storage.toPath(), NOFOLLOW_LINKS)) { INVALID }
            FileChannel.open(File(storage, ".lock").toPath(), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
                channel.lock().use {
                    val old = load(dir, sha, donor != null)
                    if (old != null) {
                        check(old.donor == donor) { "此 RAW 已关联其他 JPEG，未覆盖拍摄配方。" }
                        return old.value
                    }
                    val json = FinishJson.toJson(recipe).toString()
                    require(json.encodeToByteArray(throwOnInvalidSequence = true).size <= LIMIT) { "拍摄配方超过安全大小。" }
                    val frozen = FinishJson.fromJson(JSONObject(json))
                    validateBinding(frozen, sha)
                    val body = listOf("NLC1", dir.name, sha, donor ?: "-", json).joinToString("\n").encodeToByteArray()
                    check(dir.mkdirs() || Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) { INVALID }
                    val tmp = File.createTempFile("capture", ".part", dir)
                    try {
                        FileOutputStream(tmp).use {
                            it.write((FinishJson.sha256(body) + "\n").encodeToByteArray())
                            it.write(body)
                            it.fd.sync()
                        }
                        Files.move(tmp.toPath(), dest.toPath(), ATOMIC_MOVE)
                    } finally {
                        tmp.delete()
                    }
                    frozen
                }
            }
        }
    }

    private fun validateBinding(recipe: FinishRecipe, sha: String) {
        val c = recipe.color
        c.portrait?.steps?.forEach { require(it.selectedSource.isEmpty() || it.selectedSource == sha) { INVALID } }
        c.skinGuard?.let { require(it.selectedSource.isEmpty() || it.selectedSource == sha) { INVALID } }
        c.reshape?.let {
            val state = ReshapeHistory48.decode(it)
            require(state.blocked || state.source == "auto" || state.source == sha) { INVALID }
        }
        c.staticBase?.takeIf { it.active && it.retainedRecord == null && it.scope == StaticBaseScope.SOURCE }
            ?.let { require(it.sourceDigest == sha) { INVALID } }
    }

    // Preserve the exact imported references and inline mask bytes. Do not fetch or
    // resurrect deleted assets. Validate only on restore, never on each burst admission.
    private fun resolve(saved: FinishRecipe): FinishRecipe {
        val value = LookProof177.bind(saved, files)
        val assets = File(files, "finish-assets")
        val c = value.color
        c.reshape?.let { require(!ReshapeHistory48.decode(it).blocked) { "原拍摄配方的塑形目标不可用，请在当前照片上重新选择。" } }
        fun verify(name: String, ext: String, limit: Long, expected: String = name.substringBeforeLast('.')) {
            require(hex.matches(expected) && name == "$expected.$ext") { MISSING }
            val path = File(assets, name).toPath()
            check(!Files.isSymbolicLink(assets.toPath()) && Files.isRegularFile(path, NOFOLLOW_LINKS) &&
                Files.size(path) in 1..limit) { MISSING }
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path, NOFOLLOW_LINKS).use {
                val buffer = ByteArray(32768)
                var bytes = 0L
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    bytes += n
                    check(bytes <= limit) { MISSING }
                    digest.update(buffer, 0, n)
                }
            }
            check(PublicationSeal12.toHex(digest.digest()) == expected) { MISSING }
        }
        if (c.source == ColorSource.CUBE) {
            val file = File(requireNotNull(c.cubePath) { MISSING })
            require(file.parentFile == assets) { MISSING }
            verify(file.name, "cube", 5L shl 20, c.cubeSha256)
        }
        if (c.source == ColorSource.NP3) {
            val ref = requireNotNull(c.np3) { MISSING }
            val file = File(ref.path)
            require(file.parentFile == assets) { MISSING }
            verify(file.name, "np3", 65536L, ref.sha256)
        }
        c.staticBase?.takeIf { it.active }?.let {
            StaticColorAssets.read(assets, it)
        }
        val marks = value.marks
        marks.stamp?.let { verify(it.imageUri, "stamp", 8L shl 20) }
        setOfNotNull(marks.signature?.fontId, marks.watermark?.fontId)
            .filter { it.endsWith(".font") }.forEach { verify(it, "font", 24L shl 20) }
        return value
    }
}
