package com.nikonlink.app.camera.liveview

import org.junit.Assert.*
import org.junit.Test

class LvViewportTest {
    @Test fun allTurnsAspectFitsZoomAndPanInvertSameGeometry() {
        var tested=0
        for(turn in 0..3)for((sw,sh)in listOf(390f to 844f,844f to 390f,1180f to 820f,768f to 1024f))
            for((fw,fh)in listOf(900f to 600f,1920f to 1080f))for(fill in listOf(false,true))for(z in listOf(1f,2f,5f)){
                val v=LvViewport(sw,sh,fw,fh,turn,fill,z,LvPoint(.58f,.43f))
                for((a,b)in listOf(.04f to .1f,.5f to .5f,.87f to .9f)){
                    val screen=LvPoint(v.visible.l+a*v.visible.w,v.visible.t+b*v.visible.h)
                    val src=requireNotNull(v.fromScreen(screen));val result=v.toScreen(src)
                    assertEquals(screen.x,result.x,.001f);assertEquals(screen.y,result.y,.001f);tested++
                }
                assertNull(v.fromScreen(LvPoint(-.1f,0f)))
                if(!fill&&v.visible.t>0)assertNull(v.fromScreen(LvPoint(sw/2,v.visible.t-.1f)))
                if(!fill&&v.visible.l>0)assertNull(v.fromScreen(LvPoint(v.visible.l-.1f,sh/2)))
                val p=v.pan(80f,-20f)
                assertTrue(p.x in v.half..1-v.half&&p.y in v.half..1-v.half)
            }
        assertEquals(576,tested)
    }
    @Test fun zebraOnlyHighlightsAndDoesNotMutateSample() {
        val p=IntArray(96){if(it%2==0)0xff101010.toInt() else 0xffeeeeee.toInt()}
        val before=p.copyOf()
        val z=ZebraMask.overlay(p,16,6,90)
        assertArrayEquals(before,p)
        assertTrue(z.indices.all {i-> (z[i]==0)==(i%2==0) })
        assertTrue(ZebraMask.overlay(p,16,6,100).all{it==0})
    }
}