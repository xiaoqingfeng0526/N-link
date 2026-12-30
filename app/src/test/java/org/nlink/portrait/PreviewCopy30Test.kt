package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PreviewCopy30Test {
    private val frame=FrameKey("a".repeat(64),8281,5503,1,"off","neutral")
    private val models=PixelMasterEngine().use{it.capabilities()}
    private fun layer(id:String,strength:Float,selected:List<Int>):PortraitLayer {
        val a=models.single{it.id==id}
        return PortraitLayer(id,a.revision,a.modelPackSha256,strength,Target.SELECTED_THIS_IMAGE,frame.sourceSha256,selected)
    }
    private val steps=listOf(layer("textured",.5f,listOf(0,1)),layer("face_skin_unify",.25f,listOf(0)),
        layer("blemish_multihead",1f,listOf(2)))
    private val recipe=requireNotNull(PortraitLayer.combine(steps))
    // Exercise the fast path independently of how much heap earlier Robolectric classes held.
    private fun session(budget:Long=96L shl 20):PortraitHost.Session {
        val fields=steps.mapIndexed{n,s->
            val f=PortraitCore.Field(77,49)
            listOf(Rect(1,1,49,13),Rect(23,2,66,17),Rect(17,31,71,49)).forEachIndexed{i,r->
                val region=Faces.Region(r,ByteArray(r.width()*r.height()){-1},.9f,i)
                val c=when(n){0->if(i==0)43f else -43f;1->-22f;else->10.5f}
                f.patches.add(PortraitCore.Patch(region,ShortArray(r.width()*r.height()*3){PortraitCore.quant(c)}))
            }
            PixelMasterEngine.preparedField(frame,models.single{s.selects(it)},f,previewBudget={budget})
        }
        return PortraitHost.Session(null,fields.first(),frame,Outcome.READY,peers=fields.drop(1))
    }
    private fun source(w:Int=77,h:Int=49)=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply{
        setHasAlpha(false)
        val colors=IntArray(w*h){if(it%2==0)0xfff3f7ff.toInt() else 0xff001003.toInt()}
        setPixels(colors,0,w,0,0,w,h)
        assertTrue("fixture $config alpha="+hasAlpha()+" srgb="+colorSpace?.isSrgb+" gain="+hasGainmap(),
            StrengthRaster.supported(this) && !hasGainmap())
    }
    private fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
    private fun classic(s:PortraitHost.Session,b:Bitmap,p:PortraitLayer):IntArray {
        val saved=PixelMasterEngine.previewStackDisabled30
        try{
            PixelMasterEngine.previewStackDisabled30=true
            val old=s.renderPreview(b,frame.bounds,p){}
            return pixels(old).also{if(old!==b)old.recycle()}
        }finally{PixelMasterEngine.previewStackDisabled30=saved}
    }
    @Test fun stackMatchesClassicAndHandoffIsDetached(){
        for((w,h) in listOf(77 to 49, 103 to 117, 257 to 135, 35 to 29)) {
            val src=source(w,h)
            val base=pixels(src)
            session().use{s->
                for(k in listOf(.5f,.133f,.99f,.5f)){
                    val p=recipe.copy(strength=k)
                    val expected=classic(s,src,p)
                    var called=0
                    val result=s.renderPreview(src,frame.bounds,p,{}) {buf,ranges->
                        called++
                        assertArrayEquals(expected,buf)
                        if(w==77)assertArrayEquals(intArrayOf(1,17,31,49),ranges)
                        for(y in 0 until h) if(ranges.indices.step(2).none{j->y in ranges[j] until ranges[j+1]})
                            for(x in 0 until w)assertEquals(base[y*w+x],buf[y*w+x])
                        buf.fill(0)
                    }
                    assertEquals(1,called)
                    var received=0
                    val owner=s.renderPreview(src,frame.bounds,p,{},true){buf,_->
                        received++
                        assertArrayEquals(expected,buf)
                    }
                    assertEquals(1,received)
                    assertSame(src,owner)
                    assertFalse(expected.contentEquals(base))
                    assertArrayEquals(expected,pixels(result))
                    assertArrayEquals(base,pixels(src))
                    result.recycle()
                }
            }
        }
    }
    @Test fun cancellationAndThrowNeverTouchNeutralOrPriorResult(){
        val src=source()
        val base=pixels(src)
        session().use{s->
            val expected=classic(s,src,recipe)
            val prior=s.renderPreview(src,frame.bounds,recipe){}
            var checks=0
            val failed=runCatching {
                s.renderPreview(src,frame.bounds,recipe,{if(++checks==72)throw CancellationException()}){
                    _,_->fail("published a partial bitmap")
                }
            }.exceptionOrNull()
            assertTrue(failed is InterruptedException || failed is CancellationException)
            assertEquals(72,checks)
            val stop=IllegalStateException("callback")
            assertSame(stop,runCatching{s.renderPreview(src,frame.bounds,recipe,{}){_,_->throw stop}}.exceptionOrNull())
            assertArrayEquals(base,pixels(src))
            assertArrayEquals(expected,pixels(prior))
            assertArrayEquals(expected,pixels(s.renderPreview(src,frame.bounds,recipe){}))
        }
    }
    @Test fun lowHeapUsesReferenceWithoutHandoffOrInputMutation(){
        val src=source()
        val before=pixels(src)
        val reference=session().use { pixels(it.render(src,frame.bounds,recipe){}) }
        session(47L shl 20).use { s->
            val output=s.renderPreview(src,frame.bounds,recipe,{},true){_,_->fail("low-memory handoff")}
            assertArrayEquals(reference,pixels(output))
            assertArrayEquals(before,pixels(src))
        }
    }
    @Test fun unsupportedAndSinglePassDoNotPublishHandoff(){
        val src=source()
        session().use{s->
            src.setHasAlpha(true)
            val expected=classic(s,src,recipe)
            val fallback=s.renderPreview(src,frame.bounds,recipe,{}){_,_->fail("fallback handoff")}
            assertArrayEquals(expected,pixels(fallback))
        }
        val f=PortraitCore.Field(77,49)
        val r=Rect(1,1,12,16)
        f.patches.add(PortraitCore.Patch(Faces.Region(r,ByteArray(165){-1},.9f,0),ShortArray(495){128}))
        val m=models.single{it.id=="textured"}
        val p=layer("textured",.7f,listOf(0))
        val field=PixelMasterEngine.preparedField(frame,m,f)
        src.setHasAlpha(false)
        PortraitHost.Session(null,field,frame,Outcome.READY).use{s->
            val expected=classic(s,src,p)
            val output=s.renderPreview(src,frame.bounds,p,{}){_,_->fail("single handoff")}
            assertArrayEquals(expected,pixels(output))
        }
    }

    @Test fun borrowedStack37MatchesClassicAndSparsePatchAfterChanges(){
        val src=source()
        val w=src.width
        val h=src.height
        val base=pixels(src)
        val work=com.nikonlink.portrait.pixelmaster.StackRows37()
        val neutral=AesCoefficients(FloatArray(6){(it%2).toFloat()},FloatArray(12),FloatArray(12*8),2,2,2,2)
        val look=AesLook(AesStyle.FLUX.wireId,.55f,1f)
        val aa=requireNotNull(PortraitLayer.combine(steps.map{it.copy(selected=listOf(0))}))
        val bb=requireNotNull(PortraitLayer.combine(steps.map{it.copy(selected=listOf(2))}))
        session().use{s->
            val settled=s.renderPreview(src,frame.bounds,recipe){}
            val frozen=pixels(settled)
            val patch=requireNotNull(SparseAes25.capture(src,settled){})
            val prior=mutableListOf<Pair<Bitmap,IntArray>>()
            for((i,profile)in listOf(aa,bb,aa,recipe).withIndex()){
                val expected=classic(s,src,profile)
                val borrow=work.Borrow()
                assertSame(src,s.renderPreview(src,frame.bounds,profile,{},true,borrow))
                assertEquals(listOf(h,12,18,12)[i],borrow.readRows)
                assertArrayEquals(expected,borrow.pixels)
                val output=requireNotNull(patch.patch(src,src,settled,neutral,look,{},borrow.pixels,borrow.spans){})
                borrow.release(100L shl 20)
                assertNull(borrow.pixels)
                assertArrayEquals(expected,pixels(output))
                prior.add(output to expected)
                assertArrayEquals(base,pixels(src))
                assertArrayEquals(frozen,pixels(settled))
                for((bmp,ref)in prior)assertArrayEquals(ref,pixels(bmp))
            }
            prior.forEach{it.first.recycle()}
            settled.recycle()
        }
    }

    @Test fun cancelledAndReenteredBorrow37CannotSharePixels(){
        val src=source()
        val work=com.nikonlink.portrait.pixelmaster.StackRows37()
        val layer=requireNotNull(PortraitLayer.combine(steps.map{it.copy(selected=listOf(0))}))
        val free=100L shl 20
        session().use{s->
            fun draw(b:Bitmap,rows:Int,heap:Long=free){
                val borrow=work.Borrow()
                assertSame(b,s.renderPreview(b,frame.bounds,layer,{},true,borrow))
                assertEquals(rows,borrow.readRows)
                assertArrayEquals(classic(s,b,layer),borrow.pixels)
                borrow.release(heap)
            }
            draw(src,49)
            val aborted=work.Borrow()
            var checks=0
            val failure=runCatching{s.renderPreview(src,frame.bounds,layer,{
                if(aborted.readRows>0&&++checks==35)throw CancellationException()
            },true,aborted)}.exceptionOrNull()
            assertTrue(failure is InterruptedException || failure is CancellationException)
            assertEquals(12,aborted.readRows)
            assertNull(aborted.pixels)
            draw(src,49)
            // A second owner begins before the first frame is handed back. No aliasing.
            val first=work.Borrow()
            s.renderPreview(src,frame.bounds,layer,{},true,first)
            val content=requireNotNull(first.pixels).clone()
            draw(src,49)
            assertArrayEquals(content,first.pixels)
            first.release(free)
            draw(src,12,0)
            draw(src,49)
            draw(source(),49)
            // A new anchor after clearDraft must start cold even on the same input.
            val cold=com.nikonlink.portrait.pixelmaster.StackRows37().Borrow()
            s.renderPreview(src,frame.bounds,layer,{},true,cold)
            assertEquals(49,cold.readRows)
        }
    }

    @Test fun differentGeneration37CannotReuseEvenWhenOutsideDirtyRows(){
        val work=com.nikonlink.portrait.pixelmaster.StackRows37()
        val src=source()
        val first=work.Borrow()
        val original=src.generationId
        val p=first.take(src,original)
        p[10]=1
        first(p,intArrayOf(0,1))
        first.release(100L shl 20)
        // Robolectric's legacy Android Bitmap shadow does not reliably advance generationId.
        src.setPixel(30,40,0xffbbccdd.toInt())
        val next=work.Borrow()
        val actual=next.take(src,original+1)
        assertEquals(src.height,next.readRows)
        assertArrayEquals(pixels(src),actual)
    }
}
