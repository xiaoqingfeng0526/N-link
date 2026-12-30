package com.nikonlink.app.camera.gallery

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.*
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class UsbOwned186Test {
    @Test fun committedBeforeRoomCrashIsRecoverableByExistingQueue()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val prefs=AppSettings(ctx)
        val db=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"owned186.db").allowMainThreadQueries().build()
        val service=spyk(FinishStore(ctx,prefs).also { it.database=db })
        every {service.resumeJobs()} just Runs
        val tx=TransferManager(ctx,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),
            mockk(relaxed=true),mockk(relaxed=true),mockk {every {wifiFrequencyMhz} returns MutableStateFlow(0)},
            prefs,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),service,mockk(relaxed=true))
        val journal=CaptureSourceJournal11(File(ctx.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val plan=b.plan.copy(nef=false,jpeg=true)
        b.task.automatic=plan
        val lease=checkNotNull(b.offer())
        var fail=true
        coEvery { service.acceptCapturedSource(any(),any()) } coAnswers {
            if(fail)throw java.io.IOException("after atomic commit, before Room")
            callOriginal()
        }
        try {
            val first=tx.saveAutomatic(b.original,b.file,b.file.fileName,plan,part186=lease)
            assertTrue(first is TransferManager.SaveOutcome.Failed)
            assertTrue(lease.retired);assertFalse(b.original.exists())
            val entry=journal.pending().single()
            assertTrue(journal.verify(entry){})
            assertNull(db.studioDao().next())
            fail=false
            service.acceptCapturedSource(entry){}
            val ticket=checkNotNull(db.studioDao().next())
            assertEquals(android.net.Uri.fromFile(entry.source).toString(),ticket.source)
            assertTrue(journal.admitted49(entry))
            assertTrue(journal.pending().isEmpty())
            val retry=OwnedPart186Test.Box(ctx.cacheDir)
            retry.task.automatic=plan
            val second=tx.saveAutomatic(retry.original,retry.file,retry.file.fileName,plan,part186=checkNotNull(retry.offer()))
            assertTrue(second is TransferManager.SaveOutcome.Saved)
            assertEquals(ticket.ticket,db.studioDao().next()?.ticket)
            assertEquals(1,db.studioDao().pendingProgress47().size)
            assertArrayEquals(b.bytes,entry.source.readBytes())
            println("CHAIN186 lease="+lease.retired+" replay="+second.javaClass.simpleName+" remaining=1 ack=true")
        }finally{db.close()}
    }
}
