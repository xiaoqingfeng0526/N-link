package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import java.util.concurrent.Callable
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class PngSync169Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val source="content://media/external/file/411"
    private val second="content://media/external/file/412"
    private val jpeg="content://media/external/file/413"
    private val jpg=ExportLayer(jpegQuality=83)
    private val png=jpg.copy(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
    private val edit=FinishRecipe.fresh63().copy(export=jpg)
    private val rawPng=edit.copy(export=png)
    private val shaA="a".repeat(64)
    private val shaB="b".repeat(64)
    private val prefs get()=app.getSharedPreferences("studio",Context.MODE_PRIVATE)
    private fun <T> store(block:(FinishStore)->T):T {
        val store=FinishStore(app,AppSettings(app))
        try{return block(store)}finally{store.editorScope.cancel();store.pipeline.shutdown()}
    }
    private fun db(name:String,block:(NLinkDatabase)->Unit) {
        val db=Room.databaseBuilder(app,NLinkDatabase::class.java,name).allowMainThreadQueries().build()
        try{block(db)}finally{db.close()}
    }

    private fun prepare(db:NLinkDatabase,s:FinishStore) {
        s.database=db
        val photos=listOf(source to "One.NEF",second to "Two.NEF",jpeg to "Three.JPG").map {
            StudioPhoto(android.net.Uri.parse(it.first),it.second,it.first)
        }
        s.seedFilm(photos,photos.first())
        db.studioDao().rate(source,5,true)
        EditorBatch154.save(db,second,edit,true,shaB)
        EditorBatch154.save(db,jpeg,edit,true,null)
    }
    private fun rows(db:NLinkDatabase)=listOf(source,second,jpeg).map {db.studioDao().get(it)}
    @Test fun rejectMixedBeforeWrites() {
        db("mix169"){db->store{s->
            prepare(db,s)
            val before=rows(db)
            for(scope in listOf(RecipeScope.ALL,RecipeScope.EXPORT_ONLY)){
                val ex=runCatching{kotlinx.coroutines.runBlocking{
                    s.syncFilm169(listOf(source,second,jpeg),rawPng,scope)
                }}.exceptionOrNull()
                println("mixed "+scope+" "+ex)
                assertTrue(ex is IllegalArgumentException && "NEF" in ex.message!! && "第 3" in ex.message!!)
                assertEquals(before,rows(db))
            }
            val alternate=rawPng.copy(color=rawPng.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
            s.syncFilmChecked169(listOf(second,jpeg),alternate,RecipeScope.COLOR_ONLY){}
            assertEquals(jpg,db.studioDao().get(jpeg)!!.value().export)
            assertEquals(alternate.color.rawDevelop,db.studioDao().get(jpeg)!!.value().color.rawDevelop)
        }}
    }
    @Test fun halfTurnKeepsOriginalRecipeWhenSyncingPng182() {
        db("half182"){db->store{s->
            prepare(db,s)
            val crop=PhotoCrop(.11f,.16f,.92f,.96f,turns=2,flipY=true)
            EditorBatch154.save(db,second,edit.copy(photoCrop=crop),true,shaB)
            val other=db.studioDao().get(jpeg)
            s.syncFilmChecked169(listOf(source,second),rawPng,RecipeScope.EXPORT_ONLY){}
            val kept=db.studioDao().get(second)!!.value()
            assertEquals(crop,kept.photoCrop)
            assertEquals(png,kept.export)
            assertEquals(other,db.studioDao().get(jpeg))
            assertNull(rawGraphIssue137(kept,true,true){false})
            assertNotNull(rawGraphIssue137(kept,false,true){true})
        }}
    }
    @Test fun rollbackOnFinalIncompatibleCrop() {
        db("crop169"){db->store{s->
            prepare(db,s)
            EditorBatch154.save(db,second,edit.copy(photoCrop=PhotoCrop(turns=1)),true,shaB)
            val before=rows(db)
            for(scope in listOf(RecipeScope.ALL,RecipeScope.EXPORT_ONLY)){
                val ex=runCatching{s.syncFilmChecked169(listOf(source,second),rawPng,scope){}}.exceptionOrNull()
                println("crop "+scope+" "+ex)
                assertTrue(ex is IllegalArgumentException && "旋转" in ex.message!!)
                assertEquals(before,rows(db))
            }
        }}
    }
    @Test fun rollbackAfterFinalWriteOnCancellation() {
        db("cancel169"){db->store{s->
            prepare(db,s)
            val before=rows(db)
            val ex=runCatching{s.syncFilmChecked169(listOf(source,second),rawPng,RecipeScope.ALL){
                if(db.inTransaction() && db.studioDao().get(second)!!.value().export==png)
                    throw java.util.concurrent.CancellationException("after second write")
            }}.exceptionOrNull()
            println("cancel "+ex)
            assertTrue(ex is java.util.concurrent.CancellationException)
            assertEquals(before,rows(db))
        }}
    }
    @Test fun savedTargetsRetainIdentityAndRating() {
        db("ok169"){db->store{s->
            prepare(db,s)
            val alternate=rawPng.copy(color=rawPng.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
            kotlinx.coroutines.runBlocking{s.syncFilm169(listOf(source,second,source),alternate,RecipeScope.EXPORT_ONLY)}
        }}
        db("ok169"){db->
            val a=db.studioDao().get(source)!!
            assertEquals(5,a.stars)
            assertTrue(a.favorite)
            assertEquals(png,a.value().export)
            val ticket=EditorBatch154.enqueue(db,second,"Two.NEF")!!
            assertEquals(shaB,EditorOrigin150.read(ticket))
            assertEquals(png,ticket.value().export)
            assertEquals(jpg,db.studioDao().get(jpeg)!!.value().export)
        }
    }

    @Test fun inheritedPngRejectsCameraCalibrationEvenFromJpegDonor() {
        db("color170"){db->store{s->
            prepare(db,s)
            EditorBatch154.save(db,second,rawPng,true,shaB)
            val first=rows(db)
            val donor=edit.copy(color=edit.color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE))
            val err=runCatching { s.syncFilmChecked169(listOf(jpeg,second),donor,RecipeScope.COLOR_ONLY){} }.exceptionOrNull()
            println("color error=$err pngDevelop="+db.studioDao().get(second)!!.value().color.rawDevelop)
            assertTrue(err is IllegalArgumentException && "第 2" in err.message!! && "机内" in err.message!!)
            assertEquals(first,rows(db))
        }}
    }
    @Test fun retainedPngCannotInheritUnsupportedLayout() {
        db("layout170"){db->store{s->
            prepare(db,s)
            EditorBatch154.save(db,second,rawPng,true,shaB)
            val first=rows(db)
            val donor=edit.copy(layout=edit.layout.copy(ratio=OutputRatio.R1_1))
            val err=runCatching{s.syncFilmChecked169(listOf(source,second),donor,RecipeScope.LAYOUT_ONLY){}}.exceptionOrNull()
            println("layout error=$err pngRatio="+db.studioDao().get(second)!!.value().layout.ratio)
            assertTrue(err is IllegalArgumentException && "第 2" in err.message!!)
            assertEquals(first,rows(db))
        }}
    }
    @Test fun compatibleSyncKeepsFormatsAndAllowsChangingPngBackToJpeg() {
        db("ok170"){db->store{s->
            prepare(db,s)
            EditorBatch154.save(db,second,rawPng,true,shaB)
            val valid=edit.copy(layout=edit.layout.copy(formatId="WHITE_BORDER"))
            s.syncFilmChecked169(listOf(jpeg,second),valid,RecipeScope.LAYOUT_ONLY){}
            val dao=db.studioDao()
            assertEquals(png,dao.get(second)!!.value().export)
            assertEquals(jpg,dao.get(jpeg)!!.value().export)
            for(id in listOf(jpeg,second))assertEquals(valid.layout,dao.get(id)!!.value().layout)
            s.syncFilmChecked169(listOf(second),edit,RecipeScope.EXPORT_ONLY){}
            assertEquals(jpg,dao.get(second)!!.value().export)
            assertEquals(shaB,EditorBatch154.identity(dao.get(second)))
        }}
    }
}
