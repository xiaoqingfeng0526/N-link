package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioDao
import com.nikonlink.app.shared.data.StudioJob
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class RawMask180Test {
    private val sky = LocalMask(LocalMaskKind.SKY, exposure = .8f,
        raster = LocalRaster.of(2, 2, byteArrayOf(0, 1, 2, -1)))
    private val request = FinishRecipe.fresh63().copy(
        export = ExportLayer(sizeMode = SizeMode.SOURCE, format = StillFormat129.PNG),
        automaticMasks = listOf(AutoMaskCommand.from(sky)))
    private val actual = request.copy(automaticMasks = emptyList(), photoLocal = PhotoLocal(masks = listOf(sky)))
    private fun source(n: Int) = "file:///files/${CaptureSourceJournal11.DIRECTORY}/${CaptureVersions11.hash(n.toString())}/origin.nef"

    private fun db(run: (NLinkDatabase, StudioDao) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try { run(db, db.studioDao()) } finally { db.close() }
    }

    private fun StudioDao.both(n: Int, r: FinishRecipe = request) =
        enqueueCaptureVersions(source(n), "IMG.NEF", CaptureVersions11.hash(n.toString()),
            FinishJson.toJson(r).toString(), r, "BOTH")

    private fun StudioDao.issue(n: Int, r: FinishRecipe = request): StudioJob =
        both(n, r).single { CaptureVersions11.full(it.ticket) }.also { publishing(it.ticket, "") }

    @Test fun fullOwnsAppliedMasksAndKeepsFrozenCommands() = db { db, dao ->
        dao.rate(source(1), 4, true)
        val both = dao.both(1)
        val quick = both.single { CaptureVersions11.quick(it.ticket) }
        dao.publishing(quick.ticket, "")
        RawMask180.retain(db, dao, quick, quick.value(), actual)
        dao.finish(quick, "quick")
        assertEquals(request, dao.get(source(1))!!.value())
        val full = both.single { CaptureVersions11.full(it.ticket) }
        dao.publishing(full.ticket, "")
        RawMask180.retain(db, dao, full, request, actual)
        assertTrue(dao.get(source(1))!!.pending)
        dao.finish(full, "full")
        val saved = dao.get(source(1))!!
        assertEquals(4, saved.stars)
        assertTrue(saved.favorite)
        assertFalse(saved.pending)
        assertEquals(actual, saved.value())
        assertNull(saved.value().stillProblem129(true, false, false))
        assertEquals(request, dao.job(full.ticket)!!.value())
    }

    @Test fun manualSameOrNewerAndCancelledAndSiblingAreNeverOverwritten() = db { db, dao ->
        dao.save(source(2), request)
        val manual = dao.issue(2)
        RawMask180.retain(db, dao, manual, request, actual)
        dao.finish(manual, "manual")
        assertEquals(request, dao.get(source(2))!!.value())
        assertTrue(dao.get(source(2))!!.pending)
        val newer = dao.issue(3)
        dao.save(source(3), request.copy(photoCrop = PhotoCrop(left = .15f)))
        dao.save(source(3), request)
        RawMask180.retain(db, dao, newer, request, actual)
        dao.finish(newer, "newer")
        assertTrue(dao.get(source(3))!!.pending)
        assertEquals(request, dao.get(source(3))!!.value())
        val failed = dao.issue(4)
        dao.failed(failed.ticket, "cancel")
        RawMask180.retain(db, dao, failed, request, actual)
        assertEquals(request, dao.get(source(4))!!.value())
        val sibling = dao.issue(5)
        assertFalse(RawMask180.owns(sibling, dao.get(source(4))!!))
        assertFalse(RawMask180.owns(sibling.copy(ticket = failed.ticket), dao.get(source(5))!!))
        assertThrows(IllegalStateException::class.java) {
            RawMask180.retain(db, dao, sibling, request, actual.copy(photoCrop = PhotoCrop(left = .3f)))
        }
    }

    @Test fun quickAlreadySignedSocialDoesNotBlockItsVerifiedFullSibling() = db { db, dao ->
        val social = request.copy(export = request.export.copy(sizeMode = SizeMode.SOCIAL, format = StillFormat129.JPEG))
        val pair = dao.both(7, social)
        val fast = pair.single { CaptureVersions11.quick(it.ticket) }
        dao.finish(fast, "quick")
        assertFalse(dao.get(source(7))!!.pending)
        val full = pair.single { CaptureVersions11.full(it.ticket) }
        dao.publishing(full.ticket, "")
        RawMask180.retain(db, dao, full, full.value(), actual.copy(export = full.value().export))
        dao.finish(full, "full")
        assertEquals(actual.copy(export = social.export), dao.get(source(7))!!.value())
        assertFalse(dao.get(source(7))!!.pending)
    }

    @Test fun confirmedFormatAndRetryUseOriginalTicketWithNoSecondOrder() = db { db, dao ->
        val held = request.copy(export = request.export.copy(pendingOutput154 = true))
        val parked = dao.both(6, held).single { CaptureVersions11.full(it.ticket) }
        assertNull(OutputHold154.retry(db, dao, parked.ticket, request.export))
        val full = dao.job(parked.ticket)!!
        dao.publishing(full.ticket, "")
        RawMask180.retain(db, dao, full, request, actual)
        dao.failed(full.ticket, "storage")
        dao.retry(full.ticket)
        val retried = dao.job(full.ticket)!!
        dao.publishing(full.ticket, "")
        RawMask180.retain(db, dao, retried, request, actual)
        dao.finish(retried, "saved")
        assertFalse(dao.get(source(6))!!.pending)
        assertEquals(actual, dao.get(source(6))!!.value())
        assertEquals(request, dao.job(parked.ticket)!!.value())
    }
}
