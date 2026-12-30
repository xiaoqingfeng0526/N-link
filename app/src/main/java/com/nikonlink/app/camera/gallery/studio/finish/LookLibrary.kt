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
    val selection = MutableStateFlow(restored198())

    private fun restored198(): FolderSelection {
        val saved = prefs.all
        val id = saved["current"] as? String ?: return FolderSelection()
        val folder = folders.value.singleOrNull { it.id == id } ?: return FolderSelection()
        val key = saved["category"] as? String ?: return FolderSelection()
        return if (key in folder.groups) FolderSelection(id, key) else FolderSelection()
    }

    @Synchronized fun select(folder: LookFolder?, category: String? = null) {
        val id = folder?.id.orEmpty()
        if (folder != null && folders.value.none { it.id == id }) return
        val key = if (folder == null) "" else (category ?: prefs.all["last.$id"] as? String)
            ?.takeIf { it in folder.groups } ?: folder.groups.keys.first()
        prefs.edit().putString("current", id).putString("category", key).putString("last.$id", key).apply()
        selection.value = FolderSelection(id, key)
    }

    // Validate identity before contents. Neither half of an ambiguous key may
    // impersonate the user's selection, even when one member is unreadable.
    private fun duplicates198(rows: JSONArray, field: String): Set<String> {
        val seen = HashSet<String>()
        val duplicate = HashSet<String>()
        for (i in 0 until rows.length()) {
            val key = rows.optJSONObject(i)?.opt(field) as? String ?: continue
            if (!seen.add(key)) duplicate.add(key)
        }
        return duplicate
    }

    private fun read(): List<LookFolder> = runCatching {
        val all = JSONArray(prefs.getString("folders", "[]"))
        val conflictingIds = duplicates198(all, "id")
        (0 until all.length()).mapNotNull { i ->
            runCatching folderRow@{
                val folder = all.getJSONObject(i)
                val id = folder.opt("id") as? String ?: return@folderRow null
                val name = folder.opt("name") as? String ?: return@folderRow null
                if (id.isBlank() || id in conflictingIds) return@folderRow null
                val categories = folder.getJSONArray("groups")
                val conflictingKeys = duplicates198(categories, "key")
                val groups = linkedMapOf<String, List<StudioLook>>()
                for (j in 0 until categories.length()) {
                    val category = categories.optJSONObject(j) ?: continue
                    val key = category.opt("key") as? String ?: continue
                    // "" is the documented group of root-level files.
                    if (key in conflictingKeys) continue
                    val entries = category.optJSONArray("looks") ?: continue
                    if (entries.length() == 0) continue
                    val usable = (0 until entries.length()).mapNotNull { k ->
                        try {
                            val item = entries.getJSONObject(k)
                            StudioLook(item.getString("name"), FinishJson.readColorLayer(item.getJSONObject("color")))
                        } catch (_: Exception) { null }
                    }
                    if (usable.isNotEmpty()) groups[key] = usable
                }
                if (groups.isEmpty()) null else LookFolder(id, name, groups)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    // Reading hides unusable rows. Re-serializing that projection on an unrelated
    // import or removal would silently erase the hidden rows and their metadata.
    private fun replaceFolder197(id: String, replacement: LookFolder?): Boolean {
        val previous = try { JSONArray(prefs.getString("folders", "[]")) }
        catch (_: Exception) { return false }
        if (id in duplicates198(previous, "id")) return false
        val all = JSONArray()
        replacement?.let { folder ->
            val categories = JSONArray()
            folder.groups.forEach { (key, entries) ->
                val looks = JSONArray()
                entries.forEach { item -> looks.put(JSONObject().put("name", item.name)
                    .put("color", FinishJson.toJson(item.color))) }
                categories.put(JSONObject().put("key", key).put("looks", looks))
            }
            all.put(JSONObject().put("id", folder.id).put("name", folder.name).put("groups", categories))
        }
        for (i in 0 until previous.length()) {
            val row = previous.opt(i)
            if ((row as? JSONObject)?.opt("id") != id) all.put(row ?: JSONObject.NULL)
        }
        prefs.edit().putString("folders", all.toString()).apply()
        folders.value = read()
        return true
    }

    @Synchronized fun remove(folder: LookFolder) {
        if (!replaceFolder197(folder.id, null)) return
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
        check(replaceFolder197(item.id, item)) { "无法读取已有风格目录，未覆盖原记录" }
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
