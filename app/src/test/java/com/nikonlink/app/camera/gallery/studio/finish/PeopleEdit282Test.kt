package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class PeopleEdit282Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val source="file:///private/image.nef"
    private val request=FinishRecipe.fresh63().copy(peopleRevision282="1".repeat(32))
    private val sha="a".repeat(64)
    private val layer=PortraitLayer("textured","1",sha,1f,Target.SELECTED_THIS_IMAGE,sha,listOf(0),
        anchor183="$sha;1;0,1,2,8,9",faceStrengths282=listOf(.4f))
    private fun resolved(r:FinishRecipe)=r.copy(peopleRevision282=null,color=r.color.copy(portrait=layer))
    private fun db(block:StudioDao.()->Unit) {
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try{db.studioDao().block()}finally{db.close()}
    }
    private fun StudioDao.admit(r:FinishRecipe,mode:AutoDelivery11)=
        enqueueCaptureVersions(source,"image.nef",sha,FinishJson.toJson(r).toString(),r,mode.name)
    private fun StudioDao.complete(job:StudioJob){
        finish(job,"content://out/1")
        PeopleEdit282.retain(this,job,resolved(job.value()))
    }
    @Test fun singleDerivedNeverSignsAnotherOutput() {
        for(mode in listOf(AutoDelivery11.QUICK,AutoDelivery11.FULL))db {
            val input=if(mode==AutoDelivery11.QUICK)request.copy(export=ExportLayer(
                sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)) else request
            val job=admit(input,mode).single()
            assertEquals(-1L,job.revision)
            rate(source,4,true)
            complete(job)
            val edit=get(source)!!
            assertEquals(resolved(input),edit.value())
            assertEquals(0L,edit.exported)
            assertEquals(4,edit.stars)
            assertTrue(edit.favorite)
            assertEquals(mode==AutoDelivery11.QUICK,Quick169.seed(edit))
        }
    }
    @Test fun bothVersionsKeepOriginalChoiceInEitherOrderOfQuality(){
        for(size in listOf(SizeMode.SOURCE,SizeMode.SOCIAL))db{
            val input=request.copy(export=ExportLayer(sizeMode=size))
            val jobs=admit(input,AutoDelivery11.BOTH)
            complete(jobs.first())
            complete(jobs.last())
            val edit=get(source)!!
            assertEquals(resolved(input),edit.value())
            assertEquals(1L,edit.exported)
        }
    }
    @Test fun existingIdenticalEditAndInterveningManualChangesStayUntouched(){
        db{
            val prior=save(source,request)
            complete(admit(request,AutoDelivery11.FULL).single())
            assertEquals(prior,get(source))
        }
        db{
            val job=admit(request,AutoDelivery11.FULL).single()
            val next=save(source,request.copy(photoCrop=PhotoCrop(left=.1f)))
            complete(job)
            assertEquals(next,get(source))
        }
    }
    @Test fun presetsAndSyncDropBothUnresolvedTokensAndBoundFaces()=db {
        val files=FinishFiles(app,app.cacheDir)
        for(input in listOf(request,resolved(request))){
            val uri=Uri.parse("content://test/export282")
            ByteArrayOutputStream().use { output->
                org.robolectric.Shadows.shadowOf(app.contentResolver).registerOutputStream(uri,output)
                files.export(uri,input)
                val text=output.toString("UTF-8")
                assertTrue(text.contains("version"))
                assertFalse(text.contains("peopleRevision282")||text.contains("faceStrengths282")||text.contains(sha))
                for(scope in listOf(RecipeScope.ALL,RecipeScope.COLOR_ONLY)){
                    val read=files.resolve(FinishJson.toJson(input),FinishRecipe(),scope)
                    assertNull(read.color.portrait)
                    assertNull(read.peopleRevision282)
                    sync(listOf(source),input,scope)
                    assertNull(get(source)!!.value().peopleRevision282)
                    assertNull(get(source)!!.value().color.portrait)
                }
            }
        }
    }
}
