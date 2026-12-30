package com.nikonlink.app.camera.gallery.studio.finish

/** Null means a complete comparison is required. Intervals are half-open rows. */
internal object OverlayRows30 {
    fun union(height:Int,width:Int,block:Int,rows:IntArray,points:IntArray,count:Int):BooleanArray? {
        if(height<=0 || width<=0 || block<=0 || count !in 0..points.size || rows.size%2!=0)return null
        val changed=BooleanArray(1+(height-1)/block)
        var previous=0
        for(i in rows.indices step 2){
            val top=rows[i]
            val bottom=rows[i+1]
            if(top<previous || bottom<=top || bottom>height)return null
            for(q in top/block..(bottom-1)/block)changed[q]=true
            previous=bottom
        }
        for(i in 0 until count){
            val index=points[i]
            if(index<0 || index/width>=height || i>0&&index<=points[i-1])return null
            changed[index/width/block]=true
        }
        return changed
    }
}
