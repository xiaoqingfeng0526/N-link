package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class DeleteSelection166Test {
    private val j=CameraFile(42,"DSC_0042.JPG",567L,0x3801,1,CameraFileFormat.JPEG,1734000000000L,
        captureProof158="123:20241212T120000.1")
    private val r=j.copy(handle=41,format=CameraFileFormat.RAW,formatCode=0xb103,fileName="DSC_0042.NEF")
    private val extra=j.copy(handle=97,fileName="DSC_0097.JPG")
    private val card=listOf(r,j)
    private val wire=IntakeWire(IntakeChannel.USB,3)
    private val selection=DeleteSelection166()
    private fun visible(rows:List<CameraFile>, filter:PhotoFilter=PhotoFilter.ALL):List<CameraFile>{
        val kept=rows.filter { filter.matches(it) }
        return RawJpegPairing.applyMerge(kept,RawJpegPairing.plan(kept))
    }
    private fun select(rows:List<CameraFile>,tiles:List<CameraFile>,vararg selected:CameraFile) =
        selection.record(selected.mapTo(mutableSetOf()){it.handle},wire,rows,tiles)
    private fun targets(selected:List<CameraFile>,rows:List<CameraFile>,tiles:List<CameraFile>,raw:Boolean=false,
                        source:IntakeWire=wire,merge:Boolean=true):List<CameraFile> =
        selection.targets(selected.mapTo(mutableSetOf()){it.handle},selected,source,rows,tiles,merge,raw)

    @Test fun noExpansionOnFilterChangeOrArrival() {
        val all=visible(card)
        val justRaw=visible(card,PhotoFilter.RAW)
        val solitary=listOf(r)
        for(before in listOf(card,solitary)) {
            select(before,justRaw)
            select(before,justRaw,r)
            val old=CardDeletion.targets164(solitary,card,all)
            val new=targets(solitary,card,all)
            println("selected=41 beforeCard="+before.map{it.handle}+" before="+
                CardDeletion.targets164(solitary,before,justRaw).map{it.handle}+
                " changed164="+old.map{it.handle}+" now166="+new.map{it.handle})
            assertEquals(solitary,targets(solitary,before,justRaw))
            assertEquals(card,old)
            assertTrue(new.isEmpty())
            // Adding more handles must not silently refresh old grants.
            select(card+extra,all+extra,r,extra)
            assertTrue(targets(solitary+extra,card+extra,all+extra).isEmpty())
            select(card,all)
            select(card,all,r)
            assertEquals(card,targets(solitary,card,all))
            assertEquals(solitary,targets(solitary,card,all,raw=true))
        }
    }

    @Test fun inverseRawWitnessCannotBeRetargeted(){
        val tiles=listOf(j)
        val newCard=listOf(r.copy(handle=77),j)
        select(card,tiles,j)
        assertEquals(tiles,targets(tiles,card,tiles))
        assertEquals(listOf(r),targets(tiles,card,tiles,raw=true))
        val old=rawSelection47(tiles,newCard)
        val new=targets(tiles,newCard,tiles,raw=true)
        println("selected=42 rawOnly before=41 changed164="+old.map{it.handle}+" now166="+new.map{it.handle})
        assertEquals(listOf(77),old.map{it.handle})
        assertTrue(new.isEmpty())
        assertEquals(tiles,targets(tiles,newCard,tiles))
        // No RAW was authorized if it wasn't even on the card at selection time.
        select(tiles,tiles)
        select(tiles,tiles,j)
        assertTrue(targets(tiles,card,tiles,raw=true).isEmpty())
    }

    @Test fun stablePaginationAndDirectOrIndirectRawOnly(){
        select(card,card,r,j)
        val page=listOf(extra,j,r)
        assertEquals(card,targets(card,page,page,merge=false))
        assertEquals(listOf(r),targets(card,page,page,raw=true,merge=false))
        select(page,page,r,j,extra)
        assertEquals(page,targets(page,page,page,merge=false))
        assertTrue(targets(page,page,page,source=wire.copy(connection=4),merge=false).isEmpty())
        assertTrue(targets(page,page,page,source=wire.copy(channel=IntakeChannel.WIFI),merge=false).isEmpty())
        assertTrue(targets(page,page,page.drop(1),merge=false).isEmpty())
        val moved=page.map{it.copy(storageId=3)}
        assertTrue(targets(moved,moved,moved,merge=false).isEmpty())
    }

    @Test fun changedOrIncompleteRowsStayUntrusted(){
        val all=visible(card)
        select(card,all,r)
        for(changed in listOf(j.copy(captureProof158="222:20241212T120000.1"),j.copy(size=111))) {
            val next=listOf(r,changed)
            assertTrue(targets(listOf(r),next,visible(next)).isEmpty())
        }
        assertTrue(targets(listOf(r),card+extra,emptyList()).isEmpty())
        assertTrue(targets(listOf(r),card+j,all).isEmpty())
        select(card,all)
        select(card,emptyList(),r)
        select(card,all,r)
        assertTrue(targets(listOf(r),card,all).isEmpty())
    }
}
