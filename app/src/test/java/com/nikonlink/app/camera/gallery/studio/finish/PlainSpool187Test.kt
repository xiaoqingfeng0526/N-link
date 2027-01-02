package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlainSpool187Test {
    @get:Rule val temp=TemporaryFolder()
    private val color=ColorLayer(aes=AesLook.former(.7f),
        adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f,shadows=28f,highlights=-38f)),
        develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f)))
    private val recipe=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE))
    @Test fun onlyOrdinaryUnposedSdrGuidedLook(){
        fun allows(r:FinishRecipe,route:AesColorRoute=AesColorRoute())=RawSpool145.supports(r,true,route)
        assertTrue(allows(recipe))
        assertTrue(allows(recipe.copy(export=recipe.export.copy(format=StillFormat129.PNG))))
        assertFalse(allows(recipe,AesColorRoute(gpu=true)))
        assertFalse(allows(recipe,AesColorRoute(ready=true)))
        assertFalse(allows(recipe,AesColorRoute(raw12Product=true)))
        assertFalse(allows(recipe,AesColorRoute(jpegStream15=true)))
        assertFalse(allows(recipe.copy(export=recipe.export.copy(ultraHdr=true))))
        assertFalse(allows(recipe.copy(export=recipe.export.copy(sizeMode=SizeMode.SOCIAL))))
        assertFalse(allows(recipe.copy(color=color.copy(aes=null))))
        assertFalse(allows(recipe.copy(color=color.copy(adjust=Adjust()))))
        assertFalse(RawSpool145.hotEligible149(recipe,false))
        val safe=JpegPacket76.Pressure(2048L shl 20,false,1,0,QueuedMonitorPressure.PASSIVE,0,1)
        assertTrue(RawSpool145.idle187(safe,128L shl 20))
        assertFalse(RawSpool145.idle187(safe,72L shl 20))
        assertFalse(RawSpool145.idle187(safe.copy(held=1800L shl 20),128L shl 20))
        assertFalse(RawSpool145.idle187(safe.copy(status=QueuedMonitorPressure.READY),128L shl 20))
        assertFalse(RawSpool145.idle187(safe.copy(low=true),128L shl 20))
        assertFalse(RawSpool145.idle187(safe.copy(thermal=2),128L shl 20))
    }

    private data class Answer(val guide:BasicTone.Guide,val pixels:IntArray,val reads:Long,val ticket:RawSpool145?)
    private fun render(mode:String):Answer {
        val dir=object:File(temp.root.path){override fun getUsableSpace()=if(mode=="disk")0L else 8L shl 30}
        val c=color.afterRawExposureAndBalance()
        val w=519;val h=141;val rows=48
        val params=com.nikonlink.app.camera.gallery.export.CubeLut.fromPlanarRgb(17,FloatArray(3*4913){ i->
            val index=i%4913
            when(i/4913){0->index%17*.55f;1->index/17%17*1f;else->index/289*.6f}/16f
        })
        val ticket=if(mode=="legacy")null else RawSpool145(2)
        var reads=0L
        fun src(y:Int,end:Int):Bitmap {
            reads+=w.toLong()*(end-y)
            return Bitmap.createBitmap(IntArray(w*(end-y)){(it+w*y)*1391707 or -16777216},w,end-y,Bitmap.Config.ARGB_8888)
        }
        val pixels=IntArray(w*h)
        var reading=false
        val callback:()->Unit={ if(reading&&mode=="cancel")throw CancellationException("stop read") }
        return BaseColorRuntime.use(BaseColorRuntime.Prepared(null,null,callback).also{it.former=params}){
            GuidedBandTone(c,spoolDir=dir.takeIf{ticket!=null},rawSource=true,trial145=ticket).use{tone->
                val guide=tone.prepare(w,h,rows,callback,::src)
                if(mode=="bad"){
                    // Inject through the owner because the file is locked against other handles.
                    val spool=GuidedBandTone::class.java.getDeclaredField("spool").apply{isAccessible=true}.get(tone) as LookSpool
                    val channel=LookSpool::class.java.getDeclaredField("channel").apply{isAccessible=true}.get(spool) as FileChannel
                    val byte=ByteBuffer.allocate(1)
                    val second=4L*w*rows
                    check(channel.read(byte,second)==1)
                    byte.clear()
                    byte.put(0,(byte.get(0).toInt() xor 1).toByte())
                    check(channel.write(byte,second)==1)
                }
                for(y in 0 until h step rows){
                    val end=minOf(h,y+rows)
                    if(y==rows)reading=true
                    val out=tone.withoutSource(y,end-y,w,guide)?:run{
                        val input=src(y,end)
                        try{tone.render(input,y,guide,w,h)}finally{if(!input.isRecycled)input.recycle()}
                    }
                    try{out.getPixels(pixels,y*w,w,0,0,w,end-y)}finally{out.recycle()}
                }
                Answer(guide,pixels,reads,ticket)
            }
        }
    }

    @Test fun oddBandsReplayExactlyAndDamageResumesFromSource(){
        val expected=render("legacy")
        assertEquals(2L*519*141,expected.reads)
        for(mode in listOf("normal","bad","disk")){
            val got=render(mode)
            val ticket=requireNotNull(got.ticket)
            assertTrue(expected.guide.a.contentEquals(got.guide.a))
            assertTrue(expected.guide.b.contentEquals(got.guide.b))
            assertArrayEquals(expected.pixels,got.pixels)
            assertEquals(mode=="disk",ticket.diskDenied)
            assertEquals(if(mode=="bad")1 else 0,ticket.failed)
            assertEquals(when(mode){"normal"->141L;"bad"->48L;else->0L}*519,ticket.skipped)
            assertEquals(expected.reads-ticket.skipped,got.reads)
            assertTrue(temp.root.listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun interruptedReplayReleasesTicketWithoutProducingAResult(){
        assertThrows(CancellationException::class.java){render("cancel")}
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
        assertEquals(519L*141,render("normal").reads)
    }
}
