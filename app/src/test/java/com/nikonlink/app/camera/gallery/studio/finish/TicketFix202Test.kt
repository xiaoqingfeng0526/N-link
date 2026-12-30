package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assert.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class TicketFix202Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private fun db()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"cold200.db").allowMainThreadQueries().build()
    private fun store(db:NLinkDatabase)=FinishStore(ctx,AppSettings(ctx)).apply { database=db }
    private val journal=CaptureSourceJournal11(File(ctx.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
    private fun broken(wait:Boolean=false)=FinishJson.toJson(FinishRecipe()).apply {
        getJSONObject("color").put("source","OBSOLETE_200")
        if(wait)put("waitForAutoOutput154",true)
    }.toString()
    private fun freeze(i:Int, frozen:String,delivery:AutoDelivery11=AutoDelivery11.LEGACY):CaptureSourceJournal11.Entry {
        val f=File(ctx.cacheDir,"original-$i.nef").apply { writeBytes(ByteArray(4096){(i+it).toByte()}) }
        return journal.prepare(f,"DSC_0001.NEF",frozen,false,null,0L,{CaptureVersions11.hash("$i:$it")},{},delivery)
    }

    @Test fun malformedOldTicketKeepsFailureAndIntactJournalNextToPendingFormat()=runBlocking {
        val db=db();val store=store(db);val dao=db.studioDao()
        try{
            val e=freeze(71,broken())
            val wait=freeze(72,broken(true))
            val rows=listOf(e,wait).mapIndexed { i,x->
                val id=(if(i==0)"auto:bytes:" else "auto:held154:bytes:")+x.receipt
                StudioJob(id,Uri.fromFile(x.source).toString(),x.name,-1L,x.recipe,true,i.toLong()).also{ check(dao.insert(it)!=-1L) }
            }
            val calls=CopyOnWriteArrayList<String>()
            store.exportTimingFixture={ticket,event,_->if(event=="render_entered_ns")calls.add(ticket)}
            store.recoverCapturedSources()
            withTimeout(6000L){while(rows.any{dao.job(it.ticket)?.state in setOf("running","queued")})delay(10)}
            for((i,row) in rows.withIndex()){
                val x=if(i==0)e else wait
                val outcome=checkNotNull(dao.job(row.ticket))
                assertEquals(if(i==0)"failed" else "blocked_base",outcome.state)
                if(i==0)assertTrue(outcome.failure.contains("source")) else assertEquals(Unreadable200.MESSAGE,outcome.failure)
                assertEquals(row,outcome.copy(state=row.state,failure=""))
                assertNull(dao.job(Unreadable200.key(x)))
                assertTrue(journal.verify(x){})
                assertFalse(journal.admitted49(x))
            }
            assertTrue(calls.isEmpty())
            assertEquals(setOf(e.receipt,wait.receipt),journal.pending().map{it.receipt}.toSet())
            println("LEGACY202 old=failed_source held=blocked_base pending=2 shadow=0 rendered=0")
            Unit
        }finally{store.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }
}
