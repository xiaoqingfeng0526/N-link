package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import java.io.Closeable
import java.io.File

/** The caller has already selected original-coordinate SDR JPEG strips. Only the
 * deterministic pre-mask operation is memoized. No source bytes or pixels live here. */
internal object OwnedPointMemo24 {
    // Instrumentation may disable one matching render for an exact A/B comparison.
    // This override can never enable a transform that the ordinary path rejected.
    private class Bypass(val uri:Uri,val recipe:FinishRecipe)
    private var bypass:Bypass?=null

    @Synchronized fun disableOnceForTest(source:File,recipe:FinishRecipe):Closeable {
        check(bypass==null)
        val one=Bypass(Uri.fromFile(source),recipe)
        bypass=one
        return Closeable { synchronized(this){if(bypass===one)bypass=null} }
    }

    internal fun eligible(recipe:FinishRecipe):Boolean =
        recipe.export.sizeMode==SizeMode.SOURCE && !recipe.export.ultraHdr &&
            recipe.color!=ColorLayer() && OriginalSdrPointColor21.eligible(recipe.color)

    @Suppress("UNUSED_PARAMETER")
    @Synchronized fun claim(context:Context,uri:Uri,recipe:FinishRecipe):Boolean {
        if(!eligible(recipe))return false
        val one=bypass
        if(one!=null&&one.uri==uri&&one.recipe==recipe){
            bypass=null
            return false
        }
        return true
    }
}
