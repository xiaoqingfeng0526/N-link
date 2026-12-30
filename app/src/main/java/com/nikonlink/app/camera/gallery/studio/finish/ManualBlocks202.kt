package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context

/** A UI hold is neither an output setting nor a portrait result. Never copy the
 * hold into synced recipes, automatic captures or a job which already exists. */
internal class ManualBlocks202(private val context:Context) {
    private val prefs by lazy { context.getSharedPreferences("manual_portrait202",Context.MODE_PRIVATE) }
    private fun key(source:String,recipe:FinishRecipe):String? {
        if(source.isBlank())return null
        val portrait=recipe.color.portrait?.takeIf{it.active} ?: return null
        val steps=FinishJson.toJson(ColorLayer(portrait=portrait.analysisKey())).getJSONObject("portrait")
        val identity=FinishJson.sha256(sourceUri(source).encodeToByteArray())
        return FinishJson.sha256("202|$identity|$steps".encodeToByteArray())
    }

    @Synchronized fun pending(source:String,recipe:FinishRecipe):Boolean =
        key(source,recipe)?.let{prefs.contains(it)} ?: false

    // Only the exact completed analysis clears its own hold. In particular a
    // tool switch, a failed run or a new set of selected faces cannot clear it.
    @Synchronized fun record(source:String,recipe:FinishRecipe,waiting:Boolean) {
        val k=key(source,recipe) ?: return
        if(prefs.contains(k)==waiting)return
        if(waiting)prefs.edit().putBoolean(k,true).apply() else prefs.edit().remove(k).apply()
    }

    // Only inside the validated first-copy/restore transaction. Carry a requirement
    // for the exact same analysis, never an approval, face map or job from the donor.
    // Commit before Room exposes the new edit. A failed preference write aborts it.
    @Synchronized fun inherit205(from:String,to:String,copy:FinishRecipe) {
        if(!pending(from,copy))return
        val target=checkNotNull(key(to,copy))
        check(prefs.edit().putBoolean(target,true).commit()){"无法保存待更新状态，请重新接续。"}
    }

    @Synchronized fun <T> checked(source:String,recipe:FinishRecipe,enqueue:()->T):T {
        check(!pending(source,recipe)){"人像待更新，已跳过此照片。请打开照片点击「重新计算人像」后再导出。"}
        return enqueue()
    }
}
