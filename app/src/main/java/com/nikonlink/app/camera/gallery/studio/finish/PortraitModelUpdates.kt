package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.nlink.portrait.OrtOps

/** Manual checks only. An upstream listing is advisory, never an install manifest. */
internal class PortraitModelUpdates internal constructor(
    private val directory: File,
    private val pins: List<Pin>,
    private val receive: (String, (InputStream) -> Unit) -> Unit = ::getHttps
) {
    constructor(context: Context) : this(PortraitHost.root(context.applicationContext), current257())

    internal data class Pin(
        val id: String, val upstream: String, val bytes: Long, val hash: String,
        val revision: String = BASE, val upgradesFrom: Set<String> = emptySet()
    ) {
        init {
            require(id.matches(Regex("[a-z0-9_]+")) && upstream.matches(Regex("[a-z0-9_]+")))
            require(hash.matches(SHA) && revision.matches(COMMIT) && bytes > 0)
        }
        val source get() = if(revision == CURRENT257)
            "https://huggingface.co/$REPO/resolve/$revision/models/retouch/$upstream.onnx"
        else "https://huggingface.co/$REPO/resolve/$revision/ml/exports/retouch/$id.onnx"
    }

    enum class Local { CURRENT, MISSING, UPDATE, UNRECOGNIZED }
    enum class Upstream { SAME, CHANGED, NOT_LISTED, UNAVAILABLE }
    data class Item(
        val id: String, val local: Local, val upstream: Upstream,
        val installedSha: String?, val targetSha: String, val targetBytes: Long, val upstreamSha: String?
    )
    data class Report(val revision: String?, val items: List<Item>, val checkError: String?) {
        val updates get() = items.filter { it.local == Local.UPDATE }
        val bytes get() = updates.sumOf { it.targetBytes }
    }
    data class Result(val applied: List<String>, val failures: Map<String, String>)

    private fun path(pin: Pin) = File(directory, pin.id + ".onnx")

    private fun inspect(pin: Pin, remote: Map<String, String>?): Item {
        val file = path(pin)
        val actual = if (file.exists()) file.inputStream().use(VerifiedModelFile::digest) else null
        val state = when (actual) {
            null -> Local.MISSING
            pin.hash -> Local.CURRENT
            in pin.upgradesFrom -> Local.UPDATE
            else -> Local.UNRECOGNIZED
        }
        val latest = remote?.get("models/retouch/${pin.upstream}.onnx")
            ?: remote?.get("ml/exports/retouch/${pin.id}.onnx")
        val status = when {
            remote == null -> Upstream.UNAVAILABLE
            latest == null -> Upstream.NOT_LISTED
            latest == pin.hash -> Upstream.SAME
            else -> Upstream.CHANGED
        }
        return Item(pin.id, state, status, actual, pin.hash, pin.bytes, latest)
    }

    suspend fun checkUpdates(): Report = withContext(Dispatchers.IO) {
        var error: String? = null
        val index = try {
            var listing: Pair<String, Map<String,String>>? = null
            receive(INDEX) { listing = parse(it) }
            checkNotNull(listing)
        } catch (e: Exception) {
            if (e is java.util.concurrent.CancellationException) throw e
            ensureActive()
            error = e.message ?: "无法读取上游模型清单"
            null
        }
        val items = pins.map { ensureActive(); inspect(it, index?.second) }
        Report(index?.first, items, error)
    }

    /** Missing or intentionally removed models require an explicit separate selection. */
    suspend fun updateCompatible(report: Report, progress: (String, Long, Long) -> Unit = { _,_,_ -> }) =
        applySelection(report.updates, Local.UPDATE, progress)

    suspend fun installMissing(report: Report, ids: Set<String>, progress: (String, Long, Long) -> Unit = { _,_,_ -> }): Result {
        val selected = report.items.filter { it.id in ids && it.local == Local.MISSING }
        require(selected.size == ids.size)
        return applySelection(selected, Local.MISSING, progress)
    }

    private suspend fun applySelection(items: List<Item>, expected: Local, progress: (String, Long, Long) -> Unit): Result =
        withContext(Dispatchers.IO) {
            installs.withLock {
                val scope = currentCoroutineContext()
                val done = mutableListOf<String>()
                val failures = linkedMapOf<String,String>()
                for (item in items) {
                    scope.ensureActive()
                    try {
                        val pin = pins.single { it.id == item.id }
                        val epoch = PortraitHost.exportModelGeneration12()
                        val before = inspect(pin, null)
                        check(before.local == expected && before.installedSha == item.installedSha &&
                            before.targetSha == item.targetSha && before.targetBytes == item.targetBytes) { "模型已变更，请重新检查" }
                        val file = path(pin)
                        var committed = false
                        receive(pin.source) { stream ->
                            VerifiedModelFile.install(file, pin.bytes, pin.hash, stream, { scope.ensureActive() },
                                { progress(pin.id, it, pin.bytes) }, commit = { activate ->
                                    // Archive only a known older revision. Never hold the engine lock over I/O.
                                    before.installedSha?.let { sha ->
                                        val old = File(directory, "retained/${pin.id}-$sha.onnx")
                                        file.inputStream().use { raw ->
                                            VerifiedModelFile.install(old, file.length(), sha, raw, { scope.ensureActive() }, {})
                                        }
                                    }
                                    PortraitHost.withModelMutation12 {
                                        scope.ensureActive()
                                        check(PortraitHost.exportModelGeneration12() == epoch) { "下载期间模型已更改，请重新检查" }
                                        activate()
                                        committed = true
                                        PortraitHost.modelFilesChanged()
                                    }
                                })
                        }
                        check(committed)
                        done += item.id
                    } catch (e: Exception) {
                        if (e is java.util.concurrent.CancellationException) throw e
                        scope.ensureActive()
                        failures[item.id] = e.message ?: "模型更新失败"
                    }
                }
                Result(done, failures)
            }
        }

    companion object {
        private const val REPO = "chocotan2026/pixelmaster"
        private const val BASE = "d5d755bdb0d8986767365370ca9313b7c2d5292d"
        private const val INDEX = "https://huggingface.co/api/models/$REPO?blobs=true"
        private val COMMIT = Regex("[a-f0-9]{40}")
        private val SHA = Regex("[a-f0-9]{64}")
        private val installs = Mutex()

        private const val CURRENT257 = "6dd21f4312b677545e42dab4e2d396c8f03971c7"
        // Changed input/output contracts always get a separate local ID.
        internal fun current257(): List<Pin> {
            fun pin(id: String, name: String, size: Long) =
                Pin(id, name, size, OrtOps.HASH[OrtOps.id(id)], CURRENT257)
            return listOf(
                pin("face_textured_smooth", "face_textured_smooth", 11433147),
                pin("neutral_gray", "face_neutral_gray", 4944347),
                pin("face_skin_affine187", "face_skin_unify", 10563620),
                pin("face_wrinkles", "face_wrinkles", 18981583),
                pin("face_blemish", "face_blemish", 17491899),
                pin("body_skin_affine257", "body_skin_unify", 22827807)
            )
        }

        // Only add an upgrade edge after validating the adapter and old recipe replay.
        internal fun approved(): List<Pin> {
            fun pin(id: String, name: String, size: Long) = Pin(id, name, size, OrtOps.HASH[OrtOps.id(id)])
            return listOf(
                pin("textured", "face_textured_smooth", 4944347),
                pin("neutral_gray", "face_neutral_gray", 4944347),
                pin("face_skin_unify", "face_skin_unify", 4944347),
                pin("wrinkles_v2", "face_wrinkles", 24753859),
                pin("blemish_multihead", "face_blemish", 13853901),
                pin("body_skin_unify", "body_skin_unify", 6325470)
            )
        }

        private fun parse(input: InputStream): Pair<String, Map<String,String>> {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= 1024 * 1024) { "上游清单超出大小限制" }
                out.write(buffer, 0, n)
            }
            val json = JSONObject(out.toString("UTF-8"))
            val rev = json.getString("sha")
            require(json.getString("id") == REPO && COMMIT.matches(rev)) { "上游模型仓库或版本不匹配" }
            val rows = json.getJSONArray("siblings")
            val map = mutableMapOf<String,String>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val path = row.getString("rfilename")
                if (!path.endsWith(".onnx") || !(path.startsWith("models/retouch/") || path.startsWith("ml/exports/retouch/"))) continue
                val sha = row.getJSONObject("lfs").getString("sha256")
                require(SHA.matches(sha) && map.put(path, sha) == null) { "上游模型记录无效" }
            }
            return rev to map
        }

        private fun getHttps(start: String, use: (InputStream) -> Unit) {
            var url = URL(start)
            repeat(5) {
                check(url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
                    (url.host == "huggingface.co" || url.host.endsWith(".hf.co"))) { "模型来源不可用" }
                val c = (url.openConnection() as HttpsURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 20000
                    useCaches = false
                    instanceFollowRedirects = false
                    setRequestProperty("Accept-Encoding", "identity")
                }
                try {
                    when (val status = c.responseCode) {
                        200 -> { c.inputStream.use(use); return }
                        301,302,303,307,308 -> url = URL(url, checkNotNull(c.getHeaderField("Location")))
                        else -> error("模型发布端返回 HTTP $status")
                    }
                } finally { c.disconnect() }
            }
            error("模型发布端重定向过多")
        }
    }
}
