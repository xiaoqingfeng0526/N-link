package com.nikonlink.app.camera.gallery

import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.TransferRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class JpegHistoryTest {
    @Test fun laterOriginalReplacesCopyHistoryAndCannotBeOverwrittenByAnotherShare() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.transferHistoryDao()
            val share = TransferRecord(fileHandle = 11, fileName = "a_share.JPG", fileSize = 101, localPath = "copy")
            dao.insert(share)
            dao.insert(share.copy(fileHandle = 12, fileName = "b.JPG"))
            assertEquals(2, dao.jpegCopies(listOf(11, 12)).size)
            dao.promoteOriginal(11, "a.JPG", 200, "original")
            dao.promoteOriginal(12, "b.NEF", 300, "raw")
            dao.insert(share)
            assertEquals("original", dao.getByHandle(11)?.localPath)
            assertEquals("raw", dao.getByHandle(12)?.localPath)
            assertEquals(1, dao.jpegCopies(listOf(11, 12)).size)
        } finally { db.close() }
    }
}
