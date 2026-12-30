package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.*
import com.nikonlink.app.ui.processing.watchEntry92
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
class Burst200Test {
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

    @Test fun alreadyPausedUnreadableNeverCrashesRetry(){
        val db=db()
        try {
            val dao=db.studioDao()
            for(wait in listOf(true,false)) {
                val r=broken(wait)
                val id="auto:"+(if(wait)"held154:" else "")+"bytes:"+CaptureVersions11.hash(r)
                val held=StudioJob(id,"content://app/$wait","DSC_0001.NEF",-1L,r,true,0,"blocked_base",failure="held")
                dao.insert(held)
                val result=runCatching { OutputHold154.retry(db,dao,id,ExportLayer()) }
                println("HELD pending=$wait result=$result state="+dao.job(id)?.state)
                assertTrue(result.isSuccess && !result.getOrNull().isNullOrEmpty())
                assertEquals(held,dao.job(id))
            }
        }finally { db.close() }
    }
    @Test fun interruptedReceiptsMixedBacklogAndRepeatedViews()=runBlocking{
        val valid=FinishJson.toJson(FinishRecipe()).toString()
        val rows=(1..8).map { freeze(it,if(it==3)broken() else valid) }
        val db=db();val store=store(db)
        val calls=CopyOnWriteArrayList<String>()
        val release=CountDownLatch(1)
        try{
            store.exportTimingFixture={ticket,event,_->
                if(event=="claimed_ns"){
                    calls+=ticket
                    if(calls.size==1)check(release.await(15,TimeUnit.SECONDS))
                    throw IllegalStateException("before decoder")
                }
            }
            store.recoverCapturedSources()
            withTimeout(9000){while(calls.isEmpty() || rows.filterIndexed{i,_->i!=2}.any{!journal.admitted49(it)})delay(10)}
            val dao=db.studioDao()
            val backlog=dao.pendingProgress47()
            val ok=backlog.filter{it.hold.isEmpty()}
            val a=ok.last();val b=ok[ok.size-2]
            val view=watchEntry92(dao,a.source,a.ticket).first()
            assertTrue(view.eligible)
            repeat(24){
                store.prioritizeViewed92(a.source,a.ticket)
                store.prioritizeViewed92(b.source,b.ticket)
            }
            store.prioritizeViewed92(a.source,a.ticket)
            withTimeout(4000){while(store.nextForView92(listOf(calls.first()))?.ticket!=a.ticket)delay(10)}
            repeat(4){store.resumeJobs()}
            release.countDown()
            withTimeout(10000){while(dao.pendingProgress47().any{it.hold.isEmpty()})delay(10)}
            assertEquals(7,calls.size)
            assertEquals(calls.size,calls.toSet().size)
            assertEquals(a.ticket,calls[1])
            assertTrue(rows.all{journal.verify(it){}})
            val held=dao.viewHead92(Uri.fromFile(rows[2].source).toString())
            println("BURST cold=8 claims="+calls.size+" distinct="+calls.toSet().size+" priorityNext="+(a.ticket==calls[1])+
                " held="+held?.state+" acknowledged="+rows.count{journal.admitted49(it)}+" disk="+rows.count{journal.verify(it){}})
            assertEquals("blocked_base",held?.state)
            assertEquals(broken(),journal.pending().single().recipe)
            assertTrue(dao.job(held!!.ticket)!!.recipe.length<150)
            Unit
        } finally {
            release.countDown();store.editorScope.coroutineContext.job.cancelAndJoin();db.close()
        }
    }
    private fun id(e:CaptureSourceJournal11.Entry)="auto:unreadable200:"+e.receipt

    @Test fun explicitAfterCompatibleUpdateWithTwoRolesAndForeignRow()=runBlocking {
        val preset=FinishRecipe(color=ColorLayer(adjust=Adjust(brightness=.17f)))
        val frozen=FinishJson.toJson(preset).toString()
        val valid=freeze(9,frozen,AutoDelivery11.BOTH)
        val changed=freeze(10,frozen)
        val stale=freeze(11,broken())
        val entries=listOf(valid,changed,stale)
        val old=db();try {
            for(e in entries){
                // Represents a prior version which could not read these recipes.
                Unreadable200.park(old,old.studioDao(),e)
                Unreadable200.park(old,old.studioDao(),e)
            }
            assertEquals(3,old.studioDao().pendingProgress47().size)
        }finally { old.close()
        }
        val db=db();val dao=db.studioDao();val store=store(db)
        val claims=CopyOnWriteArrayList<String>()
        val untouched=dao.job(id(stale))
        try {
            store.exportTimingFixture={ticket,event,_->
                if(event=="claimed_ns"){ claims+=ticket; throw IllegalStateException("before decoder") }
            }
            store.recoverCapturedSources()
            withTimeout(6000) { while(store.studio.pendingProgress47().size!=3)delay(10) }
            assertTrue(dao.pendingProgress47().all{it.hold=="blocked_base"})
            val src=Uri.fromFile(valid.source).toString()
            // Failure *after* insertion must roll back the source edit, both jobs and the pointer.
            val rollback=runCatching {
                Unreadable200.admit(db,dao,valid,true) {
                    dao.enqueueCaptureVersions(src,valid.name,valid.receipt,frozen,preset,"BOTH")
                    throw IllegalStateException("injected")
                }
            }.exceptionOrNull()
            assertEquals("injected",rollback?.message)
            assertEquals(null,dao.get(src))
            assertEquals(3,dao.pendingProgress47().size)
            val alias=valid.copy(sha="e".repeat(64))
            assertTrue(runCatching{Unreadable200.checkRow(dao,alias)}.isFailure)
            assertTrue(runCatching{Unreadable200.checkRow(dao,valid.copy(recipe=broken()))}.isFailure)
            assertTrue(runCatching{Unreadable200.checkRow(dao,valid.copy(delivery=AutoDelivery11.QUICK))}.isFailure)
            changed.source.writeBytes(changed.source.readBytes().also{ it[1]=(it[1]+1).toByte() })
            store.retryJob(id(changed))
            withTimeout(6000){while(!store.status.value.failure.contains("暂存原件不符"))delay(10)}
            assertNotNull(dao.job(id(changed)))
            assertFalse(journal.admitted49(changed))
            store.retryJob(id(stale))
            withTimeout(6000){while(store.status.value.warning!=Unreadable200.MESSAGE)delay(10)}
            assertTrue(claims.isEmpty())
            repeat(7){store.retryJob(id(valid))}
            withTimeout(10000){while(!journal.admitted49(valid) || claims.size<2 || dao.pendingProgress47().size!=2)delay(10)}
            val keys=CaptureVersions11.versions(AutoDelivery11.BOTH).map {
                CaptureVersions11.id(valid.receipt,CaptureVersions11.hash(frozen),it)
            }
            assertEquals(keys,claims.toList())
            assertNull(dao.job(id(valid)))
            assertNotNull(dao.job(id(changed)))
            assertEquals(untouched,dao.job(id(stale)))
            assertFalse(journal.admitted49(stale))
            assertTrue(journal.verify(stale){})
            assertTrue(journal.verify(valid){})
            assertEquals(listOf(SizeMode.SOCIAL,SizeMode.SOURCE),keys.map{dao.job(it)!!.value().export.sizeMode})
            assertTrue(keys.all{dao.job(it)!!.value().color.adjust.brightness==.17f})
            println("RESTORE denied_changed=true stale_preserved=true explicit=7 claims="+claims.size+" quick_full=true rollback=true")
            Unit
        }finally{store.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }

    @Test fun missingPortraitAndLegacyOutputAreNeverClaimedAgainOnNewViews()=runBlocking {
        val model=PortraitHost.algorithms.single{it.id=="textured"}
        val layer=PortraitLayer(model.id,model.revision,model.modelPackSha256,.65f,com.nikonlink.portrait.api.Target.MAIN_FACE)
        val preset=FinishRecipe(color=ColorLayer(portrait=layer))
        val frozen=FinishJson.toJson(preset).toString()
        val missing=freeze(12,frozen,AutoDelivery11.BOTH)
        val held=freeze(13,FinishJson.toJson(FinishRecipe()).put("waitForAutoOutput154",true).toString())
        val db=db();val dao=db.studioDao();val store=store(db)
        val calls=CopyOnWriteArrayList<String>()
        val keys=listOf(true,false).map {CaptureVersions11.id(missing.receipt,CaptureVersions11.hash(frozen),it)}
        try {
            store.exportTimingFixture={ticket,event,_-> if(event=="claimed_ns"){
                calls+=ticket
                if(ticket==keys.first())PortraitQueue48.verify53(ctx,preset)
                throw IllegalStateException("unexpected claim")
            }}
            store.recoverCapturedSources()
            withTimeout(10000){while(!journal.admitted49(held)|| !journal.admitted49(missing) ||
                dao.job(keys.first())?.state!="blocked_base")delay(10)}
            val src=Uri.fromFile(missing.source).toString()
            val view=watchEntry92(dao,src).first()
            assertTrue(view.retryable)
            assertEquals(keys.first(),view.ticket)
            repeat(12){
                store.prioritizeViewed92(src,keys.last())
                store.clearViewedPriority92()
                store.resumeJobs()
            }
            withContext(store.editDispatcher){ assertNull(store.nextForView92(emptyList())) }
            assertEquals(listOf(keys.first()),calls.toList())
            val holds=dao.pendingProgress47()
            assertEquals(3,holds.size)
            assertEquals("blocked_pair",holds.single{it.ticket==keys.last()}.hold)
            assertTrue(dao.job(keys.first())!!.failure.startsWith(PortraitQueue48.PREFIX))
            assertFalse(dao.pendingProgress47().any{it.hold.isEmpty()})
            println("HOLD quick_missing=true full_blocked=true format_held=true claims="+calls.size)
            Unit
        }finally{store.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }

    @Test fun interruptedAfterAdmissionNeverAddsShadowOrReissuesBrokenJob()=runBlocking {
        val db=db();val store=store(db);val dao=db.studioDao()
        try{
            val e=freeze(14,broken(true))
            val id="auto:held154:bytes:"+e.receipt
            val row=StudioJob(id,Uri.fromFile(e.source).toString(),e.name,-1L,e.recipe,true,1L)
            dao.insert(row)
            val calls=CopyOnWriteArrayList<String>()
            store.exportTimingFixture={ticket,event,_->
                if(event=="claimed_ns")calls+=ticket
                if(event=="render_entered_ns")throw IllegalStateException("must never render")
            }
            store.recoverCapturedSources()
            withTimeout(8000){while(dao.job(id)?.state!="blocked_base")delay(10)}
            assertNull(dao.job(id(e)))
            assertEquals(1,dao.pendingProgress47().size)
            assertEquals(e.recipe,dao.job(id)?.recipe)
            repeat(3){ store.retryJob(id);store.resumeJobs() }
            withContext(store.editDispatcher){ assertNull(dao.next()) }
            assertEquals(listOf(id),calls.toList())
            assertTrue(journal.verify(e){})
            println("EXISTING committed_but_unack blocked_once=true no_pointer=true")
            Unit
        }finally{store.editorScope.coroutineContext.job.cancelAndJoin();db.close()}
    }
}
