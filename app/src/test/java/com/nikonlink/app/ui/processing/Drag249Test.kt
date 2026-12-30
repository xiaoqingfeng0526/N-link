package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.finish.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Drag249Test {
    private val layer=PortraitLayer("textured","1","b".repeat(64),.4f)
    private fun request(n:Int, p:PortraitLayer?=null)=EditorPreviewRequest(
        FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=n/10f)),portrait=p)),true,true,n.toLong(),4)

    @Test fun sameGestureOnly(){
        val a=request(1)
        val b=request(2)
        assertTrue(a.mergeRaw249(b))
        for (bad in listOf(b.copy(epoch=5), b.copy(dragging=false),b.copy(fit=false),b.copy(clock=0),
            b.copy(recipe=b.recipe.copy(color=b.recipe.color.copy(adjust=Adjust(basic=BasicAdjust(exposure=.2f,temperature=12f))))),
            b.copy(recipe=b.recipe.copy(export=b.recipe.export.copy(ultraHdr=true))),request(2,layer))){
            assertFalse(a.mergeRaw249(bad))
        }
        val start=request(2,layer)
        val next=request(2,layer.copy(strength=.8f)).copy(clock=3)
        assertTrue(start.mergeRaw249(next))
        for(bad in listOf(layer.copy(strength=0f),layer.copy(models="a".repeat(64)),
            layer.copy(minFacePercent=5),layer.copy(revision="2"),layer.copy(target=com.nikonlink.portrait.api.Target.MAIN_FACE))){
            assertFalse(start.mergeRaw249(request(2,bad).copy(clock=3)))
        }
        assertFalse(start.mergeRaw249(request(3,layer.copy(strength=.5f))))
    }

    @Test fun busyFrameFinishesThenLatestWins()=runBlocking {
        withTimeout(5000) {
            val q=Channel<Int?>(Channel.RENDEZVOUS)
            val start=CompletableDeferred<Unit>()
            val end=CompletableDeferred<Unit>()
            val done=mutableListOf<Int>()
            val child=launch {
                q.receiveAsFlow().collectDrag249({a,b->b>a}) {
                    if(it==1){ start.complete(Unit);end.await() }
                    done+=it
                }
            }
            q.send(1);start.await()
            for (n in 2..60)q.send(n)
            yield()
            q.close()
            end.complete(Unit);child.join()
            assertEquals(listOf(1,60),done)
        }
    }

    @Test fun releaseSurfaceAndPhotoBarriers()=runBlocking {
        withTimeout(5000){
            val q=Channel<Int?>(Channel.RENDEZVOUS)
            val held=Channel<Int>(Channel.UNLIMITED)
            val events=mutableListOf<String>()
            val child=launch {
                q.receiveAsFlow().collectDrag249({a,b->a>0 && b>a}){
                    if(it>0)try{
                        held.send(it)
                        awaitCancellation()
                    }finally{events+="cancel$it"}
                    else events+="exact$it"
                }
            }
            q.send(1);assertEquals(1,held.receive());q.send(2);q.send(null)
            q.send(3);assertEquals(3,held.receive());q.send(4);q.send(-1)
            q.send(5);assertEquals(5,held.receive());child.cancelAndJoin()
            assertEquals(listOf("cancel1","cancel3","exact-1","cancel5"),events)
        }
    }

    @Test fun staleBitmapCannotReplaceReleaseOrEnterDetail(){
        val b=Bitmap.createBitmap(8,6,Bitmap.Config.ARGB_8888)
        val input=FinishIo.Decoded(b,FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","sample.NEF"),"",1f,"",1280,
            rawPreview=NikonRaw.Preview(8,6,FloatArray(144)))
        val next=request(3)
        val image=StudioImage().also{
            it.input=input;it.previewEpoch=4;it.dragging=true;it.recipe=next.recipe;it.previewRequest=next
        }
        val tmp=b.copy(b.config!!,false)
        try{
            assertFalse(image.interimRaw249(input.copy(),request(2),tmp))
            assertTrue(image.interimRaw249(input,request(2),tmp))
            assertSame(tmp,image.output)
            assertEquals(request(2).recipe,image.cpuOutputRecipe)
            assertNull(image.settledColorRequest)
            image.livePrimed=true;assertFalse(image.interimRaw249(input,request(2),tmp));image.livePrimed=false
            val release=next.copy(dragging=false,epoch=5)
            image.previewEpoch=5;image.dragging=false;image.previewRequest=release
            assertTrue(image.commitRawFrame162(input,release,b,false))
            assertFalse(image.interimRaw249(input,next,tmp))
            assertSame(b,image.output)
            assertEquals(release,image.settledColorRequest)
        }finally{b.recycle();tmp.recycle()}
    }
}
