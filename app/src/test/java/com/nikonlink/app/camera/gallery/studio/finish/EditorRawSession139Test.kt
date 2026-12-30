package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.ExportFrame
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], manifest=Config.NONE, application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorRawSession139Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val uri=Uri.parse("content://media/external/file/139")
    private val bytes=ByteArray(32123){(it*19).toByte()}
    private val sha=FinishJson.sha256(bytes)
    private val ppm get()=File(ctx.cacheDir,"p6-139.ppm")
    private val box=EditorRegionGeometry.Box(5,3,22,23)
    private val recipe=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=.5f))),
        export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private val input get()=FinishIo.Decoded(Bitmap.createBitmap(6,7,Bitmap.Config.ARGB_8888),
        FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","camera.NEF"),"",1f,"",1280,
        rawPreview=NikonRaw.Preview(6,7,FloatArray(126)),sourceUri=uri,sourceWidth=51,sourceHeight=41,
        editorSourceSha=sha,editorRawInfo=FinishIo.EditorRawInfo(14,3,DoubleArray(4),null))
    private var version:String?="first"
    private var opens=0
    private var full=0
    private fun reader()=EditorRawReader138.bind(ctx,uri,sha,51,41,3,{},version={version},
        verify={full++},stream={opens++;bytes.inputStream()},extract={
            assertArrayEquals(bytes,it.readBytes())
            ppm.writeBytes("P6\n51 41\n65535\n".encodeToByteArray()+ByteArray(51*41*6){(it*7).toByte()})
            val p=RawSpool09.verify(ppm,51,41,100000000L)
            NikonRaw.EditorOriginal(ppm,RandomAccessFile(ppm,"r"),51,41,p.payload,null,null,3)
        })
    private fun open(i:FinishIo.Decoded)=checkNotNull(EditorRawSession139.open(uri,i,recipe,false,{}){reader()})

    @Test fun actualEditorEntryDeclinesFallbackAndUntrustedCapture() {
        val io=FinishIo(ctx)
        val journal=CaptureSourceJournal11(File(ctx.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
        val f=File(ctx.cacheDir,"x.nef").apply{writeBytes(bytes)}
        val e=journal.prepare(f,"camera.NEF","{}",false,null,1L,{it},{})
        val owner=Uri.fromFile(e.source)
        assertThrows(EditorRawStage.SourceChanged::class.java){io.editorPreviewSource(owner,"origin.nef",recipe){}}
        journal.acknowledge(e)
        e.source.writeBytes(bytes.copyOf().also{it[110]++})
        assertThrows(EditorRawStage.SourceChanged::class.java){io.editorPreviewSource(owner,"origin.nef",recipe){}}
        val i=input
        try{
            for(bad in listOf(i.copy(editorOffline=true),i.copy(editorSourceSha=null),i.copy(rawPreview=null),
                i.copy(rawDeveloped=true),i.copy(editorRawInfo=null),i.copy(sourceUri=owner))){
                assertNull(io.openEditorRaw139(uri,bad,recipe,true){})
            }
            assertNull(io.openEditorRaw139(uri,i,recipe.copy(export=ExportLayer()),false){})
            assertThrows(CancellationException::class.java){io.openEditorRaw139(uri,i,recipe,false){throw CancellationException()}}
        }finally{i.bitmap.recycle()}
    }

    @Test fun stablePansCompareChangedRecipeRevocationAndSameUriReplacement() {
        val i=input
        try{
            open(i).use{s->
                val q=checkNotNull(s.request(i,recipe,false,box,2))
                val tone=s.read(q){}.use{it.bitmap.getPixel(0,0)}
                val missing=recipe.copy(color=recipe.color.copy(source=ColorSource.CUBE,cubePath="missing",cubeSha256="0".repeat(64)))
                val original=checkNotNull(s.request(i,missing,true,box,2))
                assertNotEquals(tone,s.read(original){}.use{it.bitmap.getPixel(0,0)})
                s.verify(original,true){}
                assertThrows(CancellationException::class.java){s.read(q){}}
                val back=checkNotNull(s.request(i,recipe,false,box,2))
                assertNotSame(back,q)
                assertEquals(tone,s.read(back){}.use{it.bitmap.getPixel(0,0)})
                repeat(8){ n->
                    val pan=checkNotNull(s.request(i,recipe,false,box.copy(l=box.l+n),2))
                    s.read(pan){}.close()
                    s.verify(pan,false){}
                }
                assertEquals(1,opens)
                assertEquals(2,full)
                val prior=checkNotNull(s.request(i,recipe,false,box,0))
                assertNull(s.request(i.copy(),recipe,false,box,0))
                assertFalse(s.isCurrent(prior))
                val now=checkNotNull(s.request(i,recipe,false,box,0))
                version=null
                assertThrows(EditorRawStage.SourceChanged::class.java){s.verify(now,false){}}
                assertFalse(s.isCurrent(now))
                assertFalse(ppm.exists())
            }
            version="restored"
            val s=open(i)
            val q=checkNotNull(s.request(i,recipe,false,box,0))
            s.close()
            assertFalse(s.isCurrent(q));assertNull(s.request(i,recipe,true,box,0))
            assertThrows(CancellationException::class.java){s.read(q){}}
        }finally{i.bitmap.recycle()}
        assertFalse(ppm.exists())
    }

    @Test fun priorCancellationCannotRevokeNewerAndLeaseDoesNotLeak(){
        val i=input
        try{
            var active=false
            assertThrows(CancellationException::class.java){
                EditorRawSession139.open(uri,i,recipe,false,{if(active)throw CancellationException()}){reader().also{active=true}}
            }
            assertFalse(ppm.exists())
            assertThrows(EditorRawStage.SourceChanged::class.java){
                open(i.copy(editorSourceSha="0".repeat(64)))
            }
            assertFalse(ppm.exists())
            open(i).use{s->
                val old=checkNotNull(s.request(i,recipe,true,box,2))
                var latest:EditorRawSession139.Ticket?=null
                var n=0
                assertThrows(CancellationException::class.java){
                    s.read(old){if(++n==7)latest=s.request(i,recipe,false,box,0)}
                }
                val current=checkNotNull(latest)
                assertTrue(s.isCurrent(current))
                s.read(current){}.close()
                s.invalidate()
                assertFalse(s.isCurrent(current))
                assertThrows(CancellationException::class.java){s.verify(current,true){}}
            }
        }finally{i.bitmap.recycle()}
        assertFalse(ppm.exists())
    }
}
