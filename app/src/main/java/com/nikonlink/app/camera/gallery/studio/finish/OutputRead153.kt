package com.nikonlink.app.camera.gallery.studio.finish

import android.content.SharedPreferences
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.StringReader

/** Prototype. Never discard the distinction by mapping NeedsChoice to null/JPEG. */
internal sealed interface OutputRead153 {
    /** Only this case may request the historical no-key default. */
    object Absent: OutputRead153
    data class Configured(val output:ExportLayer): OutputRead153
    object NeedsChoice: OutputRead153

    companion object {
        private const val KEY = "studio_output"
        fun from(prefs:SharedPreferences):OutputRead153 {
            if (!prefs.contains(KEY)) return Absent
            val text=try { prefs.getString(KEY,null) } catch (_:ClassCastException) { return NeedsChoice }
            if (text.isNullOrBlank()) return NeedsChoice
            // Android JSONObject accepts trailing data and duplicate keys when used alone.
            return try {
                JsonReader(StringReader(text)).use { reader ->
                    reader.isLenient=false
                    reader.beginObject()
                    val names=hashSetOf<String>()
                    while (reader.hasNext()){
                        val key=reader.nextName()
                        if (!names.add(key)) return NeedsChoice
                        if (key=="format") {
                            if (reader.peek()!=JsonToken.STRING) return NeedsChoice
                            val f=reader.nextString()
                            if (f!="JPEG" && f!="PNG") return NeedsChoice
                        } else reader.skipValue()
                    }
                    reader.endObject()
                    if (reader.peek()!=JsonToken.END_DOCUMENT) return NeedsChoice
                }
                Configured(FinishJson.readExportLayer(JSONObject(text)))
            } catch (_:Exception) {
                NeedsChoice
            }
        }
    }
}
