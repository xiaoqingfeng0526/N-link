package com.nikonlink.app.camera.gallery

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioJob
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class QuickPng135Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private lateinit var db:NLinkDatabase
    private val dao get()=db.studioDao()
    private lateinit var folder:File
    private val jpeg=CameraFile(81,"DSC_8001.JpEg",41,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
    private val nef=CameraFile(82,"DSC_8001.NEF",84,0xB103,1,CameraFileFormat.RAW,1734000000000L)
    private val png=FinishRecipe(color=ColorLayer(adjust=Adjust(brightness=.22f)),
        export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG,jpegQuality=94))
    private val quick=png.copy(export=png.export.copy(format=StillFormat129.JPEG,sizeMode=SizeMode.SOCIAL))
    private val frozen get()=FinishJson.toJson(png).toString()
    private val group=CaptureVersions11.hash("group")
    private fun open()=Room.databaseBuilder(app,NLinkDatabase::class.java,"quick135.db").allowMainThreadQueries().build()
    private fun reopen(){db.close();db=open()}
    @Before fun start(){folder=File(app.cacheDir,"quick135");folder.mkdirs();db=open()}
    @After fun stop(){db.close()}

    /** Controlled metadata and bytes only. No camera, raster decoding or MediaStore. */
    private suspend fun intake():List<CaptureSourceJournal11.Entry>{
        val connected=IntakeWire(IntakeChannel.USB,42)
        val selected=AutoStudio(enabled=true,output=png.export,delivery=AutoDelivery11.BOTH)
        val option=UsbChoice45(7,CameraIntakeChoice11(selected.recipe(png,null),selected.delivery,
            AutoOutput.Mode.BOTH,"DCIM"))
        var time=100L
        val card=linkedMapOf<Int,CameraFile>()
        fun vec(ids:Collection<Int>)=ByteBuffer.allocate(4+4*ids.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(ids.size).also{b->ids.forEach{b.putInt(it)}}.array()
        val port=object:CaptureReadPort{
            override val wire=connected
            override suspend fun storages()=vec(listOf(1))
            override suspend fun objects(storage:Int)=vec(card.keys)
            override suspend fun photo(handle:Int)=card[handle]
        }
        val root=File(folder,"journal")
        val writer=CaptureSourceJournal11(root)
        val seen=mutableListOf<Int>()
        val mon=UsbIntakeMonitor(connected,port,{time},{option},{true}){files,choice,valid->
            check(valid()&&choice==option)
            val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,files,true,true,choice.output.mode,
                choice.output.recipe,choice.output.destination,"body",delivery=choice.output.delivery)
            for(f in plan.files){
                val p=plan.outputs.getValue(f.handle)
                check(p.studioQueue&&!p.mayExtractNef45(f,true))
                val data=File(folder,f.fileName)
                data.writeBytes(ByteArray(f.size.toInt()){(it+f.handle).toByte()})
                writer.prepare(data,f.fileName,FinishJson.toJson(checkNotNull(p.recipe)).toString(),
                    p.nef||p.jpeg,p.originalDestination,time,p::sourceReceipt,{},p.delivery,p.pairedDeliveryGroup)
                seen+=f.handle
            }
        }
        mon.scan();card[82]=nef;card[81]=jpeg
        repeat(3){time+=1850;mon.scan()}
        assertEquals(listOf(81,82),seen)
        val restored=CaptureSourceJournal11(root)
        val entries=mutableListOf<CaptureSourceJournal11.Entry>()
        restored.recoverPages49(false,{_,e->throw e}){e->
            check(restored.verify(e){})
            entries+=e
        }
        return entries.sortedBy{it.raw}.also{check(it.size==2&&it.first().pairedGroup==it.last().pairedGroup)}
    }
    private fun admit(e:CaptureSourceJournal11.Entry):StudioJob =
        dao.enqueueCaptureVersions(Uri.fromFile(e.source).toString(),e.name,checkNotNull(e.pairedGroup),e.recipe,
            FinishJson.fromJson(JSONObject(e.recipe)),e.delivery.name,true).single()

    @Test fun quickAndNefStaySeparateAfterReopenAndBatch()=runBlocking{
        val entries=intake()
        val (q,full)=entries.map(::admit)
        val journal=CaptureSourceJournal11(File(folder,"journal"))
        entries.forEach(journal::acknowledge)
        assertTrue(journal.pending().isEmpty())
        assertEquals(q,dao.next())
        assertEquals(quick,q.value())
        assertEquals(png,full.value())
        assertEquals(q.ticket.replace(":q:",":p:"),full.ticket)
        assertNotEquals(q.source,full.source)
        dao.finish(q,"content://stub/1")
        assertEquals(full,dao.next())
        dao.finish(full,"content://stub/2")
        reopen()
        val edit=checkNotNull(dao.get(q.source))
        val original=checkNotNull(dao.get(full.source))
        assertEquals(png,original.value())
        assertFalse(original.pending)
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        try{
            store.exportFilm(listOf(q.source,full.source))
            // Wait for the genuine single-writer DAO admission. A stale PNG-on-JPEG
            // would be rejected by checkStill129 before any native renderer can open.
            withTimeout(5000){
                while(edit.pending && dao.viewHead92(q.source)?.ticket==q.ticket)delay(12)
                while(dao.viewHead92(q.source)?.state in setOf("queued","running"))delay(12)
            }
            withContext(store.editDispatcher){Unit}
            val last=checkNotNull(dao.viewHead92(q.source))
            println("Q135 jobRevision="+q.revision+" edit="+edit.revision+" exported="+edit.exported+
                " format="+edit.value().export.format+" pending="+edit.pending+" afterBatch="+last.state+
                " sameTicket="+(last.ticket==q.ticket)+" failure="+last.failure)
            assertEquals(q.ticket,last.ticket)
        }finally{store.editorScope.coroutineContext.job.cancelAndJoin()}
        assertEquals(quick,edit.value())
        assertFalse(edit.pending)
        assertEquals(q.revision,edit.exported)
        assertTrue(dao.pendingProgress47().isEmpty())
    }

    @Test fun crashBeforeAckRetryThenManualReexport()=runBlocking{
        val entries=intake()
        val first=entries.first()
        val q=admit(first)
        dao.publishing(q.ticket,"content://stub/3")
        dao.failed(q.ticket,"interrupted")
        reopen()
        val journal=CaptureSourceJournal11(File(folder,"journal"))
        val replay=journal.pending().single{it.receipt==first.receipt}
        val old=admit(replay)
        assertEquals(q.ticket,old.ticket)
        assertEquals("failed",old.state)
        assertEquals("content://stub/3",old.destination)
        journal.acknowledge(replay)
        dao.retry(old.ticket)
        val retry=checkNotNull(dao.next())
        assertEquals(q.ticket,retry.ticket)
        assertEquals(old.destination,retry.destination)
        dao.finish(retry,old.destination)
        reopen()
        val now=checkNotNull(dao.get(q.source))
        val revised=now.value().copy(color=ColorLayer(adjust=Adjust(brightness=.12f)))
        val saved=dao.save(q.source,revised)
        val again=dao.enqueue(q.source,q.name,revised,false)
        assertNotEquals(q.ticket,again.ticket)
        assertEquals(saved.revision,again.revision)
        again.value().checkStill129(again.name,false,false)
        assertEquals(StillFormat129.JPEG,again.value().export.format)
        assertEquals(94,again.value().export.jpegQuality)
        assertEquals(.12f,again.value().color.adjust.brightness,0f)
        assertEquals("content://stub/3",dao.job(q.ticket)!!.destination)
    }

    @Test fun existingManualEditOrConcurrentAdjustmentRemainsPending()=runBlocking{
        val j=intake().first()
        val source=Uri.fromFile(j.source).toString()
        val own=quick.copy(color=ColorLayer(adjust=Adjust(brightness=.36f)))
        val before=dao.save(source,own)
        val q=admit(j)
        assertEquals(-1L,q.revision)
        assertEquals(before,dao.get(source))
        dao.rate(source,4,true)
        val changed=dao.save(source,own.copy(color=ColorLayer(adjust=Adjust(brightness=.41f))))
        dao.finish(q,"content://stub/4")
        reopen()
        assertEquals(changed,dao.get(source))
        assertTrue(changed.pending&&changed.favorite&&changed.stars==4)
        assertEquals(q.ticket,admit(j).ticket)
        assertEquals(changed,dao.get(source))
    }
    @Test fun ratingOnlyIsNotAnEditAndOldJpegPresetIsUntouched(){
        val source="file:///camera/input.jpg"
        dao.rate(source,5,true)
        val q=dao.enqueueCaptureVersions(source,"input.jpg",group,frozen,png,"QUICK").single()
        dao.finish(q,"content://stub/5")
        val rated=dao.get(source)!!
        assertTrue(rated.favorite&&rated.stars==5)
        assertEquals(quick,rated.value())
        assertFalse(rated.pending)
        val old=png.copy(export=png.export.copy(format=StillFormat129.JPEG))
        val legacy=dao.enqueueCaptureVersions("file:///legacy.jpg","legacy.jpg",group,
            FinishJson.toJson(old).toString(),old,"QUICK").single()
        assertEquals(old,dao.get(legacy.source)!!.value())
        assertEquals(-1L,legacy.revision)
    }
    @Test fun sameNefBothRolesRetainFullEditablePng(){
        val jobs=dao.enqueueCaptureVersions("file:///only.nef","only.nef",group,frozen,png,"BOTH")
        val (q,f)=jobs
        assertEquals(-1L,q.revision)
        dao.finish(q,"content://stub/6")
        assertTrue(dao.get(q.source)!!.pending)
        dao.finish(f,"content://stub/7")
        reopen()
        val edit=dao.get(q.source)!!
        assertFalse(edit.pending)
        assertEquals(png,edit.value())
    }
}
