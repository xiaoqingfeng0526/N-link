package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=android.app.Application::class)
class RawEditReturn83Test {
    @Test fun explicitDeleteAndVerifiedReceiptPreserveOnlyUnchangedEdits() {
        val ctx:Context=RuntimeEnvironment.getApplication()
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"return83.db").allowMainThreadQueries().build()
        var db=open()
        val old="content://media/external/file/601"
        val fresh="content://media/external/file/602"
        val sha="a".repeat(64)
        val capture="b".repeat(64)
        val jpeg="content://media/external/file/600"
        fun contrast(c:Float)=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=c)))
        try {
            val saved=db.studioDao().save(jpeg,contrast(.11f))
            db.studioDao().save(old,contrast(-.31f))
            db.studioDao().rate(old,4,true)
            val prior=checkNotNull(db.studioDao().get(old))
            RawEditReturn83(ctx,old,sha,capture,saved).attached()
            fun lookup()=RawEditReturn83(ctx,fresh,sha,capture,saved)
            assertNull(lookup().restore(db.studioDao()))
            RawEditReturn83.removed(ctx,old,"f".repeat(64),prior)
            assertNull(lookup().restore(db.studioDao()))
            RawEditReturn83.removed(ctx,old,sha,prior)
            db.close(); db=open()
            val dao=db.studioDao()
            assertEquals(prior.copy(source=fresh),lookup().restore(dao))
            assertNull(RawEditReturn83(ctx,fresh,sha,"e".repeat(64),saved).restore(dao))
            assertNull(RawEditReturn83(ctx,fresh,sha,capture,saved.copy(revision=2L)).restore(dao))
            dao.rate(fresh,2,false)
            assertEquals(prior.copy(source=fresh,stars=2,favorite=false),lookup().restore(dao))
            dao.save(fresh,contrast(.32f))
            assertNull(lookup().restore(dao))
            val third="content://media/external/file/603"
            val observer=RawEditReturn83(ctx,third,sha,capture,saved)
            assertNotNull(observer.restore(dao))
            dao.save(old,FinishRecipe())
            assertNull(observer.restore(dao))
            assertEquals(.32f,dao.get(fresh)!!.value().color.adjust.contrast)
        } finally {db.close()}
    }
}
