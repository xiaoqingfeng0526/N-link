package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import kotlin.math.abs

/** The source SHA pins the oriented image. The boxes are detector crops projected
 * to that full, upright frame by PixelMasterEngine.catalog24 (never proxy pixels).
 * Only a newly tapped selection gets anchors. Never infer old intent from today's list. */
internal object SkinFaceAnchor180 {
    private const val stale = "可用人脸或位置已变化，请重新点选需要保护的人物"

    fun capture(sha:String, faces:List<Face>, selected:List<Int>):String {
        require(faces.size in 1..16 && selected.size in 1..16)
        val entries=selected.sorted().joinToString(";") { id ->
            val r=requireNotNull(faces.singleOrNull { it.id==id }?.bounds){stale}
            listOf(id,r.left,r.top,r.width,r.height).joinToString(",")
        }
        return "$sha;${faces.size};$entries".also { verify(it,sha,selected,faces) }
    }

    fun verify(value:String,sha:String,ids:List<Int>,faces:List<Face>?=null) {
        require(value.length in 1..1152 && ids.size in 1..16)
        val parts=value.split(';')
        require(parts.size==ids.size+2 && parts[0]==sha){stale}
        val count=parts[1].toInt()
        require(count in 1..16 && count>=ids.size)
        if(faces!=null)require(faces.size==count && faces.indices.all { faces[it].id==it }){stale}
        ids.sorted().forEachIndexed { i,id ->
            val e=parts[i+2].split(',').map(String::toInt)
            require(e.size==5 && e[0]==id && id in 0 until count){stale}
            val old=RectPx(e[1],e[2],e[3],e[4])
            require(old.right<=Int.MAX_VALUE && old.bottom<=Int.MAX_VALUE)
            if(faces!=null) {
                // Require a unique match at the original ordinal. Do not retarget a
                // recipe when the parser loses, swaps, or splits a face.
                val match=faces.singleOrNull { same(old,it.bounds) }
                require(match?.id==id){stale}
            }
        }
    }

    private fun same(a:RectPx,b:RectPx):Boolean {
        // At most 1/8 short-side center shift per axis and 1/5 size drift.
        val side=minOf(a.width,a.height,b.width,b.height).toLong()
        return abs(a.left+a.right-b.left-b.right)*4L<=side &&
            abs(a.top+a.bottom-b.top-b.bottom)*4L<=side &&
            abs(a.width.toLong()-b.width)*5L<=a.width &&
            abs(a.height.toLong()-b.height)*5L<=a.height
    }
}
