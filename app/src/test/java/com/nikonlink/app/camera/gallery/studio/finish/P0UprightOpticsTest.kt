package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class P0UprightOpticsTest {
    private val guides=listOf(PerspectiveGuide(.27f,.05f,.17f,.95f),PerspectiveGuide(.73f,.05f,.83f,.95f))
    @Test fun guidedVanishingPairStraightensAndConstraintsKeepCornersInSource() {
        val result=LightCraftUpright.guided(guides,960,640,true)
        val good=requireNotNull(result.perspective)
        assertEquals(2,result.vertical)
        val m=good.warp(960,640)!!
        val lines=LightCraftUpright.guideLines(guides,960,640)
        for(s in lines){
            val a=m.map(s.a.x,s.a.y);val b=m.map(s.b.x,s.b.y)
            assertEquals(a.x,b.x,.000002)
        }
        assertTrue(abs(m.values[7])>.001)
        val inv=m.inverse()!!
        for (x in listOf(-1.0,1.0))for(y in listOf(-2.0/3.0,2.0/3.0)){
            val p=inv.map(x,y)
            assertTrue(abs(p.x)<=1.00000001 && abs(p.y)<=2.0/3+1e-8)
        }
        val photo=FinishRecipe(photoCrop=PhotoCrop(turns=1,flipY=true,perspective=good))
        assertEquals(photo,FinishJson.fromJson(JSONObject(FinishJson.toJson(photo).toString())))
        assertEquals(PhotoCrop(),photo.applyTo(FinishRecipe(),RecipeScope.ALL).photoCrop)
        assertTrue(requireNotNull(JpegStreaming.unsupported(photo)).contains("透视"))
        assertNull(LightCraftUpright.guided(guides.take(1),960,640,true).perspective)
        assertNull(LightCraftUpright.guided(List(2){PerspectiveGuide(.5f,.5f,.5f,.5f)},960,640,true).perspective)
    }
    @Test fun gradientFamilyPositiveAndFlatOrInsideSceneVanishingNegative() {
        val w=320;val h=240
        val no=FloatArray(w*h){.3f}
        assertTrue(LightCraftUpright.detect(no,w,h).isEmpty())
        val lines=FloatArray(w*h){ i ->
            val y=i/w;val x=i%w
            val v=listOf(-.42,-.22,.22,.42).any { a ->
                val anchor=w*.5+a*w*(1+(y-h*.5)*.0015)
                abs(x-anchor)<1.8
            }
            if(v)1f else .06f
        }
        val s=LightCraftUpright.detect(lines,w,h)
        assertTrue(s.size>=6)
        val auto=LightCraftUpright.solve(s,w,h)
        assertNotNull(auto.perspective)
        val inward=(-3..3).filter{it!=0}.map { t->WSegment(WPoint(.09*t,.08),WPoint(.21*t,.64)) }
        assertNull(LightCraftUpright.solve(inward,w,h).perspective)
    }

    @Test fun opticalBandsAreExactlyIndependentAndColorBranchesStayDistinct() {
        val w=233;val h=171
        val source=IntArray(w*h){i->if(i%w in 100..124 && i/w in 70..92) 0xffd6faff.toInt() else 0xff222222.toInt()}
        fun run(cfg:DevelopFinish,rows:Int):IntArray {
            val f=OpenEmulsionOptics.Field(w,h,cfg);val out=IntArray(w*h)
            for(y in 0 until h step rows){val n=minOf(rows,h-y);f.feed(source.copyOfRange(y*w,(y+n)*w),y,n)}
            f.finish {}
            for(y in 0 until h step rows){
                val n=minOf(rows,h-y);val a=source.copyOfRange(y*w,(y+n)*w)
                val cooked=a.copyOf();f.row(cooked,a,y);cooked.copyInto(out,y*w)
            }
            return out
        }
        val b=run(DevelopFinish(bloom=50f),11)
        val a=run(DevelopFinish(halation=50f),33)
        val both=run(DevelopFinish(bloom=50f,halation=50f),47)
        assertArrayEquals(both,run(DevelopFinish(bloom=50f,halation=50f),96))
        assertArrayEquals(both,run(DevelopFinish(bloom=50f,halation=50f),13))
        val p=83*w+96
        assertNotEquals(source[p],b[p]);assertNotEquals(source[p],a[p])
        assertTrue((b[p] and 255) > (b[p] ushr 16 and 255))
        assertTrue((a[p] and 255) < (a[p] ushr 16 and 255))
        assertEquals(source[0],both[0])
    }
}
