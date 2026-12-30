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
class Empty236Test {
    private val source=Uri.parse("file:///private/photo.NEF")
    private val hash="a".repeat(64)
    private val recipe get():FinishRecipe {
        val stack=PortraitLayer.combine(listOf("face_skin_unify").map { id ->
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
    private fun attempt(fault:String=""):Boolean {
        val marker=if(fault=="off")-1 else 0
        val root=java.nio.file.Files.createTempDirectory("negative236").toFile()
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

            val owner=PortraitHost.Session(null,null,key,Outcome.NO_FACE,modelEpoch12=epoch)
            val field=PortraitTicketField(source.toString(),requireNotNull(r.color.portrait),epoch,owner)
            p.portraitField=field
            var digest=hash
            val loan=RawSpool145.Public158(source,hash,r.color,field,requireNotNull(p.prediction)){digest}
            p.public158=loan
            if(fault!="unbound")loan.privateEmpty236()
            return BaseColorRuntime.use(p){
                if(fault=="wrongTicket")loan.copy236(PortraitTicketField(source.toString(),requireNotNull(r.color.portrait),epoch,owner),{},{})
                val result=requireNotNull(loan.copy236(field,{
                    if(fault=="cancel")throw CancellationException()
                },{}))
                val face=if(fault=="lookalike") requireNotNull(owner.copyNoFaceForTicket(epoch, {})) else result
                face.use closeFace@{
                    if(fault=="closed")owner.close()
                    if(fault=="epoch")PortraitHost.modelFilesChanged()
                    if(fault=="different")digest="b".repeat(64)
                    val actual=if(fault=="uri")Uri.parse("file:///private/next.NEF") else source
                    assertNull(loan.begin(face,actual,r,c,graph,root))
                    if(fault=="repeat")assertNull(loan.begin(face,actual,r,c,graph,root))
                    if(fault=="epochAfter")PortraitHost.modelFilesChanged()
                    if(fault=="lateClose")face.close()
                    val ok=loan.take229(c.color,p,if(fault=="size")65 else 64,48)
                    assertFalse(loan.take229(c.color,p,64,48))
                    if(fault=="epochAfter"||fault=="lateClose")return@closeFace ok
                    if(fault=="lateChange")digest="c".repeat(64)
                    loan.checkEnd(face)
                    if(fault=="bindingOverlap")loan.copy236(field,{},{})
                    if(fault=="retry"){
                        face.close()
                        requireNotNull(loan.copy236(field,{},{})).use { next->
                            assertNull(loan.begin(next,source,r,c,graph,root))
                            assertFalse(loan.take229(c.color,p,64,48))
                            loan.checkEnd(next)
                        }
                    }
                    ok
                }
            }
        }finally{data.delete();markerFile.delete();root.delete()}
    }
    @Test fun issuedOnceAndPrivateOnly(){
        assertTrue(attempt())
        assertTrue(attempt("retry"))
        for(f in listOf("off","unbound","uri","size","repeat","epochAfter","lateClose"))
            assertFalse(f,attempt(f))
    }
    @Test fun rejectsChangedEpochSourceOrUnrelatedEmptyCopy() {
        for(f in listOf("epoch","different","lateChange","lookalike","closed"))
            assertTrue(f,runCatching{attempt(f)}.exceptionOrNull() is BaseColorUnavailable)
        for(f in listOf("wrongTicket","bindingOverlap"))
            assertTrue(f,runCatching{attempt(f)}.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching{attempt("cancel")}.exceptionOrNull() is CancellationException)
    }
    @Test fun onlyExplicitNegativeMayBeIssued(){
        val r=recipe
        val epoch=PortraitHost.exportModelGeneration12()
        for(outcome in Outcome.entries.filter{it!=Outcome.NO_FACE}){
            val owner=PortraitHost.Session(null,null,FrameKey(hash,64,48,1,"none","neutral"),outcome,modelEpoch12=epoch)
            val field=PortraitTicketField(source.toString(),requireNotNull(r.color.portrait),epoch,owner)
            val loan=RawSpool145.Public158(source,hash,r.color,field,params()){hash}
            assertTrue(outcome.name,runCatching{loan.privateEmpty236()}.exceptionOrNull() is IllegalStateException)
            owner.close()
        }
    }
}
