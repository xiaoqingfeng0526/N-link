package com.nikonlink.app.camera.gallery

import android.app.Application
import android.content.Intent
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import java.io.ByteArrayInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class PublishedView174Test {
    private val png=byteArrayOf(-119,80,78,71,13,10,26,10,0)
    private val jpg=byteArrayOf(-1,-40,-1,-31,0,64,69,120,0)
    private fun job(quick:Boolean=false,recipe:String="""{"export":{"format":"PNG"}}""") =
        StudioJob(CaptureVersions11.id("a".repeat(64),"b".repeat(64),quick),
            "content://media/external/file/445","DSC_0001.NEF",1,recipe,true,1,"done","content://media/external/file/446")
    private suspend fun checkView(job:StudioJob,mime:String?,bytes:ByteArray):Intent? {
        val caller=Thread.currentThread()
        var closed=false
        val intent=publishedView174(job,{
            assertNotSame(caller,Thread.currentThread())
            assertEquals(job.destination,it.toString())
            mime
        }, {
            assertNotSame(caller,Thread.currentThread())
            assertEquals(job.destination,it.toString())
            object:ByteArrayInputStream(bytes) {
                override fun close(){closed=true;assertTrue(pos<=8);super.close()}
            }
        })
        if(intent!=null) {
            assertTrue(closed)
            assertEquals(job.destination,intent.data.toString())
            assertEquals(Intent.ACTION_VIEW,intent.action)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags)
        }
        return intent
    }
    @Test fun pairedRoomFreezePreservesTwoTypesAndUris()= runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            val r=FinishRecipe.fresh63().copy(export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
            val (q,f)=dao.enqueueCaptureVersions(job().source,job().name,CaptureVersions11.hash("test"),
                FinishJson.toJson(r).toString(),r,"BOTH")
            dao.finish(q,"content://media/external/file/339")
            dao.finish(f,"content://media/external/file/340")
            val rows=dao.publishedVersions11().first()
            val quick=rows.single{it.ticket==q.ticket}
            val full=rows.single{it.ticket==f.ticket}
            val qi=checkView(quick,"image/jpeg",jpg)!!
            val fi=checkView(full,"image/png",png)!!
            println("same source Q="+qi.type+" @"+qi.data+" F="+fi.type+" @"+fi.data)
            assertEquals("image/jpeg",qi.type)
            assertEquals("image/png",fi.type)
            assertNotEquals(qi.data,fi.data)
            assertNull(checkView(full,"image/jpeg",jpg))
            assertNull(checkView(quick,"image/png",png))
        } finally { db.close() }
    }
    @Test fun legacyQuickAndFullAndMissingType()=runBlocking {
        for (type in listOf(null,"image/*","application/octet-stream")) {
            assertEquals("image/jpeg",checkView(job(true,"{}"),type,jpg)?.type)
            assertEquals("image/jpeg",checkView(job(false,"""{"export":{}}"""),type,jpg)?.type)
            assertEquals("image/png",checkView(job(),type,png)?.type)
        }
        assertEquals("image/jpeg",checkView(job(true,"{}"),"image/jpg",jpg)?.type)
        assertEquals("image/png",checkView(job().copy(destination="content://media/external_primary/images/media/42"),"IMAGE/PNG; color=srgb",png)?.type)
        assertEquals("image/png",checkView(job().copy(destination="content://media/external/downloads/47"),null,png)?.type)
        assertEquals("image/png",publishedView174(job(),{throw UnsupportedOperationException()},{png.inputStream()})?.type)
    }
    @Test fun disagreementAndMalformedReceiptNeverOpen()=runBlocking {
        assertNull(checkView(job(),"image/png",jpg))
        assertNull(checkView(job(),"image/jpeg",png))
        assertNull(checkView(job(),"video/avc",png))
        assertNull(checkView(job(),"image/png",png.copyOf(7)))
        assertNull(checkView(job(true),"image/png",png))
        assertNull(checkView(job(true,"{}"),null,png))
        for (recipe in listOf("{","""{"export":null}""","""{"export":{"format":"HEIF"}}""","""{"waitForAutoOutput154":true}"""))
            assertNull(checkView(job(false,recipe),"image/jpeg",jpg))
        for (bad in listOf(job().copy(state="running"),job().copy(destination="content://other/file/20"),
                job().copy(destination="file:///tmp/no"),job().copy(automatic=false)))
            assertNull(publishedView174(bad,{throw AssertionError("type lookup")},{throw AssertionError("open")}))
    }
    @Test fun revokedOrCancelledAttemptDoesNotHandOutIntent()=runBlocking {
        assertNull(publishedView174(job(),{throw SecurityException()},{png.inputStream()}))
        assertNull(publishedView174(job(),{null},{throw SecurityException()}))
        assertNull(publishedView174(job(),{null},{null}))
        try {
            publishedView174(job(),{throw CancellationException("stopped")},{png.inputStream()})
            fail("cancel must propagate")
        } catch (e:CancellationException) { assertEquals("stopped",e.message) }
    }
}
