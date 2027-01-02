package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import com.nikonlink.app.camera.gallery.export.CubeLut
import com.nikonlink.app.camera.gallery.export.Np3Parser
import com.nikonlink.app.camera.gallery.export.Np3Stripper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Presets reference local imports by content digest. Never trust a JSON path or external URI. */
class FinishFiles(private val context: Context, private val assets: File) {
    private val fonts = context.getSharedPreferences("studio-fonts", Context.MODE_PRIVATE)
    fun fonts() = fonts.all.mapValues { it.value.toString() }
    fun rename(id: String, name: String) {
        require(name.isNotBlank())
        fonts.edit().putString(id, name.trim().take(60)).apply()
    }
    fun deleteFont(id: String) {
        require(id.endsWith(".font"))
        val file = assets.asset(id)
        check(!file.exists() || file.delete()) { "字体删除失败" }
        fonts.edit().remove(id).apply()
    }

    fun name(uri: Uri) = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "照片.jpg"

    private fun read(uri: Uri, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        checkNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
            val buffer = ByteArray(16384)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                require(out.size() + n <= limit) { "文件过大，上限 ${limit / 1024} KB" }
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun cache(bytes: ByteArray, kind: String): File {
        assets.mkdirs()
        val dest = assets.asset(FinishJson.sha256(bytes) + "." + kind)
        // A previous import can leave a damaged private copy. Re-importing the
        // original must repair it, without unlinking a file in use by an export.
        val matches = dest.isFile && dest.length() == bytes.size.toLong() &&
            dest.inputStream().use { input ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
                digest.digest().joinToString("") { "%02x".format(it) } == dest.nameWithoutExtension
            }
        if (!matches) {
            val temp = File.createTempFile("import", ".tmp", assets)
            try {
                temp.writeBytes(bytes)
                Files.move(temp.toPath(), dest.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally { temp.delete() }
        }
        return dest
    }

    fun color(uri: Uri, np3: Boolean): ColorLayer {
        val bytes = read(uri, if (np3) Np3Parser.LIMIT else 5 shl 20)
        if (np3) {
            val recipe = Np3Parser.parse(bytes)
            val file = cache(bytes, "np3")
            return ColorLayer(ColorSource.NP3, np3 = Np3Ref(file.path, file.nameWithoutExtension,
                recipe.name.ifBlank { name(uri) }, recipe.curve != null))
        }
        requireNotNull(CubeLut.parse(bytes.decodeToString())) { "无效的 3D LUT" }
        val file = cache(bytes, "cube")
        return ColorLayer(ColorSource.CUBE, cubePath = file.path, cubeSha256 = file.nameWithoutExtension)
    }

    private fun np3Bytes(ref: Np3Ref): ByteArray {
        val file = assets.asset(ref.sha256 + ".np3")
        require(file.length() in 12L..Np3Parser.LIMIT.toLong()) { "请先导入对应的 NP3" }
        return file.readBytes().also { require(FinishJson.sha256(it) == ref.sha256) { "NP3 校验失败" } }
    }

    fun np3Info(ref: Np3Ref) = Np3Parser.parse(np3Bytes(ref))

    fun exportParameters(uri: Uri, ref: Np3Ref): Int {
        val data = Np3Stripper.stripCurve(np3Bytes(ref))
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
        return data.size
    }

    fun stamp(uri: Uri): String {
        val bytes = read(uri, 8 shl 20)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        require(opts.outWidth > 0 && opts.outHeight > 0) { "无法读取印章图片" }
        return cache(bytes, "stamp").name
    }

    fun font(uri: Uri): String {
        val file = cache(read(uri, 24 shl 20), "font")
        requireNotNull(Typeface.Builder(file).build()) { "无法读取字体，请选 TTF 或 OTF 文件" }
        rename(file.name, name(uri))
        return file.name
    }

    // A device-local lookup token or a resolved face assignment is never a portable preset.
    private fun FinishRecipe.withoutPeople282():FinishRecipe {
        if(peopleRevision282==null && color.portrait?.personBound282!=true)return this
        return copy(peopleRevision282=null,color=color.copy(portrait=color.portrait?.takeUnless{it.personBound282}),
            meta=meta.copy(fingerprint=""))
    }

    fun export(uri: Uri, recipe: FinishRecipe) {
        val clean = recipe.withoutPeople282()
        val c = clean.color
        val portable = clean.copy(
            color = c.copy(cubePath = c.cubePath?.let { File(it).name }, np3 = c.np3?.copy(path = File(c.np3.path).name)),
            meta = clean.meta.copy(fingerprint = FinishJson.fingerprint(clean)),
        )
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
            it.write(FinishJson.toJson(portable).toString(2))
        }
    }

    fun import(uri: Uri, current: FinishRecipe, scope: RecipeScope): FinishRecipe =
        resolve(JSONObject(read(uri, 512 shl 10).decodeToString()), current, scope)

    internal fun resolve(obj: JSONObject, current: FinishRecipe, scope: RecipeScope): FinishRecipe {
        val merged = FinishJson.fromJson(obj).withoutPeople282().applyTo(current, scope)
        merged.layout.frameSpec(merged.marks.exifPlate)
        if (scope == RecipeScope.ALL || scope == RecipeScope.MARKS_ONLY || scope == RecipeScope.STAMP_ONLY) {
            merged.marks.stamp?.let {
                require(it.imageUri.endsWith(".stamp") && assets.asset(it.imageUri).isFile) { "请先导入该印章" }
            }
        }
        if (scope != RecipeScope.ALL && scope != RecipeScope.COLOR_ONLY) return merged
        val c = merged.color
        val resolved = when (c.source) {
            ColorSource.CUBE -> {
                val file = assets.asset(c.cubeSha256 + ".cube")
                require(file.isFile) { "请先导入配方对应的 LUT" }
                // Resolve the bytes now, including on a warm preview cache hit.
                c.copy(cubePath = file.path, np3 = null).also { ColorPipeline.readCube(it) }
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(c.np3)
                val file = assets.asset(ref.sha256 + ".np3")
                val info = np3Info(ref)
                c.copy(np3 = ref.copy(path = file.path, hasCurve = info.curve != null), cubePath = null)
            }
            else -> c.copy(np3 = null, cubePath = null)
        }
        return merged.copy(color = resolved)
    }
}
