package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Repair a missing digest only for a historical FinishFiles.cache content address.
 * Never repoint a ticket by display name, current folder selection or newly read bytes.
 * Only the in-memory render request is changed. The reader also checks bytes at use. */
internal object LookProof177 {
    private val id = Regex("[a-f0-9]{64}")
    private const val NEED = "出片缺少可信的原滤镜记录，请重新导入并选择原配方。"
    private const val LOST = "原滤镜缺失或内容变化，请重新导入原文件后重试。"

    fun bind(recipe: FinishRecipe, filesDir: File, check: () -> Unit = {}): FinishRecipe {
        val c = recipe.color
        val path: String
        val ext: String
        when (c.source) {
            ColorSource.CUBE -> {
                if (c.cubeSha256.isNotEmpty()) return recipe
                path = requireNotNull(c.cubePath) { NEED }
                ext = "cube"
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(c.np3) { NEED }
                if (ref.sha256.isNotEmpty()) return recipe
                path = ref.path
                ext = "np3"
            }
            else -> return recipe
        }
        check()
        val root = File(filesDir, "finish-assets")
        val file = File(path)
        val digest = file.nameWithoutExtension
        require(root.isAbsolute && id.matches(digest) && path == File(root, "$digest.$ext").path &&
            !Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(file.toPath()) &&
            file.canonicalFile.parentFile == root.canonicalFile) { NEED }
        val maxSize = if (ext == "cube") 5L shl 20 else 65536L
        require(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() in 1..maxSize) { LOST }
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                check()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= maxSize) { LOST }
                hash.update(buffer, 0, n)
            }
        }
        check()
        require(PublicationSeal12.toHex(hash.digest()) == digest) { LOST }
        return recipe.copy(color = if (ext == "cube") c.copy(cubeSha256 = digest)
            else c.copy(np3 = requireNotNull(c.np3).copy(sha256 = digest)))
    }
}
