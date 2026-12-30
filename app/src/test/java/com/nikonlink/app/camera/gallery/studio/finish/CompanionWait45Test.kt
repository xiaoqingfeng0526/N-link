package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.AutoOutput
import com.nikonlink.app.camera.gallery.CameraFile
import com.nikonlink.app.camera.gallery.CameraFileFormat
import com.nikonlink.app.camera.gallery.TransferTask
import com.nikonlink.app.camera.gallery.TransferTaskStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionWait45Test {
    @get:Rule val tmp = TemporaryFolder()
    private val group = "a".repeat(64)
    private fun entry(raw:Boolean=false) = CaptureSourceJournal11.Entry(
        tmp.newFolder(), "e".repeat(64), "d".repeat(64), 1000L,
        if(raw)"DSC_001.NEF" else "DSC_001.JPG", "{}", false, null, 0L,
        if(raw) AutoDelivery11.FULL else AutoDelivery11.QUICK, group)
    private fun task(status:TransferTaskStatus,raw:Boolean=true,key:String=group):TransferTask {
        val file = CameraFile(if(raw)2 else 1, if(raw)"DSC_001.NEF" else "DSC_001.JPG",
            1000L, 0x3801, 1, if(raw) CameraFileFormat.RAW else CameraFileFormat.JPEG)
        return TransferTask(file, status, automatic=AutoOutput(!raw, raw, FinishRecipe(),
            studioQueue=true, delivery=if(raw) AutoDelivery11.FULL else AutoDelivery11.QUICK,
            pairedDeliveryGroup=key))
    }

    @Test fun knownSlowRawDoesNotBorrowTheJpegAfterOrphanGrace() = runTest {
        val e=entry()
        val q=MutableStateFlow(listOf(task(TransferTaskStatus.PENDING)))
        assertTrue(CompanionWait45.requiresNef(e,q.value))
        val check=async { CompanionWait45.await(e,q) }
        advanceTimeBy(2_500);runCurrent()
        assertFalse(check.isCompleted)
        q.value=listOf(task(TransferTaskStatus.DOWNLOADING))
        advanceTimeBy(20_000);runCurrent()
        assertFalse(check.isCompleted)
        q.value=listOf(task(TransferTaskStatus.COMPLETED))
        check.await()
        assertEquals(22_500L,currentTime)
        // The production path first looks up the real ticket under its receipt mutex.
        // If it does not exist even now, no JPEG-backed FULL may be created.
        assertNotNull(CompanionWait45.holdReason(e,q.value))
    }

    @Test fun knownSlowRawIsBoundedWithoutManufacturingAnIrreversibleFallback() = runTest {
        val q=MutableStateFlow(listOf(task(TransferTaskStatus.DOWNLOADING)))
        val e=entry()
        CompanionWait45.await(e,q)
        assertEquals(120_000L,currentTime)
        assertNotNull(CompanionWait45.holdReason(e,q.value))
    }

    @Test fun failedCanceledOrForgottenRawSurvivesReopen() = runTest {
        for (state in listOf(TransferTaskStatus.FAILED,TransferTaskStatus.CANCELLED,null)) {
            val q=MutableStateFlow(listOf(task(TransferTaskStatus.DOWNLOADING)))
            val e=entry()
            assertTrue(CompanionWait45.requiresNef(e,q.value))
            val wait=async{CompanionWait45.await(e,q)}
            advanceTimeBy(4_000)
            q.value=if(state==null)emptyList() else listOf(task(state))
            wait.await()
            assertNotNull(CompanionWait45.holdReason(e,q.value))
            assertNotNull(CompanionWait45.holdReason(e.copy(),emptyList()))
        }
    }

    @Test fun rawFirstOrUnprovenOrphanStillUnblocksQuickAndFull() = runTest {
        val orphan=entry()
        val unrelated=listOf(task(TransferTaskStatus.PENDING,key="c".repeat(64)),task(TransferTaskStatus.PENDING,raw=false))
        CompanionWait45.await(orphan,MutableStateFlow(unrelated))
        assertEquals(2_400L,currentTime)
        assertNull(CompanionWait45.holdReason(orphan,unrelated))
        assertNull(CompanionWait45.holdReason(entry(raw=true),listOf(task(TransferTaskStatus.FAILED,raw=false))))
        assertNull(CompanionWait45.holdReason(orphan.copy(pairedGroup=null),listOf(task(TransferTaskStatus.DOWNLOADING))))
    }

    @Test fun lateArrivalDuringGraceAndCancellation() = runTest {
        val q=MutableStateFlow<List<TransferTask>>(emptyList())
        val e=entry()
        val wait=async{CompanionWait45.await(e,q)}
        advanceTimeBy(1_000)
        q.value=listOf(task(TransferTaskStatus.PENDING))
        advanceTimeBy(2_000);runCurrent()
        assertFalse(wait.isCompleted)
        wait.cancel();advanceUntilIdle()
        assertTrue(wait.isCancelled)
        assertNotNull(CompanionWait45.holdReason(e,emptyList()))
    }

    @Test fun previousModeWaitsForTheFirstReadOnlyWhenActive() = runTest {
        val gate=PreviousCapture45()
        val prev=AutoStudio(enabled=true,source=StudioSource.PREVIOUS)
        assertTrue(gate.awaitIfSelected(prev.copy(enabled=false)))
        assertTrue(gate.awaitIfSelected(prev.copy(source=StudioSource.CURRENT)))
        assertEquals(0L,currentTime)
        val first=async { gate.awaitIfSelected(prev) }
        advanceTimeBy(320);runCurrent()
        assertFalse(first.isCompleted)
        val saved=FinishRecipe()
        gate.observed(0L,saved)
        assertTrue(first.await())
        assertSame(saved,gate.value)
        assertTrue(gate.awaitIfSelected(prev))
        assertEquals(320L,currentTime)
    }

    @Test fun missingPreviousAndDroppedReadFailSafeAndStayBounded() = runTest {
        val config=AutoStudio(enabled=true,source=StudioSource.PREVIOUS)
        val gate=PreviousCapture45()
        assertFalse(gate.awaitIfSelected(config))
        assertEquals(1500L,currentTime)
        assertNull(config.recipe(FinishRecipe(),gate.value))
        gate.observed(0L,null)
        assertTrue(gate.awaitIfSelected(config))
        assertNull(config.recipe(FinishRecipe(),gate.value))
        assertEquals(1500L,currentTime)
    }

    @Test fun staleFirstReadCannotOverwriteNewlyPublishedAutomaticEdit() = runTest {
        val gate=PreviousCapture45()
        val rev=gate.revision
        val published=FinishRecipe()
        val stale=FinishRecipe()
        val config=AutoStudio(enabled=true,source=StudioSource.PREVIOUS)
        val first=async { gate.awaitIfSelected(config) }
        val second=async { gate.awaitIfSelected(config) }
        runCurrent()
        first.cancel()
        gate.published(published)
        assertTrue(second.await())
        assertTrue(first.isCancelled)
        val next=gate.observed(rev,stale)
        assertSame(published,gate.value)
        assertEquals(1L,next)
        val fresh=FinishRecipe()
        gate.observed(next,fresh)
        assertSame(fresh,gate.value)
    }

}
