package com.nikonlink.portrait.pixelmaster

import org.junit.Assert.assertEquals
import org.junit.Test

class PortraitOrder26Test {
    @Test fun independentFieldsCanStartWithCpuButRestoreRecipeOrder(){
        for(first in listOf("textured","neutral_gray"))for(middle in listOf(listOf("face_skin_unify"),emptyList())){
            val ids=listOf(first)+middle+"blemish_multihead"
            val order=PortraitOrder26.prepare(ids,true)
            assertEquals(ids.lastIndex,order.first())
            assertEquals(ids,order.map(ids::get).sortedBy{ids.indexOf(it)})
            assertEquals(ids.indices.toList(),PortraitOrder26.prepare(ids,false))
        }
    }
    @Test fun noBlemishOrSingleModelKeepsOrder(){
        assertEquals(listOf(0,1),PortraitOrder26.prepare(listOf("textured","face_skin_unify"),true))
        assertEquals(listOf(0),PortraitOrder26.prepare(listOf("blemish_multihead"),true))
    }
}
