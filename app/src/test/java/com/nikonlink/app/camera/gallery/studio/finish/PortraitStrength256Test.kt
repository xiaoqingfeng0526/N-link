package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitStrength256Test {
    @Test fun editorRendersOnlyTheRemainingFieldAndNeverLendsItToAnExport() {
        val key=FrameKey("a".repeat(64),16,12,1,"none","neutral")
        val first=PortraitLayer("textured","1","b".repeat(64),1f)
        val second=PortraitLayer("wrinkles_v2","1","c".repeat(64),.5f)
        val stack=first.copy(additional=listOf(second))
        val log=mutableListOf<String>()
        var closes=0
        fun field(p:PortraitLayer,channel:Int)=object:PreparedPortrait {
            override val frame=key
            override val faces=listOf(Face(0,key.bounds,1f))
            override val algorithm=Algorithm(p.algorithm,p.revision,p.models,0)
            override fun render(request:RenderRequest):Status {
                log+=algorithm.id
                val dst=request.output.data
                request.input.pixels.data.copyInto(dst)
                for(i in channel until dst.size step 3)dst[i]=(100*request.strength).toInt().toByte()
                return Status(Outcome.READY)
            }
            override fun close(){closes++}
        }
        val b=Bitmap.createBitmap(16,12,Bitmap.Config.ARGB_8888)
        b.eraseColor(android.graphics.Color.BLACK)
        val epoch=PortraitHost.exportModelGeneration12()
        try {
            PortraitHost.Session(PixelMasterEngine(),field(first,0),key,Outcome.READY,modelEpoch12=epoch,
                peers=listOf(field(second,1)),editorKey256=stack.analysisKey()).use{session->
                fun expect(layer:PortraitLayer,rgb:Int){
                    val out=session.renderPreview(b,key.bounds,layer){}
                    try{assertEquals(rgb,out.getPixel(2,3) and 0xFFFFFF)}
                    finally{if(out!==b)out.recycle()}
                }
                expect(first.adjustStrength256(stack,0f),0x003200)
                expect(stack,0x643200)
                expect(second.adjustStrength256(stack,0f),0x640000)
                assertEquals(listOf(second.algorithm,first.algorithm,second.algorithm,first.algorithm),log)
                assertEquals(android.graphics.Color.BLACK,b.getPixel(2,3))
                assertNull(session.copyEditor199(second,key.sourceSha256,epoch))
                assertThrows(IllegalArgumentException::class.java){
                    session.renderPreview(b,key.bounds,second.copy(models="e".repeat(64))){}
                }
            }
            assertEquals(2,closes)
            PortraitHost.Session(null,field(first,0),key,Outcome.READY,modelEpoch12=epoch,
                peers=listOf(field(second,1))).use{ticket->
                assertThrows(IllegalArgumentException::class.java){ticket.render(b,key.bounds,second){}}
            }
            assertEquals(4,closes)
        }finally{b.recycle()}
    }
}
