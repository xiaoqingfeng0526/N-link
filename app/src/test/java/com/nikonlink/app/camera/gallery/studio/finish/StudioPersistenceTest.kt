package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class StudioPersistenceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val a = sourceUri("content://media/external/images/media/7")
    private val b = sourceUri("content://media/external/images/media/91")
    private fun open(name: String) = Room.databaseBuilder(app, NLinkDatabase::class.java, name)
        .addMigrations(NLinkDatabase.MIGRATION_3_4).allowMainThreadQueries().build()
    private fun tone(value: Float) = FinishRecipe(color = ColorLayer(adjust = Adjust(brightness = value)))

    private inline fun <T> NLinkDatabase.scoped(block: (NLinkDatabase) -> T): T =
        try { block(this) } finally { close() }

    @Test fun v3RowsSurviveMigrationAndStudioEditsSurviveDatabaseReopen() = runBlocking {
        val name = "studio-v3-fixture.db"
        app.deleteDatabase(name)
        val file = app.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            // The DDL mirrors the v3 entities at f3db6dc, with the two unique indices intact.
            db.execSQL("CREATE TABLE transfer_history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, file_handle INTEGER NOT NULL, file_name TEXT NOT NULL, file_size INTEGER NOT NULL, local_path TEXT NOT NULL, transfer_time INTEGER NOT NULL, status TEXT NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX index_transfer_history_file_handle ON transfer_history (file_handle)")
            db.execSQL("CREATE TABLE paired_devices (address TEXT NOT NULL PRIMARY KEY, device_name TEXT NOT NULL, camera_model TEXT NOT NULL, last_connected INTEGER NOT NULL, auto_connect INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE photo_marks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, storage_id INTEGER NOT NULL, object_handle INTEGER NOT NULL, file_name TEXT NOT NULL, file_size INTEGER NOT NULL, capture_time INTEGER NOT NULL, marked_at INTEGER NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX index_photo_marks_storage_id_object_handle_file_name_file_size_capture_time ON photo_marks (storage_id, object_handle, file_name, file_size, capture_time)")
            db.execSQL("INSERT INTO transfer_history VALUES (4,12,'SAME.JPG',44,'old-content-uri',42,'completed')")
            db.execSQL("INSERT INTO paired_devices VALUES ('test-camera','fixture device','fixture model',32,1)")
            db.execSQL("INSERT INTO photo_marks VALUES (5,7,12,'SAME.JPG',44,42,70)")
            db.version = 3
        }
        try {
            open(name).scoped { db ->
                assertEquals("old-content-uri", db.transferHistoryDao().getByHandle(12)?.localPath)
                assertEquals("fixture model", db.pairedDeviceDao().getAll().first().single().cameraModel)
                assertEquals(70L, db.photoMarkDao().getAll().single().markedAt)
                db.studioDao().save(a, tone(.35f))
                db.studioDao().save(b, tone(.71f))
                db.studioDao().rate(a, 4, true)
            }
            open(name).scoped { db ->
                val dao = db.studioDao()
                assertEquals(4, dao.get(a)?.stars)
                assertEquals(true, dao.get(a)?.favorite)
                assertEquals(tone(.35f), dao.get(a)?.value())
                assertEquals(tone(.71f), dao.get(b)?.value())
                assertEquals(tone(.35f), dao.get(a)?.value())
            }
        } finally { app.deleteDatabase(name) }
    }

    @Test fun exportSnapshotDoesNotMarkNewerEditAndRetryKeepsStableQueueTicket() {
        Room.inMemoryDatabaseBuilder(app, NLinkDatabase::class.java).allowMainThreadQueries().build().scoped { db ->
            val dao = db.studioDao()
            val first = dao.enqueue(a, "SAME.JPG", tone(.35f), false)
            dao.save(a, tone(.71f))
            val second = dao.enqueue(b, "SAME.JPG", tone(.5f), false)
            assertNotEquals(first.ticket, second.ticket)
            dao.publishing(first.ticket, "content://media/external/images/media/800")
            dao.failed(first.ticket, "interrupted")
            assertEquals("failed", dao.job(first.ticket)?.state)
            dao.retry(first.ticket)
            assertEquals("content://media/external/images/media/800", dao.job(first.ticket)?.destination)
            dao.finish(dao.job(first.ticket)!!, "content://media/external/file/800")
            assertEquals(tone(.35f), dao.job(first.ticket)?.value())
            assertEquals(tone(.71f), dao.get(a)?.value())
            assertTrue(dao.get(a)!!.pending)
            assertEquals(first.ticket, dao.result("content://media/external/file/800")?.ticket)
        }
    }

    @Test fun syncColourLeavesLayoutMarksAndExportUntouched() {
        Room.inMemoryDatabaseBuilder(app, NLinkDatabase::class.java).allowMainThreadQueries().build().scoped { db ->
            val dao = db.studioDao()
            val tagged = tone(.1f).copy(layout = LayoutLayer(ratio = OutputRatio.R1_1),
                marks = MarksLayer(exifPlate = true), export = ExportLayer(jpegQuality = 80))
            dao.save(a, tagged)
            dao.save(b, tagged)
            dao.sync(listOf(a, a, b), tone(.35f), RecipeScope.COLOR_ONLY)
            for (source in listOf(a, b)) assertEquals(tagged.copy(color = tone(.35f).color), dao.get(source)?.value())
        }
    }

    @Test fun manualInteractionPausesFollowingWithoutStoppingArrivals() {
        val listening = FilmSession().seed(listOf(a)).manual(a).toggle().manual()
        val arrivals = listening.arrived(b).arrived("content://docs/tree/one/document/third")
        assertEquals(a, arrivals.current)
        assertEquals(2, arrivals.unseen)
        val resumed = arrivals.toggle()
        assertEquals("content://docs/tree/one/document/third", resumed.current)
        assertEquals(0, resumed.unseen)
        val disabled = resumed.toggle().arrived("content://docs/tree/one/document/fourth")
        assertFalse(disabled.follow)
        assertEquals(resumed.current, disabled.current)
        assertEquals(4, disabled.film.size)
    }
}
