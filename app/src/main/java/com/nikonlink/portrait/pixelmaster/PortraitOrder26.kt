package com.nikonlink.portrait.pixelmaster

internal object PortraitOrder26 {
    fun prepare(ids:List<String>, overlap:Boolean):List<Int> {
        val order=ids.indices.toList()
        if(!overlap||ids.size<2||ids.last()!="blemish_multihead")return order
        return listOf(ids.lastIndex)+order.dropLast(1)
    }
}
