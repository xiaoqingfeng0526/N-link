package org.nlink.portrait

import android.graphics.Bitmap
import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.BodyStep46
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class BodyCatalog59Test {
    private val frame=FrameKey("a".repeat(64),256,256,1,"off","59")
    private val algorithms=PixelMasterEngine().use{it.capabilities()}
    private val face=algorithms.single{it.id=="face_skin_unify"}
    private val body=algorithms.single{it.id==Body46.EFFECT}
    private fun layer(a:Algorithm)=PortraitLayer(a.id,a.revision,a.modelPackSha256,1f,Target.MAIN_FACE)
    private val both=requireNotNull(PortraitLayer.combine(listOf(layer(face),layer(body))))
    private val targets=both.steps.map { Selection(it.target,it.selected) }
    private val neighbor=Rect(99,148,145,196)
    private fun region(r:Rect,id:Int)=Faces.Region(r,ByteArray(r.width()*r.height()){-1},.99f,id)
    private val first=region(Rect(16,20,145,145),0)
    private fun session(ranked:Boolean,empty:Boolean=false,rejected:Boolean=false,
                        epoch:Long?=null):PortraitHost.Session{
        val regions=if(empty)emptyList() else if(ranked)listOf(first) else listOf(first,region(neighbor,1))
        val catalog=PixelMasterEngine.catalog24(frame,256,256,regions)
        val field=PortraitCore.Field(256,256)
        if(!empty)field.patches.add(PortraitCore.Patch(first,ShortArray(first.alpha.size*3){1024}))
        val mask=ByteArray(256*256)
        for(y in 115 until 230)for(x in 70 until 155)mask[y*256+x]=-1
        val output=if(rejected)Body46.Prepared.rejected(frame,Body46.State.MULTIPLE_FACES)
            else Body46.Prepared(frame,Body46.State.READY,mask,BodySkin46.Window(mask,256,256),ShortArray(3*512*512){1280})
        return PortraitHost.Session(null,PixelMasterEngine.preparedField(frame,face,field,catalog),frame,
            Outcome.READY,modelEpoch12=epoch,peers=listOf(BodyStep46(body,catalog,output,targets)))
    }
    @Test fun rankedIsFaceOnlyEvenWithoutSkinGuard(){
        for(phase in listOf("FinalBinder","Shape48","AesSeed")){
            assertFalse(PortraitHost.rankMain59(both,phase,false,false))
            assertTrue(PortraitHost.rankMain59(layer(face),phase,false,false))
            assertFalse(PortraitHost.rankMain59(layer(face),phase,false,true))
        }
        assertFalse(PixelMasterEngine.mainOnly59(true,-1,true,targets))
        assertTrue(PixelMasterEngine.mainOnly59(true,-1,false,targets.take(1)))
        assertFalse(PixelMasterEngine.mainOnly59(true,-1,false,listOf(Selection(Target.ALL_RELIABLE))))
    }
    @Test fun autoAndPreviewPreserveNeighborWithoutProtection(){
        val recipe=FinishRecipe(color=ColorLayer(portrait=both))
        val saved=FinishJson.fromJson(FinishJson.toJson(recipe))
        val auto=requireNotNull(AutoStudio(true,StudioSource.CURRENT,saved,saved.export).recipe(saved,null))
        assertNull(auto.color.skinGuard)
        assertEquals(both,auto.color.portrait)
        val src=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888)
        src.eraseColor(0xff505050.toInt())
        fun draw(preview:Boolean,forceOld:Boolean=false):IntArray{
            val p=if(preview)both else requireNotNull(auto.color.portrait)
            val request=PortraitHost.rankMain59(p,if(preview)null else "FinalBinder",preview,false)
            val ranked=forceOld || PixelMasterEngine.mainOnly59(request,if(preview)0 else -1,true,targets)
            return session(ranked).use { s ->
                val image=if(preview)s.renderPreview(src,frame.bounds,p){} else s.render(src,frame.bounds,p){}
                val pixels=Faces.pixels(image)
                if(image!==src)image.recycle()
                pixels
            }
        }
        val input=Faces.pixels(src)
        val preview=draw(true)
        val export=draw(false)
        val old=draw(false,true)
        assertArrayEquals(preview,export)
        fun changed(r:Rect,out:IntArray)=out.indices.count{i->r.contains(i%256,i/256)&&out[i]!=input[i]}
        assertTrue(changed(neighbor,old)>0)
        assertEquals(0,changed(neighbor,export))
        assertTrue(changed(Rect(25,35,95,100),export)>0)
        assertTrue(changed(Rect(75,200,145,222),export)>0)
        src.recycle()
    }
    @Test fun partialSeedMustRebindToDeliverWarnings(){
        session(false,rejected=true).use{assertNull(it.detachSparse())}
        session(false,empty=true).use{assertNull(it.detachSparse())}
        session(false).use{owner->
            requireNotNull(owner.detachSparse()).first.use{it.borrowSparse().use{borrowed->assertEquals(2,borrowed.faces.size)}}
        }
    }

    @Test fun ticket120PreservesPixelsAndWarningsAcrossRetry(){
        val src=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888)
        src.eraseColor(0xff505050.toInt())
        val epoch=PortraitHost.exportModelGeneration12()
        fun draw(s:PortraitHost.Session):IntArray{
            val result=s.render(src,frame.bounds,both){}
            return Faces.pixels(result).also{if(result!==src)result.recycle()}
        }
        for(empty in listOf(false,true))for(skip in listOf(false,true)){
            val expected=mutableListOf<String>()
            if(empty)expected.add("未确认面部肤区，已跳过脸部调整。身体匀肤单独判断。")
            if(skip)expected.add("多人肤区无法分开确认，身体匀肤已跳过。")
            val stock=session(false,empty,skip).use{draw(it)}
            if(empty&&skip)assertArrayEquals(Faces.pixels(src),stock)
            else assertFalse(Faces.pixels(src).contentEquals(stock))
            val (owner,bytes)=session(false,empty,skip,epoch).use{
                draw(it)
                requireNotNull(it.detachExport120(both))
            }
            assertTrue(bytes in 1L..(8L shl 20))
            owner.use{
                val messages=mutableListOf<String>()
                if(expected.isNotEmpty())assertThrows(IllegalStateException::class.java){it.borrowSparse()}
                repeat(2){ _ ->
                    it.borrowExport120({}){message->messages.add(message)}.use{borrow->
                        assertArrayEquals(stock,draw(borrow))
                    }
                    assertEquals(expected,messages)
                }
            }
            assertThrows(IllegalStateException::class.java){owner.borrowExport120({}){}}
        }
        src.recycle()
    }

    @Test fun cancelBetweenWarningsDoesNotLoseSecondMessage(){
        val epoch=PortraitHost.exportModelGeneration12()
        val field=session(false,true,true,epoch).use{requireNotNull(it.detachExport120(both)).first}
        val events=mutableListOf<String>()
        field.use{
            assertThrows(java.util.concurrent.CancellationException::class.java){
                it.borrowExport120({if(events.size==1)throw java.util.concurrent.CancellationException()}){
                    message->events.add(message)
                }
            }
            assertEquals(1,events.size)
            it.borrowExport120({}){message->events.add(message)}.close()
            assertEquals(2,events.toSet().size)
            assertEquals(2,events.size)
        }
    }
    @Test fun mismatchedEpochTargetOrShapeCannotStealSeed(){
        val epoch=PortraitHost.exportModelGeneration12()
        session(false,true,true,epoch+1).use{
            assertThrows(PortraitHost.Unavailable::class.java){it.detachExport120(both)}
        }
        session(false,true,true,epoch).use{
            assertThrows(IllegalArgumentException::class.java){it.detachExport120(layer(face))}
            assertThrows(IllegalArgumentException::class.java){it.detachExport120(both.copy(target=Target.ALL_RELIABLE))}
            val owner=requireNotNull(it.detachExport120(both)).first
            val borrowed=owner.borrowExport120({}){}
            owner.close()
            val src=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888)
            borrowed.use{b->assertThrows(IllegalStateException::class.java){ b.render(src,frame.bounds,both){} }}
            src.recycle()
        }
    }
    @Test fun budget120HeadroomBoundaries(){
        val m=1L shl 20
        val safe=JpegPacket76.Pressure(1024*m,false,1,20*m,QueuedMonitorPressure.PASSIVE,0L,1)
        assertTrue(PortraitHost.fits120(12*m,77*m,safe))
        assertFalse(PortraitHost.fits120(12*m+1,100*m,safe))
        assertFalse(PortraitHost.fits120(12*m,76*m,safe))
        for(p in listOf(safe.copy(low=true),safe.copy(thermal=2),safe.copy(thermal=-1),
            safe.copy(held=501*m),safe.copy(held=Long.MAX_VALUE),safe.copy(available=-1)))
            assertFalse(PortraitHost.fits120(12*m,100*m,p))
    }
}
