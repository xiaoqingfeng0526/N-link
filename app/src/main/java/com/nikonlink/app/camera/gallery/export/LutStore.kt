package com.nikonlink.app.camera.gallery.export

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * 处理页默认 LUT 的缓存，以及处理与分享共用的 .cube 文件读取。
 */
object LutStore {

    /** 缓存文件上限：超过 5MB 的 .cube 基本都是 65³ 以上，手机端套用会卡到不可用 */
    const val MAX_BYTES = 5 * 1024 * 1024

    private const val DIR = "luts"
    private const val FILE = "active.cube"

    /** 已导入 LUT 的缓存文件（可能不存在） */
    fun activeFile(filesDir: File): File = File(File(filesDir, DIR), FILE)

    fun hasActive(filesDir: File): Boolean = activeFile(filesDir).isFile

    /**
     * 从 SAF 拿到的 uri 读入并解析，成功后写进缓存。
     *
     * 返回解析出的 LUT 与显示名（取 uri 末段）；解析失败抛异常，由调用方给用户提示——
     * 这里不吞异常，否则「导入成功但没生效」更难查。
     */
    fun import(context: Context, filesDir: File, uri: Uri): Imported {
        val (text, imported) = readSource(context, uri)
        val target = activeFile(filesDir)
        target.parentFile?.mkdirs()
        target.writeText(text)
        return imported
    }

    fun read(context: Context, uri: Uri): Imported = readSource(context, uri).second

    private fun readSource(context: Context, uri: Uri): Pair<String, Imported> {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            input.bufferedReader().use { it.readText() }
        } ?: error("无法读取文件")
        require(text.length <= MAX_BYTES) { "文件超过 5MB" }
        val parsed = CubeLut.parse(text) ?: error("不是有效的 .cube 3D LUT")
        val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "已导入 LUT"
        return text to Imported(parsed, name)
    }

    /** 把缓存里的 LUT 读回来；没有缓存或解析失败都返回 null（回退到「不加 LUT」） */
    fun load(filesDir: File): CubeLut? {
        val f = activeFile(filesDir)
        if (!f.isFile) return null
        return runCatching { CubeLut.parse(f.readText()) }.getOrNull()
    }

    /** 清掉缓存文件；偏好项里的显示名由调用方一并清（两处状态必须同进同退） */
    fun clear(filesDir: File) {
        activeFile(filesDir).delete()
    }

    data class Imported(val lut: CubeLut, val name: String)
}
