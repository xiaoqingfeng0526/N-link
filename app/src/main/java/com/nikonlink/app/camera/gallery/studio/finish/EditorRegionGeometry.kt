package com.nikonlink.app.camera.gallery.studio.finish

/** Original pixels are planned in oriented, pre-recipe-crop coordinates.
 * Rectangles use edges, not pixel centres; EXIF 5/7 are mirrors, not just swapped axes. */
internal object EditorRegionGeometry {
    data class Box(val l:Int,val t:Int,val r:Int,val b:Int){
        init{require(l>=0&&t>=0&&r>l&&b>t)}
        val width get()=r-l
        val height get()=b-t
    }
    data class Plan(val sensor:Box,val uprightHalo:Box,val uprightCore:Box,val orientation:Int){
        val coreInUprightTile get()=Box(uprightCore.l-uprightHalo.l,uprightCore.t-uprightHalo.t,
            uprightCore.r-uprightHalo.l,uprightCore.b-uprightHalo.t)
    }
    fun plan(width:Int,height:Int,orientation:Int,upright:Box,halo:Int):Plan{
        require(width in 1..65535&&height in 1..65535&&orientation in 1..8&&halo in 0..512)
        val w=if(orientation>=5)height else width
        val h=if(orientation>=5)width else height
        require(upright.r<=w&&upright.b<=h)
        val region=Box((upright.l-halo).coerceAtLeast(0),(upright.t-halo).coerceAtLeast(0),
            (upright.r+halo).coerceAtMost(w),(upright.b+halo).coerceAtMost(h))
        fun inverse(x:Int,y:Int):Pair<Int,Int> = when(orientation){
            2->width-x to y
            3->width-x to height-y
            4->x to height-y
            5->y to x
            6->y to height-x
            7->width-y to height-x
            8->width-y to x
            else->x to y
        }
        val points=listOf(inverse(region.l,region.t),inverse(region.l,region.b),
            inverse(region.r,region.t),inverse(region.r,region.b))
        val raw=Box(points.minOf{it.first},points.minOf{it.second},points.maxOf{it.first},points.maxOf{it.second})
        return Plan(raw,region,upright,orientation)
    }
    fun pixel(width:Int,height:Int,orientation:Int,x:Int,y:Int):Pair<Int,Int>{
        require(x in 0 until width&&y in 0 until height&&orientation in 1..8)
        return when(orientation){
            2->width-1-x to y
            3->width-1-x to height-1-y
            4->x to height-1-y
            5->y to x
            6->height-1-y to x
            7->height-1-y to width-1-x
            8->y to width-1-x
            else->x to y
        }
    }
}
