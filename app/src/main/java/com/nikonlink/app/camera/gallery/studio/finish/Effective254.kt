package com.nikonlink.app.camera.gallery.studio.finish

/** Drop inert operators only in the render view. Never persist this over editable
 * controls, asset ownership, command templates or an automatic ticket. */
internal fun FinishRecipe.effective254(): FinishRecipe {
    val c=color
    val builtin=c.source==ColorSource.BUILTIN && (c.filterIntensity==0f || c.filter==BuiltinFilter.NONE)
    val fx=c.finishing
    val noFx=fx.neutral && !fx.optical && fx!=DevelopFinish()
    val strip=c.portrait?.active==false || c.aes?.strength==0f || c.skinGuard?.active==false ||
        c.staticBase?.let { !it.active && it.amount==0f }==true || builtin || noFx
    val local=photoLocal
    val clean=local.masks.all{it.affectsPixels} && local.repairs.all{it.opacity>0f}
    val allCommands=automaticMasks.all{it.parameters.affectsPixels}
    if(!strip && clean && allCommands)return this
    val view=if(!strip)c else c.copy(
        portrait=c.portrait?.takeIf{it.active}, aes=c.aes?.takeUnless{it.strength==0f},
        skinGuard=c.skinGuard?.takeIf{it.active}, staticBase=c.staticBase?.takeUnless{!it.active && it.amount==0f},
        source=if(builtin)ColorSource.NONE else c.source,
        filter=if(builtin)BuiltinFilter.NONE else c.filter,
        filterIntensity=if(builtin)1f else c.filterIntensity,
        finishing=if(noFx)DevelopFinish() else fx)
    return copy(color=view,photoLocal=if(clean)local else local.copy(
        masks=local.masks.filter{it.affectsPixels},repairs=local.repairs.filter{it.opacity>0f}),
        automaticMasks=if(allCommands)automaticMasks else automaticMasks.filter{it.parameters.affectsPixels})
}

// The legacy full-bitmap decoder clips its requested long edge to 8256 even if
// the current Java heap could hold the image. Use the verified source writer.
internal fun exceedsBitmap254(w:Int,h:Int)=maxOf(w,h)>8256
