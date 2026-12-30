package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Test
import org.junit.Assert.*

class OverlayRows30Test {
    @Test fun turnOffRetainsOriginalAnchorRows(){
        assertArrayEquals(booleanArrayOf(true,false,true),
            OverlayRows30.union(33,8,16,intArrayOf(),intArrayOf(0,263,0),2))
    }
    @Test fun malformedRowsRejectSkipping(){
        for(rows in listOf(intArrayOf(-1,3),intArrayOf(0,34),intArrayOf(1),intArrayOf(3,4,2,3)))
            assertNull(OverlayRows30.union(33,8,16,rows,intArrayOf(),0))
    }
    @Test fun crossingAndTouchingBlockEdges(){
        assertArrayEquals(booleanArrayOf(true,true,false,true,true),
            OverlayRows30.union(65,7,16,intArrayOf(15,17,18,32,48,64),intArrayOf(64*7),1))
    }
}
