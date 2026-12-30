package com.nikonlink.app.ui.processing

import org.junit.Assert.*
import org.junit.Test

class MinFaceControl208Test {
    @Test fun thirtyOneIntegerSlotsAndRtl208() {
        for(x in 0..30){
            assertEquals(x,MinFaceDrag208.percent(x*10f,300,false))
            assertEquals(30-x,MinFaceDrag208.percent(x*10f,300,true))
        }
        assertEquals(0,MinFaceDrag208.percent(-20f,300,false))
        assertEquals(30,MinFaceDrag208.percent(310f,300,false))
        assertEquals(10,MinFaceDrag208.percent(96f,300,false))
        assertTrue(runCatching{MinFaceDrag208.percent(Float.NaN,300,false)}.isFailure)
    }

    @Test fun dragShowsCurrentThenCommitsOnce208() {
        val drag=MinFaceDrag208(0)
        val guides=mutableListOf<Int?>()
        listOf(0,1,1,4,8,8,29,30).forEach{drag.move(it,guides::add)}
        assertEquals(30,drag.draft)
        assertEquals(30,drag.finish(true,guides::add))
        assertEquals(listOf(0,1,4,8,29,30,null),guides)
        assertNull(drag.finish(true,guides::add))
        assertNull(drag.draft)
        assertEquals(1,guides.count{it==null})
    }

    @Test fun cancelOrSameValueNeverSavesAndZeroRestores208(){
        val drag=MinFaceDrag208(13)
        val guides=mutableListOf<Int?>()
        drag.move(28,guides::add)
        assertNull(drag.finish(false,guides::add))
        drag.move(13,guides::add)
        assertNull(drag.finish(true,guides::add))
        drag.move(0,guides::add)
        assertEquals(0,drag.finish(true,guides::add))
        assertEquals(listOf(28,null,13,null,0,null),guides)
    }

    @Test fun oldSourceCannotCommitOrHideNewFrame208(){
        val a=MinFaceDrag208(0)
        val b=MinFaceDrag208(0)
        val guides=mutableListOf<Int?>()
        a.move(16,guides::add)
        a.close(guides::add)
        b.move(8,guides::add)
        a.move(15,guides::add)
        assertNull(a.finish(true,guides::add))
        a.close(guides::add)
        assertEquals(listOf(16,null,8),guides)
        assertEquals(8,b.finish(true,guides::add))
    }
}
