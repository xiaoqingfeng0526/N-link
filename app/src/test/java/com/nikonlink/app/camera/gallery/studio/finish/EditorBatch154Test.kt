package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class)
class EditorBatch154Test {
    private val a="content://media/external/file/481"
    private val b="content://media/external/file/482"
    private val c="content://media/external/file/483"
    private val raw=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=.45f))),
        export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private val png=raw.copy(export=raw.export.copy(format=StillFormat129.PNG))
    private val first=FinishJson.sha256(ByteArray(32){it.toByte()})
    private val second=FinishJson.sha256(ByteArray(32){(it+1).toByte()})
    private fun withDb(write:(NLinkDatabase)->Unit, reopen:(NLinkDatabase)->Unit={}) {
        val app=RuntimeEnvironment.getApplication()
        val name="batch-"+UUID.randomUUID()+".db"
        try {
            for (block in listOf(write,reopen)) {
                val db=Room.databaseBuilder(app,NLinkDatabase::class.java,name).allowMainThreadQueries().build()
                try { block(db) } finally { db.close() }
            }
        } finally { app.deleteDatabase(name) }
    }

    @Test fun bothFormatsRetainOnlyTheirOwnSourceAcrossRestart()=withDb({ db->
        EditorBatch154.save(db,a,raw,true,first)
        EditorBatch154.save(db,b,png,true,second)
        db.studioDao().rate(a,3,true)
    },{db->
        val dao=db.studioDao()
        assertEquals(3,dao.get(a)!!.stars)
        for ((src,expected) in listOf(a to first,b to second)) {
            val job=EditorBatch154.enqueue(db,src,"photo.NEF")!!
            assertEquals(expected, EditorOrigin150.read(job))
            assertEquals(if(src==a)raw else png,job.value())
            assertEquals(job,EditorBatch154.enqueue(db,src,"photo.NEF"))
            assertFalse(FinishJson.toJson(job.value()).toString().contains(expected))
        }
        val before=dao.get(a)
        assertThrows(IllegalArgumentException::class.java){EditorBatch154.save(db,a,png,true,second)}
        assertEquals(before,dao.get(a))
    })

    @Test fun syncPreservesTargetsAndReturnBindsOnlyTheVerifiedNewRow()=withDb({db->
        val dao=db.studioDao()
        EditorBatch154.save(db,a,raw,true,first)
        EditorBatch154.save(db,b,FinishRecipe(),true,second)
        dao.sync(listOf(b,c),dao.get(a)!!.value(),RecipeScope.ALL)
        assertEquals(second,EditorOrigin150.read(EditorBatch154.enqueue(db,b,"b.NEF")!!))
        assertNull(EditorOrigin150.read(EditorBatch154.enqueue(db,c,"c.jpg")!!))
        val old=dao.get(a)!!
        val target="content://media/external/file/801"
        val restored=EditorBatch154.restored(old,first,target)!!
        assertNotEquals(old.recipe,restored)
        val row=com.nikonlink.app.shared.data.PhotoEdit(target, restored)
        dao.put(row)
        assertEquals(first,EditorOrigin150.read(EditorBatch154.enqueue(db,target,"801.NEF")!!))
        assertThrows(IllegalArgumentException::class.java) { EditorBatch154.identity(row.copy(source=c)) }
        assertNull(EditorBatch154.restored(old,second,target))
    })

    @Test fun corruptTransferredOrUnseenEvidenceCannotBreakOtherJobs()=withDb({db->
        val dao=db.studioDao()
        EditorBatch154.save(db,a,raw,true,first)
        val ok=dao.get(a)!!
        dao.put(ok.copy(source=b))
        dao.put(ok.copy(recipe=ok.recipe.replace(first,second)))
        EditorBatch154.save(db,c,png,true,second)
        val sent=mutableListOf<StudioJob>()
        val error=runBlocking{
            EditorBatch154.every(listOf(a,b,c,c),{it}){ sent+=EditorBatch154.enqueue(db,it,"c.NEF")!! }
        }
        assertNotNull(error)
        assertEquals(c,sent.single().source)
        assertEquals(second,EditorOrigin150.read(sent.single()))
        for(key in listOf(a,b)) assertThrows(IllegalArgumentException::class.java){
            EditorBatch154.enqueue(db,key,"x.NEF")
        }
        dao.put(ok.copy(recipe=JSONObject(ok.recipe).put("_editorSource154",JSONObject.NULL).toString()))
        assertThrows(IllegalArgumentException::class.java){EditorBatch154.enqueue(db,a,"x.NEF")}
        assertThrows(CancellationException::class.java){
            runBlocking{EditorBatch154.every(listOf(a,c),{throw CancellationException()}){fail()}}
        }
    })

    @Test fun pendingUntilVerifiedLegacyAndJpegRemainPlain()=withDb({ db->
        assertThrows(IllegalArgumentException::class.java){EditorBatch154.save(db,a,raw,false,null)}
        assertNull(db.studioDao().get(a))
        EditorBatch154.save(db,b,raw,true,null)
        db.studioDao().save(c,png)
    },{ db->
        assertNull(EditorBatch154.enqueue(db,a,"a.NEF"))
        EditorBatch154.save(db,a,raw,true,first)
        assertEquals(first,EditorOrigin150.read(EditorBatch154.enqueue(db,a,"a.NEF")!!))
        assertNull(EditorOrigin150.read(EditorBatch154.enqueue(db,b,"b.jpg")!!))
        assertNull(EditorOrigin150.read(EditorBatch154.enqueue(db,c,"c.NEF")!!))
    })

    @Test fun mismatchedQuickSaveCopyAndLateCallbacksCannotOverwriteTheOriginal()=withDb({ db->
        val dao=db.studioDao()
        EditorBatch154.save(db,a,raw,true,first)
        val original=dao.get(a)!!
        assertThrows(IllegalArgumentException::class.java){EditorBatch154.save(db,a,png,true,second)}
        assertThrows(IllegalArgumentException::class.java){EditorBatch154.save(db,a,png,false,null)}
        assertThrows(IllegalArgumentException::class.java){dao.enqueueEditor150(a,"481.NEF",png,second)}
        assertThrows(IllegalArgumentException::class.java){dao.enqueue(a,"481.NEF",png,false)}
        assertThrows(IllegalArgumentException::class.java){queueGalleryCopy(dao,a,"481.NEF",png,png.export,second)}
        val hdr=raw.copy(export=raw.export.copy(ultraHdr=true))
        assertThrows(IllegalArgumentException::class.java){dao.enqueueEditor150(a,"481.NEF",hdr,second)}
        assertEquals(original,dao.get(a))
        val matching=dao.enqueueEditor150(a,"481.NEF",raw,first)
        assertEquals(first,EditorOrigin150.read(matching))
        assertEquals(matching,EditorBatch154.enqueue(db,a,"481.NEF"))
    })

    @Test fun unsignedEarlierJobCannotMarkNewlyBoundRevisionDone()=withDb({ db->
        val dao=db.studioDao()
        val old=dao.enqueue(a,"a.NEF",raw,false)
        EditorBatch154.save(db,a,raw,true,first)
        dao.finish(old,"content://example/123")
        assertTrue(dao.get(a)!!.pending)
        val job=EditorBatch154.enqueue(db,a,"a.NEF")!!
        assertNotEquals(old.revision,job.revision)
        assertEquals(first,EditorOrigin150.read(job))
    })

    @Test fun cancellingDuringAssociationDoesNotPartlySubmit()=withDb({ db->
        EditorBatch154.save(db,a,raw,true,first)
        var submitted=0
        assertThrows(CancellationException::class.java){
            runBlocking {
                EditorBatch154.every(listOf(a,b),{if(it==b)throw CancellationException() else it}) {
                    EditorBatch154.enqueue(db,it,"a.NEF")
                    submitted++
                }
            }
        }
        assertEquals(0,submitted)
    })
}
