package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LxOffer91Test {
    private val binding = LxBinding(LxBinding.PROFILE, 1, 1, 1)
    private fun offer(g: Int = 1, w: Int = 1024, h: Int = 682,
                      m: Int = 1, num: Int = 30, den: Int = 1): ByteArray =
        ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (word in intArrayOf(0x3139424e, 1, 1, 1, g, m, w, h, num, den)) putInt(word)
        }.array()
    @Test fun strictLengthKindSessionEpochGeometryAndRate() {
        for (i in listOf(0,4,8,12,16,20,24,28,32,36)) {
            val bytes = offer()
            bytes.fill(0, i, i + 4)
            assertTrue(runCatching { LxOffer91.parse(binding, bytes, 0, 262144) }.isFailure)
        }
        for (bad in listOf(offer().copyOf(39), offer().copyOf(41), offer(h=704), offer(num=60,den=2),
            offer(m=2), offer(w=3840,h=2160,m=2,num=60), offer(w=1920,h=1080,m=2,num=30))) {
            assertTrue(runCatching { LxOffer91.parse(binding,bad,0,262144) }.isFailure)
        }
    }
    @Test fun responseChangesOnlyKindAndDoesNotAlias() {
        val raw = offer(1,3840,2160,2,30000,1001)
        val snapshot = raw.copyOf()
        val parsed = LxOffer91.parse(binding,raw,0,262144)
        raw.fill(0)
        assertEquals(30000,parsed.mode.fpsNum)
        assertEquals(1001,parsed.mode.fpsDen)
        assertEquals(51,parsed.mode.levelIdc)
        for (ready in listOf(false,true)) {
            val expected=snapshot.copyOf()
            expected[4]=if (ready) 2 else 3
            val actual=parsed.response(ready)
            assertArrayEquals(expected,actual)
            actual.fill(0)
            assertArrayEquals(expected,parsed.response(ready))
        }
    }
    @Test fun oldGenerationCannotDisplaceAcceptedOrWrap() {
        val high=LxOffer91.parse(binding,offer(-1),0,262144)
        assertEquals(4294967295L,high.generation)
        for (prev in listOf(1L,high.generation))
            assertTrue(runCatching { LxOffer91.parse(binding,offer(),prev,262144) }.isFailure)
        assertTrue(runCatching { LxOffers91(binding,listOf(offer(),offer()),262144,{true},{true}) }.isFailure)
    }
    @Test fun deniedOrConsumedAckCannotReleaseDataTwice() {
        val replies=mutableListOf<Int>()
        val exchange=LxOffers91(binding,listOf(offer()),262144,{true},{replies+=it[4].toInt();false})
        exchange.claim()
        exchange.begin(1)
        assertTrue(runCatching { exchange.ready() }.isFailure)
        assertTrue(replies.isEmpty())
        exchange.verifyBoundary()
        assertTrue(runCatching { exchange.ready() }.isFailure)
        exchange.declinePending()
        assertTrue(runCatching { exchange.ready() }.isFailure)
        assertTrue(runCatching { exchange.claim() }.isFailure)
        assertEquals(listOf(2),replies)
    }
}
