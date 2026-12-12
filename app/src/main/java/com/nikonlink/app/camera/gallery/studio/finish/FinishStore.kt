package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.LutStore
import com.nikonlink.app.shared.common.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

data class FinishStatus(
    val queued: Int = 0, val processing: String = "", val summary: String = "",
    val failure: String = "", val warning: String = "",
)

@Singleton
class FinishStore @Inject constructor(
    @ApplicationContext val context: Context,
    val settings: AppSettings,
) : FinishPipeline.Listener {
    val io = FinishIo(context)
    val files = FinishFiles(context, io.assets)
    internal val library by lazy { LookLibrary(context, files) }
    private val prefs = context.getSharedPreferences("studio", Context.MODE_PRIVATE)
    val recipe = MutableStateFlow(load())
    val looks = MutableStateFlow(readLooks())

    private fun readLooks(): List<StudioLook> = runCatching {
        val records = org.json.JSONArray(prefs.getString("looks", "[]"))
        (0 until records.length()).mapNotNull { i ->
            runCatching {
                val entry = records.getJSONObject(i)
                StudioLook(entry.getString("name"), FinishJson.readColorLayer(entry.getJSONObject("color")))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun updateLook(previous: StudioLook?, replacement: StudioLook?) {
        val list = looks.value.toMutableList()
        if (previous != null) list.remove(previous)
        if (replacement != null) list.add(0, replacement)
        val json = org.json.JSONArray()
        list.forEach { item ->
            json.put(JSONObject().put("name", item.name).put("color", FinishJson.toJson(item.color)))
        }
        prefs.edit().putString("looks", json.toString()).apply()
        looks.value = list
    }
    val status = MutableStateFlow(FinishStatus(
        summary = prefs.getString("summary", "").orEmpty(), failure = prefs.getString("failure", "").orEmpty(),
    ))
    val pipeline = FinishPipeline(context, { recipe.value }, { settings.autoFinishEnabled }, { settings.includeNef },
        this, publish = io::publish)
    private val reasons = mutableMapOf<String, Int>()

    private fun load(): FinishRecipe {
        prefs.getString("recipe", null)?.let { json ->
            return runCatching { FinishJson.fromJson(JSONObject(json)) }.getOrElse {
                settings.autoFinishEnabled = false
                prefs.edit().putString("failure", it.message ?: "配方读取失败").apply()
                FinishRecipe()
            }
        }
        val lut = LutStore.activeFile(context.filesDir)
        return FinishRecipe(
            color = if (lut.isFile && settings.autoApplyLut)
                runCatching { files.color(Uri.fromFile(lut), false) }.getOrDefault(ColorLayer()) else ColorLayer(),
            layout = if (settings.autoApplyStyle) LayoutLayer(formatId = settings.exportStyle) else LayoutLayer(),
        )
    }

    fun save(value: FinishRecipe) {
        recipe.value = value
        prefs.edit().putString("recipe", FinishJson.toJson(value).toString()).apply()
    }

    override fun onQueued(total: Int) {
        status.update { it.copy(queued = total, warning = if (it.queued == 0 && total > 0) "" else it.warning) }
    }
    override fun onStarted(name: String) { status.update { it.copy(processing = name) } }
    override fun onWarning(message: String) { status.update { it.copy(warning = message) } }
    fun captureResult(message: String, failed: Boolean = false) {
        val error = if (failed) message else ""
        prefs.edit().putString("summary", message).putString("failure", error).apply()
        status.update { it.copy(summary = message, failure = error) }
    }
    override fun onFinished(name: String, outputUri: Uri) { status.update { it.copy(processing = "") } }
    override fun onSkipped(name: String, reason: FinishPipeline.SkipReason) {
        reasons[reason.label] = (reasons[reason.label] ?: 0) + 1
        if (reason == FinishPipeline.SkipReason.QUEUE_FULL) onWarning(reason.label)
    }
    override fun onFailed(name: String, error: Throwable) {
        val message = "$name · ${error.message ?: error.javaClass.simpleName}"
        prefs.edit().putString("failure", message).apply()
        status.update { it.copy(failure = message, processing = "") }
    }
    override fun onBatchDone(ok: Int, skipped: Int, failed: Int) {
        val now = System.currentTimeMillis()
        val why = reasons.entries.joinToString("、") { "${it.key} ${it.value}" }
        reasons.clear()
        if (!settings.autoFinishEnabled && ok + failed == 0 && why.startsWith("自动出片未开启")) return
        settings.lastProcessedAt = now
        settings.lastProcessedCount = ok
        val summary = listOf(DateFormat.getDateTimeInstance().format(Date(now)),
            "成功 $ok 张 / 跳过 $skipped 张 / 失败 $failed 张", why).filter { it.isNotBlank() }.joinToString("\n")
        prefs.edit().putString("summary", summary).apply()
        status.update { it.copy(processing = "", summary = summary) }
    }
}


data class StudioLook(val name: String, val color: ColorLayer)
