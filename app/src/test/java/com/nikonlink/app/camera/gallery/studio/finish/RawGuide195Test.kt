package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.BuildConfig
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawGuide195Test {
    @get:Rule val temp=TemporaryFolder()

    private fun color(domain:Float=1f):ColorLayer {
        val f=temp.newFile()
        f.writeText("LUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX $domain $domain $domain\n"+
            "-0.125 0.125 0.5\n0.9 0.6 0.5\n0.3 0.8 0.4\n1.2 1 0\n0.7 0 1\n0.8 0 1.1\n0 1 0\n1 1 1\n")
        return ColorLayer(source=ColorSource.CUBE,cubePath=f.absolutePath,cubeSha256=FinishJson.sha256(f.readBytes()),
            filterIntensity=.125f,aes=AesLook("firered_edit_v1p1",.7f,.85f))
    }
    @Test fun flagsAreExclusiveAndOnlyPreviewCanRequestTheExperiment(){
        val expected=if(BuildConfig.BUILD_TYPE=="preview")1 else 0
        assertEquals(0,RawGuide195.selection(null))
        assertEquals(if(RawGuide195.AUTO197)expected*3 else 0,RawGuide195.selection(temp.root))
        val a=temp.newFile("raw-guide195-control")
        assertEquals(expected,RawGuide195.selection(temp.root))
        temp.newFile("raw-guide195")
        assertEquals(0,RawGuide195.selection(temp.root))
        assertTrue(a.delete())
        assertEquals(expected*2,RawGuide195.selection(temp.root))
    }

    @Test fun oldDualLookAndLegacyAdjustAreIneligibleAndChangedCubeIsRejected(){
        val c=color()
        assertNull(RawGuide195.forColor(2,c.copy(aes=null)))
        assertNull(RawGuide195.forColor(2,c.copy(source=ColorSource.NP3)))
        assertNull(RawGuide195.forColor(2,c.copy(source=ColorSource.BUILTIN)))
        assertNull(RawGuide195.forColor(2,c.copy(adjust=Adjust(contrast=1f))))
        assertNull(RawGuide195.forColor(2,c.copy(staticBase=StaticColorBase("a.cube","c".repeat(64),"a".repeat(64),.2f,StaticBaseScope.SOURCE))))
        assertNotNull(RawGuide195.forColor(2,c))
        val path=File(requireNotNull(c.cubePath))
        val prior=path.lastModified()
        path.writeText(path.readText().replace("0.9","0.7"))
        path.setLastModified(prior)
        assertThrows(IllegalArgumentException::class.java){RawGuide195.forColor(2,c)}
    }

    // Only the call that normally produces corrected GLES words is substituted.
    // The ticket, ownership checks, lookup and the one-band handoff are production code.
    private fun compare(c:ColorLayer,width:Int,height:Int,kind:String="ok",arm:Int=2){
        val input=IntArray(width*height){-16777216 or (((it*7919) xor (it shl 17)) and 0xffffff)}
        // Include duplicate colours spanning the full 65,536-slot memo and distinct collisions.
        val original=Bitmap.createBitmap(input,width,height,Bitmap.Config.ARGB_8888)
        val after=IntArray(input.size){input[it%90001] xor 0x00a53c39}
        val gold=Bitmap.createBitmap(after,width,height,Bitmap.Config.ARGB_8888)
        val ref=ColorPipeline.baseTransformAt(c.copy(aes=null))(gold,0,7,width,7+height)
        val wanted=IntArray(input.size).also{ref.getPixels(it,0,width,0,0,width,height)}
        val pass=requireNotNull(RawGuide195.forColor(arm,c))
        val engine=mockk<BaseColorRuntime.Prepared>()
        val gl=RawAes147(2)
        every{engine.guide147} returns gl
        val callback:()->Unit={if(kind=="cancel")throw CancellationException("cancel")}
        every{engine.checkpoint} returns callback
        var calls=0
        every{engine.apply(any(),any(),any(),any(),any(),any(),any())} answers {
            calls++
            val forward=requireNotNull(gl.forward195)
            assertFalse(forward.take(gold,after))
            assertFalse(forward.take(original,IntArray(0)))
            assertFalse(forward.take(original,after.clone().apply{set(0,0x00ffffff)}))
            if(kind=="decline")Bitmap.createBitmap(after,width,height,Bitmap.Config.ARGB_8888)
            else {
                assertTrue(forward.take(original,after))
                assertFalse(forward.take(original,after))
                if(kind!="uncommitted"){
                    gl.probe(0)
                    gl.band(after.size.toLong(),{null}){gl.completed(0);original}
                }
                original
            }
        }
        var committed:IntArray?=null
        try{
            val run=runCatching{pass.transform(original,7,width,7+height,engine,c,gl){check(committed==null);committed=it}}
            when(kind){
                "decline"->{
                    val out=run.getOrThrow()
                    assertNull(committed);assertNotSame(original,out)
                    assertArrayEquals(wanted,IntArray(input.size).also{out.getPixels(it,0,width,0,0,width,height)})
                    out.recycle()
                }
                "uncommitted"->{assertTrue(run.exceptionOrNull() is AesRetryWholeImage);assertNull(committed)}
                "cancel"->{assertTrue(run.exceptionOrNull() is CancellationException);assertNull(committed)}
                else->{assertSame(original,run.getOrThrow());assertSame(after,committed);assertArrayEquals(wanted,committed)}
            }
            assertEquals(1,calls);assertNull(gl.forward195)
            assertArrayEquals(input,IntArray(input.size).also{original.getPixels(it,0,width,0,0,width,height)})
        }finally{
            gl.close()
            if(ref!==gold)ref.recycle()
            gold.recycle();original.recycle()
        }
    }

    @Test fun photographicCubeAfterCorrectedAesIsExactForSmallestAndMemoizedBands(){
        compare(color(),1,1)
        compare(color(),19,1)
        compare(color(),521,257)
        compare(color(),67,39)
        compare(color().copy(source=ColorSource.NONE),17,11)
    }
    @Test fun outOfRangeDomainAndAuthorOnlyDomainDoNotSilentlyGetReinterpreted(){
        for(domain in listOf(1.5f,1.0001f)) {
            val c=color(domain)
            assertThrows(IllegalArgumentException::class.java){RawGuide195.forColor(2,c)}
            assertThrows(IllegalArgumentException::class.java){ColorPipeline.readCube(c)}
        }
    }
    @Test fun declinedHandoffUsesBitmapAndIncompleteResultNeverReachesSpool(){
        compare(color(),43,6,"decline")
        compare(color(),31,5,"uncommitted")
        compare(color(),37,9,"cancel")
    }

    @Test fun ordinary197RetainsPreviousBoundsAndUsesPackedOnlyWithUsableInputs(){
        val base=color()
        val enabled=BuildConfig.BUILD_TYPE=="preview" && RawGuide195.AUTO197
        val mode=RawGuide195.selection(temp.root)
        assertEquals(if(enabled)3 else 0,mode)
        if(!enabled){assertNull(RawGuide195.forColor(3,base));return}
        val pass=requireNotNull(RawGuide195.forColor(mode,base))
        val p=JpegPacket76.Pressure(2048L shl 20,false,1,0,QueuedMonitorPressure.PASSIVE,0,2)
        val heap=200L shl 20
        assertTrue(pass.allow197(p,heap))
        assertFalse(pass.allow197(p.copy(low=true),heap))
        assertFalse(pass.allow197(p.copy(thermal=2),heap))
        assertFalse(pass.allow197(p.copy(status=QueuedMonitorPressure.LATE),heap))
        assertFalse(pass.allow197(p.copy(backlog=1L),heap))
        assertFalse(pass.allow197(p,72L shl 20))
        val look=requireNotNull(base.aes)
        for(bad in listOf(look.copy(strength=0f),look.copy(strength=1.01f),
            look.copy(localStrength=Float.NaN),look.copy(localStrength=-.1f),look.copy(styleId="missing")))
            assertNull(RawGuide195.forColor(mode,base.copy(aes=bad)))
        for(s in listOf(.01f,.3f,1f))for(l in listOf(0f,.7f,1f))
            assertNotNull(RawGuide195.forColor(mode,base.copy(aes=look.copy(strength=s,localStrength=l))))
        for(i in listOf(0f,.25f,1f))compare(base.copy(filterIntensity=i),53,31,arm=mode)
        compare(base.copy(source=ColorSource.NONE),29,3,arm=mode)
        compare(base,521,257,arm=mode)
        for(k in listOf("cancel","decline","uncommitted"))compare(base,39,5,k,mode)
    }
}
