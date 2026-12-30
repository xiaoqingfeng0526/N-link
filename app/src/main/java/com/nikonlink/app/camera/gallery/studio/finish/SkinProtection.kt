package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Selection
import com.nikonlink.portrait.api.Target
import org.json.JSONArray
import org.json.JSONObject

enum class SkinProtectionMode { CHROMA, RESTORE }

/** Applies after a photographic look. Face ids belong only to their original frame. */
data class SkinProtection(
    val strength:Float,
    val mode:SkinProtectionMode=SkinProtectionMode.CHROMA,
    val target:Target=Target.MAIN_FACE,
    val selectedSource:String="",
    val selected:List<Int> = emptyList(),
    val anchor180:String? = null
) {
    init {
        require(strength.isFinite() && strength in 0f..1f)
        require(selected.size<=16 && selected.all { it>=0 } && selected.distinct().size==selected.size)
        if(target==Target.SELECTED_THIS_IMAGE) {
            require(selectedSource.matches(Regex("[0-9a-f]{64}")) && selected.isNotEmpty())
            anchor180?.let { SkinFaceAnchor180.verify(it,selectedSource,selected) }
        } else require(selectedSource.isEmpty() && selected.isEmpty() && anchor180==null)
    }
    val active get()=strength>0f
    fun selection()=Selection(target,selected.toList())
    fun forAuto()=if(target==Target.SELECTED_THIS_IMAGE)
        copy(target=Target.MAIN_FACE,selectedSource="",selected=emptyList(),anchor180=null) else this

    internal fun select180(sha:String,faces:List<com.nikonlink.portrait.api.Face>,ids:List<Int>) =
        copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=ids.sorted(),
            anchor180=SkinFaceAnchor180.capture(sha,faces,ids))

    internal fun checkFaces180(sha:String,faces:List<com.nikonlink.portrait.api.Face>) {
        anchor180?.let { SkinFaceAnchor180.verify(it,sha,selected,faces) }
    }

    internal fun toJson()=JSONObject().put("schema",if(anchor180==null)1 else 2).put("mode",mode.name)
        .put("strength",strength).put("target",target.name).apply {
            if(selected.isNotEmpty()){
                put("source",selectedSource)
                put("selected",JSONArray(selected.sorted()))
                anchor180?.let { put("anchor180",it) }
            }
        }
    companion object {
        internal fun read(obj:JSONObject):SkinProtection {
            val version=obj.getInt("schema")
            require((version==1 && !obj.has("anchor180")) || version==2){"无法识别此肤色保护配方版本"}
            val ids=if(obj.has("selected"))obj.getJSONArray("selected") else null
            require((ids?.length()?:0)<=16)
            return SkinProtection(obj.getDouble("strength").toFloat(),
                SkinProtectionMode.valueOf(obj.getString("mode")),
                Target.valueOf(obj.getString("target")),obj.optString("source"),
                List(ids?.length()?:0){ ids!!.getInt(it) },if(version==2)obj.getString("anchor180")else null)
        }
        fun reason(recipe:FinishRecipe):String? = reason(recipe.color, recipe.export.sizeMode) ?: when {
            recipe.export.ultraHdr -> "肤色保护暂仅支持 SDR"
            !recipe.photoCrop.isIdentity -> "肤色保护暂不支持手动裁切或旋转"
            !recipe.photoLocal.optics.neutral || recipe.photoLocal.repairs.isNotEmpty() ->
                "肤色保护暂不支持镜头校正或移除"
            recipe.color.reshape != null -> shapeReason53(recipe)
            else -> null
        }
        private fun shapeReason53(recipe: FinishRecipe): String? {
            if (!ReshapeBitmap24.acceptsLocal(recipe.photoLocal) || recipe.automaticMasks.isNotEmpty() ||
                recipe.layout != LayoutLayer() || recipe.marks != MarksLayer())
                return "塑形与肤色保护暂不支持空间调整、自动蒙版或版式"
            val state = try { ReshapeHistory48.decode(requireNotNull(recipe.color.reshape)) }
                catch (_: IllegalArgumentException) { return "塑形记录无效，请重新选择人物" }
            if (state.blocked) return "多人塑形或美体需要逐张选择人物"
            val guard = recipe.color.skinGuard
            if (state.source != "auto" && guard?.target == Target.SELECTED_THIS_IMAGE &&
                guard.selectedSource != state.source) return "肤色保护与塑形选择来自不同照片，请重新选脸"
            return null
        }

        // This check has no dependency on ReshapeJpeg31. The export path also validates its
        // own file, layout, mask and decoder constraints before admitting a shape operation.
        private fun shapeColorReason53(c: ColorLayer, size:SizeMode?): String? {
            if (c.portrait?.nativeTexture==true && size!=SizeMode.SOURCE)
                return "原尺度磨皮与塑形需要原图尺寸输出"
            val aes = c.aes
            if (aes != null && (aes.style == null || aes.strength !in 0f..1f || aes.localStrength !in 0f..1f))
                return "智能底色参数无效，请重新选择"
            if (c.source == ColorSource.CUBE) {
                if (c.cubePath.isNullOrBlank() || !c.cubeSha256.matches(Regex("[a-f0-9]{64}")))
                    return "请选择可验证的摄影 LUT"
            } else if (c.source != ColorSource.NONE || aes?.active != true) {
                return "塑形时请先选择摄影 LUT 或智能底色再开启肤色保护"
            }
            val stripped = if (c.source == ColorSource.CUBE)
                c.copy(source=ColorSource.NONE,cubePath=null,cubeSha256="",filter=BuiltinFilter.NONE,filterIntensity=1f)
                else c
            if (c.filterIntensity !in 0f..1f ||
                stripped.copy(reshape=null,skinGuard=null,aes=null,portrait=null) != ColorLayer())
                return "塑形与肤色保护仅支持普通精修、摄影 LUT 和智能底色"
            return null
        }

        // A color preset alone cannot guarantee the original-resolution route.
        fun reason(color:ColorLayer):String? = reason(color,null)
        private fun reason(color:ColorLayer, size:SizeMode?):String? = when {
            color.reshape!=null -> shapeColorReason53(color,size)
            color.source==ColorSource.NP3 && color.np3?.hasCurve!=true ->
                "肤色保护需要包含主曲线的 NP3"
            color.portrait?.let { it.active && it.nativeTexture }==true && size!=SizeMode.SOURCE ->
                "原尺度磨皮与肤色保护需使用原图尺寸输出"
            color.source==ColorSource.BUILTIN && color.filter==BuiltinFilter.MONO_SILVER ->
                "黑白滤镜不支持肤色保护"
            color.aes?.active!=true && (color.source==ColorSource.NONE ||
                (color.source==ColorSource.BUILTIN && color.filter==BuiltinFilter.NONE)) ->
                "请选择智能底色、彩色滤镜、摄影 LUT 或 NP3 后再开启肤色保护"
            else -> null
        }
    }
}
