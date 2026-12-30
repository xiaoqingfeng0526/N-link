package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Follow205Test {
    private enum class Case { HELD, APPROVED, OTHER_TARGET, OTHER_PHOTO, EXISTING, RESTORE, RESTORE_FREE, RATED, AUTO }
    @Test fun jpegHoldSurvivesRawLinkAndRestart() = verify(Case.HELD)
    @Test fun approvedPortraitDoesNotCreateAHold() = verify(Case.APPROVED)
    @Test fun unrelatedFaceHoldDoesNotBlock() = verify(Case.OTHER_TARGET)
    @Test fun previousShotWithSameRecipeCannotBlock() = verify(Case.OTHER_PHOTO)
    @Test fun rawWithIndependentEditIsUntouched() = verify(Case.EXISTING)
    @Test fun restoredRawUsesPriorRawHold() = verify(Case.RESTORE)
    @Test fun restoredApprovedRawIgnoresJpegHold() = verify(Case.RESTORE_FREE)
    @Test fun ratingOnlyDoesNotCreateAnEdit() = verify(Case.RATED)
    @Test fun autoWithRatingStaysIndependent() = verify(Case.AUTO)

    private fun verify(case:Case) = runBlocking {

        val ctx=RuntimeEnvironment.getApplication()
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"raw158.db").allowMainThreadQueries().build()
        var db=open()
        val store=FinishStore(ctx,AppSettings(ctx)).also{it.database=db}
        mockkObject(NikonRaw)
        try {
            val prefs=AppSettings(ctx)
            val tx=TransferManager(ctx,mockk(),mockk(),mockk(),mockk(),mockk(),mockk(),prefs,
                mockk(),mockk(),mockk(),store,mockk())
            var raw=Uri.parse("content://media/external/file/101")
            val jpeg=Uri.parse("content://media/external/file/102")
            val rName="DSC_201.NEF"
            val jName="DSC_201.JPG"
            val rBytes=byteArrayOf(73,73,42,0)+ByteArray(1200){it.toByte()}
            val jBytes=byteArrayOf(-1,-40,-1)+ByteArray(100){it.toByte()}
            var nef=rBytes.copyOf()
            var jpg=jBytes.copyOf()
            val media=object:ContentProvider(){
                override fun onCreate()=true
                override fun getType(uri:Uri):String?=null
                override fun insert(uri:Uri,values:ContentValues?):Uri?=error("no write")
                override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("no deletion")
                override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("no write")
                override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                    require(uri==raw||uri==jpeg)
                    val rawFile=uri==raw
                    return MatrixCursor(requireNotNull(p)).apply {
                        addRow(p.map{key->when(key){
                            "_id"->uri.lastPathSegment!!.toLong()
                            "_display_name"->if(rawFile)rName else jName
                            "mime_type"->if(rawFile)"image/x-nikon-nef" else "image/jpeg"
                            "_size"->if(rawFile)nef.size else jpg.size
                            "date_modified"->123L
                            "generation_modified"->17L
                            "is_pending","is_trashed"->0
                            else->error(key)
                        }})
                    }
                }
            }
            media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
            ShadowContentResolver.registerProviderInternal("media",media)
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(raw){nef.copyOf().inputStream()}
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(jpeg){jpg.copyOf().inputStream()}
            val cameraFile=CameraFile(11,jName,jpg.size.toLong(),0x3801,17,CameraFileFormat.JPEG,2016L)
            val stamp=tx.rawPairs47.remember(jpeg,RawSource47(rawHash47("body"),cameraFile,tx.rawPairs47.sha(jpeg)))
            tx.rawPairs47.rememberNef(jpeg,stamp,StoredNef47(raw,tx.rawPairs47.sha(raw),nef.size.toLong(),rName),
                CameraFile(12,rName,nef.size.toLong(),0x3800,17,CameraFileFormat.RAW,2016L))
            val pair=checkNotNull(tx.rawPairs47.verify(jpeg,stamp){})
            val j=jpeg.toString()
            val u=raw.toString()
            val auto=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.15f)))
            val portrait=PortraitHost.algorithms.single{it.id=="textured"}.let{
                PortraitLayer(it.id,it.revision,it.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
            }
            val edited=auto.copy(color=auto.color.copy(adjust=Adjust(contrast=.38f),portrait=portrait))
            store.studio.rate(j,3,true)
            store.studio.rate(u,4,true)
            if(case==Case.RATED){
                assertEquals(RawContinuationStatus47.NO_RECIPE,store.continueRaw47(pair,j).status)
                assertEquals(0L,store.studio.get(u)?.revision)
                assertNull(EditorBatch154.enqueue(db,u,rName,store.manualBlocks202))
                return@runBlocking
            }
            val intake=store.studio.enqueue(j,jName,if(case==Case.AUTO)edited else auto,true)
            store.studio.finish(intake,"content://media/external/file/493")
            val original=store.studio.job(intake.ticket)
            val hold=case in setOf(Case.HELD,Case.EXISTING,Case.RESTORE_FREE)
            val oldHeld=case==Case.RESTORE
            val restore=oldHeld || case==Case.RESTORE_FREE
            when(case){
                Case.OTHER_TARGET -> store.manualBlocks202.record(j,edited.copy(
                    color=edited.color.copy(portrait=portrait.copy(target=com.nikonlink.portrait.api.Target.ALL_RELIABLE))),true)
                Case.OTHER_PHOTO -> store.manualBlocks202.record("content://media/external/file/162",edited,true)
                Case.APPROVED -> {
                    store.manualBlocks202.record(j,edited,true)
                    store.manualBlocks202.record(j,edited,false)
                }
                else -> if(hold)store.manualBlocks202.record(j,edited,true)
            }
            if(case!=Case.AUTO)store.flushJpeg47(j,edited)
            val from=checkNotNull(store.studio.get(j))
            val info=NikonRaw.Info(8280,5520,0,14,1024L,doubleArrayOf(1.0,1.0,1.0),null)
            every { NikonRaw.probe(any(),raw,any()) } returns info
            if(case==Case.EXISTING){
                EditorBatch154.save(db,u,edited.copy(color=edited.color.copy(adjust=Adjust(contrast=-.15f))),true,pair.rawSha256)
                val prior=store.studio.get(u)
                check(store.continueRaw47(pair,j).status==RawContinuationStatus47.EXISTING)
                assertEquals(prior,store.studio.get(u))
                assertFalse(store.manualBlocks202.pending(u,edited))
                assertNotNull(EditorBatch154.enqueue(db,u,rName,store.manualBlocks202))
                assertEquals(original,store.studio.job(intake.ticket))
                return@runBlocking
            }
            if(restore){
                // Emulate a previously recorded, confirmed removal receipt only. No real deletion.
                val prior="content://media/external/file/103"
                val updated=edited.copy(color=edited.color.copy(adjust=Adjust(contrast=.63f)))
                EditorBatch154.save(db,prior,updated,true,pair.rawSha256)
                store.manualBlocks202.record(prior,updated,oldHeld)
                val identity=checkNotNull(tx.rawPairs47.editIdentity83(pair,stamp))
                RawEditReturn83(ctx,prior,pair.rawSha256,identity,from).attached()
                RawEditReturn83.removed(ctx,prior,pair.rawSha256,store.studio.get(prior))
            }
            val completed=store.continueRaw47(pair,j)
            check(completed.status==RawContinuationStatus47.COPIED){completed.message}
            val target=pair
            val dest=target.raw.toString()
            db.close()
            db=open()
            store.database=db
            val row=checkNotNull(store.studio.get(dest))
            check(row.stars==4&&row.favorite)
            assertEquals(if(restore).63f else .38f,row.value().color.adjust.contrast)
            check(store.studio.get(j)==from&&from.stars==3&&from.favorite)
            check(store.continueRaw47(target,j).status==RawContinuationStatus47.EXISTING)
            val reopened=ManualBlocks202(ctx)
            val jWaiting=reopened.pending(j,from.value())
            val rWaiting=reopened.pending(dest,row.value())
            val job=runCatching { EditorBatch154.enqueue(db,dest,rName,reopened) }
            println("FOLLOW205 $case rawHeld=$rWaiting jpegHeld=$jWaiting rawBatch="+job.getOrNull()?.ticket+" failure="+job.exceptionOrNull()?.message)
            assertEquals(original,store.studio.job(intake.ticket))
            assertEquals(hold,jWaiting)
            val expect=if(restore)oldHeld else hold
            assertEquals(expect,rWaiting)
            if(expect){
                assertTrue(job.isFailure)
                check(store.studio.pendingProgress47().isEmpty())
                reopened.record(dest,row.value(),false)
            }else assertTrue(job.getOrThrow()!=null)
            val admitted=checkNotNull(EditorBatch154.enqueue(db,dest,rName,reopened))
            assertEquals(pair.rawSha256,EditorOrigin150.read(admitted))
            assertEquals(hold,reopened.pending(j,from.value()))
            assertEquals(original,store.studio.job(intake.ticket))
            Unit
        }finally{
            unmockkObject(NikonRaw)
            store.editorScope.cancel()
            db.close()
        }
    }
}
