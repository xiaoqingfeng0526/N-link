package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test

/** Real prepared-field renderer with deterministic deltas, no detector, weights, storage or network. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PeopleRender282Test {
    private val sha="a".repeat(64)
    private val frame=FrameKey(sha,24,8,1,"optics-off",PortraitHost.ANALYSIS)
    private val regions=listOf(1,7,13,19).mapIndexed{i,x->
        Faces.Region(Rect(x,1,x+4,7),ByteArray(24){-1},.98f,i)
    }
    private val catalog=PixelMasterEngine.catalog24(frame,24,8,regions)
    private val algorithms=PixelMasterEngine().use{it.capabilities()}
    private fun step(id:String,amount:Float)=algorithms.single{it.id==id}.let{
        PortraitLayer(id,it.revision,it.modelPackSha256,amount,Target.MAIN_FACE)
    }
    private fun bind(vararg pairs:Pair<Int,PortraitLayer>)=
        PortraitLayer.bindPeople282(sha,catalog,linkedMapOf(*pairs))!!
    private fun restore(p:PortraitLayer)=FinishJson.readColorLayer(FinishJson.toJson(ColorLayer(portrait=p))).portrait!!
    private fun prepared(p:PortraitLayer,blocked:Set<Int> = emptySet()):PreparedPortrait {
        val field=PortraitCore.Field(24,8)
        val delta=when(p.algorithm){"textured"->40f;"neutral_gray"->-20f;else->8f}
        // Include an unregistered bystander and dormant patches as in a retargeted session.
        for(r in regions)if(r.id !in blocked){
            field.patches.add(PortraitCore.Patch(r,ShortArray(r.alpha.size*3){PortraitCore.quant(delta)}))
        }
        return PixelMasterEngine.preparedField(frame,algorithms.single(p::selects),field,catalog,
            min208=p.minFacePercent,blocked208=blocked)
    }
    private fun source(h:Int=8)=Bitmap.createBitmap(24,h,Bitmap.Config.ARGB_8888).apply{
        setHasAlpha(false);eraseColor(0xff646464.toInt())
    }
    private fun pixels(b:Bitmap)=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
    private fun session(layer:PortraitLayer,blocked:Set<Int> = emptySet()):PortraitHost.Session{
        val fields=layer.steps.map{prepared(it,blocked)}
        return PortraitHost.Session(null,fields.first(),frame,Outcome.READY,peers=fields.drop(1),
            modelEpoch12=PortraitHost.exportModelGeneration12())
    }

    @Test fun groupPerFaceStrengthVariantsPreviewExportAndDetachedStrips(){
        val p=bind(2 to step("neutral_gray",.75f),1 to step("textured",.25f),
            0 to PortraitLayer.combine(listOf(step("textured",.80f),step("face_skin_unify",.5f)))!!)
        assertTrue(p.personBound282)
        assertEquals(p,restore(p))
        assertEquals(3,p.steps.size)
        val smooth=p.steps.single{it.algorithm=="textured"}
        assertEquals(listOf(0,1),smooth.selected)
        assertEquals(listOf(.8f,.25f),smooth.faceStrengths282)
        assertNull(p.forOtherPhoto())
        assertNull(p.portableAuto282())
        assertThrows(IllegalArgumentException::class.java){p.forAuto()}
        val next=bind(2 to step("neutral_gray",.75f),1 to step("textured",.8f),
            0 to PortraitLayer.combine(listOf(step("textured",.25f),step("face_skin_unify",.5f)))!!)
        assertNotEquals(p,next)
        assertEquals(p.analysisKey(),next.analysisKey())
        val b=source()
        session(p).use{session->
            val full=pixels(session.render(b,frame.bounds,p){})
            assertArrayEquals(full,pixels(session.renderPreview(b,frame.bounds,p){}))
            val second=pixels(session.render(b,frame.bounds,next){})
            for(i in full.indices){
                val x=i%24
                val y=i/24
                val id=regions.indexOfFirst{it.rect.contains(x,y)}
                val value=when(id){0->136;1->110;2->85;else->100}
                assertEquals("pixel $i",0xff000000.toInt() or (value*0x10101),full[i])
                assertEquals(when(id){0->114;1->132;else->value},second[i] and 255)
            }
            assertTrue(pixels(b).all{it==0xff646464.toInt()})
            val (owner,bytes)=requireNotNull(session.detachSparse())
            assertTrue(bytes>0)
            owner.use{
                it.borrowSparse().use{ticket->
                    val rows=(0..7 step 2).flatMap{y->
                        pixels(ticket.render(source(2),RectPx(0,y,24,2),p){}).toList()
                    }
                    assertArrayEquals(full,rows.toIntArray())
                }
            }
        }
    }
    @Test fun filteredFirstFaceNeverShiftsSecondPersonsAmount(){
        val p=bind(0 to step("textured",.8f),2 to step("textured",.25f)).copy(minFacePercent=10)
        session(p,setOf(0)).use{
            val out=pixels(it.render(source(),frame.bounds,p){})
            assertEquals(100,out[24+1] and 255)
            assertEquals(110,out[24+13] and 255)
        }
    }
    @Test fun allNineVariantsSurviveSerializationAndAreSelectedOnce(){
        val p=bind(
            0 to PortraitLayer.combine(listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead").map{step(it,.5f)})!!,
            1 to PortraitLayer.combine(listOf("neutral_gray","face_skin_affine187","face_wrinkles","face_blemish").map{step(it,.25f)})!!,
            2 to step("face_textured_smooth",.75f))
        assertEquals(PortraitLayer.MAX_STEPS282,p.steps.size)
        assertEquals(p,restore(p))
        session(p).use{session->
            val out=pixels(session.renderPreview(source(),frame.bounds,p){})
            assertEquals(132,out[24+1] and 255)
            assertEquals(101,out[24+7] and 255)
            assertEquals(106,out[24+13] and 255)
            assertEquals(100,out[24+19] and 255)
        }
    }
    @Test fun rejectUnanchoredDuplicatesInvalidAmountsWrongFileAndStaleCatalogue(){
        val p=bind(0 to step("textured",.8f),1 to step("textured",.25f))
        val conflict=bind(1 to step("neutral_gray",.7f))
        assertThrows(IllegalArgumentException::class.java){PortraitLayer.combine(listOf(p,conflict))}
        assertThrows(IllegalArgumentException::class.java){PortraitLayer.combine(listOf(p,step("wrinkles_v2",.5f)))}
        assertThrows(IllegalArgumentException::class.java){p.copy(anchor183=null)}
        assertThrows(IllegalArgumentException::class.java){p.copy(selected=p.selected.reversed())}
        for(amount in listOf(Float.NaN,-.001f,1.1f,0f)){
            assertThrows(IllegalArgumentException::class.java){p.copy(faceStrengths282=listOf(.2f,amount))}
        }
        assertThrows(IllegalArgumentException::class.java){bind(0 to p)}
        assertThrows(IllegalArgumentException::class.java){bind(0 to step("textured",.9f).copy(nativeTexture=true))}
        assertThrows(IllegalArgumentException::class.java){bind(0 to step("body_skin_unify",.7f))}
        assertThrows(IllegalArgumentException::class.java){bind(4 to step("textured",.7f))}
        assertThrows(IllegalArgumentException::class.java){p.checkFaces183("b".repeat(64),catalog)}
        assertThrows(IllegalArgumentException::class.java){p.checkFaces183(sha,catalog.dropLast(1))}
        val other=catalog.mapIndexed{i,f->f.copy(bounds=catalog[(i+1)%4].bounds)}
        assertThrows(IllegalArgumentException::class.java){p.checkFaces183(sha,other)}
        assertNull(PortraitLayer.bindPeople282(sha,catalog,emptyMap()))
    }
}
