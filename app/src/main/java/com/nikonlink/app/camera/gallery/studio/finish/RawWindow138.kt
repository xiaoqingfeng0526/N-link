package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.CancellationException

/** New instance per photo, edit and viewport. A -> B -> A never revives the first A. */
internal class RawWindow138(
    val owner:EditorRawReader138, val recipe:FinishRecipe,
    val view:EditorRegionGeometry.Box, val halo:Int
) {
    fun requireCurrent(current:()->RawWindow138?,checkpoint:()->Unit) {
        checkpoint()
        if(current()!==this)throw CancellationException("stale NEF window")
    }

    /** Takes ownership on entry. The caller owns the tile only on successful return. */
    internal fun handoff(tile:EditorJpegOriginal.Tile,current:()->RawWindow138?,
                         checkpoint:()->Unit):EditorJpegOriginal.Tile = handoff(tile,current,checkpoint,false)

    internal fun handoff(tile:EditorJpegOriginal.Tile,current:()->RawWindow138?,
                         checkpoint:()->Unit,appliedAes139:Boolean):EditorJpegOriginal.Tile {
        try {
            owner.checkCurrent { requireCurrent(current,checkpoint) }
            if(recipe.color.source==ColorSource.CUBE)
                owner.checkCube139(recipe){requireCurrent(current,checkpoint)}
            requireCurrent(current,checkpoint)
            // FinishRecipe holds read-only collection interfaces which need not be
            // immutable. A late local edit must not publish a point-only tile.
            val valid=if(appliedAes139)RawAes139.accepts(recipe) else RawPoint138.accepts(recipe)
            if(!valid)throw CancellationException("NEF window recipe changed")
            return tile
        } catch(t:Throwable) {
            tile.close()
            throw t
        }
    }
}

/** IO only. Null leaves the complete proxy in place. Compare-original always uses read(). */
internal fun EditorRawReader138.readAdjusted138(
    request:RawWindow138,current:()->RawWindow138?,checkpoint:()->Unit
):EditorJpegOriginal.Tile? {
    require(request.owner===this)
    val guard:()->Unit={request.requireCurrent(current,checkpoint)}
    guard()
    val point=RawPoint138.prepare(request.recipe,width,height,nativeFlip138,cube139,guard)?:return null
    val output=point.render(request.view,request.halo,guard) { basic ->
        // The reader verifies source identity immediately before and after the linear read.
        readLinear138(request.view,request.halo,basic,guard)
    }
    return request.handoff(output,current,checkpoint)
}
