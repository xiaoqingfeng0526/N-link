package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import java.security.MessageDigest

object FinishJson {
    class UnsupportedVersionException(val found: Int) :
        Exception("不支持配方版本 $found，当前支持版本为 ${FinishRecipe.CURRENT_VERSION}")

    private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == optString(key) } ?: fallback

    private fun JSONObject.number(key: String, fallback: Float, min: Float, max: Float): Float =
        optDouble(key, fallback.toDouble()).toFloat().takeIf { it.isFinite() }?.coerceIn(min, max) ?: fallback

    private fun JSONObject.strings(): Map<String, String> =
        keys().asSequence().filter { opt(it) is String }.associateWith { getString(it) }

    fun fingerprint(recipe: FinishRecipe): String {
        val color = recipe.color
        val active = ColorLayer(source = color.source, adjust = color.adjust, crossModel = color.crossModel)
        val normalized = when (color.source) {
            ColorSource.NONE -> active
            ColorSource.BUILTIN -> active.copy(filter = color.filter, filterIntensity = color.filterIntensity)
            ColorSource.CUBE -> active.copy(cubePath = color.cubeSha256.ifBlank { color.cubePath })
            ColorSource.NP3 -> active.copy(
                np3 = color.np3?.let { it.copy(path = it.sha256.ifBlank { it.path }, displayName = "") },
                adjust = if (color.np3?.hasCurve == true) color.adjust.copy(brightness = 0f, contrast = 0f)
                    else color.adjust,
            )
        }
        val obj = toJson(recipe.copy(color = normalized))
        obj.remove("meta")
        obj.remove("version")
        return sha256(canonical(obj).toByteArray()).take(8)
    }

    private fun canonical(value: Any): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") {
            JSONObject.quote(it) + ":" + canonical(value.get(it))
        }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun toJson(value: FinishRecipe): JSONObject = JSONObject().apply {
        put("version", value.version)
        put("color", toJson(value.color))
        put("layout", toJson(value.layout))
        put("marks", toJson(value.marks))
        put("export", toJson(value.export))
        put("meta", toJson(value.meta))
    }

    fun fromJson(obj: JSONObject): FinishRecipe {
        val version = obj.optInt("version", 1)
        if (version != FinishRecipe.CURRENT_VERSION) throw UnsupportedVersionException(version)
        val defaults = FinishRecipe()
        return FinishRecipe(
            version = version,
            color = obj.optJSONObject("color")?.let(::readColorLayer) ?: defaults.color,
            layout = obj.optJSONObject("layout")?.let(::readLayoutLayer) ?: defaults.layout,
            marks = obj.optJSONObject("marks")?.let(::readMarksLayer) ?: defaults.marks,
            export = obj.optJSONObject("export")?.let(::readExportLayer) ?: defaults.export,
            meta = obj.optJSONObject("meta")?.let(::readRecipeMeta) ?: defaults.meta,
        )
    }

    fun toJson(value: RecipeMeta): JSONObject = JSONObject().apply {
        put("displayName", value.displayName)
        put("fingerprint", value.fingerprint)
        put("createdAt", value.createdAt)
    }

    fun readRecipeMeta(obj: JSONObject): RecipeMeta {
        val defaults = RecipeMeta()
        return RecipeMeta(
            displayName = obj.optString("displayName", defaults.displayName),
            fingerprint = obj.optString("fingerprint", defaults.fingerprint),
            createdAt = obj.optLong("createdAt", defaults.createdAt),
        )
    }

    fun toJson(value: ColorLayer): JSONObject = JSONObject().apply {
        put("source", value.source.name)
        put("filter", value.filter.name)
        put("filterIntensity", value.filterIntensity)
        put("np3", value.np3?.let { toJson(it) })
        put("cubePath", value.cubePath)
        put("cubeSha256", value.cubeSha256)
        put("crossModel", value.crossModel)
        put("adjust", toJson(value.adjust))
    }

    fun readColorLayer(obj: JSONObject): ColorLayer {
        val defaults = ColorLayer()
        return ColorLayer(
            source = obj.choice("source", defaults.source),
            filter = obj.choice("filter", defaults.filter),
            filterIntensity = obj.number("filterIntensity", defaults.filterIntensity, 0f, 1f),
            np3 = obj.optJSONObject("np3")?.let(::readNp3Ref),
            cubePath = obj.opt("cubePath") as? String,
            cubeSha256 = obj.optString("cubeSha256", defaults.cubeSha256),
            crossModel = obj.optBoolean("crossModel", defaults.crossModel),
            adjust = obj.optJSONObject("adjust")?.let(::readAdjust) ?: defaults.adjust,
        )
    }

    fun toJson(value: Adjust): JSONObject = JSONObject().apply {
        put("brightness", value.brightness)
        put("contrast", value.contrast)
        put("saturation", value.saturation)
    }

    fun readAdjust(obj: JSONObject): Adjust {
        val defaults = Adjust()
        return Adjust(
            brightness = obj.number("brightness", defaults.brightness, -1f, 1f),
            contrast = obj.number("contrast", defaults.contrast, -1f, 1f),
            saturation = obj.number("saturation", defaults.saturation, -1f, 1f),
        )
    }

    fun toJson(value: Np3Ref): JSONObject = JSONObject().apply {
        put("path", value.path)
        put("sha256", value.sha256)
        put("displayName", value.displayName)
        put("hasCurve", value.hasCurve)
    }

    fun readNp3Ref(obj: JSONObject): Np3Ref {
        val defaults = Np3Ref("", "", "", false)
        return Np3Ref(
            path = obj.optString("path", defaults.path),
            sha256 = obj.optString("sha256", defaults.sha256),
            displayName = obj.optString("displayName", defaults.displayName),
            hasCurve = obj.optBoolean("hasCurve", defaults.hasCurve),
        )
    }

    fun toJson(value: LayoutLayer): JSONObject = JSONObject().apply {
        put("formatId", value.formatId)
        put("ratio", value.ratio.name)
        put("tone", value.tone.name)
        put("rounded", value.rounded)
        put("infoLevel", value.infoLevel.name)
        put("privateParams", JSONObject(value.privateParams.toSortedMap()))
    }

    fun readLayoutLayer(obj: JSONObject): LayoutLayer {
        val defaults = LayoutLayer()
        return LayoutLayer(
            formatId = obj.optString("formatId", defaults.formatId),
            ratio = obj.choice("ratio", defaults.ratio),
            tone = obj.choice("tone", defaults.tone),
            rounded = obj.optBoolean("rounded", defaults.rounded),
            infoLevel = obj.choice("infoLevel", defaults.infoLevel),
            privateParams = obj.optJSONObject("privateParams")?.strings().orEmpty(),
        )
    }

    fun toJson(value: MarksLayer): JSONObject = JSONObject().apply {
        put("signature", value.signature?.let { toJson(it) })
        put("watermark", value.watermark?.let { toJson(it) })
        put("stamp", value.stamp?.let { toJson(it) })
        put("exifPlate", value.exifPlate)
    }

    fun readMarksLayer(obj: JSONObject): MarksLayer {
        val defaults = MarksLayer()
        return MarksLayer(
            signature = obj.optJSONObject("signature")?.let(::readSignatureMark),
            watermark = obj.optJSONObject("watermark")?.let(::readWatermarkMark),
            stamp = obj.optJSONObject("stamp")?.let(::readStampMark),
            exifPlate = obj.optBoolean("exifPlate", defaults.exifPlate),
        )
    }

    fun toJson(value: SignatureMark): JSONObject = JSONObject().apply {
        put("text", value.text)
        put("fontId", value.fontId)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("anchor", value.anchor.name)
        put("insetPercent", value.insetPercent)
    }

    fun readSignatureMark(obj: JSONObject): SignatureMark {
        val defaults = SignatureMark()
        return SignatureMark(
            text = obj.optString("text", defaults.text),
            fontId = obj.optString("fontId", defaults.fontId),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            anchor = obj.choice("anchor", defaults.anchor),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
        )
    }

    fun toJson(value: WatermarkMark): JSONObject = JSONObject().apply {
        put("text", value.text)
        put("fontId", value.fontId)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("anchor", value.anchor.name)
        put("insetPercent", value.insetPercent)
        put("shadow", value.shadow)
        put("freeX", value.freeX)
        put("freeY", value.freeY)
    }

    fun readWatermarkMark(obj: JSONObject): WatermarkMark {
        val defaults = WatermarkMark()
        return WatermarkMark(
            text = obj.optString("text", defaults.text),
            fontId = obj.optString("fontId", defaults.fontId),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            anchor = obj.choice("anchor", defaults.anchor),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
            shadow = obj.optBoolean("shadow", defaults.shadow),
            freeX = obj.number("freeX", defaults.freeX, 0f, 1f),
            freeY = obj.number("freeY", defaults.freeY, 0f, 1f),
        )
    }

    fun toJson(value: StampMark): JSONObject = JSONObject().apply {
        put("imageUri", value.imageUri)
        put("anchor", value.anchor.name)
        put("sizePercent", value.sizePercent)
        put("opacity", value.opacity)
        put("insetPercent", value.insetPercent)
        put("freeX", value.freeX)
        put("freeY", value.freeY)
    }

    fun readStampMark(obj: JSONObject): StampMark {
        val defaults = StampMark()
        return StampMark(
            imageUri = obj.optString("imageUri", defaults.imageUri),
            anchor = obj.choice("anchor", defaults.anchor),
            sizePercent = obj.number("sizePercent", defaults.sizePercent, 0f, 100f),
            opacity = obj.number("opacity", defaults.opacity, 0f, 1f),
            insetPercent = obj.number("insetPercent", defaults.insetPercent, 0f, 100f),
            freeX = obj.number("freeX", defaults.freeX, 0f, 1f),
            freeY = obj.number("freeY", defaults.freeY, 0f, 1f),
        )
    }

    fun toJson(value: ExportLayer): JSONObject = JSONObject().apply {
        put("sizeMode", value.sizeMode.name)
        put("detailMode", value.detailMode.name)
        put("jpegQuality", value.jpegQuality)
        put("stripGps", value.stripGps)
        put("stripSerial", value.stripSerial)
    }

    fun readExportLayer(obj: JSONObject): ExportLayer {
        val defaults = ExportLayer()
        return ExportLayer(
            sizeMode = obj.choice("sizeMode", defaults.sizeMode),
            detailMode = obj.choice("detailMode", defaults.detailMode),
            jpegQuality = obj.optInt("jpegQuality", defaults.jpegQuality).coerceIn(1, 100),
            stripGps = obj.optBoolean("stripGps", defaults.stripGps),
            stripSerial = obj.optBoolean("stripSerial", defaults.stripSerial),
        )
    }
}
