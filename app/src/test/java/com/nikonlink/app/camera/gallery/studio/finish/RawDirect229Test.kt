package com.nikonlink.app.camera.gallery.studio.finish

import android.net.Uri
import com.nikonlink.portrait.api.*
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class RawDirect229Test {
    private val source=Uri.parse("file:///private/photo.NEF")
    private val hash="a".repeat(64)
    private val recipe get():FinishRecipe {
        val stack=PortraitLayer.combine(listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify").map { id ->
            val p=PortraitHost.algorithms.single{it.id==id}
            PortraitLayer(p.id,p.revision,p.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
        })
        return FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE),color=ColorLayer(
            source=ColorSource.CUBE,cubePath="a.cube",cubeSha256="b".repeat(64),portrait=stack,
            aes=AesLook("firered_edit_v1p1",.7f,.85f),
            adjust=Adjust(basic=BasicAdjust(exposure=.18f,temperature=14f,tint=-9f)),
            develop=DevelopColor().with(MixerColor.BLUE,DevelopHsl(hue=16f,chroma=27f,light=-8f))))
    }
    private fun params()=AesCoefficients(FloatArray(6),FloatArray(12),FloatArray(96),2,2,2,2)
    @Test fun onlyOrdinaryPointwiseAndIndependentSpare(){
        val p=BaseColorRuntime.Prepared(null,params()){}
        val r=recipe
        fun allows(c:ColorLayer=r.color,e:ExportLayer=r.export)=RawDirect229.accepts(r.copy(color=c,export=e),p)
        assertTrue(allows())
        assertFalse(allows(e=r.export.copy(format=StillFormat129.PNG)))
        assertFalse(allows(e=r.export.copy(ultraHdr=true)))
        assertFalse(allows(r.color.copy(portrait=null)))
        assertFalse(allows(r.color.copy(aes=null)))
        assertFalse(allows(r.color.copy(cubeSha256="")))
        assertFalse(allows(r.color.copy(adjust=Adjust(basic=BasicAdjust(shadows=28f)))))
        p.exportRoute=AesColorRoute(gpu=true)
        assertFalse(allows())
        p.exportRoute=AesColorRoute()
        p.useCpuOnly()
        assertFalse(allows())
        assertTrue(RawDirect229.room(8280,5520,96,143525552L-81687104L))
        val exact=(32L shl 20)+32L*8280*96
        assertTrue(RawDirect229.room(8280,5520,96,exact))
        assertFalse(RawDirect229.room(8280,5520,96,exact-1))
        assertFalse(RawDirect229.room(16000,6000,96,Long.MAX_VALUE))
        assertFalse(RawDirect229.room(8000,12501,96,Long.MAX_VALUE))
        assertFalse(RawDirect229.room(8280,5520,96,Long.MIN_VALUE))
    }
    @Test fun directRetiresWithoutMixingAndCancelledDrawDoesNotCount(){
        val g=RawAes147(2).also{it.strict229=true}
        assertNull(g.band(20,{"Pressure"}){error("denied")})
        assertNull(g.band(20,{error("reentered")}){error("denied")})
        assertEquals(40L,g.cpu)
        for(cold in listOf(false,true)){
            val other=RawAes147(2).also{it.strict229=true}
            assertEquals(77,other.band(20,{null}){other.probe(0);other.completed(2);77})
            assertEquals(18L,other.gpu)
            val rejection=runCatching{other.band<Int>(20,{if(cold)"Late" else null}){null}}.exceptionOrNull()
            assertTrue(rejection is AesRetryWholeImage)
            assertEquals(0L,other.cpu)
            other.close()
        }
        val last=RawAes147(2).also{it.strict229=true}
        assertTrue(runCatching{ last.band(20,{null}){throw CancellationException()} }.exceptionOrNull() is CancellationException)
        assertEquals(0L,last.gpu+last.cpu+last.guards)
        assertTrue(runCatching{last.band(20,{null}){last.probe(1);last.completed(0);42}}.exceptionOrNull() is IllegalStateException)
        assertEquals(0L,last.bands)
        last.close()
    }
    private fun runLoan(marker:Int=0,wrongUri:Boolean=false,changed:Boolean=false,changedLayer:Boolean=false,
                        wrongLoader:Boolean=false,repeat:Boolean=false,wrongWidth:Boolean=false):Boolean {
        val root=java.nio.file.Files.createTempDirectory("loan229").toFile()
        val markerFile=File(root,"raw-direct229")
        val data=File(root,"frame.ppm")
        try {
            if(marker>=0)markerFile.writeBytes(ByteArray(marker))
            val r=recipe
            val c=r.copy(color=r.color.afterRawExposureAndBalance())
            data.writeBytes("P6\n64 48\n65535\n".toByteArray()+ByteArray(64*48*6))
            val p=BaseColorRuntime.Prepared(null,params()){}
            val info=NikonRaw.Info(64,48,0,14,0,DoubleArray(4),null)
            val graph=NikonRaw.FullGraphP6(source,null,data,info,RawSpool09.verify(data,64,48,100000000L))
            val epoch=PortraitHost.exportModelGeneration12()
            val key=FrameKey(hash,64,48,1,"none","neutral")
            val owner=PortraitHost.Session(null,object:PreparedPortrait {
                override val frame=key
                override val algorithm=Algorithm("textured","r","b".repeat(64),0)
                override val faces=emptyList<Face>()
                override fun render(request:RenderRequest):Status=error("Not a render")
                override fun close()=Unit
            },key,Outcome.READY,modelEpoch12=epoch)
            val field=PortraitTicketField(source.toString(),requireNotNull(r.color.portrait),epoch,owner)
            p.portraitField=field
            val loan=RawSpool145.Public158(source,hash,r.color,field,
                if(wrongLoader)params() else requireNotNull(p.prediction)){if(changed)"d".repeat(64) else hash}
            p.public158=loan
            return BaseColorRuntime.use(p){
                owner.borrowExport120({},{ }).use { face ->
                    fun issue()=loan.begin(face,if(wrongUri)Uri.parse("file:///private/other.NEF")else source,r,c,graph,root)
                    assertNull(issue())
                    if(repeat)assertNull(issue())
                    val result=loan.take229(if(changedLayer)c.color.copy() else c.color,p,if(wrongWidth)65 else 64,48)
                    assertFalse(loan.take229(c.color,p,64,48))
                    result
                }
            }
        }finally{data.delete();markerFile.delete();root.delete()}
    }
    @Test fun privateConfirmedLoanIsSingleUseAndBoundToOriginalRaster(){
        assertTrue(runLoan())
        assertFalse(runLoan(marker=-1))
        assertFalse(runLoan(marker=1))
        assertFalse(runLoan(wrongUri=true))
        assertFalse(runLoan(wrongLoader=true))
        assertFalse(runLoan(changedLayer=true))
        assertFalse(runLoan(repeat=true))
        assertFalse(runLoan(wrongWidth=true))
        assertTrue(runCatching{runLoan(changed=true)}.exceptionOrNull() is BaseColorUnavailable)
    }
}
