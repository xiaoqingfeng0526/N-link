package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Callable

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class FormatTicket129Test {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var db: NLinkDatabase
    private val dao get()=db.studioDao()
    private val source="file:///test/origin.nef"
    private val name="DSC.NEF"
    private val receipt="c".repeat(64)
    private val jpeg=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private val png=jpeg.copy(export=jpeg.export.copy(format=StillFormat129.PNG))
    private val frozen get()=FinishJson.toJson(png).toString()
    @Before fun open(){db=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"png129.db").allowMainThreadQueries().build()}
    @After fun close(){db.close()}

    @Test fun publishedLegacyJpegNeverClaimsPngAndRetryIsTicketLocal(){
        assertFalse(FinishJson.toJson(jpeg.export).has("format"))
        val legacy=dao.enqueueReceipt(source,name,jpeg,true,receipt)
        assertEquals("auto:bytes:"+receipt,legacy.ticket)
        assertEquals(StillFormat129.JPEG,FinishJson.fromJson(JSONObject(legacy.recipe)).export.format)
        dao.finish(legacy,"content://jpeg/1")
        val p=dao.enqueueReceipt(source,name,png,true,receipt)
        assertNotEquals(legacy.ticket,p.ticket)
        assertEquals(StillFormat129.PNG,p.value().export.format)
        dao.publishing(p.ticket,"content://png/2")
        dao.failed(p.ticket,"low space")
        db.close();open()
        assertNull(dao.next())
        assertEquals("done",dao.enqueueReceipt(source,name,jpeg,true,receipt).state)
        repeat(3){dao.retry(p.ticket)}
        val restored=dao.next()!!
        assertEquals(p.ticket,restored.ticket)
        assertEquals("content://png/2",restored.destination)
        assertEquals(StillFormat129.PNG,restored.value().export.format)
        dao.finish(restored,restored.destination)
        assertEquals("done",dao.enqueueReceipt(source,name,png,true,receipt).state)
        assertEquals("content://jpeg/1",dao.job(legacy.ticket)!!.destination)
        assertNull(dao.next())
        assertNotEquals(dao.enqueue(source,name,jpeg,true).ticket,dao.enqueue(source,name,png,true).ticket)
    }

    @Test fun bothRolesShareOriginalDigestButQuickIsJpeg(){
        val qf=dao.enqueueCaptureVersions(source,name,receipt,frozen,png,"BOTH")
        val q=qf.first()
        val full=qf.last()
        assertEquals(2,qf.size)
        assertEquals(CaptureVersions11.id(receipt,CaptureVersions11.hash(frozen),true),q.ticket)
        assertEquals(q.ticket.replace(":q:",":f:"),full.ticket)
        assertEquals(StillFormat129.JPEG,q.value().export.format)
        assertEquals(SizeMode.SOCIAL,q.value().export.sizeMode)
        assertEquals(StillFormat129.PNG,full.value().export.format)
        assertEquals(SizeMode.SOURCE,full.value().export.sizeMode)
        dao.blockedBase(q.ticket,"missing")
        assertNull(dao.next())
        dao.retry(q.ticket)
        assertEquals(q.ticket,dao.next()!!.ticket)
        dao.finish(q,"content://quick/3")
        assertEquals(full.ticket,dao.next()!!.ticket)
        assertEquals(full,dao.enqueueCaptureVersions(source,name,receipt,frozen,png,"FULL").single())
        val prior=dao.enqueueCaptureVersions(source,name,receipt,FinishJson.toJson(jpeg).toString(),jpeg,"FULL").single()
        assertNotEquals(prior.ticket,full.ticket)
        assertEquals(StillFormat129.JPEG,prior.value().export.format)
    }

    @Test fun pairedLateNefNeverRetargetsReservedOrBlockedJob(){
        val other="file:///test/origin.jpg"
        for ((index,state) in listOf("reserved","blocked_base","queued").withIndex()){
            val group=CaptureVersions11.hash(state)
            fun admit(src:String,n:String,role:String,fallback:Boolean=false)=
                dao.enqueueCaptureVersions(src,n,group,frozen,png,role,true,fallback).single()
            val q=admit(other,"DSC.JPG","QUICK")
            val held=admit(other,"DSC.JPG","FULL",true)
            assertEquals(q.ticket.replace(":q:",":p:"),held.ticket)
            assertNull(dao.readyTicket92(held.ticket))
            dao.finish(q,"content://quick/"+index)
            assertEquals(StillFormat129.PNG,dao.readyTicket92(held.ticket)!!.value().export.format)
            when(state){
                "reserved"->{dao.publishing(held.ticket,"content://held/4");dao.failed(held.ticket,"failed");dao.retry(held.ticket)}
                "blocked_base"->dao.blockedBase(held.ticket,"PNG needs NEF")
            }
            val before=dao.job(held.ticket)!!
            val incoming=admit(source,name,"FULL")
            if(state=="queued") {
                assertEquals(before.copy(source=source,name=name),incoming)
            }else assertEquals(before,incoming)
        }
    }

    @Test fun manualAndGalleryCopiesDoNotRewriteOriginalJob(){
        val old=dao.enqueue(source,name,jpeg,false)
        dao.finish(old,"content://jpeg/6")
        val p=dao.enqueue(source,name,png,false)
        assertNotEquals(old.ticket,p.ticket)
        assertEquals(p,dao.enqueue(source,name,png,false))
        fun copy(output:ExportLayer)=db.runInTransaction(Callable { queueGalleryCopy(dao,source,name,png,output) })
        val c=copy(jpeg.export)
        val d=copy(png.export)
        assertNotEquals(c.ticket,d.ticket)
        assertEquals(c,copy(jpeg.export))
        assertEquals(d,copy(png.export))
        assertEquals(png,dao.get(source)!!.value())
        assertEquals("content://jpeg/6",dao.job(old.ticket)!!.destination)
    }
}
