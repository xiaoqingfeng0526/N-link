package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class LookFolder(
    val id: String, val name: String,
    val groups: Map<String, List<StudioLook>>,
) {
    val count get() = groups.values.sumOf { it.size }
}

internal data class FolderSelection(val id: String = "", val category: String = "")

/** Import a snapshot through the system picker. Previews use private, hash-addressed
 * assets, so they continue to work offline without ongoing access to the tree. */
internal class LookLibrary(context: Context, private val files: FinishFiles) {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("look-library", Context.MODE_PRIVATE)
    val folders = MutableStateFlow(read())
    val selection = MutableStateFlow(FolderSelection(prefs.getString("current", "").orEmpty(),
        prefs.getString("category", "").orEmpty()))

    @Synchronized fun select(folder: LookFolder?, category: String? = null) {
        val id = folder?.id.orEmpty()
        val key = if (folder == null) "" else (category ?: prefs.getString("last.$id", null))
            ?.takeIf { it in folder.groups } ?: folder.groups.keys.first()
        prefs.edit().putString("current", id).putString("category", key).putString("last.$id", key).apply()
        selection.value = FolderSelection(id, key)
    }

    private fun read(): List<LookFolder> = runCatching {
        val all = JSONArray(prefs.getString("folders", "[]"))
        (0 until all.length()).mapNotNull { i ->
            runCatching {
                val folder = all.getJSONObject(i)
                val categories = folder.getJSONArray("groups")
                val groups = linkedMapOf<String, List<StudioLook>>()
                for (j in 0 until categories.length()) {
                    val category = categories.getJSONObject(j)
                    val entries = category.getJSONArray("looks")
                    if (entries.length() == 0) continue
                    groups[category.getString("key")] = (0 until entries.length()).map { k ->
                        val item = entries.getJSONObject(k)
                        StudioLook(item.getString("name"), FinishJson.readColorLayer(item.getJSONObject("color")))
                    }
                }
                if (groups.isEmpty()) null else LookFolder(folder.getString("id"), folder.getString("name"), groups)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<LookFolder>) {
        val all = JSONArray()
        list.forEach { folder ->
            val categories = JSONArray()
            folder.groups.forEach { (key, entries) ->
                val looks = JSONArray()
                entries.forEach { item -> looks.put(JSONObject().put("name", item.name)
                    .put("color", FinishJson.toJson(item.color))) }
                categories.put(JSONObject().put("key", key).put("looks", looks))
            }
            all.put(JSONObject().put("id", folder.id).put("name", folder.name).put("groups", categories))
        }
        prefs.edit().putString("folders", all.toString()).apply()
        folders.value = list
    }

    @Synchronized fun remove(folder: LookFolder) {
        save(folders.value.filterNot { it.id == folder.id })
        if (selection.value.id == folder.id) select(null)
        prefs.edit().remove("last." + folder.id).apply()
    }

    @Synchronized private fun put(folder: LookFolder) {
        val others = folders.value.filterNot { it.id == folder.id }
        val names = others.map { it.name }.toSet()
        var label = folder.name
        var n = 2
        while (label in names) label = "${folder.name} (${n++})"
        val item = folder.copy(name = label)
        save(listOf(item) + others)
        select(item)
    }

    suspend fun importTree(tree: Uri, progress: (Int) -> Unit): String {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, root)
        val title = files.name(rootUri).ifBlank { "我的风格" }
        val id = FinishJson.sha256(tree.toString().toByteArray())
        val queue = ArrayDeque<Pair<String, String>>()
        val visited = hashSetOf<String>()
        val groups = linkedMapOf<String, MutableList<StudioLook>>()
        var skipped = 0
        var count = 0
        val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        queue.add(root to "")
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (parent, path) = queue.removeFirst()
            if (!visited.add(parent)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val cursor = requireNotNull(resolver.query(children, projection, null, null, null)) { "无法读取文件夹" }
            cursor.use {
                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val child = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    if (it.getString(2) == Document.MIME_TYPE_DIR) {
                        queue.add(child to if (path.isEmpty()) name else "$path / $name")
                        continue
                    }
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext != "np3" && ext != "cube") continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child)
                    val color = try { files.color(uri, ext == "np3") }
                    catch (e: java.util.concurrent.CancellationException) { throw e }
                    catch (e: java.io.IOException) {
                        if (e.message?.contains("ENOSPC") == true) error("手机存储空间不足，请清理后再导入")
                        skipped++
                        continue
                    }
                    catch (_: Exception) { skipped++; continue }
                    groups.getOrPut(path) { mutableListOf() }.add(StudioLook(name.substringBeforeLast('.'), color))
                    progress(++count)
                }
            }
        }
        require(count > 0) { "未找到可用的 NP3 或 CUBE 文件，已跳过 $skipped 个无效文件" }
        val sorted = groups.toSortedMap().mapValues { (_, v) -> v.sortedBy { it.name.lowercase() } }
        currentCoroutineContext().ensureActive()
        put(LookFolder(id, title, sorted))
        return "已导入 ${groups.size} 类 · $count 款" + if (skipped > 0) "，跳过 $skipped 个无效文件" else ""
    }
}
