package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class CardPlan164Test {
    private val jpeg=CameraFile(42,"DSC_0042.JPG",567L,0x3801,1,CameraFileFormat.JPEG,1734000000000L,
        captureProof158="123:20241212T120000.1")
    private val raw=jpeg.copy(handle=41,format=CameraFileFormat.RAW,formatCode=0xb103,fileName="DSC_0042.NEF")
    private val card=listOf(raw,jpeg)
    private val tile=raw.copy(pairedJpegHandle=jpeg.handle)
    private val other=jpeg.copy(captureProof158="123:20241212T120000.9")
    private fun targets(selected:CameraFile,visible:List<CameraFile>?,full:List<CameraFile> = card)=
        CardDeletion.targets164(listOf(selected),full,visible)
    @Test fun onlyMergedRawAddsHiddenJpeg() {
        assertEquals(card,targets(raw,listOf(tile)))
        assertEquals(listOf(jpeg),targets(jpeg,listOf(jpeg)))
        assertEquals(listOf(raw),targets(raw,listOf(raw)))
        assertEquals(listOf(jpeg),targets(jpeg,null))
        assertEquals(listOf(raw),targets(raw,null))
        assertTrue(targets(jpeg,listOf(tile)).isEmpty())
        assertTrue(targets(raw,listOf(tile,jpeg)).isEmpty())
        assertTrue(targets(raw,listOf(tile),listOf(raw,other)).isEmpty())
        assertTrue(targets(raw,listOf(tile),card+other).isEmpty())
        assertTrue(targets(raw,listOf(tile),card+jpeg.copy(handle=43)).isEmpty())
        assertTrue(targets(other,listOf(other)).isEmpty())
        // The separate explicit RAW command is unchanged.
        assertEquals(listOf(raw),rawSelection47(listOf(jpeg),card))
    }
    @Test fun silentReloadMustNotMoveTheSelection() {
        val old=setOf(raw.handle)
        assertTrue(CardDeletion.stable164(old,card,card.reversed(),true))
        assertTrue(CardDeletion.stable164(old,card,card+other.copy(handle=45,fileName="DSC_0045.JPG"),true))
        assertFalse(CardDeletion.stable164(old,card,listOf(raw,other),true))
        assertFalse(CardDeletion.stable164(old,card,listOf(raw),true))
        assertFalse(CardDeletion.stable164(old,card,listOf(raw.copy(captureProof158=null),jpeg),false))
        assertFalse(CardDeletion.stable164(old,card,listOf(raw.copy(rating=4),jpeg),true))
        assertTrue(CardDeletion.stable164(emptySet(),card,listOf(raw,other),true))
    }
    @Test fun intentGrantKeepsActualCameraRowOrFailsClosed() {
        val wire=IntakeWire(IntakeChannel.USB,17)
        val mutable=card.toMutableList()
        val token=CardScope47.open(wire,mutable)
        try {
            mutable[1]=other
            assertEquals(card,CardScope47.roster164(token))
            assertEquals(wire,CardScope47.deleteWire164(token,jpeg))
            assertNull(CardScope47.deleteWire164(token,jpeg.copy(captureProof158=null)))
            assertNull(CardScope47.deleteWire164(token,other))
            assertNull(CardScope47.deleteWire164("stale",jpeg))
            CardScope47.removed164(token,jpeg)
            assertNull(CardScope47.deleteWire164(token,jpeg))
            val index=checkNotNull(CardScope47.roster164(token))
            assertEquals(card,index)
            assertEquals(listOf(raw),CardScope47.remaining164(token,index))
            assertEquals(card,CardScope47.remaining164("other",index))
            assertEquals(card,CardScope47.remaining164(null,index))
            assertEquals(wire,CardScope47.deleteWire164(token,raw))
            val otherToken=CardScope47.open(wire,listOf(jpeg,other))
            assertNull(CardScope47.deleteWire164(otherToken,other))
            assertNull(CardScope47.deleteWire164(token,raw))
            assertNull(CardScope47.roster164(token))
        } finally {CardScope47.open(wire)}
    }
}
