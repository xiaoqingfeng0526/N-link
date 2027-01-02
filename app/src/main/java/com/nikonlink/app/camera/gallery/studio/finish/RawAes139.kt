package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException

/** Whole-image predictions only. This route never opens a model, decodes a NEF or
 * computes an inference. There is no separate cache keyed by window or strength. */
internal object RawAes139 {
    internal fun gains(b:BasicAdjust)=BasicAdjust(exposure=b.exposure,temperature=b.temperature,tint=b.tint,sample=b.sample)

    internal fun display(r:FinishRecipe):FinishRecipe? {
        val c=r.color
        val a=c.aes?:return null
        if(!a.active || !a.isFormer || a.strength !in 0f..1f || a.localStrength!=1f)return null
        val tail=r.copy(color=c.copy(aes=null))
        return tail.takeIf{RawPoint138.acceptsTail139(it,true)}
    }
    fun accepts(r:FinishRecipe)=display(r)!=null

    /** Owned, opaque sRGB raster. Same point kernel as full CPU export, before
     * the photographic transform. Avoid a second full tile allocation. */
    internal fun applyOwned(b:Bitmap,x:Int,y:Int,w:Int,h:Int,coeff:com.nikonlink.app.camera.gallery.export.CubeLut,
                            style:AesLook,checkpoint:()->Unit){
        require(b.isMutable && b.config==Bitmap.Config.ARGB_8888 && !b.hasAlpha() && b.colorSpace?.isSrgb==true)
        require(x>=0 && y>=0 && x<=w-b.width && y<=h-b.height)
        val line=IntArray(b.width)
        for(row in 0 until b.height){
            checkpoint()
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            b.getPixels(line,0,line.size,0,row,line.size,1)
            for(i in line.indices)line[i]=coeff.packedExact(line[i],style.strength)
            b.setPixels(line,0,line.size,0,row,line.size,1)
        }
    }
}

/** IO worker. Null leaves the already graded complete proxy on screen. */
internal fun EditorRawReader138.readAes139(
    request:RawWindow138,current:()->RawWindow138?,checkpoint:()->Unit
):EditorJpegOriginal.Tile? {
    require(request.owner===this)
    val guard:()->Unit={request.requireCurrent(current,checkpoint)}
    guard()
    val tail=RawAes139.display(request.recipe)?:return null
    checkCurrent(guard)
    val look=checkNotNull(request.recipe.color.aes)
    val coeff=FinishIo.cachedAes139(sha139,tail,look)?:return null
    val point=RawPoint138.prepareTail139(tail,width,height,nativeFlip138,cube139,guard,true)?:return null
    val output=point.render(request.view,request.halo,guard){basic->
        val tile=readLinear138(request.view,request.halo,basic,guard)
        try{
            val box=tile.plan.uprightHalo
            RawAes139.applyOwned(tile.bitmap,box.l,box.t,width,height,coeff,look,guard)
            tile
        }catch(t:Throwable){tile.close();throw t}
    }
    return request.handoff(output,current,checkpoint,appliedAes139=true)
}
