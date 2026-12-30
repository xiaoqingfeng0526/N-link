package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.ConcurrentHashMap

/** Test the real persisted queue up to (but excluding) pixel processing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class)
class PngMetadata139Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private class Camera(val type:String?,val display:String?):ContentProvider(){
        override fun onCreate()=true
        override fun getType(uri:Uri)=type
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,
                           selectionArgs:Array<out String>?,order:String?)=
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(display)) }
        override fun insert(uri:Uri,values:ContentValues?):Uri?=error("No publication expected")
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=error("No delete expected")
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=error("No update expected")
    }

    private fun probe(mime:String?,display:String?,admitted:Boolean,automatic:Boolean=false,
                      label:String="481",hdr:Boolean=false)=runBlocking {
        val id="nlink139.camera"
        val uri=Uri.parse("content://$id/transfer/481")
        val camera=Camera(mime,display)
        camera.attachInfo(app,ProviderInfo().also { it.authority=id })
        ShadowContentResolver.registerProviderInternal(id,camera)
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        val dao=db.studioDao()
        val png=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG,ultraHdr=hdr))
        val stages=ConcurrentHashMap.newKeySet<String>()
        try{
            val job=dao.enqueue(uri.toString(),label,png,automatic)
            store.exportTimingFixture={ ticket,stage,_ ->
                check(ticket==job.ticket)
                stages.add(stage)
                if(stage=="render_entered_ns")error("STOP_AT_RENDER_139")
            }
            store.resumeJobs()
            val last=withTimeout(12000L){
                var t=checkNotNull(dao.job(job.ticket))
                while(t.state in setOf("queued","running")){
                    delay(20L)
                    t=checkNotNull(dao.job(job.ticket))
                }
                t
            }
            assertEquals(job.recipe,last.recipe)
            assertEquals(job.name,last.name)
            assertTrue(last.destination.isBlank())
            assertTrue(stages.contains("claimed_ns"))
            assertEquals(last.failure,admitted,stages.contains("render_entered_ns"))
            if(admitted)assertEquals("STOP_AT_RENDER_139",last.failure)
            else assertEquals("blocked_base",last.state)
        }finally{
            store.editorScope.coroutineContext.job.cancelAndJoin()
            db.close()
        }
    }

    @Test fun mimeOnly()=probe("IMAGE/X-NIKON-NEF; version=1",null,true)
    @Test fun providerName()=probe("application/octet-stream","DSC_1234.NeF",true)
    @Test fun jpegCannotSupplyRaw()=probe("image/jpeg","DSC_1234.jpg",false)
    @Test fun automaticCompanionStaysFrozen()=probe("image/x-nikon-nef","original.NEF",false,true,"quick.jpg")
    @Test fun stillRejectHdr()=probe("image/x-nef",null,false,hdr=true)
    @Test fun unrelatedMimeCannotSupplyRaw()=probe("application/not-nikon-nef",null,false)
    @Test fun unknownWithoutMetadata()=probe(null,null,false)
    @Test fun mimeParameterNotAType()=probe("image/jpeg; label=nikon-nef",null,false)
    @Test fun unchangedNef()=probe(null,null,true,label="DSC_4444.NEF")
}
