package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

class PortraitRoute190Test {
    @get:Rule val temp=TemporaryFolder()
    private val layer=PortraitLayer("textured","r","a".repeat(64),.7f)
    private val r=FinishRecipe(color=ColorLayer(portrait=layer))
    private fun recipe(id:String)=r.copy(color=r.color.copy(portrait=layer.copy(algorithm=id)))
    @Test fun directedByRealRecipeOnly(){
        for(id in listOf("textured","neutral_gray","face_skin_unify")){
            assertTrue(PortraitRoute190.eligible("unseen.NEF",recipe(id)))
            assertTrue(PortraitRoute190.eligible("another.nef",recipe(id).copy(export=ExportLayer(format=StillFormat129.PNG))))
        }
        for(id in listOf("face_skin_affine187","wrinkles_v2","blemish_multihead"))
            assertFalse(PortraitRoute190.eligible("A.NEF",recipe(id)))
        assertFalse(PortraitRoute190.eligible("file.jpg",r))
        assertFalse(PortraitRoute190.eligible("x.nef",r.copy(export=r.export.copy(ultraHdr=true))))
        assertFalse(PortraitRoute190.eligible("x.nef",r.copy(color=r.color.copy(portrait=layer.copy(strength=0f)))))
        assertFalse(PortraitRoute190.eligible("x.nef",FinishRecipe()))
    }

    // Use the same private key type plus the real bounded memo, with no neural inference.
    private fun upstream(strict:Boolean,epoch:Long=11):Any {
        val k=Class.forName("com.nikonlink.app.camera.gallery.studio.finish.FinishIo\$AesAnalysisInput")
        return k.declaredConstructors.single{it.parameterCount==7}.apply{isAccessible=true}
            .newInstance(RawDevelopMode.LINEAR,BasicAdjust(),layer,epoch,r.photoCrop,true,PortraitRoute190.revision(strict))
    }
    @Test fun predictionIsKeyedByRouteAndEpochAndMustPassFinalGuard(){
        val memo=AesPredictionMemo12<Any,String>()
        var runs=0
        fun take(strict:Boolean,epoch:Long=11):String=memo.obtain(upstream(strict,epoch),{},{
            runs++;if(strict)"htp" else "cpu"
        },{})
        assertEquals("cpu",take(false))
        assertNull(memo.cached139(upstream(true)))
        assertEquals("htp",take(true))
        assertEquals("cpu",take(false))
        assertEquals("htp",take(true))
        assertEquals(2,runs)
        assertEquals("cpu",take(false,12))
        assertNull(memo.cached139(upstream(true,12)))
        var failed=false
        assertThrows(IllegalStateException::class.java){
            memo.obtain(upstream(true,12),{PortraitRoute190.requireHealthy(true,failed)},{failed=true;"mixed"},{})
        }
        assertNull(memo.cached139(upstream(true,12)))
        assertEquals("htp",take(true,12))
        assertEquals(4,runs)
    }
    @Test fun strictScopeOwnerStaysFixedAndStageCannotEscapeOnFailure(){
        for(mode in listOf("ok","lost","wrapped","close","cancel","late")){
            val local=ThreadLocal<Boolean>()
            var closed=0
            var count=0
            var bad=false
            val token=AtomicInteger(0)
            val file=File(temp.root,mode)
            val f=runCatching{
                PortraitRoute190.run({
                    if(mode=="cancel"&&file.exists())throw CancellationException()
                },{
                    local.set(true)
                    Closeable{local.remove();closed++;if(mode=="close")error("close")}
                },{local.get()==true},{bad}){
                    count++
                    assertTrue(local.get()==true)
                    Thread{if(local.get()==null)token.incrementAndGet()}.apply{start();join()}
                    assertThrows(IllegalStateException::class.java){
                        PortraitRoute190.run({}, {error("nested")},{local.get()==true},{false}){error("unexpected")}
                    }
                    if(mode=="wrapped"){bad=true;error("model wrapped")}
                    if(mode=="lost")local.remove()
                    if(mode=="late")bad=true
                    file.writeText(mode)
                    file
                }
            }
            assertEquals(1,count);assertEquals(1,token.get());assertNull(local.get());assertEquals(1,closed)
            assertEquals(mode=="ok",file.exists())
            when(mode){
                "ok"->assertEquals(file,f.getOrThrow())
                "cancel"->assertTrue(f.exceptionOrNull() is CancellationException)
                "wrapped"->assertEquals("model wrapped",f.exceptionOrNull()?.cause?.message)
                else->assertTrue(f.exceptionOrNull() is IllegalStateException)
            }
        }
    }
}
