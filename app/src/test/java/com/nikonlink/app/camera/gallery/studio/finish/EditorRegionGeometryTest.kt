package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorRegionGeometryTest {
    @Test fun mirroredExifFiveAndSevenNotRotationOnlyAtMaskLandmarks() {
        val crop=EditorRegionGeometry.Box(1,1,6,9)
        fun mark(o:Int,x:Int,y:Int):Pair<Int,Int>{
            val (u,v)=EditorRegionGeometry.pixel(11,7,o,x,y)
            return u-crop.l to v-crop.t
        }
        assertEquals(0 to 1,mark(5,2,1));assertEquals(4 to 7,mark(5,8,5))
        assertEquals(0 to 7,mark(8,2,1));assertEquals(4 to 1,mark(8,8,5))
        assertEquals(4 to 7,mark(7,2,1));assertEquals(0 to 1,mark(7,8,5))
        assertEquals(4 to 1,mark(6,2,1));assertEquals(0 to 7,mark(6,8,5))
        val p=EditorRegionGeometry.plan(11,7,5,crop,1)
        assertEquals(EditorRegionGeometry.Box(0,0,10,7),p.sensor)
        assertEquals(EditorRegionGeometry.Box(1,1,6,9),p.coreInUprightTile)
    }
    @Test fun haloesRoundTripAllEightOrientations() {
        for((w,h) in listOf(11 to 7,7 to 11,6016 to 4016,8256 to 5504))for(o in 1..8){
            val ow=if(o>=5)h else w;val oh=if(o>=5)w else h
            for(x in listOf(0,ow/2,ow-2))for(y in listOf(0,oh/2,oh-2)){
                val p=EditorRegionGeometry.plan(w,h,o,EditorRegionGeometry.Box(x,y,x+2,y+2),3)
                assertEquals(p.uprightHalo.width*p.uprightHalo.height,p.sensor.width*p.sensor.height)
                for(xx in p.sensor.l until p.sensor.r)for(yy in p.sensor.t until p.sensor.b){
                    val(u,v)=EditorRegionGeometry.pixel(w,h,o,xx,yy)
                    assertTrue(u in p.uprightHalo.l until p.uprightHalo.r&&v in p.uprightHalo.t until p.uprightHalo.b)
                }
            }
        }
    }
}
